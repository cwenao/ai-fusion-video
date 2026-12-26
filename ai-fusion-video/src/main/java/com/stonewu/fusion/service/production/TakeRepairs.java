package com.stonewu.fusion.service.production;

import com.stonewu.fusion.service.supervision.ArtifactPurpose;
import org.springframework.beans.factory.annotation.Autowired;
import com.stonewu.fusion.service.supervision.ArtifactProvenance;
import com.stonewu.fusion.service.production.LocalModelCatalog.Tool;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.entity.production.ProductionEntry;
import com.stonewu.fusion.service.editor.EditorProtocol.Scope;
import com.stonewu.fusion.service.editor.MediaIndex;
import com.stonewu.fusion.service.media.MediaContentReader;
import com.stonewu.fusion.service.media.MediaIntakeService;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.production.ProductionProtocol.PlanRequest;
import com.stonewu.fusion.service.production.ProductionProtocol.Segment;
import com.stonewu.fusion.service.production.ProductionProtocol.Source;
import com.stonewu.fusion.service.production.ProductionProtocol.Version;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.service.storyboard.ShotVideoState;
import com.stonewu.fusion.service.storyboard.retake.RetakeComposer;
import com.stonewu.fusion.service.storyboard.retake.RetakeTimeline.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static com.stonewu.fusion.service.canvas.model.CanvasValueType.SHOT;
import static com.stonewu.fusion.service.editor.EditorProtocol.*;
import static com.stonewu.fusion.service.production.ProductionStore.ref;

@Component
@RequiredArgsConstructor
public class TakeRepairs {
    @Autowired
    private ArtifactProvenance provenance;

    private final ProductionStore db;
    private final ProductionScenes scenes;
    private final ProductionInbox inbox;
    private final RetakeComposer composer;
    private final LocalModelCatalog offline;
    private final OfflineJobs offlineJobs;
    private final MediaContentReader reader;
    private final MediaIntakeService intake;
    private final MediaIndex index;
    private final ProductionQueue queue;

    // JSON 小数不能截断成合法帧号，否则会修改操作者未选中的画面。
    static final class FrameNumber extends JsonDeserializer<Integer> {
        @Override
        public Integer deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (!parser.hasToken(JsonToken.VALUE_NUMBER_INT)) {
                return context.reportInputMismatch(Integer.class, "请填写整数帧号、像素值或毫秒数");
            }
            return parser.getIntValue();
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Replace(@NotBlank String regionId,
                          @JsonDeserialize(using = FrameNumber.class) @NotNull @PositiveOrZero Integer start,
                          @JsonDeserialize(using = FrameNumber.class) @NotNull @Positive Integer end,
                          @NotNull @Valid Source source,
                          @JsonDeserialize(using = FrameNumber.class) @NotNull @PositiveOrZero Integer sourceStart,
                          @Valid Version candidate,
                          @JsonDeserialize(using = FrameNumber.class) Integer deflickerFrames,
                          @Valid PixelRepair pixel) {
    }

    public record Request(@Valid @NotNull Version cutMap,
                          @NotEmpty @Size(max = 8) List<@NotNull @Valid Replace> edits) {
    }

    record Plan(Request request, Source original, int frames, List<Integer> cuts) {
    }

    private record Base(ShotSelections.Mapping map, ProductionInbox.Measured facts, ProductionScenes.Scene scene,
                        List<ProductionProtocol.Region> protectedRanges) {
    }

    private Base base(Scope s, String takeId, Version cutMap) {
        var row = db.current(s, "CUT", cutMap);
        if (!row.getSubjectId().equals(takeId)) {
            throw conflict("请选择当前原片的分段版本");
        }
        var map = db.read(row, ShotSelections.Mapping.class);
        var take = db.current(s, "TAKE", new Version(takeId, map.cuts().takeRevision()));
        var facts = inbox.measured(take);
        return new Base(map, facts, db.read(take, ProductionPlans.Take.class).scene(), protectedRanges(s, facts.source()));
    }

    // 不同片段可引用同一条底片。锁住的是被选中的半开区间，邻接帧仍允许修订。
    private List<ProductionProtocol.Region> protectedRanges(Scope s, Source source) {
        var parts = new LinkedHashMap<Version, Set<String>>();
        for (var row : db.entries.lockedSelections(s.project(), source.sha256())) {
            for (var part : db.read(row, ProductionProtocol.Choice.class).parts()) {
                parts.computeIfAbsent(part.cutMap(), ignored -> new HashSet<>()).add(part.regionId());
            }
        }
        var ranges = new ArrayList<ProductionProtocol.Region>();
        parts.forEach((version, selected) -> {
            var mapping = db.read(db.current(s, "CUT", version), ShotSelections.Mapping.class);
            if (mapping.cuts().source().sha256().equals(source.sha256())) {
                for (var id : selected) {
                    ranges.add(mapping.cuts().regions().get(mapping.regionIds().indexOf(id)));
                }
            }
        });
        return ranges;
    }

    private void editable(Scope s, Base base, String regionId, int start, int end) {
        int index = base.map().regionIds().indexOf(regionId);
        if (index < 0) {
            throw invalid("请在已确认的片段内修订");
        }
        var region = base.map().cuts().regions().get(index);
        if (start < region.inFrame() || end > region.outFrame() || start >= end) {
            throw invalid("修订范围不能跨越片段");
        }
        if (base.protectedRanges().stream().anyMatch(r -> start < r.outFrame() && end > r.inFrame())) {
            throw conflict("修订范围与已锁定的原片区间重叠，请调整范围或先解锁");
        }
        for (var id : region.shotIds()) {
            var shot = base.scene().shots().stream().filter(r -> r.shot().id().equals(id)).findFirst().orElseThrow();
            var target = scenes.require(s, SHOT, shot.shot());
            ShotVideoState.requireEditable(target);
            if (db.latest(s, "SELECTION", id, "LOCKED") != null) {
                throw conflict("请先解锁修订范围中的镜头");
            }
        }
    }

    // 预检、确认、提交共用项目写锁。远端发出前只读复核，不能持锁等待上传。
    List<String> checkSegment(Scope s, ProductionScenes.Scene scene, PlanRequest request, boolean admitting) {
        Segment segment = request.segment();
        var base = base(s, segment.takeId(), segment.cutMap());
        if (!base.scene().scene().equals(scene.scene()) || !base.scene().digests().equals(scene.digests())) {
            throw conflict("原片对应的分镜已变化，请重新核对");
        }
        editable(s, base, segment.regionId(), segment.start(), segment.end());
        var covered = base.map().cuts().regions().get(base.map().regionIds().indexOf(segment.regionId())).shotIds();
        if (!admitting) {
            return covered;
        }
        var facts = base.facts();
        db.verify(s, facts.source(), "VIDEO");
        provenance.requireFinal(facts.source().mediaId());
        if ((long) (segment.end() - segment.start()) * facts.fpsDen() > (long) request.durationSeconds() * facts.fpsNum()) {
            throw invalid("生成时长不能短于补拍范围");
        }
        if (segment.retryOf() != null) {
            var previous = db.current(s, "SEGMENT", segment.retryOf());
            var old = db.read(previous, ProductionPlans.Take.class);
            var plan = db.read(db.get(s, "PLAN", old.plan().id()), ProductionPlans.Frozen.class);
            if (!previous.getStateCode().equals("FAILED") || !plan.request().retry(segment.retryOf()).equals(request)) {
                throw conflict("只能按原参数重试失败的补拍");
            }
        }
        var pending = db.entries.selectList(Wrappers.<ProductionEntry>lambdaQuery()
                .eq(ProductionEntry::getProjectId, s.project()).eq(ProductionEntry::getKindCode, "SEGMENT")
                .eq(ProductionEntry::getSubjectId, segment.takeId())
                .notIn(ProductionEntry::getStateCode, "READY", "FAILED", "CANCELLED", "RETRIED"));
        for (var row : pending) {
            var existing = db.read(row, ProductionPlans.Take.class).segment();
            if (segment.start() < existing.end() && segment.end() > existing.start()) {
                throw conflict("范围内已有补拍，请先核对原任务或重试分析");
            }
        }
        return covered;
    }

    private void checkCandidate(Scope s, String takeId, Version cutMap, Replace edit) {
        var selected = db.current(s, "SEGMENT", edit.candidate());
        var segment = db.read(selected, ProductionPlans.Take.class).segment();
        var result = inbox.measured(selected);
        if (!segment.matches(takeId, cutMap, edit.regionId(), edit.start(), edit.end())
                || !result.source().equals(edit.source())) {
            throw conflict("补拍候选与所选范围或媒体版本不一致");
        }
        if (edit.sourceStart() > result.sourceFrames() - (edit.end() - edit.start())) {
            throw invalid("补拍剩余帧数不足，请前移素材入点");
        }
    }

    public Object track(Scope s, String takeId, RegionTracking.Request input) {
        return db.commands.write(s, "take.track", List.of(takeId, input), () ->
                db.access.installed(db.access.project(s, true), "fusion.cuts", "analysis.request"), () -> {
            var base = base(s, takeId, input.cutMap());
            editable(s, base, input.regionId(), input.start(), input.end());
            var recognition = input.recognition();
            if (recognition == null && (input.end() - input.start() < 2 || input.width() > 512)) {
                throw invalid("跟踪至少需要两帧，选区宽度最多 512 像素");
            }
            if (recognition != null && input.end() - input.start() > 48 * recognition.step()) {
                throw invalid("字幕识别最多采样 48 帧，请缩短区间或加大间隔");
            }
            var source = base.facts().source();
            var facts = db.verify(s, source, "VIDEO").content();
            int index = base.map().regionIds().indexOf(input.regionId());
            var pixel = new PixelRepair("MOSAIC", input.width(), input.height(), input.keys(), null);
            pixel.validate(facts.width(), facts.height(), input.start(), input.end(), base.map().cuts().regions().get(index));
            var capability = recognition == null ? null : offline.require(Tool.CAPTION, recognition.capabilityDigest());
            var plan = new RegionTracking.Work(input, source, facts.width(), facts.height(), capability);
            offlineJobs.capacity(s, RegionTracking.KIND, plan);
            var row = db.draft(s, RegionTracking.KIND, takeId, "QUEUED", plan);
            row.setLeaseUntil(now());
            db.insert(row);
            db.pin(row, source, 1);
            return ProductionStore.receipt(row);
        });
    }

    public Object tracking(Scope s, String takeId, int before) {
        db.access.project(s, false);
        db.get(s, "TAKE", takeId);
        if (before < 1) {
            throw invalid("请核对跟踪记录页码");
        }
        var rows = db.entries.selectList(Wrappers.<ProductionEntry>lambdaQuery()
                .eq(ProductionEntry::getProjectId, s.project()).eq(ProductionEntry::getKindCode, RegionTracking.KIND)
                .eq(ProductionEntry::getSubjectId, takeId).lt(ProductionEntry::getSequenceNo, before)
                .orderByDesc(ProductionEntry::getSequenceNo).last("LIMIT 11"));
        return Map.of("hasMore", rows.size() > 10, "items", rows.stream().limit(10).map(row -> {
            var item = db.json.object(ProductionStore.receipt(row)).put("sequence", row.getSequenceNo())
                    .put("mine", row.getActorId() == s.user() && Objects.equals(row.getTeamId(), s.actor().teamId()));
            item.set("input", db.json.object(db.read(row, RegionTracking.Work.class).input()));
            if (row.getResultJson() != null) {
                item.set("result", db.json.read(row.getResultJson(), ObjectNode.class));
            }
            return item;
        }).toList());
    }

    public Object repair(Scope s, String takeId, Request input) {
        return db.commands.write(s, "take.repair", List.of(takeId, input), () -> db.access.project(s, true), () -> {
            var base = base(s, takeId, input.cutMap());
            var facts = base.facts();
            var scene = base.scene();
            var original = db.verify(s, facts.source(), "VIDEO");
            int cursor = 0;
            for (var edit : input.edits()) {
                if (edit.start() < cursor) {
                    throw invalid("修订范围须按顺序排列，不能重叠");
                }
                editable(s, base, edit.regionId(), edit.start(), edit.end());
                cursor = edit.end();
                if (edit.pixel() != null) {
                    if (edit.candidate() != null || edit.deflickerFrames() != null || !edit.source().equals(facts.source())
                            || !edit.start().equals(edit.sourceStart())) {
                        throw invalid("局部修补仅限本段原片，不能叠加补拍或去闪烁");
                    }
                    int index = base.map().regionIds().indexOf(edit.regionId());
                    edit.pixel().validate(original.content().width(), original.content().height(), edit.start(),
                            edit.end(), base.map().cuts().regions().get(index));
                    continue;
                }
                if (edit.deflickerFrames() != null) {
                    if (!offline.inventory().deflicker()) {
                        throw invalid("此设备不支持去闪烁，请联系管理员检查视频工具");
                    }
                    if (edit.candidate() != null || !edit.source().equals(facts.source())
                            || !edit.start().equals(edit.sourceStart())) {
                        throw invalid("去闪烁只能使用相同帧区间的原片");
                    }
                    if (edit.deflickerFrames() < 2 || edit.deflickerFrames() > 31
                            || edit.deflickerFrames() > edit.end() - edit.start()) {
                        throw invalid("去闪烁窗口须为 2 至 31 帧，且不能超过修订范围");
                    }
                    continue;
                }
                if (edit.candidate() != null) {
                    checkCandidate(s, takeId, input.cutMap(), edit);
                }
                var material = db.verify(s, edit.source(), "VIDEO");
                provenance.requireFinal(edit.source().mediaId());
                if (!original.content().width().equals(material.content().width())
                        || !original.content().height().equals(material.content().height())) {
                    throw invalid("替换素材须与原片尺寸一致");
                }
            }
            var cuts = base.map().cuts().regions().stream().map(ProductionProtocol.Region::inFrame)
                    .filter(frame -> frame > 0).toList();
            var plan = new Plan(input, facts.source(), facts.sourceFrames(), cuts);
            var revision = db.insert(db.draft(s, "REPAIR", takeId, "CONFIRMED", plan));
            int slot = 0;
            for (var edit : input.edits()) {
                db.pin(revision, edit.source(), ++slot);
            }
            var candidate = db.draft(s, "TAKE", scene.scene().id(), "INGESTING",
                    new ProductionPlans.Take(ref(revision), scene, null, null, plan, null, null));
            candidate.setLeaseUntil(now());
            return inbox.run(s, db.insert(candidate));
        });
    }

    private void recheck(Scope s, Plan plan) {
        var mapping = plan.request().cutMap();
        var takeId = db.current(s, "CUT", mapping).getSubjectId();
        var base = base(s, takeId, mapping);
        for (var edit : plan.request().edits()) {
            editable(s, base, edit.regionId(), edit.start(), edit.end());
        }
    }

    public void render(ProductionEntry job, Plan plan, Runnable active) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        active.run();
        var s = ProductionQueue.scope(job);
        recheck(s, plan);
        var dir = Files.createTempDirectory("fusion-repair-");
        try {
            var original = copy(s, plan.original(), dir.resolve("base"), active);
            var files = new HashMap<String, Path>();
            var edits = new ArrayList<Edit>();
            for (var edit : plan.request().edits()) {
                var range = new Range(edit.start(), edit.end());
                if (edit.pixel() != null) {
                    String key = "region-" + edit.start();
                    files.put(key, composer.region(original, range, edit.pixel(), active));
                    edits.add(new Edit(key, range, 0));
                    continue;
                }
                if (edit.deflickerFrames() != null) {
                    String key = "deflicker-" + edit.start();
                    var segment = composer.deflicker(original, range, edit.deflickerFrames(), active);
                    files.put(key, segment);
                    edits.add(new Edit(key, range, 0));
                    continue;
                }
                String key = edit.source().mediaId();
                if (!files.containsKey(key)) {
                    files.put(key, copy(s, edit.source(), dir.resolve("source-" + files.size()), active));
                }
                edits.add(new Edit(key, range, edit.sourceStart()));
            }
            var output = composer.compose(original, files, new Range(0, plan.frames()), plan.cuts(), edits, active);
            active.run();
            // 在临时文件上完成逐帧分析。入库时才获得媒体编号，核对摘要后与测量结果一起提交。
            var measured = index.measure(output.master(), active);
            intake.result(output.master(), "整场修订.mp4", "video/mp4", job.getId(), s.project(),
                    ResourceCommandContext.user(s.actor(), null),
                    ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT, register -> queue.publish(job, register, "VIDEO", source -> {
                        recheck(s, plan);
                        return ProductionInbox.Measured.from(source, measured.bind(source.editor()));
                    }));
        } finally {
            FileSystemUtils.deleteRecursively(dir);
        }
    }

    private Path copy(Scope s, Source source, Path file, Runnable active) throws IOException {
        provenance.requireFinal(source.mediaId());
        reader.copy(source.mediaId(), s.actor(), file, 512L * 1024 * 1024, active);
        if (!MediaIndex.hash(file).equals(source.sha256())) {
            throw new IOException("修订素材摘要不一致");
        }
        return file;
    }
}

package com.stonewu.fusion.service.production;

import org.springframework.beans.factory.annotation.Autowired;
import com.stonewu.fusion.service.supervision.ArtifactProvenance;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.production.ProductionEntry;
import com.stonewu.fusion.service.editor.EditorProtocol.Scope;
import com.stonewu.fusion.service.editor.MediaIndex;
import com.stonewu.fusion.service.media.MediaContentReader;
import com.stonewu.fusion.service.media.MediaIntakeService;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.media.model.MediaFacts;
import com.stonewu.fusion.service.production.LocalModelCatalog.Capability;
import com.stonewu.fusion.service.production.LocalModelCatalog.Tool;
import com.stonewu.fusion.service.production.ProductionProtocol.Source;
import com.stonewu.fusion.service.production.ProductionProtocol.Version;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static com.stonewu.fusion.service.editor.EditorProtocol.*;
import static com.stonewu.fusion.service.production.ProductionStore.receipt;

@Component
@RequiredArgsConstructor
public class OfflineJobs {
    @Autowired
    private ArtifactProvenance provenance;

    static final String KIND = "LOCAL_MODEL";
    static final String INPAINT = "ART_MODEL";
    static final Set<String> KINDS = Set.of(KIND, INPAINT, RegionTracking.KIND, H3References.KIND);
    private static final String SUBJECT = "project";
    private static final long MAX_BYTES = 64L * 1024 * 1024;
    private final ProductionStore db;
    private final ProductionQueue queue;
    private final LocalModelCatalog catalog;
    private final OfflineEngine engine;
    private final MediaContentReader reader;
    private final MediaIntakeService intake;

    public record Request(@NotNull @Valid Source source, @NotNull Tool tool,
                          @NotNull @Pattern(regexp = "[A-Z0-9]{1,12}") String option,
                          @NotNull @Pattern(regexp = SHA) String capabilityDigest) {
    }

    record Frozen(Request input, String sourceName, int width, int height, Capability capability) {
    }

    static void checkMedia(Tool tool, MediaFacts facts) {
        if (facts.byteSize() > MAX_BYTES) {
            throw invalid("请选择不超过 64 MB 的原件");
        }
        if (tool == Tool.STEM) {
            if (facts.durationMs() == null || facts.durationMs() < 100 || facts.durationMs() > 180000) {
                throw invalid("请选择 0.1 秒至 3 分钟的音频");
            }
        } else if (!Set.of("image/jpeg", "image/png").contains(facts.mimeType())
                || facts.width() > 4096 || facts.height() > 4096) {
            throw invalid("请选择边长不超过 4096 像素的 PNG 或 JPEG 图片");
        }
    }

    void capacity(Scope s, String kind, Object body) {
        var pending = db.entries.selectList(Wrappers.<ProductionEntry>lambdaQuery()
                .eq(ProductionEntry::getProjectId, s.project()).in(ProductionEntry::getKindCode, KINDS)
                .in(ProductionEntry::getStateCode, "QUEUED", "RUNNING", "INGESTING").last("LIMIT 3"));
        if (pending.size() >= 3) {
            throw conflict("项目已有三个离线任务，请等待处理完成");
        }
        String digest = db.json.hash(body);
        if (pending.stream().anyMatch(item -> item.getKindCode().equals(kind) && item.getDigest().equals(digest))) {
            throw conflict("同一素材正在按此设置处理，请查看任务进度");
        }
    }

    public Object submit(Scope s, Request request) {
        return db.commands.write(s, "offline.submit", request, () ->
                db.access.installed(db.access.project(s, true), request.tool() == Tool.STEM ? "fusion.sound" : "fusion.art",
                        "analysis.request"), () -> {
            var tool = request.tool();
            if (tool == Tool.CAPTION) {
                throw invalid("请在原片分段中选择字幕区域");
            }
            if (tool == Tool.INPAINT) {
                throw invalid("请在共享图片工程中确认原生蒙版与修补范围");
            }
            tool.check(request.option());
            var capability = catalog.require(tool, request.capabilityDigest());
            var file = db.verify(s, request.source(), tool == Tool.STEM ? "AUDIO" : "IMAGE");
            var facts = file.content();
            checkMedia(tool, facts);
            var frozen = new Frozen(request, file.name(), tool == Tool.STEM ? 0 : facts.width(),
                    tool == Tool.STEM ? 0 : facts.height(), capability);
            capacity(s, KIND, frozen);
            var row = db.draft(s, KIND, SUBJECT, "QUEUED", frozen);
            row.setLeaseUntil(now());
            db.insert(row);
            db.pin(row, request.source(), 2);
            return receipt(row);
        });
    }

    private boolean mine(Scope s, ProductionEntry row) {
        return row.getActorId() == s.user() && Objects.equals(row.getTeamId(), s.actor().teamId());
    }

    public Object cancel(Scope s, Version request) {
        return db.commands.write(s, "offline.cancel", request, () -> {
            db.access.project(s, true);
            var row = db.require(s, request.id(), KINDS);
            if (row.getKindCode().equals(INPAINT)) {
                db.access.action(s, row.getSubjectId(), "analysis.request");
            }
            if (!mine(s, row)) {
                db.access.manager(s);
            }
        }, () -> {
            var row = db.checkVersion(db.require(s, request.id(), KINDS), request);
            if (!Set.of("QUEUED", "RUNNING").contains(row.getStateCode())) {
                throw conflict("任务已进入入库阶段或已结束，请刷新");
            }
            if (db.entries.update(null, Wrappers.<ProductionEntry>lambdaUpdate()
                    .eq(ProductionEntry::getId, row.getId()).eq(ProductionEntry::getStateVer, row.getStateVer())
                    .set(ProductionEntry::getStateVer, row.getStateVer() + 1).set(ProductionEntry::getStateCode, "CANCELLED")
                    .set(ProductionEntry::getLeaseUntil, null)) != 1) {
                throw conflict("处理进度已变化，请刷新");
            }
            row.setStateVer(row.getStateVer() + 1);
            row.setStateCode("CANCELLED");
            db.emit(row);
            return receipt(row);
        });
    }

    public Object history(Scope s, int before) {
        db.access.project(s, false);
        if (before < 1) {
            throw invalid("请核对离线任务页码");
        }
        var rows = db.entries.selectList(Wrappers.<ProductionEntry>lambdaQuery()
                .eq(ProductionEntry::getProjectId, s.project()).eq(ProductionEntry::getKindCode, KIND)
                .eq(ProductionEntry::getSubjectId, SUBJECT).lt(ProductionEntry::getSequenceNo, before)
                .orderByDesc(ProductionEntry::getSequenceNo).last("LIMIT 11"));
        return Map.of("hasMore", rows.size() > 10, "items", rows.stream().limit(10).map(row -> {
            var frozen = db.read(row, Frozen.class);
            var item = db.json.object(receipt(row)).put("sequence", row.getSequenceNo())
                    .put("mine", mine(s, row)).put("sourceName", frozen.sourceName())
                    .put("runtime", frozen.capability().runtime());
            item.set("request", db.json.object(frozen.input()));
            item.set("models", db.json.object(frozen.capability()).required("assets"));
            if (row.getResultJson() != null) {
                item.set("output", db.json.object(db.json.read(row.getResultJson(), Source.class)));
            }
            return item;
        }).toList());
    }

    void render(ProductionEntry row, Runnable active) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        var s = ProductionQueue.scope(row);
        var frozen = db.read(row, Frozen.class);
        var input = frozen.input();
        var capability = catalog.require(input.tool(), input.capabilityDigest());
        if (!capability.equals(frozen.capability()) || !db.json.hash(frozen).equals(row.getDigest())) {
            throw conflict("离线工具版本已变化，请重新提交");
        }
        var work = Files.createTempDirectory("fusion-offline-");
        try {
            var source = work.resolve("source");
            reader.copy(input.source().mediaId(), s.actor(), source, MAX_BYTES, active);
            if (!MediaIndex.hash(source).equals(input.source().sha256())) {
                throw conflict("素材内容已更新，请重新选择");
            }
            var output = engine.render(work, capability, input.option(), frozen.width(), frozen.height(), active);
            queue.admitOffline(row, input.source(), input.tool() == Tool.STEM ? "AUDIO" : "IMAGE");
            String name = switch (input.tool()) {
                case INPAINT, CAPTION -> throw invalid("请核对处理方式");
                case LINE -> "线稿.png";
                case MASK -> input.option().startsWith("CUTOUT") ? "人物图层.png" : "人物选区.png";
                case HAND -> "手部骨架.png";
                case STEM -> input.option().equals("VOICE") ? "人声.wav" : "伴奏.wav";
            };
            boolean audio = input.tool() == Tool.STEM;
            intake.result(output, name, audio ? "audio/wav" : "image/png",
                    row.getId(), s.project(), ResourceCommandContext.user(s.actor(), null),
                    provenance.inheritedPurpose(input.source().mediaId()),
                    register -> queue.publish(row, register, audio ? "AUDIO" : "IMAGE", file -> file));
        } finally {
            FileSystemUtils.deleteRecursively(work);
        }
    }
}

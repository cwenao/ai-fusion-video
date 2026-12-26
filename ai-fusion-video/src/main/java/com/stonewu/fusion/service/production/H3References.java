package com.stonewu.fusion.service.production;

import com.stonewu.fusion.service.supervision.ArtifactPurpose;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.entity.production.ProductionEntry;
import com.stonewu.fusion.service.editor.EditorProtocol.Scope;
import com.stonewu.fusion.service.editor.MediaIndex;
import com.stonewu.fusion.service.media.MediaContentReader;
import com.stonewu.fusion.service.media.MediaIntakeService;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.media.job.MediaProcessRunner;
import com.stonewu.fusion.service.production.ProductionProtocol.PlanRequest;
import com.stonewu.fusion.service.production.ProductionProtocol.Source;
import com.stonewu.fusion.service.production.ProductionProtocol.Workflow;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static com.stonewu.fusion.service.editor.EditorProtocol.*;
import static com.stonewu.fusion.service.production.ProductionProtocol.positiveId;
import static com.stonewu.fusion.service.production.ProductionStore.receipt;

/** 取用区间在加载器的固定帧率上标号。原片保持不变，单独确认后才生成无声参考。 */
@Component
@RequiredArgsConstructor
public class H3References {
    static final String KIND = "H3_REFERENCE";
    private final ProductionStore db;
    private final ProductionQueue queue;
    private final OfflineJobs offline;
    private final H3Workflows workflows;
    private final MediaContentReader reader;
    private final MediaIntakeService intake;
    private final MediaProcessRunner processes;
    @Value("${video.compose.ffmpeg-path}")
    private String ffmpeg;
    @Value("${video.compose.ffprobe-path}")
    private String probe;

    public record Slice(@Valid @NotNull Source source, @Valid @NotNull Workflow workflow,
                        @JsonDeserialize(using = TakeRepairs.FrameNumber.class) @NotNull @Min(1) @Max(2) Integer slot,
                        @JsonDeserialize(using = TakeRepairs.FrameNumber.class) @NotNull @PositiveOrZero Integer start,
                        @JsonDeserialize(using = TakeRepairs.FrameNumber.class) @NotNull @Positive Integer end) {
    }

    record Work(Slice input, int rate, PrevisReferences.Link previs) {
    }

    record Frames(int count, int rate, String timeBase, long firstPts, long lastPts) {
    }

    private void copy(Scope s, Source source, Path input, Runnable active) throws IOException {
        reader.copy(source.mediaId(), s.actor(), input, 512L * 1024 * 1024, active);
        if (!MediaIndex.hash(input).equals(source.sha256())) {
            throw conflict("参考视频与所选版本不一致，请重新选择");
        }
    }

    private Frames measure(Path file, int rate, Runnable active) throws IOException {
        var work = file.getParent();
        var facts = work.resolve("frames.json");
        processes.capture(List.of(probe, "-v", "error", "-threads", "2", "-protocol_whitelist", "file",
                "-select_streams", "v:0", "-show_entries", "frame=best_effort_timestamp:stream=time_base,avg_frame_rate",
                "-of", "json", file.toString()), work, facts, active);
        if (Files.size(facts) > 16 * 1024 * 1024) {
            throw invalid("参考视频过长，请先截取所需片段");
        }
        var data = db.json.read(Files.readString(facts), ObjectNode.class);
        var stream = data.path("streams").path(0);
        var frames = data.path("frames");
        String base = stream.path("time_base").asText();
        if (frames.isEmpty() || !base.matches("[1-9][0-9]{0,8}/[1-9][0-9]{0,8}")
                || !stream.path("avg_frame_rate").asText().equals(rate + "/1")) {
            throw invalid("请按视频槽位的加载帧率另存参考片段");
        }
        var ratio = base.split("/");
        double ticks = Double.parseDouble(ratio[1]) / Double.parseDouble(ratio[0]) / rate;
        long first = 0;
        long previous = 0;
        for (int i = 0; i < frames.size(); i++) {
            var value = frames.get(i).path("best_effort_timestamp");
            if (!value.isIntegralNumber() || !value.canConvertToLong()) {
                throw invalid("参考视频缺少逐帧时码，请另存参考片段");
            }
            long pts = value.longValue();
            if (i == 0) {
                first = pts;
            } else if (pts <= previous || Math.abs((double) pts - first - i * ticks) > 0.51) {
                throw invalid("参考视频的帧间隔不一致，请另存参考片段");
            }
            previous = pts;
        }
        return new Frames(frames.size(), rate, base, first, previous);
    }

    // 只在首次预检读取实际内容。审批与执行根据已冻结的探测结果重新计算，事务内只核对媒体与工作流版本。
    Map<Integer, Frames> inspect(Scope s, PlanRequest request) {
        MediaIoBoundary.requireOutsideTransaction();
        var active = workflows.resolve(positiveId(request.workflow().modelId()));
        H3Workflows.validate(request, active.capability());
        var result = new HashMap<Integer, Frames>();
        for (var item : request.inputs()) {
            if (!item.kind().equals("VIDEO")) {
                continue;
            }
            var file = db.media.get(item.media().mediaId(), s.actor());
            if (!Objects.equals(file.projectId(), s.project()) || !"READY".equals(file.state())
                    || !item.media().equals(Source.from(file))
                    || !"VIDEO".equals(file.content().kind().name())) {
                throw denied();
            }
            int rate = H3Workflows.cap(active.capability(), item.slot()).rate();
            Runnable check = () -> db.access.project(s, true);
            try {
                var work = Files.createTempDirectory("fusion-h3-check-");
                try {
                    var input = work.resolve("source");
                    copy(s, item.media(), input, check);
                    result.put(item.slot(), measure(input, rate, check));
                } finally {
                    FileSystemUtils.deleteRecursively(work);
                }
            } catch (IOException error) {
                throw invalid("参考视频读取或逐帧探测失败，请核对文件后重试");
            }
        }
        return result;
    }

    static PrevisReferences.Link link(ProductionStore db, ProductionEntry entry, Source output) {
        if (KIND.equals(entry.getKindCode())) {
            return db.read(entry, Work.class).previs();
        }
        var approval = db.read(entry, PrevisMaterials.Publication.class);
        if (!approval.approval().sha256().equals(output.sha256())) {
            throw conflict("预演素材与核准内容不一致");
        }
        return approval.link();
    }

    private Work freeze(Scope s, Slice input) {
        var active = workflows.resolve(positiveId(input.workflow().modelId())).capability();
        if (!active.workflow().equals(input.workflow()) || active.videoMax() < input.slot()) {
            throw conflict("工作流或视频槽位已变化，请重新选择");
        }
        var cap = H3Workflows.cap(active, input.slot());
        var file = db.verify(s, input.source(), "VIDEO");
        long length = input.end() - input.start();
        Long duration = file.content().durationMs();
        if (length < 1 || cap.frameCap() > 0 && length > cap.frameCap() || duration == null
                || input.end() > Math.ceilDiv(duration * cap.rate(), 1000)) {
            throw invalid("请核对帧范围、视频时长与槽位上限");
        }
        PrevisReferences.Link previs = null;
        for (var entry : db.entries.approvedReferences(s.project(), List.of(file.id()))) {
            if (!input.source().equals(db.json.read(entry.getResultJson(), Source.class))) {
                throw conflict("视频版本已变化，请重新选择");
            }
            previs = link(db, entry, input.source());
        }
        return new Work(input, cap.rate(), previs);
    }

    public Object submit(Scope s, Slice input) {
        return db.commands.write(s, "h3.slice", input, () ->
                db.access.installed(db.access.project(s, true), "fusion.cuts", "analysis.request"), () -> {
            var frozen = freeze(s, input);
            offline.capacity(s, KIND, frozen);
            var job = db.draft(s, KIND, input.source().mediaId(), "QUEUED", frozen);
            job.setLeaseUntil(now());
            db.insert(job);
            db.pin(job, input.source(), 2);
            return receipt(job);
        });
    }

    public Object history(Scope s, String media, int before) {
        db.access.project(s, false);
        if (before < 1 || !media.matches(ProductionProtocol.ID)) {
            throw invalid("请核对素材编号和页码");
        }
        var rows = db.entries.selectList(Wrappers.<ProductionEntry>lambdaQuery()
                .eq(ProductionEntry::getProjectId, s.project()).eq(ProductionEntry::getKindCode, KIND)
                .eq(ProductionEntry::getSubjectId, media).lt(ProductionEntry::getSequenceNo, before)
                .orderByDesc(ProductionEntry::getSequenceNo).last("LIMIT 11"));
        return Map.of("hasMore", rows.size() > 10, "items", rows.stream().limit(10).map(row -> {
            var work = db.read(row, Work.class);
            var item = db.json.object(receipt(row)).put("sequence", row.getSequenceNo()).put("rate", work.rate())
                    .put("start", work.input().start()).put("end", work.input().end())
                    .put("mine", s.user() == row.getActorId() && Objects.equals(s.actor().teamId(), row.getTeamId()));
            if (row.getResultJson() != null) {
                item.set("output", db.json.read(row.getResultJson(), ObjectNode.class));
            }
            if (work.previs() != null) {
                item.put("previsRevisionId", work.previs().revisionId());
            }
            return item;
        }).toList());
    }

    public void render(ProductionEntry job, Runnable active) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        active.run();
        var s = ProductionQueue.scope(job);
        var work = Files.createTempDirectory("fusion-h3-slice-");
        try {
            var frozen = db.read(job, Work.class);
            var slice = frozen.input();
            var input = work.resolve("input");
            var clip = work.resolve("reference.mp4");
            copy(s, slice.source(), input, active);
            String filter = "setpts=PTS-STARTPTS,fps=" + frozen.rate() + ":round=near,trim=start_frame="
                    + slice.start() + ":end_frame=" + slice.end() + ",setpts=PTS-STARTPTS";
            processes.run(List.of(ffmpeg, "-nostdin", "-v", "error", "-xerror", "-threads", "2",
                    "-protocol_whitelist", "file", "-i", input.toString(), "-map", "0:v:0", "-an", "-vf", filter,
                    "-c:v", "libx264", "-threads", "2", "-pix_fmt", "yuv420p", "-crf", "16",
                    "-movflags", "+faststart", clip.toString()), work, clip, active);
            var measured = measure(clip, frozen.rate(), active);
            if (measured.count() != slice.end() - slice.start() || measured.firstPts() != 0) {
                throw new IOException("参考片段不足所选帧数或起始时间异常");
            }
            queue.admitOffline(job, slice.source(), "VIDEO");
            intake.result(clip, "动作参考-" + slice.start() + "-" + slice.end() + ".mp4", "video/mp4",
                    job.getId(), s.project(), ResourceCommandContext.user(s.actor(), null),
                    ArtifactPurpose.PRE_PRODUCTION_GUIDE, register -> queue.publish(job, register, "VIDEO", output -> {
                        if (!frozen.equals(freeze(s, slice))) {
                            throw conflict("工作流或参考素材已变化，请重新截取");
                        }
                        return output;
                    }));
        } finally {
            FileSystemUtils.deleteRecursively(work);
        }
    }
}

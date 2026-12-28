package com.stonewu.fusion.service.generation.job;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.entity.generation.AudioTask;
import com.stonewu.fusion.entity.generation.GenerationSubmissionEntity;
import com.stonewu.fusion.entity.supervision.kernel.GenerationSnapshotProjection;
import com.stonewu.fusion.mapper.generation.AsyncOutboxMapper;
import com.stonewu.fusion.mapper.generation.GenerationSubmissionMapper;
import com.stonewu.fusion.mapper.generation.ImageItemMapper;
import com.stonewu.fusion.mapper.generation.VideoItemMapper;
import com.stonewu.fusion.mapper.supervision.kernel.GenerationSnapshotProjectionMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.generation.audio.AudioTaskData;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
import com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** 由持有生成任务锁的事务同步推进两张发件箱，避免迟到的异步投递覆盖更高修订。 */
@Component
@RequiredArgsConstructor
public class GenerationSnapshots {
    private static final Set<String> TERMINAL = Set.of("SUCCEEDED", "PARTIAL_FAILED", "FAILED", "CANCELLED");
    private final GenerationSnapshotProjectionMapper projections;
    private final GenerationSubmissionMapper submissions;
    private final AsyncOutboxMapper async;
    private final GenerationJobRepository jobs;
    private final ImageItemMapper images;
    private final VideoItemMapper videos;
    private final ReactiveEventOutboxService events;
    private final CanvasJson json;

    @Transactional(propagation = Propagation.MANDATORY)
    public void project(String submission) {
        var row = submissions.selectById(submission);
        if (row.getProjectId() == null) {
            return;
        }
        var route = routing(row);
        for (var job : jobs.jobs(submission)) {
            var p = current(row.getProjectId(), "REMOTE", job.id());
            if (p.getRevision() != null && p.getRevision() >= job.revision()) {
                continue;
            }
            remote(p, row, route, job);
            save(p);
        }
    }

    private void remote(GenerationSnapshotProjection p, GenerationSubmissionEntity row, JsonNode route,
                        RemoteGenerationJob job) {
        p.setSubmissionKey(row.getId());
        p.setSubTaskKey(row.getRequestId());
        p.setAgentRunId(route.path("prepaidRun").textValue());
        p.setProductionRunId(number(route, "productionRunId"));
        p.setRunEpoch(number(route, "runEpoch"));
        p.setModality(row.getKind());
        p.setTargetKind("TASK");
        p.setTargetId(row.getTaskId());
        for (String key : List.of("shotId", "guideShotId", "assetItemId", "guideAssetItemId")) {
            if (route.hasNonNull(key)) {
                p.setTargetKind(key.equals("shotId") || key.equals("guideShotId") ? "SHOT" : "ASSET_ITEM");
                p.setTargetId(route.get(key).asLong());
                break;
            }
        }
        if (route.path("plans").size() == 1) {
            p.setTargetKind("SHOT");
            p.setTargetId(route.path("plans").get(0).required("shotId").asLong());
        }
        p.setRevision(job.revision());
        p.setErrorCode(job.errorCode());
        String state = switch (job.state()) {
            case "READY", "QUEUED" -> "QUEUED";
            case "WAITING", "RUNNING" -> "SUBMITTING".equals(job.phase()) ? "SUBMITTING" : "RUNNING";
            default -> job.state();
        };
        List<String> ids = List.of();
        if (state.equals("SUCCEEDED") || state.equals("PARTIAL_FAILED")) {
            ids = job.itemIds().stream().map(id -> "IMAGE".equals(row.getKind())
                    ? images.selectById(id).getImageUrl() : videos.selectById(id).getVideoUrl())
                    .filter(MediaReference::managed).map(MediaReference::id).toList();
        }
        p.setStatus(state);
        p.setArtifactMediaIdsJson(json.write(ids));
    }

    /** 产物已托管和已关联到镜头是两个独立的提交点。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void writtenBack(GenerationSubmission submission, long target, String kind, String media) {
        var route = routing(submissions.selectById(submission.id()));
        var p = current(submission.projectId(), "PROJECT", submission.id(), "WRITEBACK");
        if (p.getRevision() != null && p.getRevision() >= submission.revision()) {
            return;
        }
        p.setSubmissionKey(submission.id());
        p.setSubTaskKey(submission.requestId());
        p.setAgentRunId(route.path("prepaidRun").textValue());
        p.setProductionRunId(number(route, "productionRunId"));
        p.setRunEpoch(number(route, "runEpoch"));
        p.setModality(submission.kind().name());
        p.setTargetKind(kind);
        p.setTargetId(target);
        p.setRevision(submission.revision());
        p.setStatus("SUCCEEDED");
        p.setArtifactMediaIdsJson(json.write(List.of(MediaReference.id(media))));
        save(p);
    }

    private JsonNode routing(GenerationSubmissionEntity row) {
        // 旧任务尚未引入路由冻结，仍按真实任务号恢复。
        return row.getRoutingSnapshotJson() == null ? json.object(Map.of())
                : json.read(row.getRoutingSnapshotJson(), JsonNode.class);
    }

    private Long number(JsonNode route, String key) {
        return route.hasNonNull(key) ? route.get(key).longValue() : null;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void audio(AudioTask task, String state, AudioTaskData.Result result) {
        if (task.getProjectId() == null) {
            return;
        }
        var p = current(task.getProjectId(), "AUDIO", task.getId());
        var previous = p.getStatus();
        audioFields(p, task, state, result);
        if (p.getStatus().equals(previous)) {
            return;
        }
        async.enqueue("audio:" + task.getId() + ":" + p.getRevision(), "AUDIO_GENERATION_CHANGED",
                task.getId(), json.write(GenerationOutbox.state(task.getId(), p.getRevision(), p.getStatus())));
        save(p);
    }

    private void audioFields(GenerationSnapshotProjection p, AudioTask task, String state, AudioTaskData.Result result) {
        String status = switch (state) {
            case "COMPLETED" -> "SUCCEEDED";
            case "NO_OUTPUT" -> "FAILED";
            case "INGESTING" -> "RUNNING";
            default -> state;
        };
        p.setSubmissionKey(task.getId());
        p.setSubTaskKey(task.getRequestId());
        p.setProductionRunId(task.getProductionRunId());
        p.setRunEpoch(task.getRunEpoch());
        p.setModality("AUDIO");
        p.setTargetKind(task.getShotId() == null ? "PROJECT" : "SHOT");
        p.setTargetId(task.getShotId() == null ? task.getProjectId() : task.getShotId());
        p.setRevision(p.getRevision() == null ? 1L : Math.incrementExact(p.getRevision()));
        p.setErrorCode("FAILED".equals(status) ? state : null);
        p.setStatus(status);
        p.setArtifactMediaIdsJson(json.write(result == null ? List.of()
                : result.audio().stream().map(MediaReference::id).toList()));
    }

    private GenerationSnapshotProjection current(long project, String source, String job) {
        return current(project, source, job, "GENERATION");
    }

    private GenerationSnapshotProjection current(long project, String source, String job, String stage) {
        var p = projections.selectOne(Wrappers.<GenerationSnapshotProjection>lambdaQuery()
                .eq(GenerationSnapshotProjection::getProjectId, project)
                .eq(GenerationSnapshotProjection::getSource, source)
                .eq(GenerationSnapshotProjection::getJobId, job)
                .eq(GenerationSnapshotProjection::getStage, stage).last("FOR UPDATE"));
        return p == null ? fresh(project, source, job, stage) : p;
    }

    private GenerationSnapshotProjection fresh(long project, String source, String job, String stage) {
        var p = new GenerationSnapshotProjection();
        p.setProjectId(project);
        p.setSource(source);
        p.setJobId(job);
        p.setStage(stage);
        return p;
    }

    private void save(GenerationSnapshotProjection p) {
        p.setUpdatedAt(LocalDateTime.now());
        String status = p.getStatus();
        if (TERMINAL.contains(status)) {
            var payload = view(p);
            payload.put("terminalStatus", status);
            payload.remove("lastEventId");
            var event = events.publishEvent(p.getProjectId(), p.getProductionRunId(),
                    Phase2bEventTypes.MEDIA_GENERATION_TERMINAL, p.getTargetKind(), p.getTargetId(), payload);
            p.setLastEventId(event.id());
        }
        if (p.getId() == null) {
            projections.insert(p);
        } else {
            projections.updateById(p);
        }
    }

    public List<String> artifacts(long project, String agentRun) {
        return projections.selectList(Wrappers.<GenerationSnapshotProjection>lambdaQuery()
                .eq(GenerationSnapshotProjection::getProjectId, project)
                .eq(GenerationSnapshotProjection::getAgentRunId, agentRun)
                .eq(GenerationSnapshotProjection::getSource, "REMOTE")
                .orderByAsc(GenerationSnapshotProjection::getId)).stream()
                .flatMap(row -> List.of(json.read(row.getArtifactMediaIdsJson(), String[].class)).stream())
                .distinct().toList();
    }

    public List<Map<String, Object>> list(long project, Long run) {
        var rows = new ArrayList<>(projections.selectList(Wrappers.<GenerationSnapshotProjection>lambdaQuery()
                .eq(GenerationSnapshotProjection::getProjectId, project)
                .eq(run != null, GenerationSnapshotProjection::getProductionRunId, run)
                .orderByAsc(GenerationSnapshotProjection::getId)));
        var missing = projections.unprojectedSubmissions(project);
        if (!missing.isEmpty()) {
            var seen = new HashSet<String>();
            rows.stream().filter(p -> "REMOTE".equals(p.getSource())).forEach(p -> seen.add(p.getJobId()));
            for (String id : missing) {
                var row = submissions.selectById(id);
                var route = routing(row);
                for (var job : jobs.jobs(id)) {
                    if (seen.add(job.id())) {
                        var p = fresh(project, "REMOTE", job.id(), "GENERATION");
                        remote(p, row, route, job);
                        rows.add(p);
                    }
                }
            }
        }
        for (var task : projections.unprojectedAudio(project)) {
            var p = fresh(project, "AUDIO", task.getId(), "GENERATION");
            audioFields(p, task, task.getState(), task.getResultJson() == null ? null
                    : json.read(task.getResultJson(), AudioTaskData.Result.class));
            rows.add(p);
        }
        return rows.stream().filter(p -> run == null || Objects.equals(run, p.getProductionRunId()))
                .map(this::view).toList();
    }

    private Map<String, Object> view(GenerationSnapshotProjection p) {
        var data = new LinkedHashMap<String, Object>();
        data.put("source", p.getSource());
        data.put("agentRunId", p.getAgentRunId());
        data.put("jobId", p.getJobId());
        data.put("submissionKey", p.getSubmissionKey());
        data.put("subTaskKey", p.getSubTaskKey());
        data.put("productionRunId", p.getProductionRunId());
        data.put("runEpoch", p.getRunEpoch());
        data.put("modality", p.getModality());
        data.put("targetKind", p.getTargetKind());
        data.put("targetId", p.getTargetId());
        data.put("stage", p.getStage());
        data.put("revision", p.getRevision());
        data.put("status", p.getStatus());
        data.put("errorCode", p.getErrorCode());
        data.put("lastEventId", p.getLastEventId());
        data.put("mediaResourceIds", json.read(p.getArtifactMediaIdsJson(), JsonNode.class));
        return data;
    }
}

package com.stonewu.fusion.service.storyboard.retake;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.entity.media.MediaJobEntity;
import com.stonewu.fusion.mapper.media.MediaJobMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardRetakeMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardRetakeMapper.TaskStatus;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.generation.GenerationKind;
import com.stonewu.fusion.service.generation.job.GenerationJobCommands;
import com.stonewu.fusion.service.generation.job.GenerationJobRepository;
import com.stonewu.fusion.service.generation.job.RemoteGenerationJob;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.media.job.MediaJob;
import com.stonewu.fusion.service.media.job.MediaJobRepository;
import com.stonewu.fusion.service.media.model.MediaKind;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.stonewu.fusion.service.storyboard.retake.RetakeDraft.*;
import static com.stonewu.fusion.service.storyboard.retake.RetakeTimeline.*;

@Component
@RequiredArgsConstructor
class RetakeTasks {
    private final GenerationJobRepository generation;
    private final StoryboardRetakeMapper retakes;
    private final GenerationJobCommands commands;
    private final RetakeMedia media;
    private final MediaJobMapper rows;
    private final MediaJobRepository jobs;
    private final CanvasJson json;

    private record Status(String state, Source source, long seconds, long millis) {
    }

    private Map<String, Status> statuses(Scope scope, List<Candidate> candidates) {
        var ids = candidates.stream().map(Candidate::submissionId).filter(Objects::nonNull).toList();
        Map<String, TaskStatus> tasks = ids.isEmpty() ? Map.of()
                : retakes.tasks(scope.projectId(), scope.actor().userId(), ids).stream()
                .collect(Collectors.toMap(TaskStatus::id, Function.identity()));
        var visible = new HashMap<String, Optional<Source>>();
        var result = new HashMap<String, Status>();
        var now = ids.isEmpty() ? null : jobs.now();
        for (var candidate : candidates) {
            long seconds = 0;
            long millis = 0;
            String mediaId;
            if (candidate.submissionId() != null) {
                var task = tasks.get(candidate.submissionId());
                if (task == null) {
                    result.put(candidate.id(), new Status("UNAVAILABLE", null, 0, 0));
                    continue;
                }
                seconds = task.attempts() * candidate.plan().path("seconds").asInt();
                if (task.submittedAt() != null) {
                    var end = RemoteGenerationJob.terminal(task.jobState(), task.permitHeld()) ? task.updatedAt() : now;
                    millis = Duration.between(task.submittedAt(), end).toMillis();
                }
                if (task.cancelled() || !"SUCCEEDED".equals(task.state())) {
                    String state = task.cancelled() ? "CANCELLED" : switch (task.state()) {
                        case "QUEUED", "CANCELLED", "FAILED", "NEEDS_REVIEW", "UNKNOWN_SUBMISSION" -> task.state();
                        default -> "RUNNING";
                    };
                    result.put(candidate.id(), new Status(state, null, seconds, millis));
                    continue;
                }
                if (!MediaReference.managed(task.video())) {
                    result.put(candidate.id(), new Status("UNAVAILABLE", null, seconds, millis));
                    continue;
                }
                mediaId = MediaReference.id(task.video());
            } else {
                mediaId = candidate.source().mediaId();
            }
            var actual = visible.computeIfAbsent(mediaId, id -> media.available(scope, id, MediaKind.VIDEO));
            if (actual.isEmpty() || candidate.source() != null && !actual.get().equals(candidate.source())) {
                result.put(candidate.id(), new Status("UNAVAILABLE", null, seconds, millis));
            } else {
                result.put(candidate.id(), new Status("READY", actual.get(), seconds, millis));
            }
        }
        return result;
    }

    ObjectNode view(Scope scope, RetakeDraft draft) {
        var view = json.object(draft);
        var states = statuses(scope, draft.candidates);
        long total = 0;
        long millis = 0;
        for (var value : view.get("candidates")) {
            var node = (ObjectNode) value;
            var state = states.get(node.get("id").textValue());
            node.remove("submissionId");
            node.put("state", state.state).put("submittedSeconds", state.seconds).put("generationMillis", state.millis);
            if (state.source != null) {
                node.set("source", json.object(state.source));
            } else {
                node.putNull("source");
            }
            total += state.seconds;
            millis += state.millis;
        }
        var past = draft.previews.stream().filter(id -> !id.equals(draft.previewId)).toList();
        long composeMillis = past.isEmpty() ? 0 : retakes.composeMillis(scope.projectId(), scope.actor().userId(), past);
        if (draft.previewId != null) {
            var job = jobs.get(draft.previewId);
            composeMillis += job.checkpoint().path("composeMillis").longValue();
            view.set("preview", json.object(job.view()));
        }
        return view.put("submittedSeconds", total).put("generationMillis", millis).put("composeMillis", composeMillis);
    }

    // 首次选中已生成的候选才解码其原件。同一草稿后续重剪复用已核对的媒体版本和帧数。
    List<Candidate> prepare(Scope scope, RetakeDraft draft, List<String> ids) {
        var candidates = new ArrayList<>(draft.candidates);
        var selected = ids.stream().map(draft::candidate).toList();
        var states = statuses(scope, selected);
        for (var item : selected) {
            String id = item.id();
            var state = states.get(id);
            if (state.source == null) {
                throw new BusinessException("候选尚未就绪或已不可用，请重新选择");
            }
            media.check(scope, state.source(), MediaKind.VIDEO, false);
            if (item.index() == null) {
                var index = media.inspect(scope, state.source);
                draft.index.compatible(index);
                candidates.set(candidates.indexOf(item), new Candidate(id, item.target(), item.inFrame(), state.source,
                        index, item.submissionId(), item.taskId(), item.plan()));
            }
        }
        return candidates;
    }

    void preview(Scope scope, RetakeDraft draft, List<Candidate> candidates, List<Edit> edits, String key) {
        draft.candidates = candidates;
        Map<String, Source> sources = new HashMap<>();
        Map<String, Integer> lengths = new HashMap<>();
        for (var edit : edits) {
            var item = draft.candidate(edit.candidateId());
            if (!item.target().equals(edit.target())) {
                throw new BusinessException("候选仅可用于原选区，请为新区间重新选取素材");
            }
            media.check(scope, item.source(), MediaKind.VIDEO, true);
            sources.put(item.id(), item.source());
            lengths.put(item.id(), item.index().frames());
        }
        media.requireEditableCandidates(scope, sources.values());
        layout("base", draft.work, draft.cuts, edits, lengths);
        var list = new CutList(draft.base, draft.work, draft.cuts, sources, edits);
        var job = new MediaJobEntity();
        job.setId(UUID.randomUUID().toString());
        job.setKind(RetakeProcessor.KIND);
        job.setProjectId(scope.projectId());
        job.setTargetId(scope.shotId());
        job.setTargetVersion(draft.expectedVersion);
        job.setActorUserId(scope.actor().userId());
        job.setRequestId("retake:" + key);
        job.setRequestHash(json.hash(list));
        job.setContextJson(json.write(scope.context()));
        job.setInputJson(json.write(Map.of("cutList", list, "sceneId", scope.sceneId(), "draftId", draft.draftId)));
        job.setCheckpointJson("{}");
        var now = jobs.now();
        job.setCreatedAt(now);
        job.setUpdatedAt(now);
        job.setNextRunAt(now);
        job.setDeadlineAt(now.plusHours(2));
        rows.insert(job);
        draft.edits = edits;
        draft.previewId = job.getId();
        draft.previews.add(job.getId());
    }

    void cancel(Scope scope, RetakeDraft draft, String id) {
        if (draft.previews.contains(id)) {
            if (rows.requestComposeCancel(id) != 1) {
                throw new BusinessException(409, "试剪已结束，请刷新状态");
            }
            return;
        }
        var item = draft.candidates.stream().filter(c -> id.equals(c.taskId())).findFirst()
                .orElseThrow(() -> new BusinessException("当前草稿没有该候选任务"));
        var submission = generation.submission(item.submissionId());
        if (!commands.cancel(GenerationKind.VIDEO, submission.taskId(), scope.actor())) {
            throw new BusinessException(409, "候选任务已结束，请刷新状态");
        }
    }

    Verified verified(Scope scope, RetakeDraft draft, String id) {
        if (!id.equals(draft.previewId) || id.equals(draft.appliedId)) {
            throw new BusinessException(409, "试剪已过期或已应用，请重新试剪");
        }
        MediaJob job = jobs.get(id);
        if (!RetakeProcessor.KIND.equals(job.kind()) || !"SUCCEEDED".equals(job.status()) || job.cancelRequested()
                || !Objects.equals(job.projectId(), scope.projectId()) || !Objects.equals(job.targetId(), scope.shotId())
                || !Objects.equals(job.targetVersion(), draft.expectedVersion) || !job.context().equals(scope.context())
                || !draft.draftId.equals(job.input().path("draftId").textValue())) {
            throw new BusinessException(409, "试剪未通过核验或分镜已变化，请重新试剪");
        }
        var selected = draft.edits.stream().map(edit -> draft.candidate(edit.candidateId()).source()).distinct().toList();
        media.requireEditableCandidates(scope, selected);
        for (var source : selected) {
            media.check(scope, source, MediaKind.VIDEO, true);
        }
        var output = json.read(json.write(job.checkpoint()), Verified.class);
        media.check(scope, output.master(), MediaKind.VIDEO, true);
        media.check(scope, output.preview(), MediaKind.VIDEO, true);
        media.check(scope, output.poster(), MediaKind.IMAGE, true);
        return output;
    }
}

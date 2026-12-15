package com.stonewu.fusion.service.storyboard.retake;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.entity.media.MediaJobEntity;
import com.stonewu.fusion.mapper.media.MediaJobMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.generation.GenerationKind;
import com.stonewu.fusion.service.generation.job.GenerationAttemptRepository;
import com.stonewu.fusion.service.generation.job.GenerationJobCommands;
import com.stonewu.fusion.service.generation.job.GenerationJobException;
import com.stonewu.fusion.service.generation.job.GenerationJobRepository;
import com.stonewu.fusion.service.generation.job.GenerationSubmission;
import com.stonewu.fusion.service.generation.video.VideoGenerationService;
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
import java.util.UUID;

import static com.stonewu.fusion.service.storyboard.retake.RetakeDraft.*;
import static com.stonewu.fusion.service.storyboard.retake.RetakeTimeline.*;

@Component
@RequiredArgsConstructor
class RetakeTasks {
    private final GenerationJobRepository generation;
    private final GenerationAttemptRepository attempts;
    private final GenerationJobCommands commands;
    private final VideoGenerationService videos;
    private final RetakeMedia media;
    private final MediaJobMapper rows;
    private final MediaJobRepository jobs;
    private final CanvasJson json;

    private record Status(String state, Source source, long seconds, long millis) {
    }

    private Status status(Scope scope, Candidate candidate) {
        Source source = candidate.source();
        long seconds = 0;
        long millis = 0;
        if (candidate.submissionId() != null) {
            GenerationSubmission submission;
            try {
                submission = generation.submission(candidate.submissionId());
            } catch (GenerationJobException failure) {
                if (failure.getCode() == 404) {
                    return new Status("UNAVAILABLE", null, 0, 0);
                }
                throw failure;
            }
            if (!Objects.equals(submission.projectId(), scope.projectId()) || submission.userId() != scope.actor().userId()) {
                throw new BusinessException(403, "候选任务不属于当前项目或用户");
            }
            var job = generation.jobs(submission.id()).getFirst();
            var sent = attempts.forJob(job.id()).stream().filter(GenerationAttemptRepository.Summary::submitted).toList();
            seconds = (long) sent.size() * candidate.plan().path("seconds").asInt();
            if (!sent.isEmpty()) {
                millis = Duration.between(sent.getFirst().submittedAt(), job.terminal() ? job.updatedAt() : jobs.now()).toMillis();
            }
            if (submission.cancelRequested() || !"SUCCEEDED".equals(submission.state())) {
                String state = submission.cancelRequested() ? "CANCELLED" : switch (submission.state()) {
                    case "QUEUED", "CANCELLED", "FAILED", "NEEDS_REVIEW", "UNKNOWN_SUBMISSION" -> submission.state();
                    default -> "RUNNING";
                };
                return new Status(state, null, seconds, millis);
            }
            var items = videos.listItems(submission.taskId());
            if (items.size() != 1 || !MediaReference.managed(items.getFirst().getVideoUrl())) {
                return new Status("UNAVAILABLE", null, seconds, millis);
            }
            var actual = media.available(scope, MediaReference.id(items.getFirst().getVideoUrl()), MediaKind.VIDEO);
            if (actual.isEmpty() || source != null && !actual.get().equals(source)) {
                return new Status("UNAVAILABLE", null, seconds, millis);
            }
            source = actual.get();
        } else if (media.available(scope, source.mediaId(), MediaKind.VIDEO).filter(source::equals).isEmpty()) {
            return new Status("UNAVAILABLE", null, 0, 0);
        }
        return new Status("READY", source, seconds, millis);
    }

    ObjectNode view(Scope scope, RetakeDraft draft) {
        var view = json.object(draft);
        var candidates = view.putArray("candidates");
        long total = 0;
        long millis = 0;
        for (var item : draft.candidates) {
            var state = status(scope, item);
            var node = json.object(item);
            node.remove("submissionId");
            node.put("state", state.state).put("submittedSeconds", state.seconds).put("generationMillis", state.millis);
            if (state.source != null) {
                node.set("source", json.object(state.source));
            } else {
                node.putNull("source");
            }
            candidates.add(node);
            total += state.seconds;
            millis += state.millis;
        }
        long composeMillis = 0;
        for (String id : draft.previews) {
            var job = jobs.get(id);
            composeMillis += job.checkpoint().path("composeMillis").longValue();
            if (id.equals(draft.previewId)) {
                view.set("preview", json.object(job.view()));
            }
        }
        return view.put("submittedSeconds", total).put("generationMillis", millis).put("composeMillis", composeMillis);
    }

    // 首次选中已生成的候选才解码其原件。同一草稿后续重剪复用已核对的媒体版本和帧数。
    List<Candidate> prepare(Scope scope, RetakeDraft draft, List<String> ids) {
        var candidates = new ArrayList<>(draft.candidates);
        for (String id : ids) {
            Candidate item = draft.candidate(id);
            var state = status(scope, item);
            if (state.source == null) {
                throw new BusinessException("候选尚未就绪或已不可用，请重新选择");
            }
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
        for (var edit : draft.edits) {
            media.check(scope, draft.candidate(edit.candidateId()).source(), MediaKind.VIDEO, true);
        }
        var output = json.read(json.write(job.checkpoint()), Verified.class);
        media.check(scope, output.master(), MediaKind.VIDEO, true);
        media.check(scope, output.preview(), MediaKind.VIDEO, true);
        media.check(scope, output.poster(), MediaKind.IMAGE, true);
        return output;
    }
}

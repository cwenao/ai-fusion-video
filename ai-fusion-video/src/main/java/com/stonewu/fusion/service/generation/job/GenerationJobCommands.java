package com.stonewu.fusion.service.generation.job;

import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.stonewu.fusion.entity.generation.GenerationSubmissionEntity;
import com.stonewu.fusion.entity.generation.RemoteGenerationJobEntity;
import com.stonewu.fusion.service.generation.GenerationTasks;
import com.stonewu.fusion.mapper.generation.GenerationItemStateMapper;
import com.stonewu.fusion.mapper.generation.GenerationSubmissionMapper;
import com.stonewu.fusion.mapper.generation.RemoteGenerationJobMapper;
import com.stonewu.fusion.mapper.project.ProjectMapper;
import com.stonewu.fusion.mapper.generation.GenerationAttemptMapper;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.generation.GenerationExecutionContexts;
import com.stonewu.fusion.service.generation.GenerationKind;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class GenerationJobCommands {
    private final ChargeLedgerService charges;
    private final GenerationTasks tasks;
    private final GenerationItemStateMapper itemStates;
    private final GenerationSubmissionMapper submissions;
    private final RemoteGenerationJobMapper remoteJobs;
    private final ProjectMapper projects;
    private final GenerationAttemptMapper attemptRows;
    private final GenerationJobRepository jobs;
    private final GenerationJobLifecycle lifecycle;
    private final GenerationAttemptRepository attempts;
    private final GenerationExecutionContexts access;
    private final GenerationOutbox outbox;
    private final GenerationReviewPolicy policy;

    @CacheEvict(value = {"imageTask", "videoTask", "imageItems", "videoItems"}, allEntries = true)
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public boolean cancel(GenerationKind kind, long taskId, CanvasActor actor) {
        charges.lockDispatch();
        var submission = jobs.byTask(kind, taskId).orElseThrow(() ->
                new GenerationJobException(409, "GENERATION_LEGACY_RECORD",
                        "此历史任务缺少可恢复执行记录，不能推断远端已取消"));
        control(submission, actor, true);
        submission = jobs.submission(submission.id());
        if (submission.cancelRequested() || jobs.jobs(submission.id()).stream()
                .allMatch(RemoteGenerationJob::terminal)) {
            return false;
        }
        submissions.update(new LambdaUpdateWrapper<GenerationSubmissionEntity>()
                .eq(GenerationSubmissionEntity::getId, submission.id())
                .set(GenerationSubmissionEntity::getCancelRequested, true));
        remoteJobs.requestCancellation(submission.id());
        for (var job : jobs.jobs(submission.id())) {
            if (job.phase().equals("NEW") && !job.state().equals("RUNNING") && !job.terminal()) {
                remoteJobs.cancelQueued(job.id());
                charges.releaseUnsent(job.id());
                for (long itemId : job.itemIds()) {
                    itemStates.failPending(kind, itemId, "已取消排队");
                }
            }
        }
        lifecycle.aggregate(submission.id());
        return true;
    }

    @CacheEvict(value = {"imageTask", "videoTask", "imageItems", "videoItems"}, allEntries = true)
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void review(String jobId, Review decision, CanvasActor actor) {
        charges.lockDispatch();
        var before = jobs.get(jobId);
        var submission = jobs.submission(before.submissionId());
        control(submission, actor, false);
        remoteJobs.lock(jobId);
        var job = jobs.get(jobId);
        if (decision.action() == null) {
            throw GenerationJobException.invalid("请选择处理操作");
        }
        if (job.revision() != decision.expectedRevision()) {
            throw new GenerationJobException(409, "GENERATION_VERSION_CONFLICT", "任务状态已变化，请重新核对");
        }
        if (!job.requiresReview() && !job.state().equals("FAILED")) {
            throw GenerationJobException.invalid("当前任务不能重新保存结果");
        }
        if (decision.note() == null || decision.note().isBlank() || decision.note().length() > 2000) {
            throw GenerationJobException.invalid("处理说明不能为空且不能超过 2000 字符");
        }
        attemptRows.lockHistory(jobId);
        var history = attempts.forJob(jobId);
        if (!policy.allowed(job, history).contains(decision.action())) {
            throw GenerationJobException.invalid("当前无法重新保存结果，请刷新任务状态");
        }
        remoteJobs.retryIngest(jobId);
        resume(submission, job, actor, decision.action().name(), decision.note());
    }

    public enum Recovery {
        RECHECK, RECEIVE_LATE, RETRY_INGEST
    }

    // 仅供制作台按已绑定的单条视频调用。禁止由客户端指定供应商任务号或提交新请求。
    @CacheEvict(value = {"videoTask", "videoItems"}, allEntries = true)
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void recoverVideo(String submissionId, long project, CanvasActor actor, long expectedRevision,
                             Recovery action) {
        charges.lockDispatch();
        var submission = jobs.submission(submissionId);
        if (submission.kind() != GenerationKind.VIDEO || !Objects.equals(submission.projectId(), project)
                || !Objects.equals(submission.teamId(), actor.teamId())) {
            throw new GenerationJobException(403, "GENERATION_CONTROL_DENIED", "请核对候选所属项目");
        }
        control(submission, actor, false);
        var children = jobs.jobs(submissionId);
        if (children.size() != 1) {
            throw GenerationJobException.invalid("只能核对单条视频的回执");
        }
        String id = children.getFirst().id();
        if (action == Recovery.RECHECK) {
            jobs.reserveRecheck(submission.apiConfigId(), id, expectedRevision);
        }
        remoteJobs.lock(id);
        var job = jobs.get(id);
        if (job.revision() != expectedRevision || !job.phase().equals("FINISHED")) {
            throw new GenerationJobException(409, "GENERATION_VERSION_CONFLICT", "回片状态已变化，请刷新后再核对");
        }
        attemptRows.lockHistory(id);
        String note;
        switch (action) {
            case RECHECK -> {
                if (!canRecheck(job)) {
                    throw GenerationJobException.invalid("尚未取得可查询的回执，请联系管理员核对任务");
                }
                remoteJobs.recheck(id);
                note = "按原提交核对回片";
            }
            case RECEIVE_LATE -> {
                if (!job.state().equals("CANCELLED") || !job.cancelRequested() || !job.received()) {
                    throw GenerationJobException.invalid("此候选没有可接收的迟到回片");
                }
                // 只重开原结果的转存。保留发送取消的事实和制作流水。
                submissions.update(new LambdaUpdateWrapper<GenerationSubmissionEntity>()
                        .eq(GenerationSubmissionEntity::getId, submissionId)
                        .set(GenerationSubmissionEntity::getCancelRequested, false));
                remoteJobs.update(new LambdaUpdateWrapper<RemoteGenerationJobEntity>()
                        .eq(RemoteGenerationJobEntity::getId, id)
                        .set(RemoteGenerationJobEntity::getCancelRequested, false));
                remoteJobs.retryIngest(id);
                note = "发起人确认接收取消后的回片";
            }
            case RETRY_INGEST -> {
                if (!policy.allowed(job, attempts.forJob(id)).contains(Action.RETRY_INGEST)) {
                    throw GenerationJobException.invalid("此回片无法重试转存");
                }
                remoteJobs.retryIngest(id);
                note = "重试原回片转存";
            }
            default -> throw GenerationJobException.invalid("请选择回片处理方式");
        }
        resume(submission, job, actor, action.name(), note);
    }

    public boolean canRecheck(RemoteGenerationJob job) {
        if (!job.state().equals("UNKNOWN_SUBMISSION") || job.activeAttemptId() == null) {
            return false;
        }
        var original = attempts.get(job.activeAttemptId());
        return original.jobId().equals(job.id()) && original.submitted() && original.resolution() == null
                && (original.acknowledged() || original.providerTaskId() != null
                && original.providerTaskId().equals(job.providerTaskId()));
    }

    private void resume(GenerationSubmission submission, RemoteGenerationJob job, CanvasActor actor,
                        String action, String note) {
        for (long itemId : job.itemIds()) {
            if (itemStates.resetFailed(submission.kind(), itemId) != 1) {
                throw GenerationJobException.fenced();
            }
        }
        lifecycle.aggregate(submission.id());
        long revision = jobs.submission(submission.id()).revision();
        outbox.enqueue("generation-review:" + job.id() + ":" + revision, "GENERATION_CHANGED", submission.id(),
                Map.of("submissionId", submission.id(), "revision", revision, "jobId", job.id(), "action", action,
                        "actorUserId", actor.userId(), "note", note));
    }

    private void control(GenerationSubmission submission, CanvasActor actor, boolean cancelling) {
        access.requireRead(submission.kind(), submission.taskId(), actor);
        if (submission.userId() != actor.userId()) {
            throw new GenerationJobException(403, "GENERATION_CONTROL_DENIED", "只能操作自己发起的生成任务");
        }
        if (submission.projectId() != null) {
            projects.lock(submission.projectId());
            if (cancelling) {
                // 全局槽已阻止新预占，先锁预算池和运行，再锁任务并按最新状态决定是否释放。
                var ids = jobs.jobs(submission.id()).stream().map(RemoteGenerationJob::id).toList();
                charges.lockReservedForCancellation(submission.projectId(), ids);
            }
        }
        tasks.lock(submission.kind(), submission.taskId());
        submissions.lock(submission.id());
    }

    public enum Action {RETRY_INGEST}

    public record Review(long expectedRevision, Action action, String note) {
    }
}

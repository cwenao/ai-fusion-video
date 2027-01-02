package com.stonewu.fusion.service.generation.audio;

import com.stonewu.fusion.service.supervision.HealthReviewBoundary;
import com.stonewu.fusion.mapper.supervision.ProjectBudgetMapper;
import com.stonewu.fusion.service.supervision.SupervisionException;
import java.util.Map;
import com.stonewu.fusion.service.supervision.phase5a.ProviderHealthWindow;
import com.stonewu.fusion.service.supervision.ShotExecutionCompiler;
import org.springframework.beans.factory.annotation.Autowired;
import com.stonewu.fusion.service.supervision.FormalAdmissionService;
import com.stonewu.fusion.service.generation.job.GenerationSnapshots;
import com.stonewu.fusion.service.supervision.DispatchGuard;
import com.stonewu.fusion.service.supervision.ArtifactPurpose;
import com.stonewu.fusion.service.mcp.McpProjectCredentials;
import org.springframework.beans.factory.ObjectProvider;
import com.stonewu.fusion.service.supervision.kernel.RunEpochService;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.entity.generation.AudioTask;
import com.stonewu.fusion.mapper.generation.AudioTaskMapper;
import com.stonewu.fusion.mapper.ai.AiModelMapper;
import com.stonewu.fusion.mapper.execution.ExecutionCoordinationMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.entity.ai.AiModel;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

@Repository
@RequiredArgsConstructor
public class AudioTaskRepository {
    @Autowired
    private ShotExecutionCompiler executionCompiler;

    private final HealthReviewBoundary healthReview;
    private final ProjectBudgetMapper budgets;
    private final DialogueAuditions auditions;

    public AudioTask original(long project, long shot, CanvasActor actor) {
        var task = tasks.selectOne(new LambdaQueryWrapper<AudioTask>()
                .eq(AudioTask::getProjectId, project).eq(AudioTask::getShotId, shot)
                .eq(AudioTask::getPurpose, ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT.name())
                .orderByDesc(AudioTask::getCreateTime).last("LIMIT 1"));
        if (task == null || !Objects.equals(task.getUserId(), actor.userId())
                || !Objects.equals(task.getTeamId(), actor.teamId()) || task.getOutputJson() != null) {
            throw new SupervisionException(409, "DIALOGUE_RETRY_STALE", "请核对原镜头配音订单", Map.of());
        }
        return task;
    }

    public void bindCast(AudioTask task, ShotExecutionCompiler.Compilation compiled, AudioTaskData.Input input) {
        task.setVoiceCastId(DialogueAuditions.cast(compiled, input.voice()));
        task.setEpisodeId(admission.owned(task.getProjectId(), task.getShotId()).getStoryboardEpisodeId());
    }

    public void validateRetry(AudioTask task, AudioTask original) {
        var input = json.read(task.getInputJson(), AudioTaskData.Input.class);
        var old = json.read(original.getInputJson(), AudioTaskData.Input.class);
        if (!Objects.equals(old.compiledDigest(), input.compiledDigest())
                || !Objects.equals(task.getEpisodeId(), original.getEpisodeId()) && original.getEpisodeId() != null
                || !Objects.equals(task.getVoiceCastId(), original.getVoiceCastId()) && original.getVoiceCastId() != null) {
            throw new BusinessException(409, "镜头或声线已变化，请重新提交");
        }
        auditions.bindRetry(task, original, input);
        task.setMcpCredentialId(original.getMcpCredentialId());
        auditions.require(task, json.read(task.getInputJson(), AudioTaskData.Input.class));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    @CacheEvict(value = "audioGenerationTasks", allEntries = true)
    public String retry(AudioTask task) {
        charges.lockDispatch();
        requireAudition(task, json.read(task.getInputJson(), AudioTaskData.Input.class));
        insert(task);
        charges.reserve(charges.audioIntent(task.getProjectId(), task.getId(), "dialogue:" + task.getShotId(),
                task.getUserId(), task.getProductionRunId(), task.getRunEpoch(),
                json.read(task.getModelSnapshotJson(), AiModel.class),
                budgets.ensurePool(task.getProjectId()).getAudioQuoteUpperBound()), null);
        return task.getId();
    }

    private final ProviderHealthWindow health;
    private final GenerationSnapshots snapshots;
    private final FormalAdmissionService admission;
    private final DispatchGuard guard;
    private final ObjectProvider<McpProjectCredentials> credentials;
    private final ChargeLedgerService charges;
    private final AudioTaskMapper tasks;
    private final ExecutionCoordinationMapper coordination;
    private final CanvasJson json;
    private final AiModelMapper models;

    @Transactional
    @CacheEvict(value = "audioGenerationTasks", allEntries = true)
    public void insert(AudioTask task) {
        charges.lockDispatch();
        LocalDateTime now = coordination.now();
        task.setCreateTime(now);
        task.setUpdateTime(now);
        task.setNextPollAt(now);
        task.setDeadlineAt(now.plusMinutes(15));
        if (task.getProjectId() != null) {
            healthReview.observe(task.getProjectId(), "DIALOGUE", json.read(task.getInputJson(), AudioTaskData.Input.class).text());
        }
        tasks.insert(task);
        snapshots.audio(task, task.getState(), null);
    }

    public AudioTask findRequest(long userId, String requestId) {
        return tasks.selectOne(new LambdaQueryWrapper<AudioTask>()
                .eq(AudioTask::getUserId, userId).eq(AudioTask::getRequestId, requestId));
    }

    public AudioTask owned(String id, CanvasActor actor) {
        var task = tasks.selectById(id);
        if (task == null || task.getUserId() != actor.userId() || !Objects.equals(task.getTeamId(), actor.teamId())) {
            throw new BusinessException(404, "音频生成记录不存在");
        }
        return task;
    }

    public List<AudioTask> recent(CanvasActor actor) {
        var ids = tasks.selectPage(new Page<>(1, 30, false), new LambdaQueryWrapper<AudioTask>()
                .select(AudioTask::getId)
                .eq(AudioTask::getUserId, actor.userId())
                .eq(actor.teamId() != null, AudioTask::getTeamId, actor.teamId())
                .isNull(actor.teamId() == null, AudioTask::getTeamId)
                .orderByDesc(AudioTask::getCreateTime)).getRecords().stream().map(AudioTask::getId).toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        var records = tasks.selectByIds(ids).stream().collect(Collectors.toMap(AudioTask::getId, Function.identity()));
        return ids.stream().map(records::get).toList();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    @CacheEvict(value = "audioGenerationTasks", allEntries = true)
    public Optional<AudioTask> claim(String owner) {
        charges.lockDispatch();
        LocalDateTime now = coordination.now();
        var expired = tasks.selectOne(new LambdaQueryWrapper<AudioTask>()
                .eq(AudioTask::getState, "RUNNING").lt(AudioTask::getLeaseUntil, now)
                .isNull(AudioTask::getOutputJson).isNotNull(AudioTask::getProjectId)
                .orderByAsc(AudioTask::getLeaseUntil).last("LIMIT 1 FOR UPDATE"));
        if (expired != null) {
            tasks.update(null, new LambdaUpdateWrapper<AudioTask>().eq(AudioTask::getId, expired.getId())
                    .set(AudioTask::getLeaseOwner, owner).set(AudioTask::getLeaseUntil, now.plusMinutes(2)));
            expired.setLeaseOwner(owner);
            expired.setState("VERIFYING");
            return Optional.of(expired);
        }
        // 未收到结果时不重发付费请求；已经接收的响应可以继续解析和保存。
        tasks.update(null, new LambdaUpdateWrapper<AudioTask>().eq(AudioTask::getState, "RUNNING")
                .lt(AudioTask::getLeaseUntil, now)
                .isNull(AudioTask::getOutputJson)
                .set(AudioTask::getState, "UNKNOWN")
                .set(AudioTask::getErrorMessage, "调用已中断，结果待确认，请检查供应商记录后再试"));
        tasks.update(null, new LambdaUpdateWrapper<AudioTask>().eq(AudioTask::getState, "RUNNING")
                .lt(AudioTask::getLeaseUntil, now).isNotNull(AudioTask::getOutputJson)
                .set(AudioTask::getState, "INGESTING").set(AudioTask::getNextPollAt, now));
        var candidates = tasks.selectPage(new Page<>(1, 20, false), new LambdaQueryWrapper<AudioTask>()
                .select(AudioTask::getId)
                .in(AudioTask::getState, "QUEUED", "INGESTING").le(AudioTask::getNextPollAt, now)
                .orderByAsc(AudioTask::getNextPollAt)).getRecords();
        for (var candidate : candidates) {
            var task = tasks.selectById(candidate.getId());
            if (task.getDeadlineAt().isBefore(now)) {
                charges.releaseUnsent(task.getId());
                snapshots.audio(task, "FAILED", null);
                tasks.update(null, new LambdaUpdateWrapper<AudioTask>().eq(AudioTask::getId, task.getId())
                        .set(AudioTask::getState, "FAILED")
                        .set(AudioTask::getErrorMessage, "任务超过等待时限，请到供应商查看结果"));
                continue;
            }
            AiModel model = models.selectById(task.getModelId());
            if ("QUEUED".equals(task.getState()) && (model == null || !Integer.valueOf(1).equals(model.getStatus()))) {
                charges.releaseUnsent(task.getId());
                snapshots.audio(task, "FAILED", null);
                tasks.update(null, new LambdaUpdateWrapper<AudioTask>().eq(AudioTask::getId, task.getId())
                        .set(AudioTask::getState, "FAILED").set(AudioTask::getErrorMessage, "模型已停用，请选择其他模型"));
                continue;
            }
            if ("QUEUED".equals(task.getState()) && model != null && model.getMaxConcurrency() != null && model.getMaxConcurrency() > 0) {
                long active = tasks.selectCount(new LambdaQueryWrapper<AudioTask>()
                        .eq(AudioTask::getModelId, task.getModelId()).isNull(AudioTask::getOutputJson)
                        .eq(AudioTask::getState, "RUNNING"));
                if (active >= model.getMaxConcurrency()) {
                    tasks.update(null, new LambdaUpdateWrapper<AudioTask>().eq(AudioTask::getId, task.getId())
                            .set(AudioTask::getNextPollAt, now.plusSeconds(1)));
                    continue;
                }
            }
            tasks.update(null, new LambdaUpdateWrapper<AudioTask>().eq(AudioTask::getId, task.getId())
                    .set(AudioTask::getState, "RUNNING").set(AudioTask::getLeaseOwner, owner)
                    .set(AudioTask::getLeaseUntil, now.plusMinutes(2)).set(AudioTask::getUpdateTime, now));
            task.setLeaseOwner(owner);
            task.setState("RUNNING");
            snapshots.audio(task, "RUNNING", null);
            return Optional.of(task);
        }
        return Optional.empty();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = RunEpochService.Held.class)
    public void beginDialogue(AudioTask task, AudioTaskData.Input input) {
        charges.lockDispatch();
        guard.requireOpen();
        auditions.require(task, input);
        credentials.getObject().recheckPrincipal(task.getMcpCredentialId(), task.getProjectId(),
                new CanvasActor(task.getUserId(), task.getTeamId()), true);
        var shot = ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT.name().equals(task.getPurpose())
                ? admission.require(task.getProjectId(), task.getShotId())
                : admission.owned(task.getProjectId(), task.getShotId());
        if (!shot.getVersion().equals(task.getShotVersion()) || !input.text().equals(shot.getDialogue())) {
            throw new BusinessException("镜头台词已变更，请重新提交");
        }
        var compiled = executionCompiler.compile(task.getProjectId(), task.getShotId(), false);
        if (!compiled.compiledDigest().equals(input.compiledDigest())) {
            throw new IllegalStateException("声线已变更，请重新提交配音");
        }
        executionCompiler.record(compiled, "TTS", List.of(task.getModelId(), input));
        charges.begin(task.getId());
        snapshots.audio(task, "SUBMITTING", null);
        var current = tasks.selectOne(new LambdaQueryWrapper<AudioTask>().eq(AudioTask::getId, task.getId())
                .eq(AudioTask::getState, "RUNNING").eq(AudioTask::getLeaseOwner, task.getLeaseOwner())
                .ge(AudioTask::getLeaseUntil, coordination.now()).last("FOR UPDATE"));
        if (current == null) {
            throw new BusinessException(409, "任务执行已停止");
        }
    }

    public void acquire(AudioTask task, AudioTaskData.Input input) {
        health.acquire(task.getApiConfigId(), input.text());
    }

    public void outcome(AudioTask task, Throwable error) {
        health.outcome(task.getApiConfigId(), error);
    }

    public void requireAudition(AudioTask task, AudioTaskData.Input input) {
        auditions.require(task, input);
        health.checkChannel(task.getApiConfigId());
    }

    @Transactional
    @CacheEvict(value = "audioGenerationTasks", allEntries = true)
    public void defer(AudioTask task, int seconds, boolean sent) {
        charges.lockDispatch();
        var now = coordination.now();
        var next = now.plusSeconds(seconds);
        if (next.isAfter(task.getDeadlineAt())) {
            next = task.getDeadlineAt();
        }
        // 已进入传输的任务只续至查单时点，不能重新进入 QUEUED。
        tasks.update(null, active(task).set(AudioTask::getState, sent ? "RUNNING" : "QUEUED")
                .set(AudioTask::getLeaseOwner, null).set(AudioTask::getLeaseUntil, sent ? next : null)
                .set(AudioTask::getNextPollAt, next).set(AudioTask::getUpdateTime, now));
    }

    public void assertActive(AudioTask task) {
        var current = tasks.selectById(task.getId());
        if (current == null || !"RUNNING".equals(current.getState())
                || !Objects.equals(task.getLeaseOwner(), current.getLeaseOwner())
                || current.getLeaseUntil().isBefore(coordination.now())) {
            throw new BusinessException(409, "任务执行已停止");
        }
    }

    public void heartbeat(AudioTask task) {
        tasks.update(null, active(task).set(AudioTask::getLeaseUntil, coordination.now().plusMinutes(2)));
    }

    @CacheEvict(value = "audioGenerationTasks", allEntries = true)
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void received(AudioTask task, AudioTaskData.Received output) {
        charges.lockDispatch();
        if (task.getProjectId() != null) {
            charges.accepted(task.getId());
        }
        var now = coordination.now();
        if (tasks.update(null, active(task).set(AudioTask::getState, "INGESTING")
                .set(AudioTask::getOutputJson, json.write(output)).set(AudioTask::getNextPollAt, now)
                .set(AudioTask::getLeaseOwner, null).set(AudioTask::getLeaseUntil, null)
                .set(AudioTask::getUpdateTime, now)) != 1) {
            throw new BusinessException(409, "音频任务租约已失效");
        }
        snapshots.audio(task, "INGESTING", null);
    }

    @CacheEvict(value = "audioGenerationTasks", allEntries = true)
    @Transactional
    public void retrySave(String id, CanvasActor actor) {
        charges.lockDispatch();
        var task = owned(id, actor);
        int changed = tasks.update(null, new LambdaUpdateWrapper<AudioTask>()
                .eq(AudioTask::getId, id).eq(AudioTask::getState, "FAILED")
                .isNotNull(AudioTask::getOutputJson).set(AudioTask::getState, "INGESTING")
                .set(AudioTask::getNextPollAt, coordination.now())
                .set(AudioTask::getDeadlineAt, coordination.now().plusMinutes(15))
                .set(AudioTask::getErrorMessage, null));
        if (changed != 1) {
            throw new BusinessException("当前任务没有待保存的输出，请刷新后重试");
        }
        snapshots.audio(task, "INGESTING", null);
    }

    @CacheEvict(value = "audioGenerationTasks", allEntries = true)
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void finish(AudioTask task, String state, AudioTaskData.Result result, String error) {
        charges.lockDispatch();
        boolean isolated = task.getProductionRunId() != null && result != null && charges.isolate(task.getId(), result);
        if (isolated) {
            state = "FAILED";
            result = null;
            error = "批次已切换，音频已隔离";
        }
        if (task.getShotId() != null) {
            assertActive(task);
        }
        if (task.getProjectId() != null && task.getOutputJson() == null && !"COMPLETED".equals(state)) {
            charges.freezeUnknown(task.getId());
            charges.releaseUnsent(task.getId());
        }
        if (tasks.update(null, active(task).set(AudioTask::getState, state)
                .set(isolated || "COMPLETED".equals(state), AudioTask::getOutputJson, null)
                .set(AudioTask::getResultJson, result == null ? null : json.write(result))
                .set(AudioTask::getErrorMessage, error).set(AudioTask::getLeaseOwner, null)
                .set(AudioTask::getLeaseUntil, null).set(AudioTask::getUpdateTime, coordination.now())) != 1) {
            // 独立任务失效回调沿用原有丢弃语义。项目任务须回滚同事务内的隔离与账务操作。
            if (task.getProjectId() != null) {
                throw new BusinessException(409, "音频任务租约已失效");
            }
            return;
        }
        snapshots.audio(task, state, result);
    }

    private LambdaUpdateWrapper<AudioTask> active(AudioTask task) {
        return new LambdaUpdateWrapper<AudioTask>().eq(AudioTask::getId, task.getId())
                .eq(AudioTask::getState, "RUNNING").eq(AudioTask::getLeaseOwner, task.getLeaseOwner())
                .ge(AudioTask::getLeaseUntil, coordination.now());
    }
}

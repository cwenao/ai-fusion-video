package com.stonewu.fusion.service.supervision.kernel;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.dao.DuplicateKeyException;
import java.util.Objects;
import com.stonewu.fusion.service.generation.ProjectGenerationScope;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.supervision.DispatchPlan;
import com.stonewu.fusion.mapper.supervision.DispatchPlanMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
import com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class DispatchQueue {
    private final DispatchPlanMapper plans;
    private final ReactiveEventOutboxService events;
    private final CanvasJson json;
    private final ChargeLedgerService charges;

    public String enqueueGeneration(String job, CanvasActor actor, Object payload, ProjectGenerationScope scope) {
        return enqueue("MCP_GENERATION", job, scope.projectId(), actor, payload, payload, 0,
                scope.productionRunId(), scope.runEpoch());
    }

    public String enqueueRetry(String job, long project, CanvasActor actor, Object business, Object sealed, long delayMs) {
        return enqueue("PROVIDER_RETRY", job, project, actor, business, sealed, delayMs, null, null);
    }

    private String enqueue(String kind, String job, long project, CanvasActor actor, Object business, Object payload,
                           long delayMs, Long runId, Long epoch) {
        String digest = json.hash(business);
        var existing = find(job);
        if (existing != null) {
            return replay(existing, kind, project, actor, digest);
        }
        var plan = new DispatchPlan();
        plan.setKind(kind);
        plan.setJobId(job);
        plan.setProjectId(project);
        plan.setActorId(actor.userId());
        plan.setTeamId(actor.teamId());
        plan.setPayloadJson(json.write(payload));
        plan.setBusinessDigest(digest);
        plan.setProductionRunId(runId);
        plan.setRunEpoch(epoch);
        plan.setStatus("QUEUED");
        plan.setNextRetryAt(LocalDateTime.now().plusNanos(Math.multiplyExact(delayMs, 1000000L)));
        try {
            plans.insert(plan);
        } catch (DuplicateKeyException race) {
            return replay(find(job), kind, project, actor, digest);
        }
        return job;
    }

    private String replay(DispatchPlan plan, String kind, long project, CanvasActor actor, String digest) {
        if (!plan.getKind().equals(kind) || plan.getProjectId() != project
                || plan.getActorId() != actor.userId() || !Objects.equals(plan.getTeamId(), actor.teamId())
                || !digest.equals(plan.getBusinessDigest())) {
            throw SupervisionException.requestConflict(plan.getJobId(), kind);
        }
        return plan.getJobId();
    }

    // 覆盖受理后才被取消、切代、失败或跳过的目标。逐笔短事务只归还剩余预扣。
    @Scheduled(fixedDelay = 5000)
    public void releaseTerminalCredits() {
        for (var credit : plans.refundableCredits()) {
            charges.releaseUnallocated(credit.getProjectId(), credit.getRunId());
        }
    }

    public DispatchPlan find(String job) {
        return plans.selectOne(Wrappers.<DispatchPlan>lambdaQuery().eq(DispatchPlan::getJobId, job));
    }

    // 过期领取可在本事务内直接终结并退款。先进入共享配置屏障，再按计划行锁和领取编号隔离迟到提交。
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public DispatchPlan claim(String kind) {
        charges.lockDispatch();
        var now = LocalDateTime.now();
        var plan = plans.selectOne(Wrappers.<DispatchPlan>lambdaQuery().eq(DispatchPlan::getKind, kind)
                .in(DispatchPlan::getStatus, "QUEUED", "CLAIMED").le(DispatchPlan::getNextRetryAt, now)
                .orderByAsc(DispatchPlan::getNextRetryAt).last("LIMIT 1 FOR UPDATE SKIP LOCKED"));
        if (plan != null) {
            if ("CLAIMED".equals(plan.getStatus())) {
                retryLocked(plan);
                return null;
            }
            plan.setAttemptCount(plan.getAttemptCount() + 1);
            plan.setStatus("CLAIMED");
            plan.setClaimToken(UUID.randomUUID().toString());
            plan.setNextRetryAt(now.plusMinutes(3));
            plans.updateById(plan);
        }
        return plan;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void retry(DispatchPlan plan) {
        charges.lockDispatch();
        retryLocked(plan);
    }

    private void retryLocked(DispatchPlan plan) {
        if (plan.getAttemptCount() >= plan.getMaxAttempts()) {
            finishLocked(plan, null);
            return;
        }
        long delay = 1L << Math.min(8, plan.getAttemptCount() - 1);
        plans.update(null, Wrappers.<DispatchPlan>lambdaUpdate()
                .eq(DispatchPlan::getId, plan.getId()).eq(DispatchPlan::getStatus, "CLAIMED")
                .eq(DispatchPlan::getClaimToken, plan.getClaimToken())
                .set(DispatchPlan::getStatus, "QUEUED").set(DispatchPlan::getClaimToken, null)
                .set(DispatchPlan::getNextRetryAt, LocalDateTime.now().plusSeconds(delay)));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void finish(DispatchPlan plan, String result) {
        charges.lockDispatch();
        finishLocked(plan, result);
    }

    private void finishLocked(DispatchPlan plan, String result) {
        String status = result == null ? "FAILED" : "ACCEPTED";
        int written = plans.update(null, Wrappers.<DispatchPlan>lambdaUpdate()
                .eq(DispatchPlan::getId, plan.getId()).eq(DispatchPlan::getClaimToken, plan.getClaimToken())
                .eq(DispatchPlan::getStatus, "CLAIMED").set(DispatchPlan::getStatus, status)
                .set(DispatchPlan::getResultId, result));
        if (written == 1) {
            if (result == null && "MCP_GENERATION".equals(plan.getKind())) {
                charges.releaseUnallocated(plan.getProjectId(), plan.getJobId());
            }
            events.publishEvent(plan.getProjectId(), plan.getProductionRunId(), Phase2bEventTypes.DISPATCH_PLAN_SETTLED,
                    "dispatchPlan", plan.getId(), Map.of("jobId", plan.getJobId(), "status", status,
                            "resultId", result == null ? "" : result));
        }
    }
}

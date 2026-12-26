package com.stonewu.fusion.service.supervision.kernel;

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

    public String enqueue(String kind, String job, long project, CanvasActor actor, Object payload, long delayMs) {
        var existing = find(job);
        if (existing != null) {
            if (!existing.getKind().equals(kind) || existing.getProjectId() != project
                    || existing.getActorId() != actor.userId() || !json.hash(json.read(existing.getPayloadJson(),
                    Object.class)).equals(json.hash(payload))) {
                throw SupervisionException.requestConflict(job, kind);
            }
            return job;
        }
        var plan = new DispatchPlan();
        plan.setKind(kind);
        plan.setJobId(job);
        plan.setProjectId(project);
        plan.setActorId(actor.userId());
        plan.setTeamId(actor.teamId());
        plan.setPayloadJson(json.write(payload));
        plan.setStatus("QUEUED");
        plan.setNextRetryAt(LocalDateTime.now().plusNanos(Math.multiplyExact(delayMs, 1000000L)));
        plans.insert(plan);
        return job;
    }

    public DispatchPlan find(String job) {
        return plans.selectOne(Wrappers.<DispatchPlan>lambdaQuery().eq(DispatchPlan::getJobId, job));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public DispatchPlan claim(String kind) {
        var now = LocalDateTime.now();
        var plan = plans.selectOne(Wrappers.<DispatchPlan>lambdaQuery().eq(DispatchPlan::getKind, kind)
                .in(DispatchPlan::getStatus, "QUEUED", "CLAIMED").le(DispatchPlan::getNextRetryAt, now)
                .orderByAsc(DispatchPlan::getNextRetryAt).last("LIMIT 1 FOR UPDATE SKIP LOCKED"));
        if (plan != null) {
            plan.setStatus("CLAIMED");
            plan.setClaimToken(UUID.randomUUID().toString());
            plan.setNextRetryAt(now.plusMinutes(3));
            plans.updateById(plan);
        }
        return plan;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void finish(DispatchPlan plan, String result) {
        String status = result == null ? "FAILED" : "ACCEPTED";
        int written = plans.update(null, Wrappers.<DispatchPlan>lambdaUpdate()
                .eq(DispatchPlan::getId, plan.getId()).eq(DispatchPlan::getClaimToken, plan.getClaimToken())
                .eq(DispatchPlan::getStatus, "CLAIMED").set(DispatchPlan::getStatus, status)
                .set(DispatchPlan::getResultId, result));
        if (written == 1) {
            events.publishEvent(plan.getProjectId(), null, Phase2bEventTypes.DISPATCH_PLAN_SETTLED,
                    "dispatchPlan", plan.getId(), Map.of("jobId", plan.getJobId(), "status", status,
                            "resultId", result == null ? "" : result));
        }
    }
}

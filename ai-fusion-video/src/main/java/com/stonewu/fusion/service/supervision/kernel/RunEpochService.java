package com.stonewu.fusion.service.supervision.kernel;

import com.stonewu.fusion.service.supervision.kernel.EpisodeScheduleCircuitBreakerService.Forecast;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.stream.Collectors;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.stonewu.fusion.entity.supervision.*;
import com.stonewu.fusion.entity.supervision.phase2b.ProductionRunEntity;
import com.stonewu.fusion.entity.supervision.phase2b.ProductionStageStateEntity;
import com.stonewu.fusion.entity.supervision.phase3b.ShotTierRoutingPlanEntity;
import com.stonewu.fusion.mapper.supervision.*;
import com.stonewu.fusion.mapper.supervision.phase2b.ProductionRunMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.ProductionStageStateMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.ShotTierRoutingPlanMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.ApprovalDependencyDigestService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import com.stonewu.fusion.service.supervision.kernel.EpisodeScheduleCircuitBreakerService.Plan;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

@Service
@RequiredArgsConstructor
public class RunEpochService {
    @Autowired
    @Lazy
    private ApprovalDependencyDigestService proofs;
    private final ProductionRunMapper runs;
    private final ProductionStageStateMapper stages;
    private final RunSnapshotMapper snapshots;
    private final ChargeReservationMapper reservations;
    @Autowired
    @Lazy
    private ChargeLedgerService charges;
    private final ShotTierRoutingPlanMapper routes;
    private final DecisionInboxMapper decisions;
    private final EpisodeScheduleCircuitBreakerService schedule;
    private final ProjectBudgetMapper budgets;
    private final CanvasJson json;

    public record Change(long runEpoch, Long snapshotId, String branchCode, Plan schedule, String reviewNote) {
    }

    public record Receipt(Long runId, long runEpoch, Long snapshotId, Long budgetPoolId, String status,
                          List<String> inFlightJobs) {
    }

    public static class Held extends SupervisionException {
        public Held(String code, Long decisionId) {
            super(409, code, "任务已暂停，请在决策台复核", Map.of("decisionId", decisionId.toString(), "retryable", false));
        }
    }

    public static SupervisionException stale() {
        return new SupervisionException(409, "STALE_EPOCH_SUPERSEDED", "批次已切换，请重新领取",
                Map.of("retryable", false, "nextAction", "RECHECKOUT"));
    }

    public static long epoch(ProductionRunEntity run) {
        return run.getRunEpoch() == null ? 1L : run.getRunEpoch();
    }

    // 旧批次可能尚未建池。任何可能冻结快照的入口都先处理缺行，再锁批次。
    public long preparePool(long project) {
        return budgets.ensurePool(project).getId();
    }

    public ProductionRunEntity lock(long project, long id, Long expected) {
        preparePool(project);
        var run = runs.selectByIdForUpdate(id);
        if (run == null || run.getProjectId() != project) {
            throw stale();
        }
        check(run, expected);
        return run;
    }

    public void check(ProductionRunEntity run, Long expected) {
        // 历史调用仅可用于从未切换的首代。
        if (epoch(run) != (expected == null ? 1L : expected)) {
            throw stale();
        }
    }

    public void requireOpen(ProductionRunEntity run) {
        if (!"RUNNING".equals(run.getStatus())) {
            throw stale();
        }
        checkSchedule(run);
    }

    public Forecast forecast(long project, long runId) {
        var run = runs.selectById(runId);
        if (run == null || run.getProjectId() != project || run.getScheduleJson() == null) {
            throw SupervisionException.notFound("尚未编制交付计划");
        }
        return schedule.evaluate(json.read(run.getScheduleJson(), Plan.class), LocalDateTime.now());
    }

    public void verifyRoutes(ProductionRunEntity run, JsonNode requested) {
        if (run.getSnapshotId() == null || !requested.isArray()) {
            return;
        }
        var plans = json.read(snapshots.selectById(run.getSnapshotId()).getInputsJson(), JsonNode.class);
        Map<Long, String> locked = new HashMap<>();
        plans.forEach(plan -> locked.put(plan.path("shotId").asLong(), plan.path("routingDigest").textValue()));
        for (var plan : requested) {
            if (!plan.path("routingDigest").asText().equals(locked.get(plan.path("shotId").asLong()))) {
                throw new SupervisionException(409, "ROUTING_PLAN_STALE", "路由计划已变化，请重新确认批次快照", Map.of());
            }
        }
    }

    public void checkSchedule(ProductionRunEntity run) {
        checkSchedule(run, null);
    }

    private void checkSchedule(ProductionRunEntity run, RunSnapshot source) {
        if (run.getScheduleJson() != null && schedule.evaluate(json.read(run.getScheduleJson(), Plan.class),
                LocalDateTime.now()).breach()) {
            throw suspend(run.getProjectId(), run, "SCHEDULE_DEADLINE_BREACH", run.getCreatedBy(), source);
        }
    }

    public Held suspend(Long project, ProductionRunEntity run, String reason, Long actor) {
        return suspend(project, run, reason, actor, null);
    }

    private Held suspend(Long project, ProductionRunEntity run, String reason, Long actor, RunSnapshot source) {
        var decision = DecisionInboxEntity.builder().projectId(project).decisionType("EXCEPTION_ESCALATION")
                .category(reason).title(switch (reason) {
                    case "SCHEDULE_DEADLINE_BREACH" -> "交付预计超期，请调整工期";
                    case "QUOTE_UNBOUNDED" -> "缺少报价上限，请确认费用";
                    default -> "可用预算不足，请复核";
                }).summary("请核对本次执行计划后再放行").requestedBy(actor).requesterRole("PRODUCTION_RUN_RUNTIME")
                .status("PENDING").version(0).createTime(LocalDateTime.now()).updateTime(LocalDateTime.now())
                .evidenceJson(json.write(Map.of("runId", run == null ? "" : run.getId().toString(), "reason", reason)))
                .build();
        if ("BUDGET_EXCEEDED".equals(reason)) {
            proofs.bind(decision, List.of());
        } else if ("SCHEDULE_DEADLINE_BREACH".equals(reason)) {
            proofs.bindScheduleHold(decision, run);
        }
        decisions.insert(decision);
        if (run != null) {
            run.setHoldDecisionId(decision.getId());
            pause(run, source);
        }
        return new Held(reason, decision.getId());
    }

    public List<RunSnapshot> history(long project, long id) {
        return snapshots.selectList(Wrappers.<RunSnapshot>lambdaQuery().eq(RunSnapshot::getProjectId, project)
                .eq(RunSnapshot::getRunId, id).orderByDesc(RunSnapshot::getRunVersion));
    }

    private void pause(ProductionRunEntity run, RunSnapshot source) {
        run.setRunEpoch(Math.incrementExact(epoch(run)));
        run.setStatus("PAUSED");
        advance(run, source);
    }

    // 调用者已持有批次行锁。恢复、回滚和分叉都只能从本批次的指定快照派生。
    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = Held.class)
    public Receipt control(long project, long id, String action, Change change, long actor) {
        charges.lockDispatch();
        var run = lock(project, id, change.runEpoch());
        if ("PAUSED_ESCALATED".equals(run.getStatus())) {
            throw SupervisionException.invalid("请先完成修订升级裁决");
        }
        if ("pause".equals(action)) {
            if (!Set.of("RUNNING", "PENDING_REVIEW").contains(run.getStatus())) {
                throw stale();
            }
            pause(run, null);
        } else if ("schedule".equals(action)) {
            schedule.evaluate(change.schedule(), LocalDateTime.now());
            run.setScheduleJson(json.write(change.schedule()));
            if ("RUNNING".equals(run.getStatus())) {
                checkSchedule(run);
            }
            advance(run, null);
        } else if ("ready".equals(action) && "DRAFT".equals(run.getStatus())
                || "start".equals(action) && "READY".equals(run.getStatus())) {
            run.setStatus("ready".equals(action) ? "READY" : "RUNNING");
            if ("start".equals(action)) {
                var first = stages.selectByRunAndStageForUpdate(id, run.getCurrentStageCode());
                first.setStatus("IN_PROGRESS");
                first.setStartedAt(LocalDateTime.now());
                first.setVersion(first.getVersion() + 1);
                stages.updateById(first);
            }
            checkSchedule(run);
            advance(run, null);
        } else {
            if (!Set.of("resume", "fork", "rollback").contains(action) || change.snapshotId() == null
                    || "resume".equals(action) && !"PAUSED".equals(run.getStatus())) {
                throw SupervisionException.invalid("请确认批次状态和来源快照");
            }
            var source = snapshots.selectById(change.snapshotId());
            if (source == null || source.getRunId() != id || "PAUSED_ESCALATED".equals(source.getStatus())) {
                throw SupervisionException.invalid("请选择本批次可恢复的快照");
            }
            if (run.getHoldDecisionId() != null) {
                if (!"resume".equals(action) || change.reviewNote() == null || change.reviewNote().isBlank()) {
                    throw SupervisionException.invalid("请由项目负责人填写放行意见");
                }
                resolveHold(run, actor, change.reviewNote());
            }
            boolean fork = "fork".equals(action);
            run.setRunEpoch(Math.incrementExact(epoch(run)));
            run.setCurrentStageCode(source.getStageCode());
            run.setStatus("RUNNING");
            if (fork) {
                if (change.branchCode() == null || change.branchCode().isBlank()) {
                    throw SupervisionException.invalid("请填写分支批次编码");
                }
                run.setId(null);
                run.setRunCode(change.branchCode().trim());
                run.setVersion(0);
                run.setCreatedBy(actor);
                run.setCreateTime(LocalDateTime.now());
                runs.insert(run);
            }
            restore(run, source, fork);
            checkSchedule(run, source);
            advance(run, source);
        }
        var active = reservations.selectList(Wrappers.<ChargeReservation>lambdaQuery()
                .eq(ChargeReservation::getRunId, run.getId()).in(ChargeReservation::getStatus,
                        "RESERVED", "SUBMITTING", "ACCEPTED", "FROZEN_UNKNOWN_CHARGE"));
        return new Receipt(run.getId(), epoch(run), run.getSnapshotId(), run.getBudgetPoolId(), run.getStatus(),
                active.stream().map(ChargeReservation::getSubmissionKey).toList());
    }

    private void resolveHold(ProductionRunEntity run, long actor, String note) {
        int changed = decisions.update(null, Wrappers.<DecisionInboxEntity>lambdaUpdate()
                .eq(DecisionInboxEntity::getId, run.getHoldDecisionId()).eq(DecisionInboxEntity::getStatus, "PENDING")
                .eq(DecisionInboxEntity::getRequesterRole, "PRODUCTION_RUN_RUNTIME")
                .set(DecisionInboxEntity::getDecisionAction, "RELEASE").set(DecisionInboxEntity::getStatus, "APPROVED")
                .set(DecisionInboxEntity::getDecidedBy, actor).set(DecisionInboxEntity::getDecidedAt, LocalDateTime.now())
                .set(DecisionInboxEntity::getDecisionNote, note));
        if (changed != 1 && !Set.of("BUDGET_APPROVED", "SCHEDULE_APPROVED").contains(
                decisions.selectById(run.getHoldDecisionId()).getStatus())) {
            throw SupervisionException.invalid("裁决状态已变化，请重新确认");
        }
        runs.update(null, Wrappers.<ProductionRunEntity>lambdaUpdate().eq(ProductionRunEntity::getId, run.getId())
                .set(ProductionRunEntity::getHoldDecisionId, null));
        run.setHoldDecisionId(null);
    }

    private void restore(ProductionRunEntity run, RunSnapshot source, boolean fork) {
        var saved = json.read(source.getStagesJson(), new TypeReference<List<ProductionStageStateEntity>>() {
        });
        for (var stage : saved) {
            stage.setRunId(run.getId());
            stage.setUpdateTime(LocalDateTime.now());
            if (fork) {
                stage.setId(null);
                stages.insert(stage);
            } else {
                var current = stages.selectByRunAndStageForUpdate(run.getId(), stage.getStageCode());
                stage.setId(current.getId());
                stage.setVersion(current.getVersion() + 1);
                stages.update(stage, Wrappers.<ProductionStageStateEntity>lambdaUpdate()
                        .eq(ProductionStageStateEntity::getId, current.getId())
                        .set(stage.getStartedAt() == null, ProductionStageStateEntity::getStartedAt, null)
                        .set(stage.getCompletedAt() == null, ProductionStageStateEntity::getCompletedAt, null)
                        .set(stage.getLastDecisionId() == null, ProductionStageStateEntity::getLastDecisionId, null)
                        .set(stage.getLastNote() == null, ProductionStageStateEntity::getLastNote, null)
                        .set(stage.getLastReviewerSessionId() == null, ProductionStageStateEntity::getLastReviewerSessionId, null));
            }
        }
    }

    private void advance(ProductionRunEntity run, RunSnapshot parent) {
        run.setVersion(run.getVersion() + 1);
        run.setUpdateTime(LocalDateTime.now());
        freeze(run, parent);
    }

    public void freeze(ProductionRunEntity run, RunSnapshot source) {
        if (run.getBudgetPoolId() == null) {
            run.setBudgetPoolId(budgets.selectOne(Wrappers.<ProjectBudgetEntity>lambdaQuery()
                    .eq(ProjectBudgetEntity::getProjectId, run.getProjectId())).getId());
        }
        run.setRunEpoch(epoch(run));
        RunSnapshot parent = source;
        if (parent == null && run.getSnapshotId() != null) {
            parent = snapshots.selectById(run.getSnapshotId());
        }
        var snapshot = new RunSnapshot();
        snapshot.setRunId(run.getId());
        snapshot.setProjectId(run.getProjectId());
        snapshot.setRunEpoch(epoch(run));
        snapshot.setRunVersion(run.getVersion());
        snapshot.setStageCode(run.getCurrentStageCode());
        snapshot.setStatus(run.getStatus());
        snapshot.setCreatedAt(LocalDateTime.now());
        if (parent != null) {
            snapshot.setParentSnapshotId(parent.getId());
            snapshot.setParentVersion(parent.getRunVersion());
        }
        snapshot.setSeed(parent == null ? ThreadLocalRandom.current().nextLong() : parent.getSeed());
        var stageRows = stages.selectList(Wrappers.<ProductionStageStateEntity>lambdaQuery()
                .eq(ProductionStageStateEntity::getRunId, run.getId()).orderByAsc(ProductionStageStateEntity::getStageOrder));
        snapshot.setStagesJson(json.write(stageRows));
        var ids = stageRows.stream().map(ProductionStageStateEntity::getLastDecisionId).filter(Objects::nonNull)
                .collect(Collectors.toCollection(TreeSet::new));
        if (run.getHoldDecisionId() != null) {
            ids.add(run.getHoldDecisionId());
        }
        snapshot.setDecisionDigest(json.hash(ids.isEmpty() ? List.of() : decisions.selectList(
                Wrappers.<DecisionInboxEntity>lambdaQuery().in(DecisionInboxEntity::getId, ids)
                        .orderByAsc(DecisionInboxEntity::getId))));
        if (source != null) {
            snapshot.setDecisionDigest(source.getDecisionDigest());
            snapshot.setInputsJson(source.getInputsJson());
            snapshot.setPromptDigest(source.getPromptDigest());
            snapshot.setRefPackDigest(source.getRefPackDigest());
            snapshot.setRoutingDigest(source.getRoutingDigest());
            snapshot.setRoutingPlanVersion(source.getRoutingPlanVersion());
        } else {
            var plans = routes.selectList(Wrappers.<ShotTierRoutingPlanEntity>lambdaQuery()
                    .eq(ShotTierRoutingPlanEntity::getProjectId, run.getProjectId())
                    .orderByAsc(ShotTierRoutingPlanEntity::getShotId));
            snapshot.setInputsJson(json.write(plans));
            snapshot.setRoutingPlanVersion(plans.stream().map(ShotTierRoutingPlanEntity::getPlanVersion)
                    .filter(Objects::nonNull).max(Long::compare).orElse(0L));
            snapshot.setPromptDigest(json.hash(plans.stream().map(ShotTierRoutingPlanEntity::getCompiledDialectPrompt).toList()));
            snapshot.setRefPackDigest(json.hash(plans.stream().map(ShotTierRoutingPlanEntity::getReferenceBindingsJson).toList()));
            snapshot.setRoutingDigest(json.hash(plans.stream().map(ShotTierRoutingPlanEntity::getRoutingDigest).toList()));
        }
        snapshots.insert(snapshot);
        run.setSnapshotId(snapshot.getId());
        runs.updateById(run);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void pauseForBudget(long project, long runId, Long expected, long decisionId) {
        charges.lockDispatch();
        var run = lock(project, runId, expected);
        if (!"RUNNING".equals(run.getStatus())) {
            throw stale();
        }
        var decision = decisions.selectById(decisionId);
        if (decision == null || decision.getProjectId() != project || !"BUDGET_EXCEEDED".equals(decision.getCategory())) {
            throw SupervisionException.invalid("请核对预算裁决单");
        }
        run.setHoldDecisionId(decisionId);
        pause(run, null);
    }
}

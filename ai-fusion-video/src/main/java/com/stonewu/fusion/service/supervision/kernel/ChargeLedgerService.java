package com.stonewu.fusion.service.supervision.kernel;

import com.stonewu.fusion.service.canvas.CanvasAccessPolicy;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.entity.ai.AiModel;
import java.math.BigDecimal;
import com.stonewu.fusion.service.supervision.kernel.AuthoritativePricingService.Quote;
import com.stonewu.fusion.service.supervision.runtime.PrincipalScope;
import java.util.List;
import java.util.Collections;
import java.util.HashSet;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.mapper.execution.ExecutionCoordinationMapper;
import com.stonewu.fusion.service.supervision.DispatchGuard;
import org.springframework.beans.factory.ObjectProvider;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.supervision.*;
import com.stonewu.fusion.entity.supervision.phase2b.ProductionRunEntity;
import com.stonewu.fusion.mapper.supervision.*;
import com.stonewu.fusion.mapper.supervision.phase2b.ProductionRunMapper;
import com.stonewu.fusion.security.SecurityUtils;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.runtime.ExecutionPrincipal;
import com.stonewu.fusion.service.system.UserService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class ChargeLedgerService {
    public static final String UNKNOWN = "FROZEN_UNKNOWN_CHARGE";
    private final AuthoritativePricingService pricing;
    private final ChargeReservationMapper ledger;
    private final ChargeReconciliationMapper reconciliations;
    private final ExecutionCoordinationMapper coordination;
    private final DispatchGuard dispatch;
    private final OrphanArtifactMapper orphans;
    private final ProductionRunMapper runs;
    private final RunEpochService epochs;
    private final ProjectBudgetMapper pools;
    private final GlobalBudgetPolicyMapper global;
    private final ComputeLedgerMapper credits;
    private final ObjectProvider<UserService> users;
    private final ObjectProvider<CanvasAccessPolicy> access;
    private final CanvasJson json;

    public record Intent(long projectId, Long runId, Long runEpoch, String submissionKey, String targetKey,
                         String modality, Integer quoteUpperBound, long actorId, Quote quote) {
        public Intent(long projectId, Long runId, Long runEpoch, String submissionKey, String targetKey,
                      String modality, Integer quoteUpperBound, long actorId) {
            this(projectId, runId, runEpoch, submissionKey, targetKey, modality, quoteUpperBound, actorId, null);
        }
    }

    public record Bill(String externalBillingId, int actualUnits, String terminalState) {
    }

    public record Reconciliation(Bill bill, String evidence, String note) {
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void lockDispatch() {
        coordination.lockGenerationDispatch();
        global.lockLimit();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void lockReservedForCancellation(long project, List<String> jobIds) {
        lockDispatch();
        ledger.selectList(Wrappers.<ChargeReservation>lambdaQuery()
                        .select(ChargeReservation::getProjectId, ChargeReservation::getRunId)
                        .eq(ChargeReservation::getProjectId, project)
                        .eq(ChargeReservation::getStatus, "RESERVED")
                        .in(ChargeReservation::getSubmissionKey, jobIds)
                        .orderByAsc(ChargeReservation::getRunId))
                .forEach(this::lockExisting);
    }

    private void lockExisting(ChargeReservation row) {
        pools.selectByProjectIdForUpdate(row.getProjectId());
        if (row.getRunId() != null) {
            runs.selectByIdForUpdate(row.getRunId());
        }
    }

    public void requireAvailable(ProjectBudgetEntity pool, Set<String> targets) {
        if (pool.getConsumedUnits() > pool.getMaxComputeUnits()) {
            throw new SupervisionException(409, "BUDGET_EXCEEDED", "实扣已超出项目预算，请先核账或提额",
                    Map.of("consumedUnits", pool.getConsumedUnits(), "maxComputeUnits", pool.getMaxComputeUnits()));
        }
        var uncertain = ledger.selectList(Wrappers.<ChargeReservation>lambdaQuery()
                .select(ChargeReservation::getTargetKey, ChargeReservation::getCoveredTargetsJson,
                        ChargeReservation::getAmountUpperBoundProven, ChargeReservation::getQuoteUpperBound)
                .eq(ChargeReservation::getBudgetPoolId, pool.getId())
                .in(ChargeReservation::getStatus, UNKNOWN, "SUBMITTING"));
        long reserved = 0;
        for (var row : uncertain) {
            if (!Boolean.TRUE.equals(row.getAmountUpperBoundProven()) || row.getQuoteUpperBound() <= 0
                    || !Collections.disjoint(targets, coveredTargets(row))) {
                throw frozen();
            }
            reserved += row.getQuoteUpperBound();
        }
        if (reserved > pool.getConsumedUnits()) {
            throw frozen();
        }
    }

    private Set<String> coveredTargets(ChargeReservation row) {
        var targets = new HashSet<String>();
        targets.add(row.getTargetKey());
        if (row.getCoveredTargetsJson() != null) {
            json.read(row.getCoveredTargetsJson(), JsonNode.class).forEach(value -> targets.add(value.asText()));
        }
        return targets;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void requireRepairBudget(long project, long shot) {
        lockDispatch();
        pools.ensurePool(project);
        var pool = pools.selectByProjectIdForUpdate(project);
        requireAvailable(pool, Set.of("shotId:" + json.hash(shot)));
        if (pool.getConsumedUnits() >= pool.getMaxComputeUnits()) {
            throw new SupervisionException(409, "BUDGET_EXCEEDED", "请先补充项目预算", Map.of());
        }
    }

    public ChargeReservation find(String key) {
        return ledger.selectOne(Wrappers.<ChargeReservation>lambdaQuery().eq(ChargeReservation::getSubmissionKey, key));
    }

    // 全部资金写入按项目池、批次、预占顺序加锁。consumedUnits 始终包含实扣和未冲销预占。
    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = RunEpochService.Held.class)
    public ChargeReservation reserve(Intent intent, String prepaidRun) {
        lockDispatch();
        return reserve(intent, prepaidRun, Set.of(intent.targetKey()));
    }

    // 派单锁串行化资金写入，结算、补扣和释放直接反映在项目池合计中。
    public void requireGlobalCapacity(long increment) {
        Long limit = global.lockLimit();
        if (increment > 0 && limit != null && increment > limit - global.consumed()) {
            throw new SupervisionException(409, "GLOBAL_BUDGET_EXCEEDED", "全局预算不足，已停止接收新订单", Map.of());
        }
    }

    private ChargeReservation reserve(Intent intent, String prepaidRun, Set<String> targets) {
        dispatch.requireOpen();
        long project = intent.projectId();
        pools.ensurePool(project);
        var pool = pools.selectByProjectIdForUpdate(project);
        ProductionRunEntity run = null;
        if ((intent.runId() == null) != (intent.runEpoch() == null)) {
            throw RunEpochService.stale();
        }
        if (intent.runId() != null) {
            run = epochs.lock(project, intent.runId(), intent.runEpoch());
            epochs.requireOpen(run);
            if (run.getBudgetPoolId() == null) {
                run.setBudgetPoolId(pool.getId());
                runs.updateById(run);
            } else if (!pool.getId().equals(run.getBudgetPoolId())) {
                throw RunEpochService.stale();
            }
        }
        requireAvailable(pool, targets);
        var existing = find(intent.submissionKey());
        if (existing != null) {
            if (!"RESERVED".equals(existing.getStatus()) || !existing.getProjectId().equals(project)
                    || !existing.getTargetKey().equals(intent.targetKey()) || !coveredTargets(existing).equals(targets)
                    || !Objects.equals(existing.getRunId(), intent.runId())
                    || !Objects.equals(existing.getRunEpoch(), intent.runEpoch())
                    || !existing.getModality().equals(intent.modality())
                    || (intent.quote() == null && !existing.getQuoteUpperBound().equals(intent.quoteUpperBound()))
                    || (intent.quote() != null && existing.getProviderCode() != null
                    && (!existing.getProviderCode().equals(intent.quote().provider())
                    || !existing.getSpecKey().equals(intent.quote().spec())
                    || existing.getPricingQuantity().compareTo(intent.quote().quantity()) != 0))) {
                throw frozen();
            }
            return existing;
        }
        Integer quote = intent.quoteUpperBound();
        if (quote == null || quote <= 0) {
            throw epochs.suspend(project, run, "QUOTE_UNBOUNDED", intent.actorId());
        }
        // MCP 入口已按根运行预扣。只转用同一运行尚未分配的额度，不能复用已派发的预扣。
        var credit = prepaidRun == null ? null : credits.selectOne(Wrappers.<ComputeLedgerEntity>lambdaQuery()
                .eq(ComputeLedgerEntity::getProjectId, project).eq(ComputeLedgerEntity::getRunId, prepaidRun)
                .gt(ComputeLedgerEntity::getUnallocatedUnits, 0).last("LIMIT 1 FOR UPDATE"));
        // 每个 MCP 目标只替换一份入口预扣。真实上界较低时，同事务归还差额。
        int used = credit == null ? 0 : Math.min(credit.getUnitsDelta() / credit.getTargetCount(),
                credit.getUnallocatedUnits());
        requireGlobalCapacity((long) quote - used);
        long total = (long) pool.getConsumedUnits() + quote - used;
        if (total > pool.getMaxComputeUnits()) {
            throw epochs.suspend(project, run, "BUDGET_EXCEEDED", intent.actorId());
        }
        if (credit != null) {
            int remaining = credit.getUnallocatedUnits();
            if (credits.update(null, Wrappers.<ComputeLedgerEntity>lambdaUpdate()
                    .eq(ComputeLedgerEntity::getId, credit.getId())
                    .eq(ComputeLedgerEntity::getUnallocatedUnits, remaining)
                    .set(ComputeLedgerEntity::getUnallocatedUnits, remaining - used)) != 1) {
                throw frozen();
            }
        }
        update(pool, Math.toIntExact(total));
        var row = new ChargeReservation();
        row.setProjectId(project);
        row.setBudgetPoolId(pool.getId());
        row.setRunId(intent.runId());
        row.setRunEpoch(intent.runEpoch());
        row.setSubmissionKey(intent.submissionKey());
        row.setTargetKey(intent.targetKey());
        if (targets.size() > 1) {
            row.setCoveredTargetsJson(json.write(targets.stream().sorted().toList()));
        }
        row.setModality(intent.modality());
        row.setQuoteUpperBound(quote);
        if (intent.quote() != null) {
            row.setProviderCode(intent.quote().provider());
            row.setSpecKey(intent.quote().spec());
            row.setBaseUnitPrice(intent.quote().base());
            row.setPricingQuantity(intent.quote().quantity());
        }
        row.setAmountUpperBoundProven(true);
        row.setPrepaidRun(used > 0 ? prepaidRun : null);
        row.setPrepaidUnits(used);
        row.setStatus("RESERVED");
        row.setCreatedAt(LocalDateTime.now());
        row.setUpdatedAt(row.getCreatedAt());
        ledger.insert(row);
        return row;
    }

    private void update(ProjectBudgetEntity pool, int total) {
        pool.setConsumedUnits(total);
        pool.setVersion(pool.getVersion() + 1);
        pool.setUpdateTime(LocalDateTime.now());
        pools.updateById(pool);
    }

    /** 与冻结及核销共用派单锁，避免检查通过后、结案提交前插入未知扣费。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockForRelease(long project) {
        lockDispatch();
        if (ledger.exists(Wrappers.<ChargeReservation>lambdaQuery()
                .eq(ChargeReservation::getProjectId, project).eq(ChargeReservation::getStatus, UNKNOWN))) {
            throw frozen();
        }
    }

    private SupervisionException frozen() {
        return new SupervisionException(409, UNKNOWN, "请先核实原任务的扣费情况", Map.of("retryable", false));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = RunEpochService.Held.class)
    public void begin(String key) {
        lockDispatch();
        dispatch.requireOpen();
        var row = find(key);
        var pool = pools.selectByProjectIdForUpdate(row.getProjectId());
        if (row.getRunId() != null) {
            epochs.requireOpen(epochs.lock(row.getProjectId(), row.getRunId(), row.getRunEpoch()));
        }
        requireAvailable(pool, coveredTargets(row));
        if (transition(key, "SUBMITTING", "RESERVED") != 1) {
            throw frozen();
        }
    }

    // 尚未产生提交意图的排队任务终止时只释放 RESERVED，已外发的状态不得走此路径。
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void releaseUnsent(String key) {
        lockDispatch();
        var row = find(key);
        if (row != null && "RESERVED".equals(row.getStatus())) {
            var pool = pools.selectByProjectIdForUpdate(row.getProjectId());
            if (row.getRunId() != null) {
                runs.selectByIdForUpdate(row.getRunId());
            }
            if (transition(key, "RELEASED", "RESERVED") == 1) {
                update(pool, Math.subtractExact(pool.getConsumedUnits(), row.getQuoteUpperBound()));
            }
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void accepted(String key) {
        lockDispatch();
        var row = find(key);
        if (row == null) {
            return;
        }
        lockExisting(row);
        transition(key, "ACCEPTED", "SUBMITTING");
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void freezeUnknown(String key) {
        lockDispatch();
        var row = find(key);
        if (row == null) {
            return;
        }
        lockExisting(row);
        transition(key, UNKNOWN, "SUBMITTING", "ACCEPTED");
    }

    private int transition(String key, String status, String... from) {
        return ledger.update(null, Wrappers.<ChargeReservation>lambdaUpdate()
                .eq(ChargeReservation::getSubmissionKey, key).in(ChargeReservation::getStatus, (Object[]) from)
                .set(ChargeReservation::getStatus, status).set(ChargeReservation::getUpdatedAt, LocalDateTime.now()));
    }

    public boolean superseded(String key) {
        var row = find(key);
        return row != null && row.getRunId() != null
                && RunEpochService.epoch(runs.selectById(row.getRunId())) != row.getRunEpoch();
    }

    // 与结果采纳共用短事务。隔离提交后再向调用者反馈过期，不能因抛出异常撤销隔离。
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean isolate(String key, Object media) {
        lockDispatch();
        var row = find(key);
        if (row == null || row.getRunId() == null) {
            return false;
        }
        pools.selectByProjectIdForUpdate(row.getProjectId());
        var current = runs.selectByIdForUpdate(row.getRunId());
        if (RunEpochService.epoch(current) == row.getRunEpoch()) {
            return false;
        }
        if (!orphans.exists(Wrappers.<OrphanArtifact>lambdaQuery().eq(OrphanArtifact::getSubmissionKey, key))) {
            var artifact = new OrphanArtifact();
            artifact.setSubmissionKey(key);
            artifact.setReservationId(row.getId());
            artifact.setRunId(row.getRunId());
            artifact.setRunEpoch(row.getRunEpoch());
            artifact.setMediaJson(json.write(media));
            artifact.setCreatedAt(LocalDateTime.now());
            orphans.insert(artifact);
        }
        return true;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ChargeReservation reconcile(long project, String key, Reconciliation audit, ExecutionPrincipal principal) {
        lockDispatch();
        if (PrincipalScope.current() != null || principal.credentialId() != null || SecurityUtils.requireCurrentUserId() != principal.userId()
                || !users.getObject().isAdmin(principal.userId())) {
            throw new SupervisionException(403, "ACCESS_DENIED", "请联系管理员核账", Map.of());
        }
        access.getObject().requireProject(project, new CanvasActor(principal.userId(), principal.teamId()));
        if (audit == null || audit.evidence() == null || audit.evidence().isBlank() || audit.evidence().length() > 512
                || audit.note() == null || audit.note().isBlank() || audit.note().length() > 512) {
            throw SupervisionException.invalid("请填写核账凭据与备注");
        }
        return post(project, key, audit.bill(), audit, principal.userId());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ChargeReservation settle(long project, String key, Bill bill) {
        lockDispatch();
        return post(project, key, bill, null, null);
    }

    private ChargeReservation post(long project, String key, Bill bill, Reconciliation audit, Long actor) {
        if (bill == null || bill.externalBillingId() == null || bill.externalBillingId().isBlank()
                || bill.externalBillingId().length() > 191 || !bill.externalBillingId().equals(bill.externalBillingId().strip())
                || bill.actualUnits() < 0 || bill.terminalState() == null
                || !(bill.actualUnits() == 0 ? Set.of("CANCELLED_ZERO", "FAILED_ZERO", "REFUNDED")
                : Set.of("CHARGED")).contains(bill.terminalState())) {
            throw SupervisionException.invalid("请确认账单号、终态与实扣金额");
        }
        var pool = pools.selectByProjectIdForUpdate(project);
        var order = find(key);
        if (order == null || order.getProjectId() != project) {
            throw SupervisionException.notFound("预占记录不存在");
        }
        if (order.getRunId() != null) {
            runs.selectByIdForUpdate(order.getRunId());
        }
        var row = ledger.selectOne(Wrappers.<ChargeReservation>lambdaQuery()
                .eq(ChargeReservation::getProjectId, project).eq(ChargeReservation::getSubmissionKey, key)
                .last("FOR UPDATE"));
        if ("SETTLED".equals(row.getStatus())) {
            if (!bill.externalBillingId().equals(row.getExternalBillingId())
                    || !bill.terminalState().equals(row.getTerminalState()) || row.getActualUnits() != bill.actualUnits()) {
                throw SupervisionException.invalid("该任务已有其他终态账单");
            }
            // 查单已入账的终态也允许管理员补签一次，不能再次修改预算。
            if (audit != null && row.getReviewedBy() == null) {
                appendAudit(row, pool, pool.getConsumedUnits(), audit, actor);
                row.setUpdatedAt(LocalDateTime.now());
                ledger.updateById(row);
            }
            return row;
        }
        if (ledger.exists(Wrappers.<ChargeReservation>lambdaQuery()
                .eq(ChargeReservation::getExternalBillingId, bill.externalBillingId()))) {
            throw SupervisionException.invalid("账单号已关联其他订单，请核对账单");
        }
        if (UNKNOWN.equals(row.getStatus()) && actor == null) {
            throw frozen();
        }
        if ("RESERVED".equals(row.getStatus()) || "RELEASED".equals(row.getStatus())) {
            throw SupervisionException.invalid("未发出的订单不能核销");
        }
        int total = Math.addExact(pool.getConsumedUnits() - row.getQuoteUpperBound(), bill.actualUnits());
        row.setLateChargeExceeded(total > pool.getMaxComputeUnits());
        if (audit != null) {
            appendAudit(row, pool, total, audit, actor);
        }
        row.setTerminalState(bill.terminalState());
        row.setStatus("SETTLED");
        row.setExternalBillingId(bill.externalBillingId());
        row.setActualUnits(bill.actualUnits());
        row.setUpdatedAt(LocalDateTime.now());
        ledger.updateById(row);
        update(pool, total);
        pricing.observe(row);
        return row;
    }

    private void appendAudit(ChargeReservation row, ProjectBudgetEntity pool, int total,
                             Reconciliation audit, long actor) {
        var entry = new ChargeReconciliation();
        entry.setProjectId(row.getProjectId());
        entry.setReservationId(row.getId());
        entry.setActorId(actor);
        entry.setCreatedAt(LocalDateTime.now());
        entry.setAuditJson(json.write(Map.of("previousStatus", row.getStatus(), "audit", audit,
                "consumedUnits", total, "maxComputeUnits", pool.getMaxComputeUnits(),
                "reason", total > pool.getMaxComputeUnits() ? "BUDGET_EXCEEDED" : "RECONCILED")));
        reconciliations.insert(entry);
        row.setAuditNote(audit.note());
        row.setEvidence(audit.evidence());
        row.setReviewedBy(actor);
    }

    public Intent audioIntent(long project, String key, String target, long actor, Long runId, Long epoch,
                              AiModel model, Integer base) {
        var quote = pricing.quote(model, "AUDIO", "request", BigDecimal.valueOf(base == null ? 0 : base), BigDecimal.ONE);
        return new Intent(project, runId, epoch, key, target, "AUDIO", quote.upperBound(), actor, quote);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = RunEpochService.Held.class)
    public void startAudio(long project, String key, String target, long actor, Long runId, Long epoch) {
        lockDispatch();
        var pool = pools.ensurePool(project);
        reserveAndBegin(new Intent(project, runId, epoch, key, target, "AUDIO", pool.getAudioQuoteUpperBound(), actor), null);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = RunEpochService.Held.class)
    public void startAudio(long project, String key, String target, long actor, Long runId, Long epoch, AiModel model) {
        lockDispatch();
        var pool = pools.ensurePool(project);
        reserveAndBegin(audioIntent(project, key, target, actor, runId, epoch, model, pool.getAudioQuoteUpperBound()), null);
    }

    public List<ChargeReservation> recent(long project, Long beforeId) {
        return recent(project, beforeId, null, null);
    }

    public List<ChargeReservation> recent(long project, Long beforeId, String status, String target) {
        return ledger.recent(project, beforeId, status, target);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = RunEpochService.Held.class)
    public void reserveAndBegin(Intent intent, String prepaidRun) {
        lockDispatch();
        reserveAndBegin(intent, prepaidRun, Set.of());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = RunEpochService.Held.class)
    public void reserveAndBegin(Intent intent, String prepaidRun, Set<String> covered) {
        lockDispatch();
        var targets = new HashSet<>(covered);
        targets.add(intent.targetKey());
        // reserve 已持有池与批次锁，并完成工期校验。期间不能再次触发会提交事务的挂起。
        var row = reserve(intent, prepaidRun, targets);
        if (transition(row.getSubmissionKey(), "SUBMITTING", "RESERVED") != 1) {
            throw frozen();
        }
    }

    /** 只退还尚未划拨到任何作业的入口额度，绝不修改已发出、已冻结或已结算的预占。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void releaseUnallocated(long project, String runId) {
        lockDispatch();
        var pool = pools.selectByProjectIdForUpdate(project);
        var credit = credits.selectOne(Wrappers.<ComputeLedgerEntity>lambdaQuery()
                .eq(ComputeLedgerEntity::getProjectId, project).eq(ComputeLedgerEntity::getRunId, runId)
                .gt(ComputeLedgerEntity::getUnallocatedUnits, 0).last("FOR UPDATE"));
        if (credit == null) {
            return;
        }
        update(pool, Math.subtractExact(pool.getConsumedUnits(), credit.getUnallocatedUnits()));
        credit.setUnallocatedUnits(0);
        credits.updateById(credit);
    }
}

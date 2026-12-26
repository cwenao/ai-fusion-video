package com.stonewu.fusion.service.supervision.kernel;

import java.util.List;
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
    private final ChargeReservationMapper ledger;
    private final OrphanArtifactMapper orphans;
    private final ProductionRunMapper runs;
    private final RunEpochService epochs;
    private final ProjectBudgetMapper pools;
    private final ComputeLedgerMapper credits;
    private final ObjectProvider<UserService> users;
    private final CanvasJson json;

    public record Intent(long projectId, Long runId, Long runEpoch, String submissionKey, String targetKey,
                         String modality, Integer quoteUpperBound, long actorId) {
    }

    public record Bill(String externalBillingId, int actualUnits, String terminalState) {
    }

    public record Reconciliation(Bill bill, String evidence, String note) {
    }

    public boolean frozenForRun(long project, long run) {
        return ledger.exists(Wrappers.<ChargeReservation>lambdaQuery().eq(ChargeReservation::getProjectId, project)
                .eq(ChargeReservation::getRunId, run).eq(ChargeReservation::getStatus, UNKNOWN));
    }

    public ChargeReservation find(String key) {
        return ledger.selectOne(Wrappers.<ChargeReservation>lambdaQuery().eq(ChargeReservation::getSubmissionKey, key));
    }

    // 全部资金写入按项目池、批次、预占顺序加锁。consumedUnits 始终包含实扣和未冲销预占。
    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = RunEpochService.Held.class)
    public ChargeReservation reserve(Intent intent, String prepaidRun) {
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
        if (ledger.exists(Wrappers.<ChargeReservation>lambdaQuery()
                .eq(ChargeReservation::getBudgetPoolId, pool.getId())
                .eq(ChargeReservation::getTargetKey, intent.targetKey())
                .in(ChargeReservation::getStatus, UNKNOWN, "SUBMITTING"))) {
            throw frozen();
        }
        var existing = find(intent.submissionKey());
        if (existing != null) {
            if (!"RESERVED".equals(existing.getStatus()) || !existing.getProjectId().equals(project)
                    || !existing.getTargetKey().equals(intent.targetKey())
                    || !Objects.equals(existing.getRunId(), intent.runId())
                    || !Objects.equals(existing.getRunEpoch(), intent.runEpoch())
                    || !existing.getModality().equals(intent.modality())
                    || !existing.getQuoteUpperBound().equals(intent.quoteUpperBound())) {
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
        long total = (long) pool.getConsumedUnits() + quote - used;
        if (total > pool.getMaxComputeUnits()) {
            throw epochs.suspend(project, run, "BUDGET_EXCEEDED", intent.actorId());
        }
        if (credit != null) {
            credit.setUnallocatedUnits(credit.getUnallocatedUnits() - used);
            credits.updateById(credit);
        }
        update(pool, Math.toIntExact(total));
        var row = new ChargeReservation();
        row.setProjectId(project);
        row.setBudgetPoolId(pool.getId());
        row.setRunId(intent.runId());
        row.setRunEpoch(intent.runEpoch());
        row.setSubmissionKey(intent.submissionKey());
        row.setTargetKey(intent.targetKey());
        row.setModality(intent.modality());
        row.setQuoteUpperBound(quote);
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

    private SupervisionException frozen() {
        return new SupervisionException(409, UNKNOWN, "请先核实原任务的扣费情况", Map.of("retryable", false));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = RunEpochService.Held.class)
    public void begin(String key) {
        var row = find(key);
        pools.selectByProjectIdForUpdate(row.getProjectId());
        if (row.getRunId() != null) {
            epochs.requireOpen(epochs.lock(row.getProjectId(), row.getRunId(), row.getRunEpoch()));
        }
        if (ledger.exists(Wrappers.<ChargeReservation>lambdaQuery()
                .eq(ChargeReservation::getBudgetPoolId, row.getBudgetPoolId())
                .eq(ChargeReservation::getTargetKey, row.getTargetKey())
                .in(ChargeReservation::getStatus, UNKNOWN, "SUBMITTING"))) {
            throw frozen();
        }
        if (transition(key, "SUBMITTING", "RESERVED") != 1) {
            throw frozen();
        }
    }

    // 尚未产生提交意图的排队任务终止时只释放 RESERVED，已外发的状态不得走此路径。
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void releaseUnsent(String key) {
        var row = find(key);
        if (row != null && "RESERVED".equals(row.getStatus())) {
            var pool = pools.selectByProjectIdForUpdate(row.getProjectId());
            if (transition(key, "RELEASED", "RESERVED") == 1) {
                update(pool, Math.subtractExact(pool.getConsumedUnits(), row.getQuoteUpperBound()));
            }
        }
    }

    public void accepted(String key) {
        transition(key, "ACCEPTED", "SUBMITTING");
    }

    public void freezeUnknown(String key) {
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
        var row = find(key);
        if (row == null || row.getRunId() == null) {
            return false;
        }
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
        if (principal.credentialId() != null || SecurityUtils.requireCurrentUserId() != principal.userId()
                || !users.getObject().isAdmin(principal.userId())) {
            throw new SupervisionException(403, "ACCESS_DENIED", "请联系管理员核账", Map.of());
        }
        if (audit.evidence() == null || audit.evidence().isBlank() || audit.note() == null || audit.note().isBlank()) {
            throw SupervisionException.invalid("请填写核账凭据与备注");
        }
        return post(project, key, audit.bill(), audit, principal.userId());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ChargeReservation settle(long project, String key, Bill bill) {
        return post(project, key, bill, null, null);
    }

    private ChargeReservation post(long project, String key, Bill bill, Reconciliation audit, Long actor) {
        if (bill == null || bill.externalBillingId() == null || bill.externalBillingId().isBlank()
                || bill.actualUnits() < 0 || bill.terminalState() == null
                || !(bill.actualUnits() == 0 ? Set.of("CANCELLED_ZERO", "FAILED_ZERO", "REFUNDED")
                : Set.of("CHARGED")).contains(bill.terminalState())) {
            throw SupervisionException.invalid("请确认账单号、终态与实扣金额");
        }
        var pool = pools.selectByProjectIdForUpdate(project);
        var row = ledger.selectOne(Wrappers.<ChargeReservation>lambdaQuery()
                .eq(ChargeReservation::getProjectId, project).eq(ChargeReservation::getSubmissionKey, key)
                .last("FOR UPDATE"));
        if (row == null) {
            throw SupervisionException.notFound("预占记录不存在");
        }
        if ("SETTLED".equals(row.getStatus())) {
            if (!bill.externalBillingId().equals(row.getExternalBillingId())
                    || !bill.terminalState().equals(row.getTerminalState()) || row.getActualUnits() != bill.actualUnits()) {
                throw SupervisionException.invalid("该任务已有其他终态账单");
            }
            return row;
        }
        if (UNKNOWN.equals(row.getStatus()) && actor == null) {
            throw frozen();
        }
        if (audit != null) {
            row.setAuditNote(audit.note());
            row.setEvidence(audit.evidence());
            row.setReviewedBy(actor);
        }
        row.setTerminalState(bill.terminalState());
        row.setStatus("SETTLED");
        row.setExternalBillingId(bill.externalBillingId());
        row.setActualUnits(bill.actualUnits());
        row.setUpdatedAt(LocalDateTime.now());
        ledger.updateById(row);
        update(pool, Math.addExact(pool.getConsumedUnits() - row.getQuoteUpperBound(), bill.actualUnits()));
        return row;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = RunEpochService.Held.class)
    public void startAudio(long project, String key, String target, long actor, Long runId, Long epoch) {
        var pool = pools.ensurePool(project);
        reserveAndBegin(new Intent(project, runId, epoch, key, target, "AUDIO", pool.getAudioQuoteUpperBound(), actor), null);
    }

    public List<ChargeReservation> recent(long project, Long beforeId) {
        return ledger.selectList(Wrappers.<ChargeReservation>lambdaQuery()
                .eq(ChargeReservation::getProjectId, project)
                .lt(beforeId != null, ChargeReservation::getId, beforeId)
                .orderByDesc(ChargeReservation::getId).last("LIMIT 100"));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = RunEpochService.Held.class)
    public void reserveAndBegin(Intent intent, String prepaidRun) {
        // reserve 已持有池与批次锁，并完成工期校验。期间不能再次触发会提交事务的挂起。
        var row = reserve(intent, prepaidRun);
        if (transition(row.getSubmissionKey(), "SUBMITTING", "RESERVED") != 1) {
            throw frozen();
        }
    }

    /** 只退还尚未划拨到任何作业的入口额度，绝不修改已发出、已冻结或已结算的预占。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void releaseUnallocated(long project, String runId) {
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

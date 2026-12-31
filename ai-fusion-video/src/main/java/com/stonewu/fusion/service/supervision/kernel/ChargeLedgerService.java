package com.stonewu.fusion.service.supervision.kernel;

import java.math.RoundingMode;
import java.util.Arrays;
import java.util.TreeMap;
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
    public static final String ACCRUED = "ACCRUED_PENDING_RECONCILE";
    public static final String UNKNOWN = "FROZEN_UNKNOWN_CHARGE";
    private final AuthoritativePricingService pricing;
    private final BurnRateBreaker breaker;
    private final ChargeReservationMapper ledger;
    private final ChargeReconciliationMapper reconciliations;
    private final ExecutionCoordinationMapper coordination;
    private final DispatchGuard dispatch;
    private final OrphanArtifactMapper orphans;
    private final ProductionRunMapper runs;
    private final RunEpochService epochs;
    private final ProjectBudgetMapper pools;
    private final EpisodeBudgets budgets;
    private final ComputeLedgerMapper credits;
    private final ObjectProvider<UserService> users;
    private final ObjectProvider<CanvasAccessPolicy> access;
    private final CanvasJson json;

    public record Intent(long projectId, Long runId, Long runEpoch, String submissionKey, String targetKey,
                         String modality, Integer quoteUpperBound, long actorId, Quote quote, List<Long> shots) {
        public Intent(long projectId, Long runId, Long runEpoch, String submissionKey, String targetKey,
                      String modality, Integer quoteUpperBound, long actorId, Quote quote) {
            this(projectId, runId, runEpoch, submissionKey, targetKey, modality, quoteUpperBound, actorId, quote, List.of());
        }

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
    // 与管理员修改全局限额互斥。普通任务共享读锁，互相之间无排他等待。
    public void lockDispatch() {
        coordination.lockGenerationDispatch();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void lockReservedForCancellation(long project, List<String> jobIds) {
        lockDispatch();
        budgets.lockAll(project);
        ledger.selectList(Wrappers.<ChargeReservation>lambdaQuery()
                        .select(ChargeReservation::getProjectId, ChargeReservation::getRunId)
                        .eq(ChargeReservation::getProjectId, project)
                        .eq(ChargeReservation::getStatus, "RESERVED")
                        .in(ChargeReservation::getSubmissionKey, jobIds)
                        .orderByAsc(ChargeReservation::getRunId))
                .stream().map(ChargeReservation::getRunId).filter(Objects::nonNull).distinct().forEach(runs::selectByIdForUpdate);
    }

    void lockExisting(ChargeReservation row) {
        account(row.getProjectId(), row.getBucketId());
        if (row.getRunId() != null) {
            runs.selectByIdForUpdate(row.getRunId());
        }
    }

    public void requireAvailable(ProjectBudgetEntity pool, Set<String> targets) {
        budgets.requireSolvent(pool);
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
        if (reserved > 0 && reserved > (long) pool.getConsumedUnits() + budgets.spent(pool.getProjectId())) {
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
        var account = account(project, budgets.resolve(project, null, List.of(shot)));
        requireAvailable(account.pool(), Set.of("shotId:" + json.hash(shot)));
        if (account.used() >= effectiveLimit(account)) {
            throw EpisodeBudgets.exceeded();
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

    private record Account(ProjectBudgetEntity pool, EpisodeBudgetBucket bucket) {
        int used() {
            return bucket == null ? pool.getConsumedUnits() : bucket.getConsumedUnits();
        }

        int limit() {
            return bucket == null ? pool.getMaxComputeUnits() : bucket.getAllocatedUnits();
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void lockShotBudget(long project, long run, long shot) {
        account(project, budgets.resolve(project, run, List.of(shot)));
    }

    private Account account(long project, Long id) {
        if (id != null) {
            return new Account(pools.ensurePool(project), budgets.lock(project, id));
        }
        pools.ensurePool(project);
        return new Account(pools.selectByProjectIdForUpdate(project), null);
    }

    private long effectiveLimit(Account account) {
        return account.bucket() == null ? account.limit() - budgets.allocated(account.pool().getProjectId())
                : account.limit();
    }

    private void update(Account account, int total) {
        if (account.bucket() != null) {
            budgets.write(account.bucket(), total);
            return;
        }
        var pool = account.pool();
        budgets.adjustGlobal((long) total - pool.getConsumedUnits());
        update(pool, total);
    }

    private ChargeReservation reserve(Intent intent, String prepaidRun, Set<String> targets) {
        dispatch.requireOpen();
        long project = intent.projectId();
        Long bucketId = budgets.resolve(project, intent.runId(), intent.shots());
        var account = account(project, bucketId);
        var pool = account.pool();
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
                    || !Objects.equals(existing.getBucketId(), bucketId)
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
        if ("AUDIO".equals(intent.modality()) && pool.getAudioQuoteUpperBound() != null
                && quote > pool.getAudioQuoteUpperBound()) {
            throw epochs.suspend(project, run, "AUDIO_QUOTE_EXCEEDED", intent.actorId());
        }
        // MCP 入口已按根运行预扣。只转用同一运行尚未分配的额度，不能复用已派发的预扣。
        var credit = prepaidRun == null ? null : credits.selectOne(Wrappers.<ComputeLedgerEntity>lambdaQuery()
                .eq(ComputeLedgerEntity::getProjectId, project).eq(ComputeLedgerEntity::getRunId, prepaidRun)
                .gt(ComputeLedgerEntity::getUnallocatedUnits, 0).last("LIMIT 1 FOR UPDATE"));
        // 每个 MCP 目标只替换一份入口预扣。真实上界较低时，同事务归还差额。
        int used = credit == null ? 0 : Math.min(credit.getUnitsDelta() / credit.getTargetCount(),
                credit.getUnallocatedUnits());
        if (credit != null && !Objects.equals(credit.getBucketId(), bucketId)) {
            throw frozen();
        }
        long total = (long) account.used() + quote - used;
        if (total > effectiveLimit(account)) {
            throw epochs.suspend(project, run, "BUDGET_EXCEEDED", intent.actorId());
        }
        breaker.admit(project, quote, null);
        if (credit != null) {
            int remaining = credit.getUnallocatedUnits();
            if (credits.update(null, Wrappers.<ComputeLedgerEntity>lambdaUpdate()
                    .eq(ComputeLedgerEntity::getId, credit.getId())
                    .eq(ComputeLedgerEntity::getUnallocatedUnits, remaining)
                    .set(ComputeLedgerEntity::getUnallocatedUnits, remaining - used)) != 1) {
                throw frozen();
            }
        }
        update(account, Math.toIntExact(total));
        var row = new ChargeReservation();
        row.setProjectId(project);
        row.setBudgetPoolId(pool.getId());
        row.setBucketId(bucketId);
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
            // 算力单元是内部账本币种，不能标作云商现金扣款。
            row.setCurrency("AFV_UNIT");
            var snapshot = Map.of("provider", row.getProviderCode(), "spec", row.getSpecKey(),
                    "unitPrice", intent.quote().effective(), "currency", row.getCurrency(), "rounding", "CEILING");
            row.setRateCardSnapshotJson(json.write(snapshot));
            row.setRateCardVersion("v1-" + json.hash(snapshot));
        }
        row.setAmountUpperBoundProven(true);
        row.setPrepaidRun(used > 0 ? prepaidRun : null);
        row.setPrepaidUnits(used);
        row.setStatus("RESERVED");
        row.setCreatedAt(ledger.reservationTime());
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

    /** 项目结案和回签先固定各集账本。合规否决不受未知账单阻断。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockProjectFunds(long project) {
        lockDispatch();
        budgets.lockAll(project);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void lockForRelease(long project) {
        lockProjectFunds(project);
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
        var account = account(row.getProjectId(), row.getBucketId());
        if (row.getRunId() != null) {
            epochs.requireOpen(epochs.lock(row.getProjectId(), row.getRunId(), row.getRunEpoch()));
        }
        requireAvailable(account.pool(), coveredTargets(row));
        breaker.admit(row.getProjectId(), row.getQuoteUpperBound(), key);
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
            var account = account(row.getProjectId(), row.getBucketId());
            if (row.getRunId() != null) {
                runs.selectByIdForUpdate(row.getRunId());
            }
            if (transition(key, "RELEASED", "RESERVED") == 1) {
                update(account, Math.subtractExact(account.used(), row.getQuoteUpperBound()));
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
        transition(key, UNKNOWN, "SUBMITTING", "ACCEPTED", ACCRUED);
    }

    private int transition(String key, String status, String... from) {
        return ledger.update(null, Wrappers.<ChargeReservation>lambdaUpdate()
                .eq(ChargeReservation::getSubmissionKey, key).in(ChargeReservation::getStatus, (Object[]) from)
                .set(ChargeReservation::getStatus, status).set(ChargeReservation::getUpdatedAt, ledger.reservationTime()));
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
        account(row.getProjectId(), row.getBucketId());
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
        requireAccountant(project, principal);
        if (audit == null || audit.evidence() == null || audit.evidence().isBlank() || audit.evidence().length() > 512
                || audit.note() == null || audit.note().isBlank() || audit.note().length() > 512) {
            throw SupervisionException.invalid("请填写核账凭据与备注");
        }
        return post(project, key, audit.bill(), audit, principal.userId());
    }

    private void requireAccountant(long project, ExecutionPrincipal principal) {
        if (PrincipalScope.current() != null || principal.credentialId() != null
                || SecurityUtils.requireCurrentUserId() != principal.userId()
                || !users.getObject().isAdmin(principal.userId())) {
            throw new SupervisionException(403, "ACCESS_DENIED", "请联系管理员核账", Map.of());
        }
        access.getObject().requireProject(project, new CanvasActor(principal.userId(), principal.teamId()));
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
        var order = find(key);
        if (order == null || order.getProjectId() != project) {
            throw SupervisionException.notFound("预占记录不存在");
        }
        var account = account(project, order.getBucketId());
        var pool = account.pool();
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
                appendAudit(row, account, account.used(), audit, actor);
                row.setUpdatedAt(ledger.reservationTime());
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
        int total = Math.addExact(account.used() - row.getQuoteUpperBound(), bill.actualUnits());
        // 回调、单笔核账与时窗核账共享实扣入口，不再调用事前预占的限额检查。
        if (account.bucket() == null) {
            boolean globalExceeded = budgets.postGlobal((long) total - account.used());
            row.setLateChargeExceeded(globalExceeded || total > effectiveLimit(account));
            update(pool, total);
        } else {
            row.setLateChargeExceeded(budgets.postBucket(account.bucket(), total));
        }
        if (audit != null) {
            appendAudit(row, account, total, audit, actor);
        }
        row.setTerminalState(bill.terminalState());
        row.setStatus("SETTLED");
        row.setExternalBillingId(bill.externalBillingId());
        row.setActualUnits(bill.actualUnits());
        row.setBillingEvidenceHash(evidenceHash(row));
        row.setUpdatedAt(ledger.reservationTime());
        ledger.updateById(row);
        pricing.observe(row);
        return row;
    }

    private void appendAudit(ChargeReservation row, Account account, int total,
                             Reconciliation audit, long actor) {
        var entry = new ChargeReconciliation();
        entry.setProjectId(row.getProjectId());
        entry.setReservationId(row.getId());
        entry.setActorId(actor);
        entry.setCreatedAt(ledger.reservationTime());
        entry.setAuditJson(json.write(Map.of("previousStatus", row.getStatus(), "audit", audit,
                "consumedUnits", total, "maxComputeUnits", effectiveLimit(account),
                "reason", Boolean.TRUE.equals(row.getLateChargeExceeded()) ? "BUDGET_EXCEEDED" : "RECONCILED")));
        reconciliations.insert(entry);
        row.setAuditNote(audit.note());
        row.setEvidence(audit.evidence());
        row.setReviewedBy(actor);
    }

    private String evidenceHash(ChargeReservation row) {
        return json.hash(Arrays.asList(row.getSubmissionKey(), row.getProviderCode(), row.getProviderRequestId(),
                row.getRawUsageJson() == null ? null : json.read(row.getRawUsageJson(), JsonNode.class),
                row.getRateCardVersion(), row.getCurrency(), row.getAccruedUnits(), row.getActualUnits(),
                row.getExternalBillingId(), row.getTerminalState()));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void identify(String key, String id) {
        lockDispatch();
        if (id.isBlank() || id.length() > 191) {
            throw SupervisionException.invalid("云商请求编号无效");
        }
        ledger.update(null, Wrappers.<ChargeReservation>lambdaUpdate().eq(ChargeReservation::getSubmissionKey, key)
                .eq(ChargeReservation::getStatus, "SUBMITTING").isNull(ChargeReservation::getProviderRequestId)
                .set(ChargeReservation::getProviderRequestId, id));
    }

    /** 远端用量不释放预占。只有原生回执或管理员核销能写 actualUnits。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void observe(String key, String requestId, Object usage, BigDecimal quantity) {
        lockDispatch();
        var row = ledger.selectOne(Wrappers.<ChargeReservation>lambdaQuery()
                .eq(ChargeReservation::getSubmissionKey, key).last("FOR UPDATE"));
        if (row == null || row.getRateCardSnapshotJson() == null || UNKNOWN.equals(row.getStatus())) {
            return;
        }
        if (requestId != null && (requestId.isBlank() || requestId.length() > 191)) {
            throw SupervisionException.invalid("云商请求编号无效");
        }
        if (row.getRawUsageJson() != null) {
            if (!Objects.equals(row.getProviderRequestId(), requestId)
                    || !json.hash(json.read(row.getRawUsageJson(), JsonNode.class)).equals(json.hash(usage))) {
                throw SupervisionException.invalid("同一订单的用量证据不一致");
            }
            return;
        }
        if (!Set.of("SUBMITTING", "ACCEPTED", "SETTLED").contains(row.getStatus())) {
            throw frozen();
        }
        row.setProviderRequestId(requestId);
        row.setRawUsageJson(json.write(usage));
        if (quantity != null && quantity.signum() > 0) {
            var price = json.read(row.getRateCardSnapshotJson(), JsonNode.class).required("unitPrice").decimalValue();
            int accrued = price.multiply(quantity).setScale(0, RoundingMode.CEILING).intValueExact();
            row.setAccruedUnits(accrued);
            if (!"SETTLED".equals(row.getStatus())) {
                row.setStatus(ACCRUED);
            }
        }
        row.setBillingEvidenceHash(evidenceHash(row));
        row.setUpdatedAt(ledger.reservationTime());
        ledger.updateById(row);
    }

    public record Line(String providerRequestId, Bill bill) {
    }

    public record Statement(String provider, LocalDateTime start, LocalDateTime end, String currency,
                            String evidence, long total, List<Line> lines) {
    }

    public record Difference(long accrued, long actual, long delta, int entries) {
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Difference reconcileWindow(long project, Statement statement, ExecutionPrincipal principal) {
        lockDispatch();
        requireAccountant(project, principal);
        if (statement == null || statement.provider() == null || statement.start() == null || statement.end() == null
                || !statement.start().isBefore(statement.end()) || statement.end().isAfter(ledger.reservationTime())
                || statement.evidence() == null || statement.evidence().isBlank() || statement.evidence().length() > 512
                || statement.lines() == null || statement.lines().isEmpty()) {
            throw SupervisionException.invalid("请提供完整的独占子账户对账单与已结束时窗");
        }
        var rows = ledger.selectList(Wrappers.<ChargeReservation>lambdaQuery()
                .eq(ChargeReservation::getProviderCode, statement.provider())
                .ge(ChargeReservation::getCreatedAt, statement.start()).lt(ChargeReservation::getCreatedAt, statement.end())
                .notIn(ChargeReservation::getStatus, "RELEASED", "RESERVED").orderByAsc(ChargeReservation::getId));
        budgets.lockAll(project);
        rows.stream().filter(r -> r.getProjectId() == project).map(ChargeReservation::getRunId)
                .filter(Objects::nonNull).distinct().sorted().forEach(runs::selectByIdForUpdate);
        var index = new TreeMap<String, Bill>();
        long actual = 0;
        for (var line : statement.lines()) {
            if (line == null || line.providerRequestId() == null || line.bill() == null
                    || index.put(line.providerRequestId(), line.bill()) != null) {
                throw SupervisionException.invalid("对账明细缺失或重复");
            }
            actual = Math.addExact(actual, line.bill().actualUnits());
        }
        if (index.size() != rows.size() || actual != statement.total()) {
            throw SupervisionException.invalid("对账明细与时窗总额不一致");
        }
        long accrued = 0;
        for (var row : rows) {
            if (row.getProjectId() != project || row.getProviderRequestId() == null
                    || !index.containsKey(row.getProviderRequestId()) || !Objects.equals(row.getCurrency(), statement.currency())
                    || !Set.of(ACCRUED, "SETTLED", UNKNOWN).contains(row.getStatus())) {
                throw SupervisionException.invalid("请核对独占子账户、订单状态、请求编号及币种");
            }
            accrued = Math.addExact(accrued, row.getAccruedUnits() == null ? 0 : row.getAccruedUnits());
            var bill = index.get(row.getProviderRequestId());
            var note = statement.start() + " 至 " + statement.end() + "，全额 " + actual + " " + statement.currency();
            post(project, row.getSubmissionKey(), bill,
                    new Reconciliation(bill, statement.evidence(), note), principal.userId());
        }
        return new Difference(accrued, actual, actual - accrued, rows.size());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void beginInference(long project, String key, String target, String kind, AiModel model, long actor) {
        lockDispatch();
        var price = pricing.find(AuthoritativePricingService.provider(model.getApiConfigId()), kind,
                model.getCode() + "/token");
        boolean tokens = price != null;
        if (tokens && (model.getContextWindow() == null || model.getContextWindow() <= 0)) {
            throw SupervisionException.invalid("请配置模型上下文上限");
        }
        var rate = pricing.quote(model, kind, price == null ? "request" : "token",
                tokens ? price.getBaseUnitPrice() : BigDecimal.ONE,
                tokens ? BigDecimal.valueOf(model.getContextWindow()) : BigDecimal.ONE);
        reserveAndBegin(new Intent(project, null, null, key, target, kind, rate.upperBound(), actor, rate), null);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void inferenceResult(String key, String requestId, JsonNode nativeUsage, long input, long output) {
        lockDispatch();
        var row = find(key);
        if (row == null) {
            return;
        }
        boolean tokens = row.getSpecKey().endsWith("/token");
        var usage = json.object(Map.of("requests", 1));
        if (nativeUsage != null && nativeUsage.isObject()) {
            usage.set("native", nativeUsage);
        }
        var amount = tokens ? input < 0 || output < 0 ? null : BigDecimal.valueOf(Math.addExact(input, output))
                : BigDecimal.ONE;
        observe(key, requestId, usage, amount);
        if (amount == null) {
            freezeUnknown(key);
        }
    }

    public Intent audioIntent(long project, String key, String target, long actor, Long runId, Long epoch,
                              AiModel model, Integer base) {
        var quote = pricing.quote(model, "AUDIO", "request", BigDecimal.valueOf(base == null ? 0 : base), BigDecimal.ONE);
        var shots = target.matches("dialogue:[1-9][0-9]*")
                ? List.of(Long.parseLong(target.substring("dialogue:".length()))) : List.<Long>of();
        return new Intent(project, runId, epoch, key, target, "AUDIO", quote.upperBound(), actor, quote, shots);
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
        breaker.admit(row.getProjectId(), row.getQuoteUpperBound(), row.getSubmissionKey());
        if (transition(row.getSubmissionKey(), "SUBMITTING", "RESERVED") != 1) {
            throw frozen();
        }
    }

    /** 只退还尚未划拨到任何作业的入口额度，绝不修改已发出、已冻结或已结算的预占。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void releaseUnallocated(long project, String runId) {
        lockDispatch();
        var order = credits.selectOne(Wrappers.<ComputeLedgerEntity>lambdaQuery()
                .eq(ComputeLedgerEntity::getProjectId, project).eq(ComputeLedgerEntity::getRunId, runId)
                .gt(ComputeLedgerEntity::getUnallocatedUnits, 0));
        if (order == null) {
            return;
        }
        var account = account(project, order.getBucketId());
        var credit = credits.selectOne(Wrappers.<ComputeLedgerEntity>lambdaQuery()
                .eq(ComputeLedgerEntity::getProjectId, project).eq(ComputeLedgerEntity::getRunId, runId)
                .gt(ComputeLedgerEntity::getUnallocatedUnits, 0).last("FOR UPDATE"));
        if (credit == null) {
            return;
        }
        update(account, Math.subtractExact(account.used(), credit.getUnallocatedUnits()));
        credit.setUnallocatedUnits(0);
        credits.updateById(credit);
    }
}

package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.service.supervision.kernel.EpisodeBudgets;
import com.stonewu.fusion.service.supervision.kernel.AuthoritativePricingService;
import org.springframework.beans.factory.annotation.Autowired;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.asset.AssetItem;
import com.stonewu.fusion.entity.script.Script;
import com.stonewu.fusion.entity.script.ScriptSceneItem;
import com.stonewu.fusion.entity.storyboard.Storyboard;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.ComputeLedgerEntity;
import com.stonewu.fusion.entity.supervision.DecisionInboxEntity;
import com.stonewu.fusion.entity.supervision.MediaPrecheckEntity;
import com.stonewu.fusion.entity.supervision.ProjectBudgetEntity;
import com.stonewu.fusion.entity.supervision.TargetGovernanceEntity;
import com.stonewu.fusion.entity.supervision.TargetReviewEventEntity;
import com.stonewu.fusion.mapper.asset.AssetItemMapper;
import com.stonewu.fusion.mapper.asset.AssetMapper;
import com.stonewu.fusion.mapper.script.ScriptMapper;
import com.stonewu.fusion.mapper.script.ScriptSceneItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardMapper;
import com.stonewu.fusion.mapper.supervision.ComputeLedgerMapper;
import com.stonewu.fusion.mapper.supervision.DecisionInboxMapper;
import com.stonewu.fusion.mapper.supervision.MediaPrecheckMapper;
import com.stonewu.fusion.mapper.supervision.ProjectBudgetMapper;
import com.stonewu.fusion.mapper.supervision.TargetGovernanceMapper;
import com.stonewu.fusion.mapper.supervision.TargetReviewEventMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 能力五：工序漏斗实时可观测统计与算力预算护栏（Budget Gate）
 */
@Service
@RequiredArgsConstructor
public class BudgetObservabilityService {
    public static final int DEFAULT_IMAGE_COST = AuthoritativePricingService.IMAGE;
    @Autowired
    private ApprovalDependencyDigestService dependencies;
    @Autowired
    private EpisodeBudgets wallets;

    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };

    private final ProjectBudgetMapper budgetMapper;
    private final ChargeLedgerService charges;
    private final ComputeLedgerMapper ledgerMapper;
    private final DecisionInboxMapper decisionMapper;
    private final TargetGovernanceMapper governanceMapper;
    private final TargetReviewEventMapper reviewEventMapper;
    private final MediaPrecheckMapper precheckMapper;
    private final ScriptMapper scriptMapper;
    private final ScriptSceneItemMapper scriptSceneMapper;
    private final AssetMapper assetMapper;
    private final AssetItemMapper assetItemMapper;
    private final StoryboardMapper storyboardMapper;
    private final StoryboardItemMapper storyboardItemMapper;
    private final PlatformTransactionManager transactionManager;
    private final CanvasJson json;

    public record BudgetStatus(
            Long projectId,
            int maxComputeUnits,
            int warningThresholdPct,
            int consumedUnits,
            int remainingUnits,
            double usagePct,
            int imageUnitCost,
            int videoUnitCost,
            int imageRuns,
            int videoRuns,
            boolean hardStopEnabled,
            boolean warningTriggered,
            boolean budgetExceeded,
            int version,
            List<ComputeLedgerEntity> recentLedger, Integer audioQuoteUpperBound) {
    }

    public record DefectRankItem(String tag, String label, int count) {
    }

    public record PipelineFunnel(
            Long projectId,
            Map<String, Integer> stageTotals,
            Map<String, Integer> stateDistribution,
            double gateFirstPassRatePct,
            int precheckTotal,
            int precheckPassed,
            Map<String, Integer> reworkDistribution,
            List<DefectRankItem> topDefects,
            BudgetStatus budget) {
    }

    @Transactional(rollbackFor = Exception.class)
    public ProjectBudgetEntity getOrCreateBudget(Long projectId) {
        charges.lockDispatch();
        ProjectBudgetEntity existing = budgetMapper.selectOne(
                Wrappers.<ProjectBudgetEntity>lambdaQuery().eq(ProjectBudgetEntity::getProjectId, projectId));
        if (existing != null) {
            return existing;
        }
        ProjectBudgetEntity created = initial(projectId);
        try {
            budgetMapper.insert(created);
            return created;
        } catch (DuplicateKeyException duplicate) {
            ProjectBudgetEntity raced = budgetMapper.selectOne(
                    Wrappers.<ProjectBudgetEntity>lambdaQuery().eq(ProjectBudgetEntity::getProjectId, projectId));
            if (raced != null) {
                return raced;
            }
            throw duplicate;
        }
    }

    private ProjectBudgetEntity lockBudgetForUpdate(Long projectId) {
        ProjectBudgetEntity existing = budgetMapper.selectOne(
                Wrappers.<ProjectBudgetEntity>lambdaQuery().eq(ProjectBudgetEntity::getProjectId, projectId));
        if (existing == null) {
            ensureBudgetRowExistsInNewTransaction(projectId);
        }
        ProjectBudgetEntity locked = budgetMapper.selectByProjectIdForUpdate(projectId);
        return locked != null ? locked : getOrCreateBudget(projectId);
    }

    private void ensureBudgetRowExistsInNewTransaction(Long projectId) {
        if (transactionManager == null) {
            budgetMapper.insertIgnoreIfAbsent(projectId);
            return;
        }
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        template.executeWithoutResult(status -> budgetMapper.insertIgnoreIfAbsent(projectId));
    }

    public boolean isRunAlreadyCharged(Long projectId, String runId) {
        if (projectId == null || runId == null || runId.isBlank()) {
            return false;
        }
        Long count = ledgerMapper.selectCount(Wrappers.<ComputeLedgerEntity>lambdaQuery()
                .eq(ComputeLedgerEntity::getProjectId, projectId)
                .eq(ComputeLedgerEntity::getRunId, runId.trim())
                .ne(ComputeLedgerEntity::getOperationType, "BUDGET_TOPUP"));
        return count != null && count > 0;
    }

    private ProjectBudgetEntity initial(Long projectId) {
        return ProjectBudgetEntity.builder()
                .projectId(projectId)
                .maxComputeUnits(20000)
                .audioQuoteUpperBound(20)
                .warningThresholdPct(80)
                .consumedUnits(0)
                .imageUnitCost(DEFAULT_IMAGE_COST)
                .videoUnitCost(AuthoritativePricingService.VIDEO)
                .imageRuns(0)
                .videoRuns(0)
                .hardStopEnabled(1)
                .version(0)
                .updateTime(LocalDateTime.now())
                .build();
    }

    public int videoQuote(Long project) {
        return snapshot(project).videoUnitCost();
    }

    public BudgetStatus snapshot(Long projectId) {
        var row = budgetMapper.selectOne(Wrappers.<ProjectBudgetEntity>lambdaQuery()
                .eq(ProjectBudgetEntity::getProjectId, projectId));
        return toBudgetStatus(row == null ? initial(projectId) : row, List.of());
    }

    public BudgetStatus getBudgetStatus(Long projectId) {
        // 已存在的预算快照只读，首次建池走独立的短事务，避免内部调用绕过事务代理。
        ProjectBudgetEntity budget = budgetMapper.selectOne(
                Wrappers.<ProjectBudgetEntity>lambdaQuery().eq(ProjectBudgetEntity::getProjectId, projectId));
        if (budget == null) {
            budget = new TransactionTemplate(transactionManager).execute(status -> getOrCreateBudget(projectId));
        }
        List<ComputeLedgerEntity> recent = ledgerMapper.selectList(
                Wrappers.<ComputeLedgerEntity>lambdaQuery()
                        .eq(ComputeLedgerEntity::getProjectId, projectId)
                        .orderByDesc(ComputeLedgerEntity::getCreateTime)
                        .last("LIMIT 30"));
        return toBudgetStatus(budget, recent);
    }

    @Transactional(rollbackFor = Exception.class)
    public BudgetStatus updateBudgetConfig(Long projectId, Integer maxComputeUnits, Integer warningThresholdPct,
                                           Integer imageUnitCost, Integer videoUnitCost, Boolean hardStopEnabled) {
        charges.lockDispatch();
        return updateBudgetConfig(projectId, maxComputeUnits, warningThresholdPct, imageUnitCost,
                videoUnitCost, hardStopEnabled, null);
    }

    @Transactional(rollbackFor = Exception.class)
    public BudgetStatus updateBudgetConfig(Long projectId, Integer maxComputeUnits, Integer warningThresholdPct,
            Integer imageUnitCost, Integer videoUnitCost, Boolean hardStopEnabled, Integer audioQuoteUpperBound) {
        charges.lockDispatch();
        ProjectBudgetEntity budget = lockBudgetForUpdate(projectId);
        if (audioQuoteUpperBound != null) {
            if (audioQuoteUpperBound <= 0) {
                throw SupervisionException.invalid("音频报价上限须为正整数");
            }
            budget.setAudioQuoteUpperBound(audioQuoteUpperBound);
        }
        if (maxComputeUnits != null) {
            if (maxComputeUnits < 0) {
                throw SupervisionException.invalid("预算上限不能为负数");
            }
            wallets.requireCapacity(budget, maxComputeUnits);
            budget.setMaxComputeUnits(maxComputeUnits);
        }
        if (warningThresholdPct != null) {
            if (warningThresholdPct < 1 || warningThresholdPct > 100) {
                throw SupervisionException.invalid("预警阈值须在 1 至 100 之间");
            }
            budget.setWarningThresholdPct(warningThresholdPct);
        }
        if (imageUnitCost != null && imageUnitCost >= 0) {
            budget.setImageUnitCost(imageUnitCost);
        }
        if (videoUnitCost != null && videoUnitCost >= 0) {
            budget.setVideoUnitCost(videoUnitCost);
        }
        if (hardStopEnabled != null) {
            budget.setHardStopEnabled(hardStopEnabled ? 1 : 0);
        }
        budget.setVersion((budget.getVersion() == null ? 0 : budget.getVersion()) + 1);
        budget.setUpdateTime(LocalDateTime.now());
        budgetMapper.updateById(budget);
        return getBudgetStatus(projectId);
    }

    @Transactional(rollbackFor = Exception.class)
    public BudgetStatus approveTopUp(Long projectId, int additionalUnits, Long actorId, String note) {
        charges.lockDispatch();
        if (additionalUnits <= 0) {
            throw SupervisionException.invalid("追加算力单元数必须大于 0");
        }
        ProjectBudgetEntity budget = lockBudgetForUpdate(projectId);
        int currentMax = budget.getMaxComputeUnits() == null ? 0 : budget.getMaxComputeUnits();
        budget.setMaxComputeUnits(currentMax + additionalUnits);
        budget.setVersion((budget.getVersion() == null ? 0 : budget.getVersion()) + 1);
        budget.setUpdateTime(LocalDateTime.now());
        budgetMapper.updateById(budget);

        ledgerMapper.insert(ComputeLedgerEntity.builder()
                .projectId(projectId)
                .operationType("BUDGET_TOPUP")
                .targetCount(1)
                .unitsDelta(additionalUnits)
                .note(note == null || note.isBlank() ? "人类决策台批准追加算力额度" : note.trim())
                .actorId(actorId)
                .createTime(LocalDateTime.now())
                .build());
        return getBudgetStatus(projectId);
    }

    /**
     * Budget Gate 硬拦截校验并扣减预算（InnoDB 行级排他锁防并发超扣与丢账，按 runId 自动去重）。
     * 注意：若超预算，需在独立新事务持久化决策台审批项，避免随外层业务回滚丢失。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public BudgetStatus checkAndConsume(Long projectId, String operationType, int targetCount,
                                        String runId, String requestId, Long actorId) {
        charges.lockDispatch();
        return checkAndConsume(projectId, operationType, targetCount, runId, requestId, actorId, Set.of());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public BudgetStatus checkAndConsume(Long projectId, String operationType, int targetCount, String runId,
                                        String requestId, Long actorId, Set<String> targets) {
        charges.lockDispatch();
        if (projectId == null) {
            return null;
        }
        return consume(projectId, operationType, targetCount, runId, requestId, actorId, targets, null, List.of());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public BudgetStatus consume(Long projectId, String operationType, int targetCount, String runId, String requestId,
                                Long actorId, Set<String> targets, Long productionRun, List<Long> shots) {
        charges.lockDispatch();
        int safeCount = Math.max(1, targetCount);
        var bucketId = wallets.resolve(projectId, productionRun, shots);
        var bucket = bucketId == null ? null : wallets.lock(projectId, bucketId);
        var budget = bucket == null ? lockBudgetForUpdate(projectId) : budgetMapper.ensurePool(projectId);
        if (runId != null && !runId.isBlank() && isRunAlreadyCharged(projectId, runId)) {
            return getBudgetStatus(projectId);
        }
        charges.requireAvailable(budget, targets);
        int unitCost = "STORYBOARD_VIDEO".equalsIgnoreCase(operationType)
                ? (budget.getVideoUnitCost() == null ? AuthoritativePricingService.VIDEO : budget.getVideoUnitCost())
                : (budget.getImageUnitCost() == null ? DEFAULT_IMAGE_COST : budget.getImageUnitCost());
        int required = Math.multiplyExact(safeCount, unitCost);
        int consumed = bucket == null ? budget.getConsumedUnits() : bucket.getConsumedUnits();
        long assigned = bucket == null ? wallets.allocated(projectId) : 0;
        int maxUnits = bucket == null ? Math.toIntExact(budget.getMaxComputeUnits() - assigned) : bucket.getAllocatedUnits();
        boolean hardStop = budget.getHardStopEnabled() == null || budget.getHardStopEnabled() == 1;

        if ((hardStop || bucket != null || assigned > 0) && (long) consumed + required > maxUnits) {
            int shortfall = (consumed + required) - maxUnits;
            int recommendedTopUp = Math.max(shortfall, unitCost * 2);
            Long decisionId = runInNewTransaction(() -> upsertBudgetEscalation(
                    projectId, operationType, safeCount, consumed, maxUnits, required, recommendedTopUp, actorId));
            throw SupervisionException.budgetExceeded(projectId, consumed, maxUnits, required, decisionId);
        }

        if (bucket != null) {
            wallets.write(bucket, Math.addExact(consumed, required));
        } else {
            wallets.adjustGlobal(required);
            budget.setConsumedUnits(Math.addExact(consumed, required));
            if ("STORYBOARD_VIDEO".equalsIgnoreCase(operationType)) {
                budget.setVideoRuns((budget.getVideoRuns() == null ? 0 : budget.getVideoRuns()) + safeCount);
            } else {
                budget.setImageRuns((budget.getImageRuns() == null ? 0 : budget.getImageRuns()) + safeCount);
            }
            budget.setVersion((budget.getVersion() == null ? 0 : budget.getVersion()) + 1);
            budget.setUpdateTime(LocalDateTime.now());
            budgetMapper.updateById(budget);
        }

        ledgerMapper.insert(ComputeLedgerEntity.builder()
                .projectId(projectId).bucketId(bucketId)
                .runId(runId == null || runId.isBlank() ? null : runId.trim())
                .requestId(requestId)
                .operationType(operationType)
                .targetCount(safeCount)
                .unitsDelta(required)
                .unallocatedUnits(runId == null ? null : required)
                .note("生成任务算力扣减：" + operationType + " x" + safeCount)
                .actorId(actorId)
                .createTime(LocalDateTime.now())
                .build());
        return getBudgetStatus(projectId);
    }

    private Long runInNewTransaction(Supplier<Long> action) {
        if (transactionManager == null) {
            return action.get();
        }
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template.execute(status -> action.get());
    }

    public Long upsertBudgetEscalation(Long projectId, String operationType, int targetCount,
                                       int consumed, int maxUnits, int required,
                                       int recommendedTopUp, Long actorId) {
        DecisionInboxEntity existing = decisionMapper.selectOne(
                Wrappers.<DecisionInboxEntity>lambdaQuery()
                        .eq(DecisionInboxEntity::getProjectId, projectId)
                        .eq(DecisionInboxEntity::getCategory, "BUDGET_EXCEEDED")
                        .eq(DecisionInboxEntity::getStatus, "PENDING")
                        .orderByDesc(DecisionInboxEntity::getCreateTime)
                        .last("LIMIT 1"));
        String evidence = json.write(Map.of(
                "operationType", operationType,
                "targetCount", targetCount,
                "consumedUnits", consumed,
                "maxComputeUnits", maxUnits,
                "requiredUnits", required,
                "recommendedTopUpUnits", recommendedTopUp));
        String summary = String.format(
                "请求 %s（%d 个目标）预计消耗 %d 单元，当前已用 %d/%d 单元，超出预算上限，建议追加 %d 单元。",
                operationType, targetCount, required, consumed, maxUnits, recommendedTopUp);
        LocalDateTime now = LocalDateTime.now();
        if (existing != null) {
            existing.setSummary(summary);
            existing.setEvidenceJson(evidence);
            existing.setRequestedBudgetUnits(recommendedTopUp);
            existing.setVersion((existing.getVersion() == null ? 0 : existing.getVersion()) + 1);
            existing.setUpdateTime(now);
            dependencies.bind(existing, List.of());
            decisionMapper.updateById(existing);
            return existing.getId();
        }
        DecisionInboxEntity created = DecisionInboxEntity.builder()
                .projectId(projectId)
                .decisionType("EXCEPTION_ESCALATION")
                .category("BUDGET_EXCEEDED")
                .title("算力预算超限审批")
                .summary(summary)
                .status("PENDING")
                .evidenceJson(evidence)
                .requestedBy(actorId)
                .requesterRole("BUDGET_GATE")
                .requestedBudgetUnits(recommendedTopUp)
                .version(0)
                .createTime(now)
                .updateTime(now)
                .build();
        dependencies.bind(created, List.of());
        decisionMapper.insert(created);
        return created.getId();
    }

    public PipelineFunnel getPipelineFunnel(Long projectId) {
        Script script = scriptMapper.selectOne(
                Wrappers.<Script>lambdaQuery().eq(Script::getProjectId, projectId).last("LIMIT 1"));
        int scriptScenes = script == null ? 0 : Math.toIntExact(scriptSceneMapper.selectCount(
                Wrappers.<ScriptSceneItem>lambdaQuery().eq(ScriptSceneItem::getScriptId, script.getId())));

        List<Asset> assets = assetMapper.selectList(
                Wrappers.<Asset>lambdaQuery().eq(Asset::getProjectId, projectId));
        List<Long> assetIds = assets.stream().map(Asset::getId).toList();
        int assetItems = assetIds.isEmpty() ? 0 : Math.toIntExact(assetItemMapper.selectCount(
                Wrappers.<AssetItem>lambdaQuery().in(AssetItem::getAssetId, assetIds)));

        Storyboard storyboard = storyboardMapper.selectOne(
                Wrappers.<Storyboard>lambdaQuery().eq(Storyboard::getProjectId, projectId).last("LIMIT 1"));
        List<StoryboardItem> shots = storyboard == null ? List.of() : storyboardItemMapper.selectList(
                Wrappers.<StoryboardItem>lambdaQuery().eq(StoryboardItem::getStoryboardId, storyboard.getId()));
        int videoReadyShots = 0;
        for (StoryboardItem shot : shots) {
            boolean hasVideo = (shot.getGeneratedVideoUrl() != null && !shot.getGeneratedVideoUrl().isBlank())
                    || (shot.getVideoUrl() != null && !shot.getVideoUrl().isBlank());
            if (hasVideo) {
                videoReadyShots++;
            }
        }

        Map<String, Integer> stageTotals = new LinkedHashMap<>();
        stageTotals.put("scriptScenes", scriptScenes);
        stageTotals.put("assets", assets.size());
        stageTotals.put("assetItems", assetItems);
        stageTotals.put("shots", shots.size());
        stageTotals.put("videosReady", videoReadyShots);

        List<TargetGovernanceEntity> govRows = governanceMapper.selectList(
                Wrappers.<TargetGovernanceEntity>lambdaQuery().eq(TargetGovernanceEntity::getProjectId, projectId));
        Map<String, Integer> stateDist = new LinkedHashMap<>();
        for (TargetGovernanceState st : TargetGovernanceState.values()) {
            stateDist.put(st.name(), 0);
        }
        Map<String, Integer> reworkDist = new LinkedHashMap<>();
        reworkDist.put("0", 0);
        reworkDist.put("1", 0);
        reworkDist.put("2", 0);
        reworkDist.put("3-5", 0);
        reworkDist.put(">5", 0);

        for (TargetGovernanceEntity row : govRows) {
            stateDist.merge(row.getState(), 1, Integer::sum);
            int reworks = row.getConsecutiveReworks() == null ? 0 : row.getConsecutiveReworks();
            if (reworks <= 0) {
                reworkDist.merge("0", 1, Integer::sum);
            } else if (reworks == 1) {
                reworkDist.merge("1", 1, Integer::sum);
            } else if (reworks == 2) {
                reworkDist.merge("2", 1, Integer::sum);
            } else if (reworks <= 5) {
                reworkDist.merge("3-5", 1, Integer::sum);
            } else {
                reworkDist.merge(">5", 1, Integer::sum);
            }
        }

        List<MediaPrecheckEntity> prechecks = precheckMapper.selectList(
                Wrappers.<MediaPrecheckEntity>lambdaQuery().eq(MediaPrecheckEntity::getProjectId, projectId));
        int precheckPassed = 0;
        for (MediaPrecheckEntity pc : prechecks) {
            if (pc.getPassed() != null && pc.getPassed() == 1) {
                precheckPassed++;
            }
        }

        List<TargetReviewEventEntity> events = reviewEventMapper.selectList(
                Wrappers.<TargetReviewEventEntity>lambdaQuery().eq(TargetReviewEventEntity::getProjectId, projectId));
        int firstPassReviewed = 0;
        int firstPassApproved = 0;
        Map<String, Integer> defectCounts = new LinkedHashMap<>();
        for (TargetReviewEventEntity ev : events) {
            if (ev.getRevisionNo() != null && ev.getRevisionNo() == 1
                    && ("APPROVED".equals(ev.getDecision()) || "LOCKED".equals(ev.getDecision())
                    || "REJECTED".equals(ev.getDecision()) || "PRECHECK_FAILED".equals(ev.getDecision()))) {
                firstPassReviewed++;
                if ("APPROVED".equals(ev.getDecision()) || "LOCKED".equals(ev.getDecision())) {
                    firstPassApproved++;
                }
            }
            if (ev.getDefectTagsJson() != null && !ev.getDefectTagsJson().isBlank()) {
                List<String> tags = json.read(ev.getDefectTagsJson(), STRING_LIST);
                for (String tag : tags) {
                    defectCounts.merge(tag, 1, Integer::sum);
                }
            }
        }

        double firstPassRate = 0.0;
        if (firstPassReviewed > 0) {
            firstPassRate = Math.round(firstPassApproved * 1000.0 / firstPassReviewed) / 10.0;
        } else if (!prechecks.isEmpty()) {
            firstPassRate = Math.round(precheckPassed * 1000.0 / prechecks.size()) / 10.0;
        }

        List<DefectRankItem> topDefects = defectCounts.entrySet().stream()
                .map(entry -> {
                    String label = entry.getKey();
                    try {
                        label = DefectTag.parse(entry.getKey()).getLabel();
                    } catch (SupervisionException ignored) {
                        // 保留原始预检缺陷编码
                    }
                    return new DefectRankItem(entry.getKey(), label, entry.getValue());
                })
                .sorted(Comparator.comparingInt(DefectRankItem::count).reversed())
                .toList();

        return new PipelineFunnel(
                projectId,
                stageTotals,
                stateDist,
                firstPassRate,
                prechecks.size(),
                precheckPassed,
                reworkDist,
                topDefects,
                getBudgetStatus(projectId));
    }

    private BudgetStatus toBudgetStatus(ProjectBudgetEntity budget, List<ComputeLedgerEntity> recent) {
        int maxUnits = budget.getMaxComputeUnits() == null ? 0 : budget.getMaxComputeUnits();
        int consumed = budget.getConsumedUnits() == null ? 0 : budget.getConsumedUnits();
        consumed = Math.addExact(consumed, wallets.spent(budget.getProjectId()));
        int remaining = Math.max(0, maxUnits - consumed);
        double pct = maxUnits <= 0 ? 100.0 : Math.round(consumed * 1000.0 / maxUnits) / 10.0;
        int warnPct = budget.getWarningThresholdPct() == null ? 80 : budget.getWarningThresholdPct();
        boolean hardStop = budget.getHardStopEnabled() == null || budget.getHardStopEnabled() == 1;
        return new BudgetStatus(
                budget.getProjectId(),
                maxUnits,
                warnPct,
                consumed,
                remaining,
                pct,
                budget.getImageUnitCost() == null ? DEFAULT_IMAGE_COST : budget.getImageUnitCost(),
                budget.getVideoUnitCost() == null ? AuthoritativePricingService.VIDEO : budget.getVideoUnitCost(),
                budget.getImageRuns() == null ? 0 : budget.getImageRuns(),
                budget.getVideoRuns() == null ? 0 : budget.getVideoRuns(),
                hardStop,
                pct >= warnPct,
                consumed >= maxUnits,
                budget.getVersion() == null ? 0 : budget.getVersion(),
                recent, budget.getAudioQuoteUpperBound());
    }
}

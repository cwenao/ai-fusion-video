package com.stonewu.fusion.service.supervision.phase2b;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.stonewu.fusion.entity.supervision.AestheticMemoryEntity;
import com.stonewu.fusion.entity.supervision.phase2b.BudgetPoolAllocationEntity;
import com.stonewu.fusion.entity.supervision.phase2b.TournamentCandidateEntity;
import com.stonewu.fusion.entity.supervision.phase2b.TournamentSessionEntity;
import com.stonewu.fusion.mapper.supervision.AestheticMemoryMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.BudgetPoolAllocationMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.TournamentCandidateMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.TournamentSessionMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.AestheticMemoryService;
import com.stonewu.fusion.service.supervision.BudgetObservabilityService;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.TargetKinds;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 模块 2B-1（前半）：发散期多变体赛马（Variant Tournament）与探索/量产双预算池原子核算服务
 */
@Service
public class VariantTournamentService {
    public static final String TRIAL_ANCHOR = "REPRESENTATIVE_TRIAL";
    public static final String POOL_EXPLORATION = "EXPLORATION";
    public static final String POOL_PRODUCTION = "PRODUCTION";
    public static final Set<String> ANCHOR_TYPES = Set.of(
            "CHARACTER_LOOKDEV", "SCENE_KEY_VISUAL", "ACTION_STORYBOARD", "VIDEO_PROMPT_VARIANT");
    private static final List<String> DEFAULT_BRANCH_LABELS = List.of("A", "B", "C", "D");

    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };
    private static final TypeReference<List<AbsorbedTrait>> TRAIT_LIST = new TypeReference<>() {
    };

    private final BudgetPoolAllocationMapper poolMapper;
    private final TournamentSessionMapper sessionMapper;
    private final TournamentCandidateMapper candidateMapper;
    private final AestheticMemoryMapper aestheticMemoryMapper;
    private final AestheticMemoryService aestheticMemoryService;
    private final BudgetObservabilityService budgetService;
    private final Phase2bOwnershipValidator ownershipValidator;
    private final ReactiveEventOutboxService eventOutboxService;
    private final PlatformTransactionManager transactionManager;
    private final CanvasJson json;
    private final ShotRecipeFlywheelService recipeFlywheelService;

    @Autowired
    public VariantTournamentService(
            BudgetPoolAllocationMapper poolMapper,
            TournamentSessionMapper sessionMapper,
            TournamentCandidateMapper candidateMapper,
            AestheticMemoryMapper aestheticMemoryMapper,
            AestheticMemoryService aestheticMemoryService,
            BudgetObservabilityService budgetService,
            Phase2bOwnershipValidator ownershipValidator,
            ReactiveEventOutboxService eventOutboxService,
            PlatformTransactionManager transactionManager,
            CanvasJson json,
            ObjectProvider<ShotRecipeFlywheelService> recipeFlywheelProvider) {
        this.poolMapper = poolMapper;
        this.sessionMapper = sessionMapper;
        this.candidateMapper = candidateMapper;
        this.aestheticMemoryMapper = aestheticMemoryMapper;
        this.aestheticMemoryService = aestheticMemoryService;
        this.budgetService = budgetService;
        this.ownershipValidator = ownershipValidator;
        this.eventOutboxService = eventOutboxService;
        this.transactionManager = transactionManager;
        this.json = json;
        this.recipeFlywheelService = recipeFlywheelProvider == null ? null : recipeFlywheelProvider.getIfAvailable();
    }

    public VariantTournamentService(
            BudgetPoolAllocationMapper poolMapper,
            TournamentSessionMapper sessionMapper,
            TournamentCandidateMapper candidateMapper,
            AestheticMemoryMapper aestheticMemoryMapper,
            AestheticMemoryService aestheticMemoryService,
            BudgetObservabilityService budgetService,
            Phase2bOwnershipValidator ownershipValidator,
            ReactiveEventOutboxService eventOutboxService,
            PlatformTransactionManager transactionManager,
            CanvasJson json) {
        this(poolMapper, sessionMapper, candidateMapper, aestheticMemoryMapper, aestheticMemoryService,
                budgetService, ownershipValidator, eventOutboxService, transactionManager, json, null);
    }

    public record AbsorbedTrait(
            Long sourceCandidateId,
            String dimension,
            String traitNote) {
    }

    public record BudgetPoolStatus(
            Long projectId,
            int explorationQuota,
            int explorationConsumed,
            int explorationRemaining,
            double explorationUsagePct,
            int productionQuota,
            int productionConsumed,
            int productionRemaining,
            double productionUsagePct,
            boolean hardStopEnabled,
            int totalMaxComputeUnits,
            int totalConsumedUnits,
            int version) {
    }

    public record UpdateBudgetPoolsRequest(
            Integer explorationQuota,
            Integer productionQuota,
            Boolean hardStopEnabled) {
    }

    public record CreateTournamentRequest(
            String targetKind,
            Long targetId,
            String anchorType,
            String title,
            String brief,
            Integer maxCandidates) {
    }

    public record SubmitCandidateRequest(
            String branchLabel,
            List<String> strategyTags,
            String compositionFraming,
            String cameraMotion,
            Map<String, Object> durationBeatPlan,
            String promptText,
            String seedValue,
            Map<String, Object> params,
            String mediaResourceId,
            String mediaUrl,
            Integer computeUnitsCost,
            BigDecimal qualityScore) {
    }

    public record ResolveTournamentRequest(
            Long winnerCandidateId,
            List<AbsorbedTrait> absorbedTraits,
            String directorNote) {
    }

    public record CandidateView(
            Long id,
            Long sessionId,
            Long projectId,
            String branchLabel,
            List<String> strategyTags,
            String compositionFraming,
            String cameraMotion,
            Map<String, Object> durationBeatPlan,
            String promptText,
            String seedValue,
            Map<String, Object> params,
            String mediaResourceId,
            String mediaUrl,
            int computeUnitsCost,
            BigDecimal qualityScore,
            String status,
            LocalDateTime createTime) {
    }

    public record TournamentSessionView(
            Long id,
            Long projectId,
            String targetKind,
            Long targetId,
            String anchorType,
            String title,
            String brief,
            int maxCandidates,
            String status,
            Long winnerCandidateId,
            List<AbsorbedTrait> absorbedTraits,
            String mergedConstraintSummary,
            Long aestheticMemoryId,
            LocalDateTime resolvedAt,
            int version,
            LocalDateTime createTime,
            List<CandidateView> candidates) {
    }

    public BudgetPoolStatus getBudgetPoolStatus(Long projectId) {
        BudgetPoolAllocationEntity pool = getOrCreatePool(projectId);
        BudgetObservabilityService.BudgetStatus total = budgetService.getBudgetStatus(projectId);
        return toPoolStatus(pool, total);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public BudgetPoolStatus updateBudgetPools(Long projectId, UpdateBudgetPoolsRequest req) {
        BudgetPoolAllocationEntity locked = lockPoolForUpdate(projectId);
        if (req.explorationQuota() != null) {
            if (req.explorationQuota() < 0) {
                throw SupervisionException.invalid("探索预算池配额不能为负数");
            }
            locked.setExplorationQuota(req.explorationQuota());
        }
        if (req.productionQuota() != null) {
            if (req.productionQuota() < 0) {
                throw SupervisionException.invalid("量产预算池配额不能为负数");
            }
            locked.setProductionQuota(req.productionQuota());
        }
        if (req.hardStopEnabled() != null) {
            locked.setHardStopEnabled(req.hardStopEnabled() ? 1 : 0);
        }
        locked.setVersion((locked.getVersion() == null ? 0 : locked.getVersion()) + 1);
        locked.setUpdateTime(LocalDateTime.now());
        poolMapper.updateById(locked);
        BudgetObservabilityService.BudgetStatus total = budgetService.getBudgetStatus(projectId);
        return toPoolStatus(locked, total);
    }

    /**
     * 双预算池原子扣减（探索池与量产池严格隔离，探索池耗尽不挤占量产池，超限自动升级至第一轮决策台申请提额）。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public BudgetPoolStatus chargePool(Long projectId, String poolType, int units, String reason, Long actorId) {
        if (units < 0) {
            throw SupervisionException.invalid("算力扣减单元数不能为负数");
        }
        String normalizedPool = normalizePoolType(poolType);
        BudgetPoolAllocationEntity locked = lockPoolForUpdate(projectId);
        if (units == 0) {
            return toPoolStatus(locked, budgetService.getBudgetStatus(projectId));
        }

        boolean hardStop = locked.getHardStopEnabled() == null || locked.getHardStopEnabled() == 1;
        if (POOL_EXPLORATION.equals(normalizedPool)) {
            int consumed = safeInt(locked.getExplorationConsumed());
            int quota = safeInt(locked.getExplorationQuota());
            if (hardStop && consumed + units > quota) {
                int recommended = Math.max((consumed + units) - quota, 100);
                Long decisionId = runInNewTransaction(() -> budgetService.upsertBudgetEscalation(
                        projectId, "EXPLORATION_POOL", 1, consumed, quota, units, recommended, actorId));
                throw new SupervisionException(409, "EXPLORATION_POOL_EXCEEDED",
                        "探索赛马预算池额度不足（不挤占量产执行池），已自动提交决策台审批提额",
                        Map.of("projectId", String.valueOf(projectId),
                                "poolType", POOL_EXPLORATION,
                                "consumedUnits", consumed,
                                "quotaUnits", quota,
                                "requiredUnits", units,
                                "decisionId", decisionId == null ? "" : String.valueOf(decisionId)));
            }
            locked.setExplorationConsumed(consumed + units);
        } else {
            int consumed = safeInt(locked.getProductionConsumed());
            int quota = safeInt(locked.getProductionQuota());
            if (hardStop && consumed + units > quota) {
                int recommended = Math.max((consumed + units) - quota, 200);
                Long decisionId = runInNewTransaction(() -> budgetService.upsertBudgetEscalation(
                        projectId, "PRODUCTION_POOL", 1, consumed, quota, units, recommended, actorId));
                throw new SupervisionException(409, "PRODUCTION_POOL_EXCEEDED",
                        "量产执行预算池额度不足，已自动提交决策台审批提额",
                        Map.of("projectId", String.valueOf(projectId),
                                "poolType", POOL_PRODUCTION,
                                "consumedUnits", consumed,
                                "quotaUnits", quota,
                                "requiredUnits", units,
                                "decisionId", decisionId == null ? "" : String.valueOf(decisionId)));
            }
            locked.setProductionConsumed(consumed + units);
        }
        locked.setVersion(safeInt(locked.getVersion()) + 1);
        locked.setUpdateTime(LocalDateTime.now());
        poolMapper.updateById(locked);
        return toPoolStatus(locked, budgetService.getBudgetStatus(projectId));
    }

    @Transactional(rollbackFor = Exception.class)
    public TournamentSessionView createSession(Long projectId, CreateTournamentRequest req, Long actorId) {
        return create(projectId, req, actorId, false);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TournamentSessionView createTrial(Long project, Long shot, int count, long actor) {
        return create(project, new CreateTournamentRequest(TargetKinds.SHOT, shot, TRIAL_ANCHOR,
                "代表镜试制", null, count), actor, true);
    }

    private TournamentSessionView create(Long projectId, CreateTournamentRequest req, Long actorId, boolean trial) {
        if (req == null) {
            throw SupervisionException.invalid("赛马创建参数不能为空");
        }
        String normalizedKind = ownershipValidator.validateTargetOwnership(projectId, req.targetKind(), req.targetId());
        String anchorType = req.anchorType() == null ? "" : req.anchorType().trim().toUpperCase();
        if (!trial && !ANCHOR_TYPES.contains(anchorType)) {
            throw SupervisionException.invalid("不支持的赛马锚点类型: " + req.anchorType());
        }
        if (req.title() == null || req.title().isBlank()) {
            throw SupervisionException.invalid("赛马会话标题不能为空");
        }
        int maxCandidates = req.maxCandidates() == null ? 4 : req.maxCandidates();
        if (maxCandidates < 2 || maxCandidates > 4) {
            throw SupervisionException.invalid("多变体赛马候选数量上限必须在 2 至 4 路之间");
        }

        LocalDateTime now = LocalDateTime.now();
        TournamentSessionEntity session = TournamentSessionEntity.builder()
                .projectId(projectId)
                .targetKind(normalizedKind)
                .targetId(req.targetId())
                .anchorType(anchorType)
                .title(req.title().trim())
                .brief(req.brief() == null ? null : req.brief().trim())
                .maxCandidates(maxCandidates)
                .status(trial ? "RENDERING" : "OPEN")
                .createdBy(actorId)
                .version(0)
                .createTime(now)
                .updateTime(now)
                .build();
        sessionMapper.insert(session);
        return toSessionView(session, List.of());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public CandidateView submitCandidate(Long projectId, Long sessionId, SubmitCandidateRequest req, Long actorId) {
        return submit(projectId, sessionId, req, actorId, false);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public CandidateView submitTrial(Long project, Long session, SubmitCandidateRequest req, long actor) {
        return submit(project, session, req, actor, true);
    }

    private CandidateView submit(Long projectId, Long sessionId, SubmitCandidateRequest req, Long actorId, boolean trial) {
        if (req == null) {
            throw SupervisionException.invalid("候选分支参数不能为空");
        }
        TournamentSessionEntity session = sessionMapper.selectByIdForUpdate(sessionId);
        if (session == null) {
            throw SupervisionException.notFound("赛马会话不存在");
        }
        ownershipValidator.requireProjectMatch(projectId, session.getProjectId(), "赛马会话", sessionId);
        if (trial != TRIAL_ANCHOR.equals(session.getAnchorType())) {
            throw SupervisionException.invalid("代表镜仅接受试制结果");
        }
        if (!(trial ? "RENDERING" : "OPEN").equals(session.getStatus())) {
            throw SupervisionException.invalid("赛马会话已结束，无法继续提交候选分支，当前状态: " + session.getStatus());
        }

        String validatedMediaId = ownershipValidator.validateOptionalMediaReference(
                projectId, req.mediaResourceId(), req.mediaUrl());
        List<TournamentCandidateEntity> existing = listCandidatesBySession(sessionId);
        int maxAllowed = session.getMaxCandidates() == null ? 4 : session.getMaxCandidates();
        if (existing.size() >= maxAllowed) {
            throw new SupervisionException(409, "TOURNAMENT_CAPACITY_REACHED",
                    "当前赛马会话已达到最大候选路数上限（" + maxAllowed + " 路）",
                    Map.of("sessionId", String.valueOf(sessionId), "maxCandidates", maxAllowed));
        }

        String label = resolveBranchLabel(req.branchLabel(), existing);
        for (TournamentCandidateEntity row : existing) {
            if (label.equalsIgnoreCase(row.getBranchLabel())) {
                throw new SupervisionException(409, "CANDIDATE_BRANCH_DUPLICATE",
                        "候选分支标识 " + label + " 已存在",
                        Map.of("sessionId", String.valueOf(sessionId), "branchLabel", label));
            }
        }

        int cost = req.computeUnitsCost() == null ? 0 : req.computeUnitsCost();
        if (!trial && cost > 0) {
            chargePool(projectId, POOL_EXPLORATION, cost,
                    "赛马会话 #" + sessionId + " 分支 " + label + " 探索消耗", actorId);
        }

        LocalDateTime now = LocalDateTime.now();
        TournamentCandidateEntity entity = TournamentCandidateEntity.builder()
                .sessionId(sessionId)
                .projectId(projectId)
                .branchLabel(label)
                .strategyTagsJson(json.write(req.strategyTags() == null ? List.of() : req.strategyTags()))
                .compositionFraming(req.compositionFraming())
                .cameraMotion(req.cameraMotion())
                .durationBeatPlanJson(json.write(req.durationBeatPlan() == null ? Map.of() : req.durationBeatPlan()))
                .promptText(req.promptText())
                .seedValue(req.seedValue())
                .paramsJson(json.write(req.params() == null ? Map.of() : req.params()))
                .mediaResourceId(validatedMediaId)
                .mediaUrl(req.mediaUrl())
                .computeUnitsCost(cost)
                .qualityScore(req.qualityScore())
                .status("SUBMITTED")
                .createdBy(actorId)
                .createTime(now)
                .updateTime(now)
                .build();
        candidateMapper.insert(entity);
        return toCandidateView(entity);
    }

    /**
     * 人类一键选优与跨候选局部特征融合拍板：
     * 1. 行锁校验防并发重复裁定；
     * 2. 生成融合后的结构化约束摘要并自动沉淀至第一轮 AestheticMemoryService 标杆库；
     * 3. 在同一事务写入 TOURNAMENT_RESOLVED 事件至 Outbox。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public TournamentSessionView resolveSession(Long projectId, Long sessionId, ResolveTournamentRequest req,
                                                Long actorId) {
        return resolve(projectId, sessionId, req, actorId, false);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TournamentSessionView resolveTrial(Long project, Long session, ResolveTournamentRequest req, long actor) {
        return resolve(project, session, req, actor, true);
    }

    private TournamentSessionView resolve(Long projectId, Long sessionId, ResolveTournamentRequest req,
                                          Long actorId, boolean trial) {
        if (req == null || req.winnerCandidateId() == null) {
            throw SupervisionException.invalid("必须指定胜出候选编号 winnerCandidateId");
        }
        TournamentSessionEntity session = sessionMapper.selectByIdForUpdate(sessionId);
        if (session == null) {
            throw SupervisionException.notFound("赛马会话不存在");
        }
        ownershipValidator.requireProjectMatch(projectId, session.getProjectId(), "赛马会话", sessionId);
        if (trial != TRIAL_ANCHOR.equals(session.getAnchorType())) {
            throw SupervisionException.invalid("请在代表镜决策卡中确认胜出分支");
        }
        if (!"OPEN".equals(session.getStatus())) {
            throw new SupervisionException(409, "TOURNAMENT_ALREADY_RESOLVED",
                    "赛马会话已完成裁定，禁止重复拍板",
                    Map.of("sessionId", String.valueOf(sessionId), "status", session.getStatus()));
        }

        List<TournamentCandidateEntity> candidates = listCandidatesBySession(sessionId);
        if (candidates.size() < 2) {
            throw SupervisionException.invalid("赛马裁定至少需要 2 路候选分支进行对比");
        }
        Map<Long, TournamentCandidateEntity> byId = new LinkedHashMap<>();
        for (TournamentCandidateEntity c : candidates) {
            byId.put(c.getId(), c);
        }
        TournamentCandidateEntity winner = byId.get(req.winnerCandidateId());
        if (winner == null) {
            throw SupervisionException.notFound("胜出候选分支不存在于当前赛马会话中");
        }

        List<AbsorbedTrait> absorbed = new ArrayList<>();
        if (req.absorbedTraits() != null) {
            for (AbsorbedTrait trait : req.absorbedTraits()) {
                if (trait == null || trait.sourceCandidateId() == null) {
                    continue;
                }
                if (!byId.containsKey(trait.sourceCandidateId())) {
                    throw SupervisionException.invalid("吸收特征来源候选不存在于当前赛马会话: " + trait.sourceCandidateId());
                }
                if (Objects.equals(trait.sourceCandidateId(), winner.getId())) {
                    continue;
                }
                String dim = (trait.dimension() == null || trait.dimension().isBlank())
                        ? "GENERAL"
                        : trait.dimension().trim();
                String note = trait.traitNote() == null ? "" : trait.traitNote().trim();
                absorbed.add(new AbsorbedTrait(trait.sourceCandidateId(), dim, note));
            }
        }

        String mergedSummary = buildMergedConstraintSummary(session, winner, absorbed, byId, req.directorNote());
        LocalDateTime now = LocalDateTime.now();

        for (TournamentCandidateEntity c : candidates) {
            boolean isWinner = Objects.equals(c.getId(), winner.getId());
            boolean isAbsorbed = absorbed.stream().anyMatch(t -> Objects.equals(t.sourceCandidateId(), c.getId()));
            if (isWinner) {
                c.setStatus("WINNER");
            } else if (isAbsorbed) {
                c.setStatus("ABSORBED");
            } else {
                c.setStatus("ARCHIVED");
            }
            c.setUpdateTime(now);
            candidateMapper.updateById(c);
        }

        // 自动沉淀至第一轮审美标杆记忆库
        aestheticMemoryService.recordExemplar(
                projectId,
                session.getTargetKind(),
                session.getTargetId(),
                "赛马胜出标杆：" + session.getTitle() + "（分支 " + winner.getBranchLabel() + "）",
                mergedSummary,
                winner.getMediaUrl(),
                actorId);

        AestheticMemoryEntity exemplarRow = aestheticMemoryMapper.selectOne(
                Wrappers.<AestheticMemoryEntity>lambdaQuery()
                        .eq(AestheticMemoryEntity::getProjectId, projectId)
                        .eq(AestheticMemoryEntity::getRuleType, AestheticMemoryService.TYPE_EXEMPLAR)
                        .eq(AestheticMemoryEntity::getTargetKind, session.getTargetKind())
                        .eq(AestheticMemoryEntity::getTargetId, session.getTargetId())
                        .orderByDesc(AestheticMemoryEntity::getUpdateTime)
                        .last("LIMIT 1"));

        session.setStatus("RESOLVED");
        session.setWinnerCandidateId(winner.getId());
        session.setAbsorbedTraitsJson(json.write(absorbed));
        session.setMergedConstraintSummary(mergedSummary);
        session.setAestheticMemoryId(exemplarRow == null ? null : exemplarRow.getId());
        session.setResolvedBy(actorId);
        session.setResolvedAt(now);
        session.setVersion(safeInt(session.getVersion()) + 1);
        session.setUpdateTime(now);
        sessionMapper.updateById(session);

        // 跨阶段闭环 D：赛马胜出镜头若具备 Phase 2A 8 维 PromptSpec，自动蒸馏写入 ShotRecipe 飞轮
        ShotRecipeFlywheelService.ShotRecipeView distilledRecipe = null;
        if (recipeFlywheelService != null && TargetKinds.SHOT.equals(session.getTargetKind())) {
            distilledRecipe = recipeFlywheelService.autoDistillFromShotSpecIfEligible(
                    projectId,
                    session.getTargetId(),
                    "赛马胜出配方：" + session.getTitle() + "（分支 " + winner.getBranchLabel() + "）",
                    "TOURNAMENT_WINNER",
                    mergedSummary,
                    actorId);
        }

        Map<String, Object> eventPayload = new LinkedHashMap<>();
        eventPayload.put("sessionId", session.getId());
        eventPayload.put("targetKind", session.getTargetKind());
        eventPayload.put("targetId", session.getTargetId());
        eventPayload.put("anchorType", session.getAnchorType());
        eventPayload.put("winnerCandidateId", winner.getId());
        eventPayload.put("winnerBranch", winner.getBranchLabel());
        eventPayload.put("absorbedTraits", absorbed);
        eventPayload.put("mergedConstraintSummary", mergedSummary);
        if (distilledRecipe != null) {
            eventPayload.put("distilledRecipeId", distilledRecipe.id());
        }
        eventOutboxService.publishEvent(projectId, null, Phase2bEventTypes.TOURNAMENT_RESOLVED,
                "tournamentSession", session.getId(), eventPayload);

        return toSessionView(session, candidates);
    }

    // 候选完成前不可被普通赛马列表认领；会话与试制状态由同一事务发布。
    @Transactional(propagation = Propagation.MANDATORY)
    public void finishTrial(long project, long sessionId, boolean ready) {
        var session = sessionMapper.selectByIdForUpdate(sessionId);
        if (session == null || session.getProjectId() != project || !TRIAL_ANCHOR.equals(session.getAnchorType())
                || !"RENDERING".equals(session.getStatus())) {
            throw SupervisionException.invalid("试制状态已变化，请刷新");
        }
        if (ready && listCandidatesBySession(sessionId).size() != session.getMaxCandidates()) {
            throw SupervisionException.invalid("试制候选尚未全部完成");
        }
        if (!ready) {
            candidateMapper.update(null, Wrappers.<TournamentCandidateEntity>lambdaUpdate()
                    .eq(TournamentCandidateEntity::getSessionId, sessionId)
                    .eq(TournamentCandidateEntity::getProjectId, project)
                    .set(TournamentCandidateEntity::getStatus, "ARCHIVED"));
        }
        session.setStatus(ready ? "OPEN" : "CANCELLED");
        session.setUpdateTime(LocalDateTime.now());
        session.setVersion(session.getVersion() + 1);
        sessionMapper.updateById(session);
    }

    private TournamentSessionView visibleSession(TournamentSessionEntity session) {
        if (TRIAL_ANCHOR.equals(session.getAnchorType())
                && Set.of("RENDERING", "CANCELLED").contains(session.getStatus())) {
            return toSessionView(session, List.of());
        }
        return toSessionView(session, listCandidatesBySession(session.getId()));
    }

    public List<TournamentSessionView> listSessions(Long projectId, String status) {
        var query = Wrappers.<TournamentSessionEntity>lambdaQuery()
                .eq(TournamentSessionEntity::getProjectId, projectId);
        if (status != null && !status.isBlank() && !"ALL".equalsIgnoreCase(status)) {
            query.eq(TournamentSessionEntity::getStatus, status.trim().toUpperCase());
        }
        query.orderByDesc(TournamentSessionEntity::getCreateTime).orderByDesc(TournamentSessionEntity::getId);
        List<TournamentSessionEntity> sessions = sessionMapper.selectList(query);
        List<TournamentSessionView> views = new ArrayList<>(sessions.size());
        for (TournamentSessionEntity s : sessions) {
            views.add(visibleSession(s));
        }
        return views;
    }

    public TournamentSessionView getSession(Long projectId, Long sessionId) {
        TournamentSessionEntity session = sessionMapper.selectById(sessionId);
        if (session == null) {
            throw SupervisionException.notFound("赛马会话不存在");
        }
        ownershipValidator.requireProjectMatch(projectId, session.getProjectId(), "赛马会话", sessionId);
        return visibleSession(session);
    }

    private List<TournamentCandidateEntity> listCandidatesBySession(Long sessionId) {
        return candidateMapper.selectList(Wrappers.<TournamentCandidateEntity>lambdaQuery()
                .eq(TournamentCandidateEntity::getSessionId, sessionId)
                .orderByAsc(TournamentCandidateEntity::getBranchLabel)
                .orderByAsc(TournamentCandidateEntity::getId));
    }

    private BudgetPoolAllocationEntity getOrCreatePool(Long projectId) {
        BudgetPoolAllocationEntity existing = poolMapper.selectOne(
                Wrappers.<BudgetPoolAllocationEntity>lambdaQuery()
                        .eq(BudgetPoolAllocationEntity::getProjectId, projectId));
        if (existing != null) {
            return existing;
        }
        int[] defaultQuotas = calculateDefaultPoolQuotas(projectId);
        int defaultExploration = defaultQuotas[0];
        int defaultProduction = defaultQuotas[1];
        LocalDateTime now = LocalDateTime.now();
        BudgetPoolAllocationEntity created = BudgetPoolAllocationEntity.builder()
                .projectId(projectId)
                .explorationQuota(defaultExploration)
                .explorationConsumed(0)
                .productionQuota(defaultProduction)
                .productionConsumed(0)
                .hardStopEnabled(1)
                .version(0)
                .createTime(now)
                .updateTime(now)
                .build();
        try {
            poolMapper.insert(created);
            return created;
        } catch (DuplicateKeyException duplicate) {
            BudgetPoolAllocationEntity raced = poolMapper.selectOne(
                    Wrappers.<BudgetPoolAllocationEntity>lambdaQuery()
                            .eq(BudgetPoolAllocationEntity::getProjectId, projectId));
            if (raced != null) {
                return raced;
            }
            throw duplicate;
        }
    }

    private BudgetPoolAllocationEntity lockPoolForUpdate(Long projectId) {
        BudgetPoolAllocationEntity existing = poolMapper.selectOne(
                Wrappers.<BudgetPoolAllocationEntity>lambdaQuery()
                        .eq(BudgetPoolAllocationEntity::getProjectId, projectId));
        if (existing == null) {
            ensurePoolRowExistsInNewTransaction(projectId);
        }
        BudgetPoolAllocationEntity locked = poolMapper.selectByProjectIdForUpdate(projectId);
        return locked != null ? locked : getOrCreatePool(projectId);
    }

    private void ensurePoolRowExistsInNewTransaction(Long projectId) {
        int[] defaultQuotas = calculateDefaultPoolQuotas(projectId);
        int defaultExploration = defaultQuotas[0];
        int defaultProduction = defaultQuotas[1];
        if (transactionManager == null) {
            poolMapper.insertIgnoreIfAbsent(projectId, defaultExploration, defaultProduction);
            return;
        }
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        template.executeWithoutResult(status -> poolMapper.insertIgnoreIfAbsent(
                projectId, defaultExploration, defaultProduction));
    }

    private int[] calculateDefaultPoolQuotas(Long projectId) {
        BudgetObservabilityService.BudgetStatus total = budgetService.getBudgetStatus(projectId);
        int maxTotal = total == null ? 1000 : Math.max(100, total.maxComputeUnits());
        int defaultExploration = Math.max(100, (int) Math.round(maxTotal * 0.3));
        int defaultProduction = Math.max(100, maxTotal - defaultExploration);
        return new int[]{defaultExploration, defaultProduction};
    }

    private Long runInNewTransaction(Supplier<Long> action) {
        if (transactionManager == null) {
            return action.get();
        }
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template.execute(status -> action.get());
    }

    private String resolveBranchLabel(String requested, List<TournamentCandidateEntity> existing) {
        if (requested != null && !requested.isBlank()) {
            return requested.trim().toUpperCase();
        }
        Set<String> used = existing.stream()
                .map(c -> c.getBranchLabel().toUpperCase())
                .collect(Collectors.toSet());
        for (String candidate : DEFAULT_BRANCH_LABELS) {
            if (!used.contains(candidate)) {
                return candidate;
            }
        }
        return "B" + (existing.size() + 1);
    }

    private String normalizePoolType(String poolType) {
        if (poolType == null || poolType.isBlank()) {
            throw SupervisionException.invalid("预算池类型不能为空");
        }
        String upper = poolType.trim().toUpperCase();
        if (!POOL_EXPLORATION.equals(upper) && !POOL_PRODUCTION.equals(upper)) {
            throw SupervisionException.invalid("不支持的预算池类型: " + poolType + "（仅支持 EXPLORATION / PRODUCTION）");
        }
        return upper;
    }

    private String buildMergedConstraintSummary(TournamentSessionEntity session,
                                                TournamentCandidateEntity winner,
                                                List<AbsorbedTrait> absorbed,
                                                Map<Long, TournamentCandidateEntity> byId,
                                                String directorNote) {
        StringBuilder sb = new StringBuilder();
        sb.append("【主选胜出分支 ").append(winner.getBranchLabel()).append("】");
        if (winner.getCompositionFraming() != null && !winner.getCompositionFraming().isBlank()) {
            sb.append(" 景别构图：").append(winner.getCompositionFraming()).append("；");
        }
        if (winner.getCameraMotion() != null && !winner.getCameraMotion().isBlank()) {
            sb.append(" 运镜节奏：").append(winner.getCameraMotion()).append("；");
        }
        if (winner.getSeedValue() != null && !winner.getSeedValue().isBlank()) {
            sb.append(" 锁定种子：").append(winner.getSeedValue()).append("；");
        }
        if (!absorbed.isEmpty()) {
            sb.append(" 【跨候选特征融合】");
            for (AbsorbedTrait trait : absorbed) {
                TournamentCandidateEntity src = byId.get(trait.sourceCandidateId());
                String srcLabel = src == null ? ("#" + trait.sourceCandidateId()) : ("分支 " + src.getBranchLabel());
                sb.append(" 吸收").append(srcLabel).append("的[").append(trait.dimension()).append("]");
                if (trait.traitNote() != null && !trait.traitNote().isBlank()) {
                    sb.append("（").append(trait.traitNote()).append("）");
                }
                sb.append("；");
            }
        }
        if (directorNote != null && !directorNote.isBlank()) {
            sb.append(" 【导演拍板指示】").append(directorNote.trim());
        }
        return sb.toString().trim();
    }

    private BudgetPoolStatus toPoolStatus(BudgetPoolAllocationEntity pool,
                                          BudgetObservabilityService.BudgetStatus total) {
        int expQuota = safeInt(pool.getExplorationQuota());
        int expConsumed = safeInt(pool.getExplorationConsumed());
        int expRemain = Math.max(0, expQuota - expConsumed);
        double expPct = expQuota <= 0 ? 100.0 : Math.round(expConsumed * 1000.0 / expQuota) / 10.0;

        int prodQuota = safeInt(pool.getProductionQuota());
        int prodConsumed = safeInt(pool.getProductionConsumed());
        int prodRemain = Math.max(0, prodQuota - prodConsumed);
        double prodPct = prodQuota <= 0 ? 100.0 : Math.round(prodConsumed * 1000.0 / prodQuota) / 10.0;

        return new BudgetPoolStatus(
                pool.getProjectId(),
                expQuota,
                expConsumed,
                expRemain,
                expPct,
                prodQuota,
                prodConsumed,
                prodRemain,
                prodPct,
                pool.getHardStopEnabled() == null || pool.getHardStopEnabled() == 1,
                total == null ? (expQuota + prodQuota) : total.maxComputeUnits(),
                total == null ? (expConsumed + prodConsumed) : total.consumedUnits(),
                safeInt(pool.getVersion()));
    }

    private CandidateView toCandidateView(TournamentCandidateEntity entity) {
        List<String> tags = entity.getStrategyTagsJson() == null || entity.getStrategyTagsJson().isBlank()
                ? List.of()
                : json.read(entity.getStrategyTagsJson(), STRING_LIST);
        Map<String, Object> beatPlan = entity.getDurationBeatPlanJson() == null || entity.getDurationBeatPlanJson().isBlank()
                ? Map.of()
                : json.read(entity.getDurationBeatPlanJson(), MAP_TYPE);
        Map<String, Object> params = entity.getParamsJson() == null || entity.getParamsJson().isBlank()
                ? Map.of()
                : json.read(entity.getParamsJson(), MAP_TYPE);
        return new CandidateView(
                entity.getId(),
                entity.getSessionId(),
                entity.getProjectId(),
                entity.getBranchLabel(),
                tags == null ? List.of() : tags,
                entity.getCompositionFraming(),
                entity.getCameraMotion(),
                beatPlan == null ? Map.of() : beatPlan,
                entity.getPromptText(),
                entity.getSeedValue(),
                params == null ? Map.of() : params,
                entity.getMediaResourceId(),
                entity.getMediaUrl(),
                safeInt(entity.getComputeUnitsCost()),
                entity.getQualityScore(),
                entity.getStatus(),
                entity.getCreateTime());
    }

    private TournamentSessionView toSessionView(TournamentSessionEntity entity,
                                                List<TournamentCandidateEntity> candidates) {
        List<AbsorbedTrait> absorbed = entity.getAbsorbedTraitsJson() == null || entity.getAbsorbedTraitsJson().isBlank()
                ? List.of()
                : json.read(entity.getAbsorbedTraitsJson(), TRAIT_LIST);
        return new TournamentSessionView(
                entity.getId(),
                entity.getProjectId(),
                entity.getTargetKind(),
                entity.getTargetId(),
                entity.getAnchorType(),
                entity.getTitle(),
                entity.getBrief(),
                entity.getMaxCandidates() == null ? 4 : entity.getMaxCandidates(),
                entity.getStatus(),
                entity.getWinnerCandidateId(),
                absorbed == null ? List.of() : absorbed,
                entity.getMergedConstraintSummary(),
                entity.getAestheticMemoryId(),
                entity.getResolvedAt(),
                safeInt(entity.getVersion()),
                entity.getCreateTime(),
                candidates.stream().map(this::toCandidateView).toList());
    }

    private int safeInt(Integer value) {
        return value == null ? 0 : value;
    }
}

package com.stonewu.fusion.service.supervision.phase4b;

import com.stonewu.fusion.service.supervision.StoryboardMutationGateway;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.DecisionInboxEntity;
import com.stonewu.fusion.entity.supervision.TargetGovernanceEntity;
import com.stonewu.fusion.entity.supervision.phase2b.RepairPinpointAnnotationEntity;
import com.stonewu.fusion.entity.supervision.phase2b.RepairPrescriptionEntity;
import com.stonewu.fusion.entity.supervision.phase3a.SoundscapeEpisodeMixPlanEntity;
import com.stonewu.fusion.entity.supervision.phase3b.ModelCapabilityProfileEntity;
import com.stonewu.fusion.entity.supervision.phase3b.ShotTierRoutingPlanEntity;
import com.stonewu.fusion.entity.supervision.phase4b.DeadEndMemoryEntity;
import com.stonewu.fusion.entity.supervision.phase4b.DirectorDirectiveEntity;
import com.stonewu.fusion.entity.supervision.phase4b.ExecutiveDecisionBriefEntity;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.supervision.TargetGovernanceMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.RepairPinpointAnnotationMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.RepairPrescriptionMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.SoundscapeEpisodeMixPlanMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.ModelCapabilityProfileMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.ShotTierRoutingPlanMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.DeadEndMemoryMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.DirectorDirectiveMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.ExecutiveDecisionBriefMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.BudgetObservabilityService;
import com.stonewu.fusion.service.supervision.CanonicalTargetKey;
import com.stonewu.fusion.service.supervision.DecisionInboxService;
import com.stonewu.fusion.service.supervision.DefectTag;
import com.stonewu.fusion.service.supervision.ImpactLineageService;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.SupervisionRequestContext;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetGovernanceState;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.TargetLeaseService;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
import com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService;
import com.stonewu.fusion.service.supervision.phase4a.SubShotSurgeryAndMangaFxService;
import com.stonewu.fusion.service.supervision.phase4a.VocalProsodyAndAcousticService;
import com.stonewu.fusion.service.supervision.TargetGovernanceService.TargetKey;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import com.stonewu.fusion.service.supervision.ReshootPlanService;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.ReshootFreezeRegistry;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Queue;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Phase 4B 能力 5：总导演十秒拍板简报舱与全局导演手令批量编译沙盒。
 * 严格遵循全局锁序：按规范目标键锁治理行，再按主键依次锁镜头、业务子表。
 */
@Service
public class ExecutiveBriefAndDirectiveService {
    @Autowired
    private ReshootPlanService reshoots;
    @Autowired
    private ChargeLedgerService charges;
    @Autowired
    private ReshootFreezeRegistry freezes;
    @Autowired
    private StoryboardMutationGateway gateway;

    public static final String OPTION_SALVAGE = "OPTION_A_SALVAGE";
    public static final String OPTION_HERO_UPGRADE = "OPTION_B_HERO_UPGRADE";
    public static final String OPTION_WAIVER = "OPTION_C_WAIVER";
    public static final Set<String> VALID_OPTIONS = Set.of(OPTION_SALVAGE, OPTION_HERO_UPGRADE, OPTION_WAIVER);

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };
    private static final TypeReference<List<Map<String, Object>>> MAP_LIST = new TypeReference<>() {
    };
    private static final TypeReference<List<Long>> LONG_LIST = new TypeReference<>() {
    };
    private static final Pattern EP_RANGE_PATTERN = Pattern.compile("第\\s*(\\d+)\\s*[-至到~]\\s*(\\d+)\\s*集");
    private static final Pattern EP_SINGLE_PATTERN = Pattern.compile("第\\s*(\\d+)\\s*集");
    private static final Pattern MAX_DUR_PATTERN = Pattern.compile("(?:时长(?:上限)?|收紧至|压到)\\s*(?:<=|不超过|至)?\\s*(\\d+(?:\\.\\d+)?)\\s*秒");
    private static final Pattern NEG_GUARD_PATTERN = Pattern.compile("(?:追加负向词|防崩词|负向词)[:：]\\s*([^;；。\n]+)");
    private static final Pattern DUCKING_DB_PATTERN = Pattern.compile("(?:闪避|BGM(?:音量)?|音量)\\s*(-?\\d+(?:\\.\\d+)?)\\s*d[bB]");
    private static final Pattern LUT_PATTERN = Pattern.compile("(?:绑定LUT|LUT|情绪滤镜)[:：]\\s*([^;；。\n]+)");
    private static final Pattern MOTION_PATTERN = Pattern.compile("(?:动效|运镜预设)[:：]\\s*([^;；。\n]+)");
    private static final Pattern PANEL_LAYOUT_PATTERN = Pattern.compile("(?:分格布局|分格)[:：]\\s*([A-Za-z0-9_]+)");
    private static final Pattern SPEEDLINE_PATTERN = Pattern.compile("(?:速度线)[:：]\\s*([A-Za-z0-9_]+)");
    private static final Pattern ACOUSTIC_PRESET_PATTERN = Pattern.compile("(?:声学空间|声学预设|声学)[:：]\\s*([A-Za-z0-9_]+)");
    private static final Pattern SCENE_CODE_PATTERN = Pattern.compile("场次[:：]\\s*([A-Za-z0-9_-]+)");
    private static final Pattern EMOTION_PATTERN = Pattern.compile("情绪[:：]\\s*([^;；,，。\n]+)");
    private static final Pattern CHARACTER_PATTERN = Pattern.compile("角色[:：]\\s*([^;；,，。\n]+)");

    private final ExecutiveDecisionBriefMapper briefMapper;
    private final DirectorDirectiveMapper directiveMapper;
    private final DeadEndMemoryMapper deadEndMapper;
    private final ModelCapabilityProfileMapper modelProfileMapper;
    private final ShotTierRoutingPlanMapper routingPlanMapper;
    private final SoundscapeEpisodeMixPlanMapper mixPlanMapper;
    private final TargetGovernanceMapper governanceMapper;
    private final StoryboardItemMapper storyboardItemMapper;
    private final RepairPinpointAnnotationMapper annotationMapper;
    private final RepairPrescriptionMapper prescriptionMapper;
    private final DecisionInboxService decisionInboxService;
    private final TargetGovernanceService governanceService;
    private final TargetLeaseService leaseService;
    private final BudgetObservabilityService budgetService;
    private final ImpactLineageService lineageService;
    private final ReactiveEventOutboxService eventOutboxService;
    private final SubShotSurgeryAndMangaFxService surgeryFxService;
    private final VocalProsodyAndAcousticService vocalAcousticService;
    private final Phase4bOwnershipHelper ownershipHelper;
    private final PlatformTransactionManager transactionManager;
    private final CanvasJson json;

    @Autowired
    public ExecutiveBriefAndDirectiveService(
            ExecutiveDecisionBriefMapper briefMapper,
            DirectorDirectiveMapper directiveMapper,
            DeadEndMemoryMapper deadEndMapper,
            ObjectProvider<ModelCapabilityProfileMapper> modelProfileMapperProvider,
            ObjectProvider<ShotTierRoutingPlanMapper> routingPlanMapperProvider,
            ObjectProvider<SoundscapeEpisodeMixPlanMapper> mixPlanMapperProvider,
            TargetGovernanceMapper governanceMapper,
            StoryboardItemMapper storyboardItemMapper,
            ObjectProvider<RepairPinpointAnnotationMapper> annotationMapperProvider,
            ObjectProvider<RepairPrescriptionMapper> prescriptionMapperProvider,
            DecisionInboxService decisionInboxService,
            TargetGovernanceService governanceService,
            ObjectProvider<TargetLeaseService> leaseServiceProvider,
            BudgetObservabilityService budgetService,
            ImpactLineageService lineageService,
            ReactiveEventOutboxService eventOutboxService,
            ObjectProvider<SubShotSurgeryAndMangaFxService> surgeryFxServiceProvider,
            ObjectProvider<VocalProsodyAndAcousticService> vocalAcousticServiceProvider,
            Phase4bOwnershipHelper ownershipHelper,
            PlatformTransactionManager transactionManager,
            CanvasJson json) {
        this.briefMapper = briefMapper;
        this.directiveMapper = directiveMapper;
        this.deadEndMapper = deadEndMapper;
        this.modelProfileMapper = getIfAvailable(modelProfileMapperProvider);
        this.routingPlanMapper = getIfAvailable(routingPlanMapperProvider);
        this.mixPlanMapper = getIfAvailable(mixPlanMapperProvider);
        this.governanceMapper = governanceMapper;
        this.storyboardItemMapper = storyboardItemMapper;
        this.annotationMapper = getIfAvailable(annotationMapperProvider);
        this.prescriptionMapper = getIfAvailable(prescriptionMapperProvider);
        this.decisionInboxService = decisionInboxService;
        this.governanceService = governanceService;
        this.leaseService = getIfAvailable(leaseServiceProvider);
        this.budgetService = budgetService;
        this.lineageService = lineageService;
        this.eventOutboxService = eventOutboxService;
        this.surgeryFxService = getIfAvailable(surgeryFxServiceProvider);
        this.vocalAcousticService = getIfAvailable(vocalAcousticServiceProvider);
        this.ownershipHelper = ownershipHelper;
        this.transactionManager = transactionManager;
        this.json = json;
    }

    public ExecutiveBriefAndDirectiveService(
            ExecutiveDecisionBriefMapper briefMapper,
            DirectorDirectiveMapper directiveMapper,
            DeadEndMemoryMapper deadEndMapper,
            ObjectProvider<ModelCapabilityProfileMapper> modelProfileMapperProvider,
            ObjectProvider<ShotTierRoutingPlanMapper> routingPlanMapperProvider,
            ObjectProvider<SoundscapeEpisodeMixPlanMapper> mixPlanMapperProvider,
            TargetGovernanceMapper governanceMapper,
            StoryboardItemMapper storyboardItemMapper,
            ObjectProvider<RepairPinpointAnnotationMapper> annotationMapperProvider,
            ObjectProvider<RepairPrescriptionMapper> prescriptionMapperProvider,
            DecisionInboxService decisionInboxService,
            TargetGovernanceService governanceService,
            BudgetObservabilityService budgetService,
            ImpactLineageService lineageService,
            ReactiveEventOutboxService eventOutboxService,
            Phase4bOwnershipHelper ownershipHelper,
            PlatformTransactionManager transactionManager,
            CanvasJson json) {
        this(briefMapper, directiveMapper, deadEndMapper, modelProfileMapperProvider,
                routingPlanMapperProvider, mixPlanMapperProvider, governanceMapper, storyboardItemMapper,
                annotationMapperProvider, prescriptionMapperProvider, decisionInboxService, governanceService,
                null, budgetService, lineageService, eventOutboxService, null, null,
                ownershipHelper, transactionManager, json);
    }

    public record OptionCard(
            String optionCode,
            String title,
            String summary,
            String strategyLevel,
            int estimatedCreditsCost,
            String targetModelCode,
            Double historicalWinRatePct,
            String riskLevel,
            boolean recommended) {
    }

    public record ExecutiveBriefView(
            Long id,
            Long projectId,
            Long decisionId,
            String targetKey,
            String headlineConflict,
            String attemptsRootCause,
            Map<String, Object> visualEvidence,
            List<OptionCard> optionCards,
            String recommendedOptionCode,
            String selectedOptionCode,
            Long resolvedBy,
            LocalDateTime resolvedAt,
            LocalDateTime updatedAt) {
    }

    public record ChooseOptionRequest(
            String selectedOptionCode,
            String note,
            Integer overrideTtlMinutes) {
    }

    public record ChooseOptionResult(
            ExecutiveBriefView brief,
            DecisionInboxService.DecisionView decision,
            Long createdPrescriptionId,
            String overrideToken,
            Long surgeryPlanId) {
        public ChooseOptionResult(
                ExecutiveBriefView brief,
                DecisionInboxService.DecisionView decision,
                Long createdPrescriptionId,
                String overrideToken) {
            this(brief, decision, createdPrescriptionId, overrideToken, null);
        }
    }

    public record ScopeSelector(
            List<Integer> episodeNumbers,
            String sceneKeyword,
            String emotionKeyword,
            String characterKeyword,
            String shotTier,
            List<Long> explicitShotIds) {
    }

    public record PatchActions(
            Double maxDurationSec,
            String appendNegativeGuard,
            Double bgmDuckingDb,
            String lutPreset,
            String motionPreset,
            String setShotTier,
            String panelLayout,
            String speedlineStyle,
            String acousticSpacePreset) {
        public PatchActions(
                Double maxDurationSec,
                String appendNegativeGuard,
                Double bgmDuckingDb,
                String lutPreset,
                String motionPreset,
                String setShotTier) {
            this(maxDurationSec, appendNegativeGuard, bgmDuckingDb, lutPreset, motionPreset,
                    setShotTier, null, null, null);
        }
    }

    public record DryRunDirectiveRequest(
            String directiveCode,
            String rawDirectiveText,
            ScopeSelector scopeSelector,
            PatchActions patchActions) {
    }

    public record MatchedTargetItem(
            String targetKey,
            Long shotId,
            Long episodeId,
            Integer episodeNumber,
            String shotNumber,
            String shotTier,
            boolean locked,
            double currentDurationSec,
            double projectedDurationSec,
            int estimatedCreditsCost) {
    }

    public record DirectiveView(
            Long id,
            Long projectId,
            String directiveCode,
            String rawDirectiveText,
            Map<String, Object> scopeSelector,
            Map<String, Object> patchActions,
            List<MatchedTargetItem> matchedTargets,
            int lockedTargetBreakCount,
            int estimatedCreditsCost,
            int estimatedDurationDeltaMs,
            String status,
            String batchOverrideToken,
            Long executedBy,
            LocalDateTime executedAt,
            LocalDateTime updatedAt,
            String previewDigest) {
    }

    public record ExecuteDirectiveRequest(
            String directiveCode,
            Boolean confirmBreakLocks,
            Boolean propagateDirty,
            String executionNote,
            String holderId,
            String dispatchId,
            String overrideToken) {
        public ExecuteDirectiveRequest(
                String directiveCode,
                Boolean confirmBreakLocks,
                Boolean propagateDirty,
                String executionNote) {
            this(directiveCode, confirmBreakLocks, propagateDirty, executionNote, null, null, null);
        }
    }

    public ExecutiveBriefView generateOrGetExecutiveBrief(Long projectId, Long decisionId, boolean forceRegenerate) {
        DecisionInboxEntity decision = ownershipHelper.requireOwnedDecision(projectId, decisionId);
        String targetKey = buildDecisionTargetKey(projectId, decision);

        BudgetObservabilityService.BudgetStatus budget = budgetService.getBudgetStatus(projectId);
        TargetGovernanceService.GovernanceSnapshot gov = (decision.getTargetKind() != null
                && decision.getTargetId() != null)
                ? governanceService.getSnapshot(projectId, decision.getTargetKind(), decision.getTargetId())
                : null;

        List<DeadEndMemoryEntity> deadEnds = deadEndMapper.selectList(
                Wrappers.<DeadEndMemoryEntity>lambdaQuery()
                        .eq(DeadEndMemoryEntity::getProjectId, projectId)
                        .eq(DeadEndMemoryEntity::getActive, 1)
                        .eq(DeadEndMemoryEntity::getScopeTargetKey, targetKey)
                        .orderByDesc(DeadEndMemoryEntity::getHitCount)
                        .last("LIMIT 5"));

        ModelCapabilityProfileEntity heroProfile = pickBestHeroModelProfile(projectId);
        double heroWinRatePct = heroProfile == null || heroProfile.getSmoothedWinRate() == null
                ? 75.0
                : Phase4bSafeZoneAndRetentionHelper.round2(heroProfile.getSmoothedWinRate().doubleValue() * 100.0);
        int heroCredits = heroProfile == null || heroProfile.getCostUnitsPerSec() == null
                ? 44
                : Math.max(10, (int) Math.round(heroProfile.getCostUnitsPerSec().doubleValue() * 4.0));
        String heroModelCode = heroProfile == null ? "H3_FLAGSHIP" : heroProfile.getModelCode();

        boolean budgetTight = budget.remainingUnits() < heroCredits * 2;
        String recommended = budgetTight || (gov != null && gov.consecutiveReworks() >= 2)
                ? OPTION_SALVAGE
                : OPTION_HERO_UPGRADE;

        List<OptionCard> options = List.of(
                new OptionCard(
                        OPTION_SALVAGE,
                        "方案 A：低算力 L1/L1.5 抢救（推荐零成本）",
                        "优先采用时间线裁切、J/L-Cut 衔接与避坑指令重剪，规避已知死胡同失败模式。",
                        "L1_TIMELINE_AUDIO_TRIM",
                        0,
                        "ZERO_GPU_EDIT",
                        null,
                        "LOW",
                        OPTION_SALVAGE.equals(recommended)),
                new OptionCard(
                        OPTION_HERO_UPGRADE,
                        "方案 B：品质优先·升级旗舰模型",
                        "切换至历史胜率最高模型 " + heroModelCode + " 执行锚点锁定微创重修（预计 " + heroCredits + " 积分）。",
                        "L2_ANCHORED_CONTROLLED_REGEN",
                        heroCredits,
                        heroModelCode,
                        heroWinRatePct,
                        "MEDIUM",
                        OPTION_HERO_UPGRADE.equals(recommended)),
                new OptionCard(
                        OPTION_WAIVER,
                        "方案 C：破例豁免·受限放行令牌",
                        "签发单次限时受控豁免令牌，仅对该目标生效，不修改全局策略。",
                        "SCOPED_SINGLE_USE_WAIVER",
                        0,
                        "HUMAN_WAIVER",
                        null,
                        "HIGH",
                        false));

        String headline = buildHeadlineConflict(decision, gov);
        String rootCause = buildAttemptsRootCause(gov, deadEnds, budget);
        Map<String, Object> visualEvidence = buildVisualEvidence(decision, gov, deadEnds, budget);
        String optionsJson = json.write(options);

        // 事务前预初始化简报行，杜绝事务内嵌套 REQUIRES_NEW 双连接占用
        briefMapper.insertIgnoreIfAbsent(projectId, decisionId, targetKey, headline, rootCause,
                optionsJson, recommended);
        return runInTransaction(() -> {
            ExecutiveDecisionBriefEntity locked = briefMapper.selectForUpdate(projectId, decisionId);
            if (forceRegenerate || locked.getSelectedOptionCode() == null) {
                locked.setTargetKey(targetKey);
                locked.setHeadlineConflict(headline);
                locked.setAttemptsRootCause(rootCause);
                locked.setVisualEvidenceJson(json.write(visualEvidence));
                locked.setOptionCardsJson(optionsJson);
                locked.setRecommendedOptionCode(recommended);
                locked.setUpdatedAt(LocalDateTime.now());
                briefMapper.updateById(locked);
            }
            return toBriefView(locked);
        });
    }

    public ChooseOptionResult chooseExecutiveBriefOption(Long projectId, Long decisionId,
                                                         ChooseOptionRequest req, Long actorId) {
        return chooseExecutiveBriefOption(projectId, decisionId, req, actorId, false);
    }

    public ChooseOptionResult chooseExecutiveBriefOption(Long projectId, Long decisionId,
                                                         ChooseOptionRequest req, Long actorId,
                                                         boolean humanAction) {
        if (req == null || req.selectedOptionCode() == null || req.selectedOptionCode().isBlank()) {
            throw SupervisionException.invalid("selectedOptionCode 不能为空");
        }
        String chosen = req.selectedOptionCode().trim().toUpperCase(Locale.ROOT);
        if (!VALID_OPTIONS.contains(chosen)) {
            throw SupervisionException.invalid("不支持的拍板方案: " + req.selectedOptionCode());
        }
        if (!humanAction) {
            throw new SupervisionException(403, "HUMAN_APPROVAL_REQUIRED",
                    "十秒拍板简报裁定与破锁令牌签发须由人类项目管理员审批确认",
                    Map.of("decisionId", String.valueOf(decisionId), "selectedOptionCode", chosen));
        }

        DecisionInboxEntity decision = ownershipHelper.requireOwnedDecision(projectId, decisionId);
        List<Long> allDecisionTargetIds = collectDecisionTargetIds(decision);
        String normalizedDecisionKind = (decision.getTargetKind() != null && !decision.getTargetKind().isBlank())
                ? TargetKinds.normalize(decision.getTargetKind())
                : null;
        // 事务外预初始化全部关联目标（含 targetIdsJson）治理行与简报行，杜绝加锁事务内嵌套 REQUIRES_NEW
        if (normalizedDecisionKind != null) {
            allDecisionTargetIds.sort(Comparator.comparing(id -> new TargetKey(normalizedDecisionKind, id), TargetKey.ORDER));
            for (Long tid : allDecisionTargetIds) {
                ownershipHelper.validateCanonicalTargetOwnership(projectId, CanonicalTargetKey.format(normalizedDecisionKind, tid));
            }
            for (Long tid : allDecisionTargetIds) {
                governanceMapper.insertIgnoreIfAbsent(projectId, normalizedDecisionKind, tid);
            }
        }
        Long existingBriefCount = briefMapper.selectCount(
                Wrappers.<ExecutiveDecisionBriefEntity>lambdaQuery()
                        .eq(ExecutiveDecisionBriefEntity::getProjectId, projectId)
                        .eq(ExecutiveDecisionBriefEntity::getDecisionId, decisionId));
        if (existingBriefCount == null || existingBriefCount == 0L) {
            generateOrGetExecutiveBrief(projectId, decisionId, false);
        }

        return runInTransaction(() -> {
            // 全局锁序：按目标类型及数值 ID 升序锁定全部关联目标的 afv_target_governance 行最先
            if (normalizedDecisionKind != null) {
                governanceService.lockTargetsForUpdate(projectId, allDecisionTargetIds.stream()
                        .map(tid -> new TargetGovernanceService.TargetKey(normalizedDecisionKind, tid)).toList());
            }
            StoryboardItem salvageShot = null;
            if (OPTION_SALVAGE.equals(chosen) && TargetKinds.SHOT.equals(normalizedDecisionKind)
                    && decision.getTargetId() != null) {
                salvageShot = governanceService.lockShotForUpdate(projectId, decision.getTargetId());
            }
            ExecutiveDecisionBriefEntity brief = briefMapper.selectForUpdate(projectId, decisionId);
            if (brief == null) {
                throw SupervisionException.notFound("拍板简报初始化失败: decisionId=" + decisionId);
            }
            if (brief.getSelectedOptionCode() != null) {
                throw new SupervisionException(409, "BRIEF_ALREADY_RESOLVED",
                        "该拍板简报已完成裁定，选定方案为 " + brief.getSelectedOptionCode(), Map.of());
            }

            String note = (req.note() == null || req.note().isBlank())
                    ? "总导演 10 秒拍板简报选定 " + chosen
                    : req.note().trim();
            DecisionInboxService.DecisionView decidedView = decisionInboxService.get(projectId, decisionId);
            Long createdPrescriptionId = null;
            String overrideToken = decidedView.overrideToken();

            if (!"PENDING".equals(decidedView.status())) {
                throw new SupervisionException(409, "BRIEF_ALREADY_RESOLVED", "决策已处理，请刷新简报", Map.of());
            }
            int ttlMinutes = req.overrideTtlMinutes() == null ? 60 : Math.max(5, req.overrideTtlMinutes());
            if (OPTION_SALVAGE.equals(chosen)) {
                decidedView = decisionInboxService.decide(
                        projectId, decisionId,
                        new DecisionInboxService.DecideRequest(
                                "REJECT_WITH_INSTRUCTIONS", note, List.of(DefectTag.ACTION_DISCONTINUITY.name()),
                                null, null, null, decidedView.version()),
                        actorId);
            } else {
                decidedView = decisionInboxService.decide(
                        projectId, decisionId,
                        new DecisionInboxService.DecideRequest(
                                "GRANT_OVERRIDE", note, List.of(),
                                "SINGLE_USE", ttlMinutes, null, decidedView.version()),
                        actorId);
                overrideToken = decidedView.overrideToken();
            }

            if ((OPTION_SALVAGE.equals(chosen) || OPTION_HERO_UPGRADE.equals(chosen))
                    && decision.getTargetKind() != null && decision.getTargetId() != null
                    && annotationMapper != null && prescriptionMapper != null) {
                LocalDateTime now = LocalDateTime.now();
                RepairPinpointAnnotationEntity ann = RepairPinpointAnnotationEntity.builder()
                        .projectId(projectId)
                        .targetKind(decision.getTargetKind())
                        .targetId(decision.getTargetId())
                        .frameTimestampMs(0L)
                        .directorComment(note)
                        .defectTagsJson(json.write(List.of()))
                        .createdBy(actorId)
                        .createTime(now)
                        .build();
                annotationMapper.insert(ann);

                List<OptionCard> cards = readOptionCards(brief.getOptionCardsJson());
                int cost = 0;
                String strategy = OPTION_SALVAGE.equals(chosen)
                        ? "L1_TIMELINE_AUDIO_TRIM"
                        : "L2_ANCHORED_CONTROLLED_REGEN";
                for (OptionCard card : cards) {
                    if (chosen.equals(card.optionCode())) {
                        cost = card.estimatedCreditsCost();
                        break;
                    }
                }
                RepairPrescriptionEntity rx = RepairPrescriptionEntity.builder()
                        .projectId(projectId)
                        .annotationId(ann.getId())
                        .targetKind(decision.getTargetKind())
                        .targetId(decision.getTargetId())
                        .repairLevel(strategy)
                        .status("ISSUED")
                        .intentSummary("十秒拍板简报执行 [" + chosen + "]：" + note)
                        .estimatedComputeUnits(cost)
                        .createdBy(actorId)
                        .createTime(now)
                        .updateTime(now)
                        .build();
                prescriptionMapper.insert(rx);
                createdPrescriptionId = rx.getId();
            }

            // 闭环 J：选定 OPTION_A_SALVAGE 且目标镜头存在有效媒体时，同事务自动创建/关联 L1.5 亚镜头微创手术计划
            Long surgeryPlanId = null;
            if (OPTION_SALVAGE.equals(chosen)
                    && TargetKinds.SHOT.equals(decision.getTargetKind())
                    && decision.getTargetId() != null
                    && surgeryFxService != null) {
                StoryboardItem shot = salvageShot;
                String sourceMediaCandidate = extractSalvageMediaCandidate(projectId, decision, shot);
                if (sourceMediaCandidate != null) {
                    long estDurationMs = shot != null && shot.getDuration() != null
                            && shot.getDuration().doubleValue() > 0.0
                            ? Math.round(shot.getDuration().doubleValue() * 1000.0)
                            : 4000L;
                    surgeryPlanId = surgeryFxService.createOrLinkSalvagePlanInCurrentTx(
                            projectId, decision.getTargetId(), sourceMediaCandidate, estDurationMs, note);
                }
            }

            LocalDateTime now = LocalDateTime.now();
            brief.setSelectedOptionCode(chosen);
            brief.setResolvedBy(actorId);
            brief.setResolvedAt(now);
            brief.setUpdatedAt(now);
            briefMapper.updateById(brief);

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("briefId", brief.getId());
            payload.put("decisionId", decisionId);
            payload.put("targetKey", brief.getTargetKey());
            payload.put("selectedOptionCode", chosen);
            payload.put("createdPrescriptionId", createdPrescriptionId);
            payload.put("surgeryPlanId", surgeryPlanId);
            payload.put("hasOverrideToken", overrideToken != null && !overrideToken.isBlank());
            payload.put("actorId", actorId);
            eventOutboxService.publishEvent(
                    projectId, null, Phase2bEventTypes.EXECUTIVE_BRIEF_RESOLVED,
                    "executiveDecisionBrief", brief.getId(), payload);

            return new ChooseOptionResult(toBriefView(brief), decidedView, createdPrescriptionId, overrideToken, surgeryPlanId);
        });
    }

    public List<ExecutiveBriefView> listExecutiveBriefs(Long projectId) {
        return briefMapper.selectList(Wrappers.<ExecutiveDecisionBriefEntity>lambdaQuery()
                        .eq(ExecutiveDecisionBriefEntity::getProjectId, projectId)
                        .orderByDesc(ExecutiveDecisionBriefEntity::getUpdatedAt)
                        .orderByDesc(ExecutiveDecisionBriefEntity::getId))
                .stream().map(this::toBriefView).toList();
    }

    @Transactional(readOnly = true)
    public DirectiveView dryRunDirectorDirective(Long projectId, DryRunDirectiveRequest req) {
        return compileDirective(projectId, req, false);
    }

    @Transactional(rollbackFor = Exception.class)
    public DirectiveView saveDirective(Long projectId, DryRunDirectiveRequest req) {
        charges.lockDispatch();
        return compileDirective(projectId, req, true);
    }

    @Transactional(rollbackFor = Exception.class)
    public DirectiveView confirmDirective(Long projectId, DryRunDirectiveRequest req, String digest) {
        charges.lockDispatch();
        var preview = compileDirective(projectId, req, false);
        if (!preview.previewDigest().equals(digest)) {
            throw new SupervisionException(409, "DIRECTIVE_PREVIEW_STALE", "手令影响已变化，请重新试算", Map.of());
        }
        return compileDirective(projectId, req, true);
    }

    private DirectiveView compileDirective(Long projectId, DryRunDirectiveRequest req, boolean save) {
        if (req == null) {
            throw SupervisionException.invalid("导演手令参数不能为空");
        }
        String rawText = req.rawDirectiveText() == null ? "" : req.rawDirectiveText().trim();
        ScopeSelector mergedSelector = mergeScopeSelector(rawText, req.scopeSelector());
        PatchActions mergedActions = mergePatchActions(rawText, req.patchActions());
        if (!hasAnyAction(mergedActions)) {
            throw SupervisionException.invalid("导演手令至少需要一个有效修订动作（时长上限、负向词、BGM 闪避 dB、LUT/动效预设或分级调整）");
        }
        if (mergedActions.maxDurationSec() != null) {
            double maxDur = Phase4bSafeZoneAndRetentionHelper.requireFinite(
                    mergedActions.maxDurationSec(), "maxDurationSec");
            if (maxDur < 0.5 || maxDur > 30.0) {
                throw SupervisionException.invalid("maxDurationSec 必须在 [0.5, 30.0] 秒范围内");
            }
        }
        if (mergedActions.bgmDuckingDb() != null) {
            double db = Phase4bSafeZoneAndRetentionHelper.requireFinite(
                    mergedActions.bgmDuckingDb(), "bgmDuckingDb");
            if (db < -36.0 || db > 6.0) {
                throw SupervisionException.invalid("bgmDuckingDb 必须在 [-36, 6] dB 范围内");
            }
        }
        if (mergedActions.setShotTier() != null && !mergedActions.setShotTier().isBlank()) {
            String tier = mergedActions.setShotTier().trim().toUpperCase(Locale.ROOT);
            if (!Set.of("S_HERO", "A_CORE", "B_TRANSITION").contains(tier)) {
                throw SupervisionException.invalid("不支持的镜头分级: " + mergedActions.setShotTier());
            }
        }
        if (mergedActions.panelLayout() != null && !mergedActions.panelLayout().isBlank()
                && !SubShotSurgeryAndMangaFxService.isValidPanelLayout(mergedActions.panelLayout())) {
            throw SupervisionException.invalid("不支持的分格布局: " + mergedActions.panelLayout());
        }
        if (mergedActions.speedlineStyle() != null && !mergedActions.speedlineStyle().isBlank()
                && !SubShotSurgeryAndMangaFxService.isValidSpeedlineStyle(mergedActions.speedlineStyle())) {
            throw SupervisionException.invalid("不支持的速度线风格: " + mergedActions.speedlineStyle());
        }
        if (mergedActions.acousticSpacePreset() != null && !mergedActions.acousticSpacePreset().isBlank()
                && !VocalProsodyAndAcousticService.isValidSpacePreset(mergedActions.acousticSpacePreset())) {
            throw SupervisionException.invalid("不支持的声学空间预设: " + mergedActions.acousticSpacePreset());
        }
        if (mergedSelector.explicitShotIds() != null && !mergedSelector.explicitShotIds().isEmpty()) {
            for (Long shotId : mergedSelector.explicitShotIds()) {
                ownershipHelper.findOwnedShot(projectId, shotId);
            }
        }

        List<StoryboardEpisode> episodes = ownershipHelper.listProjectEpisodes(projectId);
        Map<Long, StoryboardEpisode> epById = new LinkedHashMap<>();
        List<Long> filteredEpIds = new ArrayList<>();
        for (StoryboardEpisode ep : episodes) {
            epById.put(ep.getId(), ep);
            if (mergedSelector.episodeNumbers() == null || mergedSelector.episodeNumbers().isEmpty()
                    || (ep.getEpisodeNumber() != null
                    && mergedSelector.episodeNumbers().contains(ep.getEpisodeNumber()))) {
                filteredEpIds.add(ep.getId());
            }
        }

        List<StoryboardItem> candidateShots = (mergedSelector.episodeNumbers() != null
                && !mergedSelector.episodeNumbers().isEmpty() && filteredEpIds.isEmpty())
                ? List.of()
                : ownershipHelper.listProjectShots(projectId, filteredEpIds.isEmpty() ? null : filteredEpIds);

        Map<Long, ShotTierRoutingPlanEntity> routingByShot = loadRoutingByShot(projectId);
        Map<Long, TargetGovernanceEntity> govByShot = loadGovernanceByKind(projectId, TargetKinds.SHOT);
        Map<Long, TargetGovernanceEntity> govByScene = loadGovernanceByKind(projectId, TargetKinds.STORYBOARD_SCENE);
        Map<Long, TargetGovernanceEntity> govByEpisode = loadGovernanceByKind(projectId, TargetKinds.STORYBOARD_EPISODE);

        List<MatchedTargetItem> matched = new ArrayList<>();
        Set<String> protectedParentKeys = new LinkedHashSet<>();
        int lockBreakCount = 0;
        int totalCredits = 0;
        int totalDurationDeltaMs = 0;
        int videoCost = budgetService.videoQuote(projectId);

        for (StoryboardItem shot : candidateShots) {
            if (!matchesSelector(shot, mergedSelector, routingByShot.get(shot.getId()))) {
                continue;
            }
            ShotTierRoutingPlanEntity plan = routingByShot.get(shot.getId());
            TargetGovernanceEntity gov = govByShot.get(shot.getId());
            boolean isLocked = Boolean.TRUE.equals(shot.getVideoLocked())
                    || (gov != null && TargetGovernanceState.parse(gov.getState()).isProtected());
            if (isLocked) {
                lockBreakCount++;
            }
            boolean sceneProtected = false;
            if (shot.getStoryboardSceneId() != null) {
                TargetGovernanceEntity sceneGov = govByScene.get(shot.getStoryboardSceneId());
                if (sceneGov != null && TargetGovernanceState.parse(sceneGov.getState()).isProtected()) {
                    sceneProtected = true;
                    protectedParentKeys.add(CanonicalTargetKey.format(
                            TargetKinds.STORYBOARD_SCENE, shot.getStoryboardSceneId()));
                }
            }
            boolean episodeProtected = false;
            if (shot.getStoryboardEpisodeId() != null) {
                TargetGovernanceEntity epGov = govByEpisode.get(shot.getStoryboardEpisodeId());
                if (epGov != null && TargetGovernanceState.parse(epGov.getState()).isProtected()) {
                    episodeProtected = true;
                    protectedParentKeys.add(CanonicalTargetKey.format(
                            TargetKinds.STORYBOARD_EPISODE, shot.getStoryboardEpisodeId()));
                }
            }

            double curDur = shot.getDuration() == null ? 3.0 : shot.getDuration().doubleValue();
            double projDur = curDur;
            if (mergedActions.maxDurationSec() != null && curDur > mergedActions.maxDurationSec()) {
                projDur = mergedActions.maxDurationSec();
            }
            int deltaMs = (int) Math.round((projDur - curDur) * 1000.0);
            totalDurationDeltaMs += deltaMs;

            int shotCredits = estimateShotDirectiveCost(mergedActions, plan, videoCost);
            totalCredits = Math.addExact(totalCredits, shotCredits);
            StoryboardEpisode ep = epById.get(shot.getStoryboardEpisodeId());
            matched.add(new MatchedTargetItem(
                    CanonicalTargetKey.format(TargetKinds.SHOT, shot.getId()),
                    shot.getId(),
                    shot.getStoryboardEpisodeId(),
                    ep == null ? null : ep.getEpisodeNumber(),
                    shot.getShotNumber() == null ? shot.getAutoShotNumber() : shot.getShotNumber(),
                    plan == null ? "A_CORE" : plan.getShotTier(),
                    isLocked || sceneProtected || episodeProtected,
                    Phase4bSafeZoneAndRetentionHelper.round2(curDur),
                    Phase4bSafeZoneAndRetentionHelper.round2(projDur),
                    shotCredits));
        }
        lockBreakCount += protectedParentKeys.size();

        String directiveCode = (req.directiveCode() != null && !req.directiveCode().isBlank())
                ? req.directiveCode().trim()
                : "dir-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);

        DirectorDirectiveEntity existing = directiveMapper.selectOne(
                Wrappers.<DirectorDirectiveEntity>lambdaQuery()
                        .eq(DirectorDirectiveEntity::getProjectId, projectId)
                        .eq(DirectorDirectiveEntity::getDirectiveCode, directiveCode));
        LocalDateTime now = LocalDateTime.now();
        if (existing != null && "EXECUTED".equals(existing.getStatus())) {
            throw new SupervisionException(409, "DIRECTIVE_ALREADY_EXECUTED",
                    "手令 " + directiveCode + " 已执行，禁止重复 Dry-Run 覆盖", Map.of());
        }
        if (save && existing != null) {
            existing.setRawDirectiveText(rawText.isBlank() ? directiveCode : rawText);
            existing.setScopeSelectorJson(json.write(mergedSelector));
            existing.setPatchActionsJson(json.write(mergedActions));
            existing.setMatchedTargetsJson(json.write(matched));
            existing.setLockedTargetBreakCount(lockBreakCount);
            existing.setEstimatedCreditsCost(totalCredits);
            existing.setEstimatedDurationDeltaMs(totalDurationDeltaMs);
            existing.setStatus("DRY_RUN_READY");
            existing.setUpdatedAt(now);
            directiveMapper.updateById(existing);
            freezes.register(projectId, "directive", existing.getId(), matched.stream().map(MatchedTargetItem::shotId).toList());
            return toDirectiveView(existing);
        }

        DirectorDirectiveEntity created = DirectorDirectiveEntity.builder()
                .projectId(projectId)
                .directiveCode(directiveCode)
                .rawDirectiveText(rawText.isBlank() ? directiveCode : rawText)
                .scopeSelectorJson(json.write(mergedSelector))
                .patchActionsJson(json.write(mergedActions))
                .matchedTargetsJson(json.write(matched))
                .lockedTargetBreakCount(lockBreakCount)
                .estimatedCreditsCost(totalCredits)
                .estimatedDurationDeltaMs(totalDurationDeltaMs)
                .status("DRY_RUN_READY")
                .createdAt(now)
                .updatedAt(now)
                .build();
        if (save) {
            directiveMapper.insert(created);
            freezes.register(projectId, "directive", created.getId(), matched.stream().map(MatchedTargetItem::shotId).toList());
        }
        return toDirectiveView(created);
    }

    public DirectiveView executeDirectorDirective(Long projectId, ExecuteDirectiveRequest req, Long actorId) {
        return executeDirectorDirective(projectId, req, actorId, false);
    }

    public DirectiveView executeDirectorDirective(Long projectId, ExecuteDirectiveRequest req,
                                                  Long actorId, boolean humanAction) {
        if (req == null || req.directiveCode() == null || req.directiveCode().isBlank()) {
            throw SupervisionException.invalid("directiveCode 不能为空");
        }
        DirectorDirectiveEntity preview = ownershipHelper.requireOwnedDirectiveByCode(
                projectId, req.directiveCode());
        if ("EXECUTED".equals(preview.getStatus())) {
            throw new SupervisionException(409, "DIRECTIVE_ALREADY_EXECUTED",
                    "导演手令 " + preview.getDirectiveCode() + " 已执行", Map.of());
        }
        if ("CANCELLED".equals(preview.getStatus())) {
            throw SupervisionException.invalid("已取消的手令无法执行");
        }

        List<MatchedTargetItem> preMatched = readMatchedTargets(preview.getMatchedTargetsJson());
        PatchActions preActions = json.read(preview.getPatchActionsJson(), PatchActions.class);
        List<Long> sortedShotIds = preMatched.stream()
                .map(MatchedTargetItem::shotId)
                .filter(Objects::nonNull)
                .distinct()
                .sorted(Comparator.naturalOrder())
                .toList();

        // Phase A（加锁事务之前）：校验归属、预计算血缘可达治理闭包并预初始化全部行（零嵌套 REQUIRES_NEW）
        Map<Long, StoryboardItem> preShots = new HashMap<>();
        Set<Long> preSceneIds = new TreeSet<>();
        Set<Long> preEpisodeIds = new TreeSet<>();
        for (Long shotId : sortedShotIds) {
            StoryboardItem ownedShot = ownershipHelper.findOwnedShot(projectId, shotId);
            if (ownedShot == null) {
                throw SupervisionException.notFound("手令中的镜头不存在，请重新预览");
            }
            preShots.put(shotId, ownedShot);
            if (ownedShot.getStoryboardSceneId() != null) {
                preSceneIds.add(ownedShot.getStoryboardSceneId());
            }
            if (ownedShot.getStoryboardEpisodeId() != null) {
                preEpisodeIds.add(ownedShot.getStoryboardEpisodeId());
            }
        }
        List<ImpactLineageService.NodeKey> governanceClosure = computeGovernanceLockClosure(
                projectId, sortedShotIds, preSceneIds, preEpisodeIds, true);
        for (ImpactLineageService.NodeKey nk : governanceClosure) {
            ownershipHelper.validateCanonicalTargetOwnership(projectId, CanonicalTargetKey.format(nk.kind(), nk.id()));
        }
        for (ImpactLineageService.NodeKey nk : governanceClosure) {
            governanceMapper.insertIgnoreIfAbsent(projectId, nk.kind(), nk.id());
        }

        String resolvedLutForFx = resolveValidMangaLut(preActions.lutPreset());
        String resolvedLayoutForFx = resolveValidPanelLayout(preActions.panelLayout(), preActions.motionPreset());
        String resolvedSpeedlineForFx = resolveValidSpeedline(preActions.speedlineStyle(), preActions.motionPreset());
        boolean hasMangaFxDirective = resolvedLutForFx != null
                || resolvedLayoutForFx != null
                || resolvedSpeedlineForFx != null;
        if (hasMangaFxDirective && surgeryFxService != null) {
            for (Long shotId : sortedShotIds) {
                surgeryFxService.ensureMangaFxRowPreTx(projectId, shotId);
            }
        }
        boolean hasAcousticDirective = preActions.acousticSpacePreset() != null
                && !preActions.acousticSpacePreset().isBlank()
                && vocalAcousticService != null
                && !preSceneIds.isEmpty();
        if (hasAcousticDirective) {
            for (Long sceneId : preSceneIds) {
                vocalAcousticService.ensureAcousticRowPreTx(projectId, sceneId);
            }
        }

        String effHolderId = (req.holderId() != null && !req.holderId().isBlank())
                ? req.holderId().trim()
                : SupervisionRequestContext.current().holderId();

        // Phase B（单一短事务）：严格全局锁序 afv_target_governance 全部闭包 -> 租约校验 -> 手令行 -> 实时锁重算 -> 子表行
        return runInTransaction(() -> {
            Map<String, TargetGovernanceEntity> lockedGovByKey = new HashMap<>();
            for (ImpactLineageService.NodeKey nk : governanceClosure) {
                TargetGovernanceEntity gov = governanceService.lockRowForUpdate(projectId, nk.kind(), nk.id());
                lockedGovByKey.put(CanonicalTargetKey.format(nk.kind(), nk.id()), gov);
            }

            if (leaseService != null) {
                for (Long shotId : sortedShotIds) {
                    leaseService.requireWriteAllowed(projectId, TargetKinds.SHOT, shotId, effHolderId);
                }
                for (Long sceneId : preSceneIds) {
                    leaseService.requireWriteAllowed(projectId, TargetKinds.STORYBOARD_SCENE, sceneId, effHolderId);
                }
                for (Long episodeId : preEpisodeIds) {
                    leaseService.requireWriteAllowed(projectId, TargetKinds.STORYBOARD_EPISODE, episodeId, effHolderId);
                }
            }

            // 包含血缘下游，避免传播标脏时在动效行锁之后才锁下游镜头。
            Map<Long, StoryboardItem> lockedShots = new LinkedHashMap<>();
            List<Long> allShotIds = governanceClosure.stream().filter(key -> TargetKinds.SHOT.equals(key.kind()))
                    .map(ImpactLineageService.NodeKey::id).sorted().toList();
            for (Long id : allShotIds) {
                StoryboardItem shot = governanceService.lockShotForUpdate(projectId, id);
                StoryboardItem before = preShots.get(id);
                if (before != null) {
                    if (!Objects.equals(before.getStoryboardSceneId(), shot.getStoryboardSceneId())
                            || !Objects.equals(before.getStoryboardEpisodeId(), shot.getStoryboardEpisodeId())) {
                        throw new SupervisionException(409, "DIRECTIVE_SCOPE_CHANGED", "镜头所属场次或分集已改变，请重新预览",
                                Map.of("shotId", id));
                    }
                    lockedShots.put(id, shot);
                }
            }
            DirectorDirectiveEntity entity = directiveMapper.selectByCodeForUpdate(
                    projectId, preview.getDirectiveCode());
            if ("EXECUTED".equals(entity.getStatus())) {
                throw new SupervisionException(409, "DIRECTIVE_ALREADY_EXECUTED",
                        "导演手令 " + entity.getDirectiveCode() + " 已执行", Map.of());
            }
            if ("CANCELLED".equals(entity.getStatus())) {
                throw SupervisionException.invalid("已取消的手令无法执行");
            }

            reshoots.requireDirective(projectId, entity.getId(), sortedShotIds);
            // 消除 TOCTOU：从实时加锁态重新计算 liveLockedCount（含受影响的父级 STORYBOARD_SCENE / STORYBOARD_EPISODE 保护态）
            Set<String> lockedParentKeys = new LinkedHashSet<>();
            PatchActions actions = json.read(entity.getPatchActionsJson(), PatchActions.class);
            int liveLockedCount = 0;
            for (Long shotId : sortedShotIds) {
                StoryboardItem shot = lockedShots.get(shotId);
                TargetGovernanceEntity gov = lockedGovByKey.get(CanonicalTargetKey.format(TargetKinds.SHOT, shotId));
                boolean protectedNow = Boolean.TRUE.equals(shot.getVideoLocked())
                        || (gov != null && TargetGovernanceState.parse(gov.getState()).isProtected());
                if (protectedNow) {
                    liveLockedCount++;
                }
                if (shot.getStoryboardSceneId() != null) {
                    String sceneKey = CanonicalTargetKey.format(
                            TargetKinds.STORYBOARD_SCENE, shot.getStoryboardSceneId());
                    TargetGovernanceEntity sceneGov = lockedGovByKey.get(sceneKey);
                    if (sceneGov != null && TargetGovernanceState.parse(sceneGov.getState()).isProtected()) {
                        lockedParentKeys.add(sceneKey);
                    }
                }
                if (shot.getStoryboardEpisodeId() != null) {
                    String epKey = CanonicalTargetKey.format(
                            TargetKinds.STORYBOARD_EPISODE, shot.getStoryboardEpisodeId());
                    TargetGovernanceEntity epGov = lockedGovByKey.get(epKey);
                    if (epGov != null && TargetGovernanceState.parse(epGov.getState()).isProtected()) {
                        lockedParentKeys.add(epKey);
                    }
                }
            }
            if (hasAcousticDirective) {
                for (Long sceneId : preSceneIds) {
                    String sceneKey = CanonicalTargetKey.format(TargetKinds.STORYBOARD_SCENE, sceneId);
                    TargetGovernanceEntity sceneGov = lockedGovByKey.get(sceneKey);
                    if (sceneGov != null && TargetGovernanceState.parse(sceneGov.getState()).isProtected()) {
                        lockedParentKeys.add(sceneKey);
                    }
                }
            }
            if (actions.bgmDuckingDb() != null) {
                for (Long episodeId : preEpisodeIds) {
                    String epKey = CanonicalTargetKey.format(TargetKinds.STORYBOARD_EPISODE, episodeId);
                    TargetGovernanceEntity epGov = lockedGovByKey.get(epKey);
                    if (epGov != null && TargetGovernanceState.parse(epGov.getState()).isProtected()) {
                        lockedParentKeys.add(epKey);
                    }
                }
            }
            liveLockedCount += lockedParentKeys.size();
            entity.setLockedTargetBreakCount(liveLockedCount);
            if (liveLockedCount > 0) {
                if (!humanAction) {
                    throw new SupervisionException(403, "HUMAN_APPROVAL_REQUIRED",
                            "破锁执行全局导演手令（涉及 " + liveLockedCount + " 个已锁稿目标）须由人类项目管理员审批",
                            Map.of("directiveCode", entity.getDirectiveCode(),
                                    "lockedTargetBreakCount", liveLockedCount));
                }
                if (!Boolean.TRUE.equals(req.confirmBreakLocks())) {
                    throw new SupervisionException(409, "LOCKED_TARGET_OVERRIDE_REQUIRED",
                            "该手令将破锁 " + liveLockedCount + " 个已锁稿目标，必须显式传入 confirmBreakLocks=true 确认",
                            Map.of("lockedTargetBreakCount", liveLockedCount));
                }
            }

            String batchOverrideToken = liveLockedCount > 0
                    ? "bovr-" + UUID.randomUUID().toString().replace("-", "")
                    : null;
            LocalDateTime now = LocalDateTime.now();
            Set<Long> touchedEpisodeIds = new LinkedHashSet<>();
            Set<Long> touchedSceneIds = new LinkedHashSet<>();
            int mangaFxUpdatedCount = 0;
            int acousticRigUpdatedCount = 0;

            if (hasMangaFxDirective && surgeryFxService != null) {
                surgeryFxService.lockMangaFxSpecs(projectId, sortedShotIds);
            }
            for (Map.Entry<Long, StoryboardItem> shotEntry : lockedShots.entrySet()) {
                Long shotId = shotEntry.getKey();
                StoryboardItem shot = shotEntry.getValue();
                if (shot.getStoryboardEpisodeId() != null) {
                    touchedEpisodeIds.add(shot.getStoryboardEpisodeId());
                }
                if (shot.getStoryboardSceneId() != null) {
                    touchedSceneIds.add(shot.getStoryboardSceneId());
                }
                boolean shotUpdated = false;
                if (actions.maxDurationSec() != null) {
                    BigDecimal maxDur = BigDecimal.valueOf(actions.maxDurationSec()).setScale(2, RoundingMode.HALF_UP);
                    if (shot.getDuration() == null || shot.getDuration().compareTo(maxDur) > 0) {
                        shot.setDuration(maxDur);
                        shotUpdated = true;
                    }
                }
                if (actions.appendNegativeGuard() != null && !actions.appendNegativeGuard().isBlank()) {
                    String guard = actions.appendNegativeGuard().trim();
                    String existingPrompt = shot.getVideoPrompt() == null ? "" : shot.getVideoPrompt();
                    if (!existingPrompt.contains(guard)) {
                        String sep = existingPrompt.isBlank() ? "" : "\n";
                        shot.setVideoPrompt(existingPrompt + sep + "Negative guard: " + guard);
                        shotUpdated = true;
                    }
                }
                if ((actions.lutPreset() != null && !actions.lutPreset().isBlank())
                        || (actions.motionPreset() != null && !actions.motionPreset().isBlank())
                        || batchOverrideToken != null) {
                    Map<String, Object> custom = (shot.getCustomData() == null || shot.getCustomData().isBlank())
                            ? new LinkedHashMap<>()
                            : new LinkedHashMap<>(json.read(shot.getCustomData(), MAP_TYPE));
                    if (actions.lutPreset() != null && !actions.lutPreset().isBlank()) {
                        custom.put("directorLutPreset", actions.lutPreset().trim());
                    }
                    if (actions.motionPreset() != null && !actions.motionPreset().isBlank()) {
                        custom.put("directorMotionPreset", actions.motionPreset().trim());
                    }
                    if (batchOverrideToken != null) {
                        custom.put("batchOverrideToken", batchOverrideToken);
                    }
                    custom.put("directiveCode", entity.getDirectiveCode());
                    shot.setCustomData(json.write(custom));
                    shotUpdated = true;
                }
                if (shotUpdated) {
                    Map<String, Object> patch = new LinkedHashMap<>();
                    patch.put("duration", shot.getDuration());
                    patch.put("video_prompt", shot.getVideoPrompt());
                    patch.put("custom_data", shot.getCustomData());
                    gateway.revise(projectId, shotId, shot.getVersion(), patch, actorId);
                }

                // 闭环 K：当前事务内直接更新已预初始化的 afv_manga_fx_layer_spec（零嵌套 REQUIRES_NEW）
                if (hasMangaFxDirective && surgeryFxService != null) {
                    if (surgeryFxService.upsertMangaFxSpecInCurrentTx(
                            projectId, shotId, resolvedLayoutForFx, resolvedSpeedlineForFx, resolvedLutForFx) != null) {
                        mangaFxUpdatedCount++;
                    }
                }

                if (actions.setShotTier() != null && !actions.setShotTier().isBlank() && routingPlanMapper != null) {
                    ShotTierRoutingPlanEntity plan = routingPlanMapper.selectOne(
                            Wrappers.<ShotTierRoutingPlanEntity>lambdaQuery()
                                    .eq(ShotTierRoutingPlanEntity::getProjectId, projectId)
                                    .eq(ShotTierRoutingPlanEntity::getShotId, shotId));
                    if (plan != null) {
                        plan.setShotTier(actions.setShotTier().trim().toUpperCase(Locale.ROOT));
                        plan.setUpdateTime(now);
                        routingPlanMapper.updateById(plan);
                    }
                }

                if (!shotUpdated && Boolean.TRUE.equals(req.propagateDirty())) {
                    lineageService.propagateDirty(
                            projectId, TargetKinds.SHOT, shotId,
                            "导演手令 " + entity.getDirectiveCode() + " 批量修订触发下游标脏", actorId, humanAction);
                }
            }

            // 闭环 K：命中声学预设指令时按 sceneId ASC 在当前事务内联动 Phase 4A 场次声学预设（零嵌套 REQUIRES_NEW）
            if (hasAcousticDirective && !touchedSceneIds.isEmpty()) {
                List<Long> sortedSceneIds = touchedSceneIds.stream().sorted().toList();
                for (Long sceneId : sortedSceneIds) {
                    if (vocalAcousticService.upsertSceneAcousticPresetInCurrentTx(
                            projectId, sceneId, actions.acousticSpacePreset()) != null) {
                        acousticRigUpdatedCount++;
                    }
                }
            }

            if (actions.bgmDuckingDb() != null && mixPlanMapper != null && !touchedEpisodeIds.isEmpty()) {
                var mixQuery = Wrappers.<SoundscapeEpisodeMixPlanEntity>lambdaQuery()
                        .eq(SoundscapeEpisodeMixPlanEntity::getProjectId, projectId)
                        .in(SoundscapeEpisodeMixPlanEntity::getEpisodeId, touchedEpisodeIds);
                BigDecimal duckDb = BigDecimal.valueOf(actions.bgmDuckingDb()).setScale(2, RoundingMode.HALF_UP);
                for (SoundscapeEpisodeMixPlanEntity mixPlan : mixPlanMapper.selectList(mixQuery)) {
                    mixPlan.setDuckingEnabled(1);
                    mixPlan.setDuckingAttenuationDb(duckDb);
                    mixPlan.setUpdateTime(now);
                    mixPlanMapper.updateById(mixPlan);
                }
            }

            entity.setStatus("EXECUTED");
            entity.setBatchOverrideToken(batchOverrideToken);
            entity.setExecutedBy(actorId);
            entity.setExecutedAt(now);
            entity.setUpdatedAt(now);
            directiveMapper.updateById(entity);
            freezes.completeDirective(projectId, entity.getId());

            // 严格单事务只发布 1 条 DIRECTOR_DIRECTIVE_EXECUTED 聚合事件
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("directiveId", entity.getId());
            payload.put("directiveCode", entity.getDirectiveCode());
            payload.put("matchedCount", lockedShots.size());
            payload.put("lockedTargetBreakCount", liveLockedCount);
            payload.put("hasBatchOverrideToken", batchOverrideToken != null);
            payload.put("mangaFxUpdatedCount", mangaFxUpdatedCount);
            payload.put("acousticRigUpdatedCount", acousticRigUpdatedCount);
            payload.put("estimatedCreditsCost", entity.getEstimatedCreditsCost());
            payload.put("estimatedDurationDeltaMs", entity.getEstimatedDurationDeltaMs());
            payload.put("executionNote", req.executionNote() == null ? "" : req.executionNote().trim());
            payload.put("actorId", actorId);
            eventOutboxService.publishEvent(
                    projectId, null, Phase2bEventTypes.DIRECTOR_DIRECTIVE_EXECUTED,
                    "directorDirective", entity.getId(), payload);

            return toDirectiveView(entity);
        });
    }

    private List<ImpactLineageService.NodeKey> computeGovernanceLockClosure(
            Long projectId, List<Long> sortedShotIds, Set<Long> sceneIds, Set<Long> episodeIds,
            boolean includeLineageDownstream) {
        Set<ImpactLineageService.NodeKey> keys = new LinkedHashSet<>();
        for (Long shotId : sortedShotIds) {
            keys.add(new ImpactLineageService.NodeKey(TargetKinds.SHOT, shotId));
        }
        for (Long sceneId : sceneIds) {
            keys.add(new ImpactLineageService.NodeKey(TargetKinds.STORYBOARD_SCENE, sceneId));
        }
        for (Long episodeId : episodeIds) {
            keys.add(new ImpactLineageService.NodeKey(TargetKinds.STORYBOARD_EPISODE, episodeId));
        }
        if (includeLineageDownstream && !sortedShotIds.isEmpty()) {
            var edges = lineageService.listEdges(projectId);
            if (edges != null && !edges.isEmpty()) {
                Map<ImpactLineageService.NodeKey, List<ImpactLineageService.NodeKey>> adj = new HashMap<>();
                for (var edge : edges) {
                    ImpactLineageService.NodeKey from = new ImpactLineageService.NodeKey(
                            TargetKinds.normalize(edge.getUpstreamKind()), edge.getUpstreamId());
                    ImpactLineageService.NodeKey to = new ImpactLineageService.NodeKey(
                            TargetKinds.normalize(edge.getDownstreamKind()), edge.getDownstreamId());
                    adj.computeIfAbsent(from, ignored -> new ArrayList<>()).add(to);
                }
                Queue<ImpactLineageService.NodeKey> queue = new ArrayDeque<>();
                Set<ImpactLineageService.NodeKey> visited = new HashSet<>();
                for (Long shotId : sortedShotIds) {
                    ImpactLineageService.NodeKey start = new ImpactLineageService.NodeKey(TargetKinds.SHOT, shotId);
                    visited.add(start);
                    queue.add(start);
                }
                while (!queue.isEmpty()) {
                    ImpactLineageService.NodeKey cur = queue.poll();
                    for (ImpactLineageService.NodeKey next : adj.getOrDefault(cur, List.of())) {
                        if (visited.add(next)) {
                            keys.add(next);
                            queue.add(next);
                        }
                    }
                }
            }
        }
        List<ImpactLineageService.NodeKey> sorted = new ArrayList<>(keys);
        sorted.sort(Comparator.comparing(key -> new TargetKey(key.kind(), key.id()), TargetKey.ORDER));
        return sorted;
    }

    public List<DirectiveView> listDirectorDirectives(Long projectId, String status) {
        var query = Wrappers.<DirectorDirectiveEntity>lambdaQuery()
                .eq(DirectorDirectiveEntity::getProjectId, projectId);
        if (status != null && !status.isBlank() && !"ALL".equalsIgnoreCase(status)) {
            query.eq(DirectorDirectiveEntity::getStatus, status.trim().toUpperCase(Locale.ROOT));
        }
        query.orderByDesc(DirectorDirectiveEntity::getUpdatedAt)
                .orderByDesc(DirectorDirectiveEntity::getId);
        return directiveMapper.selectList(query).stream().map(this::toDirectiveView).toList();
    }

    private ScopeSelector mergeScopeSelector(String rawText, ScopeSelector explicit) {
        List<Integer> eps = new ArrayList<>();
        if (explicit != null && explicit.episodeNumbers() != null) {
            eps.addAll(explicit.episodeNumbers());
        } else if (!rawText.isBlank()) {
            Matcher range = EP_RANGE_PATTERN.matcher(rawText);
            if (range.find()) {
                int start = Integer.parseInt(range.group(1));
                int end = Integer.parseInt(range.group(2));
                if (end >= start && end - start <= 100) {
                    for (int i = start; i <= end; i++) {
                        eps.add(i);
                    }
                }
            } else {
                Matcher single = EP_SINGLE_PATTERN.matcher(rawText);
                while (single.find()) {
                    eps.add(Integer.parseInt(single.group(1)));
                }
            }
        }

        String shotTier = explicit == null ? null : explicit.shotTier();
        if ((shotTier == null || shotTier.isBlank()) && !rawText.isBlank()) {
            if (rawText.contains("S级")) {
                shotTier = "S_HERO";
            } else if (rawText.contains("B级")) {
                shotTier = "B_TRANSITION";
            } else if (rawText.contains("A级")) {
                shotTier = "A_CORE";
            }
        }

        String sceneKw = explicit == null ? null : explicit.sceneKeyword();
        if ((sceneKw == null || sceneKw.isBlank()) && !rawText.isBlank()) {
            Matcher m = SCENE_CODE_PATTERN.matcher(rawText);
            if (m.find()) {
                sceneKw = m.group(1).trim();
            }
        }
        String emotionKw = explicit == null ? null : explicit.emotionKeyword();
        if ((emotionKw == null || emotionKw.isBlank()) && !rawText.isBlank()) {
            Matcher m = EMOTION_PATTERN.matcher(rawText);
            if (m.find()) {
                emotionKw = m.group(1).trim();
            }
        }
        String charKw = explicit == null ? null : explicit.characterKeyword();
        if ((charKw == null || charKw.isBlank()) && !rawText.isBlank()) {
            Matcher m = CHARACTER_PATTERN.matcher(rawText);
            if (m.find()) {
                charKw = m.group(1).trim();
            }
        }
        List<Long> explicitIds = explicit == null || explicit.explicitShotIds() == null
                ? List.of()
                : explicit.explicitShotIds().stream().filter(Objects::nonNull).distinct().toList();
        return new ScopeSelector(
                eps.stream().distinct().sorted().toList(),
                sceneKw, emotionKw, charKw,
                shotTier == null || shotTier.isBlank() ? null : shotTier.trim().toUpperCase(Locale.ROOT),
                explicitIds);
    }

    private PatchActions mergePatchActions(String rawText, PatchActions explicit) {
        Double maxDur = explicit == null ? null : explicit.maxDurationSec();
        if (maxDur == null && !rawText.isBlank()) {
            Matcher m = MAX_DUR_PATTERN.matcher(rawText);
            if (m.find()) {
                maxDur = Double.parseDouble(m.group(1));
            }
        }
        String negGuard = explicit == null ? null : explicit.appendNegativeGuard();
        if ((negGuard == null || negGuard.isBlank()) && !rawText.isBlank()) {
            Matcher m = NEG_GUARD_PATTERN.matcher(rawText);
            if (m.find()) {
                negGuard = m.group(1).trim();
            }
        }
        Double duckDb = explicit == null ? null : explicit.bgmDuckingDb();
        if (duckDb == null && !rawText.isBlank()) {
            Matcher m = DUCKING_DB_PATTERN.matcher(rawText);
            if (m.find()) {
                duckDb = Double.parseDouble(m.group(1));
            }
        }
        String lut = explicit == null ? null : explicit.lutPreset();
        if ((lut == null || lut.isBlank()) && !rawText.isBlank()) {
            Matcher m = LUT_PATTERN.matcher(rawText);
            if (m.find()) {
                lut = m.group(1).trim();
            }
        }
        String motion = explicit == null ? null : explicit.motionPreset();
        if ((motion == null || motion.isBlank()) && !rawText.isBlank()) {
            Matcher m = MOTION_PATTERN.matcher(rawText);
            if (m.find()) {
                motion = m.group(1).trim();
            }
        }
        String setTier = explicit == null ? null : explicit.setShotTier();
        if ((setTier == null || setTier.isBlank()) && !rawText.isBlank()) {
            if (rawText.contains("升级S级") || rawText.contains("升至S级")) {
                setTier = "S_HERO";
            } else if (rawText.contains("降级B级") || rawText.contains("降至B级")) {
                setTier = "B_TRANSITION";
            }
        }
        String panelLayout = explicit == null ? null : explicit.panelLayout();
        if ((panelLayout == null || panelLayout.isBlank()) && !rawText.isBlank()) {
            Matcher m = PANEL_LAYOUT_PATTERN.matcher(rawText);
            if (m.find()) {
                panelLayout = m.group(1).trim().toUpperCase(Locale.ROOT);
            } else {
                for (String preset : List.of("DUAL_DIAGONAL_CLASH", "TRIPLE_STEP_ZOOM", "INSET_REACTION_PIP")) {
                    if (rawText.contains(preset)) {
                        panelLayout = preset;
                        break;
                    }
                }
            }
        }
        String speedlineStyle = explicit == null ? null : explicit.speedlineStyle();
        if ((speedlineStyle == null || speedlineStyle.isBlank()) && !rawText.isBlank()) {
            Matcher m = SPEEDLINE_PATTERN.matcher(rawText);
            if (m.find()) {
                speedlineStyle = m.group(1).trim().toUpperCase(Locale.ROOT);
            } else if (rawText.contains("RADIAL_FOCUS") || rawText.contains("放射速度线")) {
                speedlineStyle = "RADIAL_FOCUS";
            } else if (rawText.contains("DIRECTIONAL_RUSH") || rawText.contains("斜向速度线")) {
                speedlineStyle = "DIRECTIONAL_RUSH";
            }
        }
        if ((lut == null || lut.isBlank()) && !rawText.isBlank()) {
            for (String preset : List.of("MEMORY_DESAT_COOL", "AWAKEN_CRIMSON_CONTRAST", "DREAM_SOFT_BLOOM")) {
                if (rawText.contains(preset)) {
                    lut = preset;
                    break;
                }
            }
        }
        String acousticPreset = explicit == null ? null : explicit.acousticSpacePreset();
        if ((acousticPreset == null || acousticPreset.isBlank()) && !rawText.isBlank()) {
            Matcher m = ACOUSTIC_PRESET_PATTERN.matcher(rawText);
            if (m.find()) {
                acousticPreset = m.group(1).trim().toUpperCase(Locale.ROOT);
            } else {
                for (String preset : List.of(
                        "GRAND_HALL", "CAVE_ECHO", "INNER_OS_ETHEREAL",
                        "TELEPATHY_BANDPASS", "SMALL_ROOM", "OUTDOOR_OPEN", "DRY_STUDIO")) {
                    if (rawText.contains(preset)) {
                        acousticPreset = preset;
                        break;
                    }
                }
            }
        }
        return new PatchActions(maxDur, negGuard, duckDb, lut, motion, setTier,
                panelLayout, speedlineStyle, acousticPreset);
    }

    private boolean hasAnyAction(PatchActions actions) {
        return actions.maxDurationSec() != null
                || (actions.appendNegativeGuard() != null && !actions.appendNegativeGuard().isBlank())
                || actions.bgmDuckingDb() != null
                || (actions.lutPreset() != null && !actions.lutPreset().isBlank())
                || (actions.motionPreset() != null && !actions.motionPreset().isBlank())
                || (actions.setShotTier() != null && !actions.setShotTier().isBlank())
                || (actions.panelLayout() != null && !actions.panelLayout().isBlank())
                || (actions.speedlineStyle() != null && !actions.speedlineStyle().isBlank())
                || (actions.acousticSpacePreset() != null && !actions.acousticSpacePreset().isBlank());
    }

    private String extractSalvageMediaCandidate(Long projectId, DecisionInboxEntity decision, StoryboardItem shot) {
        if (decision.getEvidenceJson() != null && !decision.getEvidenceJson().isBlank()) {
            Map<String, Object> evidence = json.read(decision.getEvidenceJson(), MAP_TYPE);
            if (evidence != null) {
                for (String key : List.of("sourceVideoMediaId", "videoMediaId", "mediaResourceId")) {
                    Object raw = evidence.get(key);
                    if (raw instanceof String s && !s.isBlank()) {
                        return ownershipHelper.validateOptionalMedia(projectId, s);
                    }
                }
            }
        }
        if (shot != null && shot.getVideoUrl() != null && !shot.getVideoUrl().isBlank()) {
            return ownershipHelper.validateOptionalMedia(projectId, shot.getVideoUrl());
        }
        return null;
    }

    private String resolveValidMangaLut(String rawLut) {
        if (rawLut == null || rawLut.isBlank()) {
            return null;
        }
        String norm = rawLut.trim().toUpperCase(Locale.ROOT);
        return SubShotSurgeryAndMangaFxService.isValidMoodLutPreset(norm) ? norm : null;
    }

    private String resolveValidPanelLayout(String rawLayout, String rawMotion) {
        if (rawLayout != null && !rawLayout.isBlank()) {
            String norm = rawLayout.trim().toUpperCase(Locale.ROOT);
            if (SubShotSurgeryAndMangaFxService.isValidPanelLayout(norm)) {
                return norm;
            }
        }
        if (rawMotion != null && !rawMotion.isBlank()) {
            String norm = rawMotion.trim().toUpperCase(Locale.ROOT);
            if (SubShotSurgeryAndMangaFxService.isValidPanelLayout(norm)) {
                return norm;
            }
        }
        return null;
    }

    private String resolveValidSpeedline(String rawSpeedline, String rawMotion) {
        if (rawSpeedline != null && !rawSpeedline.isBlank()) {
            String norm = rawSpeedline.trim().toUpperCase(Locale.ROOT);
            if (SubShotSurgeryAndMangaFxService.isValidSpeedlineStyle(norm)) {
                return norm;
            }
        }
        if (rawMotion != null && !rawMotion.isBlank()) {
            String norm = rawMotion.trim().toUpperCase(Locale.ROOT);
            if (SubShotSurgeryAndMangaFxService.isValidSpeedlineStyle(norm)) {
                return norm;
            }
        }
        return null;
    }

    private boolean matchesSelector(StoryboardItem shot, ScopeSelector selector, ShotTierRoutingPlanEntity plan) {
        if (selector.explicitShotIds() != null && !selector.explicitShotIds().isEmpty()) {
            if (!selector.explicitShotIds().contains(shot.getId())) {
                return false;
            }
        }
        if (selector.shotTier() != null && !selector.shotTier().isBlank()) {
            String actualTier = plan == null ? "A_CORE" : plan.getShotTier();
            if (!selector.shotTier().equalsIgnoreCase(actualTier)) {
                return false;
            }
        }
        String haystack = ((shot.getContent() == null ? "" : shot.getContent()) + " "
                + (shot.getDialogue() == null ? "" : shot.getDialogue()) + " "
                + (shot.getVideoPrompt() == null ? "" : shot.getVideoPrompt()) + " "
                + (shot.getRemark() == null ? "" : shot.getRemark())).toLowerCase(Locale.ROOT);
        if (selector.sceneKeyword() != null && !selector.sceneKeyword().isBlank()
                && !haystack.contains(selector.sceneKeyword().toLowerCase(Locale.ROOT))) {
            return false;
        }
        if (selector.emotionKeyword() != null && !selector.emotionKeyword().isBlank()
                && !haystack.contains(selector.emotionKeyword().toLowerCase(Locale.ROOT))) {
            return false;
        }
        if (selector.characterKeyword() != null && !selector.characterKeyword().isBlank()
                && !haystack.contains(selector.characterKeyword().toLowerCase(Locale.ROOT))) {
            return false;
        }
        return true;
    }

    private int estimateShotDirectiveCost(PatchActions actions, ShotTierRoutingPlanEntity plan, int videoCost) {
        if (actions.appendNegativeGuard() == null && actions.setShotTier() == null && actions.motionPreset() == null) {
            return 0;
        }
        if (plan != null && plan.getEstimatedComputeUnits() != null) {
            return plan.getEstimatedComputeUnits().setScale(0, RoundingMode.CEILING).intValueExact();
        }
        return videoCost;
    }

    private Map<Long, ShotTierRoutingPlanEntity> loadRoutingByShot(Long projectId) {
        Map<Long, ShotTierRoutingPlanEntity> map = new LinkedHashMap<>();
        if (routingPlanMapper == null) {
            return map;
        }
        for (ShotTierRoutingPlanEntity p : routingPlanMapper.selectList(
                Wrappers.<ShotTierRoutingPlanEntity>lambdaQuery()
                        .eq(ShotTierRoutingPlanEntity::getProjectId, projectId))) {
            map.put(p.getShotId(), p);
        }
        return map;
    }

    private List<Long> collectDecisionTargetIds(DecisionInboxEntity decision) {
        TreeSet<Long> ids = new TreeSet<>();
        if (decision.getTargetId() != null && decision.getTargetId() > 0) {
            ids.add(decision.getTargetId());
        }
        if (decision.getTargetIdsJson() != null && !decision.getTargetIdsJson().isBlank()) {
            List<Long> parsed = json.read(decision.getTargetIdsJson(), LONG_LIST);
            if (parsed != null) {
                for (Long tid : parsed) {
                    if (tid != null && tid > 0) {
                        ids.add(tid);
                    }
                }
            }
        }
        return new ArrayList<>(ids);
    }

    private Map<Long, TargetGovernanceEntity> loadGovernanceByKind(Long projectId, String targetKind) {
        Map<Long, TargetGovernanceEntity> map = new LinkedHashMap<>();
        List<TargetGovernanceEntity> rows = governanceMapper.selectList(
                Wrappers.<TargetGovernanceEntity>lambdaQuery()
                        .eq(TargetGovernanceEntity::getProjectId, projectId)
                        .eq(TargetGovernanceEntity::getTargetKind, targetKind));
        if (rows == null) {
            return map;
        }
        for (TargetGovernanceEntity g : rows) {
            map.put(g.getTargetId(), g);
        }
        return map;
    }

    private ModelCapabilityProfileEntity pickBestHeroModelProfile(Long projectId) {
        if (modelProfileMapper == null) {
            return null;
        }
        List<ModelCapabilityProfileEntity> profiles = modelProfileMapper.selectList(
                Wrappers.<ModelCapabilityProfileEntity>lambdaQuery()
                        .in(ModelCapabilityProfileEntity::getProjectId, List.of(0L, projectId))
                        .eq(ModelCapabilityProfileEntity::getEnabled, 1)
                        .orderByDesc(ModelCapabilityProfileEntity::getProjectId)
                        .orderByDesc(ModelCapabilityProfileEntity::getSmoothedWinRate)
                        .orderByDesc(ModelCapabilityProfileEntity::getCostUnitsPerSec));
        if (profiles == null || profiles.isEmpty()) {
            return null;
        }
        return profiles.getFirst();
    }

    private String buildDecisionTargetKey(Long projectId, DecisionInboxEntity decision) {
        if (decision.getTargetKind() != null && decision.getTargetId() != null) {
            return CanonicalTargetKey.format(decision.getTargetKind(), decision.getTargetId());
        }
        return "PROJECT:" + projectId;
    }

    private String buildHeadlineConflict(DecisionInboxEntity decision,
                                         TargetGovernanceService.GovernanceSnapshot gov) {
        String base = decision.getTitle() == null ? "待决异常事项" : decision.getTitle().trim();
        if (gov != null && gov.consecutiveReworks() > 0) {
            return base + "（已连续返修 " + gov.consecutiveReworks() + " 次，需总导演 10 秒拍板）";
        }
        return base + "（类别：" + decision.getCategory() + "）";
    }

    private String buildAttemptsRootCause(TargetGovernanceService.GovernanceSnapshot gov,
                                          List<DeadEndMemoryEntity> deadEnds,
                                          BudgetObservabilityService.BudgetStatus budget) {
        StringBuilder sb = new StringBuilder();
        if (gov != null) {
            sb.append("当前目标状态 ").append(gov.state())
                    .append("，累计修订 ").append(gov.revisionCount())
                    .append(" 轮、连续返修 ").append(gov.consecutiveReworks()).append(" 轮");
            if (gov.lastDefectTags() != null && !gov.lastDefectTags().isEmpty()) {
                sb.append("，最近缺陷标签 ").append(String.join("/", gov.lastDefectTags()));
            }
            sb.append("。");
        }
        if (!deadEnds.isEmpty()) {
            sb.append("已命中 ").append(deadEnds.size()).append(" 条死胡同避坑记忆（首要：")
                    .append(deadEnds.getFirst().getRejectionCode()).append(" x")
                    .append(deadEnds.getFirst().getHitCount()).append("）。");
        }
        sb.append("项目剩余可用算力 ").append(budget.remainingUnits())
                .append(" / ").append(budget.maxComputeUnits()).append(" 单元。");
        return sb.toString();
    }

    private Map<String, Object> buildVisualEvidence(DecisionInboxEntity decision,
                                                    TargetGovernanceService.GovernanceSnapshot gov,
                                                    List<DeadEndMemoryEntity> deadEnds,
                                                    BudgetObservabilityService.BudgetStatus budget) {
        Map<String, Object> evidence = new LinkedHashMap<>();
        if (decision.getEvidenceJson() != null && !decision.getEvidenceJson().isBlank()) {
            Map<String, Object> raw = json.read(decision.getEvidenceJson(), MAP_TYPE);
            if (raw != null) {
                evidence.putAll(raw);
            }
        }
        evidence.put("remainingBudgetUnits", budget.remainingUnits());
        evidence.put("budgetUsagePct", budget.usagePct());
        evidence.put("deadEndCount", deadEnds.size());
        if (gov != null) {
            evidence.put("consecutiveReworks", gov.consecutiveReworks());
            evidence.put("targetState", gov.state());
        }
        return evidence;
    }

    private <T> T runInTransaction(Supplier<T> action) {
        if (transactionManager == null) {
            return action.get();
        }
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return template.execute(status -> {
            charges.lockDispatch();
            return action.get();
        });
    }

    private List<OptionCard> readOptionCards(String rawJson) {
        if (rawJson == null || rawJson.isBlank()) {
            return List.of();
        }
        List<Map<String, Object>> list = json.read(rawJson, MAP_LIST);
        if (list == null) {
            return List.of();
        }
        List<OptionCard> cards = new ArrayList<>();
        for (Map<String, Object> m : list) {
            Double winRate = m.get("historicalWinRatePct") instanceof Number n ? n.doubleValue() : null;
            int cost = m.get("estimatedCreditsCost") instanceof Number n ? n.intValue() : 0;
            boolean rec = Boolean.TRUE.equals(m.get("recommended"));
            cards.add(new OptionCard(
                    strVal(m.get("optionCode")),
                    strVal(m.get("title")),
                    strVal(m.get("summary")),
                    strVal(m.get("strategyLevel")),
                    cost,
                    strVal(m.get("targetModelCode")),
                    winRate,
                    strVal(m.get("riskLevel")),
                    rec));
        }
        return cards;
    }

    private List<MatchedTargetItem> readMatchedTargets(String rawJson) {
        if (rawJson == null || rawJson.isBlank()) {
            return List.of();
        }
        List<Map<String, Object>> list = json.read(rawJson, MAP_LIST);
        if (list == null) {
            return List.of();
        }
        List<MatchedTargetItem> items = new ArrayList<>();
        for (Map<String, Object> m : list) {
            items.add(new MatchedTargetItem(
                    strVal(m.get("targetKey")),
                    longVal(m.get("shotId")),
                    longVal(m.get("episodeId")),
                    intVal(m.get("episodeNumber")),
                    strVal(m.get("shotNumber")),
                    strVal(m.get("shotTier")),
                    Boolean.TRUE.equals(m.get("locked")),
                    doubleVal(m.get("currentDurationSec")),
                    doubleVal(m.get("projectedDurationSec")),
                    intVal(m.get("estimatedCreditsCost")) == null ? 0 : intVal(m.get("estimatedCreditsCost"))));
        }
        return items;
    }

    private ExecutiveBriefView toBriefView(ExecutiveDecisionBriefEntity entity) {
        Map<String, Object> evidence = (entity.getVisualEvidenceJson() == null
                || entity.getVisualEvidenceJson().isBlank())
                ? Map.of()
                : json.read(entity.getVisualEvidenceJson(), MAP_TYPE);
        return new ExecutiveBriefView(
                entity.getId(),
                entity.getProjectId(),
                entity.getDecisionId(),
                entity.getTargetKey(),
                entity.getHeadlineConflict(),
                entity.getAttemptsRootCause(),
                evidence == null ? Map.of() : evidence,
                readOptionCards(entity.getOptionCardsJson()),
                entity.getRecommendedOptionCode(),
                entity.getSelectedOptionCode(),
                entity.getResolvedBy(),
                entity.getResolvedAt(),
                entity.getUpdatedAt());
    }

    private DirectiveView toDirectiveView(DirectorDirectiveEntity entity) {
        Map<String, Object> selector = (entity.getScopeSelectorJson() == null
                || entity.getScopeSelectorJson().isBlank())
                ? Map.of()
                : json.read(entity.getScopeSelectorJson(), MAP_TYPE);
        Map<String, Object> actions = (entity.getPatchActionsJson() == null
                || entity.getPatchActionsJson().isBlank())
                ? Map.of()
                : json.read(entity.getPatchActionsJson(), MAP_TYPE);
        return new DirectiveView(
                entity.getId(),
                entity.getProjectId(),
                entity.getDirectiveCode(),
                entity.getRawDirectiveText(),
                selector == null ? Map.of() : selector,
                actions == null ? Map.of() : actions,
                readMatchedTargets(entity.getMatchedTargetsJson()),
                entity.getLockedTargetBreakCount() == null ? 0 : entity.getLockedTargetBreakCount(),
                entity.getEstimatedCreditsCost() == null ? 0 : entity.getEstimatedCreditsCost(),
                entity.getEstimatedDurationDeltaMs() == null ? 0 : entity.getEstimatedDurationDeltaMs(),
                entity.getStatus(),
                entity.getBatchOverrideToken(),
                entity.getExecutedBy(),
                entity.getExecutedAt(),
                entity.getUpdatedAt(),
                json.hash(List.of(entity.getProjectId(), entity.getDirectiveCode(), entity.getScopeSelectorJson(),
                        entity.getPatchActionsJson(), entity.getMatchedTargetsJson(), entity.getLockedTargetBreakCount())));
    }

    private String strVal(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private Long longVal(Object v) {
        return v instanceof Number n ? n.longValue() : null;
    }

    private Integer intVal(Object v) {
        return v instanceof Number n ? n.intValue() : null;
    }

    private double doubleVal(Object v) {
        return v instanceof Number n ? n.doubleValue() : 0.0;
    }

    private static <T> T getIfAvailable(ObjectProvider<T> provider) {
        return provider == null ? null : provider.getIfAvailable();
    }
}

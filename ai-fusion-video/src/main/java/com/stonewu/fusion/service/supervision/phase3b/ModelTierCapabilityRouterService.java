package com.stonewu.fusion.service.supervision.phase3b;

import com.stonewu.fusion.service.supervision.HealthReviewBoundary;
import com.stonewu.fusion.entity.supervision.phase3a.PerformanceDialogueTrackEntity;
import com.stonewu.fusion.mapper.supervision.phase3a.PerformanceDialogueTrackMapper;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.service.supervision.phase5a.ProviderHealthWindow;
import com.stonewu.fusion.service.supervision.RenderTracks;
import com.stonewu.fusion.service.supervision.ShotFrames;
import com.stonewu.fusion.service.supervision.kernel.AuthoritativePricingService;
import com.stonewu.fusion.service.supervision.ShotExecutionCompiler;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.supervision.FormalAdmissionService;
import com.stonewu.fusion.service.supervision.CritiqueRulePromotionService;
import com.stonewu.fusion.service.supervision.SupervisionPrincipalResolver;
import com.stonewu.fusion.service.generation.GenerationKind;
import com.stonewu.fusion.service.supervision.ArtifactPurpose;
import com.stonewu.fusion.service.supervision.ArtifactProvenance;
import com.stonewu.fusion.mapper.media.MediaResourceMapper;
import com.stonewu.fusion.service.supervision.ApprovalDependencyDigestService;
import com.stonewu.fusion.service.supervision.LayeredModelDefaultPolicyService;
import com.stonewu.fusion.service.supervision.StoryboardMutationGateway;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.phase2a.PromptShotSpecEntity;
import com.stonewu.fusion.entity.supervision.phase3b.ModelCapabilityProfileEntity;
import com.stonewu.fusion.entity.supervision.phase3b.ShotTierRoutingPlanEntity;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.PromptShotSpecMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.ModelCapabilityProfileMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.ShotTierRoutingPlanMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.media.model.MediaResource;
import com.stonewu.fusion.service.supervision.DecisionInboxService;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.SupervisionRequestContext;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.TargetLeaseService;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
import com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService;
import com.stonewu.fusion.service.supervision.phase2b.ShotRecipeFlywheelService;
import com.stonewu.fusion.service.supervision.phase3a.NarrativeBeatEpistemicService;
import com.stonewu.fusion.service.supervision.phase3a.SpatialStageBlockingService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 模块 3B-1：镜头 S/A/B 算力分级、异构多模型能力路由、提示词方言编译器、胜率平滑反馈与 B 级真实 FFmpeg 2.5D 微动渲染。
 * 严格遵循数据库与 I/O 边界：FFmpeg 2.5D 静帧微动渲染与托管媒体读写全部在数据库事务外执行。
 */
@Service
public class ModelTierCapabilityRouterService {
    @Autowired
    private HealthReviewBoundary reviewBoundary;

    @Autowired
    private ShotExecutionCompiler executionCompiler;

    @Autowired
    private CritiqueRulePromotionService critiqueRules;
    @Autowired
    private FormalAdmissionService admission;

    @Autowired
    private SupervisionPrincipalResolver principals;

    @Autowired
    private LayeredModelDefaultPolicyService policy;

    @Autowired
    private ProviderHealthWindow health;

    @Autowired
    private PerformanceDialogueTrackMapper dialogueTracks;

    @Autowired
    private ArtifactProvenance provenance;
    @Autowired
    private MediaResourceMapper mediaResources;

    private boolean requiresSync(StoryboardItem shot) {
        if (!RenderTracks.closeDialogue(shot)) {
            return false;
        }
        var track = dialogueTracks.selectOne(Wrappers.<PerformanceDialogueTrackEntity>lambdaQuery()
                .eq(PerformanceDialogueTrackEntity::getShotId, shot.getId()));
        return track == null || !Set.of("INNER_MONOLOGUE_OS", "OFF_SCREEN_VO").contains(track.getDeliveryMode());
    }

    // 无实发目录时只能按平台同步画像编排。实发仍须通过供应商能力与授权检查。
    private boolean syncProfile(ModelCapabilityProfileEntity profile) {
        return !"STATIC_25D_MOTION".equals(profile.getGenerationMode())
                && (Set.of("H3_FLAGSHIP", "H3_STANDARD", "H3_LITE").contains(profile.getModelCode())
                || nativeSync(profile.getModelCode()));
    }

    private boolean nativeSync(String code) {
        return code.toLowerCase(Locale.ROOT).matches("(sora-2|veo-3|veo3)([-.].*)?");
    }

    public boolean eligible(StoryboardItem shot, AiModel model) {
        if (!health.available(model.getApiConfigId())) {
            return false;
        }
        if (!requiresSync(shot)) {
            return true;
        }
        var config = model.getConfig() == null || model.getConfig().isBlank()
                ? json.object(Map.of()) : json.read(model.getConfig(), JsonNode.class);
        return config.path("supportsLipSync").asBoolean() || config.path("supportsAudioSync").asBoolean()
                || nativeSync(model.getCode());
    }

    private ModelCapabilityProfileEntity distribute(long project, long episode, StoryboardItem shot,
            ModelCapabilityProfileEntity selected, List<ModelCapabilityProfileEntity> profiles) {
        var allowed = buildFallbackChain(selected, profiles);
        var recent = planMapper.selectList(Wrappers.<ShotTierRoutingPlanEntity>lambdaQuery()
                .eq(ShotTierRoutingPlanEntity::getProjectId, project)
                .ne(ShotTierRoutingPlanEntity::getSelectedGenerationMode, "STATIC_25D_MOTION")
                .gt(ShotTierRoutingPlanEntity::getUpdateTime, LocalDateTime.now().minusHours(1))
                .orderByDesc(ShotTierRoutingPlanEntity::getId).last("LIMIT 500"));
        ModelCapabilityProfileEntity best = null;
        long minimum = Long.MAX_VALUE;
        for (String code : allowed) {
            var profile = profiles.stream().filter(p -> code.equalsIgnoreCase(p.getModelCode())).findFirst();
            var candidate = policy.video(project, code);
            if (profile.isEmpty() || candidate.isEmpty() || !eligible(shot, candidate.get())
                    || "STATIC_25D_MOTION".equals(profile.get().getGenerationMode())) {
                continue;
            }
            var api = candidate.get().getApiConfigId();
            var episodes = new LinkedHashSet<Long>();
            for (var previous : recent) {
                if (previous.getFrozenQuoteJson() != null && json.read(previous.getFrozenQuoteJson(), JsonNode.class)
                        .path("apiConfigId").asLong() == api) {
                    episodes.add(previous.getEpisodeId());
                }
            }
            long weight = health.routingCost(project, code, episodes, episode);
            if (weight < minimum) {
                minimum = weight;
                best = profile.get();
            }
        }
        if (best == null) {
            RenderTracks.requireCloud(shot);
            throw new SupervisionException(409, "VIDEO_CHANNEL_BUSY", "授权视频通道繁忙，请稍后重试", Map.of());
        }
        return best;
    }

    @Autowired
    private StoryboardMutationGateway gateway;

    // 自愈仅接受明确的 A/B 级本地处方，禁止将模型编码或 S 级别名注入候补链。
    public boolean permitsLocalRepair(long project, long shot, List<String> tiers) {
        var route = planMapper.selectOne(Wrappers.<ShotTierRoutingPlanEntity>lambdaQuery()
                .eq(ShotTierRoutingPlanEntity::getProjectId, project).eq(ShotTierRoutingPlanEntity::getShotId, shot));
        if (tiers == null || tiers.stream().anyMatch(tier -> !TIER_A.equals(tier) && !TIER_B.equals(tier))) {
            return false;
        }
        if (route == null) {
            return true;
        }
        return (TIER_A.equals(route.getShotTier()) || TIER_B.equals(route.getShotTier()))
                && !premium(route.getSelectedModelCode())
                && parseStringList(route.getFallbackChainJson()).stream().noneMatch(this::premium);
    }

    private boolean premium(String tier) {
        return "S".equalsIgnoreCase(tier) || TIER_S.equalsIgnoreCase(tier);
    }

    public static final String TIER_S = "S_HERO";
    public static final String TIER_A = "A_CORE";
    public static final String TIER_B = "B_TRANSITION";
    public static final Set<String> VALID_TIERS = Set.of(TIER_S, TIER_A, TIER_B);

    public static final Set<String> VALID_ARCHETYPES = Set.of(
            "OPENING_HOOK", "CLIMAX_ACTION", "DIALOGUE_ACTING", "OTS_REVERSE",
            "AMBIENT_ESTABLISHING", "PROP_CUTAWAY");
    public static final Set<String> VALID_MODES = Set.of(
            "FIRST_FRAME_I2V", "FIRST_LAST_FRAME_FLF", "MULTI_SUBJECT_R2V", "STATIC_25D_MOTION");
    public static final Set<String> VALID_DIALECTS = Set.of(
            "STRUCTURED_8SLOT_H3", "NATURAL_FLF_MOTION", "INDEXED_SUBJECT_R2V", "KEN_BURNS_25D_SPEC");
    public static final Set<String> VALID_OUTCOMES = Set.of(
            "FIRST_PASS_APPROVED", "TIMEOUT", "SAFETY_FALSE_POSITIVE", "MOTION_COLLAPSE");
    public static final Set<String> MOTION_PRESETS = Set.of(
            "SLOW_PUSH_IN", "SLOW_PULL_OUT", "PAN_LEFT_TO_RIGHT", "PAN_RIGHT_TO_LEFT");

    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };
    private static final TypeReference<List<Long>> LONG_LIST = new TypeReference<>() {
    };

    private final ModelCapabilityProfileMapper profileMapper;
    private final ShotTierRoutingPlanMapper planMapper;
    private final PromptShotSpecMapper promptSpecMapper;
    private final StoryboardItemMapper storyboardItemMapper;
    private final ShotRecipeFlywheelService recipeFlywheelService;
    private final DecisionInboxService decisionInboxService;
    private final TargetLeaseService leaseService;
    private final TargetGovernanceService governanceService;
    private final Phase2aManagedMediaHelper mediaHelper;
    private final Phase3bOwnershipHelper ownershipHelper;
    private final PlatformTransactionManager transactionManager;
    private final ObjectProvider<NarrativeBeatEpistemicService> narrativeServiceProvider;
    private final ObjectProvider<SpatialStageBlockingService> stageBlockingServiceProvider;
    private final ObjectProvider<ReactiveEventOutboxService> eventOutboxProvider;
    private final CanvasJson json;

    @Autowired
    public ModelTierCapabilityRouterService(
            ModelCapabilityProfileMapper profileMapper,
            ShotTierRoutingPlanMapper planMapper,
            ObjectProvider<PromptShotSpecMapper> promptSpecMapperProvider,
            ObjectProvider<StoryboardItemMapper> storyboardItemMapperProvider,
            ObjectProvider<ShotRecipeFlywheelService> recipeFlywheelProvider,
            DecisionInboxService decisionInboxService,
            ObjectProvider<TargetLeaseService> leaseServiceProvider,
            ObjectProvider<TargetGovernanceService> governanceServiceProvider,
            Phase2aManagedMediaHelper mediaHelper,
            Phase3bOwnershipHelper ownershipHelper,
            PlatformTransactionManager transactionManager,
            ObjectProvider<NarrativeBeatEpistemicService> narrativeServiceProvider,
            ObjectProvider<SpatialStageBlockingService> stageBlockingServiceProvider,
            ObjectProvider<ReactiveEventOutboxService> eventOutboxProvider,
            CanvasJson json) {
        this.profileMapper = profileMapper;
        this.planMapper = planMapper;
        this.promptSpecMapper = promptSpecMapperProvider == null ? null : promptSpecMapperProvider.getIfAvailable();
        this.storyboardItemMapper = storyboardItemMapperProvider == null
                ? null : storyboardItemMapperProvider.getIfAvailable();
        this.recipeFlywheelService = recipeFlywheelProvider == null ? null : recipeFlywheelProvider.getIfAvailable();
        this.decisionInboxService = decisionInboxService;
        this.leaseService = leaseServiceProvider == null ? null : leaseServiceProvider.getIfAvailable();
        this.governanceService = governanceServiceProvider == null ? null : governanceServiceProvider.getIfAvailable();
        this.mediaHelper = mediaHelper;
        this.ownershipHelper = ownershipHelper;
        this.transactionManager = transactionManager;
        this.narrativeServiceProvider = narrativeServiceProvider;
        this.stageBlockingServiceProvider = stageBlockingServiceProvider;
        this.eventOutboxProvider = eventOutboxProvider;
        this.json = json;
    }

    public ModelTierCapabilityRouterService(
            ModelCapabilityProfileMapper profileMapper,
            ShotTierRoutingPlanMapper planMapper,
            ObjectProvider<PromptShotSpecMapper> promptSpecMapperProvider,
            ObjectProvider<StoryboardItemMapper> storyboardItemMapperProvider,
            ObjectProvider<ShotRecipeFlywheelService> recipeFlywheelProvider,
            DecisionInboxService decisionInboxService,
            ObjectProvider<TargetLeaseService> leaseServiceProvider,
            ObjectProvider<TargetGovernanceService> governanceServiceProvider,
            Phase2aManagedMediaHelper mediaHelper,
            Phase3bOwnershipHelper ownershipHelper,
            PlatformTransactionManager transactionManager,
            CanvasJson json) {
        this(profileMapper, planMapper, promptSpecMapperProvider, storyboardItemMapperProvider,
                recipeFlywheelProvider, decisionInboxService, leaseServiceProvider, governanceServiceProvider,
                mediaHelper, ownershipHelper, transactionManager, null, null, null, json);
    }

    public record ModelProfileUpsertRequest(
            String modelCode,
            String generationMode,
            String dialectFamily,
            String displayName,
            BigDecimal minDurationSec,
            BigDecimal maxDurationSec,
            BigDecimal costUnitsPerSec,
            Integer priorAlpha,
            Integer priorBeta,
            String fallbackModelCode,
            Boolean enabled, List<Integer> supportedSeconds) {
        public ModelProfileUpsertRequest(String code, String mode, String dialect, String name,
                                         BigDecimal min, BigDecimal max, BigDecimal cost, Integer alpha,
                                         Integer beta, String fallback, Boolean enabled) {
            this(code, mode, dialect, name, min, max, cost, alpha, beta, fallback, enabled, null);
        }
    }

    public record ModelProfileView(
            Long id,
            Long projectId,
            boolean isPlatformDefault,
            String modelCode,
            String generationMode,
            String dialectFamily,
            String displayName,
            BigDecimal minDurationSec,
            BigDecimal maxDurationSec,
            BigDecimal costUnitsPerSec,
            int priorAlpha,
            int priorBeta,
            int attemptCount,
            int firstPassCount,
            BigDecimal smoothedWinRate,
            String fallbackModelCode,
            boolean enabled,
            List<Integer> supportedSeconds,
            LocalDateTime updateTime) {
    }

    public record ClassifyAndRouteRequest(
            Long episodeId,
            Long shotId,
            String explicitTier,
            String explicitArchetype,
            Integer shotSequenceIndex,
            Integer motionIntensityScore,
            Boolean hasDialogue,
            Integer subjectCount,
            String firstFrameMediaId,
            String lastFrameMediaId,
            List<String> subjectMediaIds,
            String sceneMediaId,
            Double targetDurationSec,
            Boolean preferZeroGpu25d,
            Map<String, String> slotOverrides) {
    }

    public record RoutingPlanView(
            Long id,
            Long projectId,
            Long episodeId,
            Long shotId,
            String shotTier,
            String shotArchetype,
            String selectedModelCode,
            String selectedGenerationMode,
            String dialectFamily,
            int tournamentBranchCount,
            String budgetPoolTarget,
            BigDecimal estimatedComputeUnits,
            String compiledDialectPrompt,
            Map<String, Object> referenceBindings,
            List<String> fallbackChain,
            int attemptIndex,
            String lastFailureCode,
            String renderedMediaId,
            String status,
            double recipeBonusApplied,
            Long planVersion,
            String purpose,
            Map<String, Object> frozenQuote,
            LocalDateTime updateTime) {
    }

    public record ReportOutcomeRequest(
            Long shotId,
            String outcomeCode,
            String failureDetail,
            Map<String, String> slotOverrides) {
    }

    public record OutcomeReportResult(
            RoutingPlanView plan,
            ModelProfileView updatedProfile,
            boolean fellBack,
            boolean exhaustedEscalated,
            Long decisionInboxId) {
    }

    public record Render25dRequest(
            Long shotId,
            String stillImageMediaId,
            String motionPreset,
            Double durationSec,
            Integer width,
            Integer height,
            Integer fps,
            Boolean writeBackToShot,
            String dialogueAudioMediaId) {
        public Render25dRequest(Long shotId, String stillImageMediaId, String motionPreset, Double durationSec,
                               Integer width, Integer height, Integer fps, Boolean writeBackToShot) {
            this(shotId, stillImageMediaId, motionPreset, durationSec, width, height, fps, writeBackToShot, null);
        }
    }

    public record Render25dResult(
            RoutingPlanView plan,
            String renderedMediaId,
            String mediaReference,
            String motionPreset,
            double durationSec,
            int width,
            int height,
            boolean writtenBackToShot) {
    }

    public record RoutingSummaryView(
            Long projectId,
            int totalRoutedShots,
            int sTierCount,
            int aTierCount,
            int bTierCount,
            BigDecimal totalEstimatedUnits,
            BigDecimal baselineAllFlagshipUnits,
            BigDecimal estimatedSavingsUnits,
            double estimatedSavingsPct,
            List<ModelProfileView> profiles) {
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public ModelProfileView upsertProfile(Long projectId, ModelProfileUpsertRequest req) {
        if (projectId == null || projectId <= 0) {
            throw SupervisionException.invalid("projectId 必须为正整数，禁止覆盖平台默认画像");
        }
        if (req == null) {
            throw SupervisionException.invalid("模型能力画像参数不能为空");
        }
        String modelCode = requireCode(req.modelCode(), "modelCode");
        String mode = normalizeEnum(req.generationMode(), VALID_MODES, "生成模式");
        String dialect = normalizeEnum(req.dialectFamily(), VALID_DIALECTS, "方言族");
        BigDecimal minDur = req.minDurationSec() == null ? BigDecimal.valueOf(1.50) : req.minDurationSec();
        BigDecimal maxDur = req.maxDurationSec() == null ? BigDecimal.valueOf(6.00) : req.maxDurationSec();
        if (minDur.compareTo(BigDecimal.ZERO) <= 0 || maxDur.compareTo(minDur) < 0) {
            throw SupervisionException.invalid("建议时长区间不合法（需满足 0 < minDurationSec <= maxDurationSec）");
        }
        BigDecimal cost = req.costUnitsPerSec() == null ? AuthoritativePricingService.VIDEO_SECOND : req.costUnitsPerSec();
        if (cost.compareTo(BigDecimal.ZERO) < 0) {
            throw SupervisionException.invalid("每秒估算算力不能为负数");
        }
        int priorAlpha = req.priorAlpha() == null ? 3 : Math.max(1, req.priorAlpha());
        int priorBeta = req.priorBeta() == null ? 1 : Math.max(1, req.priorBeta());
        int enabled = req.enabled() == null || req.enabled() ? 1 : 0;
        String fallback = (req.fallbackModelCode() == null || req.fallbackModelCode().isBlank())
                ? null : req.fallbackModelCode().trim().toUpperCase(Locale.ROOT);
        if (modelCode.equals(fallback)) {
            throw SupervisionException.invalid("fallbackModelCode 不能指向自身模型");
        }
        LocalDateTime now = LocalDateTime.now();

        if (req.supportedSeconds() != null) {
            new ShotFrames(1, 24).purchase(req.supportedSeconds());
        }
        ModelCapabilityProfileEntity existing = profileMapper.selectByKeyForUpdate(projectId, modelCode, mode);
        if (existing == null) {
            ModelCapabilityProfileEntity created = ModelCapabilityProfileEntity.builder()
                    .projectId(projectId)
                    .modelCode(modelCode)
                    .generationMode(mode)
                    .dialectFamily(dialect)
                    .displayName(trimToNull(req.displayName()))
                    .supportedSecondsJson(req.supportedSeconds() == null ? null : json.write(req.supportedSeconds()))
                    .minDurationSec(scale2(minDur))
                    .maxDurationSec(scale2(maxDur))
                    .costUnitsPerSec(scale3(cost))
                    .priorAlpha(priorAlpha)
                    .priorBeta(priorBeta)
                    .attemptCount(0)
                    .firstPassCount(0)
                    .smoothedWinRate(calculateSmoothedWinRate(priorAlpha, priorBeta, 0, 0))
                    .fallbackModelCode(fallback)
                    .enabled(enabled)
                    .createTime(now)
                    .updateTime(now)
                    .build();
            if (transactionManager != null) {
                Integer inserted = executeInNewTransaction(() -> profileMapper.insertIgnoreIfAbsent(created));
                existing = profileMapper.selectByKeyForUpdate(projectId, modelCode, mode);
                if (existing != null && inserted != null && inserted > 0) {
                    return toProfileView(existing);
                }
            } else {
                try {
                    profileMapper.insert(created);
                    return toProfileView(created);
                } catch (DuplicateKeyException raced) {
                    existing = profileMapper.selectByKeyForUpdate(projectId, modelCode, mode);
                    if (existing == null) {
                        throw raced;
                    }
                }
            }
        }
        existing.setDialectFamily(dialect);
        existing.setDisplayName(trimToNull(req.displayName()));
        if (req.supportedSeconds() != null) {
            existing.setSupportedSecondsJson(json.write(req.supportedSeconds()));
        }
        existing.setMinDurationSec(scale2(minDur));
        existing.setMaxDurationSec(scale2(maxDur));
        existing.setCostUnitsPerSec(scale3(cost));
        existing.setPriorAlpha(priorAlpha);
        existing.setPriorBeta(priorBeta);
        existing.setSmoothedWinRate(calculateSmoothedWinRate(
                priorAlpha, priorBeta,
                safeInt(existing.getAttemptCount()),
                safeInt(existing.getFirstPassCount())));
        existing.setFallbackModelCode(fallback);
        existing.setEnabled(enabled);
        existing.setUpdateTime(now);
        profileMapper.updateById(existing);
        return toProfileView(existing);
    }

    public List<ModelProfileView> listProfiles(Long projectId) {
        return resolveEffectiveProfiles(projectId).stream()
                .map(this::toProfileView)
                .sorted(Comparator.comparing(ModelProfileView::smoothedWinRate).reversed()
                        .thenComparing(ModelProfileView::costUnitsPerSec))
                .toList();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public RoutingPlanView classifyAndRouteShot(Long projectId, ClassifyAndRouteRequest req) {
        if (req == null || req.shotId() == null || req.shotId() <= 0) {
            throw SupervisionException.invalid("shotId 必须为正整数");
        }
        StoryboardItem shot = requireShot(projectId, req.shotId());
        if (req.episodeId() != null) {
            ownershipHelper.verifyOptionalEpisodeOwnership(projectId, req.episodeId());
            if (shot != null && shot.getStoryboardEpisodeId() != null
                    && !req.episodeId().equals(shot.getStoryboardEpisodeId())) {
                throw SupervisionException.invalid("episodeId 与镜头所属分集不一致");
            }
        }
        String firstFrameId = ownershipHelper.validateOptionalMediaReference(projectId, req.firstFrameMediaId(), null);
        String lastFrameId = ownershipHelper.validateOptionalMediaReference(projectId, req.lastFrameMediaId(), null);
        String sceneMediaId = ownershipHelper.validateOptionalMediaReference(projectId, req.sceneMediaId(), null);
        if (req.subjectMediaIds() != null && !req.subjectMediaIds().isEmpty()) {
            ownershipHelper.validateMediaList(projectId, req.subjectMediaIds());
        }

        // 跨阶段闭环 E：联动读取 Phase 3A 首尾双关键帧锚点对，自动优先启用 FIRST_LAST_FRAME_FLF
        String stageFirstKeyframeId = null;
        String stageLastKeyframeId = null;
        SpatialStageBlockingService blockingService = stageBlockingServiceProvider == null
                ? null : stageBlockingServiceProvider.getIfAvailable();
        if (blockingService != null) {
            var blockingDetail = blockingService.getBlockingDetail(projectId, req.shotId());
            if (blockingDetail != null && blockingDetail.anchorPair() != null) {
                stageFirstKeyframeId = blockingDetail.anchorPair().firstKeyframeMediaId();
                stageLastKeyframeId = blockingDetail.anchorPair().lastKeyframeMediaId();
                if (firstFrameId == null && stageFirstKeyframeId != null && !stageFirstKeyframeId.isBlank()) {
                    firstFrameId = stageFirstKeyframeId;
                }
                if (lastFrameId == null && stageLastKeyframeId != null && !stageLastKeyframeId.isBlank()) {
                    lastFrameId = stageLastKeyframeId;
                }
            }
        }

        if (firstFrameId == null && shot != null) {
            firstFrameId = extractManagedId(shot.getFirstFrameImageUrl(), shot.getImageUrl(), shot.getGeneratedImageUrl());
        }
        if (lastFrameId == null && shot != null) {
            lastFrameId = extractManagedId(shot.getLastFrameImageUrl());
        }

        // 跨阶段闭环 E：关联高张力叙事节拍（黄金3s钩子/反转爽点/集末断章）自动提级 S_HERO
        List<String> linkedBeatTypes = List.of();
        NarrativeBeatEpistemicService narrativeService = narrativeServiceProvider == null
                ? null : narrativeServiceProvider.getIfAvailable();
        if (narrativeService != null) {
            linkedBeatTypes = narrativeService.findBeatTypesForShot(projectId, req.shotId());
        }
        boolean hasHeroNarrativeBeat = linkedBeatTypes.stream().anyMatch(bt ->
                "OPENING_3S_HOOK".equals(bt) || "REVERSAL_PAYOFF".equals(bt) || "CLIFFHANGER_CUT".equals(bt));

        Long resolvedEpisodeId = req.episodeId() != null
                ? req.episodeId()
                : (shot == null ? null : shot.getStoryboardEpisodeId());
        int seqIndex = req.shotSequenceIndex() != null
                ? req.shotSequenceIndex()
                : (shot != null && shot.getSortOrder() != null ? shot.getSortOrder() + 1 : 1);
        boolean hasDialogue = req.hasDialogue() != null
                ? req.hasDialogue()
                : (shot != null && shot.getDialogue() != null && !shot.getDialogue().isBlank());
        int subjectCount = req.subjectCount() != null
                ? req.subjectCount()
                : estimateSubjectCount(shot, req.subjectMediaIds());
        boolean hasDualAnchors = firstFrameId != null && lastFrameId != null;
        int motionScore = req.motionIntensityScore() != null
                ? Math.max(0, Math.min(100, req.motionIntensityScore()))
                : estimateMotionIntensity(shot);
        double durationSec;
        if (req.targetDurationSec() != null) {
            if (!Double.isFinite(req.targetDurationSec()) || req.targetDurationSec() <= 0) {
                throw SupervisionException.invalid("targetDurationSec 必须为有限正数");
            }
            durationSec = req.targetDurationSec();
        } else if (shot != null && shot.getDuration() != null && shot.getDuration().doubleValue() > 0) {
            durationSec = shot.getDuration().doubleValue();
        } else {
            durationSec = 3.5;
        }

        String effectiveExplicitArchetype = req.explicitArchetype();
        if ((effectiveExplicitArchetype == null || effectiveExplicitArchetype.isBlank()) && hasHeroNarrativeBeat) {
            effectiveExplicitArchetype = linkedBeatTypes.contains("OPENING_3S_HOOK")
                    ? "OPENING_HOOK" : "CLIMAX_ACTION";
        }
        String archetype = resolveArchetype(effectiveExplicitArchetype, shot, seqIndex, hasDialogue, motionScore);
        String tier = resolveTier(req.explicitTier(), archetype, seqIndex, hasDialogue, motionScore);
        if ((req.explicitTier() == null || req.explicitTier().isBlank()) && hasHeroNarrativeBeat) {
            tier = TIER_S;
        }
        ShotTierRoutingPlanEntity existing = planMapper.selectByProjectAndShotForUpdate(projectId, req.shotId());
        boolean retainStatic = (req.explicitTier() == null || req.explicitTier().isBlank())
                && req.preferZeroGpu25d() == null && existing != null && TIER_B.equals(existing.getShotTier())
                && "STATIC_25D_MOTION".equals(existing.getSelectedGenerationMode());
        if (retainStatic) {
            RenderTracks.requireCloud(shot);
            tier = TIER_B;
        }
        boolean sync = requiresSync(shot);
        // 明确指定 B 档零算力时仅在静态画像中重新封存，不让项目默认云模型覆盖。
        boolean staticRequested = retainStatic || (TIER_B.equals(req.explicitTier())
                && Boolean.TRUE.equals(req.preferZeroGpu25d()) && !RenderTracks.closeDialogue(shot));
        if (sync && TIER_B.equals(tier)) {
            tier = TIER_A;
        }
        double recipeBonus = lookupRecipeWinRateBonus(projectId, archetype, durationSec);

        boolean restricted = policy.hasVideoCatalog(projectId);
        List<ModelCapabilityProfileEntity> activeProfiles = resolveEffectiveProfiles(projectId).stream()
                .filter(p -> !staticRequested || "STATIC_25D_MOTION".equals(p.getGenerationMode()))
                .filter(p -> !sync || (restricted ? !"STATIC_25D_MOTION".equals(p.getGenerationMode())
                        : syncProfile(p)))
                .filter(p -> !restricted || "STATIC_25D_MOTION".equals(p.getGenerationMode())
                        || policy.video(projectId, p.getModelCode()).isPresent())
                .filter(p -> p.getEnabled() != null && p.getEnabled() == 1)
                .toList();
        if (activeProfiles.isEmpty()) {
            if (sync) {
                RenderTracks.requireCloud(shot);
            }
            throw SupervisionException.invalid("当前项目没有可用的已启用模型画像");
        }

        ModelCapabilityProfileEntity chosen = selectOptimalProfile(
                activeProfiles, tier, hasDualAnchors, subjectCount,
                Boolean.TRUE.equals(req.preferZeroGpu25d()), recipeBonus);
        if (restricted && !staticRequested) {
            var preferred = policy.resolve(projectId, ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT.name(),
                    principals.require(projectId, true).userId(), GenerationKind.VIDEO);
            if (preferred.isPresent()) {
                chosen = activeProfiles.stream()
                        .filter(p -> preferred.get().getCode().equalsIgnoreCase(p.getModelCode()))
                        .findFirst().orElseThrow(() -> SupervisionException.invalid("默认模型缺少可用的生成画像"));
            }
        }
        List<String> fallbackChain = buildFallbackChain(chosen, resolveEffectiveProfiles(projectId));
        if (restricted && resolvedEpisodeId != null && !"STATIC_25D_MOTION".equals(chosen.getGenerationMode())) {
            chosen = distribute(projectId, resolvedEpisodeId, shot, chosen, activeProfiles);
            fallbackChain.remove(chosen.getModelCode());
            fallbackChain.addFirst(chosen.getModelCode());
        } else if (sync && restricted && policy.video(projectId, chosen.getModelCode())
                .filter(model -> eligible(shot, model)).isEmpty()) {
            RenderTracks.requireCloud(shot);
        }

        PromptShotSpecEntity spec = findPromptShotSpec(projectId, req.shotId());
        Map<String, Object> refBindings = buildReferenceBindings(
                firstFrameId, lastFrameId, sceneMediaId, req.subjectMediaIds());
        if (stageFirstKeyframeId != null && !stageFirstKeyframeId.isBlank()) {
            refBindings.put("firstKeyframeMediaId", ShotFrames.anchor(firstFrameId, stageFirstKeyframeId, true));
        }
        if (stageLastKeyframeId != null && !stageLastKeyframeId.isBlank()) {
            refBindings.put("lastKeyframeMediaId", ShotFrames.anchor(lastFrameId, stageLastKeyframeId, false));
        }
        // 单首帧模型仍保留尾帧交接证据，但不能把它作为供应商输入。
        if ("FIRST_FRAME_I2V".equals(chosen.getGenerationMode()) && lastFrameId != null) {
            refBindings.put("handoffMediaId", refBindings.remove("lastFrameMediaId"));
            refBindings.remove("lastKeyframeMediaId");
        }
        if (!linkedBeatTypes.isEmpty()) {
            refBindings.put("linkedNarrativeBeatTypes", linkedBeatTypes);
        }
        String compiledPrompt = compileModelDialect(
                chosen.getDialectFamily(), spec, shot, req.slotOverrides(), refBindings, durationSec, null);

        int branchCount = TIER_S.equals(tier) ? 3 : 1;
        String poolTarget = TIER_S.equals(tier) ? "EXPLORATION_POOL" : "PRODUCTION_POOL";
        BigDecimal estimatedUnits = calculateEstimatedUnits(chosen, durationSec, branchCount);
        LocalDateTime now = LocalDateTime.now();

        if (existing == null) {
            ShotTierRoutingPlanEntity created = ShotTierRoutingPlanEntity.builder()
                    .projectId(projectId)
                    .episodeId(resolvedEpisodeId)
                    .shotId(req.shotId())
                    .shotTier(tier)
                    .shotArchetype(archetype)
                    .selectedModelCode(chosen.getModelCode())
                    .selectedGenerationMode(chosen.getGenerationMode())
                    .dialectFamily(chosen.getDialectFamily())
                    .tournamentBranchCount(branchCount)
                    .budgetPoolTarget(poolTarget)
                    .estimatedComputeUnits(estimatedUnits)
                    .compiledDialectPrompt(compiledPrompt)
                    .referenceBindingsJson(json.write(refBindings))
                    .fallbackChainJson(json.write(fallbackChain))
                    .attemptIndex(0)
                    .status("ROUTED")
                    .createTime(now)
                    .updateTime(now)
                    .build();
            seal(created, shot, chosen, durationSec);
            if (transactionManager != null) {
                Integer inserted = executeInNewTransaction(() -> planMapper.insertIgnoreIfAbsent(created));
                existing = planMapper.selectByProjectAndShotForUpdate(projectId, req.shotId());
                if (existing != null && inserted != null && inserted > 0) {
                    return toPlanView(existing, recipeBonus);
                }
            } else {
                try {
                    planMapper.insert(created);
                    return toPlanView(created, recipeBonus);
                } catch (DuplicateKeyException raced) {
                    existing = planMapper.selectByProjectAndShotForUpdate(projectId, req.shotId());
                    if (existing == null) {
                        throw raced;
                    }
                }
            }
        }
        existing.setEpisodeId(resolvedEpisodeId);
        existing.setShotTier(tier);
        existing.setShotArchetype(archetype);
        existing.setSelectedModelCode(chosen.getModelCode());
        existing.setSelectedGenerationMode(chosen.getGenerationMode());
        existing.setDialectFamily(chosen.getDialectFamily());
        existing.setTournamentBranchCount(branchCount);
        existing.setBudgetPoolTarget(poolTarget);
        existing.setEstimatedComputeUnits(estimatedUnits);
        existing.setCompiledDialectPrompt(compiledPrompt);
        existing.setReferenceBindingsJson(json.write(refBindings));
        existing.setFallbackChainJson(json.write(fallbackChain));
        existing.setAttemptIndex(0);
        existing.setLastFailureCode(null);
        existing.setStatus("ROUTED");
        seal(existing, shot, chosen, durationSec);
        existing.setUpdateTime(now);
        planMapper.updateById(existing);
        return toPlanView(existing, recipeBonus);
    }

    /**
     * 8 维 PromptShotSpec -> 目标模型方言确定性编译器。
     */
    public String compileModelDialect(String dialectFamily,
                                      PromptShotSpecEntity spec,
                                      StoryboardItem shot,
                                      Map<String, String> slotOverrides,
                                      Map<String, Object> refBindings,
                                      double durationSec,
                                      String motionPresetOverride) {
        String dialect = normalizeEnum(dialectFamily, VALID_DIALECTS, "方言族");
        String subject = resolveSlot("subjectVariantAnchors", slotOverrides,
                spec == null ? null : spec.getSubjectVariantAnchors(),
                shot == null ? "主体角色" : shot.getContent());
        String sceneLight = resolveSlot("sceneLightingAnchor", slotOverrides,
                spec == null ? null : spec.getSceneLightingAnchor(),
                "自然电影感布光");
        String framing = resolveSlot("framingAndAxis", slotOverrides,
                spec == null ? null : spec.getFramingAndAxis(),
                shot != null && shot.getShotType() != null ? shot.getShotType() : "MCU 中近景");
        String camera = resolveSlot("cameraMovement", slotOverrides,
                spec == null ? null : spec.getCameraMovement(),
                shot != null && shot.getCameraMovement() != null ? shot.getCameraMovement() : "SLOW_PUSH_IN");
        String initFrame = resolveSlot("initialFrameState", slotOverrides,
                spec == null ? null : spec.getInitialFrameState(),
                "主体位于稳定初始姿态");
        String actionArc = resolveSlot("atomicActionArc", slotOverrides,
                spec == null ? null : spec.getAtomicActionArc(),
                shot != null && shot.getContent() != null ? shot.getContent() : "单一连贯动作演进");
        String endFrame = resolveSlot("endFrameHandoffState", slotOverrides,
                spec == null ? null : spec.getEndFrameHandoffState(),
                "定格于下一镜交接姿态");
        String styleNeg = resolveSlot("styleAndNegativeGuards", slotOverrides,
                spec == null ? null : spec.getStyleAndNegativeGuards(),
                "避免肢体变形、多指、闪烁与脸部漂移");

        String body = switch (dialect) {
            case "STRUCTURED_8SLOT_H3" -> "[SUBJECT] " + subject + "\n"
                    + "[SCENE_LIGHTING] " + sceneLight + "\n"
                    + "[FRAMING_AXIS] " + framing + "\n"
                    + "[CAMERA] " + camera + "\n"
                    + "[START_FRAME] " + initFrame + "\n"
                    + "[ACTION_ARC] " + actionArc + " (duration=" + round2(durationSec) + "s)\n"
                    + "[END_HANDOFF] " + endFrame;
            case "NATURAL_FLF_MOTION" -> {
                String firstRef = readString(refBindings, "firstFrameMediaId", "FIRST_FRAME_MISSING");
                String lastRef = readString(refBindings, "lastFrameMediaId", "LAST_FRAME_MISSING");
                yield "Smooth continuous physical motion transition over " + round2(durationSec)
                        + "s from firstFrame(" + firstRef + ") to lastFrame(" + lastRef + "). "
                        + "Delta action: " + actionArc + ". "
                        + "Camera velocity: " + camera + ". "
                        + "Start pose: " + initFrame + "; End pose: " + endFrame + ". "
                        + "Maintain anchored pixels without repainting static background.";
            }
            case "INDEXED_SUBJECT_R2V" -> {
                List<String> subjects = readStringList(refBindings, "subjectMediaIds");
                StringBuilder sb = new StringBuilder();
                if (subjects.isEmpty()) {
                    sb.append("[@Subject1: ").append(subject).append("]");
                } else {
                    for (int i = 0; i < subjects.size(); i++) {
                        if (i > 0) {
                            sb.append(", ");
                        }
                        sb.append("[@Subject").append(i + 1).append(": media://").append(subjects.get(i))
                                .append(" | ").append(subject).append("]");
                    }
                }
                String sceneRef = readString(refBindings, "sceneMediaId", null);
                sb.append(", [@Scene: ");
                if (sceneRef != null) {
                    sb.append("media://").append(sceneRef).append(" | ");
                }
                sb.append(sceneLight).append("]\n");
                sb.append("Keep each subject identity and costume strictly bound to its [@SubjectN] index. ")
                        .append("Framing: ").append(framing).append(". ")
                        .append("Motion: ").append(camera).append(". ")
                        .append("Action: ").append(actionArc).append(". ")
                        .append("Avoid attribute bleed or identity swap.");
                yield sb.toString();
            }
            case "KEN_BURNS_25D_SPEC" -> {
                String preset = normalizeMotionPreset(motionPresetOverride != null ? motionPresetOverride : camera);
                String zoomRange = switch (preset) {
                    case "SLOW_PUSH_IN" -> "1.00->1.14";
                    case "SLOW_PULL_OUT" -> "1.14->1.00";
                    default -> "1.08->1.08";
                };
                String panCurve = switch (preset) {
                    case "PAN_LEFT_TO_RIGHT" -> "linear_pan_x(0%->100%)";
                    case "PAN_RIGHT_TO_LEFT" -> "linear_pan_x(100%->0%)";
                    default -> "centered_ease_in_out";
                };
                yield json.write(Map.of(
                        "renderer", "PARALLAX_25D_FFMPEG",
                        "motionPreset", preset,
                        "durationSec", round2(durationSec),
                        "zoomRange", zoomRange,
                        "panCurve", panCurve,
                        "styleAndNegativeGuards", styleNeg,
                        "depthVignette", true,
                        "vignetteAngle", "PI/5",
                        "sourceHint", framing + " | " + sceneLight));
            }
            default -> throw SupervisionException.invalid("不支持的方言族: " + dialectFamily);
        };
        return "KEN_BURNS_25D_SPEC".equals(dialect) ? body : body + "\n[NEGATIVE_GUARDS] " + styleNeg;
    }

    /**
     * 回填路由执行结果并加行锁更新拉普拉斯平滑胜率；失败时沿 fallback_chain_json 自动降级并重编译新模型方言。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public OutcomeReportResult reportRouteOutcomeAndFallback(Long projectId, ReportOutcomeRequest req, Long actorId) {
        if (req == null || req.shotId() == null) {
            throw SupervisionException.invalid("shotId 不能为空");
        }
        String outcome = normalizeEnum(req.outcomeCode(), VALID_OUTCOMES, "执行结果编码");
        // 确定性锁序：先锁 routing plan，再锁 model capability profile
        ShotTierRoutingPlanEntity plan = planMapper.selectByProjectAndShotForUpdate(projectId, req.shotId());
        if (plan == null) {
            throw SupervisionException.notFound("镜头 #" + req.shotId() + " 尚未生成分级路由计划");
        }
        if ("EXHAUSTED_ESCALATED".equals(plan.getStatus())) {
            throw new SupervisionException(409, "EXHAUSTED_ESCALATED", "请先重新编制镜头路由", Map.of());
        }
        requireCurrentPlan(plan);
        ModelCapabilityProfileEntity updatedProfile = recordProfileOutcomeForProject(
                projectId, plan.getSelectedModelCode(), plan.getSelectedGenerationMode(),
                "FIRST_PASS_APPROVED".equals(outcome));

        LocalDateTime now = LocalDateTime.now();
        if ("FIRST_PASS_APPROVED".equals(outcome)) {
            plan.setStatus("FIRST_PASS_APPROVED");
            plan.setLastFailureCode(null);
            plan.setUpdateTime(now);
            planMapper.updateById(plan);
            return new OutcomeReportResult(toPlanView(plan, 0.0), toProfileView(updatedProfile), false, false, null);
        }

        List<String> chain = parseStringList(plan.getFallbackChainJson());
        boolean paid = policy.hasVideoCatalog(projectId);
        if (advance(plan, chain, outcome, req.slotOverrides(), paid)) {
            return new OutcomeReportResult(toPlanView(plan, 0.0), toProfileView(updatedProfile), true, false, null);
        }
        int nextIndex = plan.getAttemptIndex();
        String summary = "镜头 #" + req.shotId() + " 在模型降级链 " + chain
                + " 全部失败（末次错误：" + outcome
                + (req.failureDetail() == null || req.failureDetail().isBlank() ? "" : " - " + req.failureDetail())
                + "），请人类导演介入调整提示词或素材锚点。";
        DecisionInboxService.DecisionView decision = decisionInboxService.submit(
                projectId,
                new DecisionInboxService.SubmitDecisionRequest(
                        "EXCEPTION_ESCALATION",
                        "REWORK_LIMIT",
                        "模型降级链耗尽：镜头 #" + req.shotId(),
                        summary,
                        TargetKinds.SHOT,
                        req.shotId(),
                        List.of(req.shotId()),
                        Map.of("lastFailureCode", outcome, "fallbackChain", chain, "attemptIndex", nextIndex),
                        "MODEL_ROUTER",
                        null,
                        false),
                actorId);
        return new OutcomeReportResult(
                toPlanView(plan, 0.0), toProfileView(updatedProfile), false, true, decision.id());
    }

    /** 实发前遇到停用通道也使用同一条链。并发重新规划时拒绝跨版本移动游标。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ShotTierRoutingPlanEntity advanceUnavailable(ShotTierRoutingPlanEntity expected) {
        if (expected == null || expected.getPlanVersion() == null || expected.getRoutingDigest() == null) {
            throw new SupervisionException(409, "ROUTING_PLAN_STALE", "请重新确认路由计划", Map.of());
        }
        var plan = planMapper.selectByProjectAndShotForUpdate(expected.getProjectId(), expected.getShotId());
        if (plan == null || !expected.getPlanVersion().equals(plan.getPlanVersion())
                || !expected.getRoutingDigest().equals(plan.getRoutingDigest())) {
            throw new SupervisionException(409, "ROUTING_PLAN_STALE", "镜头路由已变化，请重新确认", Map.of());
        }
        requireCurrentPlan(plan);
        advance(plan, parseStringList(plan.getFallbackChainJson()), "MODEL_UNAVAILABLE", Map.of(), true);
        return plan;
    }

    private StoryboardItem requireShot(Long project, Long id) {
        var shot = ownershipHelper.findOwnedShot(project, id);
        if (shot == null || shot.getVersion() == null) {
            throw SupervisionException.notFound("目标镜头不存在或已删除");
        }
        return shot;
    }

    private void requireCurrentPlan(ShotTierRoutingPlanEntity plan) {
        var shot = requireShot(plan.getProjectId(), plan.getShotId());
        if (plan.getPlanVersion() == null || plan.getRoutingDigest() == null
                || !ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT.name().equals(plan.getPurpose())
                || !shot.getVersion().equals(plan.getTargetVersion()) || plan.getFrozenQuoteJson() == null
                || plan.getFallbackChainJson() == null || plan.getReferenceBindingsJson() == null
                || !ApprovalDependencyDigestService.routingDigest(json, plan).equals(plan.getRoutingDigest())) {
            throw new SupervisionException(409, "ROUTING_PLAN_STALE", "请重新编制镜头路由", Map.of());
        }
        duration(plan);
    }

    private double duration(ShotTierRoutingPlanEntity plan) {
        if (!(parseMap(plan.getFrozenQuoteJson()).get("duration") instanceof Number seconds)
                || !Double.isFinite(seconds.doubleValue()) || seconds.doubleValue() <= 0) {
            throw new SupervisionException(409, "ROUTING_PLAN_STALE", "请重新确认镜头时长", Map.of());
        }
        return seconds.doubleValue();
    }

    private boolean advance(ShotTierRoutingPlanEntity plan, List<String> chain, String outcome,
                            Map<String, String> overrides, boolean paid) {
        Long projectId = plan.getProjectId();
        var now = LocalDateTime.now();
        int nextIndex = safeInt(plan.getAttemptIndex()) + 1;
        plan.setLastFailureCode(outcome);
        plan.setAttemptIndex(nextIndex);

        while (nextIndex < chain.size()) {
            plan.setAttemptIndex(nextIndex);
            String nextModelCode = chain.get(nextIndex);
            ModelCapabilityProfileEntity fallbackProfile = findBestProfileByCode(projectId, nextModelCode);
            if (fallbackProfile != null) {
                StoryboardItem shot = requireShot(projectId, plan.getShotId());
                if (requiresSync(shot) && "STATIC_25D_MOTION".equals(fallbackProfile.getGenerationMode())) {
                    RenderTracks.requireCloud(shot);
                }
                if (paid && ("STATIC_25D_MOTION".equals(fallbackProfile.getGenerationMode())
                        || policy.video(projectId, nextModelCode).filter(model -> eligible(shot, model)).isEmpty())
                        || !paid && requiresSync(shot) && !syncProfile(fallbackProfile)) {
                    nextIndex++;
                    continue;
                }
                PromptShotSpecEntity spec = findPromptShotSpec(projectId, plan.getShotId());
                Map<String, Object> refBindings = parseMap(plan.getReferenceBindingsJson());
                double dur = duration(plan);
                if (paid && (fallbackProfile.getMinDurationSec() == null || fallbackProfile.getMaxDurationSec() == null
                        || fallbackProfile.getMinDurationSec().doubleValue() > dur
                        || fallbackProfile.getMaxDurationSec().doubleValue() < dur)) {
                    nextIndex++;
                    continue;
                }
                String recompiled = compileModelDialect(
                        fallbackProfile.getDialectFamily(), spec, shot, overrides, refBindings, dur, null);

                String previousModelCode = plan.getSelectedModelCode();
                plan.setSelectedModelCode(fallbackProfile.getModelCode());
                plan.setSelectedGenerationMode(fallbackProfile.getGenerationMode());
                plan.setDialectFamily(fallbackProfile.getDialectFamily());
                plan.setEstimatedComputeUnits(calculateEstimatedUnits(
                        fallbackProfile, dur, Math.max(1, safeInt(plan.getTournamentBranchCount()))));
                plan.setCompiledDialectPrompt(recompiled);
                plan.setStatus("ROUTED_FALLBACK");
                seal(plan, shot, fallbackProfile, dur);
                plan.setUpdateTime(now);
                planMapper.updateById(plan);
                ReactiveEventOutboxService eventOutbox = eventOutboxProvider == null
                        ? null : eventOutboxProvider.getIfAvailable();
                if (eventOutbox != null) {
                    Map<String, Object> payload = new LinkedHashMap<>();
                    payload.put("shotId", plan.getShotId());
                    payload.put("fromModelCode", previousModelCode);
                    payload.put("toModelCode", fallbackProfile.getModelCode());
                    payload.put("toGenerationMode", fallbackProfile.getGenerationMode());
                    payload.put("failureCode", outcome);
                    payload.put("attemptIndex", nextIndex);
                    eventOutbox.publishEvent(
                            projectId,
                            null,
                            Phase2bEventTypes.MODEL_ROUTE_DEGRADED,
                            TargetKinds.SHOT,
                            plan.getShotId(),
                            payload);
                }
                return true;
            }
            nextIndex++;
        }

        plan.setAttemptIndex(nextIndex);
        plan.setPlanVersion(plan.getPlanVersion() == null ? 1L : plan.getPlanVersion() + 1);
        // 整条降级链耗尽 -> 升级至第一轮 DecisionInboxService
        plan.setStatus("EXHAUSTED_ESCALATED");
        plan.setUpdateTime(now);
        planMapper.updateById(plan);
        return false;
    }

    /**
     * B 级镜头真实 FFmpeg 2.5D 静帧微动渲染（严格置于数据库事务外，禁止任何宿主机路径输入）。
     */
    public Render25dResult renderBTier25dMotion(Long projectId, Render25dRequest req, CanvasActor actor,
                                                boolean humanAction) {
        MediaIoBoundary.requireOutsideTransaction();
        if (req == null || req.shotId() == null) {
            throw SupervisionException.invalid("shotId 不能为空");
        }
        String preset = normalizeMotionPresetStrict(req.motionPreset());
        StoryboardItem shot = requireShot(projectId, req.shotId());
        RenderTracks.requireCloud(shot);
        String rawMediaId = (req.stillImageMediaId() != null && !req.stillImageMediaId().isBlank())
                ? req.stillImageMediaId()
                : (shot == null ? null : extractManagedId(
                        shot.getFirstFrameImageUrl(), shot.getImageUrl(), shot.getGeneratedImageUrl()));
        if (rawMediaId == null || rawMediaId.isBlank()) {
            throw SupervisionException.invalid("请提供同项目静态图托管媒体编号 stillImageMediaId");
        }
        String verifiedMediaId = mediaHelper.normalizeAndVerifyProjectMedia(projectId, rawMediaId);
        var narration = dialogueTracks.selectOne(Wrappers.<PerformanceDialogueTrackEntity>lambdaQuery()
                .eq(PerformanceDialogueTrackEntity::getProjectId, projectId)
                .eq(PerformanceDialogueTrackEntity::getShotId, req.shotId())
                .in(PerformanceDialogueTrackEntity::getDeliveryMode, "INNER_MONOLOGUE_OS", "OFF_SCREEN_VO")
                .isNotNull(PerformanceDialogueTrackEntity::getDialogueAudioMediaId));
        String audio = req.dialogueAudioMediaId() != null ? req.dialogueAudioMediaId()
                : narration == null ? null : narration.getDialogueAudioMediaId();
        Map<String, Object> bindings = new LinkedHashMap<>();
        bindings.put("stillImageMediaId", verifiedMediaId);
        if (audio != null) {
            audio = mediaHelper.normalizeAndVerifyProjectMedia(projectId, audio);
            var resource = mediaResources.selectById(audio);
            if (resource == null || !"READY".equals(resource.getState()) || !MediaKind.AUDIO.name().equals(resource.getMediaKind())) {
                throw SupervisionException.invalid("请选择可用的对白音频");
            }
            provenance.requireFinal(audio);
            bindings.put("dialogueAudioMediaId", audio);
        }

        int width = req.width() == null ? 640 : Math.min(Math.max(req.width(), 320), 1920);
        int height = req.height() == null ? 360 : Math.min(Math.max(req.height(), 180), 1080);
        if (width % 2 != 0) {
            width--;
        }
        if (height % 2 != 0) {
            height--;
        }
        int fps = req.fps() == null ? 24 : Math.min(Math.max(req.fps(), 12), 60);
        double durationSec = req.durationSec() == null ? 3.0 : Math.min(Math.max(req.durationSec(), 1.0), 8.0);
        boolean writeBack = Boolean.TRUE.equals(req.writeBackToShot());
        var purpose = writeBack ? ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT : ArtifactPurpose.PRE_PRODUCTION_GUIDE;
        if (writeBack) {
            admission.require(projectId, req.shotId());
        }

        SupervisionRequestContext.Scope ctx = SupervisionRequestContext.current();
        var original = !ctx.trustedSystemWriteback()
                ? governanceService.verifyRender(projectId, shot, ctx.overrideToken(), humanAction || ctx.humanOverride())
                : null;
        if (!ctx.trustedSystemWriteback()) {
            leaseService.requireWriteAllowed(projectId, TargetKinds.SHOT, req.shotId(), ctx.holderId());
        }

        List<Path> cleanup = new ArrayList<>();
        try {
            Path inputSrc = mediaHelper.copyManagedMediaToTemp(
                    projectId, verifiedMediaId, actor, "afv-p3b-25d-in-", ".img");
            cleanup.add(inputSrc);
            BufferedImage img = ImageIO.read(inputSrc.toFile());
            if (img == null) {
                throw SupervisionException.invalid("指定托管媒体不是有效静态图像，无法执行 2.5D 微动渲染");
            }
            Path normalizedPng = Files.createTempFile("afv-p3b-25d-base-", ".png");
            cleanup.add(normalizedPng);
            ImageIO.write(scaleToCanvas(img, width, height), "png", normalizedPng.toFile());

            Path outMp4 = Files.createTempFile("afv-p3b-25d-out-", ".mp4");
            cleanup.add(outMp4);
            String vf = buildParallaxFilter(preset, durationSec, width, height, fps);
            var ffmpegArgs = new ArrayList<>(List.of("-filter_threads", "2", "-i", normalizedPng.toString()));
            if (audio != null) {
                Path voice = mediaHelper.copyManagedMediaToTemp(projectId, audio, actor,
                        "afv-p3b-narration-", ".audio");
                cleanup.add(voice);
                ffmpegArgs.addAll(List.of("-i", voice.toString(), "-map", "0:v", "-map", "1:a", "-c:a", "aac",
                        "-af", "apad,atrim=duration=" + (ShotFrames.of(durationSec, fps).frames() / (double) fps)));
            }
            ffmpegArgs.addAll(List.of(
                    "-frames:v", Integer.toString(ShotFrames.of(durationSec, fps).frames()),
                    "-vf", vf,
                    "-c:v", "libx264",
                    "-preset", "ultrafast",
                    "-pix_fmt", "yuv420p",
                    "-movflags", "+faststart",
                    outMp4.toAbsolutePath().toString()));
            mediaHelper.runFfmpeg(ffmpegArgs, 60);

            Phase2aManagedMediaHelper.ProbeSummary probe = mediaHelper.probeFile(outMp4);
            if (!probe.hasVideo() || audio != null && !probe.hasAudio() || probe.durationSec() <= 0.1) {
                throw SupervisionException.invalid("静态运镜成片缺少有效音视频轨道，请检查输入素材");
            }

            if (writeBack) {
                var current = admission.require(projectId, req.shotId());
                if (!shot.getVersion().equals(current.getVersion())) {
                    throw SupervisionException.versionConflict(TargetKinds.SHOT, shot.getId(),
                            shot.getVersion(), current.getVersion());
                }
            }
            MediaResource ingested = mediaHelper.ingestGuide(
                    projectId, outMp4,
                    "shot-" + req.shotId() + "-25d-" + preset.toLowerCase(Locale.ROOT) + ".mp4",
                    "video/mp4",
                    "p3b-25d-" + req.shotId(),
                    actor, purpose, MediaKind.VIDEO);
            String mediaRef = MediaReference.of(ingested.id());

            final int finalWidth = width;
            final int finalHeight = height;
            final double finalDur = probe.durationSec();
            RoutingPlanView savedPlan = runInTransaction(() -> {
                gateway.lockContent(projectId, req.shotId());
                if (narration != null && !narration.equals(dialogueTracks.selectForUpdate(projectId, req.shotId()))) {
                    throw ApprovalDependencyDigestService.stale();
                }
                if (!ctx.trustedSystemWriteback()) {
                    leaseService.requireWriteAllowed(projectId, TargetKinds.SHOT, req.shotId(), ctx.holderId());
                    governanceService.lockForRender(projectId, req.shotId(), original,
                            ctx.overrideToken(), humanAction || ctx.humanOverride());
                }
                if (writeBack) {
                    admission.require(projectId, req.shotId());
                }
                // 仅保存 B 级渲染计划也要推进业务修订，保留两份原片和审片字段。
                gateway.revise(projectId, req.shotId(), shot.getVersion(), writeBack
                        ? Map.of("generated_video_url", mediaRef, "video_review_status", "PENDING", "video_locked", false)
                        : Map.of(), actor.userId());
                String compiledSpec = compileModelDialect(
                        "KEN_BURNS_25D_SPEC",
                        findPromptShotSpec(projectId, req.shotId()),
                        shot,
                        null,
                        bindings,
                        finalDur,
                        preset);
                LocalDateTime now = LocalDateTime.now();
                ShotTierRoutingPlanEntity plan = planMapper.selectByProjectAndShotForUpdate(projectId, req.shotId());
                if (plan == null) {
                    plan = ShotTierRoutingPlanEntity.builder().projectId(projectId).shotId(req.shotId())
                            .createTime(now).build();
                }
                plan.setEpisodeId(shot.getStoryboardEpisodeId());
                plan.setShotArchetype("AMBIENT_ESTABLISHING");
                plan.setBudgetPoolTarget("PRODUCTION_POOL");
                plan.setSelectedModelCode("PARALLAX_25D_FFMPEG");
                plan.setSelectedGenerationMode("STATIC_25D_MOTION");
                plan.setDialectFamily("KEN_BURNS_25D_SPEC");
                reviewBoundary.observe(projectId, "RENDER_PROMPT", compiledSpec);
                plan.setCompiledDialectPrompt(compiledSpec);
                plan.setRenderedMediaId(ingested.id());
                plan.setStatus("RENDERED_25D");
                plan.setUpdateTime(now);
                plan.setPlanVersion(plan.getPlanVersion() == null ? 1L : plan.getPlanVersion() + 1);
                plan.setPurpose(purpose.name());
                plan.setTargetVersion(shot.getVersion());
                plan.setShotTier(TIER_B);
                plan.setFallbackChainJson(json.write(List.of("PARALLAX_25D_FFMPEG")));
                plan.setReferenceBindingsJson(json.write(bindings));
                plan.setAttemptIndex(0);
                plan.setTournamentBranchCount(1);
                plan.setEstimatedComputeUnits(BigDecimal.valueOf(Math.max(1.0, round2(finalDur * 0.4))));
                plan.setFrozenQuoteJson(json.write(Map.of("duration", finalDur, "estimatedUnits", plan.getEstimatedComputeUnits())));
                plan.setRoutingDigest(ApprovalDependencyDigestService.routingDigest(json, plan));
                if (plan.getId() == null) {
                    planMapper.insert(plan);
                } else {
                    planMapper.updateById(plan);
                }
                return toPlanView(plan, 0.0);
            });

            return new Render25dResult(
                    savedPlan, ingested.id(), mediaRef, preset, finalDur, finalWidth, finalHeight, writeBack);
        } catch (IOException ex) {
            throw SupervisionException.invalid("B 级 2.5D 静帧微动渲染失败: " + ex.getMessage());
        } finally {
            for (Path temp : cleanup) {
                mediaHelper.deleteQuietly(temp);
            }
        }
    }

    public List<RoutingPlanView> listRoutingPlans(Long projectId, Long episodeId, String shotTier) {
        if (episodeId != null) {
            ownershipHelper.verifyOptionalEpisodeOwnership(projectId, episodeId);
        }
        var query = Wrappers.<ShotTierRoutingPlanEntity>lambdaQuery()
                .eq(ShotTierRoutingPlanEntity::getProjectId, projectId);
        if (episodeId != null) {
            query.eq(ShotTierRoutingPlanEntity::getEpisodeId, episodeId);
        }
        if (shotTier != null && !shotTier.isBlank() && !"ALL".equalsIgnoreCase(shotTier)) {
            query.eq(ShotTierRoutingPlanEntity::getShotTier, normalizeEnum(shotTier, VALID_TIERS, "算力等级"));
        }
        query.orderByDesc(ShotTierRoutingPlanEntity::getUpdateTime).orderByDesc(ShotTierRoutingPlanEntity::getId);
        return planMapper.selectList(query).stream().map(p -> toPlanView(p, 0.0)).toList();
    }

    public RoutingSummaryView getRoutingSummary(Long projectId) {
        List<RoutingPlanView> plans = listRoutingPlans(projectId, null, null);
        int sCount = 0;
        int aCount = 0;
        int bCount = 0;
        BigDecimal totalEst = BigDecimal.ZERO;
        for (RoutingPlanView p : plans) {
            if (TIER_S.equals(p.shotTier())) {
                sCount++;
            } else if (TIER_A.equals(p.shotTier())) {
                aCount++;
            } else {
                bCount++;
            }
            if (p.estimatedComputeUnits() != null) {
                totalEst = totalEst.add(p.estimatedComputeUnits());
            }
        }
        // 基线：全部按旗舰 H3 单镜估算 38.5 units（3.5s * 11 units/s）
        BigDecimal baseline = BigDecimal.valueOf(plans.size()).multiply(BigDecimal.valueOf(38.5));
        BigDecimal savings = baseline.subtract(totalEst).max(BigDecimal.ZERO);
        double savingsPct = baseline.compareTo(BigDecimal.ZERO) == 0
                ? 0.0
                : round2(savings.doubleValue() * 100.0 / baseline.doubleValue());
        return new RoutingSummaryView(
                projectId, plans.size(), sCount, aCount, bCount,
                scale2(totalEst), scale2(baseline), scale2(savings), savingsPct,
                listProfiles(projectId));
    }

    static BigDecimal calculateSmoothedWinRate(int priorAlpha, int priorBeta, int attempts, int firstPass) {
        double num = Math.max(1, priorAlpha) + Math.max(0, firstPass);
        double den = Math.max(1, priorAlpha) + Math.max(1, priorBeta) + Math.max(0, attempts);
        return BigDecimal.valueOf(num / den).setScale(4, RoundingMode.HALF_UP);
    }

    private ModelCapabilityProfileEntity recordProfileOutcomeForProject(Long projectId, String modelCode,
                                                                        String generationMode, boolean firstPass) {
        ModelCapabilityProfileEntity projectRow = profileMapper.selectByKeyForUpdate(
                projectId, modelCode, generationMode);
        LocalDateTime now = LocalDateTime.now();
        if (projectRow == null) {
            // 不直接修改 project_id=0 的平台全局行，避免跨项目胜率串扰；按需拷贝为项目定制画像行
            ModelCapabilityProfileEntity base = profileMapper.selectOne(
                    Wrappers.<ModelCapabilityProfileEntity>lambdaQuery()
                            .eq(ModelCapabilityProfileEntity::getProjectId, 0L)
                            .eq(ModelCapabilityProfileEntity::getModelCode, modelCode)
                            .eq(ModelCapabilityProfileEntity::getGenerationMode, generationMode)
                            .last("LIMIT 1"));
            int priorA = base == null ? 3 : safeInt(base.getPriorAlpha());
            int priorB = base == null ? 1 : safeInt(base.getPriorBeta());
            int attempts = 1;
            int passes = firstPass ? 1 : 0;
            ModelCapabilityProfileEntity cloned = ModelCapabilityProfileEntity.builder()
                    .projectId(projectId)
                    .modelCode(modelCode)
                    .generationMode(generationMode)
                    .dialectFamily(base == null ? "STRUCTURED_8SLOT_H3" : base.getDialectFamily())
                    .displayName(base == null ? modelCode : base.getDisplayName())
                    .supportedSecondsJson(base == null ? null : base.getSupportedSecondsJson())
                    .minDurationSec(base == null ? BigDecimal.valueOf(1.50) : base.getMinDurationSec())
                    .maxDurationSec(base == null ? BigDecimal.valueOf(6.00) : base.getMaxDurationSec())
                    .costUnitsPerSec(base == null ? AuthoritativePricingService.VIDEO_SECOND : base.getCostUnitsPerSec())
                    .priorAlpha(priorA)
                    .priorBeta(priorB)
                    .attemptCount(attempts)
                    .firstPassCount(passes)
                    .smoothedWinRate(calculateSmoothedWinRate(priorA, priorB, attempts, passes))
                    .fallbackModelCode(base == null ? null : base.getFallbackModelCode())
                    .enabled(base == null ? 1 : base.getEnabled())
                    .createTime(now)
                    .updateTime(now)
                    .build();
            if (transactionManager != null) {
                ModelCapabilityProfileEntity seed = ModelCapabilityProfileEntity.builder()
                        .projectId(projectId)
                        .modelCode(modelCode)
                        .generationMode(generationMode)
                        .dialectFamily(base == null ? "STRUCTURED_8SLOT_H3" : base.getDialectFamily())
                        .displayName(base == null ? modelCode : base.getDisplayName())
                    .supportedSecondsJson(base == null ? null : base.getSupportedSecondsJson())
                        .minDurationSec(base == null ? BigDecimal.valueOf(1.50) : base.getMinDurationSec())
                        .maxDurationSec(base == null ? BigDecimal.valueOf(6.00) : base.getMaxDurationSec())
                        .costUnitsPerSec(base == null ? AuthoritativePricingService.VIDEO_SECOND : base.getCostUnitsPerSec())
                        .priorAlpha(priorA)
                        .priorBeta(priorB)
                        .attemptCount(0)
                        .firstPassCount(0)
                        .smoothedWinRate(calculateSmoothedWinRate(priorA, priorB, 0, 0))
                        .fallbackModelCode(base == null ? null : base.getFallbackModelCode())
                        .enabled(base == null ? 1 : base.getEnabled())
                        .createTime(now)
                        .updateTime(now)
                        .build();
                executeInNewTransaction(() -> profileMapper.insertIgnoreIfAbsent(seed));
                projectRow = profileMapper.selectByKeyForUpdate(projectId, modelCode, generationMode);
                if (projectRow == null) {
                    throw SupervisionException.notFound("初始化项目模型画像失败: " + modelCode);
                }
            } else {
                try {
                    profileMapper.insert(cloned);
                    return cloned;
                } catch (DuplicateKeyException raced) {
                    projectRow = profileMapper.selectByKeyForUpdate(projectId, modelCode, generationMode);
                    if (projectRow == null) {
                        throw raced;
                    }
                }
            }
        }
        int attempts = safeInt(projectRow.getAttemptCount()) + 1;
        int passes = safeInt(projectRow.getFirstPassCount()) + (firstPass ? 1 : 0);
        projectRow.setAttemptCount(attempts);
        projectRow.setFirstPassCount(passes);
        projectRow.setSmoothedWinRate(calculateSmoothedWinRate(
                safeInt(projectRow.getPriorAlpha()), safeInt(projectRow.getPriorBeta()), attempts, passes));
        projectRow.setUpdateTime(now);
        profileMapper.updateById(projectRow);
        return projectRow;
    }

    private Integer executeInNewTransaction(Supplier<Integer> action) {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        template.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return template.execute(status -> action.get());
    }

    private List<ModelCapabilityProfileEntity> resolveEffectiveProfiles(Long projectId) {
        List<ModelCapabilityProfileEntity> defaults = profileMapper.selectList(
                Wrappers.<ModelCapabilityProfileEntity>lambdaQuery()
                        .eq(ModelCapabilityProfileEntity::getProjectId, 0L));
        List<ModelCapabilityProfileEntity> overrides = profileMapper.selectList(
                Wrappers.<ModelCapabilityProfileEntity>lambdaQuery()
                        .eq(ModelCapabilityProfileEntity::getProjectId, projectId));
        Map<String, ModelCapabilityProfileEntity> merged = new LinkedHashMap<>();
        if (defaults != null) {
            for (ModelCapabilityProfileEntity d : defaults) {
                merged.put(d.getModelCode() + "::" + d.getGenerationMode(), d);
            }
        }
        if (overrides != null) {
            for (ModelCapabilityProfileEntity o : overrides) {
                merged.put(o.getModelCode() + "::" + o.getGenerationMode(), o);
            }
        }
        return new ArrayList<>(merged.values());
    }

    private ModelCapabilityProfileEntity findBestProfileByCode(Long projectId, String modelCode) {
        return resolveEffectiveProfiles(projectId).stream()
                .filter(p -> p.getEnabled() != null && p.getEnabled() == 1)
                .filter(p -> modelCode.equalsIgnoreCase(p.getModelCode()))
                .max(Comparator.comparing(p -> p.getSmoothedWinRate() == null ? BigDecimal.ZERO : p.getSmoothedWinRate()))
                .orElse(null);
    }

    private ModelCapabilityProfileEntity selectOptimalProfile(List<ModelCapabilityProfileEntity> active,
                                                              String tier,
                                                              boolean hasDualAnchors,
                                                              int subjectCount,
                                                              boolean preferZeroGpu25d,
                                                              double recipeBonus) {
        return active.stream()
                .max(Comparator.comparingDouble(p -> scoreProfileForShot(
                        p, tier, hasDualAnchors, subjectCount, preferZeroGpu25d, recipeBonus)))
                .orElse(active.getFirst());
    }

    private double scoreProfileForShot(ModelCapabilityProfileEntity p, String tier,
                                       boolean hasDualAnchors, int subjectCount,
                                       boolean preferZeroGpu25d, double recipeBonus) {
        double winRate = p.getSmoothedWinRate() == null ? 0.5 : p.getSmoothedWinRate().doubleValue();
        double cost = p.getCostUnitsPerSec() == null ? AuthoritativePricingService.VIDEO_SECOND.doubleValue() : p.getCostUnitsPerSec().doubleValue();
        String mode = p.getGenerationMode();
        String code = p.getModelCode();

        if (TIER_S.equals(tier)) {
            double bonus = 0.0;
            if (hasDualAnchors && "FIRST_LAST_FRAME_FLF".equals(mode)) {
                bonus += 0.35;
            }
            if ("H3_FLAGSHIP".equals(code) || "FLF_BRIDGE_PRO".equals(code)) {
                bonus += 0.25;
            }
            if ("STATIC_25D_MOTION".equals(mode) || "H3_LITE".equals(code)) {
                bonus -= 0.40;
            }
            return winRate * 0.60 + bonus + recipeBonus * 0.15;
        }
        if (TIER_B.equals(tier)) {
            double bonus = 0.0;
            if (preferZeroGpu25d && "STATIC_25D_MOTION".equals(mode)) {
                bonus += 0.60;
            } else if ("STATIC_25D_MOTION".equals(mode)) {
                bonus += 0.40;
            } else if ("H3_LITE".equals(code)) {
                bonus += 0.30;
            } else {
                bonus -= 0.35;
            }
            return winRate * 0.25 + bonus - (cost * 0.03);
        }
        // A_CORE: 优先双锚点 FLF，其次多人同框 R2V，其余走高胜率性价比标准模型
        double bonus = 0.0;
        if (hasDualAnchors && "FIRST_LAST_FRAME_FLF".equals(mode)) {
            bonus += 0.38;
        } else if (subjectCount >= 2 && "MULTI_SUBJECT_R2V".equals(mode)) {
            bonus += 0.38;
        } else if ("H3_STANDARD".equals(code)) {
            bonus += 0.28;
        }
        if ("STATIC_25D_MOTION".equals(mode)) {
            bonus -= 0.45;
        }
        return winRate * 0.45 + bonus - (cost * 0.01) + recipeBonus * 0.10;
    }

    @Autowired
    private AuthoritativePricingService pricing;

    private void seal(ShotTierRoutingPlanEntity plan, StoryboardItem shot,
                      ModelCapabilityProfileEntity model, double seconds) {
        plan.setPlanVersion(plan.getPlanVersion() == null ? 1L : plan.getPlanVersion() + 1);
        plan.setPurpose(ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT.name());
        plan.setTargetVersion(shot.getVersion());
        var quote = new LinkedHashMap<String, Object>();
        var target = ShotFrames.of(seconds, 24);
        var supported = model.getSupportedSecondsJson() == null ? ShotFrames.defaults(model.getModelCode())
                : List.of(json.read(model.getSupportedSecondsJson(), Integer[].class));
        int purchased = "STATIC_25D_MOTION".equals(model.getGenerationMode())
                ? (int) Math.ceil(seconds) : target.purchase(supported);
        plan.setTargetFrames(target.frames());
        plan.setTargetFps(target.fps());
        plan.setPurchasedSeconds(purchased);
        quote.put("targetFrames", target.frames());
        quote.put("targetFps", target.fps());
        quote.put("purchasedSeconds", purchased);
        quote.put("duration", (double) target.frames() / target.fps());
        quote.put("unitPrice", model.getCostUnitsPerSec());
        quote.put("estimatedUnits", plan.getEstimatedComputeUnits());
        quote.put("branches", plan.getTournamentBranchCount());
        if ("ROUTED_FALLBACK".equals(plan.getStatus())) {
            // 切换供应商只允许重编方言，原参考包和约束仍须通过实发前的摘要检查。
            var prior = json.read(plan.getFrozenQuoteJson(), JsonNode.class);
            quote.put("compiledDigest", prior.required("compiledDigest").asText());
        } else {
            var compiled = executionCompiler.compile(plan.getProjectId(), shot.getId(), false);
            quote.put("compiledDigest", compiled.compiledDigest());
            var bound = json.object(json.read(plan.getReferenceBindingsJson(), JsonNode.class));
            bound.set("approvedMediaIds", json.object(Map.of("images", compiled.images())).get("images"));
            plan.setReferenceBindingsJson(json.write(bound));
        }
        var constraints = critiqueRules.instructions(plan.getProjectId(), shot.getId());
        if (!constraints.isEmpty()) {
            quote.put("critiqueDigest", json.hash(constraints));
            String prompt = plan.getCompiledDialectPrompt();
            var missing = constraints.stream().distinct().filter(rule -> !prompt.contains(rule)).toList();
            if (!missing.isEmpty() && !"STATIC_25D_MOTION".equals(model.getGenerationMode())) {
                plan.setCompiledDialectPrompt(prompt + "\n导演约束：" + String.join("\n", missing));
            }
        }
        reviewBoundary.observe(plan.getProjectId(), "RENDER_PROMPT", plan.getCompiledDialectPrompt());
        if (policy.hasVideoCatalog(plan.getProjectId())
                && !"STATIC_25D_MOTION".equals(model.getGenerationMode())) {
            var selected = policy.video(plan.getProjectId(), plan.getSelectedModelCode())
                    .orElseThrow(() -> SupervisionException.invalid("请重新核对路由授权"));
            BigDecimal base = model.getCostUnitsPerSec();
            BigDecimal quantity = BigDecimal.valueOf(purchased)
                    .multiply(BigDecimal.valueOf(Math.max(1, plan.getTournamentBranchCount())));
            var resolved = pricing.quote(selected, "VIDEO", "second", base, quantity);
            quote.put("baseUnitPrice", base);
            quote.put("unitPrice", resolved.effective());
            plan.setEstimatedComputeUnits(resolved.effective().multiply(quantity).setScale(2, RoundingMode.HALF_UP));
            quote.put("estimatedUnits", plan.getEstimatedComputeUnits());
            quote.put("modelId", selected.getId());
            quote.put("apiConfigId", selected.getApiConfigId());
        }
        plan.setFrozenQuoteJson(json.write(quote));
        plan.setRoutingDigest(ApprovalDependencyDigestService.routingDigest(json, plan));
    }

    public boolean enabled(ShotTierRoutingPlanEntity plan) {
        return resolveEffectiveProfiles(plan.getProjectId()).stream().anyMatch(p ->
                Integer.valueOf(1).equals(p.getEnabled()) && plan.getSelectedModelCode().equals(p.getModelCode())
                && plan.getSelectedGenerationMode().equals(p.getGenerationMode())
                && plan.getDialectFamily().equals(p.getDialectFamily()));
    }

    private List<String> buildFallbackChain(ModelCapabilityProfileEntity chosen,
                                            List<ModelCapabilityProfileEntity> active) {
        Map<String, ModelCapabilityProfileEntity> byCode = new LinkedHashMap<>();
        for (ModelCapabilityProfileEntity p : active) {
            byCode.putIfAbsent(p.getModelCode(), p);
        }
        Set<String> chain = new LinkedHashSet<>();
        chain.add(chosen.getModelCode());
        String next = chosen.getFallbackModelCode();
        while (next != null && !next.isBlank()) {
            String upper = next.trim().toUpperCase(Locale.ROOT);
            if (!chain.add(upper)) {
                break;
            }
            ModelCapabilityProfileEntity nextProfile = byCode.get(upper);
            next = nextProfile == null ? null : nextProfile.getFallbackModelCode();
        }
        return new ArrayList<>(chain);
    }

    private String resolveArchetype(String explicit, StoryboardItem shot, int seqIndex,
                                    boolean hasDialogue, int motionScore) {
        if (explicit != null && !explicit.isBlank()) {
            return normalizeEnum(explicit, VALID_ARCHETYPES, "镜头原型");
        }
        if (seqIndex <= 2) {
            return "OPENING_HOOK";
        }
        String text = ((shot == null ? "" : nullSafe(shot.getContent())) + " "
                + (shot == null ? "" : nullSafe(shot.getShotType()))).toLowerCase(Locale.ROOT);
        if (containsAny(text, "空镜", "风景", "外景", "远景", "全景建立", "establishing", "ambient")) {
            return "AMBIENT_ESTABLISHING";
        }
        if (containsAny(text, "物件", "道具", "特写", "桌面", "信封", "手机", "钥匙", "prop", "cutaway")) {
            return hasDialogue ? "DIALOGUE_ACTING" : "PROP_CUTAWAY";
        }
        if (motionScore >= 75 || containsAny(text, "打斗", "爆炸", "追逐", "奔跑", "跃起", "冲突", "高潮", "action")) {
            return "CLIMAX_ACTION";
        }
        if (hasDialogue && containsAny(text, "过肩", "反打", "ots", "reverse")) {
            return "OTS_REVERSE";
        }
        if (hasDialogue) {
            return "DIALOGUE_ACTING";
        }
        return motionScore <= 30 ? "AMBIENT_ESTABLISHING" : "DIALOGUE_ACTING";
    }

    private String resolveTier(String explicit, String archetype, int seqIndex,
                               boolean hasDialogue, int motionScore) {
        if (explicit != null && !explicit.isBlank()) {
            return normalizeEnum(explicit, VALID_TIERS, "算力等级");
        }
        if ("OPENING_HOOK".equals(archetype) || "CLIMAX_ACTION".equals(archetype)
                || seqIndex <= 2 || motionScore >= 78) {
            return TIER_S;
        }
        if (("AMBIENT_ESTABLISHING".equals(archetype) || "PROP_CUTAWAY".equals(archetype)) && !hasDialogue) {
            return TIER_B;
        }
        return TIER_A;
    }

    private double lookupRecipeWinRateBonus(Long projectId, String archetype, double durationSec) {
        if (recipeFlywheelService == null) {
            return 0.0;
        }
        try {
            var recs = recipeFlywheelService.recommendRecipes(
                    projectId,
                    new ShotRecipeFlywheelService.RecommendRecipeRequest(
                            null, archetype, null, null, BigDecimal.valueOf(durationSec), true, 3));
            if (recs == null || recs.isEmpty()) {
                return 0.0;
            }
            return recs.getFirst().winRateScore().doubleValue();
        } catch (RuntimeException ignored) {
            return 0.0;
        }
    }

    private int estimateSubjectCount(StoryboardItem shot, List<String> subjectMediaIds) {
        if (subjectMediaIds != null && !subjectMediaIds.isEmpty()) {
            return subjectMediaIds.size();
        }
        if (shot == null || shot.getCharacterIds() == null || shot.getCharacterIds().isBlank()) {
            return 1;
        }
        try {
            List<Long> ids = json.read(shot.getCharacterIds(), LONG_LIST);
            return ids == null || ids.isEmpty() ? 1 : ids.size();
        } catch (RuntimeException ignored) {
            return 1;
        }
    }

    private int estimateMotionIntensity(StoryboardItem shot) {
        if (shot == null) {
            return 50;
        }
        String text = (nullSafe(shot.getContent()) + " " + nullSafe(shot.getCameraMovement())).toLowerCase(Locale.ROOT);
        if (containsAny(text, "爆炸", "追逐", "打斗", "挥剑", "飞跃", "疾跑", "爆发", "碰撞")) {
            return 88;
        }
        if (containsAny(text, "空镜", "静止", "固定", "特写静物", "桌面", "远景全景")) {
            return 20;
        }
        return 52;
    }

    private BigDecimal calculateEstimatedUnits(ModelCapabilityProfileEntity profile,
                                               double durationSec, int branchCount) {
        double perSec = profile.getCostUnitsPerSec() == null ? AuthoritativePricingService.VIDEO_SECOND.doubleValue() : profile.getCostUnitsPerSec().doubleValue();
        if ("STATIC_25D_MOTION".equals(profile.getGenerationMode())) {
            return BigDecimal.valueOf(Math.max(1.0, round2(perSec * durationSec))).setScale(2, RoundingMode.HALF_UP);
        }
        double total = Math.max(1.0, perSec * durationSec * Math.max(1, branchCount));
        return BigDecimal.valueOf(round2(total)).setScale(2, RoundingMode.HALF_UP);
    }

    private String buildParallaxFilter(String preset, double durationSec, int width, int height, int fps) {
        int frames = ShotFrames.of(durationSec, fps).frames();
        String ease = "(0.5-0.5*cos(PI*on/" + Math.max(1, frames - 1) + "))";
        String travel = "SLOW_PULL_OUT".equals(preset) ? "(1-" + ease + ")" : ease;
        String center = switch (preset) {
            case "PAN_LEFT_TO_RIGHT" -> ease;
            case "PAN_RIGHT_TO_LEFT" -> "(1-" + ease + ")";
            default -> "0.5";
        };
        String path = "':d=" + frames + ":x='(iw-iw/zoom)*" + center
                + "':y='(ih-ih/zoom)/2':s=" + width + "x" + height + ":fps=" + fps;
        // 中央主体与背景按不同速度推拉，椭圆羽化遮罩让边缘自然过渡。
        return "scale=iw*2:ih*2,split[bg][fg];[bg]zoompan=z='1.02+0.055*" + travel + path
                + "[back];[fg]zoompan=z='1.02+0.105*" + travel + path + "[front];"
                + "[back][front]blend=all_expr='A+(B-A)*clip(2-8*pow(X/W-0.5,2)-5*pow(Y/H-0.5,2),0,1)',"
                + "eq=brightness='0.012*sin(2*PI*t/3)':eval=frame,vignette=angle=PI/5,format=yuv420p";
    }

    private String normalizeMotionPresetStrict(String raw) {
        String candidate = (raw == null || raw.isBlank()) ? "SLOW_PUSH_IN" : raw.trim().toUpperCase(Locale.ROOT);
        if (!MOTION_PRESETS.contains(candidate)) {
            throw SupervisionException.invalid("不支持的 2.5D 运镜预设: " + raw
                    + "（仅支持白名单 SLOW_PUSH_IN / SLOW_PULL_OUT / PAN_LEFT_TO_RIGHT / PAN_RIGHT_TO_LEFT）");
        }
        return candidate;
    }

    private String normalizeMotionPreset(String raw) {
        if (raw == null || raw.isBlank()) {
            return "SLOW_PUSH_IN";
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (MOTION_PRESETS.contains(upper)) {
            return upper;
        }
        if (upper.contains("PULL") || upper.contains("OUT") || raw.contains("拉")) {
            return "SLOW_PULL_OUT";
        }
        if (upper.contains("RIGHT_TO_LEFT") || raw.contains("左摇")) {
            return "PAN_RIGHT_TO_LEFT";
        }
        if (upper.contains("LEFT_TO_RIGHT") || raw.contains("右摇") || upper.contains("PAN")) {
            return "PAN_LEFT_TO_RIGHT";
        }
        return "SLOW_PUSH_IN";
    }

    private BufferedImage scaleToCanvas(BufferedImage src, int width, int height) {
        BufferedImage canvas = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = canvas.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setColor(new Color(14, 16, 22));
            g.fillRect(0, 0, width, height);
            double scale = Math.max((double) width / src.getWidth(), (double) height / src.getHeight());
            int drawW = Math.max(1, (int) Math.round(src.getWidth() * scale));
            int drawH = Math.max(1, (int) Math.round(src.getHeight() * scale));
            int dx = (width - drawW) / 2;
            int dy = (height - drawH) / 2;
            g.drawImage(src, dx, dy, drawW, drawH, null);
        } finally {
            g.dispose();
        }
        return canvas;
    }

    private Map<String, Object> buildReferenceBindings(String firstFrameId, String lastFrameId,
                                                       String sceneMediaId, List<String> subjectMediaIds) {
        Map<String, Object> map = new LinkedHashMap<>();
        if (firstFrameId != null) {
            map.put("firstFrameMediaId", firstFrameId);
        }
        if (lastFrameId != null) {
            map.put("lastFrameMediaId", lastFrameId);
        }
        if (sceneMediaId != null) {
            map.put("sceneMediaId", sceneMediaId);
        }
        if (subjectMediaIds != null && !subjectMediaIds.isEmpty()) {
            List<String> cleaned = new ArrayList<>();
            for (String id : subjectMediaIds) {
                if (id != null && !id.isBlank()) {
                    cleaned.add(MediaReference.managed(id.trim()) ? MediaReference.id(id.trim()) : id.trim());
                }
            }
            map.put("subjectMediaIds", cleaned);
        }
        return map;
    }

    private PromptShotSpecEntity findPromptShotSpec(Long projectId, Long shotId) {
        if (promptSpecMapper == null || shotId == null) {
            return null;
        }
        return promptSpecMapper.selectOne(Wrappers.<PromptShotSpecEntity>lambdaQuery()
                .eq(PromptShotSpecEntity::getProjectId, projectId)
                .eq(PromptShotSpecEntity::getShotId, shotId)
                .last("LIMIT 1"));
    }

    private String resolveSlot(String key, Map<String, String> overrides, String fromSpec, String fallback) {
        if (overrides != null) {
            String ov = overrides.get(key);
            if (ov != null && !ov.isBlank()) {
                return ov.trim();
            }
        }
        if (fromSpec != null && !fromSpec.isBlank()) {
            return fromSpec.trim();
        }
        return fallback == null || fallback.isBlank() ? "" : fallback.trim();
    }

    private String extractManagedId(String... urls) {
        for (String u : urls) {
            if (u != null && MediaReference.managed(u.trim())) {
                return MediaReference.id(u.trim());
            }
        }
        return null;
    }

    private String normalizeEnum(String raw, Set<String> allowed, String label) {
        if (raw == null || raw.isBlank()) {
            throw SupervisionException.invalid(label + " 不能为空");
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (!allowed.contains(upper)) {
            throw SupervisionException.invalid("不支持的" + label + ": " + raw);
        }
        return upper;
    }

    private String requireCode(String raw, String label) {
        if (raw == null || raw.isBlank()) {
            throw SupervisionException.invalid(label + " 不能为空");
        }
        return raw.trim().toUpperCase(Locale.ROOT);
    }

    private boolean containsAny(String text, String... keywords) {
        for (String kw : keywords) {
            if (text.contains(kw)) {
                return true;
            }
        }
        return false;
    }

    private String readString(Map<String, Object> map, String key, String defaultValue) {
        if (map == null || map.get(key) == null) {
            return defaultValue;
        }
        String s = String.valueOf(map.get(key)).trim();
        return s.isEmpty() ? defaultValue : s;
    }

    private List<String> readStringList(Map<String, Object> map, String key) {
        if (map == null || !(map.get(key) instanceof List<?> rawList)) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        for (Object o : rawList) {
            if (o != null && !String.valueOf(o).isBlank()) {
                result.add(String.valueOf(o).trim());
            }
        }
        return result;
    }

    private List<String> parseStringList(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<String> parsed = json.read(raw, STRING_LIST);
        return parsed == null ? List.of() : parsed;
    }

    private Map<String, Object> parseMap(String raw) {
        if (raw == null || raw.isBlank()) {
            return Map.of();
        }
        Map<String, Object> parsed = json.read(raw, MAP_TYPE);
        return parsed == null ? Map.of() : parsed;
    }

    private <T> T runInTransaction(Supplier<T> action) {
        if (transactionManager == null) {
            return action.get();
        }
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        return template.execute(status -> action.get());
    }

    private ModelProfileView toProfileView(ModelCapabilityProfileEntity e) {
        return new ModelProfileView(
                e.getId(),
                e.getProjectId(),
                Long.valueOf(0L).equals(e.getProjectId()),
                e.getModelCode(),
                e.getGenerationMode(),
                e.getDialectFamily(),
                e.getDisplayName(),
                e.getMinDurationSec(),
                e.getMaxDurationSec(),
                e.getCostUnitsPerSec(),
                safeInt(e.getPriorAlpha()),
                safeInt(e.getPriorBeta()),
                safeInt(e.getAttemptCount()),
                safeInt(e.getFirstPassCount()),
                e.getSmoothedWinRate() == null ? BigDecimal.ZERO : e.getSmoothedWinRate(),
                e.getFallbackModelCode(),
                e.getEnabled() != null && e.getEnabled() == 1,
                e.getSupportedSecondsJson() == null ? ShotFrames.defaults(e.getModelCode())
                        : List.of(json.read(e.getSupportedSecondsJson(), Integer[].class)),
                e.getUpdateTime());
    }

    private RoutingPlanView toPlanView(ShotTierRoutingPlanEntity e, double recipeBonus) {
        return new RoutingPlanView(
                e.getId(),
                e.getProjectId(),
                e.getEpisodeId(),
                e.getShotId(),
                e.getShotTier(),
                e.getShotArchetype(),
                e.getSelectedModelCode(),
                e.getSelectedGenerationMode(),
                e.getDialectFamily(),
                safeInt(e.getTournamentBranchCount()),
                e.getBudgetPoolTarget(),
                e.getEstimatedComputeUnits(),
                e.getCompiledDialectPrompt(),
                parseMap(e.getReferenceBindingsJson()),
                parseStringList(e.getFallbackChainJson()),
                safeInt(e.getAttemptIndex()),
                e.getLastFailureCode(),
                e.getRenderedMediaId(),
                e.getStatus(),
                round2(recipeBonus),
                e.getPlanVersion(), e.getPurpose(), parseMap(e.getFrozenQuoteJson()),
                e.getUpdateTime());
    }

    private int safeInt(Integer v) {
        return v == null ? 0 : v;
    }

    private String nullSafe(String s) {
        return s == null ? "" : s;
    }

    private String trimToNull(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        return s.trim();
    }

    private BigDecimal scale2(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    private BigDecimal scale3(BigDecimal v) {
        return v.setScale(3, RoundingMode.HALF_UP);
    }

    private double round2(double val) {
        return Math.round(val * 100.0) / 100.0;
    }
}

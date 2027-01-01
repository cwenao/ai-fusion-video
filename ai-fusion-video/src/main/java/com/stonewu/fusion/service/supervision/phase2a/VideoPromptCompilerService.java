package com.stonewu.fusion.service.supervision.phase2a;

import com.stonewu.fusion.service.supervision.HealthReviewBoundary;
import com.stonewu.fusion.service.supervision.StoryboardMutationGateway;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.phase2a.PromptShotSpecEntity;
import com.stonewu.fusion.entity.supervision.phase2a.ShotPlanContinuityLinkEntity;
import com.stonewu.fusion.entity.supervision.phase2a.VoiceDialogueAudioEntity;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.PromptShotSpecMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.ShotPlanContinuityLinkMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.VoiceDialogueAudioMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.AestheticMemoryService;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.SupervisionRequestContext;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.TargetLeaseService;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bOwnershipValidator;
import com.stonewu.fusion.service.supervision.phase2b.ShotRecipeFlywheelService;
import com.stonewu.fusion.service.supervision.phase3a.PerformanceSoundscapeMasteringService;
import com.stonewu.fusion.service.supervision.phase3a.SpatialStageBlockingService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import com.stonewu.fusion.service.supervision.CritiqueRulePromotionService;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 模块 2A-1：8 维结构化分镜视频提示词编译器与 0–100 完整度确定性门禁。
 */
@Service
public class VideoPromptCompilerService {
    @Autowired
    private HealthReviewBoundary health;

    @Autowired
    private CritiqueRulePromotionService critiqueRules;
    @Autowired
    private StoryboardMutationGateway gateway;

    public static final int DEFAULT_PASS_THRESHOLD = 85;
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };
    private static final TypeReference<List<GateIssue>> ISSUE_LIST = new TypeReference<>() {
    };
    private static final Pattern VISUAL_ANCHOR_HINT = Pattern.compile(
            "(穿|身着|发型|长发|短发|伤痕|疤|外套|风衣|校服|铠甲|黑发|白衣|红衣|眼镜|面具|media://|变体|定妆|jacket|coat|hair|scar|dress|armor|uniform)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern NEGATIVE_GUARD_HINT = Pattern.compile(
            "(禁止|避免|不要|无多指|防变形|防崩坏|不变形|不闪烁|no extra|no deform|avoid|negative|flicker|anatomy)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern FRAMING_HINT = Pattern.compile(
            "(ECU|CU|MCU|MS|MLS|WS|EWS|特写|近景|中景|全景|远景|平视|俯拍|仰拍|过肩|轴线|左侧|右侧)",
            Pattern.CASE_INSENSITIVE);

    private final PromptShotSpecMapper specMapper;
    private final ShotPlanContinuityLinkMapper linkMapper;
    private final VoiceDialogueAudioMapper dialogueAudioMapper;
    private final StoryboardItemMapper storyboardItemMapper;
    private final SeriesBibleService bibleService;
    private final StoryboardPacingPlannerService pacingPlanner;
    private final AestheticMemoryService aestheticMemoryService;
    private final Phase2aManagedMediaHelper mediaHelper;
    private final TargetGovernanceService governanceService;
    private final TargetLeaseService leaseService;
    private final ShotRecipeFlywheelService recipeFlywheelService;
    private final Phase2bOwnershipValidator ownershipValidator;
    private final ObjectProvider<SpatialStageBlockingService> stageBlockingServiceProvider;
    private final ObjectProvider<PerformanceSoundscapeMasteringService> soundscapeServiceProvider;
    private final CanvasJson json;

    @Autowired
    public VideoPromptCompilerService(
            PromptShotSpecMapper specMapper,
            ShotPlanContinuityLinkMapper linkMapper,
            VoiceDialogueAudioMapper dialogueAudioMapper,
            ObjectProvider<StoryboardItemMapper> storyboardItemMapperProvider,
            SeriesBibleService bibleService,
            StoryboardPacingPlannerService pacingPlanner,
            AestheticMemoryService aestheticMemoryService,
            Phase2aManagedMediaHelper mediaHelper,
            TargetGovernanceService governanceService,
            TargetLeaseService leaseService,
            ObjectProvider<ShotRecipeFlywheelService> recipeFlywheelProvider,
            ObjectProvider<Phase2bOwnershipValidator> ownershipValidatorProvider,
            ObjectProvider<SpatialStageBlockingService> stageBlockingServiceProvider,
            ObjectProvider<PerformanceSoundscapeMasteringService> soundscapeServiceProvider,
            CanvasJson json) {
        this.specMapper = specMapper;
        this.linkMapper = linkMapper;
        this.dialogueAudioMapper = dialogueAudioMapper;
        this.storyboardItemMapper = storyboardItemMapperProvider == null
                ? null : storyboardItemMapperProvider.getIfAvailable();
        this.bibleService = bibleService;
        this.pacingPlanner = pacingPlanner;
        this.aestheticMemoryService = aestheticMemoryService;
        this.mediaHelper = mediaHelper;
        this.governanceService = governanceService;
        this.leaseService = leaseService;
        this.recipeFlywheelService = recipeFlywheelProvider == null ? null : recipeFlywheelProvider.getIfAvailable();
        this.ownershipValidator = ownershipValidatorProvider == null ? null : ownershipValidatorProvider.getIfAvailable();
        this.stageBlockingServiceProvider = stageBlockingServiceProvider;
        this.soundscapeServiceProvider = soundscapeServiceProvider;
        this.json = json;
    }

    public VideoPromptCompilerService(
            PromptShotSpecMapper specMapper,
            ShotPlanContinuityLinkMapper linkMapper,
            VoiceDialogueAudioMapper dialogueAudioMapper,
            ObjectProvider<StoryboardItemMapper> storyboardItemMapperProvider,
            SeriesBibleService bibleService,
            StoryboardPacingPlannerService pacingPlanner,
            AestheticMemoryService aestheticMemoryService,
            Phase2aManagedMediaHelper mediaHelper,
            TargetGovernanceService governanceService,
            TargetLeaseService leaseService,
            ObjectProvider<ShotRecipeFlywheelService> recipeFlywheelProvider,
            ObjectProvider<Phase2bOwnershipValidator> ownershipValidatorProvider,
            CanvasJson json) {
        this(specMapper, linkMapper, dialogueAudioMapper, storyboardItemMapperProvider,
                bibleService, pacingPlanner, aestheticMemoryService, mediaHelper,
                governanceService, leaseService, recipeFlywheelProvider, ownershipValidatorProvider,
                null, null, json);
    }

    public VideoPromptCompilerService(
            PromptShotSpecMapper specMapper,
            ShotPlanContinuityLinkMapper linkMapper,
            VoiceDialogueAudioMapper dialogueAudioMapper,
            ObjectProvider<StoryboardItemMapper> storyboardItemMapperProvider,
            SeriesBibleService bibleService,
            StoryboardPacingPlannerService pacingPlanner,
            AestheticMemoryService aestheticMemoryService,
            Phase2aManagedMediaHelper mediaHelper,
            TargetGovernanceService governanceService,
            TargetLeaseService leaseService,
            CanvasJson json) {
        this(specMapper, linkMapper, dialogueAudioMapper, storyboardItemMapperProvider,
                bibleService, pacingPlanner, aestheticMemoryService, mediaHelper,
                governanceService, leaseService, null, null, json);
    }

    public record VideoPromptSlots(
            String subjectVariantAnchors,
            String sceneLightingAnchor,
            String framingAndAxis,
            String cameraMovement,
            String initialFrameState,
            String atomicActionArc,
            String endFrameHandoffState,
            String styleAndNegativeGuards) {
    }

    public record VideoPromptCompileRequest(
            Long episodeId,
            Long sceneId,
            Long shotId,
            String modelProfile,
            Double targetDurationSec,
            VideoPromptSlots slots,
            List<String> extraReferenceMediaIds,
            Boolean autoInheritBibleAndContinuity,
            Boolean syncToStoryboard,
            Integer expectedVersion,
            String holderId,
            String overrideToken,
            Long recipeId) {
        public VideoPromptCompileRequest(
                Long episodeId,
                Long sceneId,
                Long shotId,
                String modelProfile,
                Double targetDurationSec,
                VideoPromptSlots slots,
                List<String> extraReferenceMediaIds,
                Boolean autoInheritBibleAndContinuity,
                Boolean syncToStoryboard,
                Integer expectedVersion,
                String holderId,
                String overrideToken) {
            this(episodeId, sceneId, shotId, modelProfile, targetDurationSec, slots, extraReferenceMediaIds,
                    autoInheritBibleAndContinuity, syncToStoryboard, expectedVersion, holderId, overrideToken, null);
        }
    }

    public record RecipeGuidance(
            Long recipeId,
            String recipeTitle,
            String recommendedContinuityMode,
            BigDecimal optimalDurationMinSec,
            BigDecimal optimalDurationMaxSec,
            boolean withinOptimalDurationWindow,
            List<String> injectedNegativeGuards,
            String durationAdvisory) {
    }

    public record CompletenessGateRequest(
            Long shotId,
            Long sceneId,
            String modelProfile,
            Double targetDurationSec,
            VideoPromptSlots slots,
            String rawPromptText,
            Integer minPassScore) {
    }

    public record GateIssue(
            String code,
            String slotName,
            String severity,
            String message,
            String repairPrescription) {
    }

    public record CompletenessGateReport(
            Long projectId,
            Long shotId,
            int completenessScore,
            int passThreshold,
            boolean passed,
            Map<String, Integer> slotScores,
            List<String> missingSlots,
            List<String> shortSlots,
            List<GateIssue> issues,
            List<String> repairPrescriptions) {
    }

    public record PromptShotSpecView(
            Long id,
            Long projectId,
            Long episodeId,
            Long sceneId,
            Long shotId,
            String modelProfile,
            double targetDurationSec,
            VideoPromptSlots slots,
            List<String> referenceMediaIds,
            String compiledPrompt,
            int compiledVersion,
            String slotSnapshotHash,
            int completenessScore,
            boolean gatePassed,
            List<GateIssue> gateIssues,
            int version,
            LocalDateTime updateTime,
            RecipeGuidance recipeGuidance) {
    }

    /**
     * 将 8 维槽位 + 剧集圣经变体 + 场次 SceneRig + 上镜尾帧接力链 + 审美记忆禁忌确定性编译为 H3 视频提示词。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public PromptShotSpecView compilePrompt(Long projectId, VideoPromptCompileRequest req,
                                            Long actorId, boolean humanAction) {
        if (req == null || req.shotId() == null || req.shotId() <= 0) {
            throw SupervisionException.invalid("shotId 必须为正整数");
        }
        if (ownershipValidator != null) {
            ownershipValidator.verifyOptionalShotOwnership(projectId, req.shotId());
            ownershipValidator.verifyOptionalSceneOwnership(projectId, req.sceneId());
            ownershipValidator.verifyOptionalEpisodeOwnership(projectId, req.episodeId());
        }
        String effectiveHolder = req.holderId() != null
                ? req.holderId() : SupervisionRequestContext.current().holderId();
        String effectiveOverride = req.overrideToken() != null
                ? req.overrideToken() : SupervisionRequestContext.current().overrideToken();

        if (Boolean.TRUE.equals(req.syncToStoryboard())) {
            gateway.lockContent(projectId, req.shotId());
        }
        leaseService.requireWriteAllowed(projectId, TargetKinds.SHOT, req.shotId(), effectiveHolder);
        governanceService.requireWritable(
                projectId, TargetKinds.SHOT, req.shotId(), true, true, effectiveOverride, humanAction);

        StoryboardItem shot = ownershipValidator != null
                ? ownershipValidator.findOwnedShot(projectId, req.shotId())
                : (storyboardItemMapper == null ? null : storyboardItemMapper.selectById(req.shotId()));
        Long resolvedSceneId = req.sceneId() != null ? req.sceneId()
                : (shot == null ? null : shot.getStoryboardSceneId());
        Long resolvedEpisodeId = req.episodeId() != null ? req.episodeId()
                : (shot == null ? null : shot.getStoryboardEpisodeId());

        String profileCode = (req.modelProfile() == null || req.modelProfile().isBlank())
                ? "H3_DEFAULT" : req.modelProfile().trim().toUpperCase();
        double durationSec = req.targetDurationSec() != null
                ? req.targetDurationSec()
                : (shot != null && shot.getDuration() != null ? shot.getDuration().doubleValue() : 3.5);

        boolean autoInherit = req.autoInheritBibleAndContinuity() == null || req.autoInheritBibleAndContinuity();
        Set<String> refMediaIds = new LinkedHashSet<>();
        if (req.extraReferenceMediaIds() != null && !req.extraReferenceMediaIds().isEmpty()) {
            refMediaIds.addAll(mediaHelper.verifyProjectMediaList(projectId, req.extraReferenceMediaIds()));
        }

        VideoPromptSlots inputSlots = req.slots() == null
                ? new VideoPromptSlots(null, null, null, null, null, null, null, null)
                : req.slots();

        String s1Subject = safeTrim(inputSlots.subjectVariantAnchors());
        String s2SceneLight = safeTrim(inputSlots.sceneLightingAnchor());
        String s3Framing = safeTrim(inputSlots.framingAndAxis());
        String s4Camera = safeTrim(inputSlots.cameraMovement());
        String s5Initial = safeTrim(inputSlots.initialFrameState());
        String s6Action = safeTrim(inputSlots.atomicActionArc());
        String s7End = safeTrim(inputSlots.endFrameHandoffState());
        String s8StyleNeg = safeTrim(inputSlots.styleAndNegativeGuards());

        if (autoInherit) {
            SeriesBibleService.ContextPackView pack = bibleService.getContextPack(
                    projectId, resolvedEpisodeId, resolvedSceneId, req.shotId(), null);

            // 槽位 1 自动补齐角色变体与定妆参考图
            if (!pack.activeCharacterVariants().isEmpty()) {
                StringBuilder varAnchor = new StringBuilder();
                for (var variant : pack.activeCharacterVariants()) {
                    if (variant.referenceMediaIds() != null) {
                        refMediaIds.addAll(variant.referenceMediaIds());
                    }
                    if (!varAnchor.isEmpty()) {
                        varAnchor.append("；");
                    }
                    String charName = variant.characterName() != null
                            ? variant.characterName() : "角色#" + variant.characterAssetId();
                    varAnchor.append(charName).append("[").append(variant.variantCode()).append("]：")
                            .append(variant.appearanceTraits());
                    if (variant.costumeDamageTraits() != null && !variant.costumeDamageTraits().isBlank()) {
                        varAnchor.append("，服装伤损：").append(variant.costumeDamageTraits());
                    }
                }
                if (s1Subject.isBlank()) {
                    s1Subject = varAnchor.toString();
                } else if (!VISUAL_ANCHOR_HINT.matcher(s1Subject).find()) {
                    s1Subject = s1Subject + "（圣经变体锚点：" + varAnchor + "）";
                }
            }

            // 槽位 2 & 3 自动继承 SceneRig 主光源/色温/180°轴线与场次基准图
            if (pack.sceneRig() != null) {
                var rig = pack.sceneRig();
                if (rig.establishingMasterMediaId() != null && !rig.establishingMasterMediaId().isBlank()) {
                    refMediaIds.add(rig.establishingMasterMediaId());
                }
                String rigLight = "主光源：" + rig.lightingDirection() + "；色温氛围：" + rig.colorTempTag()
                        + (rig.timeWeatherTag() == null ? "" : "；时段天气：" + rig.timeWeatherTag());
                if (s2SceneLight.isBlank()) {
                    s2SceneLight = rigLight;
                } else if (!s2SceneLight.contains(rig.lightingDirection())) {
                    s2SceneLight = s2SceneLight + "（" + rigLight + "）";
                }
                if (s3Framing.isBlank()) {
                    s3Framing = "景别：" + (shot != null && shot.getShotType() != null ? shot.getShotType() : "MCU")
                            + "；轴线站位：" + rig.axis180Rule();
                } else if (!s3Framing.contains("轴线") && !s3Framing.toLowerCase().contains("axis")) {
                    s3Framing = s3Framing + "；轴线约束：" + rig.axis180Rule();
                }
            }

            // 槽位 5 若属 TAIL_TO_HEAD_FRAME 接力链，自动继承上镜结束帧状态与尾帧媒体 ID
            if (pack.neighborHandoff() != null
                    && StoryboardPacingPlannerService.MODE_TAIL_TO_HEAD.equals(pack.neighborHandoff().incomingLinkMode())) {
                var handoff = pack.neighborHandoff();
                if (handoff.tailFrameMediaId() != null && !handoff.tailFrameMediaId().isBlank()) {
                    List<String> reordered = new ArrayList<>();
                    reordered.add(handoff.tailFrameMediaId());
                    reordered.addAll(refMediaIds);
                    refMediaIds.clear();
                    refMediaIds.addAll(reordered);
                }
                if (handoff.previousEndFrameState() != null && !handoff.previousEndFrameState().isBlank()) {
                    if (s5Initial.isBlank()) {
                        s5Initial = "承接上一镜结束帧定格：" + handoff.previousEndFrameState();
                    } else if (!s5Initial.contains("承接上一镜")) {
                        s5Initial = "承接上一镜尾帧[" + handoff.previousEndFrameState() + "]；" + s5Initial;
                    }
                }
            }

            // 槽位 8 自动注入第一轮审美负面禁忌与防崩坏约束
            AestheticMemoryService.AestheticContext aesthetic = aestheticMemoryService.getProjectContext(projectId);
            StringBuilder negBuilder = new StringBuilder();
            if (!s8StyleNeg.isBlank()) {
                negBuilder.append(s8StyleNeg);
            }
            if (!aesthetic.avoidanceRules().isEmpty()) {
                if (!negBuilder.isEmpty()) {
                    negBuilder.append("；");
                }
                negBuilder.append("审美禁忌规避：");
                int added = 0;
                for (var rule : aesthetic.avoidanceRules()) {
                    if (added > 0) {
                        negBuilder.append("、");
                    }
                    negBuilder.append(rule.getTitle());
                    added++;
                    if (added >= 4) {
                        break;
                    }
                }
            }
            if (!NEGATIVE_GUARD_HINT.matcher(negBuilder.toString()).find()) {
                if (!negBuilder.isEmpty()) {
                    negBuilder.append("；");
                }
                negBuilder.append("负向约束：禁止多肢体多手指、禁止面部漂移与服装跳变、禁止画面闪烁变形");
            }
            s8StyleNeg = negBuilder.toString();

            // 跨阶段闭环 E：融合 Phase 3A 2.5D 舞台走位几何投影、首尾双关键帧媒体锚点与口型防腹语护栏
            SpatialStageBlockingService blockingService = stageBlockingServiceProvider == null
                    ? null : stageBlockingServiceProvider.getIfAvailable();
            if (blockingService != null) {
                var detail = blockingService.getBlockingDetail(projectId, req.shotId());
                if (detail != null && detail.plan() != null && detail.plan().projection() != null) {
                    var proj = detail.plan().projection();
                    if (proj.compiledFramingAxisClause() != null && !proj.compiledFramingAxisClause().isBlank()
                            && !s3Framing.contains(proj.compiledFramingAxisClause())) {
                        s3Framing = s3Framing.isBlank()
                                ? proj.compiledFramingAxisClause()
                                : s3Framing + "；" + proj.compiledFramingAxisClause();
                    }
                    if (proj.compiledInitialStateClause() != null && !proj.compiledInitialStateClause().isBlank()
                            && !s5Initial.contains(proj.compiledInitialStateClause())) {
                        s5Initial = s5Initial.isBlank()
                                ? proj.compiledInitialStateClause()
                                : s5Initial + "；" + proj.compiledInitialStateClause();
                    }
                    if (proj.compiledEndStateClause() != null && !proj.compiledEndStateClause().isBlank()
                            && !s7End.contains(proj.compiledEndStateClause())) {
                        s7End = s7End.isBlank()
                                ? proj.compiledEndStateClause()
                                : s7End + "；" + proj.compiledEndStateClause();
                    }
                    if (proj.handednessGuardClause() != null && !proj.handednessGuardClause().isBlank()
                            && !s8StyleNeg.contains(proj.handednessGuardClause())) {
                        s8StyleNeg = s8StyleNeg.isBlank()
                                ? proj.handednessGuardClause()
                                : s8StyleNeg + "；" + proj.handednessGuardClause();
                    }
                }
                if (detail != null && detail.anchorPair() != null) {
                    var anchor = detail.anchorPair();
                    List<String> prioritized = new ArrayList<>();
                    if (anchor.firstKeyframeMediaId() != null && !anchor.firstKeyframeMediaId().isBlank()) {
                        prioritized.add(anchor.firstKeyframeMediaId());
                    }
                    if (anchor.lastKeyframeMediaId() != null && !anchor.lastKeyframeMediaId().isBlank()) {
                        prioritized.add(anchor.lastKeyframeMediaId());
                    }
                    if (anchor.stageGuideMediaId() != null && !anchor.stageGuideMediaId().isBlank()) {
                        prioritized.add(anchor.stageGuideMediaId());
                    }
                    if (!prioritized.isEmpty()) {
                        prioritized.addAll(refMediaIds);
                        refMediaIds.clear();
                        refMediaIds.addAll(prioritized);
                    }
                }
            }

            PerformanceSoundscapeMasteringService soundscapeService = soundscapeServiceProvider == null
                    ? null : soundscapeServiceProvider.getIfAvailable();
            if (soundscapeService != null) {
                var dialogueTrack = soundscapeService.getDialogueTrack(projectId, req.shotId());
                if (dialogueTrack != null && dialogueTrack.mouthGuardPromptClause() != null
                        && !dialogueTrack.mouthGuardPromptClause().isBlank()) {
                    String clause = dialogueTrack.mouthGuardPromptClause();
                    if (!s8StyleNeg.contains(clause)) {
                        s8StyleNeg = s8StyleNeg.isBlank() ? clause : s8StyleNeg + "；" + clause;
                    }
                    if (("INNER_MONOLOGUE_OS".equals(dialogueTrack.deliveryMode())
                            || "OFF_SCREEN_VO".equals(dialogueTrack.deliveryMode()))
                            && !s6Action.contains("闭嘴") && !s6Action.toLowerCase().contains("closed")) {
                        String closedClause = "表演约束：人物全程闭嘴微表情（" + dialogueTrack.deliveryMode() + "，禁止张嘴口型）";
                        // 闭嘴是同一动作的持续约束，分号会被节拍校验识别为另一个动作。
                        s6Action = s6Action.isBlank() ? closedClause : s6Action + "，" + closedClause;
                    }
                }
            }
        }

        // 跨阶段闭环 A：引用显式 recipeId 或自动召回高胜率 ShotRecipe，补强负向防崩护栏词、推荐接力模式与黄金时长区间校验
        ShotRecipeFlywheelService.ShotRecipeView appliedRecipe = resolveAppliedRecipe(
                projectId, req.recipeId(), autoInherit, shot, s3Framing, s4Camera, durationSec);
        RecipeGuidance recipeGuidance = null;
        GateIssue recipeDurationWarning = null;
        if (appliedRecipe != null) {
            List<String> injectedGuards = new ArrayList<>();
            if (appliedRecipe.negativeGuardTerms() != null) {
                for (String term : appliedRecipe.negativeGuardTerms()) {
                    if (term != null && !term.isBlank()
                            && !s8StyleNeg.toLowerCase().contains(term.trim().toLowerCase())) {
                        injectedGuards.add(term.trim());
                    }
                }
            }
            if (!injectedGuards.isEmpty()) {
                String guardPrefix = "配方[" + appliedRecipe.title() + "]护栏：" + String.join("、", injectedGuards);
                s8StyleNeg = s8StyleNeg.isBlank() ? guardPrefix : s8StyleNeg + "；" + guardPrefix;
            }
            String recMode = appliedRecipe.continuityLinkMode();
            if (recMode != null && !recMode.isBlank() && !s7End.isBlank()
                    && !s7End.contains(recMode)) {
                s7End = s7End + "（推荐接力模式：" + recMode + "）";
            }
            BigDecimal optMin = appliedRecipe.optimalDurationMinSec();
            BigDecimal optMax = appliedRecipe.optimalDurationMaxSec();
            boolean withinWindow = true;
            String durationAdvisory = "当前时长 " + round2(durationSec) + "s 位于高胜率配方黄金区间内";
            if (optMin != null && optMax != null) {
                double minVal = optMin.doubleValue();
                double maxVal = optMax.doubleValue();
                if (durationSec < minVal || durationSec > maxVal) {
                    withinWindow = false;
                    durationAdvisory = "当前目标时长 " + round2(durationSec) + "s 超出高胜率配方["
                            + appliedRecipe.title() + "]黄金遵循区间 [" + minVal + "s, " + maxVal
                            + "s]，建议调整至该区间或拆分单节拍动作";
                    recipeDurationWarning = new GateIssue(
                            "RECIPE_DURATION_OUT_OF_WINDOW",
                            "atomicActionArc",
                            "WARNING",
                            durationAdvisory,
                            "按配方 #" + appliedRecipe.id() + " 将镜头时长收敛至 " + minVal + "s–" + maxVal + "s");
                }
            }
            recipeGuidance = new RecipeGuidance(
                    appliedRecipe.id(),
                    appliedRecipe.title(),
                    recMode,
                    optMin,
                    optMax,
                    withinWindow,
                    injectedGuards,
                    durationAdvisory);
        }

        VideoPromptSlots resolvedSlots = new VideoPromptSlots(
                s1Subject, s2SceneLight, s3Framing, s4Camera, s5Initial, s6Action, s7End, s8StyleNeg);
        List<String> orderedRefs = new ArrayList<>(refMediaIds);

        CompletenessGateReport gateReport = evaluateStructuredSlots(
                projectId, req.shotId(), resolvedSceneId, profileCode, durationSec,
                resolvedSlots, orderedRefs, DEFAULT_PASS_THRESHOLD);
        if (recipeDurationWarning != null) {
            List<GateIssue> mergedIssues = new ArrayList<>(gateReport.issues());
            mergedIssues.add(recipeDurationWarning);
            List<String> mergedPrescriptions = new ArrayList<>(gateReport.repairPrescriptions());
            mergedPrescriptions.add(recipeDurationWarning.repairPrescription());
            gateReport = new CompletenessGateReport(
                    gateReport.projectId(),
                    gateReport.shotId(),
                    gateReport.completenessScore(),
                    gateReport.passThreshold(),
                    gateReport.passed(),
                    gateReport.slotScores(),
                    gateReport.missingSlots(),
                    gateReport.shortSlots(),
                    mergedIssues,
                    mergedPrescriptions);
        }

        String compiledPrompt = renderDeterministicPrompt(profileCode, durationSec, resolvedSlots, orderedRefs);
        for (String rule : critiqueRules.instructions(projectId, req.shotId())) {
            compiledPrompt += "\n导演约束：" + rule;
        }
        String snapshotHash = sha256(json.write(Map.of(
                "modelProfile", profileCode,
                "targetDurationSec", round2(durationSec),
                "slots", resolvedSlots,
                "referenceMediaIds", orderedRefs)));

        LocalDateTime now = LocalDateTime.now();
        PromptShotSpecEntity existing = specMapper.selectForUpdate(projectId, req.shotId());
        Integer checkedVersion = shot == null ? null : shot.getVersion()
                + (Boolean.TRUE.equals(req.syncToStoryboard()) && gateReport.passed() ? 1 : 0);
        health.observe(projectId, "PROMPT", List.of(resolvedSlots, compiledPrompt));
        PromptShotSpecEntity saved;
        if (existing != null) {
            int currentVersion = existing.getVersion() == null ? 0 : existing.getVersion();
            if (req.expectedVersion() != null && !req.expectedVersion().equals(currentVersion)) {
                throw SupervisionException.versionConflict("promptShotSpec", existing.getId(),
                        req.expectedVersion(), currentVersion);
            }
            existing.setEpisodeId(resolvedEpisodeId);
            existing.setSceneId(resolvedSceneId);
            existing.setModelProfile(profileCode);
            existing.setTargetDurationSec(BigDecimal.valueOf(durationSec).setScale(2, RoundingMode.HALF_UP));
            applySlots(existing, resolvedSlots);
            existing.setReferenceMediaIdsJson(json.write(orderedRefs));
            existing.setCompiledPrompt(compiledPrompt);
            existing.setCompiledVersion((existing.getCompiledVersion() == null ? 0 : existing.getCompiledVersion()) + 1);
            existing.setSlotSnapshotHash(snapshotHash);
            existing.setCompletenessScore(gateReport.completenessScore());
            existing.setTargetVersion(checkedVersion);
            existing.setGatePassed(gateReport.passed() ? 1 : 0);
            existing.setGateIssuesJson(json.write(gateReport.issues()));
            existing.setVersion(currentVersion + 1);
            existing.setUpdatedBy(actorId);
            existing.setUpdateTime(now);
            specMapper.updateById(existing);
            saved = existing;
        } else {
            PromptShotSpecEntity created = PromptShotSpecEntity.builder()
                    .projectId(projectId)
                    .episodeId(resolvedEpisodeId)
                    .sceneId(resolvedSceneId)
                    .shotId(req.shotId())
                    .modelProfile(profileCode)
                    .targetDurationSec(BigDecimal.valueOf(durationSec).setScale(2, RoundingMode.HALF_UP))
                    .referenceMediaIdsJson(json.write(orderedRefs))
                    .compiledPrompt(compiledPrompt)
                    .compiledVersion(1)
                    .slotSnapshotHash(snapshotHash)
                    .completenessScore(gateReport.completenessScore())
                    .targetVersion(checkedVersion)
                    .gatePassed(gateReport.passed() ? 1 : 0)
                    .gateIssuesJson(json.write(gateReport.issues()))
                    .version(0)
                    .updatedBy(actorId)
                    .createTime(now)
                    .updateTime(now)
                    .build();
            applySlots(created, resolvedSlots);
            try {
                specMapper.insert(created);
                saved = created;
            } catch (DuplicateKeyException duplicate) {
                throw SupervisionException.versionConflict("promptShotSpec", req.shotId(), 0, 1);
            }
        }

        if (Boolean.TRUE.equals(req.syncToStoryboard()) && gateReport.passed() && shot != null && storyboardItemMapper != null) {
            Map<String, Object> patch = new LinkedHashMap<>();
            patch.put("video_prompt", compiledPrompt);
            patch.put("duration", BigDecimal.valueOf(durationSec).setScale(2, RoundingMode.HALF_UP));
            patch.put("camera_movement", s4Camera);
            gateway.revise(projectId, shot.getId(), shot.getVersion(), patch, actorId);
        }

        return toView(saved, recipeGuidance);
    }

    public PromptShotSpecView getPromptSpec(Long projectId, Long shotId) {
        if (ownershipValidator != null) {
            ownershipValidator.verifyOptionalShotOwnership(projectId, shotId);
        }
        PromptShotSpecEntity entity = specMapper.selectOne(
                Wrappers.<PromptShotSpecEntity>lambdaQuery()
                        .eq(PromptShotSpecEntity::getProjectId, projectId)
                        .eq(PromptShotSpecEntity::getShotId, shotId)
                        .last("LIMIT 1"));
        return entity == null ? null : toView(entity);
    }

    public List<PromptShotSpecView> listPromptSpecs(Long projectId, Long sceneId) {
        if (sceneId != null && ownershipValidator != null) {
            ownershipValidator.verifyOptionalSceneOwnership(projectId, sceneId);
        }
        var query = Wrappers.<PromptShotSpecEntity>lambdaQuery()
                .eq(PromptShotSpecEntity::getProjectId, projectId);
        if (sceneId != null) {
            query.eq(PromptShotSpecEntity::getSceneId, sceneId);
        }
        query.orderByAsc(PromptShotSpecEntity::getSceneId).orderByAsc(PromptShotSpecEntity::getShotId);
        return specMapper.selectList(query).stream().map(this::toView).toList();
    }

    /**
     * 8 维提示词完整度与连续性确定性门禁（支持审查已持久化槽位、内联槽位或自由文本提示词）。
     */
    public CompletenessGateReport evaluateCompletenessGate(Long projectId, CompletenessGateRequest req) {
        if (req == null) {
            throw SupervisionException.invalid("完整度门禁请求不能为空");
        }
        if (ownershipValidator != null) {
            ownershipValidator.verifyOptionalShotOwnership(projectId, req.shotId());
            ownershipValidator.verifyOptionalSceneOwnership(projectId, req.sceneId());
        }
        int threshold = req.minPassScore() == null ? DEFAULT_PASS_THRESHOLD
                : Math.max(50, Math.min(100, req.minPassScore()));
        String profileCode = (req.modelProfile() == null || req.modelProfile().isBlank())
                ? "H3_DEFAULT" : req.modelProfile().trim().toUpperCase();

        if (req.slots() != null) {
            double dur = req.targetDurationSec() == null ? 3.5 : req.targetDurationSec();
            return evaluateStructuredSlots(projectId, req.shotId(), req.sceneId(), profileCode, dur,
                    req.slots(), List.of(), threshold);
        }
        if (req.rawPromptText() != null && !req.rawPromptText().isBlank()) {
            double dur = req.targetDurationSec() == null ? 3.5 : req.targetDurationSec();
            return evaluateFreeTextPrompt(projectId, req.shotId(), profileCode, dur, req.rawPromptText(), threshold);
        }
        if (req.shotId() != null) {
            PromptShotSpecEntity entity = specMapper.selectOne(
                    Wrappers.<PromptShotSpecEntity>lambdaQuery()
                            .eq(PromptShotSpecEntity::getProjectId, projectId)
                            .eq(PromptShotSpecEntity::getShotId, req.shotId())
                            .last("LIMIT 1"));
            if (entity == null) {
                throw SupervisionException.notFound("镜头 #" + req.shotId() + " 尚未编译 8 维提示词规范");
            }
            List<String> refs = entity.getReferenceMediaIdsJson() == null ? List.of()
                    : json.read(entity.getReferenceMediaIdsJson(), STRING_LIST);
            return evaluateStructuredSlots(
                    projectId,
                    entity.getShotId(),
                    entity.getSceneId(),
                    entity.getModelProfile(),
                    entity.getTargetDurationSec() == null ? 3.5 : entity.getTargetDurationSec().doubleValue(),
                    extractSlots(entity),
                    refs,
                    threshold);
        }
        throw SupervisionException.invalid("请提供 shotId、slots 或 rawPromptText 之一进行完整度审查");
    }

    private CompletenessGateReport evaluateStructuredSlots(Long projectId, Long shotId, Long sceneId,
                                                           String profileCode, double durationSec,
                                                           VideoPromptSlots slots, List<String> refMediaIds,
                                                           int threshold) {
        Map<String, Integer> slotScores = new LinkedHashMap<>();
        List<String> missingSlots = new ArrayList<>();
        List<String> shortSlots = new ArrayList<>();
        List<GateIssue> issues = new ArrayList<>();
        List<String> prescriptions = new ArrayList<>();

        // 1. subjectVariantAnchors (14分)
        int s1 = scoreSlot("subjectVariantAnchors", slots.subjectVariantAnchors(), 14, 12,
                missingSlots, shortSlots, issues, prescriptions,
                "补充角色外观特征、当前场次圣经变体服装/伤损词及定妆参考图 mediaResourceId");
        if (s1 > 0 && !VISUAL_ANCHOR_HINT.matcher(slots.subjectVariantAnchors()).find() && refMediaIds.isEmpty()) {
            s1 = Math.max(4, s1 - 6);
            addIssue(issues, prescriptions, "BARE_CHARACTER_NAME_WITHOUT_ANCHOR", "subjectVariantAnchors", "BLOCKER",
                    "主体描述缺少外观/服装视觉特征与定妆参考媒体，严禁仅写裸人名",
                    "在 subjectVariantAnchors 写明发色、服装、伤损特征并关联定妆参考媒体 ID");
        }
        slotScores.put("subjectVariantAnchors", s1);

        // 2. sceneLightingAnchor (12分)
        int s2 = scoreSlot("sceneLightingAnchor", slots.sceneLightingAnchor(), 12, 10,
                missingSlots, shortSlots, issues, prescriptions,
                "补充场次环境、主光源方位、色温与大气氛围（或继承 SceneRig）");
        slotScores.put("sceneLightingAnchor", s2);

        // 3. framingAndAxis (12分)
        int s3 = scoreSlot("framingAndAxis", slots.framingAndAxis(), 12, 8,
                missingSlots, shortSlots, issues, prescriptions,
                "明确景别（ECU/CU/MCU/MS/MLS/WS）、机位俯仰角与 180° 空间轴线站位");
        if (s3 > 0 && !FRAMING_HINT.matcher(slots.framingAndAxis()).find()) {
            s3 = Math.max(4, s3 - 4);
            addIssue(issues, prescriptions, "FRAMING_MISSING_SHOT_SIZE", "framingAndAxis", "WARNING",
                    "景别与轴线槽位未明确标准景别或机位角度",
                    "请补充标准景别（如 MCU/CU/MS）与左右站位视线朝向");
        }
        slotScores.put("framingAndAxis", s3);

        // 4. cameraMovement (10分)
        int s4 = scoreSlot("cameraMovement", slots.cameraMovement(), 10, 4,
                missingSlots, shortSlots, issues, prescriptions,
                "指定单一明确运镜原语及速率（如 STATIC_LOCK / SLOW_DOLLY_IN / PAN_LEFT_FOLLOW）");
        String cameraConflict = pacingPlanner.detectConflictingCameraMovement(slots.cameraMovement());
        if (cameraConflict != null) {
            s4 = 0;
            addIssue(issues, prescriptions, "CONFLICTING_CAMERA_MOVEMENT", "cameraMovement", "BLOCKER",
                    "运镜槽位存在冲突指令：" + cameraConflict,
                    "将运镜收敛为单一方向的明确原语（禁止推拉或左右摇同时出现）");
        }
        slotScores.put("cameraMovement", s4);

        // 5. initialFrameState (12分)
        int s5 = scoreSlot("initialFrameState", slots.initialFrameState(), 12, 10,
                missingSlots, shortSlots, issues, prescriptions,
                "描述 0.0s 起始帧构图、人物位置与初始姿态（顺接镜头须承接上镜尾帧）");
        slotScores.put("initialFrameState", s5);

        // 6. atomicActionArc (16分)
        int s6 = scoreSlot("atomicActionArc", slots.atomicActionArc(), 16, 12,
                missingSlots, shortSlots, issues, prescriptions,
                "描述在目标时长窗口内唯一、物理可遵循的动作演进过程及微表情/口型节奏");
        var profile = StoryboardPacingPlannerService.AdherenceProfile.resolve(profileCode);
        if (durationSec > profile.maxOptimalSec()) {
            s6 = Math.max(0, s6 - 8);
            addIssue(issues, prescriptions, "DURATION_EXCEEDS_ADHERENCE_WINDOW", "atomicActionArc", "BLOCKER",
                    "规划时长 " + round2(durationSec) + "s 超出模型遵循窗口上限 " + profile.maxOptimalSec() + "s",
                    "将镜头拆分为 2.5s~4.5s 的单节拍子镜头，降低动作漂移风险");
        }
        int beats = pacingPlanner.estimateActionBeats(slots.atomicActionArc());
        if (beats > profile.maxActionBeats()) {
            s6 = Math.max(0, s6 - 8);
            addIssue(issues, prescriptions, "ACTION_BEAT_OVERLOAD", "atomicActionArc", "BLOCKER",
                    "单镜动作弧线包含 " + beats + " 个动作节拍（上限 " + profile.maxActionBeats() + "）",
                    "每个镜头只保留单一连续动作弧线，将后续动作转折拆入下一接力镜头");
        }
        if (shotId != null) {
            VoiceDialogueAudioEntity dialogueAudio = dialogueAudioMapper.selectOne(
                    Wrappers.<VoiceDialogueAudioEntity>lambdaQuery()
                            .eq(VoiceDialogueAudioEntity::getProjectId, projectId)
                            .eq(VoiceDialogueAudioEntity::getShotId, shotId)
                            .last("LIMIT 1"));
            if (dialogueAudio != null && dialogueAudio.getMeasuredDurationSec() != null
                    && dialogueAudio.getMeasuredDurationSec().doubleValue() > durationSec + 0.15) {
                addIssue(issues, prescriptions, "DIALOGUE_DURATION_OVERFLOW", "atomicActionArc", "BLOCKER",
                        "实测配音时长 " + dialogueAudio.getMeasuredDurationSec() + "s 超出镜头规划时长 " + round2(durationSec) + "s",
                        "调整规划时长或拆分为跨镜 AUDIO_JL_BRIDGE 接力链");
            }
        }
        slotScores.put("atomicActionArc", s6);

        // 7. endFrameHandoffState (12分)
        int s7 = scoreSlot("endFrameHandoffState", slots.endFrameHandoffState(), 12, 10,
                missingSlots, shortSlots, issues, prescriptions,
                "明确镜头结束帧定格姿态、画面位置与视线方向，供下一镜头无缝接力");
        slotScores.put("endFrameHandoffState", s7);

        // 8. styleAndNegativeGuards (12分)
        int s8 = scoreSlot("styleAndNegativeGuards", slots.styleAndNegativeGuards(), 12, 10,
                missingSlots, shortSlots, issues, prescriptions,
                "补充项目画风一致词、审美负面禁忌与防多肢体/防变形负向约束");
        if (s8 > 0 && !NEGATIVE_GUARD_HINT.matcher(slots.styleAndNegativeGuards()).find()) {
            s8 = Math.max(4, s8 - 5);
            addIssue(issues, prescriptions, "MISSING_NEGATIVE_ANATOMY_GUARD", "styleAndNegativeGuards", "WARNING",
                    "风格与负向约束槽位缺少防变形/防多肢体负向声明",
                    "追加“禁止多手指多肢体、禁止面部漂移与画面闪烁”等明确负向约束");
        }
        slotScores.put("styleAndNegativeGuards", s8);

        // 相邻镜头连续性断层核验
        if (shotId != null) {
            ShotPlanContinuityLinkEntity incoming = linkMapper.selectOne(
                    Wrappers.<ShotPlanContinuityLinkEntity>lambdaQuery()
                            .eq(ShotPlanContinuityLinkEntity::getProjectId, projectId)
                            .eq(ShotPlanContinuityLinkEntity::getToShotId, shotId)
                            .last("LIMIT 1"));
            if (incoming != null && StoryboardPacingPlannerService.MODE_TAIL_TO_HEAD.equals(incoming.getTransitionLinkMode())) {
                if ((incoming.getTailFrameMediaId() == null || incoming.getTailFrameMediaId().isBlank())
                        && refMediaIds.isEmpty()) {
                    addIssue(issues, prescriptions, "CONTINUITY_MISSING_TAIL_FRAME", "initialFrameState", "WARNING",
                            "当前镜头配置为 TAIL_TO_HEAD_FRAME 接力，但前序镜头尚未绑定尾帧锚点媒体",
                            "先执行上镜视觉预审自动提取 tailFrameMediaId，或在接力链中显式绑定尾帧媒体");
                }
            }
        }

        int totalScore = 0;
        for (Integer score : slotScores.values()) {
            totalScore += score;
        }
        boolean hasBlocker = issues.stream().anyMatch(i -> "BLOCKER".equals(i.severity()));
        boolean passed = totalScore >= threshold && missingSlots.isEmpty() && !hasBlocker;

        return new CompletenessGateReport(
                projectId,
                shotId,
                Math.min(100, Math.max(0, totalScore)),
                threshold,
                passed,
                slotScores,
                missingSlots,
                shortSlots,
                issues,
                prescriptions);
    }

    private CompletenessGateReport evaluateFreeTextPrompt(Long projectId, Long shotId, String profileCode,
                                                          double durationSec, String rawPromptText, int threshold) {
        String text = rawPromptText.trim();
        VideoPromptSlots parsed = new VideoPromptSlots(
                VISUAL_ANCHOR_HINT.matcher(text).find() ? text : "",
                containsAny(text, "光", "色温", "逆光", "冷光", "暖光", "夜景", "雨夜", "lighting", "warm", "cool") ? text : "",
                FRAMING_HINT.matcher(text).find() ? text : "",
                containsAny(text, "推镜", "拉镜", "摇镜", "跟拍", "固定", "DOLLY", "PAN", "TILT", "STATIC", "TRACK") ? text : "",
                containsAny(text, "起始", "开场", "初始", "首帧", "承接", "starts", "initial", "opening") ? text : "",
                text.length() >= 15 ? text : "",
                containsAny(text, "结束", "定格", "尾帧", "停在", "落幅", "ends", "final frame", "handoff") ? text : "",
                NEGATIVE_GUARD_HINT.matcher(text).find() ? text : "");
        return evaluateStructuredSlots(projectId, shotId, null, profileCode, durationSec, parsed, List.of(), threshold);
    }

    private int scoreSlot(String slotName, String value, int maxScore, int minGoodLength,
                          List<String> missingSlots, List<String> shortSlots,
                          List<GateIssue> issues, List<String> prescriptions,
                          String prescription) {
        if (value == null || value.isBlank()) {
            missingSlots.add(slotName);
            addIssue(issues, prescriptions, "MISSING_SLOT_" + slotName.toUpperCase(), slotName, "BLOCKER",
                    "必填提示词槽位 " + slotName + " 为空", prescription);
            return 0;
        }
        String trimmed = value.trim();
        if (trimmed.length() < minGoodLength) {
            shortSlots.add(slotName);
            addIssue(issues, prescriptions, "SHORT_SLOT_" + slotName.toUpperCase(), slotName, "WARNING",
                    "提示词槽位 " + slotName + " 信息密度不足（仅 " + trimmed.length() + " 字，建议 ≥ " + minGoodLength + " 字）",
                    prescription);
            return Math.max(3, maxScore / 2);
        }
        return maxScore;
    }

    private void addIssue(List<GateIssue> issues, List<String> prescriptions,
                          String code, String slotName, String severity, String message, String prescription) {
        issues.add(new GateIssue(code, slotName, severity, message, prescription));
        if (!prescriptions.contains(prescription)) {
            prescriptions.add(prescription);
        }
    }

    private String renderDeterministicPrompt(String profileCode, double durationSec,
                                             VideoPromptSlots slots, List<String> refMediaIds) {
        StringBuilder sb = new StringBuilder();
        sb.append("[Profile: ").append(profileCode).append(" | Duration: ").append(round2(durationSec)).append("s]\n");
        sb.append("1. 主体与变体锚点: ").append(slots.subjectVariantAnchors()).append("\n");
        sb.append("2. 场次环境与光影: ").append(slots.sceneLightingAnchor()).append("\n");
        sb.append("3. 景别机位与180°轴线: ").append(slots.framingAndAxis()).append("\n");
        sb.append("4. 单一运镜原语: ").append(slots.cameraMovement()).append("\n");
        sb.append("5. 起始帧状态: ").append(slots.initialFrameState()).append("\n");
        sb.append("6. 原子动作演进: ").append(slots.atomicActionArc()).append("\n");
        sb.append("7. 结束帧交接态: ").append(slots.endFrameHandoffState()).append("\n");
        sb.append("8. 画风与负向约束: ").append(slots.styleAndNegativeGuards());
        if (!refMediaIds.isEmpty()) {
            sb.append("\n[RefMedia: ").append(String.join(", ", refMediaIds)).append("]");
        }
        return sb.toString();
    }

    private void applySlots(PromptShotSpecEntity entity, VideoPromptSlots slots) {
        entity.setSubjectVariantAnchors(slots.subjectVariantAnchors());
        entity.setSceneLightingAnchor(slots.sceneLightingAnchor());
        entity.setFramingAndAxis(slots.framingAndAxis());
        entity.setCameraMovement(slots.cameraMovement());
        entity.setInitialFrameState(slots.initialFrameState());
        entity.setAtomicActionArc(slots.atomicActionArc());
        entity.setEndFrameHandoffState(slots.endFrameHandoffState());
        entity.setStyleAndNegativeGuards(slots.styleAndNegativeGuards());
    }

    private VideoPromptSlots extractSlots(PromptShotSpecEntity entity) {
        return new VideoPromptSlots(
                entity.getSubjectVariantAnchors(),
                entity.getSceneLightingAnchor(),
                entity.getFramingAndAxis(),
                entity.getCameraMovement(),
                entity.getInitialFrameState(),
                entity.getAtomicActionArc(),
                entity.getEndFrameHandoffState(),
                entity.getStyleAndNegativeGuards());
    }

    private ShotRecipeFlywheelService.ShotRecipeView resolveAppliedRecipe(Long projectId,
                                                                          Long explicitRecipeId,
                                                                          boolean autoInherit,
                                                                          StoryboardItem shot,
                                                                          String framingSlot,
                                                                          String cameraSlot,
                                                                          double durationSec) {
        if (recipeFlywheelService == null) {
            return null;
        }
        if (explicitRecipeId != null) {
            return recipeFlywheelService.getRecipe(projectId, explicitRecipeId);
        }
        if (!autoInherit) {
            return null;
        }
        String framing = (shot != null && shot.getShotType() != null && !shot.getShotType().isBlank())
                ? shot.getShotType() : (framingSlot == null || framingSlot.isBlank() ? null : framingSlot);
        String camera = (cameraSlot != null && !cameraSlot.isBlank())
                ? cameraSlot : (shot == null ? null : shot.getCameraMovement());
        List<ShotRecipeFlywheelService.ShotRecipeView> hits = recipeFlywheelService.recommendRecipes(
                projectId,
                new ShotRecipeFlywheelService.RecommendRecipeRequest(
                        null, null, framing, camera, BigDecimal.valueOf(durationSec), true, 1));
        if (hits == null || hits.isEmpty()) {
            return null;
        }
        ShotRecipeFlywheelService.ShotRecipeView top = hits.getFirst();
        if (top.winRateScore() != null && top.winRateScore().doubleValue() < 0.55) {
            return null;
        }
        return top;
    }

    private PromptShotSpecView toView(PromptShotSpecEntity e) {
        return toView(e, null);
    }

    private PromptShotSpecView toView(PromptShotSpecEntity e, RecipeGuidance recipeGuidance) {
        List<String> refs = (e.getReferenceMediaIdsJson() == null || e.getReferenceMediaIdsJson().isBlank())
                ? List.of() : json.read(e.getReferenceMediaIdsJson(), STRING_LIST);
        List<GateIssue> issues = (e.getGateIssuesJson() == null || e.getGateIssuesJson().isBlank())
                ? List.of() : json.read(e.getGateIssuesJson(), ISSUE_LIST);
        return new PromptShotSpecView(
                e.getId(),
                e.getProjectId(),
                e.getEpisodeId(),
                e.getSceneId(),
                e.getShotId(),
                e.getModelProfile(),
                e.getTargetDurationSec() == null ? 3.5 : e.getTargetDurationSec().doubleValue(),
                extractSlots(e),
                new ArrayList<>(refs),
                e.getCompiledPrompt(),
                e.getCompiledVersion() == null ? 0 : e.getCompiledVersion(),
                e.getSlotSnapshotHash(),
                e.getCompletenessScore() == null ? 0 : e.getCompletenessScore(),
                e.getGatePassed() != null && e.getGatePassed() == 1,
                new ArrayList<>(issues),
                e.getVersion() == null ? 0 : e.getVersion(),
                e.getUpdateTime(),
                recipeGuidance);
    }

    private boolean containsAny(String text, String... tokens) {
        String lower = text.toLowerCase();
        for (String token : tokens) {
            if (lower.contains(token.toLowerCase())) {
                return true;
            }
        }
        return false;
    }

    private String safeTrim(String text) {
        return text == null ? "" : text.trim();
    }

    private double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private String sha256(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}

package com.stonewu.fusion.service.supervision.phase3b;

import com.stonewu.fusion.service.supervision.BlindLabelCalibrationService;
import com.fasterxml.jackson.annotation.JsonAlias;
import com.stonewu.fusion.service.supervision.ApprovalDependencyDigestService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.DecisionInboxEntity;
import com.stonewu.fusion.entity.supervision.phase2a.TimelineManifestEntity;
import com.stonewu.fusion.entity.supervision.phase2a.VlmCriticReportEntity;
import com.stonewu.fusion.entity.supervision.phase3b.AutonomyDecisionAuditEntity;
import com.stonewu.fusion.entity.supervision.phase3b.AutonomyGovernancePolicyEntity;
import com.stonewu.fusion.entity.supervision.phase3b.ScreeningRoomNoteEntity;
import com.stonewu.fusion.entity.supervision.phase3b.ShotTierRoutingPlanEntity;
import com.stonewu.fusion.entity.supervision.phase3b.TasteCalibrationAnchorEntity;
import com.stonewu.fusion.mapper.supervision.DecisionInboxMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.TimelineManifestMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.VlmCriticReportMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.AutonomyDecisionAuditMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.AutonomyGovernancePolicyMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.ScreeningRoomNoteMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.ShotTierRoutingPlanMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.TasteCalibrationAnchorMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.supervision.AestheticMemoryService;
import com.stonewu.fusion.service.supervision.DecisionInboxService;
import com.stonewu.fusion.service.supervision.PartialSignOffService;
import com.stonewu.fusion.service.supervision.SupervisionApproval;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.SupervisionRequestContext;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetGovernanceState;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.TargetLeaseService;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
import com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService;
import com.stonewu.fusion.service.supervision.phase2b.SurgicalRepairRouterService;
import com.stonewu.fusion.service.supervision.phase2b.VariantTournamentService;
import com.stonewu.fusion.service.supervision.phase3a.NarrativeBeatEpistemicService;
import com.stonewu.fusion.service.supervision.phase3a.PerformanceSoundscapeMasteringService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 模块 3B-2：策略驱动的分级自动驾驶裁决器、VLM 审美校准纠偏引擎与总导演沉浸看片室聚合工作区。
 */
@Service
public class AutonomyPolicyAndScreeningService {
    @Autowired
    private BlindLabelCalibrationService blindLabels;
    @Autowired
    private ApprovalDependencyDigestService dependencies;

    public static final List<String> DEFAULT_MANDATORY_GATES = List.of(
            "BIBLE_LOCK", "ANIMATIC_PRE_VIZ", "EPISODE_FINAL_CUT");
    public static final Set<String> VALID_PROFILE_MODES = Set.of(
            "CONSERVATIVE", "BALANCED_SHOWRUNNER", "OVERNIGHT_AUTOPILOT", "CUSTOM");
    public static final Set<String> VALID_OVERRIDE_TYPES = Set.of(
            "REJECT_FALSE_PASS", "APPROVE_FALSE_FAIL");
    public static final Set<String> VALID_TASTE_DIMENSIONS = Set.of(
            "CHARACTER_FACE_TEXTURE", "LIGHTING_MOOD", "CAMERA_PACING", "MOTION_STYLE", "COLOR_GRADING");
    public static final Set<String> VALID_ACTION_TYPES = Set.of(
            "BATCH_SIGN_OFF_RANGE", "ROUTE_REPAIR", "SWAP_TOURNAMENT_WINNER", "CALIBRATE_TASTE");

    public static final String VERDICT_AUTO_APPROVED = "AUTO_APPROVED";
    public static final String VERDICT_HELD_MANDATORY = "HELD_MANDATORY_MILESTONE";
    public static final String VERDICT_HELD_S_TIER = "HELD_S_TIER_PICK";
    public static final String VERDICT_ESCALATED_SCORE = "ESCALATED_SCORE_BELOW_THRESHOLD";
    public static final String VERDICT_ESCALATED_TASTE = "ESCALATED_TASTE_CONFLICT";

    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };
    private static final TypeReference<List<AnimaticAndTimelineService.TimecodeEntry>> TIMECODE_LIST =
            new TypeReference<>() {
            };
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final AutonomyGovernancePolicyMapper policyMapper;
    private final AutonomyDecisionAuditMapper auditMapper;
    private final TasteCalibrationAnchorMapper tasteAnchorMapper;
    private final ScreeningRoomNoteMapper screeningNoteMapper;
    private final ShotTierRoutingPlanMapper routingPlanMapper;
    private final VlmCriticReportMapper vlmCriticReportMapper;
    private final TimelineManifestMapper timelineManifestMapper;
    private final DecisionInboxMapper decisionInboxMapper;
    private final AestheticMemoryService aestheticMemoryService;
    private final PartialSignOffService partialSignOffService;
    private final DecisionInboxService decisionInboxService;
    private final TargetGovernanceService governanceService;
    private final TargetLeaseService leaseService;
    private final ReactiveEventOutboxService eventOutboxService;
    private final AnimaticAndTimelineService timelineService;
    private final SurgicalRepairRouterService repairRouterService;
    private final VariantTournamentService tournamentService;
    private final Phase3bOwnershipHelper ownershipHelper;
    private final ObjectProvider<PerformanceSoundscapeMasteringService> soundscapeServiceProvider;
    private final ObjectProvider<NarrativeBeatEpistemicService> narrativeServiceProvider;
    private final CanvasJson json;

    @Autowired
    public AutonomyPolicyAndScreeningService(
            AutonomyGovernancePolicyMapper policyMapper,
            AutonomyDecisionAuditMapper auditMapper,
            TasteCalibrationAnchorMapper tasteAnchorMapper,
            ScreeningRoomNoteMapper screeningNoteMapper,
            ShotTierRoutingPlanMapper routingPlanMapper,
            ObjectProvider<VlmCriticReportMapper> vlmCriticReportMapperProvider,
            ObjectProvider<TimelineManifestMapper> timelineManifestMapperProvider,
            ObjectProvider<DecisionInboxMapper> decisionInboxMapperProvider,
            AestheticMemoryService aestheticMemoryService,
            PartialSignOffService partialSignOffService,
            DecisionInboxService decisionInboxService,
            TargetGovernanceService governanceService,
            ObjectProvider<TargetLeaseService> leaseServiceProvider,
            ReactiveEventOutboxService eventOutboxService,
            ObjectProvider<AnimaticAndTimelineService> timelineServiceProvider,
            ObjectProvider<SurgicalRepairRouterService> repairRouterServiceProvider,
            ObjectProvider<VariantTournamentService> tournamentServiceProvider,
            Phase3bOwnershipHelper ownershipHelper,
            ObjectProvider<PerformanceSoundscapeMasteringService> soundscapeServiceProvider,
            ObjectProvider<NarrativeBeatEpistemicService> narrativeServiceProvider,
            CanvasJson json) {
        this.policyMapper = policyMapper;
        this.auditMapper = auditMapper;
        this.tasteAnchorMapper = tasteAnchorMapper;
        this.screeningNoteMapper = screeningNoteMapper;
        this.routingPlanMapper = routingPlanMapper;
        this.vlmCriticReportMapper = vlmCriticReportMapperProvider == null
                ? null : vlmCriticReportMapperProvider.getIfAvailable();
        this.timelineManifestMapper = timelineManifestMapperProvider == null
                ? null : timelineManifestMapperProvider.getIfAvailable();
        this.decisionInboxMapper = decisionInboxMapperProvider == null
                ? null : decisionInboxMapperProvider.getIfAvailable();
        this.aestheticMemoryService = aestheticMemoryService;
        this.partialSignOffService = partialSignOffService;
        this.decisionInboxService = decisionInboxService;
        this.governanceService = governanceService;
        this.leaseService = leaseServiceProvider == null ? null : leaseServiceProvider.getIfAvailable();
        this.eventOutboxService = eventOutboxService;
        this.timelineService = timelineServiceProvider == null ? null : timelineServiceProvider.getIfAvailable();
        this.repairRouterService = repairRouterServiceProvider == null
                ? null : repairRouterServiceProvider.getIfAvailable();
        this.tournamentService = tournamentServiceProvider == null
                ? null : tournamentServiceProvider.getIfAvailable();
        this.ownershipHelper = ownershipHelper;
        this.soundscapeServiceProvider = soundscapeServiceProvider;
        this.narrativeServiceProvider = narrativeServiceProvider;
        this.json = json;
    }

    public AutonomyPolicyAndScreeningService(
            AutonomyGovernancePolicyMapper policyMapper,
            AutonomyDecisionAuditMapper auditMapper,
            TasteCalibrationAnchorMapper tasteAnchorMapper,
            ScreeningRoomNoteMapper screeningNoteMapper,
            ShotTierRoutingPlanMapper routingPlanMapper,
            ObjectProvider<VlmCriticReportMapper> vlmCriticReportMapperProvider,
            ObjectProvider<TimelineManifestMapper> timelineManifestMapperProvider,
            ObjectProvider<DecisionInboxMapper> decisionInboxMapperProvider,
            AestheticMemoryService aestheticMemoryService,
            PartialSignOffService partialSignOffService,
            DecisionInboxService decisionInboxService,
            TargetGovernanceService governanceService,
            ObjectProvider<TargetLeaseService> leaseServiceProvider,
            ReactiveEventOutboxService eventOutboxService,
            ObjectProvider<AnimaticAndTimelineService> timelineServiceProvider,
            ObjectProvider<SurgicalRepairRouterService> repairRouterServiceProvider,
            ObjectProvider<VariantTournamentService> tournamentServiceProvider,
            Phase3bOwnershipHelper ownershipHelper,
            CanvasJson json) {
        this(policyMapper, auditMapper, tasteAnchorMapper, screeningNoteMapper, routingPlanMapper,
                vlmCriticReportMapperProvider, timelineManifestMapperProvider, decisionInboxMapperProvider,
                aestheticMemoryService, partialSignOffService, decisionInboxService, governanceService,
                leaseServiceProvider, eventOutboxService, timelineServiceProvider, repairRouterServiceProvider,
                tournamentServiceProvider, ownershipHelper, null, null, json);
    }

    public record UpsertPolicyRequest(
            String profileMode,
            Integer bTierAutoApproveMinVlm,
            Integer aTierAutoApproveMinVlm,
            Boolean sTierRequireHuman,
            List<String> mandatoryHumanGates,
            Integer maxCriticRuleDivergence,
            Integer maxBudgetOverrunPct,
            Boolean enabled) {
    }

    public record PolicyView(
            Long id,
            Long projectId,
            String profileMode,
            int bTierAutoApproveMinVlm,
            int aTierAutoApproveMinVlm,
            boolean sTierRequireHuman,
            List<String> mandatoryHumanGates,
            int maxCriticRuleDivergence,
            int maxBudgetOverrunPct,
            boolean enabled,
            int policyVersion,
            LocalDateTime updateTime) {
    }

    public record RecordTasteRequest(
            String targetKind,
            Long targetId,
            String mediaId,
            Integer vlmScoreAtOverride,
            String vlmVerdictAtOverride,
            String humanOverrideType,
            String tasteDimension,
            String tasteTag,
            String directorNote,
            Integer scorePenaltyOrBoost) {
    }

    public record TasteAnchorView(
            Long id,
            Long projectId,
            String targetKind,
            Long targetId,
            String mediaId,
            Integer vlmScoreAtOverride,
            String vlmVerdictAtOverride,
            String humanOverrideType,
            String tasteDimension,
            String tasteTag,
            String directorNote,
            int scorePenaltyOrBoost,
            boolean active,
            LocalDateTime createTime) {
    }

    public record TasteCalibrationPack(
            Long projectId,
            int activeAnchorCount,
            Map<String, Integer> dimensionOffsets,
            List<TasteAnchorView> negativeAnchors,
            List<TasteAnchorView> positiveAnchors,
            String fewShotCalibrationPrompt) {
    }

    public record CalibrationEvaluation(
            int rawScore,
            int calibratedScore,
            int totalDelta,
            boolean redCardTriggered,
            List<Long> matchedAnchorIds,
            List<String> matchedTags) {
    }

    public record EvaluateAutonomyRequest(
            Long episodeId,
            String targetKind,
            Long targetId,
            String milestoneCategory,
            String shotTier,
            Integer rawVlmScore,
            @JsonAlias("rulesPassed") Boolean deterministicGatePassed,
            Integer continuityWarningsCount,
            Integer budgetOverrunPct,
            List<String> matchedTasteTags,
            String note,
            Integer targetVersion,
            String dependencyDigest) {
    }

    public record AutonomyDecisionView(
            Long auditId,
            Long projectId,
            Long episodeId,
            String targetKind,
            Long targetId,
            String shotTier,
            Integer rawVlmScore,
            Integer calibratedVlmScore,
            boolean deterministicGatePassed,
            int continuityWarningsCount,
            int policyVersion,
            String verdict,
            boolean autoApproved,
            String reasonDetail,
            Long decisionInboxId,
            List<String> matchedTasteTags,
            LocalDateTime createdAt) {
    }

    public record ScreeningTimelineShotView(
            int clipIndex,
            Long shotId,
            String shotNumber,
            long startTimeMs,
            long endTimeMs,
            double durationSec,
            String shotTier,
            String selectedModelCode,
            BigDecimal estimatedComputeUnits,
            String mediaResourceId,
            Integer rawVlmScore,
            Integer calibratedVlmScore,
            String vlmVerdict,
            String autonomyVerdict,
            int noteCount,
            List<String> narrativeBeatTypes,
            String dialogueDeliveryMode,
            Integer lipsyncAlignmentScore,
            Integer targetVersion,
            String dependencyDigest) {
    }

    public record ScreeningNoteView(
            Long id,
            Long projectId,
            Long episodeId,
            String screeningMediaId,
            long episodeTimecodeMs,
            Long resolvedShotId,
            Long shotRelativeMs,
            SurgicalRepairRouterService.RegionBox regionBox,
            String actionType,
            String directorComment,
            Long repairPrescriptionId,
            Long tasteAnchorId,
            LocalDateTime createdAt) {
    }

    public record ScreeningWorkspaceView(
            Long projectId,
            Long episodeId,
            Long manifestId,
            String roughCutMediaId,
            String animaticMediaId,
            String masteredVideoMediaId,
            Double measuredLufs,
            Double measuredTruePeakDb,
            Boolean masteredQcPassed,
            Integer masteredDuckingWindowsCount,
            Integer masteredSfxMixedCount,
            Integer masteredLipsyncCheckedShots,
            String activePlaybackMediaId,
            double totalDurationSec,
            int autonomySavedApprovalsCount,
            BigDecimal estimatedSavedUnits,
            PolicyView activePolicy,
            List<ScreeningTimelineShotView> timelineShots,
            List<VariantTournamentService.TournamentSessionView> candidateComparisons,
            List<ScreeningNoteView> recentNotes,
            List<AutonomyDecisionView> recentAudits) {
    }

    public record SubmitScreeningActionRequest(
            Long episodeId,
            Long manifestId,
            String screeningMediaId,
            Long episodeTimecodeMs,
            Long fallbackShotId,
            SurgicalRepairRouterService.RegionBox regionBox,
            String actionType,
            String directorComment,
            List<String> defectTags,
            String preferredRepairLevel,
            Boolean alsoCalibrateTaste,
            String tasteOverrideType,
            String tasteDimension,
            String tasteTag,
            Integer tasteScoreDelta,
            Long tournamentSessionId,
            Long winnerCandidateId,
            Integer targetVersion,
            String dependencyDigest,
            List<PartialSignOffService.TargetItemRef> range) {
        public SubmitScreeningActionRequest(
            Long episodeId,
            Long manifestId,
            String screeningMediaId,
            Long episodeTimecodeMs,
            Long fallbackShotId,
            SurgicalRepairRouterService.RegionBox regionBox,
            String actionType,
            String directorComment,
            List<String> defectTags,
            String preferredRepairLevel,
            Boolean alsoCalibrateTaste,
            String tasteOverrideType,
            String tasteDimension,
            String tasteTag,
            Integer tasteScoreDelta,
            Long tournamentSessionId,
            Long winnerCandidateId,
            Integer targetVersion,
            String dependencyDigest) {
            this(episodeId, manifestId, screeningMediaId, episodeTimecodeMs,
                    fallbackShotId, regionBox, actionType, directorComment,
                    defectTags, preferredRepairLevel, alsoCalibrateTaste, tasteOverrideType,
                    tasteDimension, tasteTag, tasteScoreDelta, tournamentSessionId,
                    winnerCandidateId, targetVersion, dependencyDigest, null);
        }

    }

    public record ScreeningActionResult(
            ScreeningNoteView note,
            Long resolvedShotId,
            Long shotRelativeMs,
            SurgicalRepairRouterService.PrescriptionView repairPrescription,
            TasteAnchorView tasteAnchor,
            boolean signedOffRange) {
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public PolicyView upsertPolicy(Long projectId, UpsertPolicyRequest req) {
        if (req == null) {
            throw SupervisionException.invalid("自动驾驶策略参数不能为空");
        }
        String mode = (req.profileMode() == null || req.profileMode().isBlank())
                ? "BALANCED_SHOWRUNNER"
                : req.profileMode().trim().toUpperCase(Locale.ROOT);
        if (!VALID_PROFILE_MODES.contains(mode)) {
            throw SupervisionException.invalid("不支持的自动驾驶模式: " + mode);
        }

        int defaultB = 82;
        int defaultA = 88;
        boolean defaultSHuman = true;
        int defaultDivergence = 18;
        int defaultOverrun = 15;
        if ("CONSERVATIVE".equals(mode)) {
            defaultB = 92;
            defaultA = 95;
            defaultSHuman = true;
            defaultDivergence = 10;
            defaultOverrun = 5;
        } else if ("OVERNIGHT_AUTOPILOT".equals(mode)) {
            defaultB = 76;
            defaultA = 83;
            defaultSHuman = true;
            defaultDivergence = 22;
            defaultOverrun = 20;
        }

        int bMin = clampScore(req.bTierAutoApproveMinVlm(), defaultB);
        int aMin = clampScore(req.aTierAutoApproveMinVlm(), defaultA);
        boolean sRequireHuman = req.sTierRequireHuman() == null ? defaultSHuman : req.sTierRequireHuman();
        int maxDivergence = req.maxCriticRuleDivergence() == null
                ? defaultDivergence : Math.min(Math.max(req.maxCriticRuleDivergence(), 1), 60);
        int maxOverrun = req.maxBudgetOverrunPct() == null
                ? defaultOverrun : Math.min(Math.max(req.maxBudgetOverrunPct(), 0), 100);
        boolean enabled = req.enabled() == null || req.enabled();
        List<String> gates = (req.mandatoryHumanGates() == null || req.mandatoryHumanGates().isEmpty())
                ? DEFAULT_MANDATORY_GATES
                : req.mandatoryHumanGates().stream()
                        .filter(g -> g != null && !g.isBlank())
                        .map(g -> g.trim().toUpperCase(Locale.ROOT))
                        .distinct()
                        .toList();

        policyMapper.insertIgnoreIfAbsent(projectId, json.write(DEFAULT_MANDATORY_GATES));
        AutonomyGovernancePolicyEntity locked = policyMapper.selectByProjectForUpdate(projectId);
        LocalDateTime now = LocalDateTime.now();
        locked.setProfileMode(mode);
        locked.setBTierAutoApproveMinVlm(bMin);
        locked.setATierAutoApproveMinVlm(aMin);
        locked.setSTierRequireHuman(sRequireHuman ? 1 : 0);
        locked.setMandatoryHumanGatesJson(json.write(gates));
        locked.setMaxCriticRuleDivergence(maxDivergence);
        locked.setMaxBudgetOverrunPct(maxOverrun);
        locked.setEnabled(enabled ? 1 : 0);
        locked.setPolicyVersion(safeInt(locked.getPolicyVersion()) + 1);
        locked.setUpdateTime(now);
        policyMapper.updateById(locked);
        return toPolicyView(locked);
    }

    public PolicyView getPolicy(Long projectId) {
        AutonomyGovernancePolicyEntity row = policyMapper.selectOne(
                Wrappers.<AutonomyGovernancePolicyEntity>lambdaQuery()
                        .eq(AutonomyGovernancePolicyEntity::getProjectId, projectId)
                        .last("LIMIT 1"));
        if (row == null) {
            return new PolicyView(null, projectId, "BALANCED_SHOWRUNNER", 82, 88, true,
                    DEFAULT_MANDATORY_GATES, 18, 15, true, 1, null);
        }
        ownershipHelper.verifyPolicyProjectMatch(projectId, row);
        return toPolicyView(row);
    }

    public boolean hasExplicitEnabledPolicy(Long projectId) {
        AutonomyGovernancePolicyEntity row = policyMapper.selectOne(
                Wrappers.<AutonomyGovernancePolicyEntity>lambdaQuery()
                        .eq(AutonomyGovernancePolicyEntity::getProjectId, projectId)
                        .last("LIMIT 1"));
        return row != null && row.getEnabled() != null && row.getEnabled() == 1;
    }

    public List<String> resolveMatchedPositiveDimensions(Long projectId, List<Long> anchorIds) {
        if (anchorIds == null || anchorIds.isEmpty()) {
            return List.of();
        }
        List<TasteCalibrationAnchorEntity> rows = tasteAnchorMapper.selectList(
                Wrappers.<TasteCalibrationAnchorEntity>lambdaQuery()
                        .eq(TasteCalibrationAnchorEntity::getProjectId, projectId)
                        .in(TasteCalibrationAnchorEntity::getId, anchorIds)
                        .eq(TasteCalibrationAnchorEntity::getActive, 1)
                        .eq(TasteCalibrationAnchorEntity::getHumanOverrideType, "APPROVE_FALSE_FAIL"));
        Set<String> dims = new LinkedHashSet<>();
        for (TasteCalibrationAnchorEntity row : rows) {
            if (row.getTasteDimension() != null && !row.getTasteDimension().isBlank()) {
                dims.add(row.getTasteDimension());
            }
        }
        return new ArrayList<>(dims);
    }

    public List<AutonomyDecisionView> listDecisionAudits(Long projectId, Long episodeId, int limit) {
        if (episodeId != null) {
            ownershipHelper.verifyOptionalEpisodeOwnership(projectId, episodeId);
        }
        var query = Wrappers.<AutonomyDecisionAuditEntity>lambdaQuery()
                .eq(AutonomyDecisionAuditEntity::getProjectId, projectId);
        if (episodeId != null) {
            query.eq(AutonomyDecisionAuditEntity::getEpisodeId, episodeId);
        }
        query.orderByDesc(AutonomyDecisionAuditEntity::getId)
                .last("LIMIT " + Math.min(Math.max(limit, 1), 100));
        return auditMapper.selectList(query).stream().map(this::toAuditView).toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public TasteAnchorView recordTasteCalibration(Long projectId, RecordTasteRequest req, Long actorId) {
        if (req == null) {
            throw SupervisionException.invalid("审美校准样本参数不能为空");
        }
        String targetKind = ownershipHelper.validateTargetOwnership(projectId, req.targetKind(), req.targetId());
        String verifiedMedia = ownershipHelper.validateOptionalMediaReference(projectId, req.mediaId(), null);
        String overrideType = normalizeEnum(req.humanOverrideType(), VALID_OVERRIDE_TYPES, "纠偏类型");
        String dimension = normalizeEnum(req.tasteDimension(), VALID_TASTE_DIMENSIONS, "审美维度");
        if (req.tasteTag() == null || req.tasteTag().isBlank()) {
            throw SupervisionException.invalid("tasteTag 不能为空");
        }
        String tasteTag = req.tasteTag().trim().toUpperCase(Locale.ROOT);
        int delta = req.scorePenaltyOrBoost() == null
                ? ("REJECT_FALSE_PASS".equals(overrideType) ? -15 : 12)
                : req.scorePenaltyOrBoost();
        if (delta < -30 || delta > 30) {
            throw SupervisionException.invalid("校准偏移分 scorePenaltyOrBoost 必须在 -30 至 +30 之间");
        }
        if ("REJECT_FALSE_PASS".equals(overrideType) && delta > 0) {
            throw SupervisionException.invalid("REJECT_FALSE_PASS 纠偏样本偏移分必须 <= 0");
        }
        if ("APPROVE_FALSE_FAIL".equals(overrideType) && delta < 0) {
            throw SupervisionException.invalid("APPROVE_FALSE_FAIL 纠偏样本偏移分必须 >= 0");
        }

        LocalDateTime now = LocalDateTime.now();
        TasteCalibrationAnchorEntity entity = TasteCalibrationAnchorEntity.builder()
                .projectId(projectId)
                .targetKind(targetKind)
                .targetId(req.targetId())
                .mediaId(verifiedMedia)
                .vlmScoreAtOverride(req.vlmScoreAtOverride())
                .vlmVerdictAtOverride(trimToNull(req.vlmVerdictAtOverride()))
                .humanOverrideType(overrideType)
                .tasteDimension(dimension)
                .tasteTag(tasteTag)
                .directorNote(trimToNull(req.directorNote()))
                .scorePenaltyOrBoost(delta)
                .active(1)
                .createTime(now)
                .updateTime(now)
                .build();
        tasteAnchorMapper.insert(entity);

        // 同步沉淀至第一轮 AestheticMemoryService，实现全链路审美记忆回流
        String mediaRef = verifiedMedia == null ? null : MediaReference.of(verifiedMedia);
        String ruleType = "REJECT_FALSE_PASS".equals(overrideType)
                ? AestheticMemoryService.TYPE_DEFECT_AVOIDANCE
                : AestheticMemoryService.TYPE_DIRECTIVE;
        String ruleTitle = ("REJECT_FALSE_PASS".equals(overrideType) ? "审美纠偏打回：" : "审美纠偏放行：")
                + tasteTag;
        String ruleContent = "维度 " + dimension + "（校准偏移 " + (delta >= 0 ? "+" + delta : delta) + " 分）。"
                + (req.directorNote() == null || req.directorNote().isBlank() ? "" : req.directorNote().trim());
        aestheticMemoryService.createManualRule(
                projectId, ruleType, ruleTitle, ruleContent, null, targetKind, req.targetId(), mediaRef, actorId);

        if (eventOutboxService != null) {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("anchorId", entity.getId());
            payload.put("action", "RECORDED");
            payload.put("targetKind", targetKind);
            payload.put("targetId", req.targetId());
            payload.put("humanOverrideType", overrideType);
            payload.put("tasteDimension", dimension);
            payload.put("tasteTag", tasteTag);
            payload.put("scorePenaltyOrBoost", delta);
            payload.put("active", true);
            eventOutboxService.publishEvent(
                    projectId, null, Phase2bEventTypes.TASTE_CALIBRATION_UPDATED,
                    "tasteCalibration", entity.getId(), payload);
        }

        return toTasteView(entity);
    }

    public List<TasteAnchorView> listTasteCalibrations(Long projectId, boolean activeOnly) {
        var query = Wrappers.<TasteCalibrationAnchorEntity>lambdaQuery()
                .eq(TasteCalibrationAnchorEntity::getProjectId, projectId);
        if (activeOnly) {
            query.eq(TasteCalibrationAnchorEntity::getActive, 1);
        }
        query.orderByDesc(TasteCalibrationAnchorEntity::getId);
        return tasteAnchorMapper.selectList(query).stream().map(this::toTasteView).toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public TasteAnchorView toggleTasteCalibration(Long projectId, Long anchorId, boolean active) {
        TasteCalibrationAnchorEntity anchor = ownershipHelper.requireOwnedTasteAnchor(projectId, anchorId);
        anchor.setActive(active ? 1 : 0);
        anchor.setUpdateTime(LocalDateTime.now());
        tasteAnchorMapper.updateById(anchor);
        if (eventOutboxService != null) {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("anchorId", anchor.getId());
            payload.put("action", active ? "ENABLED" : "DISABLED");
            payload.put("tasteDimension", anchor.getTasteDimension());
            payload.put("tasteTag", anchor.getTasteTag());
            payload.put("active", active);
            eventOutboxService.publishEvent(
                    projectId, null, Phase2bEventTypes.TASTE_CALIBRATION_UPDATED,
                    "tasteCalibration", anchor.getId(), payload);
        }
        return toTasteView(anchor);
    }

    public TasteCalibrationPack getTasteCalibrationPack(Long projectId) {
        List<TasteAnchorView> actives = listTasteCalibrations(projectId, true);
        Map<String, Integer> offsets = new LinkedHashMap<>();
        List<TasteAnchorView> negatives = new ArrayList<>();
        List<TasteAnchorView> positives = new ArrayList<>();
        StringBuilder prompt = new StringBuilder();
        prompt.append("【总导演审美校准标尺】\n");
        for (TasteAnchorView a : actives) {
            offsets.merge(a.tasteDimension(), a.scorePenaltyOrBoost(), (x, y) -> clampDelta(x + y));
            if ("REJECT_FALSE_PASS".equals(a.humanOverrideType())) {
                negatives.add(a);
                prompt.append("- 负面否决 [").append(a.tasteTag()).append(" / ").append(a.tasteDimension())
                        .append("] (").append(a.scorePenaltyOrBoost()).append("分): ")
                        .append(a.directorNote() == null ? "严禁同类视觉缺陷" : a.directorNote()).append("\n");
            } else {
                positives.add(a);
                prompt.append("- 正向容忍/标杆 [").append(a.tasteTag()).append(" / ").append(a.tasteDimension())
                        .append("] (+").append(a.scorePenaltyOrBoost()).append("分): ")
                        .append(a.directorNote() == null ? "保留导演意图风格" : a.directorNote()).append("\n");
            }
        }
        if (actives.isEmpty()) {
            prompt.append("- 暂无自定义审美纠偏锚点，沿用项目默认审美阈值。");
        }
        return new TasteCalibrationPack(
                projectId, actives.size(), offsets, negatives, positives, prompt.toString().trim());
    }

    public CalibrationEvaluation applyTasteCalibration(Long projectId, int rawScore,
                                                       String targetKind, Long targetId,
                                                       List<String> tagsOrHints, String noteText) {
        List<TasteAnchorView> actives = listTasteCalibrations(projectId, true);
        int delta = 0;
        boolean redCard = false;
        List<Long> matchedIds = new ArrayList<>();
        Set<String> matchedTags = new LinkedHashSet<>();
        Set<String> normalizedHints = new LinkedHashSet<>();
        if (tagsOrHints != null) {
            for (String h : tagsOrHints) {
                if (h != null && !h.isBlank()) {
                    normalizedHints.add(h.trim().toUpperCase(Locale.ROOT));
                }
            }
        }
        String lowerNote = noteText == null ? "" : noteText.toLowerCase(Locale.ROOT);

        for (TasteAnchorView anchor : actives) {
            boolean matchesTag = normalizedHints.contains(anchor.tasteTag());
            boolean matchesTarget = targetKind != null && targetId != null
                    && targetKind.equalsIgnoreCase(anchor.targetKind())
                    && targetId.equals(anchor.targetId());
            boolean matchesNote = !lowerNote.isBlank()
                    && lowerNote.contains(anchor.tasteTag().toLowerCase(Locale.ROOT));
            if (!matchesTag && !matchesTarget && !matchesNote) {
                continue;
            }
            matchedIds.add(anchor.id());
            matchedTags.add(anchor.tasteTag());
            delta += anchor.scorePenaltyOrBoost();
            if ("REJECT_FALSE_PASS".equals(anchor.humanOverrideType()) && anchor.scorePenaltyOrBoost() <= -12) {
                redCard = true;
            }
        }
        int clampedDelta = clampDelta(delta);
        int calibrated = Math.min(100, Math.max(0, rawScore + clampedDelta));
        return new CalibrationEvaluation(
                rawScore, calibrated, clampedDelta, redCard, matchedIds, new ArrayList<>(matchedTags));
    }

    /**
     * 分级自动驾驶裁决器：
     * 自动放行符合策略且无红牌冲突的 B/A 级镜头并联动 PartialSignOffService + EventOutbox；
     * 必审里程碑、S 级旗舰镜头或分数/审美冲突一律精准挂起并上报 DecisionInboxService。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public AutonomyDecisionView evaluateAutonomyGate(Long projectId, EvaluateAutonomyRequest req, Long actorId) {
        if (req == null) {
            throw SupervisionException.invalid("自动驾驶裁决请求不能为空");
        }
        String targetKind = ownershipHelper.validateTargetOwnership(projectId, req.targetKind(), req.targetId());
        if (req.episodeId() != null) {
            ownershipHelper.verifyOptionalEpisodeOwnership(projectId, req.episodeId());
        }
        governanceService.lockTargetsForUpdate(projectId, List.of(
                new TargetGovernanceService.TargetKey(targetKind, req.targetId())));
        var live = dependencies.target(projectId, targetKind, req.targetId());
        boolean current = TargetKinds.SHOT.equals(targetKind)
                && live.matches(req.targetVersion(), req.dependencyDigest())
                && dependencies.hasVerifiedSources(projectId, req.targetId());
        PolicyView policy = getPolicy(projectId);
        ShotTierRoutingPlanEntity routePlan = TargetKinds.SHOT.equals(targetKind)
                ? routingPlanMapper.selectOne(Wrappers.<ShotTierRoutingPlanEntity>lambdaQuery()
                        .eq(ShotTierRoutingPlanEntity::getProjectId, projectId)
                        .eq(ShotTierRoutingPlanEntity::getShotId, req.targetId())
                        .last("LIMIT 1"))
                : null;
        String shotTier = resolveShotTierForAutonomy(req.shotTier(), routePlan);
        Long episodeId = req.episodeId() != null
                ? req.episodeId()
                : (routePlan == null ? null : routePlan.getEpisodeId());

        Integer rawScore = resolveRawVlmScore(projectId, targetKind, req.targetId(), req.rawVlmScore());
        boolean gatePassed = Boolean.TRUE.equals(req.deterministicGatePassed()) && current;
        int warnings = req.continuityWarningsCount() == null ? 0 : Math.max(0, req.continuityWarningsCount());
        int overrunPct = req.budgetOverrunPct() == null ? 0 : Math.max(0, req.budgetOverrunPct());

        CalibrationEvaluation calibration = rawScore == null ? null : applyTasteCalibration(
                projectId, rawScore, targetKind, req.targetId(), req.matchedTasteTags(), req.note());
        Integer calibrated = calibration == null ? null : calibration.calibratedScore();
        List<String> matched = calibration == null ? List.of() : calibration.matchedTags();

        String verdict;
        String reason;
        String inboxCategory = null;
        String milestoneUpper = req.milestoneCategory() == null
                ? "" : req.milestoneCategory().trim().toUpperCase(Locale.ROOT);

        if (!milestoneUpper.isBlank() && policy.mandatoryHumanGates().contains(milestoneUpper)) {
            verdict = VERDICT_HELD_MANDATORY;
            reason = "命中强制人工审批里程碑 [" + milestoneUpper + "]，自动驾驶挂起等待总导演拍板";
            inboxCategory = mapMilestoneToInboxCategory(milestoneUpper);
        } else if (ModelTierCapabilityRouterService.TIER_S.equals(shotTier) && policy.sTierRequireHuman()) {
            verdict = VERDICT_HELD_S_TIER;
            reason = "S 级旗舰镜头开启强制人工把关，挂起等待总导演选优拍板";
            inboxCategory = "EPISODE_CUT";
        } else if (!policy.enabled()) {
            verdict = VERDICT_ESCALATED_SCORE;
            reason = "当前项目已关闭分级自动驾驶，转为人工审批";
            inboxCategory = "EPISODE_CUT";
        } else if (calibration == null) {
            verdict = VERDICT_ESCALATED_SCORE;
            reason = "缺少视觉预审评分，请人工审阅";
            inboxCategory = "REWORK_LIMIT";
        } else if (calibration.redCardTriggered()) {
            verdict = VERDICT_ESCALATED_TASTE;
            reason = "命中总导演负面审美校准红牌标签 " + calibration.matchedTags()
                    + "，校准后得分 " + calibration.calibratedScore() + "（原始 " + rawScore + "），强制升级人类";
            inboxCategory = "REWORK_LIMIT";
        } else if (!gatePassed) {
            verdict = VERDICT_ESCALATED_SCORE;
            reason = current ? "确定性结构门禁未通过，禁止自动放行" : "审批依据缺失或已变化，请重新审阅";
            inboxCategory = "REWORK_LIMIT";
        } else if (overrunPct > policy.maxBudgetOverrunPct()) {
            verdict = VERDICT_ESCALATED_SCORE;
            reason = "当前预算超支 " + overrunPct + "% 超过阈值 " + policy.maxBudgetOverrunPct() + "%，升级人工拍板";
            inboxCategory = "BUDGET_EXCEEDED";
        } else {
            int requiredMin = ModelTierCapabilityRouterService.TIER_B.equals(shotTier)
                    ? policy.bTierAutoApproveMinVlm()
                    : policy.aTierAutoApproveMinVlm();
            int expectedRuleBaseline = warnings == 0 ? 88 : Math.max(55, 88 - warnings * 10);
            int divergence = Math.abs(rawScore - expectedRuleBaseline);
            if (divergence > policy.maxCriticRuleDivergence() && warnings > 0) {
                verdict = VERDICT_ESCALATED_TASTE;
                reason = "VLM 原始分 (" + rawScore + ") 与连续性规则基线 (" + expectedRuleBaseline
                        + ") 分差 " + divergence + " 超过阈值 " + policy.maxCriticRuleDivergence() + "，升级人类仲裁";
                inboxCategory = "REWORK_LIMIT";
            } else if (calibration.calibratedScore() < requiredMin) {
                verdict = VERDICT_ESCALATED_SCORE;
                reason = "校准后 VLM 分数 " + calibration.calibratedScore() + "（原始 " + rawScore
                        + "，偏移 " + calibration.totalDelta() + "）低于 " + shotTier + " 自动放行阈值 " + requiredMin;
                inboxCategory = "REWORK_LIMIT";
            } else if (!blindLabels.trusted(projectId, req.targetId(), rawScore)) {
                verdict = VERDICT_ESCALATED_SCORE;
                reason = "实测证据或分层校准不足，请人工复核";
                inboxCategory = "REWORK_LIMIT";
            } else {
                verdict = VERDICT_AUTO_APPROVED;
                reason = shotTier + " 镜头通过全部确定性门禁与审美校准（" + calibration.calibratedScore()
                        + " >= " + requiredMin + "），已自动完成局部签收";
            }
        }

        Long decisionId = null;
        if (VERDICT_AUTO_APPROVED.equals(verdict)) {
            if (leaseService != null) {
                leaseService.requireWriteAllowed(
                        projectId, targetKind, req.targetId(), SupervisionRequestContext.current().holderId());
            }
            TargetGovernanceService.GovernanceSnapshot currentGov =
                    governanceService.getSnapshot(projectId, targetKind, req.targetId());
            if (!TargetGovernanceState.LOCKED.name().equals(currentGov.state())
                    && !TargetGovernanceState.APPROVED.name().equals(currentGov.state())) {
                partialSignOffService.batchSignOff(
                        projectId,
                        new PartialSignOffService.BatchSignOffRequest(
                                List.of(new PartialSignOffService.TargetItemRef(
                                        targetKind, req.targetId(), "分级自动驾驶放行：" + reason,
                                        live.targetVersion(), live.dependencyDigest())),
                                List.of(),
                                false),
                        actorId);
            }
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("targetKind", targetKind);
            payload.put("targetId", req.targetId());
            payload.put("episodeId", episodeId);
            payload.put("shotTier", shotTier);
            payload.put("rawVlmScore", rawScore);
            payload.put("calibratedVlmScore", calibrated);
            payload.put("policyVersion", policy.policyVersion());
            payload.put("reason", reason);
            eventOutboxService.publishEvent(
                    projectId, null, Phase2bEventTypes.AUTONOMY_AUTO_APPROVED,
                    targetKind, req.targetId(), payload);
        } else {
            decisionId = ensurePendingDecision(
                    projectId, targetKind, req.targetId(),
                    VERDICT_HELD_MANDATORY.equals(verdict) ? "MILESTONE_LOCK" : "EXCEPTION_ESCALATION",
                    inboxCategory == null ? "EPISODE_CUT" : inboxCategory,
                    "自动驾驶挂起：" + targetKind + " #" + req.targetId(),
                    reason,
                    rawScore == null ? Map.of("verdict", verdict, "shotTier", shotTier)
                            : Map.of("verdict", verdict, "shotTier", shotTier, "rawVlmScore", rawScore,
                            "calibratedVlmScore", calibrated, "matchedTasteTags", matched),
                    actorId);
        }

        AutonomyDecisionAuditEntity audit = AutonomyDecisionAuditEntity.builder()
                .approvalScope(live.scope().name())
                .targetVersion(req.targetVersion())
                .dependencyDigest(current ? live.dependencyDigest() : null)
                .evidenceSnapshotJson(live.snapshot())
                .projectId(projectId)
                .episodeId(episodeId)
                .targetKind(targetKind)
                .targetId(req.targetId())
                .shotTier(shotTier)
                .rawVlmScore(rawScore)
                .calibratedVlmScore(calibrated)
                .deterministicGatePassed(gatePassed ? 1 : 0)
                .continuityWarningsCount(warnings)
                .policyVersion(policy.policyVersion())
                .verdict(verdict)
                .reasonDetail(truncate(reason, 980))
                .decisionInboxId(decisionId)
                .createdAt(LocalDateTime.now())
                .build();
        auditMapper.insert(audit);

        return new AutonomyDecisionView(
                audit.getId(),
                projectId,
                episodeId,
                targetKind,
                req.targetId(),
                shotTier,
                rawScore,
                calibrated,
                gatePassed,
                warnings,
                policy.policyVersion(),
                verdict,
                VERDICT_AUTO_APPROVED.equals(verdict),
                reason,
                decisionId,
                matched,
                audit.getCreatedAt());
    }

    /**
     * 总导演沉浸看片室聚合工作区：单次请求返回最新可播粗剪/预演、候选赛马对照、五轨对齐时间轴、校准热力分与省审统计。
     */
    public ScreeningWorkspaceView getScreeningWorkspace(Long projectId, Long episodeId, Long manifestId) {
        if (episodeId != null) {
            ownershipHelper.verifyOptionalEpisodeOwnership(projectId, episodeId);
        }
        TimelineManifestEntity manifest = resolveManifest(projectId, episodeId, manifestId);
        PolicyView policy = getPolicy(projectId);

        List<ScreeningNoteView> notes = listScreeningNotes(projectId, episodeId);
        Map<Long, Integer> noteCountByShot = new LinkedHashMap<>();
        for (ScreeningNoteView n : notes) {
            if (n.resolvedShotId() != null) {
                noteCountByShot.merge(n.resolvedShotId(), 1, Integer::sum);
            }
        }

        List<AutonomyDecisionView> audits = listDecisionAudits(projectId, episodeId, 50);
        Map<Long, String> latestAutonomyByShot = new LinkedHashMap<>();
        int autoApprovedCount = 0;
        for (AutonomyDecisionView a : audits) {
            if (a.autoApproved()) {
                autoApprovedCount++;
            }
            if (TargetKinds.SHOT.equals(a.targetKind())) {
                latestAutonomyByShot.putIfAbsent(a.targetId(), a.verdict());
            }
        }

        List<ShotTierRoutingPlanEntity> routingPlans = routingPlanMapper.selectList(
                Wrappers.<ShotTierRoutingPlanEntity>lambdaQuery()
                        .eq(ShotTierRoutingPlanEntity::getProjectId, projectId));
        Map<Long, ShotTierRoutingPlanEntity> planByShot = new LinkedHashMap<>();
        BigDecimal bTierSaved = BigDecimal.ZERO;
        for (ShotTierRoutingPlanEntity p : routingPlans) {
            planByShot.put(p.getShotId(), p);
            if (ModelTierCapabilityRouterService.TIER_B.equals(p.getShotTier())) {
                BigDecimal est = p.getEstimatedComputeUnits() == null ? BigDecimal.ZERO : p.getEstimatedComputeUnits();
                bTierSaved = bTierSaved.add(BigDecimal.valueOf(38.5).subtract(est).max(BigDecimal.ZERO));
            }
        }

        List<ScreeningTimelineShotView> timelineShots = new ArrayList<>();
        List<AnimaticAndTimelineService.TimecodeEntry> timecodeEntries = List.of();
        if (manifest != null && manifest.getTimecodeMapJson() != null && !manifest.getTimecodeMapJson().isBlank()) {
            timecodeEntries = json.read(manifest.getTimecodeMapJson(), TIMECODE_LIST);
        }
        List<Long> timelineShotIds = timecodeEntries.stream()
                .map(AnimaticAndTimelineService.TimecodeEntry::shotId)
                .filter(id -> id != null && id > 0)
                .distinct()
                .toList();

        // 跨阶段闭环 G：挂载 Phase 3A 叙事节拍标签、对白表演模式及最新 -14 LUFS 母带成片
        Long resolvedEpisodeId = episodeId != null ? episodeId : (manifest == null ? null : manifest.getEpisodeId());
        NarrativeBeatEpistemicService narrativeService = narrativeServiceProvider == null
                ? null : narrativeServiceProvider.getIfAvailable();
        Map<Long, List<String>> beatTypesByShot = (narrativeService == null || timelineShotIds.isEmpty())
                ? Map.of() : narrativeService.findBeatTypesByShotIds(projectId, timelineShotIds);

        PerformanceSoundscapeMasteringService soundscapeService = soundscapeServiceProvider == null
                ? null : soundscapeServiceProvider.getIfAvailable();
        Map<Long, PerformanceSoundscapeMasteringService.DialogueTrackView> dialogueByShot =
                (soundscapeService == null || timelineShotIds.isEmpty())
                        ? Map.of() : soundscapeService.getDialogueTracksByShotIds(projectId, timelineShotIds);

        PerformanceSoundscapeMasteringService.MasteredEpisodeJobView masteredJob = soundscapeService == null
                ? null : soundscapeService.getLatestMasteredJob(projectId, resolvedEpisodeId);

        for (var entry : timecodeEntries) {
            ShotTierRoutingPlanEntity rp = entry.shotId() == null ? null : planByShot.get(entry.shotId());
            VlmCriticReportEntity vlm = entry.shotId() == null
                    ? null : findLatestVlmReport(projectId, TargetKinds.SHOT, entry.shotId());
            Integer rawScore = vlm == null ? null : extractRawScoreFromReport(vlm);
            Integer calScore = vlm == null
                    ? null
                    : (hasCalibratedMetric(vlm)
                            ? vlm.getOverallScore()
                            : applyTasteCalibration(projectId, rawScore, TargetKinds.SHOT, entry.shotId(),
                                    List.of(), vlm.getSummary()).calibratedScore());
            List<String> beatTypes = entry.shotId() == null
                    ? List.of() : beatTypesByShot.getOrDefault(entry.shotId(), List.of());
            var dlgTrack = entry.shotId() == null ? null : dialogueByShot.get(entry.shotId());
            var evidence = entry.shotId() == null ? null : dependencies.target(projectId, TargetKinds.SHOT, entry.shotId());
            timelineShots.add(new ScreeningTimelineShotView(
                    entry.clipIndex(),
                    entry.shotId(),
                    entry.shotNumber(),
                    Math.round(entry.startSec() * 1000.0),
                    Math.round(entry.endSec() * 1000.0),
                    entry.durationSec(),
                    rp == null ? ModelTierCapabilityRouterService.TIER_A : rp.getShotTier(),
                    rp == null ? "H3_STANDARD" : rp.getSelectedModelCode(),
                    rp == null ? BigDecimal.valueOf(21.00) : rp.getEstimatedComputeUnits(),
                    entry.mediaResourceId(),
                    rawScore,
                    calScore,
                    vlm == null ? null : vlm.getVerdict(),
                    entry.shotId() == null ? null : latestAutonomyByShot.get(entry.shotId()),
                    entry.shotId() == null ? 0 : noteCountByShot.getOrDefault(entry.shotId(), 0),
                    beatTypes,
                    dlgTrack == null ? null : dlgTrack.deliveryMode(),
                    dlgTrack == null ? null : dlgTrack.lipsyncAlignmentScore(),
                    evidence == null ? null : evidence.targetVersion(),
                    evidence == null ? null : evidence.dependencyDigest()));
        }

        List<VariantTournamentService.TournamentSessionView> comparisons = tournamentService == null
                ? List.of()
                : tournamentService.listSessions(projectId, null);

        String roughCutMediaId = manifest == null ? null : manifest.getRoughCutMediaId();
        String animaticMediaId = manifest == null ? null : manifest.getAnimaticMediaId();
        String masteredMediaId = masteredJob == null ? null : masteredJob.masteredVideoMediaId();
        String activePlayback = masteredMediaId != null && !masteredMediaId.isBlank()
                ? masteredMediaId
                : (roughCutMediaId != null && !roughCutMediaId.isBlank() ? roughCutMediaId : animaticMediaId);

        return new ScreeningWorkspaceView(
                projectId,
                resolvedEpisodeId,
                manifest == null ? null : manifest.getId(),
                roughCutMediaId,
                animaticMediaId,
                masteredMediaId,
                masteredJob == null ? null : masteredJob.measuredLufs(),
                masteredJob == null ? null : masteredJob.measuredTruePeakDb(),
                masteredJob == null ? null : masteredJob.qcPassed(),
                masteredJob == null ? null : masteredJob.duckingWindowsCount(),
                masteredJob == null ? null : masteredJob.sfxMixedCount(),
                masteredJob == null ? null : masteredJob.lipsyncCheckedShots(),
                activePlayback,
                manifest == null || manifest.getTotalDurationSec() == null
                        ? (masteredJob == null ? 0.0 : masteredJob.durationMs() / 1000.0)
                        : manifest.getTotalDurationSec().doubleValue(),
                autoApprovedCount,
                bTierSaved,
                policy,
                timelineShots,
                comparisons,
                notes,
                audits);
    }

    /**
     * 看片室一键动作分派：按整集时间码反查 shotId 与镜内偏移，串联 SurgicalRepairRouterService / 审美校准 / 批量签收。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public ScreeningActionResult submitScreeningAction(Long projectId, SubmitScreeningActionRequest req,
                                                       Long actorId, boolean humanAction) {
        if (req == null) {
            throw SupervisionException.invalid("看片室动作参数不能为空");
        }
        String actionType = normalizeEnum(req.actionType(), VALID_ACTION_TYPES, "看片室操作类型");
        if ("BATCH_SIGN_OFF_RANGE".equals(actionType) || "SWAP_TOURNAMENT_WINNER".equals(actionType)) {
            SupervisionApproval.requireManager(humanAction);
        }
        if (req.directorComment() == null || req.directorComment().isBlank()) {
            throw SupervisionException.invalid("directorComment 不能为空");
        }
        if (req.episodeId() != null) {
            ownershipHelper.verifyOptionalEpisodeOwnership(projectId, req.episodeId());
        }
        String verifiedScreeningMedia = ownershipHelper.validateOptionalMediaReference(
                projectId, req.screeningMediaId(), null);
        long timecodeMs = req.episodeTimecodeMs() == null ? 0L : Math.max(0L, req.episodeTimecodeMs());

        Long resolvedShotId = null;
        Long shotRelativeMs = 0L;
        if (timelineService != null && (req.manifestId() != null || req.episodeId() != null)) {
            TimelineManifestEntity manifest = resolveManifest(projectId, req.episodeId(), req.manifestId());
            if (manifest != null && manifest.getTimecodeMapJson() != null && !manifest.getTimecodeMapJson().isBlank()) {
                var resolved = timelineService.resolveTimecode(projectId, manifest.getId(), timecodeMs / 1000.0);
                if (resolved.matched()) {
                    resolvedShotId = resolved.shotId();
                    shotRelativeMs = Math.round(resolved.relativeOffsetSec() * 1000.0);
                }
            }
        }
        if (resolvedShotId == null && req.fallbackShotId() != null) {
            ownershipHelper.verifyOptionalShotOwnership(projectId, req.fallbackShotId());
            resolvedShotId = req.fallbackShotId();
        }
        if (resolvedShotId != null) {
            ownershipHelper.verifyOptionalShotOwnership(projectId, resolvedShotId);
        }

        SurgicalRepairRouterService.PrescriptionView prescription = null;
        TasteAnchorView tasteAnchor = null;
        boolean signedOffRange = false;

        if ("ROUTE_REPAIR".equals(actionType)) {
            if (resolvedShotId == null) {
                throw SupervisionException.invalid("未能通过时间码反查出目标镜头，请提供 fallbackShotId 或先生成时间线清单");
            }
            if (repairRouterService == null) {
                throw SupervisionException.invalid("微创返修路由服务未装配");
            }
            prescription = repairRouterService.annotateAndCompile(
                    projectId,
                    new SurgicalRepairRouterService.AnnotateAndCompileRequest(
                            TargetKinds.SHOT,
                            resolvedShotId,
                            shotRelativeMs,
                            req.regionBox(),
                            req.directorComment(),
                            req.defectTags(),
                            verifiedScreeningMedia,
                            req.preferredRepairLevel(),
                            null, null, null, null, null,
                            false, req.manifestId()),
                    actorId,
                    humanAction);
            if (Boolean.TRUE.equals(req.alsoCalibrateTaste())) {
                tasteAnchor = recordTasteCalibration(
                        projectId,
                        new RecordTasteRequest(
                                TargetKinds.SHOT,
                                resolvedShotId,
                                verifiedScreeningMedia,
                                null, null,
                                req.tasteOverrideType() == null ? "REJECT_FALSE_PASS" : req.tasteOverrideType(),
                                req.tasteDimension() == null ? "CHARACTER_FACE_TEXTURE" : req.tasteDimension(),
                                req.tasteTag() == null ? "DIRECTOR_SCREENING_OVERRIDE" : req.tasteTag(),
                                req.directorComment(),
                                req.tasteScoreDelta()),
                        actorId);
            }
        } else if ("CALIBRATE_TASTE".equals(actionType)) {
            if (resolvedShotId == null) {
                throw SupervisionException.invalid("审美纠偏需要绑定目标镜头，请提供 fallbackShotId 或有效时间码");
            }
            tasteAnchor = recordTasteCalibration(
                    projectId,
                    new RecordTasteRequest(
                            TargetKinds.SHOT,
                            resolvedShotId,
                            verifiedScreeningMedia,
                            null, null,
                            req.tasteOverrideType() == null ? "REJECT_FALSE_PASS" : req.tasteOverrideType(),
                            req.tasteDimension() == null ? "LIGHTING_MOOD" : req.tasteDimension(),
                            req.tasteTag() == null ? "DIRECTOR_SCREENING_OVERRIDE" : req.tasteTag(),
                            req.directorComment(),
                            req.tasteScoreDelta()),
                    actorId);
        } else if ("BATCH_SIGN_OFF_RANGE".equals(actionType)) {
            List<PartialSignOffService.TargetItemRef> range = req.range();
            if (range == null && resolvedShotId != null) {
                range = List.of(new PartialSignOffService.TargetItemRef(TargetKinds.SHOT, resolvedShotId,
                        req.directorComment(), req.targetVersion(), req.dependencyDigest()));
            }
            if (range == null || range.isEmpty()) {
                throw SupervisionException.invalid("请选择待签收镜头");
            }
            var ids = new HashSet<Long>();
            for (var ref : range) {
                if (ref == null || !TargetKinds.SHOT.equals(ref.targetKind()) || ref.targetId() == null
                        || !ids.add(ref.targetId())) {
                    throw SupervisionException.invalid("请检查签收镜头清单");
                }
                var shot = ownershipHelper.findOwnedShot(projectId, ref.targetId());
                if (shot == null || req.episodeId() != null && !req.episodeId().equals(shot.getStoryboardEpisodeId())) {
                    throw SupervisionException.invalid("签收镜头不属于所选分集");
                }
            }
            if (resolvedShotId != null && !ids.contains(resolvedShotId)) {
                throw SupervisionException.invalid("签收范围须包含当前镜头");
            }
            partialSignOffService.batchSignOff(projectId,
                    new PartialSignOffService.BatchSignOffRequest(range, List.of(), humanAction), actorId);
            signedOffRange = true;
        } else if ("SWAP_TOURNAMENT_WINNER".equals(actionType)) {
            if (tournamentService == null
                    || req.tournamentSessionId() == null || req.tournamentSessionId() <= 0
                    || req.winnerCandidateId() == null || req.winnerCandidateId() <= 0) {
                throw SupervisionException.invalid(
                        "SWAP_TOURNAMENT_WINNER 必须提供有效的 tournamentSessionId 和 winnerCandidateId");
            }
            tournamentService.resolveSession(
                    projectId,
                    req.tournamentSessionId(),
                    new VariantTournamentService.ResolveTournamentRequest(
                            req.winnerCandidateId(), List.of(), req.directorComment()),
                    actorId);
        }

        ScreeningRoomNoteEntity noteEntity = ScreeningRoomNoteEntity.builder()
                .projectId(projectId)
                .episodeId(req.episodeId())
                .screeningMediaId(verifiedScreeningMedia)
                .episodeTimecodeMs(timecodeMs)
                .resolvedShotId(resolvedShotId)
                .shotRelativeMs(shotRelativeMs)
                .regionBoxJson(req.regionBox() == null ? null : json.write(req.regionBox()))
                .actionType(actionType)
                .directorComment(req.directorComment().trim())
                .repairPrescriptionId(prescription == null ? null : prescription.id())
                .tasteAnchorId(tasteAnchor == null ? null : tasteAnchor.id())
                .createdAt(LocalDateTime.now())
                .build();
        screeningNoteMapper.insert(noteEntity);

        return new ScreeningActionResult(
                toNoteView(noteEntity), resolvedShotId, shotRelativeMs, prescription, tasteAnchor, signedOffRange);
    }

    public List<ScreeningNoteView> listScreeningNotes(Long projectId, Long episodeId) {
        if (episodeId != null) {
            ownershipHelper.verifyOptionalEpisodeOwnership(projectId, episodeId);
        }
        var query = Wrappers.<ScreeningRoomNoteEntity>lambdaQuery()
                .eq(ScreeningRoomNoteEntity::getProjectId, projectId);
        if (episodeId != null) {
            query.eq(ScreeningRoomNoteEntity::getEpisodeId, episodeId);
        }
        query.orderByDesc(ScreeningRoomNoteEntity::getId).last("LIMIT 100");
        return screeningNoteMapper.selectList(query).stream().map(this::toNoteView).toList();
    }

    private TimelineManifestEntity resolveManifest(Long projectId, Long episodeId, Long manifestId) {
        if (timelineManifestMapper == null) {
            return null;
        }
        if (manifestId != null) {
            TimelineManifestEntity m = timelineManifestMapper.selectById(manifestId);
            if (m == null) {
                throw SupervisionException.notFound("时间线清单 #" + manifestId + " 不存在");
            }
            ownershipHelper.requireProjectMatch(projectId, m.getProjectId(), "时间线清单", manifestId);
            if (episodeId != null && m.getEpisodeId() != null && !episodeId.equals(m.getEpisodeId())) {
                throw SupervisionException.invalid("manifestId 与当前 episodeId 不匹配");
            }
            return m;
        }
        if (episodeId != null) {
            return timelineManifestMapper.selectOne(
                    Wrappers.<TimelineManifestEntity>lambdaQuery()
                            .eq(TimelineManifestEntity::getProjectId, projectId)
                            .eq(TimelineManifestEntity::getEpisodeId, episodeId)
                            .orderByDesc(TimelineManifestEntity::getUpdateTime)
                            .last("LIMIT 1"));
        }
        return timelineManifestMapper.selectOne(
                Wrappers.<TimelineManifestEntity>lambdaQuery()
                        .eq(TimelineManifestEntity::getProjectId, projectId)
                        .orderByDesc(TimelineManifestEntity::getUpdateTime)
                        .last("LIMIT 1"));
    }

    private VlmCriticReportEntity findLatestVlmReport(Long projectId, String targetKind, Long targetId) {
        if (vlmCriticReportMapper == null) {
            return null;
        }
        return vlmCriticReportMapper.selectOne(Wrappers.<VlmCriticReportEntity>lambdaQuery()
                .eq(VlmCriticReportEntity::getProjectId, projectId)
                .eq(VlmCriticReportEntity::getTargetKind, targetKind)
                .eq(VlmCriticReportEntity::getTargetId, targetId)
                .orderByDesc(VlmCriticReportEntity::getId)
                .last("LIMIT 1"));
    }

    private Integer resolveRawVlmScore(Long projectId, String targetKind, Long targetId, Integer explicit) {
        if (explicit != null) {
            return Math.min(100, Math.max(0, explicit));
        }
        VlmCriticReportEntity report = findLatestVlmReport(projectId, targetKind, targetId);
        return extractRawScoreFromReport(report);
    }

    private Integer extractRawScoreFromReport(VlmCriticReportEntity report) {
        if (report == null) {
            return null;
        }
        if (report.getSignalMetricsJson() != null && !report.getSignalMetricsJson().isBlank()) {
            Map<String, Object> metrics = json.read(report.getSignalMetricsJson(), MAP_TYPE);
            if (metrics != null && metrics.get("rawOverallScore") instanceof Number num) {
                return Math.min(100, Math.max(0, num.intValue()));
            }
        }
        return report.getOverallScore();
    }

    private boolean hasCalibratedMetric(VlmCriticReportEntity report) {
        if (report == null || report.getSignalMetricsJson() == null || report.getSignalMetricsJson().isBlank()) {
            return false;
        }
        Map<String, Object> metrics = json.read(report.getSignalMetricsJson(), MAP_TYPE);
        return metrics != null && metrics.get("calibratedOverallScore") instanceof Number;
    }

    private String resolveShotTierForAutonomy(String explicitTier, ShotTierRoutingPlanEntity plan) {
        if (explicitTier != null && !explicitTier.isBlank()) {
            String upper = explicitTier.trim().toUpperCase(Locale.ROOT);
            if (!ModelTierCapabilityRouterService.VALID_TIERS.contains(upper)) {
                throw SupervisionException.invalid("不支持的算力等级: " + explicitTier);
            }
            if (plan != null && (ModelTierCapabilityRouterService.TIER_S.equals(plan.getShotTier())
                    || ModelTierCapabilityRouterService.TIER_A.equals(plan.getShotTier())
                    && ModelTierCapabilityRouterService.TIER_B.equals(upper))) {
                return plan.getShotTier();
            }
            return upper;
        }
        if (plan != null && plan.getShotTier() != null) {
            return plan.getShotTier();
        }
        return ModelTierCapabilityRouterService.TIER_A;
    }

    private Long ensurePendingDecision(Long projectId, String targetKind, Long targetId,
                                       String decisionType, String category, String title,
                                       String summary, Map<String, Object> evidence, Long actorId) {
        if (decisionInboxMapper != null) {
            DecisionInboxEntity existing = decisionInboxMapper.selectOne(
                    Wrappers.<DecisionInboxEntity>lambdaQuery()
                            .eq(DecisionInboxEntity::getProjectId, projectId)
                            .eq(DecisionInboxEntity::getTargetKind, targetKind)
                            .eq(DecisionInboxEntity::getTargetId, targetId)
                            .eq(DecisionInboxEntity::getCategory, category)
                            .eq(DecisionInboxEntity::getStatus, "PENDING")
                            .last("LIMIT 1"));
            if (existing != null && dependencies.current(existing, List.of(targetId))) {
                return existing.getId();
            }
        }
        DecisionInboxService.DecisionView created = decisionInboxService.submit(
                projectId,
                new DecisionInboxService.SubmitDecisionRequest(
                        decisionType, category, title, summary,
                        targetKind, targetId, List.of(targetId),
                        evidence, "AUTONOMY_GATE", null, false),
                actorId);
        return created.id();
    }

    private String mapMilestoneToInboxCategory(String milestone) {
        return switch (milestone) {
            case "BIBLE_LOCK" -> "ASSET_LOOKDEV";
            case "ANIMATIC_PRE_VIZ" -> "ANIMATIC_PRE_VIZ";
            case "EPISODE_FINAL_CUT" -> "EPISODE_CUT";
            default -> "EPISODE_CUT";
        };
    }

    private PolicyView toPolicyView(AutonomyGovernancePolicyEntity e) {
        List<String> gates = (e.getMandatoryHumanGatesJson() == null || e.getMandatoryHumanGatesJson().isBlank())
                ? DEFAULT_MANDATORY_GATES
                : json.read(e.getMandatoryHumanGatesJson(), STRING_LIST);
        return new PolicyView(
                e.getId(),
                e.getProjectId(),
                e.getProfileMode(),
                safeInt(e.getBTierAutoApproveMinVlm(), 82),
                safeInt(e.getATierAutoApproveMinVlm(), 88),
                e.getSTierRequireHuman() == null || e.getSTierRequireHuman() == 1,
                gates == null ? DEFAULT_MANDATORY_GATES : gates,
                safeInt(e.getMaxCriticRuleDivergence(), 18),
                safeInt(e.getMaxBudgetOverrunPct(), 15),
                e.getEnabled() == null || e.getEnabled() == 1,
                safeInt(e.getPolicyVersion(), 1),
                e.getUpdateTime());
    }

    private TasteAnchorView toTasteView(TasteCalibrationAnchorEntity e) {
        return new TasteAnchorView(
                e.getId(),
                e.getProjectId(),
                e.getTargetKind(),
                e.getTargetId(),
                e.getMediaId(),
                e.getVlmScoreAtOverride(),
                e.getVlmVerdictAtOverride(),
                e.getHumanOverrideType(),
                e.getTasteDimension(),
                e.getTasteTag(),
                e.getDirectorNote(),
                safeInt(e.getScorePenaltyOrBoost(), 0),
                e.getActive() != null && e.getActive() == 1,
                e.getCreateTime());
    }

    private AutonomyDecisionView toAuditView(AutonomyDecisionAuditEntity e) {
        return new AutonomyDecisionView(
                e.getId(),
                e.getProjectId(),
                e.getEpisodeId(),
                e.getTargetKind(),
                e.getTargetId(),
                e.getShotTier(),
                e.getRawVlmScore(),
                e.getCalibratedVlmScore(),
                e.getDeterministicGatePassed() != null && e.getDeterministicGatePassed() == 1,
                safeInt(e.getContinuityWarningsCount(), 0),
                safeInt(e.getPolicyVersion(), 1),
                e.getVerdict(),
                VERDICT_AUTO_APPROVED.equals(e.getVerdict()),
                e.getReasonDetail(),
                e.getDecisionInboxId(),
                List.of(),
                e.getCreatedAt());
    }

    private ScreeningNoteView toNoteView(ScreeningRoomNoteEntity e) {
        SurgicalRepairRouterService.RegionBox box = null;
        if (e.getRegionBoxJson() != null && !e.getRegionBoxJson().isBlank()) {
            Map<String, Object> raw = json.read(e.getRegionBoxJson(), MAP_TYPE);
            if (raw != null && raw.get("x") instanceof Number x && raw.get("y") instanceof Number y
                    && raw.get("width") instanceof Number w && raw.get("height") instanceof Number h) {
                box = new SurgicalRepairRouterService.RegionBox(
                        BigDecimal.valueOf(x.doubleValue()),
                        BigDecimal.valueOf(y.doubleValue()),
                        BigDecimal.valueOf(w.doubleValue()),
                        BigDecimal.valueOf(h.doubleValue()));
            }
        }
        return new ScreeningNoteView(
                e.getId(),
                e.getProjectId(),
                e.getEpisodeId(),
                e.getScreeningMediaId(),
                e.getEpisodeTimecodeMs() == null ? 0L : e.getEpisodeTimecodeMs(),
                e.getResolvedShotId(),
                e.getShotRelativeMs(),
                box,
                e.getActionType(),
                e.getDirectorComment(),
                e.getRepairPrescriptionId(),
                e.getTasteAnchorId(),
                e.getCreatedAt());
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

    private int clampScore(Integer val, int defaultVal) {
        int raw = val == null ? defaultVal : val;
        return Math.min(100, Math.max(0, raw));
    }

    private int clampDelta(int val) {
        return Math.min(30, Math.max(-30, val));
    }

    private int safeInt(Integer v) {
        return v == null ? 0 : v;
    }

    private int safeInt(Integer v, int defaultVal) {
        return v == null ? defaultVal : v;
    }

    private String trimToNull(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        return s.trim();
    }

    private String truncate(String s, int maxLen) {
        if (s == null) {
            return null;
        }
        return s.length() <= maxLen ? s : s.substring(0, maxLen);
    }
}

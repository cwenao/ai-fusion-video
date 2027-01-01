package com.stonewu.fusion.service.supervision.phase3b;

import com.stonewu.fusion.service.supervision.HealthReviewBoundary;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.BlindLabelCalibrationService;
import com.stonewu.fusion.service.supervision.runtime.ExecutionPrincipal;
import com.stonewu.fusion.service.supervision.LayeredModelDefaultPolicyService;
import com.stonewu.fusion.service.supervision.CritiqueRulePromotionService;
import com.stonewu.fusion.service.supervision.ApprovalDependencyDigestService;
import com.stonewu.fusion.service.supervision.ApprovalScope;
import org.springframework.test.util.ReflectionTestUtils;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.storyboard.Storyboard;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.phase2a.PromptShotSpecEntity;
import com.stonewu.fusion.entity.supervision.phase2a.TimelineManifestEntity;
import com.stonewu.fusion.entity.supervision.phase3b.AutonomyGovernancePolicyEntity;
import com.stonewu.fusion.entity.supervision.phase3b.CrossEpisodeCircuitEventEntity;
import com.stonewu.fusion.entity.supervision.phase3b.ModelCapabilityProfileEntity;
import com.stonewu.fusion.entity.supervision.phase3b.SeasonBatchRunEntity;
import com.stonewu.fusion.entity.supervision.phase3b.SeasonDryRunReportEntity;
import com.stonewu.fusion.entity.supervision.phase3b.SeasonEpisodeDagNodeEntity;
import com.stonewu.fusion.entity.supervision.phase3b.ShotTierRoutingPlanEntity;
import com.stonewu.fusion.entity.supervision.phase3b.TasteCalibrationAnchorEntity;
import com.stonewu.fusion.mapper.asset.AssetMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardMapper;
import com.stonewu.fusion.mapper.supervision.DecisionInboxMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.PromptShotSpecMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.TimelineManifestMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.VlmCriticReportMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.AutonomyDecisionAuditMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.AutonomyGovernancePolicyMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.CrossEpisodeCircuitEventMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.ModelCapabilityProfileMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.ScreeningRoomNoteMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.SeasonBatchRunMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.SeasonDryRunReportMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.SeasonEpisodeDagNodeMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.ShotTierRoutingPlanMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.TasteCalibrationAnchorMapper;
import com.stonewu.fusion.repository.media.MediaResourceRepository;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.model.MediaResource;
import com.stonewu.fusion.service.supervision.AestheticMemoryService;
import com.stonewu.fusion.service.supervision.BudgetObservabilityService;
import com.stonewu.fusion.service.supervision.CanonicalTargetKey;
import com.stonewu.fusion.service.supervision.DecisionInboxService;
import com.stonewu.fusion.service.supervision.PartialSignOffService;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetGovernanceState;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.TargetLeaseService;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bOwnershipValidator;
import com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService;
import com.stonewu.fusion.service.supervision.phase2b.SurgicalRepairRouterService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Phase 3B 核心服务单元测试：
 * 覆盖 S/A/B 分级与 4 种方言编译、拉普拉斯胜率平滑与故障降级耗尽升级、2.5D 白名单与路径安全、
 * VLM 审美校准红牌与分级自动驾驶放行/挂起、看片室时间码反查派单、整季 Dry-Run、DAG 并行上限、跨集熔断与 403 IDOR。
 */
class Phase3bSupervisionServicesTests {
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final CanvasJson json = new CanvasJson(mapper);

    @SuppressWarnings("unchecked")
    private <T> ObjectProvider<T> providerOf(T instance) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(instance);
        return provider;
    }

    @Test
    void ownershipHelperBlocksCrossProjectShotsAssetsAndMedia() {
        MediaResourceRepository mediaRepo = mock(MediaResourceRepository.class);
        StoryboardMapper boardMapper = mock(StoryboardMapper.class);
        StoryboardItemMapper shotMapper = mock(StoryboardItemMapper.class);
        AssetMapper assetMapper = mock(AssetMapper.class);

        var baseValidator = new Phase2bOwnershipValidator(mediaRepo, boardMapper, shotMapper, assetMapper, null);
        var helper = new Phase3bOwnershipHelper(baseValidator, boardMapper, null, shotMapper, assetMapper);

        when(shotMapper.selectById(201L)).thenReturn(StoryboardItem.builder().id(201L).storyboardId(10L).build());
        when(boardMapper.selectById(10L)).thenReturn(Storyboard.builder().id(10L).projectId(999L).build());
        assertThatThrownBy(() -> helper.validateTargetOwnership(1L, TargetKinds.SHOT, 201L))
                .isInstanceOf(SupervisionException.class)
                .satisfies(ex -> assertThat(((SupervisionException) ex).getCode()).isEqualTo(403));

        when(assetMapper.selectById(301L)).thenReturn(Asset.builder().id(301L).projectId(888L).build());
        assertThatThrownBy(() -> helper.verifyAssetListOwnership(1L, List.of(301L), "共享资产"))
                .isInstanceOf(SupervisionException.class)
                .satisfies(ex -> assertThat(((SupervisionException) ex).getCode()).isEqualTo(403));

        String foreignMediaId = UUID.randomUUID().toString();
        MediaResource foreignMedia = new MediaResource(
                foreignMediaId, 999L, 1, 1L, 1L, "f.png", null, "READY", 1, null,
                LocalDateTime.now(), LocalDateTime.now());
        when(mediaRepo.get(foreignMediaId, false)).thenReturn(
                new MediaResourceRepository.Row(foreignMedia, "h", "b", 1L, null, null));
        assertThatThrownBy(() -> helper.validateOptionalMediaReference(1L, foreignMediaId, null))
                .isInstanceOf(SupervisionException.class)
                .satisfies(ex -> assertThat(((SupervisionException) ex).getCode()).isEqualTo(403));
    }

    @Test
    void compilesAllFourDialectsAndHandlesFallbackExhaustionEscalation() {
        ModelCapabilityProfileMapper profileMapper = mock(ModelCapabilityProfileMapper.class);
        ShotTierRoutingPlanMapper planMapper = mock(ShotTierRoutingPlanMapper.class);
        PromptShotSpecMapper specMapper = mock(PromptShotSpecMapper.class);
        DecisionInboxService inboxService = mock(DecisionInboxService.class);
        Phase2aManagedMediaHelper mediaHelper = mock(Phase2aManagedMediaHelper.class);
        Phase3bOwnershipHelper ownershipHelper = mock(Phase3bOwnershipHelper.class);

        var router = new ModelTierCapabilityRouterService(
                profileMapper, planMapper, providerOf(specMapper), providerOf(null), providerOf(null),
                inboxService, providerOf(null), providerOf(null), mediaHelper, ownershipHelper, null, json);

        ReflectionTestUtils.setField(router, "reviewBoundary", mock(HealthReviewBoundary.class));
        ReflectionTestUtils.setField(router, "policy", mock(LayeredModelDefaultPolicyService.class));
        // 换模型重编译时仍须带上当前生效的导演约束，并将约束快照纳入报价签名。
        var critique = mock(CritiqueRulePromotionService.class);
        when(critique.instructions(10L, 55L)).thenReturn(List.of("保持轴线方向"));
        ReflectionTestUtils.setField(router, "critiqueRules", critique);
        when(ownershipHelper.findOwnedShot(10L, 55L)).thenReturn(StoryboardItem.builder().id(55L).version(7).duration(BigDecimal.valueOf(4)).build());
        PromptShotSpecEntity spec = PromptShotSpecEntity.builder()
                .subjectVariantAnchors("林墨穿黑色风衣")
                .sceneLightingAnchor("雨夜霓虹冷光")
                .framingAndAxis("MCU 180度左轴")
                .cameraMovement("SLOW_PUSH_IN")
                .initialFrameState("林墨持伞停步")
                .atomicActionArc("林墨抬眼看向镜头")
                .endFrameHandoffState("定格于冷峻凝视")
                .styleAndNegativeGuards("avoid deformed hands, flicker")
                .build();
        String mediaA = UUID.randomUUID().toString();
        String mediaB = UUID.randomUUID().toString();
        String sceneM = UUID.randomUUID().toString();
        Map<String, Object> refs = Map.of(
                "firstFrameMediaId", mediaA,
                "lastFrameMediaId", mediaB,
                "subjectMediaIds", List.of(mediaA, mediaB),
                "sceneMediaId", sceneM);

        String h3 = router.compileModelDialect("STRUCTURED_8SLOT_H3", spec, null, null, refs, 3.5, null);
        assertThat(h3).contains("[SUBJECT] 林墨穿黑色风衣", "[NEGATIVE_GUARDS] avoid deformed hands");

        String flf = router.compileModelDialect("NATURAL_FLF_MOTION", spec, null, null, refs, 3.5, null);
        assertThat(flf).contains("firstFrame(" + mediaA + ")", "lastFrame(" + mediaB + ")", "Delta action:");

        String r2v = router.compileModelDialect("INDEXED_SUBJECT_R2V", spec, null, null, refs, 3.5, null);
        assertThat(r2v).contains("[@Subject1: media://" + mediaA, "[@Subject2: media://" + mediaB, "[@Scene: media://" + sceneM);

        String kb = router.compileModelDialect("KEN_BURNS_25D_SPEC", spec, null, null, refs, 3.0, "PAN_LEFT_TO_RIGHT");
        assertThat(kb).contains("PARALLAX_25D_FFMPEG", "PAN_LEFT_TO_RIGHT", "linear_pan_x");

        // 故障降级 -> 再失败 -> 耗尽自动上报 DecisionInboxService
        ModelCapabilityProfileEntity pFlagship = ModelCapabilityProfileEntity.builder()
                .id(1L).projectId(0L).modelCode("H3_FLAGSHIP").generationMode("FIRST_FRAME_I2V")
                .dialectFamily("STRUCTURED_8SLOT_H3").costUnitsPerSec(BigDecimal.valueOf(11.0))
                .priorAlpha(3).priorBeta(1).attemptCount(0).firstPassCount(0)
                .smoothedWinRate(BigDecimal.valueOf(0.7500)).fallbackModelCode("H3_STANDARD").enabled(1).build();
        ModelCapabilityProfileEntity pStandard = ModelCapabilityProfileEntity.builder()
                .id(2L).projectId(0L).modelCode("H3_STANDARD").generationMode("FIRST_FRAME_I2V")
                .dialectFamily("STRUCTURED_8SLOT_H3").costUnitsPerSec(BigDecimal.valueOf(6.0))
                .priorAlpha(3).priorBeta(1).attemptCount(0).firstPassCount(0)
                .smoothedWinRate(BigDecimal.valueOf(0.7500)).fallbackModelCode(null).enabled(1).build();

        when(profileMapper.selectList(any())).thenReturn(List.of(pFlagship, pStandard), List.of());
        when(profileMapper.selectOne(any())).thenReturn(pFlagship);
        when(profileMapper.selectByKeyForUpdate(eq(10L), eq("H3_FLAGSHIP"), eq("FIRST_FRAME_I2V"))).thenReturn(null);
        when(profileMapper.selectByKeyForUpdate(eq(10L), eq("H3_STANDARD"), eq("FIRST_FRAME_I2V"))).thenReturn(null);

        ShotTierRoutingPlanEntity plan = ShotTierRoutingPlanEntity.builder()
                .id(99L).projectId(10L).shotId(55L).shotTier("S_HERO").shotArchetype("OPENING_HOOK")
                .selectedModelCode("H3_FLAGSHIP").selectedGenerationMode("FIRST_FRAME_I2V")
                .dialectFamily("STRUCTURED_8SLOT_H3").tournamentBranchCount(3)
                .fallbackChainJson(json.write(List.of("H3_FLAGSHIP", "H3_STANDARD")))
                .referenceBindingsJson(json.write(refs))
                .attemptIndex(0).status("ROUTED").build();
        plan.setPurpose("FORMAL_PRINCIPAL_SHOOT");
        plan.setTargetVersion(7);
        plan.setPlanVersion(1L);
        plan.setFrozenQuoteJson(json.write(Map.of("duration", 4, "compiledDigest", json.hash(refs))));
        plan.setRoutingDigest(ApprovalDependencyDigestService.routingDigest(json, plan));
        when(planMapper.selectByProjectAndShotForUpdate(10L, 55L)).thenReturn(plan);

        var step1 = router.reportRouteOutcomeAndFallback(
                10L, new ModelTierCapabilityRouterService.ReportOutcomeRequest(55L, "TIMEOUT", "gateway 504", null), 7L);
        assertThat(step1.fellBack()).isTrue();
        assertThat(step1.exhaustedEscalated()).isFalse();
        assertThat(step1.plan().selectedModelCode()).isEqualTo("H3_STANDARD");
        assertThat(step1.plan().compiledDialectPrompt()).contains("保持轴线方向");
        assertThat(step1.plan().frozenQuote()).containsKey("critiqueDigest").containsEntry("compiledDigest", json.hash(refs));
        assertThat(step1.updatedProfile().smoothedWinRate()).isEqualByComparingTo(BigDecimal.valueOf(0.6000));

        // 第二次再失败 -> 降级链耗尽升级人类决策台
        when(inboxService.submit(eq(10L), any(), eq(7L))).thenReturn(new DecisionInboxService.DecisionView(
                777L, 10L, "EXCEPTION_ESCALATION", "REWORK_LIMIT", "t", "s", "PENDING",
                "shot", 55L, List.of(55L), Map.of(), 7L, "MODEL_ROUTER", null, null, null, null, null, null, Map.of(), 0, null, null));
        var step2 = router.reportRouteOutcomeAndFallback(
                10L, new ModelTierCapabilityRouterService.ReportOutcomeRequest(55L, "MOTION_COLLAPSE", "arms glitch", null), 7L);
        assertThat(step2.exhaustedEscalated()).isTrue();
        assertThat(step2.decisionInboxId()).isEqualTo(777L);
        assertThat(step2.plan().status()).isEqualTo("EXHAUSTED_ESCALATED");

        // 2.5D 白名单拒绝非法运镜预设（防 FFmpeg 滤镜注入）
        assertThatThrownBy(() -> router.renderBTier25dMotion(
                10L,
                new ModelTierCapabilityRouterService.Render25dRequest(55L, mediaA, "INJECT;rm -rf /", 3.0, 640, 360, 24, false),
                new CanvasActor(7L, 1L), false))
                .isInstanceOf(SupervisionException.class)
                .satisfies(ex -> assertThat(((SupervisionException) ex).getCode()).isEqualTo(400));

        // targetDurationSec 拒绝 NaN / Infinity / 非正数
        assertThatThrownBy(() -> router.classifyAndRouteShot(
                10L,
                new ModelTierCapabilityRouterService.ClassifyAndRouteRequest(
                        null, 55L, null, null, 1, 50, false, 1, null, null, List.of(), null,
                        Double.NaN, false, Map.of())))
                .isInstanceOf(SupervisionException.class)
                .satisfies(ex -> assertThat(((SupervisionException) ex).getCode()).isEqualTo(400));
        assertThatThrownBy(() -> router.classifyAndRouteShot(
                10L,
                new ModelTierCapabilityRouterService.ClassifyAndRouteRequest(
                        null, 55L, null, null, 1, 50, false, 1, null, null, List.of(), null,
                        Double.POSITIVE_INFINITY, false, Map.of())))
                .isInstanceOf(SupervisionException.class)
                .satisfies(ex -> assertThat(((SupervisionException) ex).getCode()).isEqualTo(400));
    }

    @Test
    void autonomyGateEnforcesMilestonesSTierTasteRedCardAndAutoApprovesCleanBTier() {
        AutonomyGovernancePolicyMapper policyMapper = mock(AutonomyGovernancePolicyMapper.class);
        AutonomyDecisionAuditMapper auditMapper = mock(AutonomyDecisionAuditMapper.class);
        TasteCalibrationAnchorMapper tasteMapper = mock(TasteCalibrationAnchorMapper.class);
        ScreeningRoomNoteMapper noteMapper = mock(ScreeningRoomNoteMapper.class);
        ShotTierRoutingPlanMapper planMapper = mock(ShotTierRoutingPlanMapper.class);
        TimelineManifestMapper manifestMapper = mock(TimelineManifestMapper.class);
        AestheticMemoryService aestheticService = mock(AestheticMemoryService.class);
        PartialSignOffService signOffService = mock(PartialSignOffService.class);
        DecisionInboxService inboxService = mock(DecisionInboxService.class);
        TargetGovernanceService govService = mock(TargetGovernanceService.class);
        TargetLeaseService leaseService = mock(TargetLeaseService.class);
        ReactiveEventOutboxService outboxService = mock(ReactiveEventOutboxService.class);
        AnimaticAndTimelineService timelineService = mock(AnimaticAndTimelineService.class);
        SurgicalRepairRouterService repairService = mock(SurgicalRepairRouterService.class);
        Phase3bOwnershipHelper ownershipHelper = mock(Phase3bOwnershipHelper.class);

        var service = new AutonomyPolicyAndScreeningService(
                policyMapper, auditMapper, tasteMapper, noteMapper, planMapper,
                providerOf(mock(VlmCriticReportMapper.class)),
                providerOf(manifestMapper),
                providerOf(mock(DecisionInboxMapper.class)),
                aestheticService, signOffService, inboxService, govService,
                providerOf(leaseService), outboxService, providerOf(timelineService),
                providerOf(repairService), providerOf(null), ownershipHelper, json);

        when(ownershipHelper.validateTargetOwnership(eq(1L), eq("shot"), anyLong())).thenReturn("shot");
        when(policyMapper.selectOne(any())).thenReturn(AutonomyGovernancePolicyEntity.builder()
                .id(1L).projectId(1L).profileMode("BALANCED_SHOWRUNNER")
                .bTierAutoApproveMinVlm(82).aTierAutoApproveMinVlm(88).sTierRequireHuman(1)
                .mandatoryHumanGatesJson(json.write(List.of("BIBLE_LOCK", "ANIMATIC_PRE_VIZ", "EPISODE_FINAL_CUT")))
                .maxCriticRuleDivergence(18).maxBudgetOverrunPct(15).enabled(1).policyVersion(2).build());
        when(inboxService.submit(eq(1L), any(), anyLong())).thenReturn(new DecisionInboxService.DecisionView(
                801L, 1L, "EXCEPTION_ESCALATION", "REWORK_LIMIT", "t", "s", "PENDING",
                "shot", 11L, List.of(11L), Map.of(), 7L, "AUTONOMY_GATE", null, null, null, null, null, null, Map.of(), 0, null, null));
        when(govService.getSnapshot(eq(1L), eq("shot"), anyLong())).thenReturn(
                new TargetGovernanceService.GovernanceSnapshot(
                        1L, 1L, "shot", 11L, "IN_REVIEW", 1, null, null, null, null, null, null, 1, 0, List.of(), null, null, null));

        var dependencies = mock(ApprovalDependencyDigestService.class);
        ReflectionTestUtils.setField(service, "dependencies", dependencies);
        var labels = mock(BlindLabelCalibrationService.class);
        ReflectionTestUtils.setField(service, "blindLabels", labels);
        when(labels.trusted(1L, 11L, 86)).thenReturn(true);
        when(dependencies.hasVerifiedSources(1L, 11L)).thenReturn(true);
        when(dependencies.target(1L, "shot", 11L)).thenReturn(
                new ApprovalDependencyDigestService.Evidence(ApprovalScope.SHOT_SIGNOFF, 2, "digest", "{}"));
        // 1) 必审里程碑挂起
        when(tasteMapper.selectList(any())).thenReturn(List.of());
        var milestone = service.evaluateAutonomyGate(1L, new AutonomyPolicyAndScreeningService.EvaluateAutonomyRequest(
                null, "shot", 11L, "ANIMATIC_PRE_VIZ", "B_TRANSITION", 96, true, 0, 0, List.of(), null, 2, "digest"), 7L);
        assertThat(milestone.verdict()).isEqualTo(AutonomyPolicyAndScreeningService.VERDICT_HELD_MANDATORY);
        assertThat(milestone.autoApproved()).isFalse();

        // 2) S_HERO 强人工把关
        var sHeld = service.evaluateAutonomyGate(1L, new AutonomyPolicyAndScreeningService.EvaluateAutonomyRequest(
                null, "shot", 11L, null, "S_HERO", 96, true, 0, 0, List.of(), null, 2, "digest"), 7L);
        assertThat(sHeld.verdict()).isEqualTo(AutonomyPolicyAndScreeningService.VERDICT_HELD_S_TIER);

        // 3) 干净 B 级镜头自动放行 -> 联动 PartialSignOffService + EventOutbox
        var bAuto = service.evaluateAutonomyGate(1L, new AutonomyPolicyAndScreeningService.EvaluateAutonomyRequest(
                null, "shot", 11L, null, "B_TRANSITION", 86, true, 0, 0, List.of(), null, 2, "digest"), 7L);
        assertThat(bAuto.autoApproved()).isTrue();
        assertThat(bAuto.verdict()).isEqualTo(AutonomyPolicyAndScreeningService.VERDICT_AUTO_APPROVED);
        verify(signOffService).batchSignOff(eq(1L), any(), eq(7L));
        verify(outboxService).publishEvent(eq(1L), eq(null), eq(Phase2bEventTypes.AUTONOMY_AUTO_APPROVED),
                eq("shot"), eq(11L), any());

        // 4) 负面审美纠偏锚点符号校验与红牌拦截
        assertThatThrownBy(() -> service.recordTasteCalibration(
                1L,
                new AutonomyPolicyAndScreeningService.RecordTasteRequest(
                        "shot", 11L, null, 92, "PASS", "REJECT_FALSE_PASS",
                        "CHARACTER_FACE_TEXTURE", "PLASTIC_FACE", "过塑", 10),
                7L))
                .isInstanceOf(SupervisionException.class);

        when(tasteMapper.selectList(any())).thenReturn(List.of(TasteCalibrationAnchorEntity.builder()
                .id(50L).projectId(1L).targetKind("shot").targetId(99L)
                .humanOverrideType("REJECT_FALSE_PASS").tasteDimension("CHARACTER_FACE_TEXTURE")
                .tasteTag("PLASTIC_OVER_SMOOTH_FACE").scorePenaltyOrBoost(-16).active(1).build()));
        var tasteBlocked = service.evaluateAutonomyGate(1L, new AutonomyPolicyAndScreeningService.EvaluateAutonomyRequest(
                null, "shot", 11L, null, "B_TRANSITION", 92, true, 0, 0, List.of("PLASTIC_OVER_SMOOTH_FACE"), null, 2, "digest"), 7L);
        assertThat(tasteBlocked.verdict()).isEqualTo(AutonomyPolicyAndScreeningService.VERDICT_ESCALATED_TASTE);
        assertThat(tasteBlocked.calibratedVlmScore()).isEqualTo(76);

        // 5) 看片室时间码反查并派发返修处方
        TimelineManifestEntity manifest = TimelineManifestEntity.builder()
                .id(12L).projectId(1L).episodeId(5L).timecodeMapJson("[{}]").build();
        when(manifestMapper.selectById(12L)).thenReturn(manifest);
        when(timelineService.resolveTimecode(1L, 12L, 4.5)).thenReturn(
                new AnimaticAndTimelineService.TimecodeResolution(
                        12L, 4.5, true, 1, 11L, "1-2", 9L, 3.3, 5.0, 1.2, "SCENE_HARD_CUT", null));
        when(repairService.annotateAndCompile(eq(1L), any(), eq(7L), eq(true))).thenReturn(
                new SurgicalRepairRouterService.PrescriptionView(
                        901L, 1L, 902L, "shot", 11L, 1200L, null, "修手", List.of(),
                        "L2_ANCHORED_CONTROLLED_REGEN", "ISSUED", "summary", null, null, null, 30, null, null, null, null, null));
        var action = service.submitScreeningAction(1L,
                new AutonomyPolicyAndScreeningService.SubmitScreeningActionRequest(
                        5L, 12L, null, 4500L, null, null, "ROUTE_REPAIR",
                        "修手部穿帮", List.of(), null, false, null, null, null, null, null, null, null, null),
                7L, true);
        assertThat(action.resolvedShotId()).isEqualTo(11L);
        assertThat(action.shotRelativeMs()).isEqualTo(1200L);
        assertThat(action.repairPrescription()).isNotNull();
        assertThat(action.repairPrescription().id()).isEqualTo(901L);

        // 6) SWAP_TOURNAMENT_WINNER 缺参必须显式报 400（禁止静默跳过落假批注）
        assertThatThrownBy(() -> service.submitScreeningAction(1L,
                new AutonomyPolicyAndScreeningService.SubmitScreeningActionRequest(
                        5L, 12L, null, 4500L, null, null, "SWAP_TOURNAMENT_WINNER",
                        "切换赛马胜者", List.of(), null, false, null, null, null, null, null, null, null, null),
                7L, true))
                .isInstanceOf(SupervisionException.class)
                .satisfies(ex -> assertThat(((SupervisionException) ex).getCode()).isEqualTo(400));
    }

    @Test
    void seasonDagDryRunCircuitBreakAndRecoveryWorkDeterministically() {
        SeasonBatchRunMapper batchMapper = mock(SeasonBatchRunMapper.class);
        SeasonEpisodeDagNodeMapper nodeMapper = mock(SeasonEpisodeDagNodeMapper.class);
        CrossEpisodeCircuitEventMapper circuitMapper = mock(CrossEpisodeCircuitEventMapper.class);
        SeasonDryRunReportMapper dryRunMapper = mock(SeasonDryRunReportMapper.class);
        ModelTierCapabilityRouterService routerService = mock(ModelTierCapabilityRouterService.class);
        AutonomyPolicyAndScreeningService autonomyService = mock(AutonomyPolicyAndScreeningService.class);
        BudgetObservabilityService budgetService = mock(BudgetObservabilityService.class);
        TargetGovernanceService govService = mock(TargetGovernanceService.class);
        ReactiveEventOutboxService outboxService = mock(ReactiveEventOutboxService.class);
        Phase3bOwnershipHelper ownershipHelper = mock(Phase3bOwnershipHelper.class);

        var service = new SeasonBatchDagAndCircuitBreakerService(
                batchMapper, nodeMapper, circuitMapper, dryRunMapper,
                routerService, autonomyService, budgetService, providerOf(null),
                govService, outboxService, ownershipHelper, json);
        ReflectionTestUtils.setField(service, "charges", mock(ChargeLedgerService.class));

        when(ownershipHelper.findProjectStoryboardEpisodes(1L)).thenReturn(List.of());
        when(autonomyService.getPolicy(1L)).thenReturn(new AutonomyPolicyAndScreeningService.PolicyView(
                1L, 1L, "BALANCED_SHOWRUNNER", 82, 88, true,
                List.of("BIBLE_LOCK", "ANIMATIC_PRE_VIZ", "EPISODE_FINAL_CUT"), 18, 15, true, 1, null));
        when(routerService.listProfiles(1L)).thenReturn(List.of());
        when(budgetService.getBudgetStatus(1L)).thenReturn(new BudgetObservabilityService.BudgetStatus(
                1L, 500, 80, 100, 400, 20.0, 10, 50, 0, 0, true, false, false, 0, List.of(), null));
        AtomicLong dryId = new AtomicLong(1);
        doAnswer(inv -> {
            SeasonDryRunReportEntity e = inv.getArgument(0);
            e.setId(dryId.getAndIncrement());
            return 1;
        }).when(dryRunMapper).insert(any(SeasonDryRunReportEntity.class));

        var dryRun = service.simulateDryRun(1L, new SeasonBatchDagAndCircuitBreakerService.DryRunRequest(List.of(1, 2)));
        assertThat(dryRun.totalEpisodes()).isEqualTo(2);
        assertThat(dryRun.totalShots()).isEqualTo(24);
        assertThat(dryRun.budgetSufficient()).isFalse();
        assertThat(dryRun.readinessWarnings()).anyMatch(w -> w.contains("未拆镜"));

        // 熔断与解冻验证
        SeasonBatchRunEntity batch = SeasonBatchRunEntity.builder()
                .id(10L).projectId(1L).batchCode("B1").maxParallelEpisodes(2)
                .status("RUNNING").activeCircuitBreaks(0).version(0).build();
        SeasonEpisodeDagNodeEntity nEp1 = SeasonEpisodeDagNodeEntity.builder()
                .id(101L).batchId(10L).projectId(1L).episodeNumber(1).stageCode("EP_VIDEO_GENERATION")
                .dependsOnNodeIdsJson("[]").sharedAssetIdsJson("[\"ASSET:900\"]").status("SUCCEEDED").estimatedUnits(200).build();
        SeasonEpisodeDagNodeEntity nEp2 = SeasonEpisodeDagNodeEntity.builder()
                .id(102L).batchId(10L).projectId(1L).episodeNumber(2).stageCode("EP_VIDEO_GENERATION")
                .dependsOnNodeIdsJson("[]").sharedAssetIdsJson("[\"ASSET:900\"]").status("READY").estimatedUnits(240).build();
        SeasonEpisodeDagNodeEntity nEp3Indep = SeasonEpisodeDagNodeEntity.builder()
                .id(103L).batchId(10L).projectId(1L).episodeNumber(3).stageCode("EP_VIDEO_GENERATION")
                .dependsOnNodeIdsJson("[]").sharedAssetIdsJson("[\"ASSET:999\"]").status("READY").estimatedUnits(180).build();

        when(ownershipHelper.requireOwnedBatch(1L, 10L)).thenReturn(batch);
        when(batchMapper.selectByIdForUpdate(10L)).thenReturn(batch);
        when(nodeMapper.selectBatchNodesForUpdate(10L)).thenReturn(List.of(nEp1, nEp2, nEp3Indep));
        when(ownershipHelper.validateTargetOwnership(1L, "asset", 900L)).thenReturn("asset");
        when(ownershipHelper.validateTargetOwnership(1L, "storyboardScene", 900L)).thenReturn("storyboardScene");
        doAnswer(inv -> {
            CrossEpisodeCircuitEventEntity e = inv.getArgument(0);
            e.setId(555L);
            return 1;
        }).when(circuitMapper).insert(any(CrossEpisodeCircuitEventEntity.class));

        // 跨表同号防碰撞：标脏 storyboardScene #900 绝不能误冻结仅引用 ASSET:900 的第 2 集节点
        when(batchMapper.selectList(any())).thenReturn(List.of(batch));
        var noCollision = service.autoTripCircuitsForDirtyAssets(
                1L, TargetKinds.STORYBOARD_SCENE, 900L,
                Set.of(new CanonicalTargetKey.DirtyTargetRef(TargetKinds.STORYBOARD_SCENE, 900L)),
                "同号场景标脏");
        assertThat(noCollision).isEmpty();
        assertThat(nEp2.getStatus()).isEqualTo("READY");

        var tripped = service.tripCircuitBreaker(
                1L, 10L, new SeasonBatchDagAndCircuitBreakerService.TripCircuitRequest(
                        1, "asset", 900L, "主角换装", true), 7L);
        assertThat(tripped.frozenNodeIds()).containsExactly(102L);
        assertThat(tripped.preventedWasteUnits()).isEqualTo(240);
        assertThat(nEp2.getStatus()).isEqualTo("FROZEN_CIRCUIT_BREAK");
        assertThat(nEp3Indep.getStatus()).isEqualTo("READY");

        // 资产仍处于 DIRTY -> 禁止解冻
        CrossEpisodeCircuitEventEntity storedEvent = CrossEpisodeCircuitEventEntity.builder()
                .id(555L).projectId(1L).batchId(10L).sourceEpisodeNumber(1)
                .dirtyTargetKind("asset").dirtyTargetId(900L)
                .affectedEpisodeNumbersJson("[2]").frozenNodeIdsJson("[102]")
                .preventedWasteUnits(240).status("TRIPPED").build();
        when(circuitMapper.selectOne(any())).thenReturn(storedEvent);
        when(circuitMapper.selectByIdForUpdate(555L)).thenReturn(storedEvent);

        // 手动重复 trip 同一目标保持幂等：不新增事件、不二次累加计数、不重发 Outbox
        var repeatTrip = service.tripCircuitBreaker(
                1L, 10L, new SeasonBatchDagAndCircuitBreakerService.TripCircuitRequest(
                        1, "asset", 900L, "重复熔断", false), 7L);
        assertThat(repeatTrip.id()).isEqualTo(555L);
        assertThat(batch.getActiveCircuitBreaks()).isEqualTo(1);
        verify(circuitMapper, times(1)).insert(any(CrossEpisodeCircuitEventEntity.class));
        verify(outboxService, times(1)).publishEvent(
                eq(1L), eq(null), eq(Phase2bEventTypes.CROSS_EPISODE_CIRCUIT_TRIPPED),
                eq("seasonBatch"), eq(10L), any());

        // 跨项目 linkedRunId 必须在 completeDagNode 被拦截为 403 ACCESS_DENIED
        when(ownershipHelper.requireOwnedProductionRun(1L, 7777L))
                .thenThrow(new SupervisionException(403, "ACCESS_DENIED", "Production Run 不属于当前项目", Map.of()));
        assertThatThrownBy(() -> service.completeDagNode(
                1L, 10L, 103L,
                new SeasonBatchDagAndCircuitBreakerService.CompleteNodeRequest("SUCCEEDED", 10, 7777L, "w1", 1L, "token", 1L),
                new ExecutionPrincipal(1L, null, null)))
                .isInstanceOf(SupervisionException.class)
                .satisfies(ex -> assertThat(((SupervisionException) ex).getCode()).isEqualTo(403));
        verify(nodeMapper, never()).updateById(nEp3Indep);
        when(govService.getSnapshot(1L, "asset", 900L)).thenReturn(
                new TargetGovernanceService.GovernanceSnapshot(
                        1L, 1L, "asset", 900L, TargetGovernanceState.DIRTY.name(), 2,
                        null, null, null, "dirty", "asset", 900L, 0, 0, List.of(), null, null, null));
        assertThatThrownBy(() -> service.recoverCircuitBreaker(
                1L, 10L, new SeasonBatchDagAndCircuitBreakerService.RecoverCircuitRequest(555L, "try"), 7L))
                .isInstanceOf(SupervisionException.class)
                .satisfies(ex -> assertThat(((SupervisionException) ex).getCode()).isEqualTo(409));

        // 资产恢复 APPROVED -> 成功解冻
        when(govService.getSnapshot(1L, "asset", 900L)).thenReturn(
                new TargetGovernanceService.GovernanceSnapshot(
                        1L, 1L, "asset", 900L, TargetGovernanceState.APPROVED.name(), 3,
                        null, null, null, null, null, null, 1, 0, List.of(), null, null, null));
        var recovered = service.recoverCircuitBreaker(
                1L, 10L, new SeasonBatchDagAndCircuitBreakerService.RecoverCircuitRequest(555L, "clean"), 7L);
        assertThat(recovered.status()).isEqualTo("RECOVERED");
        assertThat(nEp2.getStatus()).isEqualTo("READY");
        assertThat(batch.getStatus()).isEqualTo("RUNNING");
    }
}

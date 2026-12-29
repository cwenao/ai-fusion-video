package com.stonewu.fusion.service.supervision.phase4b;

import org.springframework.test.util.ReflectionTestUtils;
import com.stonewu.fusion.service.supervision.ReshootPlanService;
import com.stonewu.fusion.service.supervision.ReshootFreezeRegistry;
import com.stonewu.fusion.service.supervision.ArtifactProvenance;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.entity.storyboard.Storyboard;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.DecisionInboxEntity;
import com.stonewu.fusion.entity.supervision.TargetGovernanceEntity;
import com.stonewu.fusion.entity.supervision.phase2a.BibleCharacterVariantEntity;
import com.stonewu.fusion.entity.supervision.phase2a.BibleSceneRigEntity;
import com.stonewu.fusion.entity.supervision.phase2b.EventOutboxEntity;
import com.stonewu.fusion.entity.supervision.phase3a.SoundscapeEpisodeMixPlanEntity;
import com.stonewu.fusion.entity.supervision.phase4b.DirectorDirectiveEntity;
import com.stonewu.fusion.entity.supervision.phase4b.ExecutiveDecisionBriefEntity;
import com.stonewu.fusion.mapper.storyboard.StoryboardEpisodeMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardMapper;
import com.stonewu.fusion.mapper.supervision.DecisionInboxMapper;
import com.stonewu.fusion.mapper.supervision.TargetGovernanceMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.BibleCharacterVariantMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.BibleSceneRigMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.ProductionRunMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.ShotRecipeMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.SoundscapeEpisodeMixPlanMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.DeadEndMemoryMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.DirectorDirectiveMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.ExecutiveDecisionBriefMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.GoldenDriftAuditMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.ReleasePackageBundleMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.RetentionShotAttributionMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.RetentionTelemetryCurveMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.AgentWorkbenchSessionMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.WorldStateSnapshotMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.BudgetObservabilityService;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import static org.mockito.Mockito.never;
import com.stonewu.fusion.service.supervision.DecisionInboxService;
import com.stonewu.fusion.service.supervision.ImpactLineageService;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetGovernanceState;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.TargetLeaseService;
import com.stonewu.fusion.repository.media.MediaResourceRepository;
import com.stonewu.fusion.service.media.MediaContentReader;
import com.stonewu.fusion.service.media.MediaIntakeService;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bOwnershipValidator;
import com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Phase 4B 单元测试：保护纯算法、参数边界、浮点防脏、安全区几何与受控中文导演手令编译器。
 */
class Phase4bSupervisionServicesTests {

    private final Phase2aManagedMediaHelper mediaHelper = new Phase2aManagedMediaHelper(
            (MediaResourceRepository) null, (MediaContentReader) null, (MediaIntakeService) null,
            new ObjectMapper(), "ffmpeg", "ffprobe");
    private final Phase4bSafeZoneAndRetentionHelper helper = new Phase4bSafeZoneAndRetentionHelper(mediaHelper);
    private final CanvasJson json = new CanvasJson(new ObjectMapper());

    @Test
    void everyStageMapsToItsBoundedProductionWhitelist() {
        assertThat(AgentWorkbenchAndWorldContinuityService.STAGE_CURATED_TOOLS.keySet())
                .containsExactlyInAnyOrder(
                        "SCRIPT", "ASSET_ANCHOR", "SHOT_PLAN", "VIDEO_PROMPT",
                        "VIDEO_SUBMIT", "SURGICAL_REPAIR", "MASTER_RELEASE");
        for (Map.Entry<String, List<String>> entry :
                AgentWorkbenchAndWorldContinuityService.STAGE_CURATED_TOOLS.entrySet()) {
            assertThat(entry.getValue())
                    .as("工序 %s 的工具范围", entry.getKey())
                    .hasSizeBetween(10, 15)
                    .doesNotContain("fusion_attention_triage_decide", "fusion_executive_brief_choose_option");
            assertThat(entry.getValue()).doesNotHaveDuplicates();
        }
    }

    @Test
    void paletteHistogramDriftDistinguishesIdenticalFromShiftedFramesAndRejectsNonFiniteInputs() {
        BufferedImage warm = solidImage(128, 128, new Color(220, 120, 40));
        BufferedImage warmCopy = solidImage(128, 128, new Color(220, 120, 40));
        BufferedImage cool = solidImage(128, 128, new Color(20, 70, 210));

        var same = helper.computePaletteHistogramDrift(warm, warmCopy);
        assertThat(same.paletteHistogramDrift()).isEqualTo(0.0);

        var shifted = helper.computePaletteHistogramDrift(warm, cool);
        assertThat(shifted.paletteHistogramDrift()).isGreaterThan(0.5);
        assertThat(shifted.rgbL1Distance()).isGreaterThan(0.8);

        assertThatThrownBy(() -> Phase4bSafeZoneAndRetentionHelper.requireFinite(Double.NaN, "drift"))
                .isInstanceOf(SupervisionException.class)
                .hasMessageContaining("NaN");
        assertThatThrownBy(() -> Phase4bSafeZoneAndRetentionHelper.requireFinite(Double.POSITIVE_INFINITY, "drift"))
                .isInstanceOf(SupervisionException.class);
    }

    @Test
    void safeZoneAnalysisFlagsDenseDeadZonesAndPassesCleanFrame() {
        var douyin = helper.requirePlatformZone("DOUYIN_9X16");
        assertThat(helper.isAspectRatioMatched(1080, 1920, douyin)).isTrue();
        assertThat(helper.isAspectRatioMatched(1920, 1080, douyin)).isFalse();

        BufferedImage clean = solidImage(180, 320, new Color(32, 42, 60));
        var cleanMetrics = helper.analyzeFrameSafeZone(clean, douyin);
        assertThat(cleanMetrics.safeZonePassed()).isTrue();
        assertThat(cleanMetrics.subtitleOcclusionRisk()).isEqualTo(0.0);

        BufferedImage noisy = new BufferedImage(180, 320, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = noisy.createGraphics();
        g.setColor(Color.BLACK);
        g.fillRect(0, 0, 180, 320);
        g.setColor(Color.WHITE);
        for (int y = 240; y < 320; y += 2) {
            for (int x = 0; x < 180; x += 2) {
                g.fillRect(x, y, 1, 1);
            }
        }
        for (int y = 130; y < 270; y += 2) {
            for (int x = 150; x < 180; x += 2) {
                g.fillRect(x, y, 1, 1);
            }
        }
        g.dispose();
        var noisyMetrics = helper.analyzeFrameSafeZone(noisy, douyin);
        assertThat(noisyMetrics.subtitleOcclusionRisk()).isGreaterThan(0.48);
        assertThat(noisyMetrics.safeZonePassed()).isFalse();
    }

    @Test
    void complianceScannerDetectsBlockedKeywordsCleanly() {
        var clean = helper.scanComplianceKeywords(List.of("雨夜追凶，主角拔剑护住玉佩"));
        assertThat(clean.clean()).isTrue();
        assertThat(clean.flaggedKeywords()).isEmpty();

        var flagged = helper.scanComplianceKeywords(List.of("该台词包含诈骗和赌博诱导"));
        assertThat(flagged.clean()).isFalse();
        assertThat(flagged.flaggedKeywords()).containsExactlyInAnyOrder("诈骗", "赌博");
    }

    @Test
    void directorDirectiveDryRunParsesControlledChineseTextAndCountsLockedTargetsWithoutMutatingShots() {
        var directiveMapper = mock(DirectorDirectiveMapper.class);
        var govMapper = mock(TargetGovernanceMapper.class);
        var sbMapper = mock(StoryboardMapper.class);
        var epMapper = mock(StoryboardEpisodeMapper.class);
        var itemMapper = mock(StoryboardItemMapper.class);
        var validator = mock(Phase2bOwnershipValidator.class);
        var ownership = new Phase4bOwnershipHelper(
                validator,
                sbMapper, epMapper, itemMapper,
                mock(DecisionInboxMapper.class),
                mock(ProductionRunMapper.class),
                mock(ShotRecipeMapper.class));
        var service = new ExecutiveBriefAndDirectiveService(
                mock(ExecutiveDecisionBriefMapper.class),
                directiveMapper,
                mock(DeadEndMemoryMapper.class),
                null, null, null,
                govMapper, itemMapper, null, null,
                mock(DecisionInboxService.class),
                mock(TargetGovernanceService.class),
                mock(BudgetObservabilityService.class),
                mock(ImpactLineageService.class),
                mock(ReactiveEventOutboxService.class),
                ownership, null, json);

        ReflectionTestUtils.setField(service, "freezes", mock(ReshootFreezeRegistry.class));
        when(sbMapper.selectList(any())).thenReturn(List.of(Storyboard.builder().id(10L).projectId(1L).build()));
        when(epMapper.selectList(any())).thenReturn(List.of(
                StoryboardEpisode.builder().id(100L).storyboardId(10L).episodeNumber(1).title("Ep1").build()));
        StoryboardItem shot = StoryboardItem.builder()
                .id(1001L).storyboardId(10L).storyboardEpisodeId(100L)
                .shotNumber("S1-1").duration(BigDecimal.valueOf(5.0))
                .content("林风在天台紧张对峙").videoLocked(true).build();
        when(itemMapper.selectList(any())).thenReturn(List.of(shot));
        when(govMapper.selectList(any())).thenReturn(List.of());
        when(directiveMapper.selectOne(any())).thenReturn(null);
        when(directiveMapper.insert(any(DirectorDirectiveEntity.class))).thenAnswer(inv -> {
            DirectorDirectiveEntity e = inv.getArgument(0);
            e.setId(55L);
            return 1;
        });

        var view = service.dryRunDirectorDirective(1L,
                new ExecutiveBriefAndDirectiveService.DryRunDirectiveRequest(
                        "dir-test-1",
                        "第1集角色:林风，时长上限3.5秒；追加负向词:extra fingers；BGM闪避-6dB",
                        null, null));

        assertThat(view.directiveCode()).isEqualTo("dir-test-1");
        assertThat(view.status()).isEqualTo("DRY_RUN_READY");
        assertThat(view.matchedTargets()).hasSize(1);
        assertThat(view.lockedTargetBreakCount()).isEqualTo(1);
        assertThat(view.estimatedDurationDeltaMs()).isEqualTo(-1500);
        // Zero side effects on StoryboardItem during dry-run
        assertThat(shot.getDuration()).isEqualByComparingTo("5.0");
        verify(itemMapper, org.mockito.Mockito.never()).updateById(any(StoryboardItem.class));
        verify(directiveMapper, never()).insert(any(DirectorDirectiveEntity.class));
        verify(directiveMapper, never()).updateById(any(DirectorDirectiveEntity.class));
        assertThat(EventOutboxEntity.class).isNotNull();
    }

    @Test
    void ownershipHelperRejectsCrossProjectVariantSceneRigAndUnknownTargetKinds() {
        // [P1-2] 严禁跳过 CHARACTER_VARIANT / SCENE_RIG 归属校验
        var variantMapper = mock(BibleCharacterVariantMapper.class);
        var rigMapper = mock(BibleSceneRigMapper.class);
        when(variantMapper.selectById(99L)).thenReturn(
                BibleCharacterVariantEntity.builder().id(99L).projectId(2L).build());
        when(rigMapper.selectById(88L)).thenReturn(
                BibleSceneRigEntity.builder().id(88L).projectId(2L).build());
        var helperWithMappers = new Phase4bOwnershipHelper(
                mock(Phase2bOwnershipValidator.class),
                providerOf(mock(StoryboardMapper.class)),
                providerOf(mock(StoryboardEpisodeMapper.class)),
                providerOf(mock(StoryboardItemMapper.class)),
                providerOf(mock(DecisionInboxMapper.class)),
                providerOf(mock(ProductionRunMapper.class)),
                providerOf(mock(ShotRecipeMapper.class)),
                providerOf(mock(AgentWorkbenchSessionMapper.class)),
                providerOf(mock(ExecutiveDecisionBriefMapper.class)),
                providerOf(mock(DirectorDirectiveMapper.class)),
                providerOf(mock(ReleasePackageBundleMapper.class)),
                providerOf(mock(RetentionTelemetryCurveMapper.class)),
                providerOf(variantMapper),
                providerOf(rigMapper));

        assertThatThrownBy(() -> helperWithMappers.validateCanonicalTargetOwnership(1L, "CHARACTER_VARIANT:99"))
                .isInstanceOf(SupervisionException.class)
                .extracting("code").isEqualTo(403);
        assertThatThrownBy(() -> helperWithMappers.validateCanonicalTargetOwnership(1L, "SCENE_RIG:88"))
                .isInstanceOf(SupervisionException.class)
                .extracting("code").isEqualTo(403);
        assertThatThrownBy(() -> helperWithMappers.validateCanonicalTargetOwnership(1L, "CHARACTER_VARIANT:777"))
                .isInstanceOf(SupervisionException.class)
                .extracting("code").isEqualTo(403);
    }

    @Test
    void executiveBriefChooseRequiresHumanManagerApprovalAndRejectsNonFiniteThresholds() {
        // [P1-3] 非人类/MCP 调用 chooseExecutiveBriefOption 必须拒绝 403 HUMAN_APPROVAL_REQUIRED
        var ownership = new Phase4bOwnershipHelper(
                mock(Phase2bOwnershipValidator.class),
                mock(StoryboardMapper.class), mock(StoryboardEpisodeMapper.class),
                mock(StoryboardItemMapper.class), mock(DecisionInboxMapper.class),
                mock(ProductionRunMapper.class), mock(ShotRecipeMapper.class));
        var execService = new ExecutiveBriefAndDirectiveService(
                mock(ExecutiveDecisionBriefMapper.class),
                mock(DirectorDirectiveMapper.class),
                mock(DeadEndMemoryMapper.class),
                null, null, null,
                mock(TargetGovernanceMapper.class), mock(StoryboardItemMapper.class), null, null,
                mock(DecisionInboxService.class),
                mock(TargetGovernanceService.class),
                mock(BudgetObservabilityService.class),
                mock(ImpactLineageService.class),
                mock(ReactiveEventOutboxService.class),
                ownership, null, json);
        assertThatThrownBy(() -> execService.chooseExecutiveBriefOption(
                1L, 10L,
                new ExecutiveBriefAndDirectiveService.ChooseOptionRequest("OPTION_A_SALVAGE", "auto", 30),
                1L, false))
                .isInstanceOf(SupervisionException.class)
                .extracting("errorCode").isEqualTo("HUMAN_APPROVAL_REQUIRED");

        // [P2-4] 越界 circuitTripThreshold / identityFeatureDrift 返回 400 而非静默 clamp
        var wbService = new AgentWorkbenchAndWorldContinuityService(
                mock(AgentWorkbenchSessionMapper.class),
                mock(WorldStateSnapshotMapper.class),
                mock(GoldenDriftAuditMapper.class),
                mock(DeadEndMemoryMapper.class),
                null, null, null, null, null, null, null, null, null,
                null,
                mock(TargetLeaseService.class),
                mock(TargetGovernanceService.class),
                null,
                mock(ReactiveEventOutboxService.class),
                ownership, mediaHelper, helper, null, json);
        assertThatThrownBy(() -> wbService.evaluateGoldenDrift(1L,
                new AgentWorkbenchAndWorldContinuityService.EvaluateGoldenDriftRequest(
                        1, 1, null, null, 0.2, List.of(), List.of(), 1.5, true),
                null))
                .isInstanceOf(SupervisionException.class).extracting("code").isEqualTo(400);
        assertThatThrownBy(() -> wbService.evaluateGoldenDrift(1L,
                new AgentWorkbenchAndWorldContinuityService.EvaluateGoldenDriftRequest(
                        1, 1, null, null, -0.2, List.of(), List.of(), 0.55, true),
                null))
                .isInstanceOf(SupervisionException.class).extracting("code").isEqualTo(400);

        // [P2-4] 越界 hookDurationSec 返回 400
        var sbMapper = mock(StoryboardMapper.class);
        var epMapper = mock(StoryboardEpisodeMapper.class);
        when(sbMapper.selectById(10L)).thenReturn(Storyboard.builder().id(10L).projectId(1L).build());
        when(epMapper.selectById(100L)).thenReturn(StoryboardEpisode.builder().id(100L).storyboardId(10L).episodeNumber(1).build());
        var relValidator = mock(Phase2bOwnershipValidator.class);
        when(relValidator.findOwnedStoryboardEpisode(1L, 100L))
                .thenReturn(StoryboardEpisode.builder().id(100L).storyboardId(10L).episodeNumber(1).build());
        when(relValidator.validateOptionalMediaReference(1L, "vid-1", null)).thenReturn("vid-1");
        var relOwnership = new Phase4bOwnershipHelper(
                relValidator, sbMapper, epMapper, mock(StoryboardItemMapper.class),
                mock(DecisionInboxMapper.class), mock(ProductionRunMapper.class), mock(ShotRecipeMapper.class));
        var relService = new ReleasePackagerAndRetentionFlywheelService(
                mock(ReleasePackageBundleMapper.class),
                mock(RetentionTelemetryCurveMapper.class),
                mock(RetentionShotAttributionMapper.class),
                null, null, null, null,
                mock(ReactiveEventOutboxService.class),
                relOwnership, mediaHelper, helper, null, json);
        ReflectionTestUtils.setField(relService, "provenance", mock(ArtifactProvenance.class));
        assertThatThrownBy(() -> relService.packageReleaseBundle(1L,
                new ReleasePackagerAndRetentionFlywheelService.BundlePackageRequest(
                        100L, "DOUYIN_9X16", "vid-1", "标题", "EP1", 25.0, null),
                null, true))
                .isInstanceOf(SupervisionException.class).extracting("code").isEqualTo(400);
    }

    @Test
    void parentEpisodeAndSceneLocksBlockDirectiveAndZeroMatchNeverMutatesMixPlan() {
        // [P2-NEW-1] 父级分集/场次锁稿态计入 dryRun 与实时 liveLockedCount，空命中绝不覆写 SoundscapeEpisodeMixPlan
        var directiveMapper = mock(DirectorDirectiveMapper.class);
        var govMapper = mock(TargetGovernanceMapper.class);
        var mixPlanMapper = mock(SoundscapeEpisodeMixPlanMapper.class);
        var sbMapper = mock(StoryboardMapper.class);
        var epMapper = mock(StoryboardEpisodeMapper.class);
        var itemMapper = mock(StoryboardItemMapper.class);
        var govService = mock(TargetGovernanceService.class);
        var validator = mock(Phase2bOwnershipValidator.class);
        var ownership = new Phase4bOwnershipHelper(
                validator,
                providerOf(sbMapper), providerOf(epMapper), providerOf(itemMapper),
                providerOf(mock(DecisionInboxMapper.class)),
                providerOf(mock(ProductionRunMapper.class)),
                providerOf(mock(ShotRecipeMapper.class)),
                providerOf(mock(AgentWorkbenchSessionMapper.class)),
                providerOf(mock(ExecutiveDecisionBriefMapper.class)),
                providerOf(directiveMapper),
                providerOf(mock(ReleasePackageBundleMapper.class)),
                providerOf(mock(RetentionTelemetryCurveMapper.class)),
                providerOf(mock(BibleCharacterVariantMapper.class)),
                providerOf(mock(BibleSceneRigMapper.class)));
        var service = new ExecutiveBriefAndDirectiveService(
                mock(ExecutiveDecisionBriefMapper.class),
                directiveMapper,
                mock(DeadEndMemoryMapper.class),
                null, null, providerOf(mixPlanMapper),
                govMapper, itemMapper, null, null,
                mock(DecisionInboxService.class),
                govService,
                null,
                mock(BudgetObservabilityService.class),
                mock(ImpactLineageService.class),
                mock(ReactiveEventOutboxService.class),
                null, null,
                ownership, null, json);

        ReflectionTestUtils.setField(service, "reshoots", mock(ReshootPlanService.class));
        ReflectionTestUtils.setField(service, "freezes", mock(ReshootFreezeRegistry.class));
        when(sbMapper.selectList(any())).thenReturn(List.of(Storyboard.builder().id(10L).projectId(1L).build()));
        when(epMapper.selectList(any())).thenReturn(List.of(
                StoryboardEpisode.builder().id(100L).storyboardId(10L).episodeNumber(1).title("Ep1").build()));
        StoryboardItem draftShot = StoryboardItem.builder()
                .id(1001L).storyboardId(10L).storyboardEpisodeId(100L).storyboardSceneId(200L)
                .shotNumber("S1-1").duration(BigDecimal.valueOf(3.0))
                .content("对峙").videoLocked(false).build();
        when(itemMapper.selectList(any())).thenReturn(List.of(draftShot));
        when(govService.lockShotForUpdate(1L, 1001L)).thenReturn(draftShot);
        when(validator.findOwnedShot(1L, 1001L)).thenReturn(draftShot);

        // 1) 父级 STORYBOARD_EPISODE 已锁，镜头本身 DRAFT
        TargetGovernanceEntity lockedEpGov = TargetGovernanceEntity.builder()
                .projectId(1L).targetKind(TargetKinds.STORYBOARD_EPISODE).targetId(100L)
                .state(TargetGovernanceState.LOCKED.name()).build();
        TargetGovernanceEntity draftShotGov = TargetGovernanceEntity.builder()
                .projectId(1L).targetKind(TargetKinds.SHOT).targetId(1001L)
                .state(TargetGovernanceState.DRAFT.name()).build();
        TargetGovernanceEntity draftSceneGov = TargetGovernanceEntity.builder()
                .projectId(1L).targetKind(TargetKinds.STORYBOARD_SCENE).targetId(200L)
                .state(TargetGovernanceState.DRAFT.name()).build();
        when(govMapper.selectList(any())).thenReturn(List.of(), List.of(), List.of(lockedEpGov));
        when(govService.lockRowForUpdate(1L, TargetKinds.SHOT, 1001L)).thenReturn(draftShotGov);
        when(govService.lockRowForUpdate(1L, TargetKinds.STORYBOARD_SCENE, 200L)).thenReturn(draftSceneGov);
        when(govService.lockRowForUpdate(1L, TargetKinds.STORYBOARD_EPISODE, 100L)).thenReturn(lockedEpGov);

        DirectorDirectiveEntity[] stored = new DirectorDirectiveEntity[1];
        when(directiveMapper.insert(any(DirectorDirectiveEntity.class))).thenAnswer(inv -> {
            DirectorDirectiveEntity e = inv.getArgument(0);
            e.setId(88L);
            stored[0] = e;
            return 1;
        });
        when(directiveMapper.selectOne(any())).thenAnswer(inv -> stored[0]);
        when(directiveMapper.selectByCodeForUpdate(eq(1L), any())).thenAnswer(inv -> stored[0]);

        ReflectionTestUtils.setField(service, "charges", mock(ChargeLedgerService.class));
        var dryEp = service.saveDirective(1L,
                new ExecutiveBriefAndDirectiveService.DryRunDirectiveRequest(
                        "dir-ep-lock", "第1集时长上限2.5秒", null, null));
        assertThat(dryEp.lockedTargetBreakCount()).isEqualTo(1);
        assertThat(dryEp.matchedTargets().getFirst().locked()).isTrue();
        assertThatThrownBy(() -> service.executeDirectorDirective(1L,
                new ExecutiveBriefAndDirectiveService.ExecuteDirectiveRequest("dir-ep-lock", true, false, "bot"),
                2L, false))
                .isInstanceOf(SupervisionException.class)
                .extracting("errorCode").isEqualTo("HUMAN_APPROVAL_REQUIRED");
        assertThatThrownBy(() -> service.executeDirectorDirective(1L,
                new ExecutiveBriefAndDirectiveService.ExecuteDirectiveRequest("dir-ep-lock", false, false, "human"),
                2L, true))
                .isInstanceOf(SupervisionException.class)
                .extracting("errorCode").isEqualTo("LOCKED_TARGET_OVERRIDE_REQUIRED");

        // 2) 父级 STORYBOARD_SCENE 已锁，镜头与分集均 DRAFT
        stored[0] = null;
        TargetGovernanceEntity lockedSceneGov = TargetGovernanceEntity.builder()
                .projectId(1L).targetKind(TargetKinds.STORYBOARD_SCENE).targetId(200L)
                .state(TargetGovernanceState.LOCKED.name()).build();
        TargetGovernanceEntity draftEpGov = TargetGovernanceEntity.builder()
                .projectId(1L).targetKind(TargetKinds.STORYBOARD_EPISODE).targetId(100L)
                .state(TargetGovernanceState.DRAFT.name()).build();
        when(govMapper.selectList(any())).thenReturn(List.of(), List.of(lockedSceneGov), List.of());
        when(govService.lockRowForUpdate(1L, TargetKinds.STORYBOARD_SCENE, 200L)).thenReturn(lockedSceneGov);
        when(govService.lockRowForUpdate(1L, TargetKinds.STORYBOARD_EPISODE, 100L)).thenReturn(draftEpGov);
        var dryScene = service.saveDirective(1L,
                new ExecutiveBriefAndDirectiveService.DryRunDirectiveRequest(
                        "dir-scene-lock", "第1集时长上限2.5秒", null, null));
        assertThat(dryScene.lockedTargetBreakCount()).isEqualTo(1);
        assertThatThrownBy(() -> service.executeDirectorDirective(1L,
                new ExecutiveBriefAndDirectiveService.ExecuteDirectiveRequest("dir-scene-lock", true, false, "bot"),
                2L, false))
                .isInstanceOf(SupervisionException.class)
                .extracting("errorCode").isEqualTo("HUMAN_APPROVAL_REQUIRED");
        assertThatThrownBy(() -> service.executeDirectorDirective(1L,
                new ExecutiveBriefAndDirectiveService.ExecuteDirectiveRequest("dir-scene-lock", false, false, "human"),
                2L, true))
                .isInstanceOf(SupervisionException.class)
                .extracting("errorCode").isEqualTo("LOCKED_TARGET_OVERRIDE_REQUIRED");

        // 3) 0 命中 bgmDuckingDb 手令绝不触碰 SoundscapeEpisodeMixPlan
        stored[0] = null;
        when(govMapper.selectList(any())).thenReturn(List.of(), List.of(), List.of());
        var dryZero = service.saveDirective(1L,
                new ExecutiveBriefAndDirectiveService.DryRunDirectiveRequest(
                        "dir-zero-bgm", "第99集BGM闪避-6dB", null, null));
        assertThat(dryZero.matchedTargets()).isEmpty();
        var execZero = service.executeDirectorDirective(1L,
                new ExecutiveBriefAndDirectiveService.ExecuteDirectiveRequest("dir-zero-bgm", false, false, "empty"),
                2L, true);
        assertThat(execZero.status()).isEqualTo("EXECUTED");
        verify(mixPlanMapper, never()).selectList(any());
        verify(mixPlanMapper, never()).updateById(any(SoundscapeEpisodeMixPlanEntity.class));
    }

    @Test
    void multiTargetBriefPreInitsAllGovernanceRowsAndSafeZonePrecheckChecksLocks() {
        // [P3-5 residual] chooseExecutiveBriefOption 预初始化 targetIdsJson 中全部目标治理行
        var decisionMapper = mock(DecisionInboxMapper.class);
        var govMapper = mock(TargetGovernanceMapper.class);
        var briefMapper = mock(ExecutiveDecisionBriefMapper.class);
        var govService = mock(TargetGovernanceService.class);
        var decisionService = mock(DecisionInboxService.class);
        var ownership = new Phase4bOwnershipHelper(
                mock(Phase2bOwnershipValidator.class),
                mock(StoryboardMapper.class), mock(StoryboardEpisodeMapper.class),
                mock(StoryboardItemMapper.class), decisionMapper,
                mock(ProductionRunMapper.class), mock(ShotRecipeMapper.class));
        when(decisionMapper.selectById(50L)).thenReturn(DecisionInboxEntity.builder()
                .id(50L).projectId(1L).status("PENDING").version(1)
                .targetKind(TargetKinds.SHOT).targetId(201L).targetIdsJson("[201,202]").build());
        when(briefMapper.selectCount(any())).thenReturn(1L);
        when(briefMapper.selectForUpdate(1L, 50L)).thenReturn(ExecutiveDecisionBriefEntity.builder()
                .id(60L).projectId(1L).decisionId(50L).targetKey("SHOT:201")
                .optionCardsJson("[]").build());
        when(decisionService.get(1L, 50L)).thenReturn(new DecisionInboxService.DecisionView(
                50L, 1L, "EXCEPTION_ESCALATION", "REWORK_LIMIT", "t", "s", "RESOLVED",
                TargetKinds.SHOT, 201L, List.of(201L, 202L), Map.of(), null, "DIRECTOR",
                null, "GRANT_OVERRIDE", "ok", 1L, null, "ovr-1", Map.of(), 2, null, null));
        var execService = new ExecutiveBriefAndDirectiveService(
                briefMapper, mock(DirectorDirectiveMapper.class), mock(DeadEndMemoryMapper.class),
                null, null, null, govMapper, mock(StoryboardItemMapper.class), null, null,
                decisionService, govService, null, mock(BudgetObservabilityService.class),
                mock(ImpactLineageService.class), mock(ReactiveEventOutboxService.class),
                null, null, ownership, null, json);
        // 读取简报后另一端已经裁决，禁止再次采纳旧方案或签发新授权。
        assertThatThrownBy(() -> execService.chooseExecutiveBriefOption(1L, 50L,
                new ExecutiveBriefAndDirectiveService.ChooseOptionRequest("OPTION_C_WAIVER", "ok", 30),
                1L, true)).isInstanceOfSatisfying(SupervisionException.class,
                conflict -> assertThat(conflict.getErrorCode()).isEqualTo("BRIEF_ALREADY_RESOLVED"));
        verify(govMapper).insertIgnoreIfAbsent(1L, TargetKinds.SHOT, 201L);
        verify(govMapper).insertIgnoreIfAbsent(1L, TargetKinds.SHOT, 202L);
        verify(govService).lockTargetsForUpdate(1L, List.of(
                new TargetGovernanceService.TargetKey(TargetKinds.SHOT, 201L),
                new TargetGovernanceService.TargetKey(TargetKinds.SHOT, 202L)));

        // [P3-8 residual] precheckReleaseSafeZone 在锁定分集且未授权时抛 409 LOCKED_OVERWRITE_FORBIDDEN
        var relValidator = mock(Phase2bOwnershipValidator.class);
        when(relValidator.findOwnedStoryboardEpisode(1L, 100L))
                .thenReturn(StoryboardEpisode.builder().id(100L).storyboardId(10L).episodeNumber(1).build());
        when(relValidator.validateOptionalMediaReference(1L, "vid-1", null)).thenReturn("vid-1");
        var relOwnership = new Phase4bOwnershipHelper(
                relValidator, mock(StoryboardMapper.class), mock(StoryboardEpisodeMapper.class),
                mock(StoryboardItemMapper.class), mock(DecisionInboxMapper.class),
                mock(ProductionRunMapper.class), mock(ShotRecipeMapper.class));
        var relGovService = mock(TargetGovernanceService.class);
        doThrow(SupervisionException.lockedOverwrite(TargetKinds.STORYBOARD_EPISODE, 100L, "LOCKED"))
                .when(relGovService).verifyWritableWithoutConsume(
                        eq(1L), eq(TargetKinds.STORYBOARD_EPISODE), eq(100L),
                        eq(false), eq(false), any(), eq(false));
        var relService = new ReleasePackagerAndRetentionFlywheelService(
                mock(ReleasePackageBundleMapper.class),
                mock(RetentionTelemetryCurveMapper.class),
                mock(RetentionShotAttributionMapper.class),
                null, null, null, null,
                mock(ReactiveEventOutboxService.class),
                providerOf(mock(TargetLeaseService.class)),
                providerOf(relGovService),
                providerOf(mock(TargetGovernanceMapper.class)),
                relOwnership, mediaHelper, helper, null, json);
        ReflectionTestUtils.setField(relService, "provenance", mock(ArtifactProvenance.class));
        assertThatThrownBy(() -> relService.precheckReleaseSafeZone(1L,
                new ReleasePackagerAndRetentionFlywheelService.SafeZonePrecheckRequest(
                        100L, "DOUYIN_9X16", "vid-1"),
                null, false))
                .isInstanceOf(SupervisionException.class)
                .extracting("errorCode").isEqualTo("LOCKED_OVERWRITE_FORBIDDEN");
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T instance) {
        ObjectProvider<T> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(instance);
        return p;
    }

    private BufferedImage solidImage(int w, int h, Color color) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(color);
        g.fillRect(0, 0, w, h);
        g.dispose();
        return img;
    }
}

package com.stonewu.fusion.service.supervision.phase4b;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.entity.storyboard.Storyboard;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.phase2a.BibleCharacterVariantEntity;
import com.stonewu.fusion.entity.supervision.phase2a.BibleSceneRigEntity;
import com.stonewu.fusion.entity.supervision.phase2b.EventOutboxEntity;
import com.stonewu.fusion.entity.supervision.phase4b.DirectorDirectiveEntity;
import com.stonewu.fusion.mapper.storyboard.StoryboardEpisodeMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardMapper;
import com.stonewu.fusion.mapper.supervision.DecisionInboxMapper;
import com.stonewu.fusion.mapper.supervision.TargetGovernanceMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.BibleCharacterVariantMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.BibleSceneRigMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.ProductionRunMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.ShotRecipeMapper;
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
import com.stonewu.fusion.service.supervision.DecisionInboxService;
import com.stonewu.fusion.service.supervision.ImpactLineageService;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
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
import static org.mockito.Mockito.mock;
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
    void everyStageMapsToDeterministicCuratedToolWhitelistOfSixToTenTools() {
        assertThat(AgentWorkbenchAndWorldContinuityService.STAGE_CURATED_TOOLS.keySet())
                .containsExactlyInAnyOrder(
                        "SCRIPT", "ASSET_ANCHOR", "SHOT_PLAN", "VIDEO_PROMPT",
                        "VIDEO_SUBMIT", "SURGICAL_REPAIR", "MASTER_RELEASE");
        for (Map.Entry<String, List<String>> entry :
                AgentWorkbenchAndWorldContinuityService.STAGE_CURATED_TOOLS.entrySet()) {
            assertThat(entry.getValue())
                    .as("stage %s whitelist size must stay compact (6..10)", entry.getKey())
                    .hasSizeBetween(6, 10);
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
        var ownership = new Phase4bOwnershipHelper(
                mock(Phase2bOwnershipValidator.class),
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
        ArgumentCaptor<DirectorDirectiveEntity> cap = ArgumentCaptor.forClass(DirectorDirectiveEntity.class);
        verify(directiveMapper).insert(cap.capture());
        assertThat(cap.getValue().getLockedTargetBreakCount()).isEqualTo(1);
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
        assertThatThrownBy(() -> relService.packageReleaseBundle(1L,
                new ReleasePackagerAndRetentionFlywheelService.BundlePackageRequest(
                        100L, "DOUYIN_9X16", "vid-1", "标题", "EP1", 25.0, null),
                null, true))
                .isInstanceOf(SupervisionException.class).extracting("code").isEqualTo(400);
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

package com.stonewu.fusion.service.supervision.phase4a;

import com.stonewu.fusion.service.supervision.HealthReviewBoundary;
import com.stonewu.fusion.service.supervision.ComplianceLexicon;
import org.springframework.test.util.ReflectionTestUtils;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.storyboard.Storyboard;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.storyboard.StoryboardScene;
import com.stonewu.fusion.entity.supervision.phase2a.BibleCharacterVariantEntity;
import com.stonewu.fusion.entity.supervision.phase4a.MangaFxLayerSpecEntity;
import com.stonewu.fusion.entity.supervision.phase4a.SubShotSurgeryPlanEntity;
import com.stonewu.fusion.entity.supervision.phase4a.TableReadSessionEntity;
import com.stonewu.fusion.entity.supervision.phase4a.VisualAnchorMatrixEntity;
import com.stonewu.fusion.entity.supervision.phase4a.VocalActingScoreEntity;
import com.stonewu.fusion.mapper.asset.AssetItemMapper;
import com.stonewu.fusion.mapper.asset.AssetMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardEpisodeMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardSceneMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.BibleCharacterVariantMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.BibleSceneRigMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.PerformanceDialogueTrackMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.StageBlockingPlanMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.ShotTierRoutingPlanMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.MangaFxLayerSpecMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.ScaleLineupBoardMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.SceneAcousticRigMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.ShotReferencePackMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.SubShotSurgeryPlanMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.TableReadSessionMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.VisualAnchorMatrixMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.VocalActingScoreMapper;
import com.stonewu.fusion.repository.media.MediaResourceRepository;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.model.MediaResource;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.TargetLeaseService;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bOwnershipValidator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Phase 4A 三大能力核心算法、数值边界防御、403 IDOR 隔离及锁稿/租约护栏单元测试。
 */
class Phase4aSupervisionServicesTests {
    private static final long PROJECT_A = 101L;
    private static final long PROJECT_B = 202L;
    private static final long ACTOR_ID = 11L;
    private static final String MEDIA_A = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
    private static final String MEDIA_B = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb";

    private CanvasJson json;
    private VisualAnchorMatrixMapper anchorMapper;
    private ScaleLineupBoardMapper lineupMapper;
    private ShotReferencePackMapper refPackMapper;
    private SubShotSurgeryPlanMapper surgeryMapper;
    private MangaFxLayerSpecMapper fxMapper;
    private VocalActingScoreMapper scoreMapper;
    private SceneAcousticRigMapper acousticMapper;
    private TableReadSessionMapper sessionMapper;
    private AssetMapper assetMapper;
    private BibleCharacterVariantMapper variantMapper;
    private StoryboardMapper storyboardMapper;
    private StoryboardEpisodeMapper episodeMapper;
    private StoryboardSceneMapper sceneMapper;
    private StoryboardItemMapper shotMapper;
    private MediaResourceRepository mediaResources;
    private TargetLeaseService leaseService;
    private TargetGovernanceService governanceService;
    private Phase2aManagedMediaHelper mediaHelper;
    private Phase4aMediaCompositorHelper compositor;
    private TurnaroundAnchorAndRefPackerService anchorService;
    private SubShotSurgeryAndMangaFxService surgeryFxService;
    private VocalProsodyAndAcousticService vocalService;

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T instance) {
        ObjectProvider<T> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(instance);
        return p;
    }

    @BeforeEach
    void setup() {
        // 单独运行时也要加载受控更新所需的列元数据，不能依赖其他用例启动 Spring 的顺序。
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, MangaFxLayerSpecEntity.class);
        TableInfoHelper.initTableInfo(assistant, VocalActingScoreEntity.class);
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        json = new CanvasJson(mapper);
        anchorMapper = mock(VisualAnchorMatrixMapper.class);
        lineupMapper = mock(ScaleLineupBoardMapper.class);
        refPackMapper = mock(ShotReferencePackMapper.class);
        surgeryMapper = mock(SubShotSurgeryPlanMapper.class);
        fxMapper = mock(MangaFxLayerSpecMapper.class);
        scoreMapper = mock(VocalActingScoreMapper.class);
        acousticMapper = mock(SceneAcousticRigMapper.class);
        sessionMapper = mock(TableReadSessionMapper.class);
        assetMapper = mock(AssetMapper.class);
        variantMapper = mock(BibleCharacterVariantMapper.class);
        storyboardMapper = mock(StoryboardMapper.class);
        episodeMapper = mock(StoryboardEpisodeMapper.class);
        sceneMapper = mock(StoryboardSceneMapper.class);
        shotMapper = mock(StoryboardItemMapper.class);
        mediaResources = mock(MediaResourceRepository.class);
        leaseService = mock(TargetLeaseService.class);
        governanceService = mock(TargetGovernanceService.class);

        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));

        Phase2bOwnershipValidator validator = new Phase2bOwnershipValidator(
                providerOf(mediaResources), providerOf(null), providerOf(null), providerOf(null),
                providerOf(assetMapper), providerOf(mock(AssetItemMapper.class)),
                providerOf(storyboardMapper), providerOf(episodeMapper),
                providerOf(sceneMapper), providerOf(shotMapper));
        mediaHelper = new Phase2aManagedMediaHelper(mediaResources, null, null, mapper, "ffmpeg", "ffprobe");
        compositor = new Phase4aMediaCompositorHelper(mediaHelper);

        Phase4aOwnershipHelper ownership = new Phase4aOwnershipHelper(
                validator, mediaHelper, assetMapper, shotMapper, variantMapper,
                mock(BibleSceneRigMapper.class), mock(StageBlockingPlanMapper.class),
                mock(PerformanceDialogueTrackMapper.class), mock(ShotTierRoutingPlanMapper.class),
                leaseService, governanceService);

        anchorService = new TurnaroundAnchorAndRefPackerService(
                anchorMapper, lineupMapper, refPackMapper, ownership, mediaHelper, compositor, txManager, json);
        surgeryFxService = new SubShotSurgeryAndMangaFxService(
                surgeryMapper, fxMapper, shotMapper, ownership, mediaHelper, compositor, txManager, json);
        vocalService = new VocalProsodyAndAcousticService(
                scoreMapper, acousticMapper, sessionMapper, ownership, mediaHelper, compositor, txManager, json);

        ReflectionTestUtils.setField(vocalService, "health", mock(HealthReviewBoundary.class));
        ReflectionTestUtils.setField(vocalService, "lexicon", mock(ComplianceLexicon.class));
        stubOwnedStoryboard(10L, PROJECT_A);
        stubOwnedStoryboard(20L, PROJECT_B);
        stubMediaOwner(MEDIA_A, PROJECT_A);
        stubMediaOwner(MEDIA_B, PROJECT_B);
    }

    @Test
    void anchorCompletenessGateEnforcesMultiAngleCloseupAndPropRules() {
        BibleCharacterVariantEntity varA = BibleCharacterVariantEntity.builder()
                .id(1L).projectId(PROJECT_A).characterAssetId(50L).variantName("林舟战损").build();
        when(variantMapper.selectById(1L)).thenReturn(varA);
        when(anchorMapper.selectOne(any())).thenReturn(VisualAnchorMatrixEntity.builder()
                .id(9L).projectId(PROJECT_A).targetKind("CHARACTER_VARIANT").targetId(1L)
                .frontMediaId(MEDIA_A).heightCm(BigDecimal.valueOf(182)).completenessScore(40).gatePassed(0).build());

        var frontMs = anchorService.evaluateCompletenessGate(PROJECT_A,
                new TurnaroundAnchorAndRefPackerService.CompletenessGateRequest("CHARACTER_VARIANT", 1L, 0.0, "MS", "B_TRANSITION"));
        assertThat(frontMs.gatePassed()).isTrue();
        assertThat(frontMs.completenessScore()).isEqualTo(40);

        var heroCu = anchorService.evaluateCompletenessGate(PROJECT_A,
                new TurnaroundAnchorAndRefPackerService.CompletenessGateRequest("CHARACTER_VARIANT", 1L, 150.0, "CU", "S_HERO"));
        assertThat(heroCu.gatePassed()).isFalse();
        assertThat(heroCu.missingRequiredSlots()).containsExactly("SIDE_3Q", "BACK", "EXPRESSION_GRID");

        Asset propA = Asset.builder().id(88L).projectId(PROJECT_A).type("prop").name("断剑").build();
        when(assetMapper.selectById(88L)).thenReturn(propA);
        when(anchorMapper.selectOne(any())).thenReturn(VisualAnchorMatrixEntity.builder()
                .id(10L).projectId(PROJECT_A).targetKind("PROP").targetId(88L)
                .frontMediaId(MEDIA_A).completenessScore(40).gatePassed(0).build());
        var propGate = anchorService.evaluateCompletenessGate(PROJECT_A,
                new TurnaroundAnchorAndRefPackerService.CompletenessGateRequest("PROP", 88L, 0.0, "MS", null));
        assertThat(propGate.gatePassed()).isFalse();
        assertThat(propGate.missingRequiredSlots()).containsExactly("PROP_DETAIL");
    }

    @Test
    void rejectsCrossProjectIdorHostPathsAndLockedTargets() {
        BibleCharacterVariantEntity foreignVar = BibleCharacterVariantEntity.builder()
                .id(2L).projectId(PROJECT_B).characterAssetId(99L).build();
        when(variantMapper.selectById(2L)).thenReturn(foreignVar);
        assertThatThrownBy(() -> anchorService.upsertAnchorMatrix(PROJECT_A,
                new TurnaroundAnchorAndRefPackerService.AnchorMatrixUpsertRequest(
                        "CHARACTER_VARIANT", 2L, MEDIA_A, null, null, null, null, 175.0, null, false, null, null),
                ACTOR_ID, false))
                .isInstanceOf(SupervisionException.class)
                .extracting("code").isEqualTo(403);

        BibleCharacterVariantEntity ownVar = BibleCharacterVariantEntity.builder()
                .id(1L).projectId(PROJECT_A).characterAssetId(50L).build();
        when(variantMapper.selectById(1L)).thenReturn(ownVar);
        // 拒绝宿主机路径
        assertThatThrownBy(() -> anchorService.upsertAnchorMatrix(PROJECT_A,
                new TurnaroundAnchorAndRefPackerService.AnchorMatrixUpsertRequest(
                        "CHARACTER_VARIANT", 1L, "/etc/passwd", null, null, null, null, 175.0, null, false, null, null),
                ACTOR_ID, false))
                .isInstanceOf(SupervisionException.class)
                .extracting("code").isEqualTo(400);
        // 拒绝跨项目 mediaId
        assertThatThrownBy(() -> anchorService.upsertAnchorMatrix(PROJECT_A,
                new TurnaroundAnchorAndRefPackerService.AnchorMatrixUpsertRequest(
                        "CHARACTER_VARIANT", 1L, MEDIA_B, null, null, null, null, 175.0, null, false, null, null),
                ACTOR_ID, false))
                .isInstanceOf(SupervisionException.class)
                .extracting("code").isEqualTo(403);

        // 镜头锁稿/租约拦截
        StoryboardItem ownShot = StoryboardItem.builder().id(501L).storyboardId(10L).storyboardEpisodeId(301L).build();
        when(shotMapper.selectById(501L)).thenReturn(ownShot);
        doThrow(SupervisionException.leaseConflict(TargetKinds.SHOT, 501L, "other-worker", "d1", "2099-01-01"))
                .when(leaseService).requireWriteAllowed(eq(PROJECT_A), eq(TargetKinds.SHOT), eq(501L), any());
        assertThatThrownBy(() -> surgeryFxService.upsertMangaFxSpec(PROJECT_A,
                new SubShotSurgeryAndMangaFxService.MangaFxSpecUpsertRequest(
                        501L, "FULL", "NONE", List.of(), List.of(), List.of(), "NONE", List.of(), "me", null),
                ACTOR_ID, false))
                .isInstanceOf(SupervisionException.class)
                .extracting("errorCode").isEqualTo("LEASE_CONFLICT");

        // 跨项目手术计划拦截
        when(surgeryMapper.selectById(77L)).thenReturn(SubShotSurgeryPlanEntity.builder()
                .id(77L).projectId(PROJECT_B).shotId(502L).build());
        assertThatThrownBy(() -> surgeryFxService.executeSurgerySplice(
                PROJECT_A, 77L, null, new CanvasActor(ACTOR_ID, null), false))
                .isInstanceOf(SupervisionException.class)
                .extracting("code").isEqualTo(403);
    }

    @Test
    void validatesSurgeryRangesAndRejectsNanOrOverlaps() {
        var valid = surgeryFxService.validateRanges(
                List.of(new Phase4aMediaCompositorHelper.TimeRangeMs(1500, 2500),
                        new Phase4aMediaCompositorHelper.TimeRangeMs(0, 1000)),
                3000, "keepRanges", true);
        assertThat(valid).hasSize(2);
        assertThat(valid.getFirst().startMs()).isEqualTo(0);

        assertThatThrownBy(() -> surgeryFxService.validateRanges(
                List.of(new Phase4aMediaCompositorHelper.TimeRangeMs(0, 1500),
                        new Phase4aMediaCompositorHelper.TimeRangeMs(1200, 2500)),
                3000, "keepRanges", true))
                .isInstanceOf(SupervisionException.class);

        assertThatThrownBy(() -> surgeryFxService.validateRanges(
                List.of(new Phase4aMediaCompositorHelper.TimeRangeMs(0, 4000)),
                3000, "keepRanges", true))
                .isInstanceOf(SupervisionException.class);

        StoryboardItem ownShot = StoryboardItem.builder().id(501L).storyboardId(10L).build();
        when(shotMapper.selectById(501L)).thenReturn(ownShot);
        assertThatThrownBy(() -> surgeryFxService.upsertMangaFxSpec(PROJECT_A,
                new SubShotSurgeryAndMangaFxService.MangaFxSpecUpsertRequest(
                        501L, "FULL", "NONE", List.of(),
                        List.of(new Phase4aMediaCompositorHelper.ShakeSegment(Double.NaN, 1.0, 8, 40.0)),
                        List.of(), "NONE", List.of(), null, null),
                ACTOR_ID, false))
                .isInstanceOf(SupervisionException.class);
    }

    @Test
    void vocalProsodyDetectsEmotionMismatchAndEnforcesHumanApproval() {
        // 构造低能量平淡音频 PCM（振幅 0.04 -> RMS ≈ -31dBFS）
        byte[] quietFlat = buildSinePcm(16000, 0.04);
        var quietMetrics = compositor.computeVocalMetricsFromPcm16le(quietFlat);
        String diag = vocalService.diagnoseEmotionAlignment("RAGE", 0.9, quietMetrics);
        assertThat(diag).isNotNull().contains("情绪能量错位");

        // 构造高能量冲激爆发音频 PCM（峰值为 0.95，RMS 显著高于 -22dBFS，动态范围 > 3.5dB）
        byte[] loudBurst = buildBurstPcm(16000);
        var burstMetrics = compositor.computeVocalMetricsFromPcm16le(loudBurst);
        assertThat(vocalService.diagnoseEmotionAlignment("RAGE", 0.9, burstMetrics)).isNull();
        // 低唤醒耳语配大音量必须拦截
        assertThat(vocalService.diagnoseEmotionAlignment("WHISPER", 0.15, burstMetrics)).isNotNull();

        // 审批锁稿须由人类触发且情绪门禁通过
        StoryboardEpisode epA = StoryboardEpisode.builder().id(301L).storyboardId(10L).episodeNumber(1).build();
        when(episodeMapper.selectById(301L)).thenReturn(epA);
        assertThatThrownBy(() -> vocalService.approveOrGetTableRead(PROJECT_A,
                new VocalProsodyAndAcousticService.TableReadActionRequest(301L, "APPROVE", "ok", null, null),
                ACTOR_ID, false))
                .isInstanceOf(SupervisionException.class)
                .extracting("code").isEqualTo(403);

        when(sessionMapper.selectOne(any())).thenReturn(TableReadSessionEntity.builder()
                .id(1L).projectId(PROJECT_A).episodeId(301L)
                .renderedAudioMediaId(MEDIA_A).gatePassed(0).emotionMismatchCount(1).build());
        when(sessionMapper.selectForUpdate(PROJECT_A, 301L)).thenReturn(TableReadSessionEntity.builder()
                .id(1L).projectId(PROJECT_A).episodeId(301L)
                .renderedAudioMediaId(MEDIA_A).gatePassed(0).emotionMismatchCount(1).build());
        assertThatThrownBy(() -> vocalService.approveOrGetTableRead(PROJECT_A,
                new VocalProsodyAndAcousticService.TableReadActionRequest(301L, "APPROVE", "force", null, null),
                ACTOR_ID, true))
                .isInstanceOf(SupervisionException.class)
                .extracting("errorCode").isEqualTo("PROSODY_GATE_FAILED");

        // [P2-3] 未渲染集数审批须在 selectForUpdate 前拦截返回 404（杜绝间隙锁）
        when(sessionMapper.selectOne(any())).thenReturn(null);
        assertThatThrownBy(() -> vocalService.approveOrGetTableRead(PROJECT_A,
                new VocalProsodyAndAcousticService.TableReadActionRequest(301L, "APPROVE", "early", null, null),
                ACTOR_ID, true))
                .isInstanceOf(SupervisionException.class)
                .extracting("code").isEqualTo(404);

        // 变更情绪或唤醒度必须重置门禁并使 Table Read 会话失效
        StoryboardItem ownShot = StoryboardItem.builder().id(501L).storyboardId(10L).storyboardEpisodeId(301L).build();
        when(shotMapper.selectById(501L)).thenReturn(ownShot);
        VocalActingScoreEntity existingScore = VocalActingScoreEntity.builder()
                .id(5L).projectId(PROJECT_A).episodeId(301L).shotId(501L).lineIndex(0)
                .emotionTag("CALM").arousalLevel(BigDecimal.valueOf(0.2))
                .paceMultiplier(BigDecimal.ONE).sourceAudioMediaId(MEDIA_A).processedAudioMediaId(MEDIA_A)
                .turnTakingMode("SEQUENTIAL").prosodyGatePassed(1).build();
        when(scoreMapper.selectForUpdate(PROJECT_A, 501L, 0)).thenReturn(existingScore);
        TableReadSessionEntity approvedSession = TableReadSessionEntity.builder()
                .id(1L).projectId(PROJECT_A).episodeId(301L).gatePassed(1).humanApproved(1).build();
        when(sessionMapper.selectOne(any())).thenReturn(approvedSession);
        when(sessionMapper.selectForUpdate(PROJECT_A, 301L)).thenReturn(approvedSession);

        var updated = vocalService.upsertVocalActingScore(PROJECT_A,
                new VocalProsodyAndAcousticService.VocalActingScoreUpsertRequest(
                        301L, 501L, 0, null, "住手！", "RAGE", 0.9, 1.15,
                        List.of(100), List.of("住手"), "GASP", "OVERLAP_INTERRUPT", -250, MEDIA_A, null, null),
                ACTOR_ID, true);
        assertThat(updated.prosodyGatePassed()).isFalse();
        assertThat(updated.processedAudioMediaId()).isNull();
        assertThat(approvedSession.getGatePassed()).isEqualTo(0);
        assertThat(approvedSession.getHumanApproved()).isEqualTo(0);

        // [P3-6] shotId 不属于 req.episodeId 时返回 400
        StoryboardItem otherEpShot = StoryboardItem.builder().id(509L).storyboardId(10L).storyboardEpisodeId(399L).build();
        when(shotMapper.selectById(509L)).thenReturn(otherEpShot);
        assertThatThrownBy(() -> vocalService.upsertVocalActingScore(PROJECT_A,
                new VocalProsodyAndAcousticService.VocalActingScoreUpsertRequest(
                        301L, 509L, 0, null, "台词", "CALM", 0.3, 1.0,
                        List.of(), List.of(), null, "SEQUENTIAL", 0, MEDIA_A, null, null),
                ACTOR_ID, true))
                .isInstanceOf(SupervisionException.class)
                .extracting("code").isEqualTo(400);

        // [P2-3] 仅变更 dialogueText/nonVerbalCue/beatPausesMs/transitionOffsetMs 同样须重置门禁
        existingScore.setProsodyGatePassed(1);
        existingScore.setProcessedAudioMediaId(MEDIA_A);
        approvedSession.setGatePassed(1);
        approvedSession.setHumanApproved(1);
        var textChanged = vocalService.upsertVocalActingScore(PROJECT_A,
                new VocalProsodyAndAcousticService.VocalActingScoreUpsertRequest(
                        301L, 501L, 0, null, "新台词！", "RAGE", 0.9, 1.15,
                        List.of(100), List.of("住手"), "GASP", "OVERLAP_INTERRUPT", -250, MEDIA_A, null, null),
                ACTOR_ID, true);
        assertThat(textChanged.prosodyGatePassed()).isFalse();
        assertThat(textChanged.processedAudioMediaId()).isNull();
        assertThat(approvedSession.getGatePassed()).isEqualTo(0);
        assertThat(approvedSession.getHumanApproved()).isEqualTo(0);
    }

    @Test
    void mangaFxClearsStaleRenderedMediaAndRejectsOutOfRangeParamsWith400() {
        StoryboardItem ownShot = StoryboardItem.builder().id(501L).storyboardId(10L).build();
        when(shotMapper.selectById(501L)).thenReturn(ownShot);
        when(shotMapper.selectOne(any())).thenReturn(ownShot);
        // [P3-2] 修改规格重置 appliedToTimeline=0 时清空陈旧 renderedFxMediaId
        var existingSpec = MangaFxLayerSpecEntity.builder()
                .id(12L).projectId(PROJECT_A).shotId(501L)
                .panelLayout("FULL").speedlineStyle("NONE").moodLutPreset("NONE")
                .renderedFxMediaId(MEDIA_A).appliedToTimeline(1).build();
        when(fxMapper.selectForUpdate(PROJECT_A, 501L)).thenReturn(existingSpec);
        var view = surgeryFxService.upsertMangaFxSpec(PROJECT_A,
                new SubShotSurgeryAndMangaFxService.MangaFxSpecUpsertRequest(
                        501L, "DUAL_DIAGONAL_CLASH", "RADIAL_FOCUS",
                        List.of(), List.of(), List.of(), "MEMORY_DESAT_COOL", List.of(), null, null),
                ACTOR_ID, false);
        assertThat(view.renderedFxMediaId()).isNull();
        assertThat(view.appliedToTimeline()).isFalse();

        // [P2-4] 越界震屏/花字参数返回 400 而非静默 clamp
        assertThatThrownBy(() -> surgeryFxService.upsertMangaFxSpec(PROJECT_A,
                new SubShotSurgeryAndMangaFxService.MangaFxSpecUpsertRequest(
                        501L, "FULL", "NONE", List.of(),
                        List.of(new Phase4aMediaCompositorHelper.ShakeSegment(0.0, 1.0, 99, 40.0)),
                        List.of(), "NONE", List.of(), null, null),
                ACTOR_ID, false))
                .isInstanceOf(SupervisionException.class).extracting("code").isEqualTo(400);
        assertThatThrownBy(() -> surgeryFxService.upsertMangaFxSpec(PROJECT_A,
                new SubShotSurgeryAndMangaFxService.MangaFxSpecUpsertRequest(
                        501L, "FULL", "NONE", List.of(),
                        List.of(new Phase4aMediaCompositorHelper.ShakeSegment(0.0, 1.0, 8, 120.0)),
                        List.of(), "NONE", List.of(), null, null),
                ACTOR_ID, false))
                .isInstanceOf(SupervisionException.class).extracting("code").isEqualTo(400);
        assertThatThrownBy(() -> surgeryFxService.upsertMangaFxSpec(PROJECT_A,
                new SubShotSurgeryAndMangaFxService.MangaFxSpecUpsertRequest(
                        501L, "FULL", "NONE", List.of(), List.of(),
                        List.of(new Phase4aMediaCompositorHelper.OnomatopoeiaItem("轰", 1.2, 0.5, 64, 0.0, "#FFF")),
                        "NONE", List.of(), null, null),
                ACTOR_ID, false))
                .isInstanceOf(SupervisionException.class).extracting("code").isEqualTo(400);
        assertThatThrownBy(() -> surgeryFxService.upsertMangaFxSpec(PROJECT_A,
                new SubShotSurgeryAndMangaFxService.MangaFxSpecUpsertRequest(
                        501L, "FULL", "NONE", List.of(), List.of(),
                        List.of(new Phase4aMediaCompositorHelper.OnomatopoeiaItem("轰", 0.5, 0.5, 200, 0.0, "#FFF")),
                        "NONE", List.of(), null, null),
                ACTOR_ID, false))
                .isInstanceOf(SupervisionException.class).extracting("code").isEqualTo(400);
        assertThatThrownBy(() -> surgeryFxService.upsertMangaFxSpec(PROJECT_A,
                new SubShotSurgeryAndMangaFxService.MangaFxSpecUpsertRequest(
                        501L, "FULL", "NONE", List.of(), List.of(),
                        List.of(new Phase4aMediaCompositorHelper.OnomatopoeiaItem("轰", 0.5, 0.5, 64, 90.0, "#FFF")),
                        "NONE", List.of(), null, null),
                ACTOR_ID, false))
                .isInstanceOf(SupervisionException.class).extracting("code").isEqualTo(400);
    }

    private void stubOwnedStoryboard(Long storyboardId, Long projectId) {
        when(storyboardMapper.selectById(storyboardId))
                .thenReturn(Storyboard.builder().id(storyboardId).projectId(projectId).build());
    }

    private void stubMediaOwner(String mediaId, Long projectId) {
        MediaResource res = mock(MediaResource.class);
        when(res.id()).thenReturn(mediaId);
        when(res.projectId()).thenReturn(projectId);
        MediaResourceRepository.Row row = mock(MediaResourceRepository.Row.class);
        when(row.resource()).thenReturn(res);
        when(mediaResources.get(mediaId, false)).thenReturn(row);
    }

    private byte[] buildSinePcm(int samples, double amp) {
        ByteBuffer bb = ByteBuffer.allocate(samples * 2).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < samples; i++) {
            short v = (short) Math.round(Math.sin(2.0 * Math.PI * 220.0 * i / 16000.0) * amp * 32767.0);
            bb.putShort(v);
        }
        return bb.array();
    }

    private byte[] buildBurstPcm(int samples) {
        ByteBuffer bb = ByteBuffer.allocate(samples * 2).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < samples; i++) {
            double env = (i % 4000 < 1200) ? 0.95 : 0.12;
            short v = (short) Math.round(Math.sin(2.0 * Math.PI * 440.0 * i / 16000.0) * env * 32767.0);
            bb.putShort(v);
        }
        return bb.array();
    }
}

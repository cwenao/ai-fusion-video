package com.stonewu.fusion.service.supervision.phase3a;

import com.stonewu.fusion.service.supervision.HealthReviewBoundary;
import com.stonewu.fusion.service.supervision.ComplianceLexicon;
import org.springframework.test.util.ReflectionTestUtils;
import com.stonewu.fusion.service.supervision.ArtifactProvenance;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.script.Script;
import com.stonewu.fusion.entity.script.ScriptEpisode;
import com.stonewu.fusion.entity.script.ScriptSceneItem;
import com.stonewu.fusion.entity.storyboard.Storyboard;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.storyboard.StoryboardScene;
import com.stonewu.fusion.entity.supervision.phase2a.BibleCharacterVariantEntity;
import com.stonewu.fusion.entity.supervision.phase2a.TimelineManifestEntity;
import com.stonewu.fusion.entity.supervision.phase3a.EpistemicFactStateEntity;
import com.stonewu.fusion.entity.supervision.phase3a.NarrativeBeatNodeEntity;
import com.stonewu.fusion.entity.supervision.phase3a.NarrativeEpisodeContractEntity;
import com.stonewu.fusion.entity.supervision.phase3a.NarrativeForeshadowLedgerEntity;
import com.stonewu.fusion.entity.supervision.phase3a.PerformanceDialogueTrackEntity;
import com.stonewu.fusion.entity.supervision.phase3a.SoundscapeCueAssetEntity;
import com.stonewu.fusion.entity.supervision.phase3a.StageBlockingPlanEntity;
import com.stonewu.fusion.mapper.asset.AssetItemMapper;
import com.stonewu.fusion.mapper.asset.AssetMapper;
import com.stonewu.fusion.mapper.script.ScriptEpisodeMapper;
import com.stonewu.fusion.mapper.script.ScriptMapper;
import com.stonewu.fusion.mapper.script.ScriptSceneItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardEpisodeMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardSceneMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.BibleCharacterVariantMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.PromptShotSpecMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.TimelineManifestMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.EpistemicFactStateMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.MasteredEpisodeJobMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.NarrativeBeatNodeMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.NarrativeEpisodeContractMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.NarrativeForeshadowLedgerMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.PerformanceDialogueTrackMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.SoundscapeCueAssetMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.SoundscapeEpisodeMixPlanMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.StageBlockingPlanMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.StageKeyframeAnchorPairMapper;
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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Phase 3A 三大核心模块确定性算法、跨项目 403 隔离与并发租约/锁稿保护单元测试。
 */
class Phase3aSupervisionServicesTests {
    private static final long PROJECT_A = 101L;
    private static final long PROJECT_B = 202L;
    private static final long ACTOR_ID = 9L;
    private static final String FOREIGN_MEDIA = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb";

    private CanvasJson json;
    private NarrativeEpisodeContractMapper contractMapper;
    private NarrativeBeatNodeMapper beatMapper;
    private NarrativeForeshadowLedgerMapper foreshadowMapper;
    private EpistemicFactStateMapper epistemicMapper;
    private StageBlockingPlanMapper blockingMapper;
    private StageKeyframeAnchorPairMapper anchorMapper;
    private PerformanceDialogueTrackMapper dialogueMapper;
    private SoundscapeCueAssetMapper cueMapper;
    private SoundscapeEpisodeMixPlanMapper mixPlanMapper;
    private MasteredEpisodeJobMapper masterJobMapper;
    private PromptShotSpecMapper promptSpecMapper;
    private TimelineManifestMapper timelineManifestMapper;
    private BibleCharacterVariantMapper variantMapper;
    private ScriptMapper scriptMapper;
    private ScriptEpisodeMapper scriptEpisodeMapper;
    private ScriptSceneItemMapper scriptSceneMapper;
    private StoryboardMapper storyboardMapper;
    private StoryboardEpisodeMapper storyboardEpisodeMapper;
    private StoryboardSceneMapper storyboardSceneMapper;
    private StoryboardItemMapper storyboardItemMapper;
    private AssetMapper assetMapper;
    private AssetItemMapper assetItemMapper;
    private MediaResourceRepository mediaResources;
    private TargetLeaseService leaseService;
    private TargetGovernanceService governanceService;
    private Phase2aManagedMediaHelper mediaHelper;
    private Phase3aMediaSignalHelper signalHelper;
    private Phase3aOwnershipHelper ownership;
    private NarrativeBeatEpistemicService narrativeService;
    private SpatialStageBlockingService stageBlockingService;
    private PerformanceSoundscapeMasteringService soundscapeService;

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> providerOf(T instance) {
        ObjectProvider<T> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(instance);
        return p;
    }

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
        json = new CanvasJson(objectMapper);
        contractMapper = mock(NarrativeEpisodeContractMapper.class);
        beatMapper = mock(NarrativeBeatNodeMapper.class);
        foreshadowMapper = mock(NarrativeForeshadowLedgerMapper.class);
        epistemicMapper = mock(EpistemicFactStateMapper.class);
        blockingMapper = mock(StageBlockingPlanMapper.class);
        anchorMapper = mock(StageKeyframeAnchorPairMapper.class);
        dialogueMapper = mock(PerformanceDialogueTrackMapper.class);
        cueMapper = mock(SoundscapeCueAssetMapper.class);
        mixPlanMapper = mock(SoundscapeEpisodeMixPlanMapper.class);
        masterJobMapper = mock(MasteredEpisodeJobMapper.class);
        promptSpecMapper = mock(PromptShotSpecMapper.class);
        timelineManifestMapper = mock(TimelineManifestMapper.class);
        variantMapper = mock(BibleCharacterVariantMapper.class);
        scriptMapper = mock(ScriptMapper.class);
        scriptEpisodeMapper = mock(ScriptEpisodeMapper.class);
        scriptSceneMapper = mock(ScriptSceneItemMapper.class);
        storyboardMapper = mock(StoryboardMapper.class);
        storyboardEpisodeMapper = mock(StoryboardEpisodeMapper.class);
        storyboardSceneMapper = mock(StoryboardSceneMapper.class);
        storyboardItemMapper = mock(StoryboardItemMapper.class);
        assetMapper = mock(AssetMapper.class);
        assetItemMapper = mock(AssetItemMapper.class);
        mediaResources = mock(MediaResourceRepository.class);
        leaseService = mock(TargetLeaseService.class);
        governanceService = mock(TargetGovernanceService.class);

        Phase2bOwnershipValidator p2bValidator = new Phase2bOwnershipValidator(
                providerOf(mediaResources), providerOf(scriptMapper), providerOf(scriptEpisodeMapper),
                providerOf(scriptSceneMapper), providerOf(assetMapper), providerOf(assetItemMapper),
                providerOf(storyboardMapper), providerOf(storyboardEpisodeMapper),
                providerOf(storyboardSceneMapper), providerOf(storyboardItemMapper));

        mediaHelper = new Phase2aManagedMediaHelper(
                mediaResources, null, null, objectMapper, "ffmpeg", "ffprobe");
        signalHelper = new Phase3aMediaSignalHelper(mediaHelper);
        ownership = new Phase3aOwnershipHelper(
                p2bValidator, mediaHelper, scriptMapper, scriptEpisodeMapper, scriptSceneMapper,
                storyboardMapper, storyboardEpisodeMapper, storyboardSceneMapper, storyboardItemMapper,
                assetMapper, assetItemMapper, variantMapper, timelineManifestMapper,
                beatMapper, blockingMapper, cueMapper, mixPlanMapper,
                leaseService, governanceService);

        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));

        narrativeService = new NarrativeBeatEpistemicService(
                contractMapper, beatMapper, foreshadowMapper, epistemicMapper, ownership, json);
        stageBlockingService = new SpatialStageBlockingService(
                blockingMapper, anchorMapper, providerOf(promptSpecMapper),
                ownership, mediaHelper, signalHelper, txManager, json);
        soundscapeService = new PerformanceSoundscapeMasteringService(
                dialogueMapper, cueMapper, mixPlanMapper, masterJobMapper,
                providerOf(promptSpecMapper), providerOf(timelineManifestMapper),
                ownership, mediaHelper, signalHelper, txManager, json);
        ReflectionTestUtils.setField(soundscapeService, "health", mock(HealthReviewBoundary.class));
        ReflectionTestUtils.setField(soundscapeService, "lexicon", mock(ComplianceLexicon.class));
        ReflectionTestUtils.setField(soundscapeService, "provenance", mock(ArtifactProvenance.class));
    }

    @Test
    void narrativeGateDetectsMissingHookTalkingHeadGapCliffhangerLeakAndOverdueForeshadow() {
        Asset hero = Asset.builder().id(11L).projectId(PROJECT_A).type("character").name("林舟").build();
        when(assetMapper.selectList(any())).thenReturn(List.of(hero));
        when(contractMapper.selectOne(any())).thenReturn(NarrativeEpisodeContractEntity.builder()
                .id(1L).projectId(PROJECT_A).episodeNumber(3)
                .openingHookDeadlineSec(BigDecimal.valueOf(3.0))
                .maxBeatGapSec(BigDecimal.valueOf(30.0))
                .maxPureDialogueRunSec(BigDecimal.valueOf(18.0))
                .isFinale(0).build());
        when(beatMapper.selectList(any())).thenReturn(List.of(
                NarrativeBeatNodeEntity.builder()
                        .id(101L).projectId(PROJECT_A).episodeNumber(3).beatOrder(1)
                        .beatType("EMOTIONAL_BREATH").startEstSec(BigDecimal.ZERO)
                        .durationEstSec(BigDecimal.valueOf(22.0)).dialogueChars(140)
                        .actionDensityScore(20).tensionScore(30)
                        .summary("林舟提到内鬼暗号")
                        .referencedFactCodesJson("[\"MOLE_IDENTITY\"]")
                        .actorAssetIdsJson("[11]").linkedShotIdsJson("[]").build(),
                NarrativeBeatNodeEntity.builder()
                        .id(102L).projectId(PROJECT_A).episodeNumber(3).beatOrder(2)
                        .beatType("CONFLICT_ESCALATION").startEstSec(BigDecimal.valueOf(60.0))
                        .durationEstSec(BigDecimal.valueOf(6.0)).dialogueChars(20)
                        .actionDensityScore(80).tensionScore(72)
                        .summary("冲突升级但无断章")
                        .referencedFactCodesJson("[]")
                        .actorAssetIdsJson("[11]").linkedShotIdsJson("[]").build()));
        when(epistemicMapper.selectList(any())).thenReturn(List.of(
                EpistemicFactStateEntity.builder()
                        .id(201L).projectId(PROJECT_A).factCode("MOLE_IDENTITY")
                        .factStatement("陈默是内鬼").leakKeywordsJson("[\"内鬼暗号\"]")
                        .characterAssetId(11L).knownFromEpisode(5).knownFromBeatOrder(2)
                        .knowledgeMode("KNOWS_TRUTH").build()));
        when(foreshadowMapper.selectList(any())).thenReturn(List.of(
                NarrativeForeshadowLedgerEntity.builder()
                        .id(301L).projectId(PROJECT_A).threadCode("KEY_PENDANT")
                        .title("残缺玉佩").plantedEpisode(1).expectedPayoffEpisode(2)
                        .status("PLANTED").build()));
        when(scriptMapper.selectList(any())).thenReturn(List.of());
        when(storyboardMapper.selectList(any())).thenReturn(List.of());

        var report = narrativeService.evaluateNarrativeGate(PROJECT_A, 3, false);
        assertThat(report.gatePassed()).isFalse();
        assertThat(report.leakCount()).isGreaterThanOrEqualTo(1);
        assertThat(report.overdueForeshadowCount()).isEqualTo(1);
        assertThat(report.issues()).extracting(NarrativeBeatEpistemicService.NarrativeGateIssue::code)
                .contains(
                        "MISSING_OPENING_3S_HOOK",
                        "TALKING_HEAD_PACING_COLLAPSE",
                        "MISSING_EPISODE_CLIFFHANGER",
                        "EPISTEMIC_KNOWLEDGE_LEAK",
                        "OVERDUE_FORESHADOW_THREAD");
    }

    @Test
    void epistemicDialogueScanStrictlyScopesScriptAndStoryboardToProject() {
        Asset hero = Asset.builder().id(11L).projectId(PROJECT_A).type("character").name("林舟").build();
        when(assetMapper.selectList(any())).thenReturn(List.of(hero));
        when(contractMapper.selectOne(any())).thenReturn(NarrativeEpisodeContractEntity.builder()
                .id(1L).projectId(PROJECT_A).episodeNumber(1).isFinale(1).build());
        when(beatMapper.selectList(any())).thenReturn(List.of(
                NarrativeBeatNodeEntity.builder()
                        .id(101L).projectId(PROJECT_A).episodeNumber(1).beatOrder(1)
                        .beatType("OPENING_3S_HOOK").startEstSec(BigDecimal.ZERO)
                        .durationEstSec(BigDecimal.valueOf(3.0)).dialogueChars(10)
                        .actionDensityScore(80).tensionScore(85)
                        .summary("雨夜破门")
                        .referencedFactCodesJson("[]").actorAssetIdsJson("[11]").linkedShotIdsJson("[]").build()));
        when(epistemicMapper.selectList(any())).thenReturn(List.of(
                EpistemicFactStateEntity.builder()
                        .id(201L).projectId(PROJECT_A).factCode("VAULT_CODE")
                        .factStatement("保险柜密码是0719").leakKeywordsJson("[\"0719\"]")
                        .characterAssetId(11L).knownFromEpisode(4).knownFromBeatOrder(1)
                        .knowledgeMode("KNOWS_TRUTH").build()));
        when(foreshadowMapper.selectList(any())).thenReturn(List.of());

        Script projectAScript = Script.builder().id(50L).projectId(PROJECT_A).build();
        when(scriptMapper.selectList(any())).thenReturn(List.of(projectAScript));
        when(scriptEpisodeMapper.selectList(any())).thenReturn(List.of(
                ScriptEpisode.builder().id(60L).scriptId(50L).episodeNumber(1).build()));
        when(scriptSceneMapper.selectList(any())).thenReturn(List.of(
                ScriptSceneItem.builder().id(70L).scriptId(50L).episodeId(60L).sceneNumber("1-1")
                        .dialogues("[{\"type\":2,\"character_name\":\"林舟\",\"character_asset_id\":\"11\",\"content\":\"我知道密码0719\"}]")
                        .build()));
        when(storyboardMapper.selectList(any())).thenReturn(List.of(Storyboard.builder().id(80L).projectId(PROJECT_A).build()));
        when(storyboardEpisodeMapper.selectList(any())).thenReturn(List.of(
                StoryboardEpisode.builder().id(81L).storyboardId(80L).episodeNumber(1).build()));
        when(storyboardItemMapper.selectList(any())).thenReturn(List.of(
                StoryboardItem.builder().id(82L).storyboardId(80L).storyboardEpisodeId(81L)
                        .dialogue("密码就是0719！").characterIds("[]").build()));

        var report = narrativeService.evaluateNarrativeGate(PROJECT_A, 1, false);
        assertThat(report.gatePassed()).isFalse();
        assertThat(report.leakCount()).isEqualTo(2);
    }

    @Test
    void stageBlockingComputesHandednessAndDetects180AxisCrossWithExactMirrorFix() {
        var actorA = new SpatialStageBlockingService.StageActorInput(
                11L, null, "林舟", 3.0, 5.0, 180.0, "STAND", 91L, "RIGHT", false, null);
        var actorB = new SpatialStageBlockingService.StageActorInput(
                12L, null, "苏念", 7.0, 5.0, 0.0, "STAND", null, "NONE", false, null);
        // 摄像机在 (5, 1) 看向 (5, 5)：F=(0,1), R=(1,0)
        // 林舟 facing=180 -> A=(0,-1) 朝向镜头 FRONTAL，其右手 AR=(az,-ax)=(-1,0)=-R => VIEWER_LEFT_SIDE
        var cam1 = new SpatialStageBlockingService.CameraRigInput(5.0, 1.0, 5.0, 5.0, 60.0, "EYE_LEVEL", "TWO_SHOT");
        var proj1 = stageBlockingService.computeProjection(List.of(actorA, actorB), cam1, 11L, 12L, 10.0, 10.0);
        assertThat(proj1.actors()).hasSize(2);
        var linProj = proj1.actors().getFirst();
        assertThat(linProj.screenSlot()).isEqualTo("SCREEN_LEFT");
        assertThat(linProj.viewAngle()).isEqualTo("FRONTAL");
        assertThat(linProj.propScreenSide()).isEqualTo("VIEWER_LEFT_SIDE");
        assertThat(proj1.handednessGuardClause()).contains("anatomical RIGHT hand").contains("VIEWER_LEFT_SIDE");
        assertThat(proj1.primaryAxisSideSigned()).isLessThan(0.0);

        // 模拟相邻镜头 #2 越轴到 (5, 9)
        var camCross = new SpatialStageBlockingService.CameraRigInput(5.0, 9.0, 5.0, 5.0, 55.0, "EYE_LEVEL", "OTS_B_TO_A");
        var projCross = stageBlockingService.computeProjection(List.of(actorA, actorB), camCross, 11L, 12L, 10.0, 10.0);
        when(storyboardMapper.selectList(any())).thenReturn(List.of());
        when(blockingMapper.selectList(any())).thenReturn(new java.util.ArrayList<>(List.of(
                StageBlockingPlanEntity.builder()
                        .id(1L).projectId(PROJECT_A).sceneId(500L).shotId(1001L)
                        .stageWidthM(BigDecimal.TEN).stageDepthM(BigDecimal.TEN)
                        .primaryAxisAAssetId(11L).primaryAxisBAssetId(12L).intentionalAxisCross(0)
                        .actorsJson(json.write(List.of(actorA, actorB)))
                        .cameraJson(json.write(cam1))
                        .derivedProjectionJson(json.write(proj1))
                        .geometricPassed(1).lastIssuesJson("[]").version(0).build(),
                StageBlockingPlanEntity.builder()
                        .id(2L).projectId(PROJECT_A).sceneId(500L).shotId(1002L)
                        .stageWidthM(BigDecimal.TEN).stageDepthM(BigDecimal.TEN)
                        .primaryAxisAAssetId(11L).primaryAxisBAssetId(12L).intentionalAxisCross(0)
                        .actorsJson(json.write(List.of(
                                new SpatialStageBlockingService.StageActorInput(
                                        11L, null, "林舟", 3.0, 5.0, 180.0, "STAND", 91L, "RIGHT", false, null),
                                new SpatialStageBlockingService.StageActorInput(
                                        12L, null, "苏念", 10.0, 5.0, 0.0, "STAND", null, "NONE", false, null))))
                        .cameraJson(json.write(camCross))
                        .derivedProjectionJson(json.write(projCross))
                        .geometricPassed(1).lastIssuesJson("[]").version(0).build())));

        var report = stageBlockingService.validateSceneSpatialContinuity(PROJECT_A, 500L, 2.5, false);
        assertThat(report.geometricPassed()).isFalse();
        assertThat(report.axisCrossCount()).isEqualTo(1);
        assertThat(report.teleportCount()).isEqualTo(1);
        var axisIssue = report.issues().stream()
                .filter(i -> "GEOMETRIC_180_AXIS_CROSS".equals(i.code()))
                .findFirst().orElseThrow();
        assertThat(axisIssue.suggestedCamX()).isEqualTo(5.0);
        assertThat(axisIssue.suggestedCamZ()).isEqualTo(1.0);
    }

    @Test
    void signalHelperComputesRealRmsMouthMotionCorrelationDuckingAndEbur128() {
        // 构造 1 秒 16kHz PCM16LE：前 0.4s 静音，后 0.6s 满幅正弦信号
        int totalSamples = 16000;
        ByteBuffer pcm = ByteBuffer.allocate(totalSamples * 2).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < totalSamples; i++) {
            short s = i < 6400 ? 0 : (short) Math.round(12000 * Math.sin(2 * Math.PI * 440.0 * i / 16000.0));
            pcm.putShort(s);
        }
        var env = signalHelper.computeAudioEnvelopeFromPcm16le(pcm.array());
        assertThat(env.bins()).hasSize(10);
        assertThat(env.speechStartMs()).isEqualTo(400);
        assertThat(env.speechEndMs()).isEqualTo(1000);
        assertThat(env.activeBinCount()).isEqualTo(6);

        // 构造静态视频（腹语穿帮）-> 必须被拦截
        byte[] staticFrames = new byte[160 * 90 * 8];
        var staticMotion = signalHelper.computeLowerFaceMotionFromGrayFrames(staticFrames, 160, 90);
        var ventriloquist = soundscapeService.evaluateEnvelopeAlignment("ON_SCREEN_LIPSYNC", env, staticMotion);
        assertThat(ventriloquist.passed()).isFalse();
        assertThat(ventriloquist.issues()).extracting(PerformanceSoundscapeMasteringService.PerformanceIssue::code)
                .contains("VENTRILOQUIST_STATIC_MOUTH");

        // 构造 OS 镜头出现大幅口部运动 -> 拦截 OS_UNEXPECTED_MOUTH_FLAP
        var highMotion = new Phase3aMediaSignalHelper.VideoMotionEnvelope(List.of(0.22, 0.25, 0.21), 0.23, 0.25);
        var osCheck = soundscapeService.evaluateEnvelopeAlignment("INNER_MONOLOGUE_OS", null, highMotion);
        assertThat(osCheck.passed()).isFalse();
        assertThat(osCheck.issues()).extracting(PerformanceSoundscapeMasteringService.PerformanceIssue::code)
                .contains("OS_UNEXPECTED_MOUTH_FLAP");

        // 闪避表达式 & ebur128 解析
        String expr = soundscapeService.buildDuckingVolumeExpression(List.of(new double[]{0.5, 2.5}), -10.0);
        assertThat(expr).contains("between(t,0.500,2.500)").contains("0.3162");
        var loudness = signalHelper.parseEbur128Output("""
                [Parsed_ebur128_0 @ 0x1] Summary:
                  Integrated loudness:
                    I:         -14.1 LUFS
                  True peak:
                    Peak:       -1.6 dBFS
                """);
        assertThat(loudness.integratedLufs()).isEqualTo(-14.1);
        assertThat(loudness.truePeakDb()).isEqualTo(-1.6);
    }

    @Test
    void enforcesCrossProject403IdorHostPathRejectionAndLockedGovernanceGuards() {
        // 跨项目 Asset -> 403 ACCESS_DENIED
        when(assetMapper.selectById(999L)).thenReturn(Asset.builder().id(999L).projectId(PROJECT_B).name("他山角色").build());
        assertThatThrownBy(() -> narrativeService.upsertEpistemicState(PROJECT_A,
                new NarrativeBeatEpistemicService.EpistemicStateUpsertRequest(
                        "F1", "秘密", List.of("秘密"), 999L, 2, 1, "KNOWS_TRUTH", null, null), ACTOR_ID))
                .isInstanceOf(SupervisionException.class)
                .extracting("errorCode").isEqualTo("ACCESS_DENIED");

        // 跨项目 Variant -> 403 ACCESS_DENIED
        when(variantMapper.selectById(888L)).thenReturn(BibleCharacterVariantEntity.builder()
                .id(888L).projectId(PROJECT_B).build());
        assertThatThrownBy(() -> ownership.verifyOptionalVariantOwnership(PROJECT_A, 888L))
                .isInstanceOf(SupervisionException.class)
                .extracting("errorCode").isEqualTo("ACCESS_DENIED");

        // 跨项目 TimelineManifest -> 403 ACCESS_DENIED
        when(timelineManifestMapper.selectById(777L)).thenReturn(TimelineManifestEntity.builder()
                .id(777L).projectId(PROJECT_B).build());
        assertThatThrownBy(() -> ownership.verifyOptionalTimelineManifestOwnership(PROJECT_A, 777L))
                .isInstanceOf(SupervisionException.class)
                .extracting("errorCode").isEqualTo("ACCESS_DENIED");

        // 跨项目托管媒体 -> 403 ACCESS_DENIED
        var foreignRow = mock(MediaResourceRepository.Row.class);
        var foreignRes = mock(MediaResource.class);
        when(foreignRes.projectId()).thenReturn(PROJECT_B);
        when(foreignRow.resource()).thenReturn(foreignRes);
        when(mediaResources.get(FOREIGN_MEDIA, false)).thenReturn(foreignRow);
        assertThatThrownBy(() -> ownership.verifyOptionalManagedMedia(PROJECT_A, FOREIGN_MEDIA))
                .isInstanceOf(SupervisionException.class)
                .extracting("errorCode").isEqualTo("ACCESS_DENIED");

        // 宿主机路径注入 -> 拒绝
        assertThatThrownBy(() -> ownership.verifyOptionalManagedMedia(PROJECT_A, "/etc/passwd"))
                .isInstanceOf(SupervisionException.class)
                .extracting("errorCode").isEqualTo("INVALID_ARGUMENT");

        // 租约冲突与锁稿保护 -> 同步回写 PromptShotSpec 必须拦截
        Storyboard sb = Storyboard.builder().id(10L).projectId(PROJECT_A).build();
        StoryboardItem shot = StoryboardItem.builder().id(1001L).storyboardId(10L).storyboardSceneId(500L).build();
        when(storyboardMapper.selectById(10L)).thenReturn(sb);
        when(storyboardItemMapper.selectById(1001L)).thenReturn(shot);
        doThrow(SupervisionException.lockedOverwrite(TargetKinds.SHOT, 1001L, "LOCKED"))
                .when(governanceService).requireWritable(eq(PROJECT_A), eq(TargetKinds.SHOT), eq(1001L),
                        eq(false), eq(false), any(), eq(false));
        assertThatThrownBy(() -> soundscapeService.routeDialoguePerformance(PROJECT_A,
                new PerformanceSoundscapeMasteringService.DialogueRouteRequest(
                        1001L, null, "INNER_MONOLOGUE_OS", "他不会发现的", "CALM",
                        Map.of(), null, null, true, null, null, null),
                ACTOR_ID, false))
                .isInstanceOf(SupervisionException.class)
                .extracting("errorCode").isEqualTo("LOCKED_OVERWRITE_FORBIDDEN");
    }

    @Test
    void routeDialoguePerformanceResetsGatePassedWhenSwitchingFromOsToOnScreenLipsync() {
        Storyboard sb = Storyboard.builder().id(10L).projectId(PROJECT_A).build();
        StoryboardItem shot = StoryboardItem.builder().id(1002L).storyboardId(10L).storyboardSceneId(500L).build();
        when(storyboardMapper.selectById(10L)).thenReturn(sb);
        when(storyboardItemMapper.selectById(1002L)).thenReturn(shot);

        PerformanceDialogueTrackEntity existingOs = PerformanceDialogueTrackEntity.builder()
                .id(55L)
                .projectId(PROJECT_A)
                .shotId(1002L)
                .deliveryMode("INNER_MONOLOGUE_OS")
                .dialogueText("内心话")
                .lipsyncAlignmentScore(96)
                .gatePassed(1)
                .lastIssuesJson("[{\"code\":\"OLD\",\"severity\":\"WARN\",\"message\":\"old\"}]")
                .version(1)
                .build();
        when(dialogueMapper.selectForUpdate(PROJECT_A, 1002L)).thenReturn(existingOs);

        var updated = soundscapeService.routeDialoguePerformance(
                PROJECT_A,
                new PerformanceSoundscapeMasteringService.DialogueRouteRequest(
                        1002L, null, "ON_SCREEN_LIPSYNC", "当面质问", "ANGRY",
                        Map.of(), null, null, false, null, null, null),
                ACTOR_ID, true);

        assertThat(updated.deliveryMode()).isEqualTo("ON_SCREEN_LIPSYNC");
        assertThat(updated.gatePassed()).isFalse();
        assertThat(updated.lipsyncAlignmentScore()).isNull();
        assertThat(updated.issues()).isEmpty();
    }

    @Test
    void upsertEpisodeContractChecksControlledWriteOnPreviousEpisodeIdWhenChanged() {
        NarrativeEpisodeContractEntity existing = NarrativeEpisodeContractEntity.builder()
                .id(7L)
                .projectId(PROJECT_A)
                .episodeNumber(1)
                .episodeId(301L)
                .openingHookType("ACTION_HOOK")
                .version(0)
                .build();
        // 预读新旧分集以计算统一锁序，锁定读仍返回同一合约。
        when(contractMapper.selectOne(any())).thenReturn(existing);
        when(contractMapper.selectForUpdate(PROJECT_A, 1)).thenReturn(existing);
        doThrow(SupervisionException.lockedOverwrite(TargetKinds.STORYBOARD_EPISODE, 301L, "LOCKED"))
                .when(governanceService).requireWritable(eq(PROJECT_A), eq(TargetKinds.STORYBOARD_EPISODE),
                        eq(301L), eq(false), eq(false), any(), eq(false));

        assertThatThrownBy(() -> narrativeService.upsertEpisodeContract(
                PROJECT_A,
                new NarrativeBeatEpistemicService.EpisodeContractUpsertRequest(
                        1, null, "ACTION_HOOK", 3.0, 90.0, 30.0, 15.0,
                        null, null, false, List.of(), null),
                ACTOR_ID, false))
                .isInstanceOf(SupervisionException.class)
                .extracting("errorCode").isEqualTo("LOCKED_OVERWRITE_FORBIDDEN");
        verify(governanceService).requireWritable(PROJECT_A, TargetKinds.STORYBOARD_EPISODE, 301L,
                false, false, null, false);
    }
}

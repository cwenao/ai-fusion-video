package com.stonewu.fusion.service.supervision.phase2a;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.entity.supervision.AestheticMemoryEntity;
import com.stonewu.fusion.entity.supervision.phase2a.BibleCharacterVariantEntity;
import com.stonewu.fusion.entity.supervision.phase2a.BibleSceneRigEntity;
import com.stonewu.fusion.entity.supervision.phase2a.ShotPlanContinuityLinkEntity;
import com.stonewu.fusion.entity.supervision.phase2a.VlmCriticReportEntity;
import com.stonewu.fusion.mapper.supervision.TargetReviewEventMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.BibleCharacterVariantMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.BibleSceneRigMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.PromptShotSpecMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.ShotPlanContinuityLinkMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.VlmCriticReportMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.VoiceDialogueAudioMapper;
import com.stonewu.fusion.repository.media.MediaResourceRepository;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.media.model.MediaFacts;
import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.media.model.MediaResource;
import com.stonewu.fusion.service.supervision.AestheticMemoryService;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetLeaseService;
import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Phase 2A 核心业务规则单元测试：
 * 覆盖剧集圣经变体匹配与 Context Pack 预算裁剪、超长多节拍与冲突运镜拆镜提案、
 * 连续短镜无锚点碎切割裂拦截、8 维提示词完整度门禁、跨项目托管媒体 403 越权拦截以及真实像素视觉信号分析。
 */
class Phase2aSupervisionUnitTests {
    private static final long PROJECT_ID = 11L;
    private static final String MEDIA_A = "11111111-1111-4111-8111-111111111111";
    private static final String MEDIA_FOREIGN = "99999999-9999-4999-8999-999999999999";

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
    private final CanvasJson json = new CanvasJson(objectMapper);

    @Test
    void enforcesCrossProject403AndRejectsHostLocalFilePath() {
        MediaResourceRepository mediaRepo = mock(MediaResourceRepository.class);
        MediaFacts sampleFacts = new MediaFacts(
                MediaKind.VIDEO, "video/mp4", 1024L, "a".repeat(64), 1280, 720, 3000L, true);
        MediaResource foreignRes = new MediaResource(
                MEDIA_FOREIGN, 999L, 1, 8L, 8L, "foreign.mp4", sampleFacts, "READY", 1,
                null, LocalDateTime.now(), LocalDateTime.now());
        when(mediaRepo.get(MEDIA_FOREIGN, false)).thenReturn(
                new MediaResourceRepository.Row(foreignRes, "h1", "blob-1", 1L, null, null));

        MediaResource ownRes = new MediaResource(
                MEDIA_A, PROJECT_ID, 1, 8L, 8L, "own.mp4", sampleFacts, "READY", 1,
                null, LocalDateTime.now(), LocalDateTime.now());
        when(mediaRepo.get(MEDIA_A, false)).thenReturn(
                new MediaResourceRepository.Row(ownRes, "h2", "blob-2", 1L, null, null));

        Phase2aManagedMediaHelper helper = new Phase2aManagedMediaHelper(
                mediaRepo, null, null, objectMapper, "ffmpeg", "ffprobe");

        assertThat(helper.normalizeAndVerifyProjectMedia(PROJECT_ID, "media://" + MEDIA_A)).isEqualTo(MEDIA_A);

        assertThatThrownBy(() -> helper.normalizeAndVerifyProjectMedia(PROJECT_ID, "/etc/passwd"))
                .isInstanceOf(SupervisionException.class)
                .satisfies(ex -> {
                    SupervisionException se = (SupervisionException) ex;
                    assertThat(se.getCode()).isEqualTo(400);
                    assertThat(se.getErrorCode()).isEqualTo("INVALID_ARGUMENT");
                });

        assertThatThrownBy(() -> helper.normalizeAndVerifyProjectMedia(PROJECT_ID, MEDIA_FOREIGN))
                .isInstanceOf(SupervisionException.class)
                .satisfies(ex -> {
                    SupervisionException se = (SupervisionException) ex;
                    assertThat(se.getCode()).isEqualTo(403);
                    assertThat(se.getErrorCode()).isEqualTo("ACCESS_DENIED");
                });
    }

    @Test
    void contextPackResolvesEffectiveVariantAndTrimsToTokenBudget() {
        BibleCharacterVariantMapper variantMapper = mock(BibleCharacterVariantMapper.class);
        BibleSceneRigMapper rigMapper = mock(BibleSceneRigMapper.class);
        ShotPlanContinuityLinkMapper linkMapper = mock(ShotPlanContinuityLinkMapper.class);
        PromptShotSpecMapper promptMapper = mock(PromptShotSpecMapper.class);
        VlmCriticReportMapper criticMapper = mock(VlmCriticReportMapper.class);
        AestheticMemoryService aestheticService = mock(AestheticMemoryService.class);
        TargetGovernanceService govService = mock(TargetGovernanceService.class);
        TargetReviewEventMapper reviewMapper = mock(TargetReviewEventMapper.class);

        when(variantMapper.selectList(any())).thenReturn(List.of(
                BibleCharacterVariantEntity.builder()
                        .id(1L).projectId(PROJECT_ID).characterAssetId(101L)
                        .variantCode("default").variantName("默认常服")
                        .fromEpisode(1).fromScene(1).toEpisode(10).toScene(99)
                        .appearanceTraits("黑短发，整洁深蓝风衣").active(1).version(0).build(),
                BibleCharacterVariantEntity.builder()
                        .id(2L).projectId(PROJECT_ID).characterAssetId(101L)
                        .variantCode("battle_damaged").variantName("战损雨夜装")
                        .fromEpisode(2).fromScene(1).toEpisode(3).toScene(5)
                        .appearanceTraits("黑短发湿透贴额，眉骨划伤渗血")
                        .costumeDamageTraits("深蓝风衣左肩撕裂沾泥")
                        .referenceMediaIdsJson(json.write(List.of(MEDIA_A)))
                        .active(1).version(1).build()));

        when(rigMapper.selectOne(any())).thenReturn(BibleSceneRigEntity.builder()
                .id(10L).projectId(PROJECT_ID).episodeNumber(2).sceneId(201L).sceneCode("2-3")
                .lightingDirection("右侧冷蓝霓虹主光").colorTempTag("冷青蓝 5600K")
                .axis180Rule("主角居左向右看，机位锁南侧")
                .characterVariantMapJson(json.write(Map.of("101", "battle_damaged")))
                .version(0).build());

        when(aestheticService.getProjectContext(PROJECT_ID)).thenReturn(
                new AestheticMemoryService.AestheticContext(
                        PROJECT_ID,
                        List.of(
                                AestheticMemoryEntity.builder().title("标杆1").content("长描述".repeat(40)).build(),
                                AestheticMemoryEntity.builder().title("标杆2").content("长描述".repeat(40)).build(),
                                AestheticMemoryEntity.builder().title("标杆3").content("长描述".repeat(40)).build()),
                        List.of(
                                AestheticMemoryEntity.builder().defectTag("CHARACTER_COLLAPSE").hitCount(3).content("避免脸崩".repeat(30)).build(),
                                AestheticMemoryEntity.builder().defectTag("LIGHTING_JUMP").hitCount(2).content("避免跳光".repeat(30)).build(),
                                AestheticMemoryEntity.builder().defectTag("ANATOMY").hitCount(2).content("避免多指".repeat(30)).build(),
                                AestheticMemoryEntity.builder().defectTag("FLICKER").hitCount(1).content("避免闪烁".repeat(30)).build()),
                        List.of(),
                        ""));
        when(govService.getSnapshot(eq(PROJECT_ID), any(), any())).thenReturn(
                new TargetGovernanceService.GovernanceSnapshot(
                        null, PROJECT_ID, "storyboardScene", 201L, "DRAFT", 0,
                        null, null, null, null, null, null, 0, 0, List.of(), null, null, null));
        when(reviewMapper.selectList(any())).thenReturn(List.of());
        when(criticMapper.selectList(any())).thenReturn(List.of());

        Phase2aManagedMediaHelper noOpHelper = new Phase2aManagedMediaHelper(
                (MediaResourceRepository) null, null, null, objectMapper, "ffmpeg", "ffprobe");
        SeriesBibleService bibleService = new SeriesBibleService(
                variantMapper, rigMapper, linkMapper, promptMapper, criticMapper,
                noOpHelper,
                aestheticService, govService, reviewMapper,
                null, null, null, null, null, null, json);

        var pack = bibleService.getContextPack(PROJECT_ID, null, 201L, null, 450);
        assertThat(pack.activeCharacterVariants()).hasSize(1);
        assertThat(pack.activeCharacterVariants().getFirst().variantCode()).isEqualTo("battle_damaged");
        assertThat(pack.trimmed()).isTrue();
        assertThat(pack.trimmedSections()).contains("positiveExemplars", "negativeAvoidanceRules");
    }

    @Test
    void pacingPlannerBlocksOverlongMultiBeatConflictAndUnanchoredFragmentation() {
        ShotPlanContinuityLinkMapper linkMapper = mock(ShotPlanContinuityLinkMapper.class);
        VoiceDialogueAudioMapper audioMapper = mock(VoiceDialogueAudioMapper.class);
        PromptShotSpecMapper promptMapper = mock(PromptShotSpecMapper.class);
        SeriesBibleService bibleService = mock(SeriesBibleService.class);

        when(linkMapper.selectList(any())).thenReturn(List.of());
        when(audioMapper.selectList(any())).thenReturn(List.of());

        StoryboardPacingPlannerService planner = new StoryboardPacingPlannerService(
                linkMapper, audioMapper, promptMapper, null, bibleService,
                new Phase2aManagedMediaHelper((MediaResourceRepository) null, null, null, objectMapper, "ffmpeg", "ffprobe"));

        // 场景 A：超长 8.5s + 多节拍 + 推拉冲突 + 台词溢出
        var overlongReport = planner.validateShotPlan(PROJECT_ID,
                new StoryboardPacingPlannerService.ShotPlanValidateRequest(
                        201L, "H3_DEFAULT", List.of(
                        new StoryboardPacingPlannerService.ShotPlanInput(
                                301L, "1-1", 8.5,
                                "林舟先推开铁门冲入走廊，然后拔出长刀格挡袭击，接着转身翻越栏杆逃离",
                                "DOLLY_IN + DOLLY_OUT",
                                "别过来，这里已经全部被封锁了，你再往前走一步后果自负！",
                                9.2, null, false))));

        assertThat(overlongReport.passed()).isFalse();
        assertThat(overlongReport.issues()).extracting(StoryboardPacingPlannerService.PlanIssue::code)
                .contains("DURATION_EXCEEDS_ADHERENCE_WINDOW", "ACTION_BEAT_OVERLOAD",
                        "CONFLICTING_CAMERA_MOVEMENT", "DIALOGUE_DURATION_OVERFLOW");
        assertThat(overlongReport.splitProposals()).hasSize(1);
        var proposal = overlongReport.splitProposals().getFirst();
        assertThat(proposal.subShots().size()).isBetween(2, 4);
        assertThat(proposal.subShots()).allSatisfy(sub -> {
            assertThat(sub.suggestedDurationSec()).isBetween(2.5, 4.5);
        });

        // 场景 B：连续 3 个 <1.8s 短镜且无接力锚点 -> 触发 FRAGMENTATION_SEVERITY_HIGH
        var fragReport = planner.validateShotPlan(PROJECT_ID,
                new StoryboardPacingPlannerService.ShotPlanValidateRequest(
                        201L, "H3_DEFAULT", List.of(
                        new StoryboardPacingPlannerService.ShotPlanInput(311L, "2-1", 1.2, "抬头看天", "STATIC_LOCK", null, null, null, false),
                        new StoryboardPacingPlannerService.ShotPlanInput(312L, "2-2", 1.3, "伸手推门", "STATIC_LOCK", null, null, null, false),
                        new StoryboardPacingPlannerService.ShotPlanInput(313L, "2-3", 1.4, "迈步跨过门槛", "STATIC_LOCK", null, null, null, false))));
        assertThat(fragReport.passed()).isFalse();
        assertThat(fragReport.fragmentationAlert()).isTrue();
        assertThat(fragReport.issues()).extracting(StoryboardPacingPlannerService.PlanIssue::code)
                .contains("FRAGMENTATION_SEVERITY_HIGH");

        // 场景 C：为短镜补齐 AUDIO_JL_BRIDGE 跨切点桥接 -> 消除割裂阻塞
        when(linkMapper.selectList(any())).thenReturn(List.of(
                ShotPlanContinuityLinkEntity.builder()
                        .id(1L).projectId(PROJECT_ID).sceneId(201L).chainGroupId("c1").sequenceOrder(1)
                        .fromShotId(311L).toShotId(312L).transitionLinkMode("AUDIO_JL_BRIDGE").audioLeadLagMs(-350).build(),
                ShotPlanContinuityLinkEntity.builder()
                        .id(2L).projectId(PROJECT_ID).sceneId(201L).chainGroupId("c1").sequenceOrder(2)
                        .fromShotId(312L).toShotId(313L).transitionLinkMode("TAIL_TO_HEAD_FRAME")
                        .tailFrameMediaId(MEDIA_A).handoffPoseNote("右手扶门承接").build()));
        var bridgedReport = planner.validateShotPlan(PROJECT_ID,
                new StoryboardPacingPlannerService.ShotPlanValidateRequest(
                        201L, "H3_DEFAULT", List.of(
                        new StoryboardPacingPlannerService.ShotPlanInput(311L, "2-1", 1.2, "抬头看天", "STATIC_LOCK", null, null, null, false),
                        new StoryboardPacingPlannerService.ShotPlanInput(312L, "2-2", 1.3, "伸手推门", "STATIC_LOCK", null, null, null, false),
                        new StoryboardPacingPlannerService.ShotPlanInput(313L, "2-3", 1.4, "迈步跨过门槛", "STATIC_LOCK", null, null, null, false))));
        assertThat(bridgedReport.passed()).isTrue();
        assertThat(bridgedReport.fragmentationAlert()).isFalse();
    }

    @Test
    void promptCompletenessGateBlocksBareCharacterAndPassesComplete8Slots() {
        PromptShotSpecMapper specMapper = mock(PromptShotSpecMapper.class);
        ShotPlanContinuityLinkMapper linkMapper = mock(ShotPlanContinuityLinkMapper.class);
        VoiceDialogueAudioMapper audioMapper = mock(VoiceDialogueAudioMapper.class);
        SeriesBibleService bibleService = mock(SeriesBibleService.class);
        StoryboardPacingPlannerService pacingPlanner = new StoryboardPacingPlannerService(
                linkMapper, audioMapper, specMapper, null, bibleService,
                new Phase2aManagedMediaHelper((MediaResourceRepository) null, null, null, objectMapper, "ffmpeg", "ffprobe"));

        VideoPromptCompilerService compiler = new VideoPromptCompilerService(
                specMapper, linkMapper, audioMapper, null, bibleService, pacingPlanner,
                mock(AestheticMemoryService.class),
                new Phase2aManagedMediaHelper((MediaResourceRepository) null, null, null, objectMapper, "ffmpeg", "ffprobe"),
                mock(TargetGovernanceService.class), mock(TargetLeaseService.class), json);

        // 不完整 + 裸人名提示词 -> 阻断
        var weak = compiler.evaluateCompletenessGate(PROJECT_ID,
                new VideoPromptCompilerService.CompletenessGateRequest(
                        null, null, "H3_DEFAULT", 3.5,
                        new VideoPromptCompilerService.VideoPromptSlots(
                                "林舟站在门口", "夜晚街角", "中景", "STATIC_LOCK", "", "抬头看", "", ""),
                        null, 85));
        assertThat(weak.passed()).isFalse();
        assertThat(weak.completenessScore()).isLessThan(85);
        assertThat(weak.missingSlots()).contains("initialFrameState", "endFrameHandoffState", "styleAndNegativeGuards");
        assertThat(weak.issues()).extracting(VideoPromptCompilerService.GateIssue::code)
                .contains("BARE_CHARACTER_NAME_WITHOUT_ANCHOR");

        // 完整 8 维规范 -> 满分 100 通过
        var complete = compiler.evaluateCompletenessGate(PROJECT_ID,
                new VideoPromptCompilerService.CompletenessGateRequest(
                        null, null, "H3_DEFAULT", 3.5,
                        new VideoPromptCompilerService.VideoPromptSlots(
                                "林舟[battle_damaged]，黑短发带雨水，身着左肩撕裂的深蓝风衣，绑定定妆参考图 media://" + MEDIA_A,
                                "雨夜旧书店外廊，右上方冷蓝霓虹主光叠加门内暖黄补光，湿滑反光石板",
                                "MCU 中近景平视，主角居画左 1/3 严格遵守 180° 轴线向右看",
                                "SLOW_DOLLY_IN（缓慢稳定前推）",
                                "0.0s 承接上一镜尾帧姿态，右手按在潮湿门把上微垂视线",
                                "在 3.5s 内缓慢抬头并眼神坚定地轻推木门留出半道缝隙",
                                "结束帧定格于主角直视右侧门缝、右手稳扶门沿的姿态，供下一镜顺接",
                                "电影写实胶片质感，冷青蓝夜景；禁止多手指多肢体、禁止面部漂移与画面闪烁"),
                        null, 85));
        assertThat(complete.passed()).isTrue();
        assertThat(complete.completenessScore()).isEqualTo(100);
        assertThat(complete.missingSlots()).isEmpty();
    }

    @Test
    void localVisionAnalyzerDetectsHealthyDynamicVsFrozenAndBlackJumpFrames() {
        LocalDeterministicVisionAnalyzer analyzer = new LocalDeterministicVisionAnalyzer();

        // 1. 正常带运动变化的高清帧序列 -> 高分通过
        List<MultimodalVisionProvider.SampledFrame> healthy = List.of(
                new MultimodalVisionProvider.SampledFrame(0, 0.3, drawMovingBox(640, 360, 60, new Color(40, 90, 140))),
                new MultimodalVisionProvider.SampledFrame(1, 1.2, drawMovingBox(640, 360, 180, new Color(44, 94, 142))),
                new MultimodalVisionProvider.SampledFrame(2, 2.1, drawMovingBox(640, 360, 300, new Color(46, 96, 144))),
                new MultimodalVisionProvider.SampledFrame(3, 3.0, drawMovingBox(640, 360, 420, new Color(48, 98, 146))));
        var healthyEval = analyzer.evaluate(new MultimodalVisionProvider.VisionEvaluationInput(
                PROJECT_ID, "shot", 301L, true, 3.3, 640, 360, null, healthy, List.of(), null, List.of()));
        assertThat(healthyEval.overallScore()).isGreaterThanOrEqualTo(85);
        assertThat(healthyEval.violatedDimensions()).isEmpty();

        // 2. 静止死帧 + 黑屏帧 -> 低分拦截并产出槽位修复处方
        BufferedImage frozenImg = drawMovingBox(640, 360, 120, new Color(10, 10, 10));
        List<MultimodalVisionProvider.SampledFrame> broken = List.of(
                new MultimodalVisionProvider.SampledFrame(0, 0.3, frozenImg),
                new MultimodalVisionProvider.SampledFrame(1, 1.2, frozenImg),
                new MultimodalVisionProvider.SampledFrame(2, 2.1, frozenImg),
                new MultimodalVisionProvider.SampledFrame(3, 3.0, frozenImg));
        var brokenEval = analyzer.evaluate(new MultimodalVisionProvider.VisionEvaluationInput(
                PROJECT_ID, "shot", 302L, true, 3.3, 640, 360, null, broken, List.of(), null, List.of()));
        assertThat(brokenEval.overallScore()).isLessThan(70);
        assertThat(brokenEval.defectFrames()).extracting(MultimodalVisionProvider.DefectFrame::code)
                .contains("DARK_OR_BLACK_FRAME", "STATIC_FROZEN_VIDEO");
        assertThat(brokenEval.slotRepairSuggestions()).isNotEmpty();
    }

    private BufferedImage drawMovingBox(int w, int h, int boxX, Color bg) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        try {
            g.setColor(bg);
            g.fillRect(0, 0, w, h);
            g.setColor(bg.getRed() < 15 ? new Color(12, 12, 12) : new Color(220, 180, 90));
            g.fillRect(boxX, h / 3, 120, 120);
        } finally {
            g.dispose();
        }
        return img;
    }
}

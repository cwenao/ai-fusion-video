package com.stonewu.fusion.integration;

import java.util.Optional;
import org.mockito.Mockito;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import com.stonewu.fusion.service.supervision.SubtitleOcrVerifier;
import com.stonewu.fusion.service.supervision.AsrTranscriptVerifier;
import com.stonewu.fusion.service.supervision.DeliverySnapshotService;
import org.springframework.context.ApplicationContext;
import com.stonewu.fusion.service.supervision.ApprovalDependencyDigestService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.asset.AssetItem;
import com.stonewu.fusion.entity.project.Project;
import com.stonewu.fusion.entity.script.Script;
import com.stonewu.fusion.entity.script.ScriptEpisode;
import com.stonewu.fusion.entity.script.ScriptSceneItem;
import com.stonewu.fusion.entity.storyboard.Storyboard;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.storyboard.StoryboardScene;
import com.stonewu.fusion.entity.supervision.phase2b.EventOutboxEntity;
import com.stonewu.fusion.entity.supervision.phase2b.ProductionRunEntity;
import com.stonewu.fusion.entity.system.User;
import com.stonewu.fusion.mapper.asset.AssetItemMapper;
import com.stonewu.fusion.mapper.asset.AssetMapper;
import com.stonewu.fusion.mapper.project.ProjectMapper;
import com.stonewu.fusion.mapper.script.ScriptEpisodeMapper;
import com.stonewu.fusion.mapper.script.ScriptMapper;
import com.stonewu.fusion.mapper.script.ScriptSceneItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardEpisodeMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardSceneMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.EventOutboxMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.ProductionRunMapper;
import com.stonewu.fusion.mapper.system.UserMapper;
import com.stonewu.fusion.security.TokenService;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.mcp.McpProjectCredentials;
import com.stonewu.fusion.service.media.MediaIntakeService;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.service.supervision.ImpactLineageService;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetGovernanceState;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.TargetLeaseService;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService;
import com.stonewu.fusion.service.supervision.phase2a.SeriesBibleService;
import com.stonewu.fusion.service.supervision.phase2a.VideoPromptCompilerService;
import com.stonewu.fusion.service.supervision.phase2a.VlmContinuityCriticService;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
import com.stonewu.fusion.service.supervision.phase3a.NarrativeBeatEpistemicService;
import com.stonewu.fusion.service.supervision.phase3a.PerformanceSoundscapeMasteringService;
import com.stonewu.fusion.service.supervision.phase3a.SpatialStageBlockingService;
import com.stonewu.fusion.service.supervision.phase3b.AutonomyPolicyAndScreeningService;
import com.stonewu.fusion.service.supervision.phase3b.ModelTierCapabilityRouterService;
import com.stonewu.fusion.service.supervision.phase3b.SeasonBatchDagAndCircuitBreakerService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 第三轮全栈跨阶段深度协同端到端集成测试（闭环 E / F / G / H + IDOR + 租约锁稿保护）：
 * 真实 MySQL 8.4.6（Flyway V1.1.4.4.8 -> V1.1.4.4.12 连续无断号）+ Redis 7.4.5 + 原生 FFmpeg/FFprobe。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SupervisionPhase3UnifiedSynergyIT {
    // 仅为合成音画提供独立识别器的固定响应，不替代真实渲染或交付检查。
    @MockitoSpyBean AsrTranscriptVerifier speech;
    @MockitoSpyBean SubtitleOcrVerifier captions;

    @Autowired
    ApplicationContext labelContext;
    @Autowired
    private ApprovalDependencyDigestService dependencies;


    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4.6")
            .withDatabaseName("ai_fusion_video")
            .withUsername("afv")
            .withPassword("afv-test");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4.5-alpine")
            .withExposedPorts(6379);

    @TempDir
    static Path tempDir;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", MYSQL::getJdbcUrl);
        properties.add("spring.datasource.username", MYSQL::getUsername);
        properties.add("spring.datasource.password", MYSQL::getPassword);
        properties.add("spring.data.redis.host", REDIS::getHost);
        properties.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        properties.add("spring.data.redis.password", () -> "");
        properties.add("fusion.agentscope.v2.state.mode", () -> "in-memory");
        properties.add("app.project-mcp.enabled", () -> true);
        properties.add("app.project-mcp.allowed-hosts", () -> "localhost,127.0.0.1");
        properties.add("app.storage.local-base-path", () -> tempDir.resolve("media").toString());
        properties.add("app.production.poll-ms", () -> 3600000);
        properties.add("app.supervision.phase2b.outbox.poll-ms", () -> 3600000);
        properties.add("video.compose.ffmpeg-path", () -> System.getProperty("test.ffmpeg.path", "ffmpeg"));
        properties.add("video.compose.ffprobe-path", () -> System.getProperty("test.ffprobe.path", "ffprobe"));
    }

    @LocalServerPort
    int port;

    @Autowired
    UserMapper userMapper;
    @Autowired
    ProjectMapper projectMapper;
    @Autowired
    ScriptMapper scriptMapper;
    @Autowired
    ScriptEpisodeMapper scriptEpisodeMapper;
    @Autowired
    ScriptSceneItemMapper scriptSceneMapper;
    @Autowired
    AssetMapper assetMapper;
    @Autowired
    AssetItemMapper assetItemMapper;
    @Autowired
    StoryboardMapper storyboardMapper;
    @Autowired
    StoryboardEpisodeMapper storyboardEpisodeMapper;
    @Autowired
    StoryboardSceneMapper storyboardSceneMapper;
    @Autowired
    StoryboardItemMapper storyboardItemMapper;
    @Autowired
    EventOutboxMapper outboxMapper;
    @Autowired
    ProductionRunMapper productionRunMapper;
    @Autowired
    TokenService tokenService;
    @Autowired
    McpProjectCredentials mcpCredentials;
    @Autowired
    MediaIntakeService mediaIntakeService;
    @Autowired
    SeriesBibleService bibleService;
    @Autowired
    VideoPromptCompilerService promptCompiler;
    @Autowired
    VlmContinuityCriticService vlmCriticService;
    @Autowired
    AnimaticAndTimelineService timelineService;
    @Autowired
    ImpactLineageService lineageService;
    @Autowired
    TargetGovernanceService governanceService;
    @Autowired
    TargetLeaseService leaseService;
    @Autowired
    NarrativeBeatEpistemicService narrativeService;
    @Autowired
    SpatialStageBlockingService stageBlockingService;
    @Autowired
    PerformanceSoundscapeMasteringService soundscapeService;
    @Autowired
    ModelTierCapabilityRouterService routerService;
    @Autowired
    AutonomyPolicyAndScreeningService autonomyService;
    @Autowired
    SeasonBatchDagAndCircuitBreakerService seasonDagService;
    @Autowired
    ObjectMapper objectMapper;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    @Test
    void verifiesLoopsEFGHWithCrossProjectIsolationAndLeaseLockProtection() throws Exception {
        User user = User.builder()
                .username("p3u-" + UUID.randomUUID().toString().substring(0, 8))
                .password("$2a$10$dummyhashdummyhashdummyhashdummyhashdummyhashdummyhash1")
                .nickname("Phase3总导演").status(1).build();
        userMapper.insert(user);
        CanvasActor actor = new CanvasActor(user.getId(), null);
        String jwt = tokenService.createToken(user.getId(), user.getUsername(), null).getAccessToken();

        Project projectA = Project.builder()
                .name("Phase 3 协同主项目").ownerType(1).ownerId(user.getId()).scope(2).status(1).version(0).build();
        projectMapper.insert(projectA);
        Long projectId = projectA.getId();
        Project projectB = Project.builder()
                .name("Phase 3 隔离项目B").ownerType(1).ownerId(user.getId()).scope(2).status(1).version(0).build();
        projectMapper.insert(projectB);

        String mcpToken = mcpCredentials.issue(
                projectId.toString(), actor, "p3-unified-rw", McpProjectCredentials.READ_WRITE, 3600).token();

        // 校验线上 tools/list 完整包含 153 个 Phase 1-3 基线工具
        JsonNode listTools = callMcpRpc(mcpToken, "tools/list", Map.of()).path("tools");
        assertThat(listTools.size()).isGreaterThanOrEqualTo(153);

        // 基础资产/剧本/分镜
        Asset lin = Asset.builder().userId(user.getId()).projectId(projectId).type("character").name("林舟")
                .ownerType(1).ownerId(user.getId()).version(0).build();
        Asset su = Asset.builder().userId(user.getId()).projectId(projectId).type("character").name("苏念")
                .ownerType(1).ownerId(user.getId()).version(0).build();
        Asset independent = Asset.builder().userId(user.getId()).projectId(projectId).type("character").name("独立配角")
                .ownerType(1).ownerId(user.getId()).version(0).build();
        Asset foreignAsset = Asset.builder().userId(user.getId()).projectId(projectB.getId()).type("character").name("外域角色")
                .ownerType(1).ownerId(user.getId()).version(0).build();
        assetMapper.insert(lin);
        assetMapper.insert(su);
        assetMapper.insert(independent);
        assetMapper.insert(foreignAsset);

        AssetItem linItem = AssetItem.builder().assetId(lin.getId()).name("林舟定妆").itemType("variant").version(0).build();
        assetItemMapper.insert(linItem);

        Script script = Script.builder().projectId(projectId).title("协同剧本")
                .ownerType(1).ownerId(user.getId()).scope(2).version(0).build();
        scriptMapper.insert(script);
        ScriptEpisode sEp = ScriptEpisode.builder().scriptId(script.getId()).episodeNumber(1).title("第1集").version(0).build();
        scriptEpisodeMapper.insert(sEp);
        ScriptSceneItem sScene = ScriptSceneItem.builder().scriptId(script.getId()).episodeId(sEp.getId())
                .sceneNumber("1-1").sceneHeading("内景 书店 夜")
                .dialogues("[{\"type\":2,\"character_name\":\"林舟\",\"character_asset_id\":\"" + lin.getId()
                        + "\",\"content\":\"暗门背后藏着玄字七号密令\"}]")
                .version(0).build();
        scriptSceneMapper.insert(sScene);

        Storyboard sb = Storyboard.builder().projectId(projectId).title("协同分镜").version(0).build();
        storyboardMapper.insert(sb);
        StoryboardEpisode sbEp = StoryboardEpisode.builder().storyboardId(sb.getId()).scriptEpisodeId(sEp.getId())
                .episodeNumber(1).title("第1集").version(0).build();
        storyboardEpisodeMapper.insert(sbEp);
        StoryboardScene sbScene = StoryboardScene.builder().storyboardId(sb.getId()).episodeId(sbEp.getId())
                .sceneNumber("1-1").sceneHeading("内景 书店 夜").sortOrder(0).version(0).build();
        storyboardSceneMapper.insert(sbScene);

        String kf1 = ingestSampleImage(projectId, actor, new Color(45, 92, 165), "p3u-kf1.png");
        String kf2 = ingestSampleImage(projectId, actor, new Color(75, 118, 195), "p3u-kf2.png");
        String dlgWav = ingestSampleAudio(projectId, actor, 2.0, "p3u-dlg.wav");
        String vividMp4 = ingestSampleVideo(projectId, actor, "p3u-vivid.mp4", 2.0);

        StoryboardItem shot1 = StoryboardItem.builder()
                .storyboardId(sb.getId()).storyboardEpisodeId(sbEp.getId()).storyboardSceneId(sbScene.getId())
                .sortOrder(0).shotNumber("1-1").shotType("MCU").duration(BigDecimal.valueOf(3.0))
                .content("林舟转身凝视大门").dialogue("谁在外面")
                .firstFrameImageUrl(MediaReference.of(kf1)).lastFrameImageUrl(MediaReference.of(kf2))
                .videoUrl(MediaReference.of(vividMp4)).characterIds("[" + linItem.getId() + "]").version(0).build();
        StoryboardItem shot2 = StoryboardItem.builder()
                .storyboardId(sb.getId()).storyboardEpisodeId(sbEp.getId()).storyboardSceneId(sbScene.getId())
                .sortOrder(1).shotNumber("1-2").shotType("MCU").duration(BigDecimal.valueOf(3.0))
                .content("林舟内心警觉").dialogue("不能暴露密钥")
                .firstFrameImageUrl(MediaReference.of(kf2))
                .videoUrl(MediaReference.of(vividMp4)).characterIds("[" + linItem.getId() + "]").version(0).build();
        storyboardItemMapper.insert(shot1);
        storyboardItemMapper.insert(shot2);

        // ==================== 跨项目 IDOR 403 与并发租约 / LOCKED 保护 ====================
        HttpResponse<String> idorBlocked = postJson(
                "/api/projects/" + projectId + "/supervision/phase3a/narrative/epistemic-states", jwt,
                Map.of("factCode", "SEC", "factStatement", "x", "characterAssetId", foreignAsset.getId(),
                        "knowledgeMode", "KNOWS_TRUTH"));
        assertThat(idorBlocked.statusCode()).isEqualTo(403);

        HttpResponse<String> idorBatch = postJson(
                "/api/projects/" + projectId + "/supervision/phase3b/season/batches", jwt,
                Map.of("batchCode", "IDOR-BATCH", "episodeNumbers", List.of(1, 2),
                        "episodeSharedAssetIds", Map.of("1", List.of(foreignAsset.getId()))));
        assertThat(idorBatch.statusCode()).isEqualTo(403);

        // 租约拦截：其他持有者占锁时 composeKeyframeAnchorPair(syncToPromptSpec=true) 拒绝覆盖
        var acquired = SupervisionTestActor.as(user.getId(), () -> leaseService.acquire(projectId, List.of(new TargetLeaseService.LeaseTarget(TargetKinds.SHOT, shot1.getId())),
                "other-worker", "d-1", 120, "占用测试"));
        HttpResponse<String> leaseConflict = postJson(
                "/api/projects/" + projectId + "/supervision/phase3a/stage-blocking/compose-keyframes", jwt,
                Map.of("shotId", shot1.getId(), "firstKeyframeMediaId", kf1, "lastKeyframeMediaId", kf2,
                        "syncToPromptSpec", true, "holderId", "intruder"));
        assertThat(leaseConflict.statusCode()).isEqualTo(409);
        // 清理租约
        SupervisionTestActor.as(user.getId(), () -> leaseService.release(projectId, acquired.getFirst().leaseToken(), "other-worker"));

        // ==================== 闭环 E：叙事切片 + 2.5D 舞台走位 + 口型护栏 -> ContextPack -> 8维编译 -> FLF/S_HERO 路由 ====================
        bibleService.upsertCharacterVariant(projectId, new SeriesBibleService.CharacterVariantUpsertRequest(
                lin.getId(), "default", "林舟默认", 1, 1, 5, 10,
                "黑色短发深蓝风衣", null, List.of(kf1), List.of(), null, true, null), user.getId());

        narrativeService.upsertEpisodeContract(projectId, new NarrativeBeatEpistemicService.EpisodeContractUpsertRequest(
                1, sbEp.getId(), "ACTION_HOOK", 3.0, 90.0, 30.0, 15.0, "REVEAL_CUT", 2, false, List.of(), null),
                user.getId(), true);
        narrativeService.upsertBeatNode(projectId, new NarrativeBeatEpistemicService.BeatNodeUpsertRequest(
                1, sbScene.getId(), 1, "OPENING_3S_HOOK", 0.0, 3.0, 8, 88, 92,
                "林舟猛然回身警觉门外异响", List.of("SECRET_KEY"), List.of(shot1.getId()), List.of(lin.getId()), null),
                user.getId());
        narrativeService.upsertForeshadow(projectId, new NarrativeBeatEpistemicService.ForeshadowUpsertRequest(
                "FS-KEY-1", "玄字七号暗门伏笔", "埋设密令", 1, null, 3, null, null, null, "PLANTED", null),
                user.getId());
        narrativeService.upsertEpistemicState(projectId, new NarrativeBeatEpistemicService.EpistemicStateUpsertRequest(
                "SECRET_KEY", "密室口令是玄字七号", List.of("玄字七号"), lin.getId(), 3, 1, "KNOWS_TRUTH", null, null),
                user.getId());

        // 触发 persistResult=true 的知情权阻断 -> 恰好发布 1 条 NARRATIVE_EPISTEMIC_BLOCKED
        var narrativeGate = narrativeService.evaluateNarrativeGate(projectId, 1, true);
        assertThat(narrativeGate.gatePassed()).isFalse();
        assertThat(narrativeGate.leakCount()).isGreaterThanOrEqualTo(1);
        assertThat(countEvents(projectId, Phase2bEventTypes.NARRATIVE_EPISTEMIC_BLOCKED)).isEqualTo(1L);

        // 配置 2.5D 舞台走位 + 双关键帧锚点对（shot1 正打，shot2 越轴反打触发 STAGE_AXIS_CROSS_BLOCKED）
        stageBlockingService.upsertBlockingPlan(projectId, new SpatialStageBlockingService.BlockingPlanUpsertRequest(
                sbScene.getId(), shot1.getId(), 10.0, 10.0, lin.getId(), su.getId(), false,
                List.of(
                        new SpatialStageBlockingService.StageActorInput(lin.getId(), null, "林舟", 3.0, 5.0, 180.0, "STAND", null, "RIGHT", false, kf1),
                        new SpatialStageBlockingService.StageActorInput(su.getId(), null, "苏念", 7.0, 5.0, 0.0, "STAND", null, "NONE", false, kf2)),
                new SpatialStageBlockingService.CameraRigInput(5.0, 1.0, 5.0, 5.0, 55.0, "EYE_LEVEL", "TWO_SHOT"), null),
                user.getId());
        stageBlockingService.upsertBlockingPlan(projectId, new SpatialStageBlockingService.BlockingPlanUpsertRequest(
                sbScene.getId(), shot2.getId(), 10.0, 10.0, lin.getId(), su.getId(), false,
                List.of(
                        new SpatialStageBlockingService.StageActorInput(lin.getId(), null, "林舟", 3.0, 5.0, 180.0, "STAND", null, "RIGHT", false, kf1),
                        new SpatialStageBlockingService.StageActorInput(su.getId(), null, "苏念", 7.0, 5.0, 0.0, "STAND", null, "NONE", false, kf2)),
                new SpatialStageBlockingService.CameraRigInput(5.0, 9.0, 5.0, 5.0, 55.0, "EYE_LEVEL", "OTS_B_TO_A"), null),
                user.getId());
        var spatialReport = stageBlockingService.validateSceneSpatialContinuity(projectId, sbScene.getId(), 2.5, true);
        assertThat(spatialReport.axisCrossCount()).isEqualTo(1);
        assertThat(countEvents(projectId, Phase2bEventTypes.STAGE_AXIS_CROSS_BLOCKED)).isEqualTo(1L);

        var anchorPair = stageBlockingService.composeKeyframeAnchorPair(projectId,
                new SpatialStageBlockingService.ComposeKeyframePairRequest(
                        shot1.getId(), kf1, kf2, false, null, null), actor, true);
        assertThat(anchorPair.firstKeyframeMediaId()).isEqualTo(kf1);
        assertThat(anchorPair.lastKeyframeMediaId()).isEqualTo(kf2);

        // 配置 shot1 为 INNER_MONOLOGUE_OS（闭嘴微表情护栏）
        soundscapeService.routeDialoguePerformance(projectId, new PerformanceSoundscapeMasteringService.DialogueRouteRequest(
                shot1.getId(), lin.getId(), "INNER_MONOLOGUE_OS", "有人来了", "ALERT",
                Map.of(), dlgWav, vividMp4, false, null, null, null), user.getId(), true);

        // 验证 ContextPack 自动聚合 narrativeEpistemicSlice 与 stageBlockingSummary
        var ctxPack = bibleService.getContextPack(projectId, sbEp.getId(), sbScene.getId(), shot1.getId(), 4000);
        assertThat(ctxPack.narrativeEpistemicSlice()).isNotNull();
        assertThat(ctxPack.narrativeEpistemicSlice().openingHookType()).isEqualTo("ACTION_HOOK");
        assertThat(ctxPack.narrativeEpistemicSlice().peakTensionScore()).isEqualTo(92);
        assertThat(ctxPack.narrativeEpistemicSlice().activeForeshadowSummaries()).isNotEmpty();
        assertThat(ctxPack.narrativeEpistemicSlice().characters()).isNotEmpty();
        assertThat(ctxPack.narrativeEpistemicSlice().characters().getFirst().forbiddenSecretFacts()).isNotEmpty();
        assertThat(ctxPack.stageBlockingSummary()).isNotNull();
        assertThat(ctxPack.stageBlockingSummary().firstKeyframeMediaId()).isEqualTo(kf1);
        assertThat(ctxPack.stageBlockingSummary().lastKeyframeMediaId()).isEqualTo(kf2);
        assertThat(ctxPack.stageBlockingSummary().handednessGuardClause()).contains("RIGHT");

        // 验证 8 维提示词编译自动融合舞台几何 + 首尾双关键帧 + OS 闭嘴护栏
        var compiled = promptCompiler.compilePrompt(projectId, new VideoPromptCompilerService.VideoPromptCompileRequest(
                sbEp.getId(), sbScene.getId(), shot1.getId(), "H3_DEFAULT", 3.0,
                new VideoPromptCompilerService.VideoPromptSlots(
                        "林舟黑色短发深蓝风衣", "书店冷暖对比光", "MCU 中近景", "缓慢推镜",
                        "林舟站在门边", "眼神微微凝重看向右侧", "定格回头姿态", "写实电影质感"),
                List.of(), true, false, null, null, null), user.getId(), true);
        assertThat(compiled.referenceMediaIds()).contains(kf1, kf2);
        assertThat(compiled.slots().framingAndAxis()).contains("SCREEN_");
        assertThat(compiled.slots().atomicActionArc()).contains("闭嘴");
        assertThat(compiled.slots().styleAndNegativeGuards()).contains("mouth remains closed");

        // 验证 S/A/B 路由自动提级高张力节拍为 S_HERO，并优先启用 FLF + 写入 firstKeyframeMediaId/lastKeyframeMediaId
        var routePlan = routerService.classifyAndRouteShot(projectId, new ModelTierCapabilityRouterService.ClassifyAndRouteRequest(
                sbEp.getId(), shot1.getId(), null, null, 10, 40, true, 1,
                null, null, List.of(), null, 3.0, false, Map.of()));
        assertThat(routePlan.shotTier()).isEqualTo("S_HERO");
        assertThat(routePlan.selectedGenerationMode()).isEqualTo("FIRST_LAST_FRAME_FLF");
        assertThat(routePlan.referenceBindings()).containsEntry("firstKeyframeMediaId", kf1);
        assertThat(routePlan.referenceBindings()).containsEntry("lastKeyframeMediaId", kf2);

        // 触发故障降级回报 -> 恰好发布 1 条 MODEL_ROUTE_DEGRADED
        var fallbackRes = routerService.reportRouteOutcomeAndFallback(projectId,
                new ModelTierCapabilityRouterService.ReportOutcomeRequest(shot1.getId(), "TIMEOUT", "超时测试", Map.of()),
                user.getId());
        assertThat(fallbackRes.fellBack()).isTrue();
        assertThat(countEvents(projectId, Phase2bEventTypes.MODEL_ROUTE_DEGRADED)).isEqualTo(1L);

        // ==================== 闭环 F：审美校准标尺 -> VLM 预审实时纠偏 -> 分级自动驾驶自动签收 ====================
        autonomyService.upsertPolicy(projectId, new AutonomyPolicyAndScreeningService.UpsertPolicyRequest(
                "OVERNIGHT_AUTOPILOT", 50, 50, true, List.of("BIBLE_LOCK", "ANIMATIC_PRE_VIZ", "EPISODE_FINAL_CUT"),
                50, 50, true));

        // 负面禁忌红牌：shot2 命中塑料脸标签 -> VLM 扣分且附加校准告警并拦截自动签收
        autonomyService.recordTasteCalibration(projectId, new AutonomyPolicyAndScreeningService.RecordTasteRequest(
                TargetKinds.SHOT, shot2.getId(), kf2, 85, "PASS", "REJECT_FALSE_PASS",
                "CHARACTER_FACE_TEXTURE", "PLASTIC_FACE", "严禁塑料脸", -18), user.getId());
        assertThat(countEvents(projectId, Phase2bEventTypes.TASTE_CALIBRATION_UPDATED)).isEqualTo(1L);

        var negVlm = vlmCriticService.evaluate(projectId, new VlmContinuityCriticService.CriticEvaluateRequest(
                TargetKinds.SHOT, shot2.getId(), vividMp4, "2x2", 3, 60, 50, List.of(),
                true, List.of("PLASTIC_FACE"), "A_CORE", null), actor);
        assertThat(negVlm.verdict()).isEqualTo(VlmContinuityCriticService.VERDICT_SELF_HEAL);
        assertThat(negVlm.summary()).contains("审美校准告警").contains("PLASTIC_FACE");
        assertThat(negVlm.signalMetrics()).containsEntry("tasteRedCardTriggered", true);
        assertThat(negVlm.signalMetrics()).containsEntry("autonomyVerdict", "ESCALATED_TASTE_CONFLICT");
        assertThat(countEvents(projectId, Phase2bEventTypes.AUTONOMY_AUTO_APPROVED)).isEqualTo(0L);

        // 客户端不得将已路由的 S 级镜头降报为 B 级来逃避人工把关。
        var reviewed = dependencies.target(projectId, TargetKinds.SHOT, shot1.getId());
        var disguised = autonomyService.evaluateAutonomyGate(projectId,
                new AutonomyPolicyAndScreeningService.EvaluateAutonomyRequest(
                        sbEp.getId(), TargetKinds.SHOT, shot1.getId(), null, "B_TRANSITION",
                        88, true, 0, 0, List.of(), null, reviewed.targetVersion(), reviewed.dependencyDigest()), user.getId());
        assertThat(disguised.verdict()).isEqualTo(AutonomyPolicyAndScreeningService.VERDICT_HELD_S_TIER);
        assertThat(countEvents(projectId, Phase2bEventTypes.AUTONOMY_AUTO_APPROVED)).isZero();

        // 另用具备独立证据的过渡镜验证签收与事件，不沿用缺少音画复验的主戏。
        var transition = StoryboardItem.builder().storyboardId(sb.getId()).storyboardEpisodeId(sbEp.getId())
                .storyboardSceneId(sbScene.getId()).sortOrder(2).shotNumber("1-3").shotType("WS")
                .duration(BigDecimal.valueOf(2)).content("山门远景").videoUrl(MediaReference.of(vividMp4)).version(0).build();
        storyboardItemMapper.insert(transition);
        BlindLabelFixture.calibrate(labelContext, projectId, transition.getId(), vividMp4, actor);
        var eligible = dependencies.target(projectId, TargetKinds.SHOT, transition.getId());
        var posDecision = autonomyService.evaluateAutonomyGate(projectId,
                new AutonomyPolicyAndScreeningService.EvaluateAutonomyRequest(
                        sbEp.getId(), TargetKinds.SHOT, transition.getId(), null, "B_TRANSITION",
                        88, true, 0, 0, List.of(), "B级过审测试", eligible.targetVersion(), eligible.dependencyDigest()), user.getId());
        assertThat(posDecision.autoApproved()).isTrue();
        assertThat(countEvents(projectId, Phase2bEventTypes.AUTONOMY_AUTO_APPROVED)).isEqualTo(1L);

        // ==================== 闭环 G：-14 LUFS 母带直通沉浸看片室 + L3 共享资产标脏自动熔断 ====================
        var cue = soundscapeService.registerSoundscapeCue(projectId,
                new PerformanceSoundscapeMasteringService.SoundscapeCueRegisterRequest(
                        "BGM-P3U-1", "BGM", "协同测试悬疑垫乐", List.of("悬疑"), 96, 0,
                        null, "BGM_TENSE_PULSE", 4.0, null), actor);
        var mixPlan = soundscapeService.upsertEpisodeMixPlan(projectId,
                new PerformanceSoundscapeMasteringService.MixPlanUpsertRequest(
                        sbEp.getId(), null,
                        List.of(new PerformanceSoundscapeMasteringService.BgmSegment(cue.id(), 0, 4000, -8.0, 200, 300)),
                        List.of(), true, -10.0, -14.0, "COMIC_CHARACTER_BADGE", null), user.getId());
        // 旧试拍曾触发红牌，正式交付使用另行拍摄且覆盖完整时长的素材。
        String retake = ingestSampleVideo(projectId, actor, "retake.mp4", 4.0);
        for (var item : List.of(shot1, shot2)) {
            var current = storyboardItemMapper.selectById(item.getId());
            current.setVideoUrl(MediaReference.of(retake));
            storyboardItemMapper.updateById(current);
        }
        var delivery = labelContext.getBean(DeliverySnapshotService.class);
        var ticket = delivery.freeze(projectId, sbEp.getId(), null, null);
        delivery.sign(projectId, sbEp.getId(), ticket, null, actor.userId());
        Mockito.doReturn(Optional.of("有人来了"), Optional.of("不能暴露密钥")).when(speech)
                .transcribe(Mockito.any(), Mockito.anyLong(), Mockito.anyLong());
        Mockito.doReturn(new SubtitleOcrVerifier.Reading("有人来了", .99), new SubtitleOcrVerifier.Reading("不能暴露密钥", .99))
                .when(captions).read(Mockito.any(), Mockito.anyLong(), Mockito.any());
        var masterJob = RenderAwait.publish(soundscapeService, delivery,
                soundscapeService.renderMasteredEpisode(projectId,
                new PerformanceSoundscapeMasteringService.MasterRenderRequest(
                        sbEp.getId(), mixPlan.id(), 320, 180, 24, false, null, null), actor, true));
        assertThat(masterJob.masteredVideoMediaId()).isNotBlank();
        assertThat(countEvents(projectId, Phase2bEventTypes.EPISODE_MASTER_RENDERED)).isEqualTo(1L);
        EventOutboxEntity masterEvent = outboxMapper.selectOne(Wrappers.<EventOutboxEntity>lambdaQuery()
                .eq(EventOutboxEntity::getProjectId, projectId)
                .eq(EventOutboxEntity::getEventType, Phase2bEventTypes.EPISODE_MASTER_RENDERED)
                .last("LIMIT 1"));
        assertThat(masterEvent.getAggregateKind()).isEqualTo(TargetKinds.STORYBOARD_EPISODE);

        timelineService.upsertTimelineManifest(projectId, new AnimaticAndTimelineService.TimelineManifestUpsertRequest(
                sbEp.getId(), sbScene.getId(), "EP1 协同时间线", 24, 320, 180,
                List.of(
                        new AnimaticAndTimelineService.VideoClip(shot1.getId(), "1-1", sbScene.getId(),
                                vividMp4, "VIDEO", 0.0, 2.0, 1.0, null, "SCENE_HARD_CUT", null),
                        new AnimaticAndTimelineService.VideoClip(shot2.getId(), "1-2", sbScene.getId(),
                                vividMp4, "VIDEO", 0.0, 2.0, 1.0, null, "SCENE_HARD_CUT", null)),
                List.of(), List.of(), List.of(), null), user.getId());

        var workspace = autonomyService.getScreeningWorkspace(projectId, sbEp.getId(), null);
        assertThat(workspace.masteredVideoMediaId()).isEqualTo(masterJob.masteredVideoMediaId());
        assertThat(workspace.activePlaybackMediaId()).isEqualTo(masterJob.masteredVideoMediaId());
        assertThat(workspace.measuredLufs()).isNotNull();
        var shot1Row = workspace.timelineShots().stream()
                .filter(s -> shot1.getId().equals(s.shotId())).findFirst().orElseThrow();
        assertThat(shot1Row.narrativeBeatTypes()).contains("OPENING_3S_HOOK");
        assertThat(shot1Row.dialogueDeliveryMode()).isEqualTo("INNER_MONOLOGUE_OS");

        // 血缘图同步 + 启动 RUNNING 整季批次（第 1/2/3 集共享林舟资产，第 4 集仅使用独立配角）
        lineageService.syncFromProject(projectId);
        var batch = seasonDagService.createAndStartBatch(projectId,
                new SeasonBatchDagAndCircuitBreakerService.CreateBatchRequest(
                        "P3U-AUTO-TRIP", "自动熔断验收批次", List.of(1, 2, 3, 4), 3, 5000, "BALANCED_SHOWRUNNER",
                        Map.of(
                                "1", List.of(lin.getId()),
                                "2", List.of(lin.getId()),
                                "3", List.of(lin.getId()),
                                "4", List.of(independent.getId())),
                        240));
        assertThat(batch.status()).isEqualTo("RUNNING");

        // 调用 L3 ImpactLineageService.propagateDirty 标脏林舟 -> 同事务自动熔断第 1/2/3 集且第 4 集保持不受影响，零重复事件
        var propagated = postJson("/api/supervision/projects/" + projectId + "/lineage/propagate", jwt, Map.of(
                "sourceKind", TargetKinds.ASSET, "sourceId", lin.getId(), "reason", "主角服装升级标脏"));
        assertThat(propagated.statusCode()).as(propagated.body()).isEqualTo(200);
        assertThat(countEvents(projectId, Phase2bEventTypes.LINEAGE_DIRTY_PROPAGATED)).isEqualTo(1L);
        assertThat(countEvents(projectId, Phase2bEventTypes.CROSS_EPISODE_CIRCUIT_TRIPPED)).isEqualTo(1L);

        var afterAutoTrip = seasonDagService.getBatch(projectId, batch.id());
        assertThat(afterAutoTrip.status()).isEqualTo("CIRCUIT_BROKEN");
        assertThat(afterAutoTrip.circuitEvents()).hasSize(1);
        assertThat(afterAutoTrip.circuitEvents().getFirst().affectedEpisodeNumbers()).containsExactlyInAnyOrder(1, 2, 3);
        assertThat(afterAutoTrip.nodes().stream()
                .filter(n -> n.episodeNumber() == 4 && "EP_SCRIPT_STORYBOARD".equals(n.stageCode()))
                .findFirst().orElseThrow().status())
                .isEqualTo("PENDING");
        assertThat(governanceService.getSnapshot(projectId, TargetKinds.ASSET_ITEM, linItem.getId()).state())
                .isEqualTo(TargetGovernanceState.DIRTY.name());
    }

    @Test
    void verifiesReworkConcurrencyDeadlockSafetyAntiCollisionAndValidationGuards() throws Exception {
        User user = User.builder()
                .username("p3r-" + UUID.randomUUID().toString().substring(0, 8))
                .password("$2a$10$dummyhashdummyhashdummyhashdummyhashdummyhashdummyhash1")
                .nickname("Phase3返修回归导演").status(1).build();
        userMapper.insert(user);
        CanvasActor actor = new CanvasActor(user.getId(), null);
        String jwt = tokenService.createToken(user.getId(), user.getUsername(), null).getAccessToken();

        Project projectA = Project.builder()
                .name("Phase 3 返修项目A").ownerType(1).ownerId(user.getId()).scope(2).status(1).version(0).build();
        projectMapper.insert(projectA);
        Long projectId = projectA.getId();
        Project projectB = Project.builder()
                .name("Phase 3 返修项目B").ownerType(1).ownerId(user.getId()).scope(2).status(1).version(0).build();
        projectMapper.insert(projectB);

        Asset assetA = Asset.builder().userId(user.getId()).projectId(projectId).type("character").name("共享角色A")
                .ownerType(1).ownerId(user.getId()).version(0).build();
        Asset assetB = Asset.builder().userId(user.getId()).projectId(projectId).type("character").name("共享角色B")
                .ownerType(1).ownerId(user.getId()).version(0).build();
        Asset assetC = Asset.builder().userId(user.getId()).projectId(projectId).type("character").name("碰撞测试角色C")
                .ownerType(1).ownerId(user.getId()).version(0).build();
        assetMapper.insert(assetA);
        assetMapper.insert(assetB);
        assetMapper.insert(assetC);

        Storyboard sb = Storyboard.builder().projectId(projectId).title("返修分镜").version(0).build();
        storyboardMapper.insert(sb);
        StoryboardEpisode ep1 = StoryboardEpisode.builder().storyboardId(sb.getId())
                .episodeNumber(1).title("E1").version(0).build();
        storyboardEpisodeMapper.insert(ep1);
        // 插入一个独立场次并对齐某个资产 ID（确保 storyboardScene.id == assetC.id，用于跨表同号防碰撞实证）
        StoryboardScene collidingScene = null;
        for (int i = 0; i < 32; i++) {
            StoryboardScene sc = StoryboardScene.builder().storyboardId(sb.getId()).episodeId(ep1.getId())
                    .sceneNumber("R-" + i).sceneHeading("碰撞测试场次" + i).sortOrder(i).version(0).build();
            storyboardSceneMapper.insert(sc);
            if (sc.getId().equals(assetC.getId())) {
                collidingScene = sc;
                break;
            }
            if (sc.getId() > assetC.getId()) {
                assetC = Asset.builder().userId(user.getId()).projectId(projectId).type("character")
                        .name("碰撞对齐角色" + sc.getId()).ownerType(1).ownerId(user.getId()).version(0).build();
                assetMapper.insert(assetC);
                if (assetC.getId().equals(sc.getId())) {
                    collidingScene = sc;
                    break;
                }
            }
        }
        assertThat(collidingScene).isNotNull();
        assertThat(collidingScene.getId()).isEqualTo(assetC.getId());
        StoryboardScene shotScene = StoryboardScene.builder().storyboardId(sb.getId()).episodeId(ep1.getId())
                .sceneNumber("R-SHOTS").sceneHeading("普通分镜场次").sortOrder(99).version(0).build();
        storyboardSceneMapper.insert(shotScene);

        String dlgWav = ingestSampleAudio(projectId, actor, 1.5, "p3r-dlg.wav");
        List<StoryboardItem> shots = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            StoryboardItem shot = StoryboardItem.builder()
                    .storyboardId(sb.getId()).storyboardEpisodeId(ep1.getId())
                    .storyboardSceneId(shotScene.getId()).sortOrder(i).shotNumber("R-" + (i + 1))
                    .duration(BigDecimal.valueOf(3.0)).content("动作测试" + i).dialogue("台词" + i).version(0).build();
            storyboardItemMapper.insert(shot);
            shots.add(shot);
        }

        // 1) 跨表同号主键防碰撞：节点 2 仅引用 ASSET:assetC.id，标脏同号 storyboardScene 绝不误冻结
        var antiCollisionBatch = seasonDagService.createAndStartBatch(projectId,
                new SeasonBatchDagAndCircuitBreakerService.CreateBatchRequest(
                        "P3R-ANTICOLLIDE", "防碰撞批次", List.of(1, 2, 3), 3, 5000, "BALANCED_SHOWRUNNER",
                        Map.of(
                                "1", List.of(assetA.getId()),
                                "2", List.of(assetC.getId()),
                                "3", List.of(assetB.getId())),
                        200));
        lineageService.propagateDirty(projectId, TargetKinds.STORYBOARD_SCENE, collidingScene.getId(),
                "同号场次标脏", user.getId());
        var afterSceneDirty = seasonDagService.getBatch(projectId, antiCollisionBatch.id());
        assertThat(afterSceneDirty.status()).isEqualTo("RUNNING");
        assertThat(afterSceneDirty.circuitEvents()).isEmpty();
        assertThat(afterSceneDirty.nodes().stream()
                .filter(n -> n.episodeNumber() == 2 && "EP_SCRIPT_STORYBOARD".equals(n.stageCode()))
                .findFirst().orElseThrow().status())
                .isEqualTo("PENDING");

        // 2) 并发双线程：一边手动 tripCircuitBreaker(assetA)，一边 propagateDirty(assetA) -> 零死锁且幂等
        ExecutorService racePool = Executors.newFixedThreadPool(2);
        CountDownLatch raceLatch = new CountDownLatch(1);
        Future<SeasonBatchDagAndCircuitBreakerService.CircuitEventView> manualTripF = racePool.submit(() -> {
            raceLatch.await();
            return seasonDagService.tripCircuitBreaker(
                    projectId, antiCollisionBatch.id(),
                    new SeasonBatchDagAndCircuitBreakerService.TripCircuitRequest(
                            0, TargetKinds.ASSET, assetA.getId(), "并发手动熔断A", true),
                    user.getId());
        });
        Future<ImpactLineageService.ImpactReport> autoTripF = racePool.submit(() -> {
            raceLatch.await();
            return lineageService.propagateDirty(
                    projectId, TargetKinds.ASSET, assetA.getId(), "并发血缘标脏A", user.getId());
        });
        raceLatch.countDown();
        assertThat(manualTripF.get(15, TimeUnit.SECONDS)).isNotNull();
        assertThat(autoTripF.get(15, TimeUnit.SECONDS)).isNotNull();
        racePool.shutdownNow();

        var afterRace = seasonDagService.getBatch(projectId, antiCollisionBatch.id());
        assertThat(afterRace.status()).isEqualTo("CIRCUIT_BROKEN");
        assertThat(afterRace.activeCircuitBreaks()).isEqualTo(1);
        assertThat(afterRace.circuitEvents()).hasSize(1);
        assertThat(countEvents(projectId, Phase2bEventTypes.CROSS_EPISODE_CIRCUIT_TRIPPED)).isEqualTo(1L);

        // 3) 批次已处于 CIRCUIT_BROKEN（因资产 A），此时共享资产 B 标脏仍能准确冻结依赖资产 B 的第 3 集节点
        lineageService.propagateDirty(projectId, TargetKinds.ASSET, assetB.getId(), "第二个脏资产B", user.getId());
        var afterSecondDirty = seasonDagService.getBatch(projectId, antiCollisionBatch.id());
        assertThat(afterSecondDirty.status()).isEqualTo("CIRCUIT_BROKEN");
        assertThat(afterSecondDirty.activeCircuitBreaks()).isEqualTo(2);
        assertThat(afterSecondDirty.nodes().stream()
                .filter(n -> n.episodeNumber() == 3 && "EP_SCRIPT_STORYBOARD".equals(n.stageCode()))
                .findFirst().orElseThrow().status())
                .isEqualTo("FROZEN_CIRCUIT_BREAK");
        assertThat(countEvents(projectId, Phase2bEventTypes.CROSS_EPISODE_CIRCUIT_TRIPPED)).isEqualTo(2L);

        // 4) 多线程冷启动 DuplicateKeyException 韧性：并发 classifyAndRouteShot / reportRouteOutcome / registerSoundscapeCue
        StoryboardItem coldShot = shots.getFirst();
        ExecutorService coldPool = Executors.newFixedThreadPool(4);
        CountDownLatch coldLatch1 = new CountDownLatch(1);
        List<Future<?>> routeFutures = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            routeFutures.add(coldPool.submit(() -> {
                coldLatch1.await();
                return routerService.classifyAndRouteShot(projectId,
                        new ModelTierCapabilityRouterService.ClassifyAndRouteRequest(
                                ep1.getId(), coldShot.getId(), "A_CORE", null, 2, 50, true, 1,
                                null, null, List.of(), null, 3.0, false, Map.of()));
            }));
        }
        coldLatch1.countDown();
        for (Future<?> f : routeFutures) {
            assertThat(f.get(15, TimeUnit.SECONDS)).isNotNull();
        }

        // 先串行路由全部 4 个镜头到同一尚未建项目定制画像行的模型，再 4 线程并发首次 recordProfileOutcomeForProject
        for (StoryboardItem s : shots) {
            routerService.classifyAndRouteShot(projectId,
                    new ModelTierCapabilityRouterService.ClassifyAndRouteRequest(
                            ep1.getId(), s.getId(), "A_CORE", null, 2, 50, true, 1,
                            null, null, List.of(), null, 3.0, false, Map.of()));
        }
        CountDownLatch coldLatch2 = new CountDownLatch(1);
        List<Future<ModelTierCapabilityRouterService.OutcomeReportResult>> outcomeFutures = new ArrayList<>();
        for (StoryboardItem s : shots) {
            outcomeFutures.add(coldPool.submit(() -> {
                coldLatch2.await();
                return routerService.reportRouteOutcomeAndFallback(projectId,
                        new ModelTierCapabilityRouterService.ReportOutcomeRequest(
                                s.getId(), "FIRST_PASS_APPROVED", null, Map.of()),
                        user.getId());
            }));
        }
        coldLatch2.countDown();
        int maxAttempts = 0;
        for (Future<ModelTierCapabilityRouterService.OutcomeReportResult> f : outcomeFutures) {
            maxAttempts = Math.max(maxAttempts, f.get(15, TimeUnit.SECONDS).updatedProfile().attemptCount());
        }
        assertThat(maxAttempts).isEqualTo(4);

        CountDownLatch coldLatch3 = new CountDownLatch(1);
        List<Future<?>> cueFutures = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            cueFutures.add(coldPool.submit(() -> {
                coldLatch3.await();
                return soundscapeService.registerSoundscapeCue(projectId,
                        new PerformanceSoundscapeMasteringService.SoundscapeCueRegisterRequest(
                                "COLD-RACE-CUE", "BGM", "并发冷启动" + idx, List.of("紧张"), 100, 0,
                                dlgWav, null, null, null),
                        actor);
            }));
        }
        coldLatch3.countDown();
        for (Future<?> f : cueFutures) {
            assertThat(f.get(15, TimeUnit.SECONDS)).isNotNull();
        }
        coldPool.shutdownNow();

        // 5) routeDialoguePerformance 从 INNER_MONOLOGUE_OS 切为 ON_SCREEN_LIPSYNC 后 gatePassed 重置为 false
        var osTrack = soundscapeService.routeDialoguePerformance(projectId,
                new PerformanceSoundscapeMasteringService.DialogueRouteRequest(
                        coldShot.getId(), assetA.getId(), "INNER_MONOLOGUE_OS", "先闭嘴独白", "CALM",
                        Map.of(), dlgWav, null, false, null, null, null),
                user.getId(), true);
        assertThat(osTrack.gatePassed()).isTrue();
        var lipsyncTrack = soundscapeService.routeDialoguePerformance(projectId,
                new PerformanceSoundscapeMasteringService.DialogueRouteRequest(
                        coldShot.getId(), assetA.getId(), "ON_SCREEN_LIPSYNC", "切回正面口型", "ALERT",
                        Map.of(), dlgWav, null, false, null, null, null),
                user.getId(), true);
        assertThat(lipsyncTrack.gatePassed()).isFalse();
        assertThat(lipsyncTrack.lipsyncAlignmentScore()).isNull();

        // 6) submitScreeningAction(SWAP_TOURNAMENT_WINNER) 缺参返回 HTTP 400
        HttpResponse<String> badSwap = postJson(
                "/api/projects/" + projectId + "/supervision/phase3b/screening/actions", jwt,
                Map.of("actionType", "SWAP_TOURNAMENT_WINNER", "directorComment", "缺参测试"));
        assertThat(badSwap.statusCode()).isEqualTo(400);

        // 7) completeDagNode 跨项目 linkedRunId 返回 HTTP 403
        ProductionRunEntity foreignRun = ProductionRunEntity.builder()
                .projectId(projectB.getId())
                .runCode("FOREIGN-" + UUID.randomUUID().toString().substring(0, 8))
                .directorAgentId("agent-b")
                .currentStageCode("DRAFT")
                .status("RUNNING")
                .version(0)
                .createdBy(user.getId())
                .build();
        productionRunMapper.insert(foreignRun);
        Long rootNodeId = afterSecondDirty.nodes().stream()
                .filter(n -> n.episodeNumber() == 0).findFirst().orElseThrow().id();
        HttpResponse<String> idorComplete = postJson(
                "/api/projects/" + projectId + "/supervision/phase3b/season/batches/"
                        + antiCollisionBatch.id() + "/nodes/" + rootNodeId + "/complete",
                jwt,
                Map.of("status", "SUCCEEDED", "actualUnits", 0, "linkedRunId", foreignRun.getId()));
        assertThat(idorComplete.statusCode()).isEqualTo(403);
    }

    private long countEvents(Long projectId, String eventType) {
        return outboxMapper.selectCount(Wrappers.<EventOutboxEntity>lambdaQuery()
                .eq(EventOutboxEntity::getProjectId, projectId)
                .eq(EventOutboxEntity::getEventType, eventType));
    }

    private JsonNode callMcpRpc(String token, String method, Map<String, Object> params) throws Exception {
        String body = objectMapper.writeValueAsString(Map.of(
                "jsonrpc", "2.0", "id", UUID.randomUUID().toString(), "method", method, "params", params));
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/mcp"))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .header(HttpHeaders.ACCEPT, "application/json, text/event-stream")
                .header("MCP-Protocol-Version", "2025-06-18")
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).isEqualTo(200);
        return objectMapper.readTree(resp.body()).path("result");
    }

    private HttpResponse<String> postJson(String path, String jwt, Object payload) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(payload)))
                .build();
        return http.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private String ingestSampleImage(Long projectId, CanvasActor actor, Color color, String filename) throws Exception {
        BufferedImage img = new BufferedImage(320, 180, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(color);
        g.fillRect(0, 0, 320, 180);
        g.setColor(new Color(220, 180, 90));
        g.fillOval(110, 40, 100, 100);
        g.dispose();
        Path file = tempDir.resolve(filename);
        ImageIO.write(img, "png", file.toFile());
        return mediaIntakeService.result(
                file, filename, "image/png", "p3u-img-" + UUID.randomUUID(), projectId,
                ResourceCommandContext.user(actor, null)).id();
    }

    private String ingestSampleAudio(Long projectId, CanvasActor actor, double durSec, String filename) throws Exception {
        Path file = tempDir.resolve(filename);
        String ffmpeg = System.getProperty("test.ffmpeg.path", "ffmpeg");
        runProcess(List.of(ffmpeg, "-y", "-f", "lavfi",
                "-i", "sine=frequency=440:duration=" + durSec,
                "-ar", "48000", "-ac", "2", file.toAbsolutePath().toString()));
        return mediaIntakeService.result(
                file, filename, "audio/wav", "p3u-aud-" + UUID.randomUUID(), projectId,
                ResourceCommandContext.user(actor, null)).id();
    }

    private String ingestSampleVideo(Long projectId, CanvasActor actor, String filename, double durSec) throws Exception {
        Path file = tempDir.resolve(filename);
        String ffmpeg = System.getProperty("test.ffmpeg.path", "ffmpeg");
        runProcess(List.of(ffmpeg, "-y", "-f", "lavfi",
                "-i", "testsrc2=size=320x180:rate=24:duration=" + durSec,
                "-f", "lavfi", "-i", "sine=frequency=440:duration=" + durSec,
                "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p",
                file.toAbsolutePath().toString()));
        return mediaIntakeService.result(
                file, filename, "video/mp4", "p3u-vid-" + UUID.randomUUID(), projectId,
                ResourceCommandContext.user(actor, null)).id();
    }

    private void runProcess(List<String> cmd) throws Exception {
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String output = new String(p.getInputStream().readAllBytes());
        assertThat(p.waitFor(30, TimeUnit.SECONDS)).isTrue();
        assertThat(p.exitValue()).as("FFmpeg command failed: %s", output).isEqualTo(0);
    }
}

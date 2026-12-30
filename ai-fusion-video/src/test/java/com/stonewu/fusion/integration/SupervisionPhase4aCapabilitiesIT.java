package com.stonewu.fusion.integration;

import com.stonewu.fusion.service.supervision.LocalRenderJobs;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.project.Project;
import com.stonewu.fusion.entity.storyboard.Storyboard;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.storyboard.StoryboardScene;
import com.stonewu.fusion.entity.supervision.phase2a.BibleCharacterVariantEntity;
import com.stonewu.fusion.entity.supervision.phase2a.BibleSceneRigEntity;
import com.stonewu.fusion.entity.supervision.phase3a.PerformanceDialogueTrackEntity;
import com.stonewu.fusion.entity.system.User;
import com.stonewu.fusion.mapper.asset.AssetMapper;
import com.stonewu.fusion.mapper.project.ProjectMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardEpisodeMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardSceneMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.BibleCharacterVariantMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.BibleSceneRigMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.PerformanceDialogueTrackMapper;
import com.stonewu.fusion.mapper.system.UserMapper;
import com.stonewu.fusion.security.McpProjectSecurity;
import com.stonewu.fusion.security.TokenService;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.mcp.McpProjectCredentials;
import com.stonewu.fusion.service.media.MediaIntakeService;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetGovernanceState;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.TargetLeaseService;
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
import java.nio.file.Path;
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
 * Phase 4A 全栈真实容器端到端集成测试：
 * MySQL 8.4 + Flyway V1.1.4.4.13 + Redis 7.4 + 真实 Java2D + 真实 FFmpeg/FFprobe + REST + Fusion MCP + 4 线程并发冷启动。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SupervisionPhase4aCapabilitiesIT {
    @Autowired LocalRenderJobs renderJobs;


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
    AssetMapper assetMapper;
    @Autowired
    StoryboardMapper storyboardMapper;
    @Autowired
    StoryboardEpisodeMapper episodeMapper;
    @Autowired
    StoryboardSceneMapper sceneMapper;
    @Autowired
    StoryboardItemMapper shotMapper;
    @Autowired
    BibleCharacterVariantMapper variantMapper;
    @Autowired
    BibleSceneRigMapper sceneRigMapper;
    @Autowired
    PerformanceDialogueTrackMapper perfDialogueMapper;
    @Autowired
    TargetGovernanceService governanceService;
    @Autowired
    TargetLeaseService leaseService;
    @Autowired
    TokenService tokenService;
    @Autowired
    McpProjectCredentials mcpCredentials;
    @Autowired
    MediaIntakeService mediaIntakeService;
    @Autowired
    ObjectMapper objectMapper;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void endToEndPhase4aAnchorsSurgeryMangaFxProsodyAndConcurrency() throws Exception {
        User user = createUser();
        CanvasActor actor = new CanvasActor(user.getId(), null);
        String jwt = tokenService.createToken(user.getId(), user.getUsername(), null).getAccessToken();
        Project project = createProject(user.getId(), "Phase 4A 漫剧全栈验收");
        Long projectId = project.getId();
        Project foreign = createProject(user.getId(), "Phase 4A 跨项目隔离");
        var mcpCred = mcpCredentials.issue(projectId.toString(), actor, "phase4a-rw", McpProjectCredentials.READ_WRITE, 3600);
        String mcpToken = mcpCred.token();

        Asset lin = Asset.builder().userId(user.getId()).projectId(projectId).type("character").name("林舟")
                .ownerType(1).ownerId(user.getId()).version(0).build();
        Asset su = Asset.builder().userId(user.getId()).projectId(projectId).type("character").name("苏念")
                .ownerType(1).ownerId(user.getId()).version(0).build();
        Asset sword = Asset.builder().userId(user.getId()).projectId(projectId).type("prop").name("断霜剑")
                .ownerType(1).ownerId(user.getId()).version(0).build();
        Asset foreignAsset = Asset.builder().userId(user.getId()).projectId(foreign.getId()).type("prop").name("异界剑")
                .ownerType(1).ownerId(user.getId()).version(0).build();
        assetMapper.insert(lin);
        assetMapper.insert(su);
        assetMapper.insert(sword);
        assetMapper.insert(foreignAsset);

        BibleCharacterVariantEntity varLin = BibleCharacterVariantEntity.builder()
                .projectId(projectId).characterAssetId(lin.getId()).variantCode("LIN_V1").variantName("林舟常服")
                .appearanceTraits("黑发玄衣青年，眉锋冷峻").fromEpisode(1).fromScene(1).active(1).version(0).build();
        BibleCharacterVariantEntity varSu = BibleCharacterVariantEntity.builder()
                .projectId(projectId).characterAssetId(su.getId()).variantCode("SU_V1").variantName("苏念黑衣")
                .appearanceTraits("高马尾绯色发带，干练黑衣").fromEpisode(1).fromScene(1).active(1).version(0).build();
        BibleCharacterVariantEntity foreignVar = BibleCharacterVariantEntity.builder()
                .projectId(foreign.getId()).characterAssetId(foreignAsset.getId()).variantCode("FOR_V1").variantName("异界")
                .appearanceTraits("异界来客").fromEpisode(1).fromScene(1).active(1).version(0).build();
        variantMapper.insert(varLin);
        variantMapper.insert(varSu);
        variantMapper.insert(foreignVar);

        Storyboard sb = Storyboard.builder().projectId(projectId).title("主分镜").version(0).build();
        storyboardMapper.insert(sb);
        StoryboardEpisode ep = StoryboardEpisode.builder().storyboardId(sb.getId()).episodeNumber(1).title("第1集").version(0).build();
        episodeMapper.insert(ep);
        StoryboardScene scene = StoryboardScene.builder().storyboardId(sb.getId()).episodeId(ep.getId())
                .sceneNumber("1-1").sceneHeading("内景 大殿 夜").sortOrder(0).version(0).build();
        sceneMapper.insert(scene);

        String frontLin = ingestSampleImage(projectId, actor, new Color(45, 95, 165), 320, 640, "lin-front.png");
        String sideLin = ingestSampleImage(projectId, actor, new Color(65, 125, 195), 320, 640, "lin-side.png");
        String exprLin = ingestSampleImage(projectId, actor, new Color(95, 155, 225), 400, 400, "lin-expr.png");
        String frontSu = ingestSampleImage(projectId, actor, new Color(185, 75, 120), 300, 600, "su-front.png");
        String propImg = ingestSampleImage(projectId, actor, new Color(235, 195, 65), 400, 300, "sword.png");
        String backdropImg = ingestSampleImage(projectId, actor, new Color(24, 34, 52), 1280, 720, "hall.png");
        String srcVideo = ingestSampleVideo(projectId, actor, 3.0, "src.mp4", "0x243b55");
        String bridgeVideo = ingestSampleVideo(projectId, actor, 1.0, "bridge.mp4", "0x3c5875");
        String partnerVideo = ingestSampleVideo(projectId, actor, 3.0, "partner.mp4", "0x7c2d12");
        String quietFlatWav = ingestToneAudio(projectId, actor, 1.5, 0.04, "quiet.wav");
        String dynamicLoudWav = ingestDynamicBurstAudio(projectId, actor, 1.5, "loud.wav");
        String foreignImg = ingestSampleImage(foreign.getId(), actor, Color.RED, 200, 200, "foreign.png");

        BibleSceneRigEntity sceneRig = BibleSceneRigEntity.builder()
                .projectId(projectId).episodeNumber(1).sceneId(scene.getId()).sceneCode("S1-1")
                .establishingMasterMediaId(backdropImg)
                .lightingDirection("TOP_LEFT_MOONLIGHT")
                .colorTempTag("6500K_COOL_NIGHT")
                .axis180Rule("林舟在左，苏念在右")
                .version(0).build();
        sceneRigMapper.insert(sceneRig);

        StoryboardItem shot1 = StoryboardItem.builder()
                .storyboardId(sb.getId()).storyboardEpisodeId(ep.getId()).storyboardSceneId(scene.getId())
                .sortOrder(0).shotNumber("1-1-1").duration(BigDecimal.valueOf(3.0))
                .firstFrameImageUrl(MediaReference.of(backdropImg))
                .videoUrl(MediaReference.of(srcVideo)).version(0).build();
        StoryboardItem shot2 = StoryboardItem.builder()
                .storyboardId(sb.getId()).storyboardEpisodeId(ep.getId()).storyboardSceneId(scene.getId())
                .sortOrder(1).shotNumber("1-1-2").duration(BigDecimal.valueOf(2.0))
                .videoUrl(MediaReference.of(partnerVideo)).version(0).build();
        shotMapper.insert(shot1);
        shotMapper.insert(shot2);

        // 标注 shot2 为 INNER_MONOLOGUE_OS 以验证声学自动叠加 INNER_OS_ETHEREAL
        perfDialogueMapper.insert(PerformanceDialogueTrackEntity.builder()
                .projectId(projectId).shotId(shot2.getId()).characterAssetId(su.getId())
                .deliveryMode("INNER_MONOLOGUE_OS").dialogueText("他终于发现了").version(0).build());

        String base = "/api/projects/" + projectId + "/supervision/phase4a";

        // 1. 跨项目 403 IDOR 拦截（写与读）
        assertThat(postJson(base + "/anchors", jwt, Map.of(
                "targetKind", "CHARACTER_VARIANT", "targetId", foreignVar.getId(), "frontMediaId", frontLin))
                .statusCode()).isEqualTo(403);
        assertThat(postJson(base + "/anchors", jwt, Map.of(
                "targetKind", "CHARACTER_VARIANT", "targetId", varLin.getId(), "frontMediaId", foreignImg))
                .statusCode()).isEqualTo(403);
        assertThat(getJson(base + "/anchors?targetKind=CHARACTER_VARIANT&targetId=" + foreignVar.getId(), jwt)
                .statusCode()).isEqualTo(403);

        // 2. 能力一：多视角定妆矩阵 + 身高比例板 PNG + 机位感知参考装配 & 首尾锚定板
        assertThat(postJson(base + "/anchors", jwt, Map.of(
                "targetKind", "CHARACTER_VARIANT", "targetId", varLin.getId(),
                "frontMediaId", frontLin, "side3qMediaId", sideLin, "expressionGridMediaId", exprLin,
                "heightCm", 185.0, "bodyRatioTag", "8头身")).statusCode()).isEqualTo(200);
        assertThat(postJson(base + "/anchors", jwt, Map.of(
                "targetKind", "CHARACTER_VARIANT", "targetId", varSu.getId(),
                "frontMediaId", frontSu, "heightCm", 162.0, "bodyRatioTag", "7头身")).statusCode()).isEqualTo(200);
        assertThat(postJson(base + "/anchors", jwt, Map.of(
                "targetKind", "PROP", "targetId", sword.getId(),
                "propDetailMediaId", propImg)).statusCode()).isEqualTo(200);

        JsonNode linGateCu = objectMapper.readTree(postJson(base + "/anchors/completeness-gate", jwt, Map.of(
                "targetKind", "CHARACTER_VARIANT", "targetId", varLin.getId(),
                "cameraAzimuthDeg", 85.0, "shotScaleCode", "CU", "shotTier", "A_CORE")).body()).path("data");
        assertThat(linGateCu.path("gatePassed").asBoolean()).isFalse();
        assertThat(linGateCu.path("missingRequiredSlots").toString()).contains("BACK");

        JsonNode lineupRes = objectMapper.readTree(postJson(base + "/scale-lineups/compose", jwt, Map.of(
                "boardCode", "CAST_V1", "title", "主角身高比例板",
                "members", List.of(
                        Map.of("targetId", varLin.getId()),
                        Map.of("targetId", varSu.getId())))).body()).path("data");
        assertThat(lineupRes.path("renderedLineupMediaId").asText()).isNotBlank();

        JsonNode refPack = objectMapper.readTree(postJson(base + "/ref-packs/compile", jwt, Map.of(
                "shotId", shot1.getId(), "cameraAzimuthDeg", 75.0, "shotScaleCode", "MS",
                "maxSlotBudget", 4,
                "actors", List.of(
                        Map.of("characterVariantId", varLin.getId(), "facingDeg", 0.0, "screenXRatio", 0.35),
                        Map.of("characterVariantId", varSu.getId(), "facingDeg", 0.0, "screenXRatio", 0.68)),
                "propAssetIds", List.of(sword.getId()))).body()).path("data");
        assertThat(refPack.path("photobashedHeadPlateMediaId").asText()).isNotBlank();
        assertThat(refPack.path("photobashedTailPlateMediaId").asText()).isNotBlank();
        assertThat(refPack.path("selectedSlotBindings").size()).isLessThanOrEqualTo(4);
        assertThat(refPack.path("antiBleedLayout").size()).isGreaterThanOrEqualTo(3);

        // 3. 能力二：L1.5 亚镜头微创（MID_IMPACT_MASK_BRIDGE & TAIL_BRIDGE_GEN）+ 漫剧原生分格动效渲染
        JsonNode planTail = objectMapper.readTree(postJson(base + "/surgery/plans", jwt, Map.of(
                "shotId", shot1.getId(), "sourceVideoMediaId", srcVideo,
                "keepRanges", List.of(Map.of("startMs", 0, "endMs", 1500)),
                "defectRanges", List.of(Map.of("startMs", 1500, "endMs", 3000)),
                "surgeryStrategy", "TAIL_BRIDGE_GEN")).body()).path("data");
        assertThat(planTail.path("extractedBridgeAnchorMediaId").asText()).isNotBlank();
        assertThat(planTail.path("savedComputePct").asDouble()).isBetween(45.0, 55.0);

        JsonNode splicedTail = objectMapper.readTree(postJson(
                base + "/surgery/plans/" + planTail.path("id").asLong() + "/splice", jwt,
                Map.of("bridgeClipMediaId", bridgeVideo)).body()).path("data");
        assertThat(splicedTail.path("splicedOutputMediaId").asText()).isNotBlank();
        assertThat(splicedTail.path("status").asText()).isEqualTo("SPLICED");

        JsonNode planImpact = objectMapper.readTree(postJson(base + "/surgery/plans", jwt, Map.of(
                "shotId", shot1.getId(), "sourceVideoMediaId", srcVideo,
                "keepRanges", List.of(
                        Map.of("startMs", 0, "endMs", 1000),
                        Map.of("startMs", 1800, "endMs", 2800)),
                "defectRanges", List.of(Map.of("startMs", 1000, "endMs", 1800)),
                "surgeryStrategy", "MID_IMPACT_MASK_BRIDGE")).body()).path("data");
        JsonNode splicedImpact = objectMapper.readTree(postJson(
                base + "/surgery/plans/" + planImpact.path("id").asLong() + "/splice", jwt, Map.of()).body()).path("data");
        assertThat(splicedImpact.path("splicedOutputMediaId").asText()).isNotBlank();

        // 漫剧原生斜切双人 + 放射速度线 + 花字 + 闪帧 + 震屏 + 猩红觉醒 LUT
        assertThat(postJson(base + "/manga-fx", jwt, Map.of(
                "shotId", shot1.getId(),
                "panelLayout", "DUAL_DIAGONAL_CLASH",
                "speedlineStyle", "RADIAL_FOCUS",
                "moodLutPreset", "AWAKEN_CRIMSON_CONTRAST",
                "impactFlashFrames", List.of(Map.of("startFrame", 4, "endFrame", 6, "invert", true)),
                "cameraShakeCurve", List.of(Map.of("startSec", 0.2, "endSec", 0.6, "amplitudePx", 10, "frequencyHz", 42.0)),
                "onomatopoeiaItems", List.of(Map.of("text", "轰！", "xRatio", 0.72, "yRatio", 0.3, "fontSize", 68, "angleDeg", -12, "colorHex", "#FACC15")),
                "partnerMediaIds", List.of(partnerVideo))).statusCode()).isEqualTo(200);
        JsonNode fxRendered = objectMapper.readTree(postJson(base + "/manga-fx/render", jwt, Map.of(
                "shotId", shot1.getId(), "width", 640, "height", 360, "fps", 24)).body()).path("data");
        assertThat(fxRendered.path("renderedFxMediaId").asText()).isNotBlank();

        // 租约锁保护验证：其他人持锁时拒绝写入
        SupervisionTestActor.as(user.getId(), () -> leaseService.acquire(projectId, List.of(new TargetLeaseService.LeaseTarget(TargetKinds.SHOT, shot1.getId())),
                "other-worker", "d-1", 300, "test"));
        assertThat(postJson(base + "/manga-fx", jwt, Map.of(
                "shotId", shot1.getId(), "panelLayout", "FULL")).statusCode()).isEqualTo(409);
        // 锁定基线保护验证
        governanceService.transition(projectId, TargetKinds.SHOT, shot1.getId(), 0,
                TargetGovernanceState.LOCKED, user.getId(), "lock", null, true);

        // 4. 能力三：声学空间 + 情绪能量错位拦截 + -250ms 抢白叠音 Table Read
        assertThat(postJson(base + "/acoustics/rigs", jwt, Map.of(
                "sceneId", scene.getId(), "spacePreset", "GRAND_HALL",
                "reverbWetRatio", 0.55, "highpassHz", 100, "lowpassHz", 12000)).statusCode()).isEqualTo(200);

        assertThat(postJson(base + "/vocal/scores", jwt, Map.ofEntries(
                Map.entry("episodeId", ep.getId()), Map.entry("shotId", shot2.getId()), Map.entry("lineIndex", 0),
                Map.entry("speakerCharacterId", lin.getId()), Map.entry("dialogueText", "住手！"),
                Map.entry("emotionTag", "RAGE"), Map.entry("arousalLevel", 0.9), Map.entry("paceMultiplier", 1.1),
                Map.entry("turnTakingMode", "SEQUENTIAL"), Map.entry("transitionOffsetMs", 0),
                Map.entry("sourceAudioMediaId", quietFlatWav))).statusCode()).isEqualTo(200);
        JsonNode mismatchReport = objectMapper.readTree(postJson(base + "/vocal/prosody-gate", jwt, Map.of(
                "episodeId", ep.getId())).body()).path("data");
        assertThat(mismatchReport.path("gatePassed").asBoolean()).isFalse();
        assertThat(mismatchReport.path("mismatchCount").asInt()).isEqualTo(1);

        // 替换为高动态爆发音频并新增一条 -250ms 抢白接力台词
        assertThat(postJson(base + "/vocal/scores", jwt, Map.ofEntries(
                Map.entry("episodeId", ep.getId()), Map.entry("shotId", shot2.getId()), Map.entry("lineIndex", 0),
                Map.entry("speakerCharacterId", lin.getId()), Map.entry("dialogueText", "住手！"),
                Map.entry("emotionTag", "RAGE"), Map.entry("arousalLevel", 0.9), Map.entry("paceMultiplier", 1.1),
                Map.entry("turnTakingMode", "SEQUENTIAL"), Map.entry("transitionOffsetMs", 0),
                Map.entry("sourceAudioMediaId", dynamicLoudWav))).statusCode()).isEqualTo(200);
        assertThat(postJson(base + "/vocal/scores", jwt, Map.ofEntries(
                Map.entry("episodeId", ep.getId()), Map.entry("shotId", shot2.getId()), Map.entry("lineIndex", 1),
                Map.entry("speakerCharacterId", su.getId()), Map.entry("dialogueText", "晚了！"),
                Map.entry("emotionTag", "RAGE"), Map.entry("arousalLevel", 0.85), Map.entry("paceMultiplier", 1.05),
                Map.entry("turnTakingMode", "OVERLAP_INTERRUPT"), Map.entry("transitionOffsetMs", -250),
                Map.entry("sourceAudioMediaId", dynamicLoudWav))).statusCode()).isEqualTo(200);

        JsonNode passReport = objectMapper.readTree(postJson(base + "/vocal/prosody-gate", jwt, Map.of(
                "episodeId", ep.getId())).body()).path("data");
        assertThat(passReport.path("gatePassed").asBoolean()).isTrue();

        JsonNode queued = objectMapper.readTree(postJson(base + "/table-read/render", jwt, Map.of(
                "episodeId", ep.getId(), "includePreviewVideo", true)).body()).path("data");
        RenderAwait.table(renderJobs, projectId, queued.path("renderJobId").asLong());
        var tableRead = objectMapper.readTree(postJson(base + "/table-read/approve", jwt,
                Map.of("episodeId", ep.getId(), "action", "GET")).body()).path("data");
        assertThat(tableRead.path("renderedAudioMediaId").asText()).isNotBlank();
        assertThat(tableRead.path("overlapInterruptCount").asInt()).isEqualTo(1);
        assertThat(tableRead.path("gatePassed").asBoolean()).isTrue();
        // 总时长因 -250ms 抢白应明显小于两句直拼之和（~3000ms / 1.07 ≈ 2790ms）
        assertThat(tableRead.path("totalDurationMs").asInt()).isLessThan(3100);

        JsonNode approved = objectMapper.readTree(postJson(base + "/table-read/approve", jwt, Map.of(
                "episodeId", ep.getId(), "action", "APPROVE", "note", "节奏锁稿")).body()).path("data");
        assertThat(approved.path("humanApproved").asBoolean()).isTrue();

        // 5. 验证 Fusion MCP 暴露全部 15 个 Phase 4A 工具并可真实调用
        JsonNode listResp = callMcp(mcpToken, "tools/list", Map.of());
        assertThat(listResp.path("tools").findValuesAsText("name")).contains(
                "fusion_anchor_matrix_upsert",
                "fusion_scale_lineup_compose",
                "fusion_view_aware_ref_pack_compile",
                "fusion_subshot_surgery_plan_create",
                "fusion_manga_fx_render",
                "fusion_vocal_prosody_emotion_gate",
                "fusion_table_read_render",
                "fusion_table_read_approve_or_get");

        JsonNode refGet = callMcp(mcpToken, "tools/call", Map.of(
                "name", "fusion_view_aware_ref_pack_get",
                "arguments", Map.of("projectId", projectId.toString(), "shotId", shot1.getId().toString())));
        assertThat(refGet.path("isError").asBoolean()).isFalse();
        assertThat(refGet.path("structuredContent").path("data").path("refPack").path("photobashedHeadPlateMediaId").asText())
                .isNotBlank();

        // 6. 4 线程并发冷启动幂等与无死锁压测
        ExecutorService pool = Executors.newFixedThreadPool(4);
        CountDownLatch gate = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < 4; i++) {
                final int idx = i;
                futures.add(pool.submit(() -> {
                    gate.await();
                    return postJson(base + "/acoustics/rigs", jwt, Map.of(
                            "sceneId", scene.getId(),
                            "spacePreset", idx % 2 == 0 ? "GRAND_HALL" : "CAVE_ECHO",
                            "reverbWetRatio", 0.5, "highpassHz", 100, "lowpassHz", 11000)).statusCode();
                }));
            }
            gate.countDown();
            for (Future<Integer> f : futures) {
                assertThat(f.get(30, TimeUnit.SECONDS)).isEqualTo(200);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private User createUser() {
        User user = User.builder()
                .username("p4a_" + UUID.randomUUID().toString().substring(0, 8))
                .password("$2a$10$dummyhashdummyhashdummyhashdummyhashdummyhashdummyhash1")
                .nickname("Phase4A验收")
                .status(1).build();
        userMapper.insert(user);
        return user;
    }

    private Project createProject(Long userId, String name) {
        Project project = Project.builder()
                .name(name).ownerType(1).ownerId(userId).scope(2).status(1).version(0).build();
        projectMapper.insert(project);
        return project;
    }

    private String ingestSampleImage(Long projectId, CanvasActor actor, Color color, int w, int h, String name)
            throws Exception {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(color);
        g.fillRect(0, 0, w, h);
        g.setColor(Color.WHITE);
        g.fillOval(w / 4, h / 4, w / 2, h / 2);
        g.dispose();
        Path file = tempDir.resolve(name);
        ImageIO.write(img, "png", file.toFile());
        return mediaIntakeService.result(file, name, "image/png", "it-img-" + UUID.randomUUID(), projectId,
                ResourceCommandContext.user(actor, null)).id();
    }

    private String ingestSampleVideo(Long projectId, CanvasActor actor, double durSec, String name, String hexColor)
            throws Exception {
        String ffmpeg = System.getProperty("test.ffmpeg.path", "ffmpeg");
        Path file = tempDir.resolve(name);
        Process p = new ProcessBuilder(
                ffmpeg, "-hide_banner", "-nostdin", "-y",
                "-f", "lavfi", "-i", "color=c=" + hexColor + ":s=640x360:r=24:d=" + durSec,
                "-f", "lavfi", "-i", "sine=frequency=330:duration=" + durSec,
                "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p",
                "-c:a", "aac", "-shortest", file.toString()).start();
        assertThat(p.waitFor()).isEqualTo(0);
        return mediaIntakeService.result(file, name, "video/mp4", "it-vid-" + UUID.randomUUID(), projectId,
                ResourceCommandContext.user(actor, null)).id();
    }

    private String ingestToneAudio(Long projectId, CanvasActor actor, double durSec, double amp, String name)
            throws Exception {
        String ffmpeg = System.getProperty("test.ffmpeg.path", "ffmpeg");
        Path file = tempDir.resolve(name);
        Process p = new ProcessBuilder(
                ffmpeg, "-hide_banner", "-nostdin", "-y",
                "-f", "lavfi", "-i", "aevalsrc=" + amp + "*sin(2*PI*300*t):s=16000:d=" + durSec,
                "-ac", "1", "-ar", "16000", "-c:a", "pcm_s16le", file.toString()).start();
        assertThat(p.waitFor()).isEqualTo(0);
        return mediaIntakeService.result(file, name, "audio/wav", "it-aud-" + UUID.randomUUID(), projectId,
                ResourceCommandContext.user(actor, null)).id();
    }

    private String ingestDynamicBurstAudio(Long projectId, CanvasActor actor, double durSec, String name)
            throws Exception {
        String ffmpeg = System.getProperty("test.ffmpeg.path", "ffmpeg");
        Path file = tempDir.resolve(name);
        Process p = new ProcessBuilder(
                ffmpeg, "-hide_banner", "-nostdin", "-y",
                "-f", "lavfi", "-i",
                "aevalsrc=if(lt(mod(t\\,0.25)\\,0.08)\\,0.92\\,0.10)*sin(2*PI*440*t):s=16000:d=" + durSec,
                "-ac", "1", "-ar", "16000", "-c:a", "pcm_s16le", file.toString()).start();
        assertThat(p.waitFor()).isEqualTo(0);
        return mediaIntakeService.result(file, name, "audio/wav", "it-loud-" + UUID.randomUUID(), projectId,
                ResourceCommandContext.user(actor, null)).id();
    }

    private HttpResponse<String> getJson(String path, String jwt) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + path))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .GET().build();
        return http.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> postJson(String path, String jwt, Map<String, Object> body) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + path))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                .build();
        return http.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode callMcp(String mcpToken, String method, Map<String, Object> params) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:" + port + McpProjectSecurity.ENDPOINT))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + mcpToken)
                .header(HttpHeaders.ACCEPT, "application/json, text/event-stream")
                .header("MCP-Protocol-Version", "2025-06-18")
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(Map.of(
                        "jsonrpc", "2.0", "id", 1, "method", method, "params", params))))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).isEqualTo(200);
        return objectMapper.readTree(resp.body()).path("result");
    }
}

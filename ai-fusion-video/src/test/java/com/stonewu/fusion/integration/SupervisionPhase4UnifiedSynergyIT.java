package com.stonewu.fusion.integration;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.project.Project;
import com.stonewu.fusion.entity.storyboard.Storyboard;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.storyboard.StoryboardScene;
import com.stonewu.fusion.entity.supervision.phase2a.BibleCharacterVariantEntity;
import com.stonewu.fusion.entity.supervision.phase2a.TimelineManifestEntity;
import com.stonewu.fusion.entity.supervision.phase2b.EventOutboxEntity;
import com.stonewu.fusion.entity.supervision.phase2b.ShotRecipeEntity;
import com.stonewu.fusion.entity.supervision.phase4a.MangaFxLayerSpecEntity;
import com.stonewu.fusion.entity.supervision.phase4a.SceneAcousticRigEntity;
import com.stonewu.fusion.entity.supervision.phase4a.SubShotSurgeryPlanEntity;
import com.stonewu.fusion.entity.system.User;
import com.stonewu.fusion.mapper.asset.AssetMapper;
import com.stonewu.fusion.mapper.project.ProjectMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardEpisodeMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardSceneMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.BibleCharacterVariantMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.TimelineManifestMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.EventOutboxMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.ShotRecipeMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.MangaFxLayerSpecMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.SceneAcousticRigMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.SubShotSurgeryPlanMapper;
import com.stonewu.fusion.mapper.system.UserMapper;
import com.stonewu.fusion.security.TokenService;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.mcp.McpProjectCredentials;
import com.stonewu.fusion.service.media.MediaIntakeService;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.service.supervision.DecisionInboxService;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetGovernanceState;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
import com.stonewu.fusion.service.supervision.phase4a.SubShotSurgeryAndMangaFxService;
import com.stonewu.fusion.service.supervision.phase4a.VocalProsodyAndAcousticService;
import com.stonewu.fusion.service.supervision.phase4b.AgentWorkbenchAndWorldContinuityService;
import com.stonewu.fusion.service.supervision.phase4b.ReleasePackagerAndRetentionFlywheelService;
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
import java.time.LocalDateTime;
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
 * 第四轮阶段二统一协同全栈真实容器 IT：
 * MySQL 8.4.6（Flyway V1.1.4.4.8..14 共 70 张监督表）+ Redis 7.4.5 + 真实 FFmpeg/FFprobe + Java2D
 * 端到端验证四大闭环 I/J/K/L、184 个 MCP 工具线上暴露、跨项目 IDOR 403 与 4 线程并发无死锁。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SupervisionPhase4UnifiedSynergyIT {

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
    ObjectMapper mapper;
    @Autowired
    UserMapper userMapper;
    @Autowired
    ProjectMapper projectMapper;
    @Autowired
    AssetMapper assetMapper;
    @Autowired
    StoryboardMapper storyboardMapper;
    @Autowired
    StoryboardEpisodeMapper storyboardEpisodeMapper;
    @Autowired
    StoryboardSceneMapper storyboardSceneMapper;
    @Autowired
    StoryboardItemMapper storyboardItemMapper;
    @Autowired
    BibleCharacterVariantMapper variantMapper;
    @Autowired
    TimelineManifestMapper timelineManifestMapper;
    @Autowired
    ShotRecipeMapper shotRecipeMapper;
    @Autowired
    EventOutboxMapper eventOutboxMapper;
    @Autowired
    SubShotSurgeryPlanMapper surgeryPlanMapper;
    @Autowired
    MangaFxLayerSpecMapper mangaFxMapper;
    @Autowired
    SceneAcousticRigMapper acousticRigMapper;
    @Autowired
    TokenService tokenService;
    @Autowired
    McpProjectCredentials mcpCredentials;
    @Autowired
    MediaIntakeService mediaIntakeService;
    @Autowired
    Phase2aManagedMediaHelper mediaHelper;
    @Autowired
    TargetGovernanceService governanceService;
    @Autowired
    DecisionInboxService decisionInboxService;
    @Autowired
    AnimaticAndTimelineService animaticAndTimelineService;
    @Autowired
    SubShotSurgeryAndMangaFxService surgeryFxService;
    @Autowired
    VocalProsodyAndAcousticService vocalAcousticService;
    @Autowired
    AgentWorkbenchAndWorldContinuityService workbenchService;
    @Autowired
    ReleasePackagerAndRetentionFlywheelService releaseService;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void verifiesLoopsIJKLIdempotencyIdorAndConcurrencyAcrossPhase4aAnd4b() throws Exception {
        User user = User.builder()
                .username("p4u_" + UUID.randomUUID().toString().substring(0, 8))
                .password("$2a$10$dummyhashdummyhashdummyhashdummyhashdummyhashdummyhash1")
                .nickname("P4UnifiedDirector").status(1).build();
        userMapper.insert(user);
        String jwt = tokenService.createToken(user.getId(), user.getUsername(), null).getAccessToken();
        CanvasActor actor = new CanvasActor(user.getId(), null);

        Project project = Project.builder().name("P4协同主项目").ownerType(1).ownerId(user.getId())
                .scope(2).status(1).version(0).build();
        projectMapper.insert(project);
        Long projectId = project.getId();

        Project foreignProject = Project.builder().name("P4跨项目隔离").ownerType(1).ownerId(user.getId())
                .scope(2).status(1).version(0).build();
        projectMapper.insert(foreignProject);
        Long foreignProjectId = foreignProject.getId();

        // 基础资产、变体与道具
        Asset hero = Asset.builder().userId(user.getId()).projectId(projectId).type("character").name("林风")
                .ownerType(1).ownerId(user.getId()).version(0).build();
        assetMapper.insert(hero);
        Asset sword = Asset.builder().userId(user.getId()).projectId(projectId).type("prop").name("断霜剑")
                .ownerType(1).ownerId(user.getId()).version(0).build();
        assetMapper.insert(sword);
        Asset foreignHero = Asset.builder().userId(user.getId()).projectId(foreignProjectId).type("character").name("外部角色")
                .ownerType(1).ownerId(user.getId()).version(0).build();
        assetMapper.insert(foreignHero);

        BibleCharacterVariantEntity varLin = BibleCharacterVariantEntity.builder()
                .projectId(projectId).characterAssetId(hero.getId()).variantCode("BATTLE_V2")
                .variantName("林风战损版").fromEpisode(1).fromScene(1).toEpisode(10).toScene(99)
                .appearanceTraits("玄色破损披风").referenceMediaIdsJson("[]").propAssetIdsJson("[]")
                .version(0).active(1).createdBy(user.getId())
                .createTime(LocalDateTime.now()).updateTime(LocalDateTime.now()).build();
        variantMapper.insert(varLin);

        BibleCharacterVariantEntity foreignVar = BibleCharacterVariantEntity.builder()
                .projectId(foreignProjectId).characterAssetId(foreignHero.getId()).variantCode("FOREIGN_V1")
                .variantName("外部变体").fromEpisode(1).fromScene(1).toEpisode(10).toScene(99)
                .appearanceTraits("蓝衣").referenceMediaIdsJson("[]").propAssetIdsJson("[]")
                .version(0).active(1).createdBy(user.getId())
                .createTime(LocalDateTime.now()).updateTime(LocalDateTime.now()).build();
        variantMapper.insert(foreignVar);

        // 分镜结构
        Storyboard board = Storyboard.builder().projectId(projectId).title("主分镜")
                .ownerType(1).ownerId(user.getId()).version(0).build();
        storyboardMapper.insert(board);
        StoryboardEpisode ep1 = StoryboardEpisode.builder().storyboardId(board.getId()).episodeNumber(1)
                .title("第1集").version(0).build();
        storyboardEpisodeMapper.insert(ep1);
        StoryboardScene scene1 = StoryboardScene.builder().storyboardId(board.getId())
                .episodeId(ep1.getId()).sceneNumber("S01").sceneHeading("雨夜天台")
                .sortOrder(1).version(0).build();
        storyboardSceneMapper.insert(scene1);

        Storyboard foreignBoard = Storyboard.builder().projectId(foreignProjectId).title("外部分镜")
                .ownerType(1).ownerId(user.getId()).version(0).build();
        storyboardMapper.insert(foreignBoard);
        StoryboardEpisode foreignEp = StoryboardEpisode.builder().storyboardId(foreignBoard.getId()).episodeNumber(1)
                .title("外部第1集").version(0).build();
        storyboardEpisodeMapper.insert(foreignEp);
        StoryboardScene foreignScene = StoryboardScene.builder().storyboardId(foreignBoard.getId())
                .episodeId(foreignEp.getId()).sceneNumber("FS01").sceneHeading("外部场景")
                .sortOrder(1).version(0).build();
        storyboardSceneMapper.insert(foreignScene);
        StoryboardItem foreignShot = StoryboardItem.builder().storyboardId(foreignBoard.getId())
                .storyboardEpisodeId(foreignEp.getId()).storyboardSceneId(foreignScene.getId())
                .shotNumber("FS1-1").content("外部镜头").duration(BigDecimal.valueOf(3.0))
                .sortOrder(1).version(0).build();
        storyboardItemMapper.insert(foreignShot);

        // 真实 Java2D PNG / FFmpeg MP4 / 动态音频素材
        Path frontPng = tempDir.resolve("front.png");
        Path propPng = tempDir.resolve("prop.png");
        writePng(frontPng, 240, 360, new Color(56, 189, 248));
        writePng(propPng, 240, 240, new Color(250, 204, 21));
        String frontMediaId = intake(frontPng, "front.png", "image/png", "p4u-front", projectId, actor);
        String propMediaId = intake(propPng, "prop.png", "image/png", "p4u-prop", projectId, actor);

        Path srcMp4 = tempDir.resolve("src.mp4");
        Path bridgeMp4 = tempDir.resolve("bridge.mp4");
        mediaHelper.runFfmpeg(List.of(
                "-f", "lavfi", "-i", "color=c=0x1e293b:s=640x360:r=24:d=3.0",
                "-f", "lavfi", "-i", "sine=frequency=440:duration=3.0",
                "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest",
                srcMp4.toAbsolutePath().toString()), 60);
        mediaHelper.runFfmpeg(List.of(
                "-f", "lavfi", "-i", "color=c=0x334155:s=640x360:r=24:d=1.2",
                "-f", "lavfi", "-i", "sine=frequency=520:duration=1.2",
                "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest",
                bridgeMp4.toAbsolutePath().toString()), 60);
        String srcVideoId = intake(srcMp4, "src.mp4", "video/mp4", "p4u-src", projectId, actor);
        String bridgeVideoId = intake(bridgeMp4, "bridge.mp4", "video/mp4", "p4u-bridge", projectId, actor);

        Path loudWav = tempDir.resolve("loud.wav");
        mediaHelper.runFfmpeg(List.of(
                "-f", "lavfi",
                "-i", "aevalsrc='0.75*sin(2*PI*300*t)*(0.5+0.5*sin(2*PI*4*t))':s=48000:d=1.5",
                "-c:a", "pcm_s16le", loudWav.toAbsolutePath().toString()), 45);
        String loudAudioId = intake(loudWav, "loud.wav", "audio/wav", "p4u-loud", projectId, actor);

        StoryboardItem shot1 = StoryboardItem.builder().storyboardId(board.getId())
                .storyboardEpisodeId(ep1.getId()).storyboardSceneId(scene1.getId())
                .shotNumber("S1-1").shotType("MS").content("林风拔出断霜剑迎敌")
                .duration(BigDecimal.valueOf(3.0)).videoUrl(MediaReference.of(srcVideoId))
                .sortOrder(1).version(0).build();
        storyboardItemMapper.insert(shot1);
        StoryboardItem shot2 = StoryboardItem.builder().storyboardId(board.getId())
                .storyboardEpisodeId(ep1.getId()).storyboardSceneId(scene1.getId())
                .shotNumber("S1-2").shotType("CU").content("林风眼神觉醒特写")
                .duration(BigDecimal.valueOf(4.5)).videoUrl(MediaReference.of(srcVideoId))
                .sortOrder(2).version(0).build();
        storyboardItemMapper.insert(shot2);

        // 0. 线上 Fusion MCP tools/list 精确返回 184 个工具
        String mcpToken = mcpCredentials.issue(
                projectId.toString(), actor, "p4u-rw", McpProjectCredentials.READ_WRITE, 3600).token();
        JsonNode listedTools = callMcpRpc(mcpToken, "tools/list", Map.of()).path("tools");
        assertThat(listedTools.size()).isEqualTo(184);

        // ==================== 闭环 L 先行产出留存策略建议供闭环 I 检验回流 ====================
        ShotRecipeEntity recipe = ShotRecipeEntity.builder()
                .projectId(projectId).scope("PROJECT").title("雨夜拔剑开场配方")
                .genreStyleTag("漫剧").sceneCategory("动作").framingScale("中景").cameraMotion("慢推")
                .promptSlotSkeletonJson("{}").refBindingPatternJson("[]").negativeGuardTermsJson("[]")
                .modelParamsJson("{}").reuseCount(1).approvedCount(1).rejectedCount(0)
                .winRateScore(BigDecimal.valueOf(0.5000)).active(1).createdBy(user.getId())
                .createTime(LocalDateTime.now()).updateTime(LocalDateTime.now()).build();
        shotRecipeMapper.insert(recipe);

        JsonNode curve = restPost(jwt, "/api/projects/" + projectId + "/supervision/phase4b/retention/telemetry",
                Map.of("episodeId", ep1.getId(), "platformProfile", "DOUYIN_9X16",
                        "sampleViews", 80000, "hook3sRetentionRate", 0.82, "completionRate", 0.48,
                        "paywallConversionRate", 0.11,
                        "timecodeBuckets", List.of(
                                Map.of("startMs", 0, "endMs", 3000, "retentionPct", 82),
                                Map.of("startMs", 3000, "endMs", 7500, "retentionPct", 62))));
        long telemetryId = curve.path("data").path("id").asLong();

        // 重复调用归因（writeBack=true -> true -> false -> true），验证严格净差值幂等绝不双倍叠加
        restPost(jwt, "/api/projects/" + projectId + "/supervision/phase4b/retention/analyze",
                Map.of("telemetryId", telemetryId,
                        "shotRecipeBindings", Map.of(String.valueOf(shot1.getId()), recipe.getId()),
                        "writeBackRecipeWeights", true));
        ShotRecipeEntity afterFirst = shotRecipeMapper.selectById(recipe.getId());
        assertThat(afterFirst.getWinRateScore()).isEqualByComparingTo("0.5800");
        assertThat(afterFirst.getApprovedCount()).isEqualTo(2);

        restPost(jwt, "/api/projects/" + projectId + "/supervision/phase4b/retention/analyze",
                Map.of("telemetryId", telemetryId,
                        "shotRecipeBindings", Map.of(String.valueOf(shot1.getId()), recipe.getId()),
                        "writeBackRecipeWeights", true));
        ShotRecipeEntity afterSecond = shotRecipeMapper.selectById(recipe.getId());
        assertThat(afterSecond.getWinRateScore()).isEqualByComparingTo("0.5800");
        assertThat(afterSecond.getApprovedCount()).isEqualTo(2);

        // writeBack=false 预演不破坏已应用的权重基线，随后再次 writeBack=true 仍严格幂等
        restPost(jwt, "/api/projects/" + projectId + "/supervision/phase4b/retention/analyze",
                Map.of("telemetryId", telemetryId,
                        "shotRecipeBindings", Map.of(String.valueOf(shot1.getId()), recipe.getId()),
                        "writeBackRecipeWeights", false));
        restPost(jwt, "/api/projects/" + projectId + "/supervision/phase4b/retention/analyze",
                Map.of("telemetryId", telemetryId,
                        "shotRecipeBindings", Map.of(String.valueOf(shot1.getId()), recipe.getId()),
                        "writeBackRecipeWeights", true));
        ShotRecipeEntity afterFourth = shotRecipeMapper.selectById(recipe.getId());
        assertThat(afterFourth.getWinRateScore()).isEqualByComparingTo("0.5800");
        assertThat(afterFourth.getApprovedCount()).isEqualTo(2);

        // ==================== 闭环 I：世界状态 + 定妆锚点 -> 机位参考包 -> Table Read -> 工作台自动聚合 ====================
        restPost(jwt, "/api/projects/" + projectId + "/supervision/phase4a/anchors",
                Map.of("targetKind", "CHARACTER_VARIANT", "targetId", varLin.getId(),
                        "frontMediaId", frontMediaId, "side3qMediaId", frontMediaId,
                        "heightCm", 183.0, "bodyRatioTag", "8_HEAD"));
        restPost(jwt, "/api/projects/" + projectId + "/supervision/phase4a/anchors",
                Map.of("targetKind", "PROP", "targetId", sword.getId(),
                        "propDetailMediaId", propMediaId));

        // 写入第 1 集 World-State ENTRY（指定变体与道具）
        restPost(jwt, "/api/projects/" + projectId + "/supervision/phase4b/world-state/delta",
                Map.of("episodeNo", 1, "entityKey", "ASSET:" + hero.getId(),
                        "entryLocationSceneCode", "S01",
                        "entryActiveVariantId", varLin.getId(),
                        "entryProps", List.of("断霜剑")));

        // 不显式传 actors 与 propAssetIds，自动从 World-State 纳入 activeVariantId 与 propInventory
        JsonNode refPack = restPost(jwt, "/api/projects/" + projectId + "/supervision/phase4a/ref-packs/compile",
                Map.of("shotId", shot1.getId(), "cameraAzimuthDeg", 0.0, "shotScaleCode", "MS",
                        "maxSlotBudget", 4));
        assertThat(refPack.path("data").path("selectedSlotBindings").size()).isGreaterThanOrEqualTo(2);
        assertThat(refPack.path("data").path("diagnosisText").asText()).contains("世界状态");
        assertThat(refPack.path("data").path("photobashedHeadPlateMediaId").asText()).isNotBlank();

        // Table Read 听审渲染与人类审批（发布 TABLE_READ_APPROVED 事件）
        restPost(jwt, "/api/projects/" + projectId + "/supervision/phase4a/vocal/scores",
                Map.ofEntries(
                        Map.entry("episodeId", ep1.getId()), Map.entry("shotId", shot1.getId()),
                        Map.entry("lineIndex", 0), Map.entry("speakerCharacterId", hero.getId()),
                        Map.entry("dialogueText", "拔剑！"), Map.entry("emotionTag", "RAGE"),
                        Map.entry("arousalLevel", 0.85), Map.entry("paceMultiplier", 1.05),
                        Map.entry("turnTakingMode", "SEQUENTIAL"), Map.entry("transitionOffsetMs", 0),
                        Map.entry("sourceAudioMediaId", loudAudioId)));
        restPost(jwt, "/api/projects/" + projectId + "/supervision/phase4a/vocal/prosody-gate",
                Map.of("episodeId", ep1.getId()));
        restPost(jwt, "/api/projects/" + projectId + "/supervision/phase4a/table-read/render",
                Map.of("episodeId", ep1.getId(), "includePreviewVideo", false));
        JsonNode approvedTr = restPost(jwt, "/api/projects/" + projectId + "/supervision/phase4a/table-read/approve",
                Map.of("episodeId", ep1.getId(), "action", "APPROVE", "note", "听审通过"));
        assertThat(approvedTr.path("data").path("humanApproved").asBoolean()).isTrue();
        long trApprovedEvents = eventOutboxMapper.selectCount(Wrappers.<EventOutboxEntity>lambdaQuery()
                .eq(EventOutboxEntity::getProjectId, projectId)
                .eq(EventOutboxEntity::getEventType, Phase2bEventTypes.TABLE_READ_APPROVED));
        assertThat(trApprovedEvents).isEqualTo(1);

        // 死胡同避坑记忆 + checkout 工作台自动聚合 4 大摘要
        restPost(jwt, "/api/projects/" + projectId + "/supervision/phase4b/dead-end/record",
                Map.of("action", "RECORD", "scopeTargetKey", "SHOT:" + shot1.getId(),
                        "stageCode", "VIDEO_PROMPT", "failedMutationSummary", "急甩镜手部崩坏",
                        "rejectionCode", "HAND_DEFORM", "avoidanceDirective", "保持中景慢推并锁定断霜剑"));
        JsonNode wb = restPost(jwt, "/api/projects/" + projectId + "/supervision/phase4b/workbench/checkout",
                Map.of("stageCode", "VIDEO_PROMPT", "scopeTargetKey", "SHOT:" + shot1.getId(),
                        "holderId", "worker-loop-i", "episodeNo", 1, "tokenBudget", 4000));
        JsonNode ctx = wb.path("data").path("compressedContext");
        assertThat(ctx.path("deadEndAvoidances").size()).isGreaterThan(0);
        assertThat(ctx.path("viewAwareRefPack").path("photobashedHeadPlateMediaId").asText()).isNotBlank();
        assertThat(ctx.path("tableReadReadiness").path("humanApproved").asBoolean()).isTrue();
        assertThat(ctx.path("retentionPlaybook").path("totalAnalyzedShots").asInt()).isGreaterThan(0);
        // 释放租约以免影响后续闭环
        restPost(jwt, "/api/projects/" + projectId + "/supervision/phase4b/workbench/commit",
                Map.of("sessionId", wb.path("data").path("id").asLong(),
                        "holderId", "worker-loop-i",
                        "abort", true, "commitNote", "释放供闭环 J/K 验收"));

        // ==================== 闭环 J：OPTION_A_SALVAGE -> 自动派生 L1.5 计划 -> 缝合热替换时间线 ====================
        AnimaticAndTimelineService.TimelineManifestView timeline = animaticAndTimelineService.upsertTimelineManifest(
                projectId,
                new AnimaticAndTimelineService.TimelineManifestUpsertRequest(
                        ep1.getId(), null, "EP1_ROUGH_CUT", 24, 640, 360,
                        List.of(new AnimaticAndTimelineService.VideoClip(
                                shot1.getId(), "S1-1", scene1.getId(), srcVideoId, "VIDEO",
                                0.0, 3.0, 1.0, "STATIC", "CUT", null)),
                        List.of(), List.of(), List.of(), 0),
                user.getId());
        assertThat(timeline.id()).isPositive();

        DecisionInboxService.DecisionView pending = decisionInboxService.submit(
                projectId,
                new DecisionInboxService.SubmitDecisionRequest(
                        "EXCEPTION_ESCALATION", "REWORK_LIMIT", "S1-1 局部末尾穿帮",
                        "末尾 0.9s 剑身变形", TargetKinds.SHOT, shot1.getId(), null,
                        Map.of("sourceVideoMediaId", srcVideoId), "DIRECTOR_AGENT", null, false),
                user.getId());
        restPost(jwt, "/api/projects/" + projectId + "/supervision/phase4b/executive-briefs/" + pending.id(),
                Map.of("forceRegenerate", true));
        JsonNode chosen = restPost(jwt,
                "/api/projects/" + projectId + "/supervision/phase4b/executive-briefs/" + pending.id() + "/choose",
                Map.of("selectedOptionCode", "OPTION_A_SALVAGE", "note", "走 L1.5 亚镜头微创挽救"));
        long surgeryPlanId = chosen.path("data").path("surgeryPlanId").asLong();
        assertThat(surgeryPlanId).isGreaterThan(0);
        SubShotSurgeryPlanEntity planEntity = surgeryPlanMapper.selectById(surgeryPlanId);
        assertThat(planEntity.getStatus()).isEqualTo("PLANNED");

        // 执行真实 FFmpeg 缝合并热替换粗剪时间线
        JsonNode spliced = restPost(jwt,
                "/api/projects/" + projectId + "/supervision/phase4a/surgery/plans/" + surgeryPlanId + "/splice",
                Map.of("bridgeClipMediaId", bridgeVideoId, "applyToShot", true, "applyToTimeline", true));
        String splicedMediaId = spliced.path("data").path("splicedOutputMediaId").asText();
        assertThat(splicedMediaId).isNotBlank();
        assertThat(spliced.path("data").path("status").asText()).isEqualTo("APPLIED");
        TimelineManifestEntity swappedManifest = timelineManifestMapper.selectById(timeline.id());
        assertThat(swappedManifest.getVideoClipsJson()).contains(splicedMediaId);
        assertThat(swappedManifest.getVersion()).isEqualTo(timeline.version() + 1);
        assertThat(swappedManifest.getRoughCutStale()).isEqualTo(1);
        long splicedEvents = eventOutboxMapper.selectCount(Wrappers.<EventOutboxEntity>lambdaQuery()
                .eq(EventOutboxEntity::getProjectId, projectId)
                .eq(EventOutboxEntity::getEventType, Phase2bEventTypes.SUBSHOT_SURGERY_SPLICED));
        assertThat(splicedEvents).isEqualTo(1);

        // renderMangaFx applyToTimeline=true 同样热替换粗剪时间线并发布 SUBSHOT_SURGERY_SPLICED 事件
        restPost(jwt, "/api/projects/" + projectId + "/supervision/phase4a/manga-fx",
                Map.of("shotId", shot1.getId(), "panelLayout", "FULL",
                        "speedlineStyle", "RADIAL_FOCUS", "moodLutPreset", "AWAKEN_CRIMSON_CONTRAST"));
        JsonNode fxRendered = restPost(jwt, "/api/projects/" + projectId + "/supervision/phase4a/manga-fx/render",
                Map.of("shotId", shot1.getId(), "sourceVideoMediaId", splicedMediaId,
                        "width", 640, "height", 360, "fps", 24, "applyToTimeline", true));
        String fxMediaId = fxRendered.path("data").path("renderedFxMediaId").asText();
        assertThat(fxMediaId).isNotBlank();
        assertThat(fxRendered.path("data").path("appliedToTimeline").asBoolean()).isTrue();
        TimelineManifestEntity afterFxManifest = timelineManifestMapper.selectById(timeline.id());
        assertThat(afterFxManifest.getVideoClipsJson()).contains(fxMediaId);
        assertThat(afterFxManifest.getVersion()).isEqualTo(timeline.version() + 2);
        long splicedEventsAfterFx = eventOutboxMapper.selectCount(Wrappers.<EventOutboxEntity>lambdaQuery()
                .eq(EventOutboxEntity::getProjectId, projectId)
                .eq(EventOutboxEntity::getEventType, Phase2bEventTypes.SUBSHOT_SURGERY_SPLICED));
        assertThat(splicedEventsAfterFx).isEqualTo(2);

        // ==================== 闭环 K：全局导演手令跨阶段批量联动漫剧 LUT/动效 + 声学预设 ====================
        governanceService.transition(projectId, TargetKinds.SHOT, shot2.getId(),
                null, TargetGovernanceState.LOCKED, user.getId(), "锁稿基线", null, true);
        JsonNode dryRun = restPost(jwt, "/api/projects/" + projectId + "/supervision/phase4b/directives/dry-run",
                Map.of("directiveCode", "dir-shared-code",
                        "rawDirectiveText",
                        "第1集时长上限3.2秒；LUT:MEMORY_DESAT_COOL；分格:DUAL_DIAGONAL_CLASH；速度线:RADIAL_FOCUS；声学空间:GRAND_HALL"));
        assertThat(dryRun.path("data").path("lockedTargetBreakCount").asInt()).isEqualTo(1);

        // 未确认破锁拦截 409
        assertThat(rawPost(jwt, "/api/projects/" + projectId + "/supervision/phase4b/directives/execute",
                Map.of("directiveCode", "dir-shared-code", "confirmBreakLocks", false)).statusCode())
                .isEqualTo(409);

        JsonNode executed = restPost(jwt, "/api/projects/" + projectId + "/supervision/phase4b/directives/execute",
                Map.of("directiveCode", "dir-shared-code", "confirmBreakLocks", true));
        assertThat(executed.path("data").path("batchOverrideToken").asText()).startsWith("bovr-");
        MangaFxLayerSpecEntity fxShot2 = mangaFxMapper.selectOne(Wrappers.<MangaFxLayerSpecEntity>lambdaQuery()
                .eq(MangaFxLayerSpecEntity::getProjectId, projectId)
                .eq(MangaFxLayerSpecEntity::getShotId, shot2.getId()));
        assertThat(fxShot2).isNotNull();
        assertThat(fxShot2.getMoodLutPreset()).isEqualTo("MEMORY_DESAT_COOL");
        assertThat(fxShot2.getPanelLayout()).isEqualTo("DUAL_DIAGONAL_CLASH");
        assertThat(fxShot2.getSpeedlineStyle()).isEqualTo("RADIAL_FOCUS");
        assertThat(fxShot2.getAppliedToTimeline()).isEqualTo(0);
        SceneAcousticRigEntity rig1 = acousticRigMapper.selectOne(Wrappers.<SceneAcousticRigEntity>lambdaQuery()
                .eq(SceneAcousticRigEntity::getProjectId, projectId)
                .eq(SceneAcousticRigEntity::getSceneId, scene1.getId()));
        assertThat(rig1).isNotNull();
        assertThat(rig1.getSpacePreset()).isEqualTo("GRAND_HALL");
        long dirEvents = eventOutboxMapper.selectCount(Wrappers.<EventOutboxEntity>lambdaQuery()
                .eq(EventOutboxEntity::getProjectId, projectId)
                .eq(EventOutboxEntity::getEventType, Phase2bEventTypes.DIRECTOR_DIRECTIVE_EXECUTED));
        assertThat(dirEvents).isEqualTo(1);

        // 验证多项目同名 directiveCode 不触发 TooManyResultsException
        restPost(jwt, "/api/projects/" + foreignProjectId + "/supervision/phase4b/directives/dry-run",
                Map.of("directiveCode", "dir-shared-code", "rawDirectiveText", "第1集时长上限2.8秒"));
        assertThat(rawPost(jwt, "/api/projects/" + projectId + "/supervision/phase4b/directives/dry-run",
                Map.of("directiveCode", "dir-shared-code", "rawDirectiveText", "第1集时长上限2.5秒")).statusCode())
                .isEqualTo(409);

        // ==================== 跨项目 IDOR 403 全覆盖 ====================
        assertThat(rawPost(jwt, "/api/projects/" + projectId + "/supervision/phase4b/world-state/delta",
                Map.of("episodeNo", 2, "entityKey", "ASSET:" + hero.getId(),
                        "entryActiveVariantId", foreignVar.getId())).statusCode()).isEqualTo(403);
        assertThat(rawPost(jwt, "/api/projects/" + projectId + "/supervision/phase4b/directives/dry-run",
                Map.of("directiveCode", "dir-idor",
                        "rawDirectiveText", "时长上限2.0秒",
                        "scopeSelector", Map.of("explicitShotIds", List.of(foreignShot.getId())))).statusCode())
                .isEqualTo(403);
        assertThat(rawPost(jwt, "/api/projects/" + foreignProjectId + "/supervision/phase4b/retention/analyze",
                Map.of("telemetryId", telemetryId)).statusCode()).isEqualTo(403);
        assertThat(rawPost(jwt, "/api/projects/" + foreignProjectId + "/supervision/phase4b/executive-briefs/" + pending.id(),
                Map.of("forceRegenerate", false)).statusCode()).isEqualTo(403);
        assertThat(rawPost(jwt, "/api/projects/" + foreignProjectId + "/supervision/phase4a/ref-packs/compile",
                Map.of("shotId", shot1.getId())).statusCode()).isEqualTo(403);

        // ==================== 4 线程并发无死锁与冷启动幂等 ====================
        ExecutorService pool = Executors.newFixedThreadPool(4);
        CountDownLatch ready = new CountDownLatch(4);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            futures.add(pool.submit(() -> {
                ready.countDown();
                go.await();
                releaseService.analyzeRetentionAttribution(projectId,
                        new ReleasePackagerAndRetentionFlywheelService.AnalyzeAttributionRequest(
                                telemetryId, null, null, Map.of(shot1.getId(), recipe.getId()), true));
                workbenchService.recordDeadEndMemory(projectId,
                        new AgentWorkbenchAndWorldContinuityService.DeadEndMemoryRequest(
                                "RECORD", "SHOT:" + shot2.getId(), "VIDEO_PROMPT",
                                "p4u-conc-sig", "并发踩坑", "CONC_ERR", "统一规避", true));
                surgeryFxService.upsertMangaFxSpecFromDirective(
                        projectId, shot1.getId(), null, null,
                        idx % 2 == 0 ? "MEMORY_DESAT_COOL" : "DREAM_SOFT_BLOOM");
                vocalAcousticService.upsertSceneAcousticPresetFromDirective(
                        projectId, scene1.getId(),
                        idx % 2 == 0 ? "GRAND_HALL" : "CAVE_ECHO");
                return null;
            }));
        }
        try {
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            for (Future<?> f : futures) {
                f.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
        var concDead = workbenchService.listDeadEndMemories(projectId, "SHOT:" + shot2.getId(), "VIDEO_PROMPT", true);
        assertThat(concDead).hasSize(1);
        assertThat(concDead.getFirst().hitCount()).isEqualTo(4);
    }

    private String intake(Path file, String name, String mime, String reqKey, Long projectId, CanvasActor actor)
            throws Exception {
        return mediaIntakeService.result(
                file, name, mime, reqKey, projectId, ResourceCommandContext.user(actor, null)).id();
    }

    private void writePng(Path out, int w, int h, Color color) throws Exception {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(color);
        g.fillRect(0, 0, w, h);
        g.dispose();
        ImageIO.write(img, "png", out.toFile());
    }

    private JsonNode restPost(String jwt, String path, Object body) throws Exception {
        HttpResponse<String> resp = rawPost(jwt, path, body);
        assertThat(resp.statusCode()).as("POST %s body=%s", path, resp.body()).isEqualTo(200);
        JsonNode root = mapper.readTree(resp.body());
        assertThat(root.path("code").asInt()).as("POST %s body=%s", path, resp.body()).isEqualTo(0);
        return root;
    }

    private HttpResponse<String> rawPost(String jwt, String path, Object body) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
                .build();
        return http.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode callMcpRpc(String token, String method, Map<String, Object> params) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/mcp"))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .header(HttpHeaders.ACCEPT, "application/json, text/event-stream")
                .header("MCP-Protocol-Version", "2025-06-18")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(
                        Map.of("jsonrpc", "2.0", "id", UUID.randomUUID().toString(),
                                "method", method, "params", params))))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).as("MCP %s body=%s", method, resp.body()).isEqualTo(200);
        JsonNode root = mapper.readTree(resp.body());
        assertThat(root.has("error")).as("MCP error: %s", resp.body()).isFalse();
        return root.path("result");
    }
}

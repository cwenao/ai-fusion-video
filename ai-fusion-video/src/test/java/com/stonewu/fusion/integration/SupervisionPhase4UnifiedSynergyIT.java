package com.stonewu.fusion.integration;

import com.stonewu.fusion.service.supervision.LocalRenderJobs;
import org.springframework.context.ApplicationContext;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.project.Project;
import com.stonewu.fusion.entity.project.ProjectMember;
import com.stonewu.fusion.entity.storyboard.Storyboard;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.storyboard.StoryboardScene;
import com.stonewu.fusion.entity.supervision.phase2a.BibleCharacterVariantEntity;
import com.stonewu.fusion.entity.supervision.phase2a.BibleSceneRigEntity;
import com.stonewu.fusion.entity.supervision.phase2a.TimelineManifestEntity;
import com.stonewu.fusion.entity.supervision.phase2b.EventOutboxEntity;
import com.stonewu.fusion.entity.supervision.phase2b.ShotRecipeEntity;
import com.stonewu.fusion.entity.supervision.phase3a.SoundscapeEpisodeMixPlanEntity;
import com.stonewu.fusion.entity.supervision.phase4a.MangaFxLayerSpecEntity;
import com.stonewu.fusion.entity.supervision.phase4a.SceneAcousticRigEntity;
import com.stonewu.fusion.entity.supervision.phase4a.SubShotSurgeryPlanEntity;
import com.stonewu.fusion.entity.supervision.phase4a.TableReadSessionEntity;
import com.stonewu.fusion.entity.supervision.phase4a.VocalActingScoreEntity;
import com.stonewu.fusion.entity.supervision.phase4b.ReleasePackageBundleEntity;
import com.stonewu.fusion.entity.system.User;
import com.stonewu.fusion.mapper.asset.AssetMapper;
import com.stonewu.fusion.mapper.project.ProjectMapper;
import com.stonewu.fusion.mapper.project.ProjectMemberMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardEpisodeMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardSceneMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.BibleCharacterVariantMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.BibleSceneRigMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.TimelineManifestMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.EventOutboxMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.ShotRecipeMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.SoundscapeEpisodeMixPlanMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.MangaFxLayerSpecMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.SceneAcousticRigMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.SubShotSurgeryPlanMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.TableReadSessionMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.VocalActingScoreMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.ReleasePackageBundleMapper;
import com.stonewu.fusion.mapper.system.UserMapper;
import com.stonewu.fusion.security.TokenService;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.mcp.McpProjectCredentials;
import com.stonewu.fusion.service.media.MediaIntakeService;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.service.supervision.DecisionInboxService;
import com.stonewu.fusion.service.supervision.ImpactLineageService;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetGovernanceState;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.TargetLeaseService;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
import com.stonewu.fusion.service.supervision.phase4a.SubShotSurgeryAndMangaFxService;
import com.stonewu.fusion.service.supervision.phase4a.VocalProsodyAndAcousticService;
import com.stonewu.fusion.service.supervision.phase4b.AgentWorkbenchAndWorldContinuityService;
import com.stonewu.fusion.service.supervision.phase4b.ExecutiveBriefAndDirectiveService;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 第四轮阶段二统一协同全栈真实容器 IT：
 * MySQL 8.4.6（Flyway V1.1.4.4.8..14 共 70 张监督表）+ Redis 7.4.5 + 真实 FFmpeg/FFprobe + Java2D
 * 端到端验证四大闭环 I/J/K/L、210 个 MCP 工具线上暴露、跨项目 IDOR 403 与 4 线程并发无死锁。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SupervisionPhase4UnifiedSynergyIT {
    @Autowired LocalRenderJobs renderJobs;

    private JsonNode confirmedDraft(String jwt, long project, Object input) throws Exception {
        String path = "/api/projects/" + project + "/supervision/phase4b/directives/";
        var preview = restPost(jwt, path + "dry-run", input).required("data");
        assertThat(preview.hasNonNull("id")).isFalse();
        return restPost(jwt, path + "drafts", Map.of("request", input, "previewDigest", preview.required("previewDigest")));
    }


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
    ProjectMemberMapper projectMemberMapper;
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
    ApplicationContext releaseContext;
    @Autowired
    BibleCharacterVariantMapper variantMapper;
    @Autowired
    BibleSceneRigMapper sceneRigMapper;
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
    VocalActingScoreMapper vocalActingScoreMapper;
    @Autowired
    TableReadSessionMapper tableReadSessionMapper;
    @Autowired
    SoundscapeEpisodeMixPlanMapper mixPlanMapper;
    @Autowired
    ReleasePackageBundleMapper releaseBundleMapper;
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
    TargetLeaseService leaseService;
    @Autowired
    ImpactLineageService lineageService;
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
    ExecutiveBriefAndDirectiveService executiveService;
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

        // 0. 线上 Fusion MCP tools/list 精确返回 210 个工具
        String mcpToken = mcpCredentials.issue(
                projectId.toString(), actor, "p4u-rw", McpProjectCredentials.READ_WRITE, 3600).token();
        JsonNode listedTools = callMcpRpc(mcpToken, "tools/list", Map.of()).path("tools");
        // BEGIN PHASE 5A
        // BEGIN PHASE 5B
        assertThat(listedTools.size()).isEqualTo(210);
        // END PHASE 5B
        // END PHASE 5A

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
        var reading = restPost(jwt, "/api/projects/" + projectId + "/supervision/phase4a/table-read/render",
                Map.of("episodeId", ep1.getId(), "includePreviewVideo", false));
        RenderAwait.table(renderJobs, projectId, reading.at("/data/renderJobId").asLong());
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
                        "holderId", "worker-loop-i", "leaseTokens", wb.at("/data/leaseTokens"),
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
        JsonNode dryRun = confirmedDraft(jwt, projectId,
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
        assertThat(executed.path("data").path("batchOverrideGrantId").asText()).startsWith("directive-");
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
        confirmedDraft(jwt, foreignProjectId,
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

    @Test
    void verifiesBlindReviewHardeningRegressionsAcrossPhase4() throws Exception {
        User owner = User.builder()
                .username("p4h_owner_" + UUID.randomUUID().toString().substring(0, 8))
                .password("$2a$10$dummyhashdummyhashdummyhashdummyhashdummyhashdummyhash1")
                .nickname("OwnerManager").status(1).build();
        userMapper.insert(owner);
        User editor = User.builder()
                .username("p4h_edit_" + UUID.randomUUID().toString().substring(0, 8))
                .password("$2a$10$dummyhashdummyhashdummyhashdummyhashdummyhashdummyhash1")
                .nickname("NonManagerEditor").status(1).build();
        userMapper.insert(editor);

        String ownerJwt = tokenService.createToken(owner.getId(), owner.getUsername(), null).getAccessToken();
        String editorJwt = tokenService.createToken(editor.getId(), editor.getUsername(), null).getAccessToken();
        CanvasActor ownerActor = new CanvasActor(owner.getId(), null);

        Project project = Project.builder().name("P4加固主项目").ownerType(1).ownerId(owner.getId())
                .scope(2).status(1).version(0).build();
        projectMapper.insert(project);
        Long projectId = project.getId();
        projectMemberMapper.insert(ProjectMember.builder()
                .projectId(projectId).userId(editor.getId()).role(3).build());

        Project foreign = Project.builder().name("P4加固外部项目").ownerType(1).ownerId(owner.getId())
                .scope(2).status(1).version(0).build();
        projectMapper.insert(foreign);
        Long foreignId = foreign.getId();

        Asset hero = Asset.builder().userId(owner.getId()).projectId(projectId).type("character").name("沈云")
                .ownerType(1).ownerId(owner.getId()).version(0).build();
        assetMapper.insert(hero);
        Asset foreignHero = Asset.builder().userId(owner.getId()).projectId(foreignId).type("character").name("外客")
                .ownerType(1).ownerId(owner.getId()).version(0).build();
        assetMapper.insert(foreignHero);

        BibleCharacterVariantEntity varOwn = BibleCharacterVariantEntity.builder()
                .projectId(projectId).characterAssetId(hero.getId()).variantCode("OWN_V1")
                .variantName("沈云本尊").fromEpisode(1).fromScene(1).toEpisode(10).toScene(99)
                .appearanceTraits("青衣").referenceMediaIdsJson("[]").propAssetIdsJson("[]")
                .version(0).active(1).createdBy(owner.getId())
                .createTime(LocalDateTime.now()).updateTime(LocalDateTime.now()).build();
        variantMapper.insert(varOwn);

        BibleCharacterVariantEntity varForeign = BibleCharacterVariantEntity.builder()
                .projectId(foreignId).characterAssetId(foreignHero.getId()).variantCode("FOR_V1")
                .variantName("外部角色变体").fromEpisode(1).fromScene(1).toEpisode(10).toScene(99)
                .appearanceTraits("红衣").referenceMediaIdsJson("[]").propAssetIdsJson("[]")
                .version(0).active(1).createdBy(owner.getId())
                .createTime(LocalDateTime.now()).updateTime(LocalDateTime.now()).build();
        variantMapper.insert(varForeign);

        Storyboard board = Storyboard.builder().projectId(projectId).title("加固分镜")
                .ownerType(1).ownerId(owner.getId()).version(0).build();
        storyboardMapper.insert(board);
        StoryboardEpisode ep1 = StoryboardEpisode.builder().storyboardId(board.getId()).episodeNumber(1)
                .title("第1集").version(0).build();
        storyboardEpisodeMapper.insert(ep1);
        StoryboardEpisode ep2 = StoryboardEpisode.builder().storyboardId(board.getId()).episodeNumber(2)
                .title("第2集").version(0).build();
        storyboardEpisodeMapper.insert(ep2);
        StoryboardScene scene1 = StoryboardScene.builder().storyboardId(board.getId())
                .episodeId(ep1.getId()).sceneNumber("S01").sceneHeading("客栈")
                .sortOrder(1).version(0).build();
        storyboardSceneMapper.insert(scene1);
        StoryboardItem shot1 = StoryboardItem.builder().storyboardId(board.getId())
                .storyboardEpisodeId(ep1.getId()).storyboardSceneId(scene1.getId())
                .shotNumber("S1-1").content("对峙").duration(BigDecimal.valueOf(4.0))
                .sortOrder(1).version(0).build();
        storyboardItemMapper.insert(shot1);
        StoryboardItem shot2 = StoryboardItem.builder().storyboardId(board.getId())
                .storyboardEpisodeId(ep1.getId()).storyboardSceneId(scene1.getId())
                .shotNumber("S1-2").content("出手").duration(BigDecimal.valueOf(4.0))
                .sortOrder(2).version(0).build();
        storyboardItemMapper.insert(shot2);

        BibleSceneRigEntity foreignRig = BibleSceneRigEntity.builder()
                .projectId(foreignId).episodeNumber(1).sceneId(99991L).sceneCode("FRIG-1")
                .lightingDirection("TOP_LEFT_MOONLIGHT").colorTempTag("6500K_COOL_NIGHT")
                .axis180Rule("默认轴线").establishingMasterMediaId(null).version(0).build();
        sceneRigMapper.insert(foreignRig);

        // [P1-2] 跨项目 CHARACTER_VARIANT / SCENE_RIG 严禁跳过归属校验
        assertThat(rawPost(ownerJwt, "/api/projects/" + projectId + "/supervision/phase4b/workbench/checkout",
                Map.of("stageCode", "ASSET_ANCHOR", "scopeTargetKey", "CHARACTER_VARIANT:" + varForeign.getId(),
                        "holderId", "h1")).statusCode()).isEqualTo(403);
        assertThat(rawPost(ownerJwt, "/api/projects/" + projectId + "/supervision/phase4b/world-state/delta",
                Map.of("episodeNo", 1, "entityKey", "SCENE_RIG:" + foreignRig.getId())).statusCode()).isEqualTo(403);

        // [P3-3] 第 1 集无世界状态时，严禁误拉取未来第 2 集快照
        Path frontPng = tempDir.resolve("p4h-front.png");
        writePng(frontPng, 240, 360, new Color(56, 189, 248));
        String frontMediaId = intake(frontPng, "p4h-front.png", "image/png", "p4h-front", projectId, ownerActor);
        restPost(ownerJwt, "/api/projects/" + projectId + "/supervision/phase4a/anchors",
                Map.of("targetKind", "CHARACTER_VARIANT", "targetId", varOwn.getId(),
                        "frontMediaId", frontMediaId, "heightCm", 178.0));
        restPost(ownerJwt, "/api/projects/" + projectId + "/supervision/phase4b/world-state/delta",
                Map.of("episodeNo", 2, "entityKey", "ASSET:" + hero.getId(),
                        "entryLocationSceneCode", "S02", "entryActiveVariantId", varOwn.getId()));
        JsonNode ep1RefPack = restPost(ownerJwt, "/api/projects/" + projectId + "/supervision/phase4a/ref-packs/compile",
                Map.of("shotId", shot1.getId(), "cameraAzimuthDeg", 0.0, "shotScaleCode", "MS", "maxSlotBudget", 4));
        assertThat(ep1RefPack.path("data").path("diagnosisText").asText()).doesNotContain("世界状态");

        // [P1-3] MCP 与非管理员编辑调用 chooseExecutiveBriefOption 均须拦截 403 HUMAN_APPROVAL_REQUIRED
        String mcpToken = mcpCredentials.issue(
                projectId.toString(), ownerActor, "p4h-rw", McpProjectCredentials.READ_WRITE, 3600).token();
        DecisionInboxService.DecisionView pending = decisionInboxService.submit(
                projectId,
                new DecisionInboxService.SubmitDecisionRequest(
                        "EXCEPTION_ESCALATION", "REWORK_LIMIT", "拍板权限验证",
                        "测试非管理员拦截", TargetKinds.SHOT, shot1.getId(), null, Map.of(),
                        "DIRECTOR_AGENT", null, false),
                owner.getId());
        restPost(ownerJwt, "/api/projects/" + projectId + "/supervision/phase4b/executive-briefs/" + pending.id(),
                Map.of("forceRegenerate", true));
        HttpResponse<String> editorChoose = rawPost(editorJwt,
                "/api/projects/" + projectId + "/supervision/phase4b/executive-briefs/" + pending.id() + "/choose",
                Map.of("selectedOptionCode", "OPTION_A_SALVAGE"));
        assertThat(editorChoose.statusCode()).isEqualTo(403);
        assertThat(editorChoose.body()).contains("HUMAN_APPROVAL_REQUIRED");
        JsonNode mcpChoose = callMcpRpc(mcpToken, "tools/call", Map.of(
                "name", "fusion_executive_brief_choose_option",
                "arguments", Map.of("projectId", projectId.toString(), "requestId", "mcp-choose-1",
                        "decisionId", pending.id().toString(), "selectedOptionCode", "OPTION_A_SALVAGE")));
        assertThat(mcpChoose.path("isError").asBoolean()).isTrue();
        assertThat(mcpChoose.path("content").get(0).path("text").asText()).contains("审批");

        // [P1-4] 干跑(0锁) -> 锁稿(TOCTOU) -> 实时重算拦截非管理员/MCP 403 与未确认破锁 409，并校验租约冲突 409
        JsonNode dryUnlocked = confirmedDraft(ownerJwt, projectId,
                Map.of("directiveCode", "dir-toctou",
                        "rawDirectiveText", "第1集时长上限3.0秒",
                        "scopeSelector", Map.of("explicitShotIds", List.of(shot1.getId()))));
        assertThat(dryUnlocked.path("data").path("lockedTargetBreakCount").asInt()).isEqualTo(0);

        governanceService.transition(projectId, TargetKinds.SHOT, shot1.getId(),
                null, TargetGovernanceState.LOCKED, owner.getId(), "TOCTOU 锁稿", null, true);
        HttpResponse<String> editorExec = rawPost(editorJwt,
                "/api/projects/" + projectId + "/supervision/phase4b/directives/execute",
                Map.of("directiveCode", "dir-toctou", "confirmBreakLocks", true));
        assertThat(editorExec.statusCode()).isEqualTo(403);
        assertThat(editorExec.body()).contains("HUMAN_APPROVAL_REQUIRED");
        JsonNode mcpExec = callMcpRpc(mcpToken, "tools/call", Map.of(
                "name", "fusion_director_directive_execute",
                "arguments", Map.of("projectId", projectId.toString(), "requestId", "mcp-exec-1",
                        "directiveCode", "dir-toctou", "confirmBreakLocks", true)));
        assertThat(mcpExec.path("isError").asBoolean()).isTrue();
        HttpResponse<String> toctouFail = rawPost(ownerJwt,
                "/api/projects/" + projectId + "/supervision/phase4b/directives/execute",
                Map.of("directiveCode", "dir-toctou", "confirmBreakLocks", false));
        assertThat(toctouFail.statusCode()).isEqualTo(409);
        assertThat(toctouFail.body()).contains("LOCKED_TARGET_OVERRIDE_REQUIRED");

        var shotLease = SupervisionTestActor.as(owner.getId(), () -> leaseService.acquire(projectId,
                List.of(new TargetLeaseService.LeaseTarget(TargetKinds.SHOT, shot1.getId())),
                "other-lease-holder", "disp-x", 300, "test")).getFirst();
        assertThat(rawPost(ownerJwt, "/api/projects/" + projectId + "/supervision/phase4b/directives/execute",
                Map.of("directiveCode", "dir-toctou", "confirmBreakLocks", true)).statusCode()).isEqualTo(409);
        SupervisionTestActor.as(owner.getId(), () -> leaseService.release(projectId, shotLease.leaseToken(), "other-lease-holder"));
        JsonNode execOk = restPost(ownerJwt, "/api/projects/" + projectId + "/supervision/phase4b/directives/execute",
                Map.of("directiveCode", "dir-toctou", "confirmBreakLocks", true));
        assertThat(execOk.path("data").path("lockedTargetBreakCount").asInt()).isEqualTo(1);
        assertThat(execOk.path("data").path("batchOverrideGrantId").asText()).startsWith("directive-");

        // [P1-5] 多线程并发 executeDirectorDirective(propagateDirty=true) + lineageService.propagateDirty 零死锁
        lineageService.addEdge(projectId, TargetKinds.SHOT, shot1.getId(),
                TargetKinds.SHOT, shot2.getId(), "DEPENDS_ON");
        executiveService.saveDirective(projectId,
                new ExecutiveBriefAndDirectiveService.DryRunDirectiveRequest(
                        "dir-conc-a", "时长上限2.8秒",
                        new ExecutiveBriefAndDirectiveService.ScopeSelector(null, null, null, null, null,
                                List.of(shot1.getId())),
                        null));
        executiveService.saveDirective(projectId,
                new ExecutiveBriefAndDirectiveService.DryRunDirectiveRequest(
                        "dir-conc-b", "时长上限2.6秒",
                        new ExecutiveBriefAndDirectiveService.ScopeSelector(null, null, null, null, null,
                                List.of(shot2.getId())),
                        null));
        ExecutorService dirPool = Executors.newFixedThreadPool(4);
        CountDownLatch dirReady = new CountDownLatch(4);
        CountDownLatch dirGo = new CountDownLatch(1);
        List<Future<?>> dirFutures = new ArrayList<>();
        try {
            dirFutures.add(dirPool.submit(() -> {
                dirReady.countDown();
                dirGo.await();
                executiveService.executeDirectorDirective(projectId,
                        new ExecutiveBriefAndDirectiveService.ExecuteDirectiveRequest(
                                "dir-conc-a", true, true, "conc-a"), owner.getId(), true);
                return null;
            }));
            dirFutures.add(dirPool.submit(() -> {
                dirReady.countDown();
                dirGo.await();
                executiveService.executeDirectorDirective(projectId,
                        new ExecutiveBriefAndDirectiveService.ExecuteDirectiveRequest(
                                "dir-conc-b", true, true, "conc-b"), owner.getId(), true);
                return null;
            }));
            dirFutures.add(dirPool.submit(() -> {
                dirReady.countDown();
                dirGo.await();
                lineageService.propagateDirty(projectId, TargetKinds.SHOT, shot1.getId(), "并发标脏-1", owner.getId());
                return null;
            }));
            dirFutures.add(dirPool.submit(() -> {
                dirReady.countDown();
                dirGo.await();
                lineageService.propagateDirty(projectId, TargetKinds.SHOT, shot2.getId(), "并发标脏-2", owner.getId());
                return null;
            }));
            assertThat(dirReady.await(10, TimeUnit.SECONDS)).isTrue();
            dirGo.countDown();
            for (Future<?> f : dirFutures) {
                f.get(30, TimeUnit.SECONDS);
            }
        } finally {
            dirPool.shutdownNow();
        }

        // [P2-1] 已锁定 EXIT 世界状态快照拒绝无授权覆写；单次覆写令牌可放行且消费后再次拒绝
        restPost(ownerJwt, "/api/projects/" + projectId + "/supervision/phase4b/world-state/delta",
                Map.of("episodeNo", 1, "entityKey", "ASSET:" + hero.getId(),
                        "entryLocationSceneCode", "S01", "lockExitSnapshot", true));
        assertThatThrownBy(() -> workbenchService.applyWorldStateDelta(projectId,
                new AgentWorkbenchAndWorldContinuityService.WorldStateDeltaRequest(
                        1, "ASSET:" + hero.getId(), null, null, null, null, null,
                        null, null, List.of("私改道具"), null, null, null, null, false),
                editor.getId(), false))
                .isInstanceOf(SupervisionException.class)
                .extracting("errorCode").isEqualTo("LOCKED_OVERWRITE_FORBIDDEN");
        var wsOverride = governanceService.issueOverrideAuthorization(
                projectId, null, TargetKinds.ASSET, hero.getId(),
                "SINGLE_USE", owner.getId(), "允许修订锁稿 EXIT", 30);
        workbenchService.applyWorldStateDelta(projectId,
                new AgentWorkbenchAndWorldContinuityService.WorldStateDeltaRequest(
                        1, "ASSET:" + hero.getId(), null, null, null, null, null,
                        null, null, List.of("授权道具"), null, null, null, null, false,
                        null, null, wsOverride.getAuthToken()),
                editor.getId(), false);
        assertThatThrownBy(() -> workbenchService.applyWorldStateDelta(projectId,
                new AgentWorkbenchAndWorldContinuityService.WorldStateDeltaRequest(
                        1, "ASSET:" + hero.getId(), null, null, null, null, null,
                        null, null, List.of("重放令牌"), null, null, null, null, false,
                        null, null, wsOverride.getAuthToken()),
                editor.getId(), false))
                .isInstanceOf(SupervisionException.class)
                .extracting("errorCode").isEqualTo("LOCKED_OVERWRITE_FORBIDDEN");

        // [P2-2] 宽高比不匹配与 coverBadgeText 敏感词均须置 BLOCKED
        Path landscapeMp4 = tempDir.resolve("p4h-land.mp4");
        Path portraitMp4 = tempDir.resolve("p4h-port.mp4");
        mediaHelper.runFfmpeg(List.of(
                "-f", "lavfi", "-i", "testsrc2=s=640x360:r=24:d=5",
                "-f", "lavfi", "-i", "sine=frequency=440:duration=5",
                "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest",
                landscapeMp4.toAbsolutePath().toString()), 60);
        mediaHelper.runFfmpeg(List.of(
                "-f", "lavfi", "-i", "testsrc2=s=360x640:r=24:d=5",
                "-f", "lavfi", "-i", "sine=frequency=440:duration=5",
                "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest",
                portraitMp4.toAbsolutePath().toString()), 60);
        String landscapeId = intake(landscapeMp4, "land.mp4", "video/mp4", "p4h-land", projectId, ownerActor);
        String portraitId = intake(portraitMp4, "port.mp4", "video/mp4", "p4h-port", projectId, ownerActor);
        landscapeId = SignedMasterFixture.render(releaseContext, projectId, ep1.getId(), landscapeId, ownerActor, 640, 360);
        JsonNode blockedAspect = restPost(ownerJwt,
                "/api/projects/" + projectId + "/supervision/phase4b/release/bundle-package",
                Map.of("episodeId", ep1.getId(), "platformProfile", "DOUYIN_9X16",
                        "masterVideoMediaId", landscapeId, "coverTitle", "正常标题", "coverBadgeText", "EP1"));
        assertThat(blockedAspect.path("data").path("aspectRatioMatched").asBoolean()).isFalse();
        assertThat(blockedAspect.path("data").path("bundleStatus").asText()).isEqualTo("BLOCKED");
        portraitId = SignedMasterFixture.render(releaseContext, projectId, ep1.getId(), portraitId, ownerActor, 360, 640);
        JsonNode blockedBadge = restPost(ownerJwt,
                "/api/projects/" + projectId + "/supervision/phase4b/release/bundle-package",
                Map.of("episodeId", ep1.getId(), "platformProfile", "DOUYIN_9X16",
                        "masterVideoMediaId", portraitId, "coverTitle", "正常标题", "coverBadgeText", "诈骗诱导"));
        assertThat(blockedBadge.path("data").path("complianceManifest").path("complianceClean").asBoolean()).isFalse();
        assertThat(blockedBadge.path("data").path("bundleStatus").asText()).isEqualTo("BLOCKED");
        JsonNode packagedClean = restPost(ownerJwt,
                "/api/projects/" + projectId + "/supervision/phase4b/release/bundle-package",
                Map.of("episodeId", ep1.getId(), "platformProfile", "DOUYIN_9X16",
                        "masterVideoMediaId", portraitId, "coverTitle", "正常标题", "coverBadgeText", "EP1"));
        assertThat(packagedClean.path("data").path("bundleStatus").asText()).isEqualTo("PACKAGED");

        // [P2-3] 未渲染集数审批返回 404；声学预设变更联动清空 processedAudioMediaId 与 tableRead 审批态
        assertThat(rawPost(ownerJwt, "/api/projects/" + projectId + "/supervision/phase4a/table-read/approve",
                Map.of("episodeId", ep2.getId(), "action", "APPROVE")).statusCode()).isEqualTo(404);
        Path loudWav = tempDir.resolve("p4h-loud.wav");
        mediaHelper.runFfmpeg(List.of(
                "-f", "lavfi",
                "-i", "aevalsrc='0.75*sin(2*PI*300*t)*(0.5+0.5*sin(2*PI*4*t))':s=48000:d=1.2",
                "-c:a", "pcm_s16le", loudWav.toAbsolutePath().toString()), 45);
        String loudAudioId = intake(loudWav, "p4h-loud.wav", "audio/wav", "p4h-loud", projectId, ownerActor);
        restPost(ownerJwt, "/api/projects/" + projectId + "/supervision/phase4a/vocal/scores",
                Map.ofEntries(
                        Map.entry("episodeId", ep1.getId()), Map.entry("shotId", shot1.getId()),
                        Map.entry("lineIndex", 0), Map.entry("speakerCharacterId", hero.getId()),
                        Map.entry("dialogueText", "动手！"), Map.entry("emotionTag", "RAGE"),
                        Map.entry("arousalLevel", 0.85), Map.entry("paceMultiplier", 1.0),
                        Map.entry("turnTakingMode", "SEQUENTIAL"), Map.entry("transitionOffsetMs", 0),
                        Map.entry("sourceAudioMediaId", loudAudioId)));
        restPost(ownerJwt, "/api/projects/" + projectId + "/supervision/phase4a/vocal/prosody-gate",
                Map.of("episodeId", ep1.getId()));
        var reading = restPost(ownerJwt, "/api/projects/" + projectId + "/supervision/phase4a/table-read/render",
                Map.of("episodeId", ep1.getId(), "includePreviewVideo", false));
        RenderAwait.table(renderJobs, projectId, reading.at("/data/renderJobId").asLong());
        restPost(ownerJwt, "/api/projects/" + projectId + "/supervision/phase4a/table-read/approve",
                Map.of("episodeId", ep1.getId(), "action", "APPROVE", "note", "审批通过"));
        VocalActingScoreEntity beforeRigChange = vocalActingScoreMapper.selectOne(
                Wrappers.<VocalActingScoreEntity>lambdaQuery()
                        .eq(VocalActingScoreEntity::getProjectId, projectId)
                        .eq(VocalActingScoreEntity::getShotId, shot1.getId()));
        assertThat(beforeRigChange.getProcessedAudioMediaId()).isNotBlank();
        restPost(ownerJwt, "/api/projects/" + projectId + "/supervision/phase4a/acoustics/rigs",
                Map.of("sceneId", scene1.getId(), "spacePreset", "CAVE_ECHO",
                        "reverbWetRatio", 0.65, "highpassHz", 120, "lowpassHz", 9500));
        VocalActingScoreEntity afterRigChange = vocalActingScoreMapper.selectById(beforeRigChange.getId());
        assertThat(afterRigChange.getProcessedAudioMediaId()).isNull();
        TableReadSessionEntity afterTr = tableReadSessionMapper.selectOne(
                Wrappers.<TableReadSessionEntity>lambdaQuery()
                        .eq(TableReadSessionEntity::getProjectId, projectId)
                        .eq(TableReadSessionEntity::getEpisodeId, ep1.getId()));
        assertThat(afterTr.getGatePassed()).isEqualTo(0);
        assertThat(afterTr.getHumanApproved()).isEqualTo(0);

        // 前面已锁定镜头，直接改规格也必须持有授权，不能借手令入口绕过锁稿。
        assertThatThrownBy(() -> surgeryFxService.upsertMangaFxSpecFromDirective(
                projectId, shot1.getId(), null, null, "DREAM_SOFT_BLOOM"))
                .isInstanceOfSatisfying(SupervisionException.class, ex -> {
                    assertThat(ex.getCode()).isEqualTo(409);
                    assertThat(ex.getErrorCode()).isEqualTo("LOCKED_OVERWRITE_FORBIDDEN");
                });
        governanceService.transition(projectId, TargetKinds.SHOT, shot1.getId(), null,
                TargetGovernanceState.DRAFT, owner.getId(), "解锁后调整动效", null, true);

        // [P3-2] 修改漫剧动效规格必须通过 SQL 显式清空陈旧 renderedFxMediaId
        surgeryFxService.upsertMangaFxSpecFromDirective(projectId, shot1.getId(), null, null, "DREAM_SOFT_BLOOM");
        MangaFxLayerSpecEntity fxSeed = mangaFxMapper.selectOne(Wrappers.<MangaFxLayerSpecEntity>lambdaQuery()
                .eq(MangaFxLayerSpecEntity::getProjectId, projectId)
                .eq(MangaFxLayerSpecEntity::getShotId, shot1.getId()));
        fxSeed.setRenderedFxMediaId(portraitId);
        fxSeed.setAppliedToTimeline(1);
        mangaFxMapper.updateById(fxSeed);
        surgeryFxService.upsertMangaFxSpecFromDirective(projectId, shot1.getId(), null, null, "MEMORY_DESAT_COOL");
        MangaFxLayerSpecEntity fxCleared = mangaFxMapper.selectById(fxSeed.getId());
        assertThat(fxCleared.getRenderedFxMediaId()).isNull();
        assertThat(fxCleared.getAppliedToTimeline()).isEqualTo(0);

        // [P3-4] 留存归因禁止反写 GLOBAL 共享配方；[P3-8] 集级写入租约拦截留存遥测写入
        ShotRecipeEntity globalRecipe = ShotRecipeEntity.builder()
                .projectId(0L).scope("GLOBAL").title("全局通用配方")
                .genreStyleTag("通用").sceneCategory("动作").framingScale("中景").cameraMotion("推镜")
                .promptSlotSkeletonJson("{}").refBindingPatternJson("[]").negativeGuardTermsJson("[]")
                .modelParamsJson("{}").reuseCount(10).approvedCount(5).rejectedCount(0)
                .winRateScore(BigDecimal.valueOf(0.5000)).active(1).createdBy(owner.getId())
                .createTime(LocalDateTime.now()).updateTime(LocalDateTime.now()).build();
        shotRecipeMapper.insert(globalRecipe);
        JsonNode curve = restPost(ownerJwt, "/api/projects/" + projectId + "/supervision/phase4b/retention/telemetry",
                Map.of("episodeId", ep1.getId(), "platformProfile", "DOUYIN_9X16",
                        "sampleViews", 10000, "hook3sRetentionRate", 0.80, "completionRate", 0.45,
                        "paywallConversionRate", 0.10,
                        "timecodeBuckets", List.of(Map.of("startMs", 0, "endMs", 4000, "retentionPct", 80))));
        long telemetryId = curve.path("data").path("id").asLong();
        assertThat(rawPost(ownerJwt, "/api/projects/" + projectId + "/supervision/phase4b/retention/analyze",
                Map.of("telemetryId", telemetryId,
                        "shotRecipeBindings", Map.of(String.valueOf(shot1.getId()), globalRecipe.getId()),
                        "writeBackRecipeWeights", true)).statusCode()).isEqualTo(403);
        assertThat(shotRecipeMapper.selectById(globalRecipe.getId()).getWinRateScore())
                .isEqualByComparingTo("0.5000");

        var epLease = SupervisionTestActor.as(owner.getId(), () -> leaseService.acquire(projectId,
                List.of(new TargetLeaseService.LeaseTarget(TargetKinds.STORYBOARD_EPISODE, ep1.getId())),
                "ep-holder", "disp-ep", 300, "test")).getFirst();
        assertThat(rawPost(ownerJwt, "/api/projects/" + projectId + "/supervision/phase4b/retention/telemetry",
                Map.of("episodeId", ep1.getId(), "platformProfile", "DOUYIN_9X16",
                        "sampleViews", 12000, "hook3sRetentionRate", 0.81, "completionRate", 0.46,
                        "paywallConversionRate", 0.10,
                        "timecodeBuckets", List.of(Map.of("startMs", 0, "endMs", 4000, "retentionPct", 81))))
                .statusCode()).isEqualTo(409);
        SupervisionTestActor.as(owner.getId(), () -> leaseService.release(projectId, epLease.leaseToken(), "ep-holder"));

        // [P2-NEW-1] 父级分集/场次锁稿（镜头仍为 DRAFT）必须计入 dryRun 与 execute 实时锁数；0 命中 bgmDuckingDb 绝不覆写混音计划
        StoryboardScene scene2 = StoryboardScene.builder().storyboardId(board.getId())
                .episodeId(ep2.getId()).sceneNumber("S02").sceneHeading("山巅")
                .sortOrder(2).version(0).build();
        storyboardSceneMapper.insert(scene2);
        StoryboardItem ep2DraftShot = StoryboardItem.builder().storyboardId(board.getId())
                .storyboardEpisodeId(ep2.getId()).storyboardSceneId(scene2.getId())
                .shotNumber("S2-1").content("远眺").duration(BigDecimal.valueOf(3.0))
                .sortOrder(1).version(0).build();
        storyboardItemMapper.insert(ep2DraftShot);

        SoundscapeEpisodeMixPlanEntity untouchedMix = SoundscapeEpisodeMixPlanEntity.builder()
                .projectId(projectId).episodeId(ep2.getId())
                .bgmSegmentsJson("[]").sfxEventsJson("[]")
                .duckingEnabled(0).duckingAttenuationDb(BigDecimal.valueOf(-10.00))
                .targetLufs(BigDecimal.valueOf(-14.00)).version(0)
                .createTime(LocalDateTime.now()).updateTime(LocalDateTime.now()).build();
        mixPlanMapper.insert(untouchedMix);

        // 0 命中 bgmDuckingDb 手令执行后既有混音计划必须完全保持不变
        confirmedDraft(ownerJwt, projectId,
                Map.of("directiveCode", "dir-zero-mix", "rawDirectiveText", "第99集BGM闪避-3dB"));
        restPost(ownerJwt, "/api/projects/" + projectId + "/supervision/phase4b/directives/execute",
                Map.of("directiveCode", "dir-zero-mix", "confirmBreakLocks", false));
        SoundscapeEpisodeMixPlanEntity afterZeroMix = mixPlanMapper.selectById(untouchedMix.getId());
        assertThat(afterZeroMix.getDuckingEnabled()).isEqualTo(0);
        assertThat(afterZeroMix.getDuckingAttenuationDb()).isEqualByComparingTo("-10.00");

        // 锁定父级分集 ep2（镜头仍 DRAFT）-> dryRun 检出 lockedTargetBreakCount=1，非管理员 403，未确认破锁 409
        governanceService.transition(projectId, TargetKinds.STORYBOARD_EPISODE, ep2.getId(),
                null, TargetGovernanceState.LOCKED, owner.getId(), "锁集基线", null, true);
        JsonNode epLockDry = confirmedDraft(ownerJwt, projectId,
                Map.of("directiveCode", "dir-parent-ep", "rawDirectiveText", "第2集时长上限2.5秒"));
        assertThat(epLockDry.path("data").path("lockedTargetBreakCount").asInt()).isEqualTo(1);
        assertThat(rawPost(editorJwt, "/api/projects/" + projectId + "/supervision/phase4b/directives/execute",
                Map.of("directiveCode", "dir-parent-ep", "confirmBreakLocks", true)).statusCode()).isEqualTo(403);
        assertThat(rawPost(ownerJwt, "/api/projects/" + projectId + "/supervision/phase4b/directives/execute",
                Map.of("directiveCode", "dir-parent-ep", "confirmBreakLocks", false)).statusCode()).isEqualTo(409);

        // 解锁 ep2 后改锁父级场次 scene2（镜头仍 DRAFT）-> 同样拦截 403 / 409
        governanceService.transition(projectId, TargetKinds.STORYBOARD_EPISODE, ep2.getId(),
                null, TargetGovernanceState.DRAFT, owner.getId(), "解锁分集", null, true);
        governanceService.transition(projectId, TargetKinds.STORYBOARD_SCENE, scene2.getId(),
                null, TargetGovernanceState.LOCKED, owner.getId(), "锁场基线", null, true);
        JsonNode sceneLockDry = confirmedDraft(ownerJwt, projectId,
                Map.of("directiveCode", "dir-parent-scene", "rawDirectiveText", "第2集时长上限2.4秒"));
        assertThat(sceneLockDry.path("data").path("lockedTargetBreakCount").asInt()).isEqualTo(1);
        assertThat(rawPost(editorJwt, "/api/projects/" + projectId + "/supervision/phase4b/directives/execute",
                Map.of("directiveCode", "dir-parent-scene", "confirmBreakLocks", true)).statusCode()).isEqualTo(403);
        assertThat(rawPost(ownerJwt, "/api/projects/" + projectId + "/supervision/phase4b/directives/execute",
                Map.of("directiveCode", "dir-parent-scene", "confirmBreakLocks", false)).statusCode()).isEqualTo(409);

        // [P3-8 residual] precheckReleaseSafeZone 受分集租约与锁稿治理保护（只读 MCP 与锁定分集未授权均拦截，不改写 bundleStatus）
        String roMcpToken = mcpCredentials.issue(
                projectId.toString(), ownerActor, "p4h-ro", McpProjectCredentials.READ, 3600).token();
        JsonNode roSz = callMcpRpc(roMcpToken, "tools/call", Map.of(
                "name", "fusion_release_safe_zone_precheck",
                "arguments", Map.of("projectId", projectId.toString(), "requestId", "ro-sz-it-1",
                        "episodeId", ep1.getId().toString(), "platformProfile", "DOUYIN_9X16",
                        "masterVideoMediaId", portraitId)));
        assertThat(roSz.path("isError").asBoolean()).isTrue();

        governanceService.transition(projectId, TargetKinds.STORYBOARD_EPISODE, ep1.getId(),
                null, TargetGovernanceState.LOCKED, owner.getId(), "锁分集发行包", null, true);
        assertThat(rawPost(editorJwt,
                "/api/projects/" + projectId + "/supervision/phase4b/release/safe-zone-precheck",
                Map.of("episodeId", ep1.getId(), "platformProfile", "DOUYIN_9X16",
                        "masterVideoMediaId", landscapeId)).statusCode()).isEqualTo(409);
        ReleasePackageBundleEntity ep1Bundle = releaseBundleMapper.selectOne(
                Wrappers.<ReleasePackageBundleEntity>lambdaQuery()
                        .eq(ReleasePackageBundleEntity::getProjectId, projectId)
                        .eq(ReleasePackageBundleEntity::getEpisodeId, ep1.getId())
                        .eq(ReleasePackageBundleEntity::getPlatformProfile, "DOUYIN_9X16"));
        assertThat(ep1Bundle.getBundleStatus()).isEqualTo("PACKAGED");

        governanceService.transition(projectId, TargetKinds.STORYBOARD_EPISODE, ep1.getId(),
                null, TargetGovernanceState.DRAFT, owner.getId(), "解锁分集", null, true);
        var szLease = SupervisionTestActor.as(owner.getId(), () -> leaseService.acquire(projectId,
                List.of(new TargetLeaseService.LeaseTarget(TargetKinds.STORYBOARD_EPISODE, ep1.getId())),
                "sz-holder", "disp-sz", 300, "test")).getFirst();
        assertThat(rawPost(ownerJwt,
                "/api/projects/" + projectId + "/supervision/phase4b/release/safe-zone-precheck",
                Map.of("episodeId", ep1.getId(), "platformProfile", "DOUYIN_9X16",
                        "masterVideoMediaId", portraitId)).statusCode()).isEqualTo(409);
        SupervisionTestActor.as(owner.getId(), () -> leaseService.release(projectId, szLease.leaseToken(), "sz-holder"));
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

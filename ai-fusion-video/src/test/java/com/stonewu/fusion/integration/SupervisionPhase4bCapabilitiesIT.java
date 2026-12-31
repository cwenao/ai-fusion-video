package com.stonewu.fusion.integration;

import java.util.Optional;
import org.mockito.Mockito;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import com.stonewu.fusion.service.supervision.SubtitleOcrVerifier;
import com.stonewu.fusion.service.supervision.AsrTranscriptVerifier;
import org.springframework.context.ApplicationContext;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.asset.AssetItem;
import com.stonewu.fusion.entity.project.Project;
import com.stonewu.fusion.entity.storyboard.Storyboard;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.storyboard.StoryboardScene;
import com.stonewu.fusion.entity.supervision.phase2b.EventOutboxEntity;
import com.stonewu.fusion.entity.supervision.phase2b.ShotRecipeEntity;
import com.stonewu.fusion.entity.supervision.phase3b.AutonomyGovernancePolicyEntity;
import com.stonewu.fusion.entity.system.User;
import com.stonewu.fusion.mapper.asset.AssetItemMapper;
import com.stonewu.fusion.mapper.asset.AssetMapper;
import com.stonewu.fusion.mapper.project.ProjectMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardEpisodeMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardSceneMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.EventOutboxMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.ShotRecipeMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.AutonomyGovernancePolicyMapper;
import com.stonewu.fusion.mapper.system.UserMapper;
import com.stonewu.fusion.security.TokenService;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.mcp.McpProjectCredentials;
import com.stonewu.fusion.service.media.MediaIntakeService;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.service.supervision.DecisionInboxService;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetGovernanceState;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
import com.stonewu.fusion.service.supervision.phase4b.AgentWorkbenchAndWorldContinuityService;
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
 * Phase 4B 真实容器端到端集成测试：
 * 真实 MySQL 8.4.6（Flyway .14 迁移）+ Redis 7.4.5 + 真实 FFmpeg/FFprobe + Java2D
 * + REST + Fusion MCP JSON-RPC + 跨项目 IDOR 403 + 4 线程冷启动并发防死锁验证。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SupervisionPhase4bCapabilitiesIT {
    @MockitoSpyBean AsrTranscriptVerifier speech;
    @MockitoSpyBean SubtitleOcrVerifier captions;
    @Autowired
    ApplicationContext context;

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
    ShotRecipeMapper shotRecipeMapper;
    @Autowired
    EventOutboxMapper eventOutboxMapper;
    @Autowired
    AutonomyGovernancePolicyMapper autonomyPolicyMapper;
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
    AgentWorkbenchAndWorldContinuityService workbenchService;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void fullPhase4bCapabilitiesEndToEndIdorAndConcurrency() throws Exception {
        User user = User.builder()
                .username("p4b-" + UUID.randomUUID().toString().substring(0, 8))
                .password("$2a$10$dummyhashedpasswordvalue000000000000000000000000000")
                .nickname("Phase4B Showrunner")
                .status(1)
                .build();
        userMapper.insert(user);
        String jwt = tokenService.createToken(user.getId(), user.getUsername(), null).getAccessToken();
        CanvasActor actor = new CanvasActor(user.getId(), null);

        Project projectA = Project.builder()
                .name("Phase4B 主项目").ownerType(1).ownerId(user.getId()).scope(2).status(1).version(0).build();
        projectMapper.insert(projectA);
        Long projectId = projectA.getId();

        Project projectB = Project.builder()
                .name("Phase4B 隔离项目").ownerType(1).ownerId(user.getId()).scope(2).status(1).version(0).build();
        projectMapper.insert(projectB);
        Long foreignProjectId = projectB.getId();

        Asset heroA = Asset.builder().userId(user.getId()).projectId(projectId).type("character").name("林风")
                .ownerType(1).ownerId(user.getId()).version(0).build();
        assetMapper.insert(heroA);
        AssetItem heroItemA = AssetItem.builder().assetId(heroA.getId()).name("林风夜行装").itemType("variant").version(0).build();
        assetItemMapper.insert(heroItemA);

        Asset foreignAsset = Asset.builder().userId(user.getId()).projectId(foreignProjectId).type("character").name("外域角色")
                .ownerType(1).ownerId(user.getId()).version(0).build();
        assetMapper.insert(foreignAsset);

        Storyboard boardA = Storyboard.builder()
                .projectId(projectId).title("分镜主档").ownerType(1).ownerId(user.getId()).version(0).build();
        storyboardMapper.insert(boardA);
        StoryboardEpisode ep1 = StoryboardEpisode.builder()
                .storyboardId(boardA.getId()).episodeNumber(1).title("雨夜反击").synopsis("林风夺回玉佩").version(0).build();
        storyboardEpisodeMapper.insert(ep1);
        StoryboardScene sc1 = StoryboardScene.builder()
                .storyboardId(boardA.getId()).episodeId(ep1.getId()).sceneNumber("S01").sceneHeading("天台").version(0).build();
        storyboardSceneMapper.insert(sc1);
        StoryboardItem shot1 = StoryboardItem.builder()
                .storyboardId(boardA.getId()).storyboardEpisodeId(ep1.getId()).storyboardSceneId(sc1.getId())
                .shotNumber("S1-1").duration(BigDecimal.valueOf(3.0)).content("林风开场急冲").dialogue("把东西还我！").version(0).build();
        StoryboardItem shot2 = StoryboardItem.builder()
                .storyboardId(boardA.getId()).storyboardEpisodeId(ep1.getId()).storyboardSceneId(sc1.getId())
                .shotNumber("S1-2").duration(BigDecimal.valueOf(4.5)).content("反派冷笑对峙").dialogue("你来晚了").videoLocked(true).version(0).build();
        storyboardItemMapper.insert(shot1);
        storyboardItemMapper.insert(shot2);

        Storyboard boardB = Storyboard.builder()
                .projectId(foreignProjectId).title("外域分镜").ownerType(1).ownerId(user.getId()).version(0).build();
        storyboardMapper.insert(boardB);
        StoryboardEpisode foreignEp = StoryboardEpisode.builder()
                .storyboardId(boardB.getId()).episodeNumber(1).title("外域第1集").version(0).build();
        storyboardEpisodeMapper.insert(foreignEp);

        // 创建真实托管 PNG（暖色基准 vs 冷色漂移）与真实 9:16 MP4（5 秒，供安全区预览 + 3 封面 + 3s 钩子实裁）
        Path warmPng = tempDir.resolve("golden-warm.png");
        Path coolPng = tempDir.resolve("ep5-cool.png");
        writeSolidPng(warmPng, 360, 640, new Color(220, 120, 40));
        writeSolidPng(coolPng, 360, 640, new Color(20, 75, 220));
        String warmMediaId = mediaIntakeService.result(
                warmPng, "golden-warm.png", "image/png", "p4b-warm-1", projectId,
                ResourceCommandContext.user(actor, null)).id();
        String coolMediaId = mediaIntakeService.result(
                coolPng, "ep5-cool.png", "image/png", "p4b-cool-1", projectId,
                ResourceCommandContext.user(actor, null)).id();
        String foreignMediaId = mediaIntakeService.result(
                warmPng, "foreign.png", "image/png", "p4b-for-1", foreignProjectId,
                ResourceCommandContext.user(actor, null)).id();

        Path sampleVideo = tempDir.resolve("master-9x16.mp4");
        mediaHelper.runFfmpeg(List.of(
                "-f", "lavfi", "-i", "testsrc2=s=360x640:r=15:d=5",
                "-f", "lavfi", "-i", "sine=frequency=440:duration=5",
                "-c:v", "libx264", "-preset", "veryfast", "-pix_fmt", "yuv420p",
                "-c:a", "aac", "-shortest",
                sampleVideo.toAbsolutePath().toString()), 60);
        String masterVideoId = mediaIntakeService.result(
                sampleVideo, "master-9x16.mp4", "video/mp4", "p4b-master-1", projectId,
                ResourceCommandContext.user(actor, null)).id();

        // 1. 验证 MCP tools/list 包含全部 16 个 Phase 4B 工具（兼容 Phase 4A/4B 合流后总数 >= 169）
        String mcpToken = mcpCredentials.issue(
                projectId.toString(), actor, "p4b-rw", McpProjectCredentials.READ_WRITE, 3600).token();
        JsonNode rpcTools = callMcpRpc(mcpToken, "tools/list", Map.of()).path("tools");
        assertThat(rpcTools.size()).isGreaterThanOrEqualTo(169);

        // 2. 死胡同记忆去重累加 + 精简工作台 checkout/租约互斥/门禁阻断/commit 释放
        JsonNode dead1 = restPost(jwt, "/api/projects/" + projectId + "/supervision/phase4b/dead-end/record",
                Map.of("action", "RECORD", "scopeTargetKey", "SHOT:" + shot1.getId(),
                        "stageCode", "VIDEO_PROMPT", "failedMutationSummary", "高速甩镜导致多手指",
                        "rejectionCode", "HAND_DEFORM", "avoidanceDirective", "改用中景慢推并追加手指保护词"));
        JsonNode dead2 = restPost(jwt, "/api/projects/" + projectId + "/supervision/phase4b/dead-end/record",
                Map.of("action", "RECORD", "scopeTargetKey", "SHOT:" + shot1.getId(),
                        "stageCode", "VIDEO_PROMPT", "failedMutationSummary", "高速甩镜导致多手指",
                        "rejectionCode", "HAND_DEFORM", "avoidanceDirective", "改用中景慢推并追加手指保护词"));
        assertThat(dead1.path("data").path("hitCount").asInt()).isEqualTo(1);
        assertThat(dead2.path("data").path("hitCount").asInt()).isEqualTo(2);

        JsonNode checkout = restPost(jwt, "/api/projects/" + projectId + "/supervision/phase4b/workbench/checkout",
                Map.of("stageCode", "VIDEO_PROMPT", "scopeTargetKey", "SHOT:" + shot1.getId(),
                        "holderId", "worker-a", "tokenBudget", 2400));
        long sessionId = checkout.path("data").path("id").asLong();
        String sessionsPath = "/api/projects/" + projectId + "/supervision/phase4b/workbench/sessions?holderId=";
        var sessions = restGet(jwt, sessionsPath + "worker-a").path("data");
        assertThat(sessions.at("/0/leaseIds")).isEqualTo(checkout.at("/data/leaseIds"));
        assertThat(sessions.findValue("leaseTokens")).isNull();
        assertThat(restGet(jwt, sessionsPath + "worker-b").path("data").size()).isZero();
        assertThat(checkout.path("data").path("curatedToolNames").size()).isBetween(10, 18);
        assertThat(checkout.path("data").path("compressedContext").path("deadEndAvoidances").size()).isGreaterThan(0);

        // 另一 Worker 争抢同一目标租约必须冲突
        HttpResponse<String> conflictResp = rawPost(jwt,
                "/api/projects/" + projectId + "/supervision/phase4b/workbench/checkout",
                Map.of("stageCode", "VIDEO_PROMPT", "scopeTargetKey", "SHOT:" + shot1.getId(),
                        "holderId", "worker-b"));
        assertThat(conflictResp.statusCode()).isEqualTo(409);

        // 未完成核对单提交必须被拦截
        HttpResponse<String> gateFailResp = rawPost(jwt,
                "/api/projects/" + projectId + "/supervision/phase4b/workbench/commit",
                Map.of("sessionId", sessionId, "holderId", "worker-a", "leaseTokens", checkout.at("/data/leaseTokens"), "completedGateCodes", List.of("PROMPT_8DIM_COMPLETE")));
        assertThat(gateFailResp.statusCode()).isEqualTo(409);

        new FormalShootFixture(context).prompt(projectId, shot1);
        JsonNode committed = restPost(jwt, "/api/projects/" + projectId + "/supervision/phase4b/workbench/commit",
                Map.of("sessionId", sessionId, "holderId", "worker-a", "leaseTokens", checkout.at("/data/leaseTokens"),
                        "completedGateCodes", List.of("PROMPT_8DIM_COMPLETE", "DEAD_END_CHECKED")));
        assertThat(committed.path("data").path("sessionStatus").asText()).isEqualTo("COMMITTED");

        // 3. 跨集世界状态结算与连续性 Gate 拦截穿帮
        String entityKey = "ASSET_ITEM:" + heroItemA.getId();
        restPost(jwt, "/api/projects/" + projectId + "/supervision/phase4b/world-state/delta",
                Map.of("episodeNo", 1, "entityKey", entityKey,
                        "entryLocationSceneCode", "S01_ROOF", "entryProps", List.of("玉佩", "折扇"),
                        "propLose", List.of("折扇"), "injuryUpdate", "LEFT_ARM_INJURED",
                        "locationMove", "S02_ALLEY"));
        // Ep2 ENTRY 违规复活折扇、痊愈伤势、瞬移回 S01_ROOF
        restPost(jwt, "/api/projects/" + projectId + "/supervision/phase4b/world-state/delta",
                Map.of("episodeNo", 2, "entityKey", entityKey,
                        "entryLocationSceneCode", "S01_ROOF", "entryInjuryStateTag", "HEALTHY",
                        "entryProps", List.of("玉佩", "折扇")));
        JsonNode gateBlocked = restPost(jwt,
                "/api/projects/" + projectId + "/supervision/phase4b/world-state/continuity-gate",
                Map.of("fromEpisodeNo", 1, "toEpisodeNo", 2));
        assertThat(gateBlocked.path("data").path("passed").asBoolean()).isFalse();
        List<String> violationCodes = new ArrayList<>();
        for (JsonNode v : gateBlocked.path("data").path("violations")) {
            violationCodes.add(v.path("violationCode").asText());
        }
        assertThat(violationCodes).contains("PROP_RESURRECTED", "INJURY_RESET", "LOCATION_TELEPORT");

        // 4. 初代黄金基准防漂移雷达触发熔断并停用自动驾驶策略
        JsonNode driftRes = restPost(jwt, "/api/projects/" + projectId + "/supervision/phase4b/golden-drift/evaluate",
                Map.of("episodeNo", 5, "baselineEpisodeNo", 1,
                        "baselineMediaId", warmMediaId, "candidateMediaId", coolMediaId,
                        "identityFeatureDrift", 0.65,
                        "dialogueLines", List.of("本少爷绝不低头", "兄弟们上"),
                        "forbiddenPhrases", List.of("本少爷", "兄弟们"),
                        "haltAutopilotOnTrip", true));
        assertThat(driftRes.path("data").path("alertLevel").asText()).isEqualTo("CIRCUIT_TRIP");
        assertThat(driftRes.path("data").path("autopilotHalted").asBoolean()).isTrue();
        assertThat(driftRes.path("data").path("paletteHistogramDrift").asDouble()).isGreaterThan(0.5);
        AutonomyGovernancePolicyEntity policy = autonomyPolicyMapper.selectOne(
                Wrappers.<AutonomyGovernancePolicyEntity>lambdaQuery()
                        .eq(AutonomyGovernancePolicyEntity::getProjectId, projectId));
        assertThat(policy).isNotNull();
        assertThat(policy.getEnabled()).isEqualTo(0);

        // 5. 十秒拍板简报三选一闭环
        DecisionInboxService.DecisionView pending = decisionInboxService.submit(
                projectId,
                new DecisionInboxService.SubmitDecisionRequest(
                        "EXCEPTION_ESCALATION", "REWORK_LIMIT", "S1-1 连续返修超限",
                        "手指轻微穿帮", TargetKinds.SHOT, shot1.getId(), null, Map.of(),
                        "DIRECTOR_AGENT", null, false),
                user.getId());
        JsonNode brief = restPost(jwt,
                "/api/projects/" + projectId + "/supervision/phase4b/executive-briefs/" + pending.id(),
                Map.of("forceRegenerate", true));
        assertThat(brief.path("data").path("optionCards").size()).isEqualTo(3);
        JsonNode chosen = restPost(jwt,
                "/api/projects/" + projectId + "/supervision/phase4b/executive-briefs/" + pending.id() + "/choose",
                Map.of("selectedOptionCode", "OPTION_A_SALVAGE", "note", "优先 L1 抢救"));
        assertThat(chosen.path("data").path("brief").path("selectedOptionCode").asText()).isEqualTo("OPTION_A_SALVAGE");
        assertThat(chosen.path("data").path("decision").path("status").asText()).isEqualTo("REJECTED");
        assertThat(chosen.path("data").path("createdPrescriptionId").asLong()).isGreaterThan(0);

        // 6. 全局导演手令 Dry-Run + 破锁保护 + 单事务批量执行 + 单条聚合 Outbox 事件
        governanceService.transition(projectId, TargetKinds.SHOT, shot2.getId(),
                null, TargetGovernanceState.LOCKED, user.getId(), "锁稿基线", null, true);
        var input = Map.of("directiveCode", "dir-ep1-tight", "rawDirectiveText",
                "第1集时长上限3.5秒；追加负向词:extra fingers");
        String draftPath = "/api/projects/" + projectId + "/supervision/phase4b/directives/";
        JsonNode dryRun = restPost(jwt, draftPath + "dry-run", input);
        assertThat(dryRun.path("data").hasNonNull("id")).isFalse();
        assertThat(rawPost(jwt, draftPath + "drafts", Map.of("request", input, "previewDigest", "stale")).statusCode())
                .isEqualTo(409);
        restPost(jwt, draftPath + "drafts", Map.of("request", input,
                "previewDigest", dryRun.at("/data/previewDigest")));
        assertThat(dryRun.path("data").path("lockedTargetBreakCount").asInt()).isEqualTo(1);
        assertThat(dryRun.path("data").path("estimatedDurationDeltaMs").asInt()).isEqualTo(-1000);

        // 未确认破锁必须拦截 409
        HttpResponse<String> lockFail = rawPost(jwt,
                "/api/projects/" + projectId + "/supervision/phase4b/directives/execute",
                Map.of("directiveCode", "dir-ep1-tight", "confirmBreakLocks", false));
        assertThat(lockFail.statusCode()).isEqualTo(409);

        JsonNode executed = restPost(jwt, "/api/projects/" + projectId + "/supervision/phase4b/directives/execute",
                Map.of("directiveCode", "dir-ep1-tight", "confirmBreakLocks", true, "propagateDirty", false));
        assertThat(executed.path("data").path("status").asText()).isEqualTo("EXECUTED");
        assertThat(executed.path("data").path("batchOverrideGrantId").asText()).startsWith("directive-");
        assertThat(storyboardItemMapper.selectById(shot2.getId()).getDuration()).isEqualByComparingTo("3.50");
        long dirEventCount = eventOutboxMapper.selectCount(Wrappers.<EventOutboxEntity>lambdaQuery()
                .eq(EventOutboxEntity::getProjectId, projectId)
                .eq(EventOutboxEntity::getEventType, Phase2bEventTypes.DIRECTOR_DIRECTIVE_EXECUTED));
        assertThat(dirEventCount).isEqualTo(1);

        // 7. 商业投放安全区预检 + 完整发行包（HUD 图 + 3 封面 + 3s 钩子导流片 MP4）
        // 回环测试音为正弦波，按两镜顺序独立给出语音和字幕识别回执。
        Mockito.doReturn(Optional.of("把东西还我！"), Optional.of("你来晚了")).when(speech)
                .transcribe(Mockito.any(), Mockito.anyLong(), Mockito.anyLong());
        Mockito.doReturn(new SubtitleOcrVerifier.Reading("把东西还我！", .99), new SubtitleOcrVerifier.Reading("你来晚了", .99))
                .when(captions).read(Mockito.any(), Mockito.anyLong(), Mockito.any());
        masterVideoId = SignedMasterFixture.render(context, projectId, ep1.getId(), masterVideoId, actor, 360, 640);
        JsonNode pkg = restPost(jwt, "/api/projects/" + projectId + "/supervision/phase4b/release/bundle-package",
                Map.of("episodeId", ep1.getId(), "platformProfile", "DOUYIN_9X16",
                        "masterVideoMediaId", masterVideoId, "coverTitle", "雨夜反击",
                        "hookDurationSec", 3.0, "sourceRunId", "run-p4b-1"));
        assertThat(pkg.path("data").path("aspectRatioMatched").asBoolean()).isTrue();
        assertThat(pkg.path("data").path("safeZonePreviewMediaId").asText()).isNotBlank();
        assertThat(pkg.path("data").path("coverCandidates").size()).isEqualTo(3);
        assertThat(pkg.path("data").path("hookTeaserMediaId").asText()).isNotBlank();
        assertThat(pkg.path("data").path("bundleStatus").asText()).isEqualTo("PACKAGED");
        assertThat(pkg.path("data").path("complianceManifest").path("hookTeaserDurationSec").asDouble())
                .isBetween(2.5, 3.2);
        assertThat(pkg.path("data").path("complianceManifest").path("complianceClean").asBoolean()).isTrue();

        // 8. 留存遥测回填 + 时间码归因回具体镜头并反写 ShotRecipe 权重
        ShotRecipeEntity recipe = ShotRecipeEntity.builder()
                .projectId(projectId).scope("PROJECT").title("急冲开场配方")
                .genreStyleTag("漫剧").sceneCategory("动作").framingScale("中景").cameraMotion("推镜")
                .promptSlotSkeletonJson("{}").refBindingPatternJson("[]").negativeGuardTermsJson("[]")
                .modelParamsJson("{}").reuseCount(1).approvedCount(1).rejectedCount(0)
                .winRateScore(BigDecimal.valueOf(0.6000)).active(1).createdBy(user.getId())
                .createTime(LocalDateTime.now()).updateTime(LocalDateTime.now()).build();
        shotRecipeMapper.insert(recipe);

        JsonNode curve = restPost(jwt, "/api/projects/" + projectId + "/supervision/phase4b/retention/telemetry",
                Map.of("episodeId", ep1.getId(), "platformProfile", "DOUYIN_9X16",
                        "sampleViews", 50000, "hook3sRetentionRate", 0.78, "completionRate", 0.42,
                        "paywallConversionRate", 0.09,
                        "timecodeBuckets", List.of(
                                Map.of("startMs", 0, "endMs", 3000, "retentionPct", 78),
                                Map.of("startMs", 3000, "endMs", 7000, "retentionPct", 60))));
        long telemetryId = curve.path("data").path("id").asLong();
        JsonNode attrs = restPost(jwt, "/api/projects/" + projectId + "/supervision/phase4b/retention/analyze",
                Map.of("telemetryId", telemetryId,
                        "shotRecipeBindings", Map.of(String.valueOf(shot1.getId()), recipe.getId()),
                        "writeBackRecipeWeights", true));
        assertThat(attrs.path("data").size()).isEqualTo(2);
        assertThat(attrs.path("data").get(1).path("attributionClass").asText()).isEqualTo("DROP_OFF_SPIKE");
        assertThat(shotRecipeMapper.selectById(recipe.getId()).getWinRateScore().doubleValue()).isGreaterThan(0.60);

        JsonNode playbook = restGet(jwt, "/api/projects/" + projectId + "/supervision/phase4b/retention/playbook");
        assertThat(playbook.path("data").path("dropOffSpikeCount").asInt()).isEqualTo(1);

        // 9. 全读写跨项目 IDOR 403 拦截
        assertThat(rawPost(jwt, "/api/projects/" + projectId + "/supervision/phase4b/workbench/checkout",
                Map.of("stageCode", "SCRIPT", "scopeTargetKey", "ASSET:" + foreignAsset.getId(), "holderId", "attacker")).statusCode())
                .isEqualTo(403);
        assertThat(rawPost(jwt, "/api/projects/" + projectId + "/supervision/phase4b/release/safe-zone-precheck",
                Map.of("episodeId", foreignEp.getId(), "platformProfile", "DOUYIN_9X16", "masterVideoMediaId", masterVideoId)).statusCode())
                .isEqualTo(403);
        assertThat(rawPost(jwt, "/api/projects/" + projectId + "/supervision/phase4b/release/safe-zone-precheck",
                Map.of("episodeId", ep1.getId(), "platformProfile", "DOUYIN_9X16", "masterVideoMediaId", foreignMediaId)).statusCode())
                .isEqualTo(403);
        assertThat(rawGet(jwt, "/api/projects/" + projectId + "/supervision/phase4b/release/bundles?episodeId=" + foreignEp.getId()).statusCode())
                .isEqualTo(403);
        assertThat(rawPost(jwt, "/api/projects/" + foreignProjectId + "/supervision/phase4b/executive-briefs/" + pending.id(),
                Map.of("forceRegenerate", false)).statusCode())
                .isEqualTo(403);
        assertThat(rawPost(jwt, "/api/projects/" + foreignProjectId + "/supervision/phase4b/directives/execute",
                Map.of("directiveCode", "dir-ep1-tight", "confirmBreakLocks", true)).statusCode())
                .isEqualTo(403);
        assertThat(rawPost(jwt, "/api/projects/" + foreignProjectId + "/supervision/phase4b/retention/analyze",
                Map.of("telemetryId", telemetryId)).statusCode())
                .isEqualTo(403);

        // 10. 4 线程并发冷启动与行锁防死锁验证
        ExecutorService pool = Executors.newFixedThreadPool(4);
        CountDownLatch ready = new CountDownLatch(4);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            futures.add(pool.submit(() -> {
                ready.countDown();
                go.await();
                workbenchService.recordDeadEndMemory(projectId,
                        new AgentWorkbenchAndWorldContinuityService.DeadEndMemoryRequest(
                                "RECORD", "SHOT:" + shot2.getId(), "VIDEO_PROMPT",
                                "concurrent-sig-001", "并发写入测试", "CONC_TEST", "避免并发撞锁", true));
                workbenchService.applyWorldStateDelta(projectId,
                        new AgentWorkbenchAndWorldContinuityService.WorldStateDeltaRequest(
                                3, entityKey, null, null, null, null, null,
                                null, null, List.of("线索" + idx), null, null, null, null, false),
                        user.getId());
                return null;
            }));
        }
        assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
        go.countDown();
        for (Future<?> f : futures) {
            f.get(30, TimeUnit.SECONDS);
        }
        pool.shutdownNow();
        var concurrentDead = workbenchService.listDeadEndMemories(projectId, "SHOT:" + shot2.getId(), "VIDEO_PROMPT", true);
        assertThat(concurrentDead).hasSize(1);
        assertThat(concurrentDead.getFirst().hitCount()).isEqualTo(4);
    }

    private void writeSolidPng(Path out, int w, int h, Color color) throws Exception {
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

    private JsonNode restGet(String jwt, String path) throws Exception {
        HttpResponse<String> resp = rawGet(jwt, path);
        assertThat(resp.statusCode()).as("GET %s body=%s", path, resp.body()).isEqualTo(200);
        JsonNode root = mapper.readTree(resp.body());
        assertThat(root.path("code").asInt()).as("GET %s body=%s", path, resp.body()).isEqualTo(0);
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

    private HttpResponse<String> rawGet(String jwt, String path) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .GET()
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

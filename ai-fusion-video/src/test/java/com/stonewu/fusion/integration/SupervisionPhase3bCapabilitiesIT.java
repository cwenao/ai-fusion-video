package com.stonewu.fusion.integration;

import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import com.stonewu.fusion.service.supervision.runtime.ExecutionPrincipal;
import org.springframework.context.ApplicationContext;
import com.stonewu.fusion.service.supervision.ApprovalDependencyDigestService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.project.Project;
import com.stonewu.fusion.entity.storyboard.Storyboard;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.storyboard.StoryboardScene;
import com.stonewu.fusion.entity.supervision.phase2a.TimelineManifestEntity;
import com.stonewu.fusion.entity.supervision.phase2b.EventOutboxEntity;
import com.stonewu.fusion.entity.supervision.phase3b.ModelCapabilityProfileEntity;
import com.stonewu.fusion.entity.system.User;
import com.stonewu.fusion.mapper.asset.AssetMapper;
import com.stonewu.fusion.mapper.project.ProjectMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardEpisodeMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardSceneMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.TimelineManifestMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.EventOutboxMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.ModelCapabilityProfileMapper;
import com.stonewu.fusion.mapper.system.UserMapper;
import com.stonewu.fusion.security.TokenService;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.mcp.McpProjectCredentials;
import com.stonewu.fusion.service.media.MediaIntakeService;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetGovernanceState;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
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
import java.awt.image.BufferedImage;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 3B 端到端全栈与并发集成测试：
 * 真实 MySQL 8.4.6（Flyway 从 V1.1.4.4.10 迁移执行 V1.1.4.4.12）+ Redis 7.4.5
 * + 真实 FFmpeg/FFprobe B 级 2.5D 微动渲染 + REST + Fusion MCP JSON-RPC + 8 线程 DAG 并发领活与跨集熔断。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SupervisionPhase3bCapabilitiesIT {
    @Autowired
    ApplicationContext approvalContext;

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
    TimelineManifestMapper manifestMapper;
    @Autowired
    ModelCapabilityProfileMapper modelProfileMapper;
    @Autowired
    EventOutboxMapper outboxMapper;
    @Autowired
    TokenService tokenService;
    @Autowired
    MediaIntakeService mediaIntakeService;
    @Autowired
    McpProjectCredentials mcpCredentials;
    @Autowired
    TargetGovernanceService governanceService;
    @Autowired
    SeasonBatchDagAndCircuitBreakerService seasonDagService;
    @Autowired
    ObjectMapper objectMapper;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void fullPhase3bEndToEndWithRealFfmpegConcurrencyAndCrossProjectIsolation() throws Exception {
        // 0) 校验 Flyway V1.1.4.4.12 种子画像已就绪
        List<ModelCapabilityProfileEntity> defaults = modelProfileMapper.selectList(
                Wrappers.<ModelCapabilityProfileEntity>lambdaQuery()
                        .eq(ModelCapabilityProfileEntity::getProjectId, 0L));
        assertThat(defaults).hasSize(6);

        // 1) 准备两个隔离项目与测试数据
        User user = User.builder()
                .username("p3b_" + UUID.randomUUID().toString().substring(0, 8))
                .password("$2a$10$dummyhashedpasswordvalue000000000000000000000000000")
                .nickname("Phase3B 总导演")
                .status(1)
                .build();
        userMapper.insert(user);
        String jwt = tokenService.createToken(user.getId(), user.getUsername(), null).getAccessToken();
        CanvasActor actor = new CanvasActor(user.getId(), null);

        Project projectA = Project.builder()
                .ownerType(1).ownerId(user.getId()).scope(2).name("P3B-A").status(1).version(0).build();
        projectA.setCreateTime(LocalDateTime.now());
        projectA.setUpdateTime(LocalDateTime.now());
        projectMapper.insert(projectA);
        Project projectB = Project.builder()
                .ownerType(1).ownerId(user.getId()).scope(2).name("P3B-B").status(1).version(0).build();
        projectB.setCreateTime(LocalDateTime.now());
        projectB.setUpdateTime(LocalDateTime.now());
        projectMapper.insert(projectB);

        Asset sharedHeroAsset = Asset.builder()
                .userId(user.getId()).projectId(projectA.getId()).name("林墨").type("character")
                .ownerType(1).ownerId(user.getId()).version(0).build();
        assetMapper.insert(sharedHeroAsset);
        Asset otherAsset = Asset.builder()
                .userId(user.getId()).projectId(projectA.getId()).name("独角配角").type("character")
                .ownerType(1).ownerId(user.getId()).version(0).build();
        assetMapper.insert(otherAsset);
        Asset foreignAssetB = Asset.builder()
                .userId(user.getId()).projectId(projectB.getId()).name("B项目资产").type("character")
                .ownerType(1).ownerId(user.getId()).version(0).build();
        assetMapper.insert(foreignAssetB);

        Storyboard boardA = Storyboard.builder()
                .projectId(projectA.getId()).title("Board A").ownerType(1).ownerId(user.getId()).version(0).build();
        storyboardMapper.insert(boardA);
        StoryboardEpisode ep1 = StoryboardEpisode.builder()
                .storyboardId(boardA.getId()).episodeNumber(1).title("E1").version(0).build();
        episodeMapper.insert(ep1);
        StoryboardScene sc1 = StoryboardScene.builder()
                .storyboardId(boardA.getId()).episodeId(ep1.getId()).sceneNumber("1-1")
                .sceneHeading("1-1 雨夜街头").version(0).build();
        sceneMapper.insert(sc1);

        StoryboardItem shotS = StoryboardItem.builder()
                .storyboardId(boardA.getId()).storyboardEpisodeId(ep1.getId()).storyboardSceneId(sc1.getId())
                .shotNumber("1-1").sortOrder(0).content("开场爆发追逐").duration(BigDecimal.valueOf(3.5)).version(0).build();
        shotMapper.insert(shotS);
        StoryboardItem shotB = StoryboardItem.builder()
                .storyboardId(boardA.getId()).storyboardEpisodeId(ep1.getId()).storyboardSceneId(sc1.getId())
                .shotNumber("1-2").sortOrder(3).content("桌面信封空镜特写").duration(BigDecimal.valueOf(2.5)).version(0).build();
        shotMapper.insert(shotB);

        Storyboard boardB = Storyboard.builder()
                .projectId(projectB.getId()).title("Board B").ownerType(1).ownerId(user.getId()).version(0).build();
        storyboardMapper.insert(boardB);
        StoryboardItem shotForeignB = StoryboardItem.builder()
                .storyboardId(boardB.getId()).shotNumber("B-1").sortOrder(0).content("Foreign").version(0).build();
        shotMapper.insert(shotForeignB);

        // 入库测试静态 PNG 媒体（A 与 B 各一张）
        Path pngA = tempDir.resolve("still_a.png");
        BufferedImage imgA = new BufferedImage(320, 180, BufferedImage.TYPE_INT_RGB);
        var gA = imgA.createGraphics();
        gA.setColor(new Color(40, 110, 180));
        gA.fillRect(0, 0, 320, 180);
        gA.dispose();
        ImageIO.write(imgA, "png", pngA.toFile());
        String mediaIdA = mediaIntakeService.result(
                pngA, "still_a.png", "image/png", "req-a-" + UUID.randomUUID(),
                projectA.getId(), ResourceCommandContext.user(actor, null)).id();

        Path pngB = tempDir.resolve("still_b.png");
        ImageIO.write(imgA, "png", pngB.toFile());
        String mediaIdB = mediaIntakeService.result(
                pngB, "still_b.png", "image/png", "req-b-" + UUID.randomUUID(),
                projectB.getId(), ResourceCommandContext.user(actor, null)).id();

        // 签发 MCP 读写凭证
        var createdCred = mcpCredentials.issue(
                projectA.getId().toString(), actor, "p3b-rw", McpProjectCredentials.READ_WRITE, 3600);
        String mcpToken = createdCred.token();
        String baseA = "http://127.0.0.1:" + port + "/api/projects/" + projectA.getId() + "/supervision/phase3b";

        // 2) 模块 3B-1：S 级与 B 级分类路由 + 胜率反馈项目隔离 + 真实 FFmpeg 2.5D 微动渲染
        JsonNode routeS = callMcp(mcpToken, "fusion_shot_tier_classify_and_route", Map.of(
                "projectId", String.valueOf(projectA.getId()),
                "requestId", "r-s-1",
                "shotId", String.valueOf(shotS.getId()),
                "shotSequenceIndex", 1,
                "firstFrameMediaId", mediaIdA,
                "lastFrameMediaId", mediaIdA));
        assertThat(routeS.path("ok").asBoolean()).isTrue();
        assertThat(routeS.path("data").path("plan").path("shotTier").asText()).isEqualTo("S_HERO");
        assertThat(routeS.path("data").path("plan").path("tournamentBranchCount").asInt()).isEqualTo(3);

        JsonNode outcomeRes = callMcp(mcpToken, "fusion_shot_route_report_outcome", Map.of(
                "projectId", String.valueOf(projectA.getId()),
                "requestId", "r-out-1",
                "shotId", String.valueOf(shotS.getId()),
                "outcomeCode", "TIMEOUT"));
        assertThat(outcomeRes.path("ok").asBoolean()).isTrue();
        assertThat(outcomeRes.path("data").path("fellBack").asBoolean()).isTrue();
        // 平台全局 project_id = 0 默认画像不得被单项目反馈污染
        ModelCapabilityProfileEntity untouchedGlobal = modelProfileMapper.selectOne(
                Wrappers.<ModelCapabilityProfileEntity>lambdaQuery()
                        .eq(ModelCapabilityProfileEntity::getProjectId, 0L)
                        .eq(ModelCapabilityProfileEntity::getModelCode,
                                routeS.path("data").path("plan").path("selectedModelCode").asText())
                        .last("LIMIT 1"));
        assertThat(untouchedGlobal.getAttemptCount()).isZero();

        new FormalShootFixture(approvalContext).prepare(projectA.getId(), ep1.getId(), user.getId(),
                null, List.of(shotB.getId()), null, true);
        JsonNode render25d = callMcp(mcpToken, "fusion_shot_b_tier_25d_render", Map.of(
                "projectId", String.valueOf(projectA.getId()),
                "requestId", "r-25d-1",
                "shotId", String.valueOf(shotB.getId()),
                "stillImageMediaId", mediaIdA,
                "motionPreset", "SLOW_PUSH_IN",
                "durationSec", 2.0,
                "width", 320,
                "height", 180,
                "fps", 12,
                "writeBackToShot", true));
        assertThat(render25d.path("ok").asBoolean()).as("2.5D render failed: %s", render25d).isTrue();
        String renderedMediaId = render25d.path("data").path("renderedMediaId").asText();
        assertThat(renderedMediaId).isNotBlank();
        StoryboardItem reloadedShotB = shotMapper.selectById(shotB.getId());
        assertThat(reloadedShotB.getGeneratedVideoUrl()).isEqualTo(MediaReference.of(renderedMediaId));

        // 跨项目 IDOR 拦截：用项目 A 路由访问项目 B 镜头与项目 B 媒体 -> 403
        HttpResponse<String> idorShotResp = postJson(baseA + "/router/classify-and-route", jwt,
                Map.of("shotId", shotForeignB.getId()));
        assertThat(idorShotResp.statusCode()).isEqualTo(403);
        HttpResponse<String> idorMediaResp = postJson(baseA + "/router/render-25d", jwt,
                Map.of("shotId", shotB.getId(), "stillImageMediaId", mediaIdB, "motionPreset", "SLOW_PUSH_IN"));
        assertThat(idorMediaResp.statusCode()).isEqualTo(403);

        // 3) 模块 3B-2：VLM 审美校准红牌 + 分级自动驾驶联动签收与 Outbox + 看片室时间码反查派单
        JsonNode tasteRec = callMcp(mcpToken, "fusion_taste_calibration_record", Map.of(
                "projectId", String.valueOf(projectA.getId()),
                "requestId", "r-taste-1",
                "targetKind", "shot",
                "targetId", String.valueOf(shotS.getId()),
                "humanOverrideType", "REJECT_FALSE_PASS",
                "tasteDimension", "CHARACTER_FACE_TEXTURE",
                "tasteTag", "PLASTIC_OVER_SMOOTH_FACE",
                "scorePenaltyOrBoost", -18,
                "directorNote", "严禁塑料过度磨皮质感"));
        assertThat(tasteRec.path("ok").asBoolean()).isTrue();

        JsonNode blockedGate = callMcp(mcpToken, "fusion_autonomy_gate_evaluate", Map.of(
                "projectId", String.valueOf(projectA.getId()),
                "requestId", "r-auto-blocked",
                "targetKind", "shot",
                "targetId", String.valueOf(shotB.getId()),
                "shotTier", "B_TRANSITION",
                "rawVlmScore", 92,
                "deterministicGatePassed", true,
                "matchedTasteTags", List.of("PLASTIC_OVER_SMOOTH_FACE")));
        assertThat(blockedGate.path("ok").asBoolean()).isTrue();
        assertThat(blockedGate.path("data").path("decision").path("verdict").asText())
                .isEqualTo("ESCALATED_TASTE_CONFLICT");

        String currentSource = Phase2aManagedMediaHelper.shotVideoReference(shotMapper.selectById(shotB.getId()));
        String reviewedMedia = approvalContext.getBean(Phase2aManagedMediaHelper.class)
                .normalizeAndVerifyProjectMedia(projectA.getId(), currentSource);
        BlindLabelFixture.calibrate(approvalContext, projectA.getId(), shotB.getId(), reviewedMedia, actor);
        var reviewed = dependencies.target(projectA.getId(), "shot", shotB.getId());
        JsonNode approvedGate = callMcp(mcpToken, "fusion_autonomy_gate_evaluate", Map.of(
                "projectId", String.valueOf(projectA.getId()),
                "requestId", "r-auto-ok",
                "targetVersion", reviewed.targetVersion(),
                "dependencyDigest", reviewed.dependencyDigest(),
                "targetKind", "shot",
                "targetId", String.valueOf(shotB.getId()),
                "shotTier", "B_TRANSITION",
                "rawVlmScore", 88,
                "deterministicGatePassed", true));
        assertThat(approvedGate.path("ok").asBoolean()).isTrue();
        assertThat(approvedGate.path("data").path("decision").path("autoApproved").asBoolean()).isTrue();
        assertThat(governanceService.getSnapshot(projectA.getId(), TargetKinds.SHOT, shotB.getId()).state())
                .isEqualTo(TargetGovernanceState.APPROVED.name());
        long autoEvents = outboxMapper.selectCount(Wrappers.<EventOutboxEntity>lambdaQuery()
                .eq(EventOutboxEntity::getProjectId, projectA.getId())
                .eq(EventOutboxEntity::getEventType, Phase2bEventTypes.AUTONOMY_AUTO_APPROVED));
        assertThat(autoEvents).isGreaterThanOrEqualTo(1);

        // 看片室时间码反查派单
        TimelineManifestEntity manifest = TimelineManifestEntity.builder()
                .projectId(projectA.getId())
                .episodeId(ep1.getId())
                .scopeKey("EP:" + ep1.getId())
                .title("EP1 粗剪")
                .fps(24).width(320).height(180)
                .videoClipsJson("[]")
                .timecodeMapJson("[{\"clipIndex\":0,\"shotId\":" + shotS.getId()
                        + ",\"shotNumber\":\"1-1\",\"sceneId\":" + sc1.getId()
                        + ",\"startSec\":0.0,\"endSec\":3.5,\"durationSec\":3.5,\"transitionMode\":\"SCENE_HARD_CUT\"},"
                        + "{\"clipIndex\":1,\"shotId\":" + shotB.getId()
                        + ",\"shotNumber\":\"1-2\",\"sceneId\":" + sc1.getId()
                        + ",\"startSec\":3.5,\"endSec\":6.0,\"durationSec\":2.5,\"transitionMode\":\"SCENE_HARD_CUT\"}]")
                .totalDurationSec(BigDecimal.valueOf(6.0))
                .build();
        var approvedManifest = manifestMapper.selectOne(Wrappers.<TimelineManifestEntity>lambdaQuery()
                .eq(TimelineManifestEntity::getProjectId, projectA.getId())
                .eq(TimelineManifestEntity::getScopeKey, manifest.getScopeKey()));
        manifest.setId(approvedManifest.getId());
        manifestMapper.updateById(manifest);

        HttpResponse<String> screenActionResp = postJson(baseA + "/screening/actions", jwt, Map.of(
                "episodeId", ep1.getId(),
                "manifestId", manifest.getId(),
                "episodeTimecodeMs", 4200,
                "actionType", "ROUTE_REPAIR",
                "directorComment", "修手部穿帮"));
        assertThat(screenActionResp.statusCode()).isEqualTo(200);
        JsonNode actionData = objectMapper.readTree(screenActionResp.body()).path("data");
        assertThat(actionData.path("resolvedShotId").asLong()).isEqualTo(shotB.getId());
        assertThat(actionData.path("shotRelativeMs").asLong()).isEqualTo(700L);
        assertThat(actionData.path("repairPrescription").path("id").asLong()).isPositive();

        // 4) 模块 3B-3：整季 Dry-Run + 8 线程并发领活 + 跨集血缘实时熔断与恢复
        JsonNode dryRunRes = callMcp(mcpToken, "fusion_season_batch_dry_run", Map.of(
                "projectId", String.valueOf(projectA.getId()),
                "requestId", "r-dry-1",
                "episodeNumbers", List.of(1, 2, 3, 4)));
        assertThat(dryRunRes.path("ok").asBoolean()).isTrue();
        assertThat(dryRunRes.path("data").path("report").path("totalEpisodes").asInt()).isEqualTo(4);

        SeasonBatchDagAndCircuitBreakerService.SeasonBatchView batch = seasonDagService.createAndStartBatch(
                projectA.getId(),
                new SeasonBatchDagAndCircuitBreakerService.CreateBatchRequest(
                        "S1-CONC", "并发验收批次", List.of(1, 2, 3, 4), 2, 5000, "BALANCED_SHOWRUNNER",
                        Map.of(
                                "1", List.of(sharedHeroAsset.getId()),
                                "2", List.of(sharedHeroAsset.getId()),
                                "3", List.of(sharedHeroAsset.getId()),
                                "4", List.of(otherAsset.getId())),
                        240));
        Long rootNodeId = batch.nodes().stream()
                .filter(n -> n.episodeNumber() == 0)
                .findFirst().orElseThrow().id();
        var principal = new ExecutionPrincipal(user.getId(), null, null);
        var rootClaim = seasonDagService.claimNextReadyNode(projectA.getId(), batch.id(), "director",
                principal, null, null);
        assertThat(rootClaim.node().id()).isEqualTo(rootNodeId);
        seasonDagService.completeDagNode(projectA.getId(), batch.id(), rootNodeId,
                new SeasonBatchDagAndCircuitBreakerService.CompleteNodeRequest("SUCCEEDED", 0, null, "director",
                        rootClaim.attempt(), rootClaim.leaseToken(), rootClaim.runEpoch()), principal);

        // 8 线程同时抢占 READY 节点（maxParallelEpisodes = 2）-> 仅 2 个不同集数节点能成功领活，零重复分配
        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch startLatch = new CountDownLatch(1);
        List<Future<SeasonBatchDagAndCircuitBreakerService.ClaimNodeResult>> futures = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            final String workerId = "worker-" + i;
            futures.add(pool.submit(() -> {
                startLatch.await();
                return seasonDagService.claimNextReadyNode(projectA.getId(), batch.id(), workerId, principal, null, null);
            }));
        }
        startLatch.countDown();
        Set<Long> claimedIds = new HashSet<>();
        int claimedCount = 0;
        for (var f : futures) {
            var res = f.get(15, TimeUnit.SECONDS);
            if (res.claimed()) {
                claimedCount++;
                assertThat(claimedIds.add(res.node().id())).isTrue();
            }
        }
        pool.shutdownNow();
        assertThat(claimedCount).isEqualTo(2);

        // 跨集血缘实时熔断：第 1 集将 sharedHeroAsset 标脏 -> 第 2/3 集节点冻结，第 4 集独立资产不受影响
        var tripped = seasonDagService.tripCircuitBreaker(
                projectA.getId(), batch.id(),
                new SeasonBatchDagAndCircuitBreakerService.TripCircuitRequest(
                        1, TargetKinds.ASSET, sharedHeroAsset.getId(), "主角服装设定调整", true),
                user.getId());
        assertThat(tripped.affectedEpisodeNumbers()).containsExactlyInAnyOrder(2, 3);
        assertThat(tripped.preventedWasteUnits()).isPositive();

        SeasonBatchDagAndCircuitBreakerService.SeasonBatchView afterTrip =
                seasonDagService.getBatch(projectA.getId(), batch.id());
        assertThat(afterTrip.status()).isEqualTo("CIRCUIT_BROKEN");
        assertThat(afterTrip.nodes().stream()
                .filter(n -> n.episodeNumber() == 4 && "EP_SCRIPT_STORYBOARD".equals(n.stageCode()))
                .findFirst().orElseThrow().status())
                .isEqualTo("READY");

        // DIRTY 期间拒绝解冻（409）
        HttpResponse<String> blockedRecover = postJson(
                baseA + "/season/batches/" + batch.id() + "/circuit/recover", jwt,
                Map.of("circuitEventId", tripped.id(), "reason", "premature"));
        assertThat(blockedRecover.statusCode()).isEqualTo(409);

        // 恢复资产状态后成功解冻并写入 CROSS_EPISODE_CIRCUIT_RECOVERED 事件
        var govSnap = governanceService.getSnapshot(projectA.getId(), TargetKinds.ASSET, sharedHeroAsset.getId());
        governanceService.transition(projectA.getId(), TargetKinds.ASSET, sharedHeroAsset.getId(),
                govSnap.version(), TargetGovernanceState.APPROVED, user.getId(), "重新定妆签收", null, true);

        var recovered = seasonDagService.recoverCircuitBreaker(
                projectA.getId(), batch.id(),
                new SeasonBatchDagAndCircuitBreakerService.RecoverCircuitRequest(tripped.id(), "定妆已签收"),
                user.getId());
        assertThat(recovered.status()).isEqualTo("RECOVERED");

        long tripEvents = outboxMapper.selectCount(Wrappers.<EventOutboxEntity>lambdaQuery()
                .eq(EventOutboxEntity::getProjectId, projectA.getId())
                .eq(EventOutboxEntity::getEventType, Phase2bEventTypes.CROSS_EPISODE_CIRCUIT_TRIPPED));
        long recEvents = outboxMapper.selectCount(Wrappers.<EventOutboxEntity>lambdaQuery()
                .eq(EventOutboxEntity::getProjectId, projectA.getId())
                .eq(EventOutboxEntity::getEventType, Phase2bEventTypes.CROSS_EPISODE_CIRCUIT_RECOVERED));
        assertThat(tripEvents).isGreaterThanOrEqualTo(1);
        assertThat(recEvents).isGreaterThanOrEqualTo(1);
    }

    private JsonNode callMcp(String token, String toolName, Map<String, Object> args) throws Exception {
        String body = objectMapper.writeValueAsString(Map.of(
                "jsonrpc", "2.0",
                "id", UUID.randomUUID().toString(),
                "method", "tools/call",
                "params", Map.of("name", toolName, "arguments", args)));
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/mcp"))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .header(HttpHeaders.ACCEPT, "application/json, text/event-stream")
                .header("MCP-Protocol-Version", "2025-06-18")
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).isEqualTo(200);
        return objectMapper.readTree(resp.body()).at("/result/structuredContent");
    }

    private HttpResponse<String> postJson(String url, String jwt, Object payload) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(payload)))
                .build();
        return http.send(req, HttpResponse.BodyHandlers.ofString());
    }
}

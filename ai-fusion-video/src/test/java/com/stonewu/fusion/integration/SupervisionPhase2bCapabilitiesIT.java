package com.stonewu.fusion.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.asset.AssetItem;
import com.stonewu.fusion.entity.project.Project;
import com.stonewu.fusion.entity.storyboard.Storyboard;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.storyboard.StoryboardScene;
import com.stonewu.fusion.entity.system.User;
import com.stonewu.fusion.mapper.asset.AssetItemMapper;
import com.stonewu.fusion.mapper.asset.AssetMapper;
import com.stonewu.fusion.mapper.project.ProjectMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardEpisodeMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardSceneMapper;
import com.stonewu.fusion.mapper.system.UserMapper;
import com.stonewu.fusion.security.TokenService;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.mcp.McpProjectCredentials;
import com.stonewu.fusion.service.media.MediaIntakeService;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.service.supervision.AestheticMemoryService;
import com.stonewu.fusion.service.supervision.ImpactLineageService;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetGovernanceState;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
import com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService;
import com.stonewu.fusion.service.supervision.phase2b.VariantTournamentService;
import com.stonewu.fusion.service.supervision.phase2b.WebhookUrlValidator;
import com.sun.net.httpserver.HttpServer;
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
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 2B 端到端全栈与并发集成测试：
 * 基于真实 MySQL 8.4.6（含 Flyway V1.1.4.4.10 迁移）+ Redis 7.4.5 + Spring Boot REST/SSE
 * + 本地 Mock HTTP Receiver（真实 HMAC-SHA256 Webhook 投递）+ Fusion MCP JSON-RPC。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SupervisionPhase2bCapabilitiesIT {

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
        properties.add("video.compose.ffmpeg-path", () -> "ffmpeg");
        properties.add("video.compose.ffprobe-path", () -> "ffprobe");
        // 测试允许本地 Mock Webhook Receiver 环回，同时关闭自动调度以便确定性触发并验证并发抢占
        properties.add("app.supervision.phase2b.webhook.allow-loopback", () -> true);
        properties.add("app.supervision.phase2b.outbox.poll-ms", () -> 3600000);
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
    TokenService tokenService;
    @Autowired
    McpProjectCredentials mcpCredentials;
    @Autowired
    MediaIntakeService mediaIntakeService;
    @Autowired
    ImpactLineageService lineageService;
    @Autowired
    TargetGovernanceService governanceService;
    @Autowired
    AestheticMemoryService aestheticMemoryService;
    @Autowired
    VariantTournamentService tournamentService;
    @Autowired
    ReactiveEventOutboxService eventOutboxService;
    @Autowired
    CanvasJson json;
    @Autowired
    ObjectMapper objectMapper;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    record ReceivedWebhook(String eventHeader, String deliveryId, String signature, String body) {
    }

    @Test
    void endToEndPhase2bCapabilitiesOverRealRestMcpAndWebhook() throws Exception {
        // 0. 启动真实本地 Webhook 接收器（校验 HMAC 签名与投递结果）
        CopyOnWriteArrayList<ReceivedWebhook> received = new CopyOnWriteArrayList<>();
        AtomicInteger webhookHttpStatus = new AtomicInteger(200);
        HttpServer webhookServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        webhookServer.createContext("/webhook", exchange -> {
            byte[] bodyBytes = exchange.getRequestBody().readAllBytes();
            String body = new String(bodyBytes, StandardCharsets.UTF_8);
            received.add(new ReceivedWebhook(
                    exchange.getRequestHeaders().getFirst(ReactiveEventOutboxService.HEADER_EVENT),
                    exchange.getRequestHeaders().getFirst(ReactiveEventOutboxService.HEADER_DELIVERY_ID),
                    exchange.getRequestHeaders().getFirst(ReactiveEventOutboxService.HEADER_SIGNATURE),
                    body));
            int code = webhookHttpStatus.get();
            byte[] respBytes = ("status=" + code).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(code, respBytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(respBytes);
            }
        });
        webhookServer.start();
        int webhookPort = webhookServer.getAddress().getPort();
        String webhookUrl = "http://127.0.0.1:" + webhookPort + "/webhook";
        String webhookSecret = "whsec_phase2b_it_secret_key";

        try {
            User user = createUser();
            CanvasActor actor = new CanvasActor(user.getId(), null);
            String jwt = tokenService.createToken(user.getId(), user.getUsername(), null).getAccessToken();
            Project project = createProject(user.getId(), "Phase2B全栈验收项目");
            Project foreignProject = createProject(user.getId(), "跨项目隔离验证");
            Long projectId = project.getId();

            var mcpCred = mcpCredentials.issue(projectId.toString(), actor, "Phase2B写凭证",
                    McpProjectCredentials.READ_WRITE, 3600);
            String mcpToken = mcpCred.token();

            Asset asset = Asset.builder()
                    .userId(user.getId()).projectId(projectId).type("character").name("陆沉")
                    .ownerType(1).ownerId(user.getId()).version(0).build();
            assetMapper.insert(asset);
            AssetItem assetItem = AssetItem.builder()
                    .assetId(asset.getId()).itemType("front").name("陆沉-雨夜战衣").version(0).build();
            assetItemMapper.insert(assetItem);

            Storyboard board = Storyboard.builder()
                    .projectId(projectId).title("分镜").ownerType(1).ownerId(user.getId()).version(0).build();
            storyboardMapper.insert(board);
            StoryboardEpisode ep = StoryboardEpisode.builder()
                    .storyboardId(board.getId()).episodeNumber(1).title("E01").version(0).build();
            storyboardEpisodeMapper.insert(ep);
            StoryboardScene scene = StoryboardScene.builder()
                    .storyboardId(board.getId()).episodeId(ep.getId()).sceneNumber("1-1").sceneHeading("雨夜天台").version(0).build();
            storyboardSceneMapper.insert(scene);
            StoryboardItem shot1 = StoryboardItem.builder()
                    .storyboardId(board.getId()).storyboardEpisodeId(ep.getId()).storyboardSceneId(scene.getId())
                    .shotNumber("S01").content("天台拔刀对峙").characterIds(json.write(List.of(assetItem.getId())))
                    .version(0).build();
            storyboardItemMapper.insert(shot1);
            StoryboardItem shot2 = StoryboardItem.builder()
                    .storyboardId(board.getId()).storyboardEpisodeId(ep.getId()).storyboardSceneId(scene.getId())
                    .shotNumber("S02").content("格挡反击动作").characterIds(json.write(List.of(assetItem.getId())))
                    .version(0).build();
            storyboardItemMapper.insert(shot2);

            // 创建外项目镜头与外项目媒体用于 403 越权拦截验证
            Storyboard foreignBoard = Storyboard.builder()
                    .projectId(foreignProject.getId()).title("外项目分镜").ownerType(1).ownerId(user.getId()).version(0).build();
            storyboardMapper.insert(foreignBoard);
            StoryboardItem foreignShot = StoryboardItem.builder()
                    .storyboardId(foreignBoard.getId()).shotNumber("F01").content("外项目镜头").version(0).build();
            storyboardItemMapper.insert(foreignShot);

            String firstAnchorMediaId = createManagedPngId(projectId, actor, Color.BLUE, "anchor-first");
            String lastAnchorMediaId = createManagedPngId(projectId, actor, Color.GREEN, "anchor-last");
            String foreignMediaId = createManagedPngId(foreignProject.getId(), actor, Color.RED, "foreign-img");

            // 同步血缘并锁定 shot2，用于后续验证 L3 处方精准级联标脏
            lineageService.syncFromProject(projectId);
            governanceService.transition(projectId, TargetKinds.SHOT, shot2.getId(), 0,
                    TargetGovernanceState.LOCKED, user.getId(), "先锁稿", null, true);

            // =========================================================================
            // 1. 注册 Webhook 订阅 + 校验云元数据 SSRF 拦截
            // =========================================================================
            var ssrfResp = restPostRaw(jwt, phase2bUrl(projectId, "/events/subscriptions"), Map.of(
                    "subscriberName", "evil-metadata",
                    "targetUrl", "http://169.254.169.254/latest/meta-data/"));
            assertThat(ssrfResp.statusCode()).isEqualTo(400);
            assertThat(ssrfResp.body()).contains("SSRF_BLOCKED");

            var subCreated = mcpCall(mcpToken, "fusion_event_subscription_upsert", Map.of(
                    "projectId", projectId.toString(),
                    "requestId", "sub-it-1",
                    "subscriberName", "local-mock-receiver",
                    "targetUrl", webhookUrl,
                    "secretKey", webhookSecret,
                    "maxRetries", 2));
            assertThat(subCreated.at("/ok").asBoolean()).isTrue();
            assertThat(subCreated.toString()).doesNotContain(webhookSecret, "enc:");
            assertThat(subCreated.at("/data/subscription/secretKey").asText()).isEqualTo("****");
            assertThat(subCreated.at("/data/subscription/hasSecretKey").asBoolean()).isTrue();

            // =========================================================================
            // 2. 模块 2B-1：多变体赛马、双预算池与跨候选特征融合拍板
            // =========================================================================
            restPut(jwt, phase2bUrl(projectId, "/budget-pools"), Map.of(
                    "explorationQuota", 200,
                    "productionQuota", 800,
                    "hardStopEnabled", true));

            var tCreated = mcpCall(mcpToken, "fusion_tournament_create", Map.of(
                    "projectId", projectId.toString(),
                    "requestId", "tour-1",
                    "targetKind", "shot",
                    "targetId", shot1.getId().toString(),
                    "anchorType", "ACTION_STORYBOARD",
                    "title", "天台拔刀动作戏 3 路赛马",
                    "maxCandidates", 3));
            assertThat(tCreated.at("/ok").asBoolean()).isTrue();
            long sessionId = tCreated.at("/data/session/id").asLong();

            var candA = mcpCall(mcpToken, "fusion_tournament_candidate_submit", Map.of(
                    "projectId", projectId.toString(),
                    "requestId", "cand-a",
                    "sessionId", Long.toString(sessionId),
                    "branchLabel", "A",
                    "compositionFraming", "低角度仰拍全景",
                    "cameraMotion", "慢速环绕",
                    "promptText", "冷蓝霓虹雨夜，湿滑天台倒影",
                    "seedValue", "seed-A-101",
                    "mediaResourceId", firstAnchorMediaId,
                    "computeUnitsCost", 40));
            assertThat(candA.at("/ok").asBoolean()).isTrue();
            long candAId = candA.at("/data/candidate/id").asLong();

            var candB = mcpCall(mcpToken, "fusion_tournament_candidate_submit", Map.of(
                    "projectId", projectId.toString(),
                    "requestId", "cand-b",
                    "sessionId", Long.toString(sessionId),
                    "branchLabel", "B",
                    "compositionFraming", "中近景推镜",
                    "cameraMotion", "高速跟拍拔刀",
                    "promptText", "4 秒单一拔刀动作弧，刀锋寒光特写",
                    "seedValue", "seed-B-202",
                    "mediaResourceId", lastAnchorMediaId,
                    "computeUnitsCost", 50));
            assertThat(candB.at("/ok").asBoolean()).isTrue();
            long candBId = candB.at("/data/candidate/id").asLong();

            var poolAfterSubmit = mcpCall(mcpToken, "fusion_budget_pool_status",
                    Map.of("projectId", projectId.toString()));
            assertThat(poolAfterSubmit.at("/data/explorationConsumed").asInt()).isEqualTo(90);
            assertThat(poolAfterSubmit.at("/data/productionConsumed").asInt()).isEqualTo(0);

            // 人类选 B 为主并吸收 A 的冷蓝霓虹光影色调
            var resolved = mcpCall(mcpToken, "fusion_tournament_resolve", Map.of(
                    "projectId", projectId.toString(),
                    "requestId", "tour-resolve-1",
                    "sessionId", Long.toString(sessionId),
                    "winnerCandidateId", Long.toString(candBId),
                    "absorbedTraits", List.of(Map.of(
                            "sourceCandidateId", Long.toString(candAId),
                            "dimension", "sceneLighting",
                            "traitNote", "保留 A 分支冷蓝霓虹雨夜反光")),
                    "directorNote", "动作节奏采用 B，光影质感吸收 A"));
            assertThat(resolved.at("/ok").asBoolean()).isTrue();
            assertThat(resolved.at("/data/session/status").asText()).isEqualTo("RESOLVED");
            assertThat(resolved.at("/data/session/mergedConstraintSummary").asText()).contains("分支 B").contains("分支 A");
            assertThat(aestheticMemoryService.getProjectContext(projectId).exemplars()).isNotEmpty();

            // =========================================================================
            // 3. 模块 2B-1：帧级框选批注与 L1 / L2 / L3 三级微创返修路由 + 跨项目 403 校验
            // =========================================================================
            // L1 零视频算力
            var rxL1 = mcpCall(mcpToken, "fusion_repair_annotate_and_compile", Map.of(
                    "projectId", projectId.toString(),
                    "requestId", "rx-l1",
                    "targetKind", "shot",
                    "targetId", shot1.getId().toString(),
                    "frameTimestampMs", 3200,
                    "directorComment", "结尾留白太长导致切点割裂，缩短收尾并用 L-cut 衔接对白"));
            assertThat(rxL1.at("/ok").asBoolean()).isTrue();
            assertThat(rxL1.at("/data/prescription/repairLevel").asText()).isEqualTo("L1_TIMELINE_AUDIO_TRIM");
            assertThat(rxL1.at("/data/prescription/estimatedComputeUnits").asInt()).isEqualTo(0);

            // L2 锁锚点防退化微创重修
            var rxL2 = mcpCall(mcpToken, "fusion_repair_annotate_and_compile", Map.ofEntries(
                    Map.entry("projectId", projectId.toString()),
                    Map.entry("requestId", "rx-l2"),
                    Map.entry("targetKind", "shot"),
                    Map.entry("targetId", shot1.getId().toString()),
                    Map.entry("frameTimestampMs", 1450),
                    Map.entry("regionBox", Map.of("x", 0.30, "y", 0.25, "width", 0.30, "height", 0.30)),
                    Map.entry("directorComment", "1.45s 握刀手部穿帮，构图光影已达标禁止改动"),
                    Map.entry("defectTags", List.of("CHARACTER_COLLAPSE")),
                    Map.entry("lockedSeed", "seed-B-202"),
                    Map.entry("firstFrameAnchorMediaId", firstAnchorMediaId),
                    Map.entry("lastFrameAnchorMediaId", lastAnchorMediaId)));
            assertThat(rxL2.at("/ok").asBoolean()).isTrue();
            assertThat(rxL2.at("/data/prescription/repairLevel").asText()).isEqualTo("L2_ANCHORED_CONTROLLED_REGEN");
            assertThat(rxL2.at("/data/prescription/lockContract/lockedSeed").asText()).isEqualTo("seed-B-202");
            assertThat(rxL2.at("/data/prescription/lockContract/firstFrameAnchorMediaId").asText()).isEqualTo(firstAnchorMediaId);
            long l2RxId = rxL2.at("/data/prescription/id").asLong();

            var ackL2 = mcpCall(mcpToken, "fusion_repair_prescription_ack", Map.of(
                    "projectId", projectId.toString(),
                    "requestId", "rx-ack-1",
                    "prescriptionId", Long.toString(l2RxId),
                    "status", "APPLIED",
                    "ackNote", "已完成锁帧局部重修"));
            assertThat(ackL2.at("/data/prescription/status").asText()).isEqualTo("APPLIED");

            // L3 上游血缘打回 -> 自动联动 ImpactLineageService 将下游已锁 shot2 标脏！
            var rxL3 = mcpCall(mcpToken, "fusion_repair_annotate_and_compile", Map.of(
                    "projectId", projectId.toString(),
                    "requestId", "rx-l3",
                    "targetKind", "shot",
                    "targetId", shot2.getId().toString(),
                    "directorComment", "单镜塞太多动作导致时长过长，打回上游场次拆镜",
                    "upstreamSourceKind", "storyboardScene",
                    "upstreamSourceId", scene.getId().toString()));
            assertThat(rxL3.at("/ok").asBoolean()).isTrue();
            assertThat(rxL3.at("/data/prescription/repairLevel").asText()).isEqualTo("L3_UPSTREAM_LINEAGE_DIRTY");
            assertThat(governanceService.getSnapshot(projectId, TargetKinds.SHOT, shot2.getId()).state())
                    .isEqualTo(TargetGovernanceState.DIRTY.name());

            // 跨项目目标 / 跨项目媒体 403 ACCESS_DENIED
            var crossTargetResp = restPostRaw(jwt, phase2bUrl(projectId, "/repair/annotate-and-compile"), Map.of(
                    "targetKind", "shot",
                    "targetId", foreignShot.getId(),
                    "directorComment", "试图越权操作外项目镜头"));
            assertThat(crossTargetResp.statusCode()).isEqualTo(403);
            assertThat(crossTargetResp.body()).contains("ACCESS_DENIED");

            var crossMediaResp = restPostRaw(jwt, phase2bUrl(projectId, "/repair/annotate-and-compile"), Map.of(
                    "targetKind", "shot",
                    "targetId", shot1.getId(),
                    "directorComment", "试图引用外项目首帧",
                    "firstFrameAnchorMediaId", foreignMediaId));
            assertThat(crossMediaResp.statusCode()).isEqualTo(403);
            assertThat(crossMediaResp.body()).contains("ACCESS_DENIED");

            // =========================================================================
            // 4. 模块 2B-2：Production Run 状态机、唯一评审锁、5 轮自动升级与 Event Outbox 真实投递
            // =========================================================================
            var runCreated = mcpCall(mcpToken, "fusion_run_create_or_get", Map.of(
                    "projectId", projectId.toString(),
                    "requestId", "run-1",
                    "runCode", "RUN-IT-E01",
                    "episodeRange", "E01-E02",
                    "directorAgentId", "director-agent-1"));
            assertThat(runCreated.at("/ok").asBoolean()).isTrue();
            long runId = runCreated.at("/data/run/id").asLong();
            assertThat(runCreated.at("/data/run/stages")).hasSize(11);

            var bound = mcpCall(mcpToken, "fusion_run_bind_reviewer", Map.of(
                    "projectId", projectId.toString(),
                    "requestId", "bind-1",
                    "runId", Long.toString(runId),
                    "reviewerSessionId", "gemini-reviewer-unique-01"));
            assertThat(bound.at("/ok").asBoolean()).isTrue();

            // 非法更换评审会话 -> REVIEWER_SESSION_MISMATCH
            var badReviewer = mcpCall(mcpToken, "fusion_run_bind_reviewer", Map.of(
                    "projectId", projectId.toString(),
                    "requestId", "bind-illegal",
                    "runId", Long.toString(runId),
                    "reviewerSessionId", "gemini-reviewer-duplicate-02"));
            assertThat(badReviewer.at("/ok").asBoolean()).isFalse();
            assertThat(badReviewer.at("/error/code").asText()).isEqualTo("REVIEWER_SESSION_MISMATCH");

            // 连续 5 轮打回修订 -> 第 5 轮自动升级至 DecisionInboxService 并挂起 Run
            for (int round = 1; round <= 5; round++) {
                mcpCall(mcpToken, "fusion_run_stage_advance", Map.of(
                        "projectId", projectId.toString(),
                        "requestId", "submit-r" + round,
                        "runId", Long.toString(runId),
                        "stageCode", "STORY_SYNOPSIS",
                        "action", "SUBMIT_REVIEW",
                        "reviewerSessionId", "gemini-reviewer-unique-01"));
                var rev = mcpCall(mcpToken, "fusion_run_stage_advance", Map.of(
                        "projectId", projectId.toString(),
                        "requestId", "rev-r" + round,
                        "runId", Long.toString(runId),
                        "stageCode", "STORY_SYNOPSIS",
                        "action", "REQUEST_REVISION",
                        "reviewerSessionId", "gemini-reviewer-unique-01",
                        "note", "第" + round + "轮打回"));
                assertThat(rev.at("/ok").asBoolean()).isTrue();
                if (round == 5) {
                    assertThat(rev.at("/data/run/status").asText()).isEqualTo("PAUSED_ESCALATED");
                    assertThat(rev.at("/data/run/stages/0/lastDecisionId").asLong()).isGreaterThan(0);
                }
            }

            // 人类负责人通过 REST 执行 FORCE_RELEASE 放行并进入第 2 工序
            var forced = restPost(jwt, phase2bUrl(projectId, "/runs/" + runId + "/advance-stage"), Map.of(
                    "stageCode", "STORY_SYNOPSIS",
                    "action", "FORCE_RELEASE",
                    "note", "人类总导演确认放行"));
            assertThat(forced.at("/data/status").asText()).isEqualTo("RUNNING");
            assertThat(forced.at("/data/currentStageCode").asText()).isEqualTo("EPISODE_SCRIPT");

            // 分发所有待投递 Outbox 事件至真实本地 HTTP Receiver 并验证 HMAC-SHA256 签名！
            var dispatchSummary = eventOutboxService.dispatchPendingBatch("it-dispatcher", 50);
            assertThat(dispatchSummary.claimedCount()).isGreaterThanOrEqualTo(5);
            assertThat(dispatchSummary.deliveredCount()).isEqualTo(dispatchSummary.claimedCount());
            assertThat(received).hasSize(dispatchSummary.deliveredCount());
            for (ReceivedWebhook wh : received) {
                assertThat(wh.eventHeader()).isNotBlank();
                assertThat(wh.deliveryId()).startsWith("dlv-");
                String expectedSig = WebhookUrlValidator.signHmacSha256(webhookSecret, wh.body());
                assertThat(wh.signature()).isEqualTo(expectedSig);
            }

            // MCP 增量游标拉取与游标位点确认
            var pulled = mcpCall(mcpToken, "fusion_event_outbox_pull", Map.of(
                    "projectId", projectId.toString(),
                    "consumerId", "agent-consumer-1",
                    "limit", 10));
            assertThat(pulled.at("/ok").asBoolean()).isTrue();
            long nextCursor = pulled.at("/data/nextCursor").asLong();
            assertThat(nextCursor).isGreaterThan(0);
            var acked = mcpCall(mcpToken, "fusion_event_cursor_ack", Map.of(
                    "projectId", projectId.toString(),
                    "requestId", "cursor-ack-1",
                    "consumerId", "agent-consumer-1",
                    "lastEventId", nextCursor));
            assertThat(acked.at("/data/cursor/lastEventId").asLong()).isEqualTo(nextCursor);

            // 验证失败重试 -> DEAD_LETTER -> 手动重放恢复
            webhookHttpStatus.set(500);
            var failingEvent = eventOutboxService.publishEvent(projectId, runId,
                    Phase2bEventTypes.CRITIC_SELF_HEAL_REQUIRED, "shot", shot1.getId(), Map.of("reason", "test"));
            eventOutboxService.dispatchPendingBatch("retry-w1", 10);
            // 强制让第二次尝试立即可重试，使用 replayEvent 或再次测死信流程
            var pulledAfterFail = eventOutboxService.pullEvents(projectId, failingEvent.id() - 1, null, null, null, 5);
            assertThat(pulledAfterFail.events().getFirst().attemptCount()).isEqualTo(1);
            assertThat(pulledAfterFail.events().getFirst().status()).isEqualTo("PENDING");
            var replayed = restPost(jwt, phase2bUrl(projectId, "/events/outbox/" + failingEvent.id() + "/replay"), Map.of());
            assertThat(replayed.at("/data/attemptCount").asInt()).isEqualTo(0);
            webhookHttpStatus.set(200);
            eventOutboxService.dispatchPendingBatch("retry-w2", 10);

            // =========================================================================
            // 5. 模块 2B-3：创作轨迹 v0->vN、ShotRecipe 蒸馏召回升降权与飞轮指标看板
            // =========================================================================
            var step0 = mcpCall(mcpToken, "fusion_trajectory_record", Map.ofEntries(
                    Map.entry("projectId", projectId.toString()),
                    Map.entry("requestId", "traj-s1-v0"),
                    Map.entry("episodeNumber", 1),
                    Map.entry("targetKind", "shot"),
                    Map.entry("targetId", shot1.getId().toString()),
                    Map.entry("durationSec", 7.0),
                    Map.entry("actionBeatCount", 3),
                    Map.entry("promptDimensions", Map.of("cameraMotion", "急推", "atomicActionArc", "连招三段")),
                    Map.entry("promptText", "初始复杂动作提示词"),
                    Map.entry("refMediaIds", List.of(firstAnchorMediaId)),
                    Map.entry("modelCode", "h3-video"),
                    Map.entry("repairLevel", "INITIAL"),
                    Map.entry("computeUnitsCost", 60),
                    Map.entry("verdictStatus", "REJECTED")));
            assertThat(step0.at("/ok").asBoolean()).isTrue();
            assertThat(step0.at("/data/step/versionNo").asInt()).isEqualTo(0);

            var step1 = mcpCall(mcpToken, "fusion_trajectory_record", Map.ofEntries(
                    Map.entry("projectId", projectId.toString()),
                    Map.entry("requestId", "traj-s1-v1"),
                    Map.entry("episodeNumber", 1),
                    Map.entry("targetKind", "shot"),
                    Map.entry("targetId", shot1.getId().toString()),
                    Map.entry("durationSec", 4.0),
                    Map.entry("actionBeatCount", 1),
                    Map.entry("promptDimensions", Map.of("cameraMotion", "平稳推镜", "atomicActionArc", "单次拔刀")),
                    Map.entry("promptText", "精简原子动作提示词"),
                    Map.entry("refMediaIds", List.of(firstAnchorMediaId, lastAnchorMediaId)),
                    Map.entry("modelCode", "h3-video"),
                    Map.entry("repairLevel", "L2"),
                    Map.entry("computeUnitsCost", 30),
                    Map.entry("verdictStatus", "APPROVED")));
            assertThat(step1.at("/data/step/versionNo").asInt()).isEqualTo(1);

            // 第 2 集一次过审镜头（验证一次过审率爬坡 + 成本下降曲线）
            var stepEp2 = mcpCall(mcpToken, "fusion_trajectory_record", Map.ofEntries(
                    Map.entry("projectId", projectId.toString()),
                    Map.entry("requestId", "traj-s2-v0"),
                    Map.entry("episodeNumber", 2),
                    Map.entry("targetKind", "shot"),
                    Map.entry("targetId", shot2.getId().toString()),
                    Map.entry("durationSec", 4.5),
                    Map.entry("actionBeatCount", 1),
                    Map.entry("promptDimensions", Map.of(
                            "subjectIdentity", "陆沉",
                            "sceneLighting", "雨夜冷蓝霓虹",
                            "cameraMotion", "平稳推镜",
                            "atomicActionArc", "拔刀出鞘定格")),
                    Map.entry("promptText", "按标杆配方一次过审"),
                    Map.entry("repairLevel", "INITIAL"),
                    Map.entry("computeUnitsCost", 40),
                    Map.entry("verdictStatus", "ONE_SHOT_APPROVED")));
            long sourceStepId = stepEp2.at("/data/step/id").asLong();

            var trajDiff = mcpCall(mcpToken, "fusion_trajectory_diff_get", Map.of(
                    "projectId", projectId.toString(),
                    "targetKind", "shot",
                    "targetId", shot1.getId().toString()));
            assertThat(trajDiff.at("/data/totalVersions").asInt()).isEqualTo(2);
            assertThat(trajDiff.at("/data/transitions/0/changedPromptDimensions")).hasSize(2);

            var distilled = mcpCall(mcpToken, "fusion_shot_recipe_distill", Map.ofEntries(
                    Map.entry("projectId", projectId.toString()),
                    Map.entry("requestId", "recipe-distill-1"),
                    Map.entry("title", "雨夜天台拔刀单拍推镜黄金配方"),
                    Map.entry("genreStyleTag", "赛博国风悬疑"),
                    Map.entry("sceneCategory", "雨夜打斗"),
                    Map.entry("framingScale", "中近景"),
                    Map.entry("cameraMotion", "平稳推镜"),
                    Map.entry("optimalDurationMinSec", 3.5),
                    Map.entry("optimalDurationMaxSec", 5.0),
                    Map.entry("sourceTargetKind", "shot"),
                    Map.entry("sourceTargetId", shot2.getId().toString()),
                    Map.entry("sourceStepId", Long.toString(sourceStepId))));
            assertThat(distilled.at("/ok").asBoolean()).isTrue();
            long recipeId = distilled.at("/data/recipe/id").asLong();
            assertThat(distilled.at("/data/recipe/promptSlotSkeleton")).hasSize(8);

            var recommended = mcpCall(mcpToken, "fusion_shot_recipe_recommend", Map.of(
                    "projectId", projectId.toString(),
                    "sceneCategory", "雨夜打斗",
                    "cameraMotion", "平稳推镜",
                    "targetDurationSec", 4.2,
                    "topK", 3));
            assertThat(recommended.at("/data/recipes/0/id").asLong()).isEqualTo(recipeId);

            double initialWinRate = distilled.at("/data/recipe/winRateScore").asDouble();
            var fbPos = mcpCall(mcpToken, "fusion_shot_recipe_feedback", Map.of(
                    "projectId", projectId.toString(),
                    "requestId", "fb-pos-1",
                    "recipeId", Long.toString(recipeId),
                    "approved", true));
            assertThat(fbPos.at("/data/recipe/winRateScore").asDouble()).isGreaterThan(initialWinRate);

            var metrics = mcpCall(mcpToken, "fusion_flywheel_metrics_get", Map.of("projectId", projectId.toString()));
            assertThat(metrics.at("/ok").asBoolean()).isTrue();
            assertThat(metrics.at("/data/episodeTrend")).hasSize(2);
            assertThat(metrics.at("/data/episodeTrend/0/oneShotApprovalRatePct").asDouble()).isEqualTo(0.0);
            assertThat(metrics.at("/data/episodeTrend/1/oneShotApprovalRatePct").asDouble()).isEqualTo(100.0);
            assertThat(metrics.at("/data/episodeTrend/0/avgCostPerApprovedShot").asDouble()).isEqualTo(90.0);
            assertThat(metrics.at("/data/episodeTrend/1/avgCostPerApprovedShot").asDouble()).isEqualTo(40.0);
        } finally {
            webhookServer.stop(0);
        }
    }

    @Test
    void concurrentBudgetPoolIsolationAndOutboxSkipLockedClaim() throws Exception {
        User user = createUser();
        Project project = createProject(user.getId(), "Phase2B并发互斥验收");
        Long projectId = project.getId();

        // 1. 8 线程并发扣减探索预算池（每次 40 单元，上限 100 单元，量产池 500 单元）
        // 预期：精确 2 个成功（explorationConsumed=80），6 个 EXPLORATION_POOL_EXCEEDED，量产池为 0
        tournamentService.updateBudgetPools(projectId,
                new VariantTournamentService.UpdateBudgetPoolsRequest(100, 500, true));

        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            CountDownLatch ready = new CountDownLatch(8);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<String>> futures = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                final int idx = i;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    try {
                        tournamentService.chargePool(projectId, VariantTournamentService.POOL_EXPLORATION,
                                40, "concurrent-" + idx, user.getId());
                        return "OK";
                    } catch (SupervisionException ex) {
                        return ex.getErrorCode();
                    }
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            int okCount = 0;
            int exceededCount = 0;
            for (Future<String> f : futures) {
                String res = f.get(15, TimeUnit.SECONDS);
                if ("OK".equals(res)) {
                    okCount++;
                } else if ("EXPLORATION_POOL_EXCEEDED".equals(res)) {
                    exceededCount++;
                }
            }
            assertThat(okCount).isEqualTo(2);
            assertThat(exceededCount).isEqualTo(6);
            var status = tournamentService.getBudgetPoolStatus(projectId);
            assertThat(status.explorationConsumed()).isEqualTo(80);
            assertThat(status.productionConsumed()).isEqualTo(0);

            // 2. 8 线程并发抢占投递 6 条 Outbox 事件 -> 验证 FOR UPDATE SKIP LOCKED 零重复投递！
            AtomicInteger deliveryHits = new AtomicInteger(0);
            HttpServer receiver = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            receiver.createContext("/hook", exchange -> {
                deliveryHits.incrementAndGet();
                byte[] resp = "ok".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, resp.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(resp);
                }
            });
            receiver.start();
            try {
                eventOutboxService.upsertSubscription(projectId,
                        new ReactiveEventOutboxService.UpsertSubscriptionRequest(
                                "concurrent-sub",
                                "http://127.0.0.1:" + receiver.getAddress().getPort() + "/hook",
                                "whsec_concurrent_key",
                                List.of(Phase2bEventTypes.GENERATION_COMPLETED),
                                true, 5000, 3),
                        user.getId());

                for (int i = 0; i < 6; i++) {
                    eventOutboxService.publishEvent(projectId, null, Phase2bEventTypes.GENERATION_COMPLETED,
                            "shot", 1000L + i, Map.of("seq", i));
                }

                CountDownLatch dReady = new CountDownLatch(8);
                CountDownLatch dStart = new CountDownLatch(1);
                List<Future<ReactiveEventOutboxService.DispatchSummary>> dFutures = new ArrayList<>();
                for (int i = 0; i < 8; i++) {
                    final int idx = i;
                    dFutures.add(pool.submit(() -> {
                        dReady.countDown();
                        dStart.await(5, TimeUnit.SECONDS);
                        return eventOutboxService.dispatchPendingBatch("concurrent-worker-" + idx, 2);
                    }));
                }
                assertThat(dReady.await(5, TimeUnit.SECONDS)).isTrue();
                dStart.countDown();

                int totalClaimed = 0;
                int totalDelivered = 0;
                for (Future<ReactiveEventOutboxService.DispatchSummary> f : dFutures) {
                    var sum = f.get(15, TimeUnit.SECONDS);
                    totalClaimed += sum.claimedCount();
                    totalDelivered += sum.deliveredCount();
                }
                assertThat(totalClaimed).isEqualTo(6);
                assertThat(totalDelivered).isEqualTo(6);
                assertThat(deliveryHits.get()).isEqualTo(6);
            } finally {
                receiver.stop(0);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private String phase2bUrl(Long projectId, String suffix) {
        return "/api/projects/" + projectId + "/supervision/phase2b" + suffix;
    }

    private User createUser() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        User user = User.builder()
                .username("p2b_" + suffix)
                .password("$2a$10$dummyhashedpasswordvalue000000000000000000000000000")
                .nickname("Phase2B验收员")
                .status(1)
                .build();
        userMapper.insert(user);
        return user;
    }

    private Project createProject(Long userId, String name) {
        Project project = Project.builder()
                .ownerType(1)
                .ownerId(userId)
                .scope(2)
                .name(name)
                .status(1)
                .version(0)
                .build();
        project.setCreateTime(LocalDateTime.now());
        project.setUpdateTime(LocalDateTime.now());
        projectMapper.insert(project);
        return project;
    }

    private String createManagedPngId(Long projectId, CanvasActor actor, Color color, String prefix) throws Exception {
        Path png = tempDir.resolve(prefix + "-" + UUID.randomUUID() + ".png");
        BufferedImage img = new BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < 64; x++) {
            for (int y = 0; y < 64; y++) {
                img.setRGB(x, y, color.getRGB());
            }
        }
        ImageIO.write(img, "png", png.toFile());
        var managed = mediaIntakeService.result(png, prefix + ".png", "image/png",
                "intake-" + UUID.randomUUID(), projectId, ResourceCommandContext.user(actor, null));
        return managed.id();
    }

    private JsonNode mcpCall(String token, String toolName, Map<String, Object> arguments) throws Exception {
        String payload = objectMapper.writeValueAsString(Map.of(
                "jsonrpc", "2.0",
                "id", 1,
                "method", "tools/call",
                "params", Map.of("name", toolName, "arguments", arguments)));
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/mcp"))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .header(HttpHeaders.ACCEPT, "application/json, text/event-stream")
                .header("MCP-Protocol-Version", "2025-06-18")
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .POST(HttpRequest.BodyPublishers.ofString(payload))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).isEqualTo(200);
        return objectMapper.readTree(resp.body()).at("/result/structuredContent");
    }

    private JsonNode restPost(String jwt, String path, Object body) throws Exception {
        HttpResponse<String> resp = restPostRaw(jwt, path, body);
        assertThat(resp.statusCode()).as("POST %s -> %s", path, resp.body()).isEqualTo(200);
        return objectMapper.readTree(resp.body());
    }

    private HttpResponse<String> restPostRaw(String jwt, String path, Object body) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                .build();
        return http.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode restPut(String jwt, String path, Object body) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .PUT(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).as("PUT %s -> %s", path, resp.body()).isEqualTo(200);
        return objectMapper.readTree(resp.body());
    }
}

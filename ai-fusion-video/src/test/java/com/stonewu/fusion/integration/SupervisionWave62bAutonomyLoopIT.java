package com.stonewu.fusion.integration;

import java.util.Optional;
import org.mockito.Mockito;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import com.stonewu.fusion.service.supervision.SubtitleOcrVerifier;
import com.stonewu.fusion.service.supervision.AsrTranscriptVerifier;
import java.math.BigDecimal;
import com.stonewu.fusion.mapper.system.RoleMapper;
import com.stonewu.fusion.mapper.system.UserRoleMapper;
import com.stonewu.fusion.entity.system.Role;
import com.stonewu.fusion.entity.system.UserRole;
import com.stonewu.fusion.service.ai.ProviderAuthorization;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import com.stonewu.fusion.mapper.supervision.ProjectBudgetMapper;
import com.stonewu.fusion.entity.supervision.ProjectBudgetEntity;
import com.stonewu.fusion.service.supervision.DeliverySnapshotService;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import com.stonewu.fusion.mapper.supervision.phase2b.EventConsumerCursorMapper;
import com.stonewu.fusion.service.supervision.kernel.RunEpochService;
import com.stonewu.fusion.service.generation.video.VideoGenerationService;
import com.stonewu.fusion.service.generation.image.ImageGenerationService;
import com.stonewu.fusion.service.generation.job.GenerationJobRepository;
import com.stonewu.fusion.service.generation.audio.AudioTaskRepository;
import com.stonewu.fusion.service.generation.audio.AudioTaskService;
import static org.awaitility.Awaitility.await;
import java.awt.Color;
import com.stonewu.fusion.entity.storyboard.Storyboard;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardScene;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.common.security.crypto.CredentialCipher;
import com.stonewu.fusion.common.security.ssrf.OutboundPolicy;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.entity.generation.VideoTask;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.phase2b.EventOutboxEntity;
import com.stonewu.fusion.entity.system.User;
import com.stonewu.fusion.mapper.ai.AiModelMapper;
import com.stonewu.fusion.mapper.ai.ApiConfigMapper;
import com.stonewu.fusion.service.ai.ApiConfigService;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.generation.job.GenerationSubmissionService;
import com.stonewu.fusion.service.mcp.McpProjectCredentials;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.service.supervision.*;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.phase2a.OpenAiCompatibleVisionProvider;
import com.stonewu.fusion.service.supervision.phase2a.VlmContinuityCriticService;
import com.stonewu.fusion.service.supervision.phase2b.*;
import com.stonewu.fusion.service.supervision.phase3a.PerformanceSoundscapeMasteringService;
import com.stonewu.fusion.service.supervision.phase3b.AutonomyPolicyAndScreeningService;
import com.stonewu.fusion.service.supervision.runtime.ExecutionPrincipal;
import com.stonewu.fusion.service.supervision.runtime.PrincipalScope;
import com.stonewu.fusion.service.system.SystemConfigService;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.*;

@TestPropertySource(properties = {"afv.security.config-encryption.write-enabled=true",
        "afv.security.outbound.allowlist=127.0.0.1"})
class SupervisionWave62bAutonomyLoopIT extends SupervisionPhase5IntegrationSupport {
    @MockitoSpyBean AsrTranscriptVerifier speech;
    @MockitoSpyBean SubtitleOcrVerifier captions;
    @Autowired ReactiveEventOutboxService events;
    @Autowired ProductionRunRuntimeService runtime;
    @Autowired BlindLabelCalibrationService labels;
    @Autowired VlmContinuityCriticService critic;
    @Autowired BoundedSelfHealService heal;
    @Autowired ApiConfigMapper apis;
    @Autowired AiModelMapper models;
    @Autowired CredentialCipher cipher;
    @Autowired ChargeLedgerService charges;
    @Autowired SystemConfigService settings;
    @Autowired AutonomyPolicyAndScreeningService autonomy;
    @Autowired ApprovalDependencyDigestService digests;
    private User owner;
    private CanvasActor actor;
    private Fixture f;
    private long run;
    private String jwt;
    private String projectCredential;
    private final String channelCredential = UUID.randomUUID().toString();

    @DynamicPropertySource
    static void encryption(DynamicPropertyRegistry properties) {
        String material = (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", "");
        properties.add("afv.security.config-encryption.master-key", () -> material);
    }

    private String bearer(String value) {
        return ProviderAuthorization.bearer(ApiConfig.builder().apiKey(value).build());
    }
    private HttpServer server;
    private AiModel vision;
    private final AtomicReference<String> outcome = new AtomicReference<>("PASS");
    private final AtomicInteger calls = new AtomicInteger();
    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void start() {
        owner = user();
        actor = new CanvasActor(owner.getId(), null);
        jwt = jwt(owner);
        f = fixture(owner, 1);
        run = createRun(f.project());
        projectCredential = mcpCredentials.issue(Long.toString(f.project()), actor, "复验",
                McpProjectCredentials.READ_WRITE, 3600).token();
    }

    private long createRun(long project) {
        return runtime.createOrGetRun(project, new ProductionRunRuntimeService.CreateOrGetRunRequest(
                "episode", "E1", "director", "reviewer"), owner.getId()).id();
    }

    @AfterEach
    void close() {
        if (server != null) {
            server.stop(0);
        }
        if (vision != null) {
            models.deleteById(vision.getId());
        }
        http.close();
    }

    private String footage(long project) throws Exception {
        var file = Files.createTempFile(tempDir, "source-", ".mp4");
        mediaHelper.runFfmpeg(List.of("-f", "lavfi", "-i", "testsrc2=size=640x360:rate=12:duration=3",
                "-f", "lavfi", "-i", "sine=frequency=500:duration=3", "-c:v", "libx264", "-pix_fmt", "yuv420p",
                "-c:a", "aac", file.toString()), 30);
        return mediaHelper.ingestGuide(project, file, "source.mp4", "video/mp4", "formal", actor,
                ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT, MediaKind.VIDEO).id();
    }

    private String phase(String path) {
        return "/api/projects/" + f.project() + "/supervision/phase2b/" + path;
    }

    private JsonNode rpc(String credential, String method, Map<String, Object> params) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/mcp"))
                .header("Authorization", bearer(credential)).header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream").header("MCP-Protocol-Version", "2025-06-18")
                .header("X-Fusion-Envelope", "compact").POST(HttpRequest.BodyPublishers.ofString(
                        mapper.writeValueAsString(Map.of("jsonrpc", "2.0", "id", 1, "method", method, "params", params))))
                .build();
        return mapper.readTree(http.send(request, HttpResponse.BodyHandlers.ofString()).body());
    }

    private JsonNode tool(String credential, String name, Map<String, Object> args) throws Exception {
        var root = rpc(credential, "tools/call", Map.of("name", name, "arguments", args));
        assertThat(root.has("error")).as(root.toString()).isFalse();
        assertThat(root.at("/result/content").size()).isZero();
        var result = root.at("/result/structuredContent");
        assertThat(result.path("retryable").isBoolean()).as(root.toString()).isTrue();
        assertThat(result.path("nextAction").asText()).isNotBlank();
        return result;
    }

    @Test
    void disconnectedStreamDrainsMultiplePagesAndConsumerAcksRemainIndependent() throws Exception {
        // 独立实例没有共享内存或广播，只共用事务库。
        var writer = labelContext.getAutowireCapableBeanFactory().createBean(ReactiveEventOutboxService.class);
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < 205; i++) {
            ids.add(writer.publishEvent(f.project(), run, "REVIEW_REQUESTED", "shot", 1L, Map.of("index", i)).id());
        }
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port
                + phase("events/stream?consumerId=director&afterCursor=0")))
                .header("Authorization", bearer(jwt)).header("Last-Event-ID", ids.getFirst().toString())
                .timeout(Duration.ofSeconds(15)).GET().build();
        try (var body = http.send(request, HttpResponse.BodyHandlers.ofLines()).body()) {
            ids.add(writer.publishEvent(f.project(), run, "RUN_STAGE_UPDATED", "shot", 1L, Map.of()).id());
            assertThat(body.filter(line -> line.startsWith("id:")).limit(205)
                    .map(line -> Long.valueOf(line.substring(3).strip())).toList()).isEqualTo(ids.subList(1, 206));
        }
        long high = ids.getLast();
        for (int i = 0; i < 2; i++) {
            events.acknowledgeCursor(f.project(), "director", high);
        }
        events.acknowledgeCursor(f.project(), "reviewer", ids.getFirst());
        var cursors = labelContext.getBean(EventConsumerCursorMapper.class);
        long delivered = eventOutboxMapper.selectCount(Wrappers.<EventOutboxEntity>lambdaQuery()
                .eq(EventOutboxEntity::getProjectId, f.project()).le(EventOutboxEntity::getId, high));
        assertThat(cursors.confirmed(f.project(), "director")).isEqualTo(delivered);
        assertThat(cursors.confirmed(f.project(), "reviewer")).isEqualTo(delivered - 205);
        assertThat(events.pullEvents(f.project(), 0L, null, null, "director", 100).events()).isEmpty();
        assertThat(events.pullEvents(f.project(), null, null, null, "reviewer", 100).events())
                .extracting(ReactiveEventOutboxService.OutboxEventView::id).containsExactlyElementsOf(ids.subList(1, 101));
        eventOutboxMapper.delete(Wrappers.<EventOutboxEntity>lambdaQuery()
                .eq(EventOutboxEntity::getProjectId, f.project()).lt(EventOutboxEntity::getId, ids.get(100)));
        var recovery = events.pullEvents(f.project(), null, null, null, "reviewer", 20);
        assertThat(recovery.status()).isEqualTo("SNAPSHOT_REBUILD_REQUIRED");
        assertThat(recovery.snapshot()).containsKeys("runs", "admission", "ledger", "inbox")
                .containsEntry("rebuiltCursorId", high);
        assertThat(recovery.retentionMinEventId()).isEqualTo(ids.get(100));
    }

    private AiModel model(String code, int type, String platform, String url, boolean multimodal) {
        var api = ApiConfig.builder().name("隔离模型").platform(platform).apiUrl(url).apiKey(cipher.write(channelCredential)).build();
        apis.insert(api);
        assertThat(apis.selectById(api.getId()).getApiKey()).startsWith("enc:v1:");
        var model = AiModel.builder().name(code).code(code).status(1).modelType(type).supportVision(multimodal)
                .apiConfigId(api.getId()).modelProtocol(type == 4 ? "gemini" : "openai")
                .config("{\"supportReferenceImages\":true,\"referenceImageInputFormats\":[\"data_uri\"]}").build();
        models.insert(model);
        return model;
    }

    // 本地 HTTP 故障端点要求真实音频和图像载荷，按场景注入缺检、离线、无改善和邻镜退化。
    private void visionChannel() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            try (exchange) {
                var input = mapper.readTree(exchange.getRequestBody());
                if (!bearer(channelCredential).equals(exchange.getRequestHeaders().getFirst("Authorization"))
                        || !input.toString().contains("input_audio") || !input.toString().contains("image/png")) {
                    exchange.sendResponseHeaders(400, -1);
                    return;
                }
                int index = calls.incrementAndGet();
                var state = outcome.get();
                if ("OFFLINE".equals(state)) {
                    exchange.sendResponseHeaders(503, -1);
                    return;
                }
                var result = mapper.createObjectNode();
                for (String key : List.of("characterConsistency", "sceneLightingContinuity", "framingCameraAdherence",
                        "actionBeatCompletion", "motionAnatomyIntegrity", "overallScore")) {
                    result.put(key, "BETTER".equals(state) ? 50 + index * 6 : 96);
                }
                result.putArray("defectFrames");
                result.put("previous", "PASS").put("next", "NEIGHBOR".equals(state) ? "FAIL" : "PASS")
                        .put("originalCheck", Set.of("SAME", "BETTER").contains(state)
                                || Set.of("NEIGHBOR", "REPAIR", "NO_OCR").contains(state) && index % 2 == 1 ? "FAIL" : "PASS")
                        .put("ocr", "再见").put("ocrConfidence", "NO_OCR".equals(state) ? 0 : 0.99);
                var checks = result.putObject("checks");
                for (String key : List.of("transcription", "timbre", "lipsync", "subtitle", "dynamics")) {
                    checks.put(key, "MISSING".equals(state) ? "UNKNOWN" : "PASS");
                }
                result.set("strata", mapper.valueToTree(BlindLabelFixture.STRATA));
                byte[] data = mapper.writeValueAsBytes(Map.of("choices", List.of(Map.of("message",
                        Map.of("content", result.toString())))));
                exchange.sendResponseHeaders(200, data.length);
                exchange.getResponseBody().write(data);
            }
        });
        server.start();
        vision = model("vision-" + f.project(), 1, "openai_compatible",
                "http://127.0.0.1:" + server.getAddress().getPort(), true);
    }

    private boolean auto(StoryboardItem item) {
        var proof = digests.target(f.project(), "shot", item.getId());
        var req = new AutonomyPolicyAndScreeningService.EvaluateAutonomyRequest(f.episode(), "shot", item.getId(),
                null, "B_TRANSITION", 96, true, 0, 0, List.of(), null, proof.targetVersion(), proof.dependencyDigest());
        return autonomy.evaluateAutonomyGate(f.project(), req, actor.userId()).autoApproved();
    }

    @Test
    void encryptedVisionRejectsPrivateHostsAndOnlyCompleteCalibratedEvidenceCanSign() throws Exception {
        var fallback = new OpenAiCompatibleVisionProvider(mapper, labelContext.getBean(ApiConfigService.class),
                models, OutboundPolicy.PUBLIC_ONLY, "http://192.168.0.1/v1/chat/completions", channelCredential, "test");
        assertThatThrownBy(() -> fallback.evaluate(null)).isInstanceOf(OutboundPolicy.Denied.class);
        String video = footage(f.project());
        var item = shot(f, 1, video);
        var req = new VlmContinuityCriticService.CriticEvaluateRequest("shot", item.getId(), video,
                "2x2", 2, 80, 70, List.of(), false, List.of(), "B_TRANSITION", null);
        autonomy.upsertPolicy(f.project(), new AutonomyPolicyAndScreeningService.UpsertPolicyRequest(
                null, 80, 90, true, null, null, null, true));
        assertThat(critic.evaluate(f.project(), req, actor).evidenceGrade()).isEqualTo("HEURISTIC_DEGRADED");
        assertThat(auto(item)).isFalse();
        visionChannel();
        assertThatThrownBy(() -> fallback.evaluate(null)).isInstanceOf(OutboundPolicy.Denied.class);
        for (String state : List.of("MISSING", "OFFLINE")) {
            outcome.set(state);
            var report = critic.evaluate(f.project(), req, actor);
            assertThat(report.evidenceGrade()).isEqualTo("HEURISTIC_DEGRADED");
            assertThat(report.missingMandatoryChecksJson()).isNotEqualTo("[]");
            assertThat(auto(item)).isFalse();
        }
        // 503 无扣费回执时冻结同一目标，禁止把再次调用当作查单。
        int submitted = calls.get();
        outcome.set("PASS");
        assertThat(critic.evaluate(f.project(), req, actor).evidenceGrade()).isEqualTo("HEURISTIC_DEGRADED");
        assertThat(calls.get()).isEqualTo(submitted);
        var orders = charges.recent(f.project(), null, ChargeLedgerService.UNKNOWN, null);
        assertThat(orders).hasSize(1);
        var unknown = orders.getFirst();
        assertThat(unknown.getModality()).isEqualTo("VLM");
        var role = labelContext.getBean(RoleMapper.class).selectOne(Wrappers.<Role>lambdaQuery()
                .eq(Role::getCode, "admin"));
        var membership = new UserRole();
        membership.setUserId(owner.getId());
        membership.setRoleId(role.getId());
        labelContext.getBean(UserRoleMapper.class).insert(membership);
        var audit = new ChargeLedgerService.Reconciliation(new ChargeLedgerService.Bill(
                "vision-" + unknown.getSubmissionKey(), 0, "FAILED_ZERO"), "隔离供应商回单", "确认离线请求未收费");
        restPost(jwt(owner), phase("charges/" + unknown.getSubmissionKey() + "/reconcile"), audit);
        var report = critic.evaluate(f.project(), req, actor);
        assertThat(report.evidenceGrade()).isEqualTo("REAL_VLM_AUDIO");
        assertThat(auto(item)).isFalse();
        var blind = labels.pending(f.project(), 0, 10, actor);
        assertThat(blind).singleElement().satisfies(sample -> assertThat(sample.reportId()).isEqualTo(report.id()));
        assertThat(mapper.writeValueAsString(blind)).doesNotContain("overallScore", "verdict", "predicted");
        var label = new BlindLabelCalibrationService.Label(report.id(), false, BlindLabelFixture.STRATA);
        var machine = new ExecutionPrincipal(actor.userId(), null, "mcp");
        assertThatThrownBy(() -> PrincipalScope.runWith(machine, null, () -> labels.record(f.project(), label, actor)))
                .isInstanceOf(SupervisionException.class);
        assertThat(rawPost(projectCredential, phase("blind-labels"), label).statusCode()).isIn(401, 403);
        assertThat(rawPost(jwt, "/api/projects/" + fixture(owner, 2).project()
                + "/supervision/phase2b/blind-labels", label).statusCode()).isEqualTo(404);
        BlindLabelFixture.calibrate(labelContext, f.project(), item.getId(), video, actor);
        var strata = labels.list(f.project(), actor);
        assertThat(strata).hasSize(15).allMatch(c -> c.state().equals("CALIBRATED_UNLOCKED"));
        assertThat(strata).extracting(BlindLabelCalibrationService.Result::stratum)
                .contains("dialect=普通话", "art_style=写实", "multi_character_frame=否", "occlusion=无",
                        "dialect=普通话|occlusion=无");
        assertThat(critic.evaluate(f.project(), req, actor).evidenceGrade()).isEqualTo("REAL_VLM_AUDIO");
        assertThat(auto(item)).isTrue();
        restPost(jwt, phase("blind-labels"), label);
        assertThat(labels.list(f.project(), actor)).allMatch(c -> c.state().equals("DRIFT_REVERTED"));
        assertThat(auto(item)).isFalse();
        assertThat(countEvents(f.project(), "AUTONOMY_AUTO_APPROVED")).isOne();
    }

    private BoundedSelfHealService.Request defect(StoryboardItem shot, String fault, List<String> tiers) {
        return new BoundedSelfHealService.Request(UUID.randomUUID().toString(), run, 1, shot.getId(), shot.getVersion(),
                fault, 400, 2300, new BoundedSelfHealService.Region(0.1, 0.7, 0.8, 0.25), 100, tiers);
    }

    @Test
    void localPrecheckCannotBeClearedByAnUnrelatedHighScoringReport() throws Exception {
        String video = footage(f.project());
        var item = shot(f, 1, video);
        autonomy.upsertPolicy(f.project(), new AutonomyPolicyAndScreeningService.UpsertPolicyRequest(
                null, 80, 90, true, null, null, null, true));
        var local = precheck.runPrecheck(new MediaPrecheckService.PrecheckRequest(f.project(), "shot",
                item.getId(), video, null, 3.0, null, null, true, actor.userId()), actor);
        assertThat(local.evidenceGrade()).isEqualTo("HEURISTIC_DEGRADED");
        BlindLabelFixture.calibrate(labelContext, f.project(), item.getId(), video, actor);
        assertThat(auto(item)).isFalse();
        assertThat(countEvents(f.project(), "AUTONOMY_AUTO_APPROVED")).isZero();
    }

    @Test
    void failedPerformanceAndThreeConsecutiveFaultsStopWithoutRetakes() throws Exception {
        var video = footage(f.project());
        for (int i = 1; i <= 4; i++) {
            var item = shot(f, i, video);
            var req = defect(item, "PERFORMANCE_DYNAMICS", List.of("A_CORE"));
            var branch = heal.repair(f.project(), req, actor);
            assertThat(branch.getStatus()).isEqualTo(i < 3 ? "HUMAN_REVIEW" : "COMMON_CAUSE");
            assertThat(branch.getAttempt()).isNull();
            assertThat(branch.getDecisionId()).isNotNull();
            assertThat(heal.repair(f.project(), req, actor).getId()).isEqualTo(branch.getId());
        }
        var blocked = heal.repair(f.project(), defect(shot(f, 5, video), "LIPSYNC_DRIFT",
                List.of("B_TRANSITION", "S_HERO")), actor);
        assertThat(blocked.getStatus()).isEqualTo("TIER_BLOCKED");
        assertThat(blocked.getAttempt()).isNull();
        assertThat(charges.recent(f.project(), null)).isEmpty();
    }

    @Test
    void noImprovementEndsFirstRoundAndNewBranchesCannotResetTheCounter() throws Exception {
        visionChannel();
        var video = footage(f.project());
        var first = shot(f, 1, video);
        var second = shot(f, 2, video);
        var tiers = List.of("B_TRANSITION");
        outcome.set("SAME");
        var halted = heal.repair(f.project(), defect(first, "LIPSYNC_DRIFT", tiers), actor);
        assertThat(halted.getAttempt()).isOne();
        assertThat(halted.getStatus()).isEqualTo("NO_IMPROVEMENT");
        assertThat(halted.getComparisonJson()).contains("afterScore", "beforeScore");
        assertThat(heal.repair(f.project(), defect(first, "LIPSYNC_DRIFT", tiers), actor).getAttempt()).isNull();
        calls.set(0);
        outcome.set("BETTER");
        var retry = heal.repair(f.project(), defect(second, "LIPSYNC_DRIFT", tiers), actor);
        assertThat(retry.getStatus()).isEqualTo("RETRY_ALLOWED");
        var end = heal.repair(f.project(), defect(second, "LIPSYNC_DRIFT", tiers), actor);
        assertThat(end.getAttempt()).isEqualTo(2);
        assertThat(end.getStatus()).isEqualTo("LIMIT_REACHED");
        assertThat(end.getDecisionId()).isNotNull();
        assertThat(heal.repair(f.project(), defect(second, "LIPSYNC_DRIFT", tiers), actor).getAttempt()).isNull();
        assertThat(storyboardItemMapper.selectById(second.getId()).getVersion()).isZero();
    }

    @Test
    void neighboringRegressionRejectsIsolatedCandidateAndCalibratedCorrectionOnlyChangesTarget() throws Exception {
        visionChannel();
        var video = footage(f.project());
        var first = shot(f, 1, video);
        var second = shot(f, 2, video);
        var third = shot(f, 3, video);
        BlindLabelFixture.calibrate(labelContext, f.project(), first.getId(), video, actor);
        outcome.set("NEIGHBOR");
        var reject = heal.repair(f.project(), defect(second, "LIPSYNC_DRIFT", List.of("A_CORE")), actor);
        assertThat(reject.getStatus()).isEqualTo("NEIGHBOR_REGRESSION");
        assertThat(reject.getMediaId()).isNotNull();
        outcome.set("REPAIR");
        var success = heal.repair(f.project(), defect(first, "LIPSYNC_DRIFT", List.of("A_CORE")), actor);
        assertThat(success.getStatus()).isEqualTo("PROMOTED");
        assertThat(storyboardItemMapper.selectById(first.getId()).getGeneratedVideoUrl())
                .isEqualTo(MediaReference.of(success.getMediaId()));
        assertThat(storyboardItemMapper.selectById(second.getId()).getVersion()).isZero();
        assertThat(storyboardItemMapper.selectById(third.getId()).getVersion()).isZero();
        // 本地修复不发视频生成订单，仅为真实复检按调用次数应计。
        assertThat(charges.recent(f.project(), null)).hasSize(calls.get()).isNotEmpty().allSatisfy(row -> {
            assertThat(row.getModality()).isEqualTo("VLM");
            assertThat(row.getStatus()).isEqualTo(ChargeLedgerService.ACCRUED);
            assertThat(row.getActualUnits()).isNull();
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"REPAIR", "NO_OCR"})
    void subtitleUsesApprovedReadAndRechecksActualPixels(String state) throws Exception {
        visionChannel();
        var video = footage(f.project());
        var item = shot(f, 1, video);
        item.setVideoPrompt("雨中的山门，青年回头");
        storyboardItemMapper.updateById(item);
        new FormalShootFixture(labelContext).prepare(f.project(), f.episode(), owner.getId(), null,
                List.of(item.getId()), item.getVideoPrompt());
        BlindLabelFixture.calibrate(labelContext, f.project(), item.getId(), video, actor);
        item = storyboardItemMapper.selectById(item.getId());
        outcome.set(state);
        var branch = heal.repair(f.project(), defect(item, "SUBTITLE_TYPO", List.of("A_CORE")), actor);
        if ("NO_OCR".equals(state)) {
            assertThat(branch.getStatus()).isEqualTo("NO_IMPROVEMENT");
            assertThat(branch.getDecisionId()).isNotNull();
            assertThat(branch.getEvidenceGrade()).isEqualTo("HEURISTIC_DEGRADED");
            assertThat(storyboardItemMapper.selectById(item.getId()).getVersion()).isEqualTo(item.getVersion());
            assertThatThrownBy(() -> labelContext.getBean(ArtifactProvenance.class).requireFinal(branch.getMediaId()))
                    .isInstanceOf(SupervisionException.class);
            return;
        }
        assertThat(branch.getStatus()).isEqualTo("PROMOTED");
        assertThat(branch.getComparisonJson()).contains("再见", "ocrMatched");
        assertThat(branch.getMediaId()).isNotEqualTo(video);
    }

    @Test
    void resourcePagesPermissionChecksAndCompactPrompts() throws Exception {
        assertThat(callMcpRpc(projectCredential, "resources/list", Map.of()).path("resources").size()).isEqualTo(5);
        assertThat(callMcpRpc(projectCredential, "resources/templates/list", Map.of()).path("resourceTemplates").size()).isEqualTo(6);
        var prompts = callMcpRpc(projectCredential, "prompts/list", Map.of()).path("prompts");
        assertThat(prompts.size()).isEqualTo(3);
        for (var prompt : prompts) {
            assertThat(callMcpRpc(projectCredential, "prompts/get", Map.of("name", prompt.path("name").asText()))
                    .at("/messages/0/content/text").asText()).contains("只读");
        }
        emptyShot(f);
        emptyShot(f);
        long foreign = fixture(owner, 2).project();
        for (String path : ProjectReadModel.PATHS) {
            String suffix = "/" + path + "?cursor=0&limit=1&runId=" + run;
            var ok = callMcpRpc(projectCredential, "resources/read", Map.of("uri", "fusion://projects/" + f.project() + suffix));
            var page = mapper.readTree(ok.at("/contents/0/text").asText());
            assertThat(page.path("projectId").asLong()).isEqualTo(f.project());
            assertThat(page.path("items").size()).isLessThanOrEqualTo(1);
            if ("admission/gaps".equals(path)) {
                assertThat(page.has("nextCursor")).isTrue();
            }
            assertThat(rpc(projectCredential, "resources/read", Map.of("uri", "fusion://projects/" + foreign + suffix))
                    .has("error")).isTrue();
        }
        assertThat(tool(projectCredential, "fusion_project_create", Map.of("name", "越权", "requestId", "bad"))
                .path("ok").asBoolean()).isFalse();
        assertThat(tool(projectCredential, "fusion_project_create", Map.of("name", "越权", "requestId", "bad", "userId", "1"))
                .path("nextAction").asText()).isEqualTo("FIX_INPUT");
    }

    @Test
    void workbenchFinalWireLimitIncludesItsOwnTruncationSummary() throws Exception {
        var item = emptyShot(f);
        String path = "/api/projects/" + f.project() + "/supervision/phase4b/";
        String scope = "SHOT:" + item.getId();
        for (int i = 0; i < 6; i++) {
            restPost(jwt, path + "dead-end/record", Map.of("stageCode", "VIDEO_PROMPT",
                    "action", "RECORD", "scopeTargetKey", scope, "failedMutationSummary", "抖动" + i,
                    "rejectionCode", "DRIFT", "avoidanceDirective", "先核对参考，再修复。".repeat(30) + i));
        }
        var ctx = restPost(jwt, path + "workbench/checkout", Map.of("stageCode", "VIDEO_PROMPT", "scopeTargetKey",
                scope, "holderId", "bounded", "tokenBudget", 400, "maxBytes", 256, "maxEstimatedTokens", 80)).at("/data/compressedContext");
        assertThat(ctx.path("truncated").asBoolean()).isTrue();
        int bytes = mapper.writeValueAsBytes(ctx).length;
        assertThat(ctx.has("remainingSummary")).isTrue();
        assertThat(bytes).isLessThanOrEqualTo(256);
        assertThat((bytes + 1) / 2).isLessThanOrEqualTo(80);
    }

    @Test
    void unpricedDialogueRollsBackQueueAndPersistsRunHold() throws Exception {
        // 历史项目可能缺少音频上界，新项目默认有价，显式构造历史记录。
        var pools = labelContext.getBean(ProjectBudgetMapper.class);
        pools.ensurePool(f.project());
        pools.update(null, Wrappers.<ProjectBudgetEntity>lambdaUpdate()
                .eq(ProjectBudgetEntity::getProjectId, f.project()).set(ProjectBudgetEntity::getAudioQuoteUpperBound, null));
        var item = emptyShot(f);
        item.setDialogue("等待听审");
        storyboardItemMapper.updateById(item);
        var voice = model("gemini-2.5-pro-preview-tts", 4, "gemini", "http://127.0.0.1:" + port, false);
        var response = tool(projectCredential, "fusion_dialogue_tts_submit", Map.of(
                "projectId", Long.toString(f.project()), "shotId", item.getId().toString(), "requestId", "unquoted",
                "audioModelId", voice.getId().toString(), "productionRunId", Long.toString(run),
                "runEpoch", 1, "expectedVersion", 0, "purpose", "TABLE_READ_VOICE_SAMPLE"));
        assertThat(response.at("/error/code").asText()).as(response.toString()).isEqualTo("QUOTE_UNBOUNDED");
        assertThat(charges.recent(f.project(), null)).isEmpty();
        assertThat(labelContext.getBean(AudioTaskRepository.class).recent(actor)).isEmpty();
        assertThat(runtime.getRun(f.project(), run).status()).isEqualTo("PAUSED");
    }

    private String localChannels() throws Exception {
        var clip = Files.createTempFile(tempDir, "shoot-", ".mp4");
        var frame = Files.createTempFile(tempDir, "guide-", ".png");
        var wave = Files.createTempFile(tempDir, "sample-", ".wav");
        writePng(frame, 320, 180, Color.ORANGE);
        mediaHelper.runFfmpeg(List.of("-f", "lavfi", "-i", "sine=frequency=350:duration=3", wave.toString()), 30);
        mediaHelper.runFfmpeg(List.of("-f", "lavfi", "-i", "testsrc2=size=640x360:rate=12:duration=4", "-i",
                wave.toString(), "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", clip.toString()), 30);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                String path = exchange.getRequestURI().getPath();
                exchange.getRequestBody().readAllBytes();
                String mime = "application/json";
                byte[] payload;
                if (path.startsWith("/v1beta/models/")) {
                    var inline = Map.of("mimeType", "audio/wav", "data", Base64.getEncoder().encodeToString(Files.readAllBytes(wave)));
                    payload = mapper.writeValueAsBytes(Map.of("candidates", List.of(Map.of("content",
                            Map.of("parts", List.of(Map.of("inlineData", inline)))))));
                } else if (path.startsWith("/v1/images/")) {
                    payload = mapper.writeValueAsBytes(Map.of("data", List.of(Map.of("b64_json",
                            Base64.getEncoder().encodeToString(Files.readAllBytes(frame))))));
                } else if (path.endsWith("/content")) {
                    boolean thumbnail = "variant=thumbnail".equals(exchange.getRequestURI().getQuery());
                    mime = thumbnail ? "image/png" : "video/mp4";
                    payload = Files.readAllBytes(thumbnail ? frame : clip);
                } else if (path.startsWith("/v1/videos")) {
                    payload = mapper.writeValueAsBytes(Map.of("id", "shot-1", "status", "completed", "seconds", "4"));
                } else {
                    exchange.sendResponseHeaders(404, -1);
                    return;
                }
                exchange.getResponseHeaders().set("Content-Type", mime);
                exchange.sendResponseHeaders(200, payload.length);
                exchange.getResponseBody().write(payload);
            }
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Test
    void projectToMasterUsesRealAdmissionQueuesLedgerAndEmergencyBrake() throws Exception {
        var all = mcpCredentials.issue("all", actor, "导演", McpProjectCredentials.READ_WRITE, 3600).token();
        var create = Map.<String, Object>of("name", "再见山门", "requestId", "create");
        var created = tool(all, "fusion_project_create", create);
        assertThat(created.path("ok").asBoolean()).as(created.toString()).isTrue();
        long project = created.at("/data/projectId").asLong();
        assertThat(tool(all, "fusion_project_create", create).at("/data/projectId").asLong()).isEqualTo(project);
        assertThat(projectMapper.selectById(project).getOwnerId()).isEqualTo(owner.getId());
        var board = setupBoard(project);
        var item = emptyShot(board);
        item.setFirstFramePrompt("山门街景");
        item.setVideoPrompt("青年抬头望向山门");
        item.setDialogue("再见");
        storyboardItemMapper.updateById(item);
        var runId = createRun(project);
        String url = localChannels();
        var image = model("IMAGE", 2, "openai_compatible", url, false);
        var voice = model("gemini-2.5-flash-preview-tts", 4, "gemini", url, false);
        var video = model("sora-2", 3, "openai_compatible", url, false);
        labelContext.getBean(BudgetObservabilityService.class).updateBudgetConfig(project, null, null, 5, null, true, 15);
        var frame = new LinkedHashMap<String, Object>(Map.of("projectId", Long.toString(project),
                "shotId", item.getId().toString(), "productionRunId", Long.toString(runId), "runEpoch", 1,
                "expectedVersion", item.getVersion(), "requestId", "frame", "purpose", "ANIMATIC_GUIDE_FRAME",
                "frameType", "first", "imageModelId", image.getId().toString()));
        var tts = new LinkedHashMap<>(frame);
        tts.remove("imageModelId");
        tts.remove("frameType");
        tts.put("purpose", "TABLE_READ_VOICE_SAMPLE");
        tts.put("requestId", "voice");
        tts.put("audioModelId", voice.getId().toString());
        tts.put("voice", "Kore");
        String frameTool = "fusion_storyboard_frame_generate";
        String voiceTool = "fusion_dialogue_tts_submit";
        for (var args : List.of(frame, tts)) {
            String operation = args == frame ? frameTool : voiceTool;
            var formal = new LinkedHashMap<>(args);
            formal.put("purpose", "FORMAL_PRINCIPAL_SHOOT");
            formal.put("requestId", "early-" + operation);
            assertThat(tool(all, operation, formal).path("ok").asBoolean()).isFalse();
            long start = System.nanoTime();
            var accepted = tool(all, operation, args);
            long elapsed = Duration.ofNanos(System.nanoTime() - start).toMillis();
            assertThat(accepted.path("ok").asBoolean()).as(accepted.toString()).isTrue();
            assertThat(elapsed).isLessThanOrEqualTo(2000);
            System.out.println(operation + " 受理耗时 " + elapsed + " 毫秒");
            String job = accepted.at("/data/jobId").asText();
            assertThat(charges.find(job).getRunId()).isEqualTo(runId);
            var jobs = labelContext.getBean(GenerationJobRepository.class);
            var provenance = labelContext.getBean(ArtifactProvenance.class);
            String media;
            if (args == frame) {
                await().atMost(Duration.ofSeconds(20)).until(() -> jobs.get(job).state().equals("SUCCEEDED"));
                var imageTask = jobs.submission(jobs.get(job).submissionId());
                media = labelContext.getBean(ImageGenerationService.class).listItems(imageTask.taskId()).getFirst().getImageUrl();
            } else {
                var tasks = labelContext.getBean(AudioTaskRepository.class);
                await().atMost(Duration.ofSeconds(20)).until(() -> tasks.owned(job, actor).getState().equals("COMPLETED"));
                media = labelContext.getBean(AudioTaskService.class).get(job, actor).result().audio().getFirst();
            }
            var query = Map.<String, Object>of("projectId", Long.toString(project), "jobId", job);
            var result = tool(all, "fusion_generation_get", query);
            assertThat(result.at("/data/mediaResourceIds/0").asText()).as(result.toString()).isEqualTo(MediaReference.id(media));
            var other = mcpCredentials.issue(Long.toString(project), actor, "另一凭证", McpProjectCredentials.READ_WRITE, 3600);
            assertThat(tool(other.token(), "fusion_generation_get", query).path("ok").asBoolean()).isFalse();
            assertThat(provenance.purpose(MediaReference.id(media))).isEqualTo(args.get("purpose"));
            // 受理和生成是独立事实。两个不同的执行器都须在生成事务提交时投递真实产物。
            var terminal = events.pullEvents(project, 0L, List.of("MEDIA_GENERATION_TERMINAL"), runId, null, 100)
                    .events().stream().filter(event -> job.equals(event.payload().get("jobId"))).toList();
            assertThat(terminal).singleElement().satisfies(event -> assertThat(event.payload())
                    .containsEntry("terminalStatus", "SUCCEEDED")
                    .containsEntry("modality", args == frame ? "IMAGE" : "AUDIO")
                    .containsEntry("mediaResourceIds", List.of(MediaReference.id(media))));
            assertThatThrownBy(() -> provenance.requireFinal(media)).isInstanceOf(SupervisionException.class);
            assertThat(tool(all, operation, args).at("/data/jobId").asText()).isEqualTo(job);
            assertThat(accepted.path("nextAction").asText()).isEqualTo("WAIT_ASYNC");
        }
        settings.setValue(DispatchGuard.KEY, "true");
        try {
            frame.put("requestId", "guard-frame");
            tts.put("requestId", "guard-voice");
            assertThat(tool(all, frameTool, frame).at("/error/code").asText()).isEqualTo("DISPATCH_GUARD_ACTIVE");
            assertThat(tool(all, voiceTool, tts).at("/error/code").asText()).isEqualTo("DISPATCH_GUARD_ACTIVE");
        } finally {
            settings.setValue(DispatchGuard.KEY, "false");
        }
        var preview = new FormalShootFixture(labelContext).prepare(project, board.episode(), owner.getId(),
                video.getId(), List.of(item.getId()), item.getVideoPrompt());
        assertThatThrownBy(() -> labelContext.getBean(ArtifactProvenance.class).requireFinal(preview))
                .isInstanceOf(SupervisionException.class);
        var shot = storyboardItemMapper.selectById(item.getId());
        var epochs = labelContext.getBean(RunEpochService.class);
        var paused = epochs.control(project, runId, "pause",
                new RunEpochService.Change(1, null, null, null, null), owner.getId());
        var resumed = epochs.control(project, runId, "resume",
                new RunEpochService.Change(paused.runEpoch(), paused.snapshotId(), null, null, null), owner.getId());
        for (var args : List.of(frame, tts)) {
            String operation = args == frame ? frameTool : voiceTool;
            args.put("runEpoch", resumed.runEpoch());
            args.put("requestId", "formal-" + operation);
            args.put("purpose", "FORMAL_PRINCIPAL_SHOOT");
            args.put("expectedVersion", shot.getVersion());
            var accepted = tool(all, operation, args);
            assertThat(accepted.path("ok").asBoolean()).as(accepted.toString()).isTrue();
            String job = accepted.at("/data/jobId").asText();
            if (args == frame) {
                var jobs = labelContext.getBean(GenerationJobRepository.class);
                await().atMost(Duration.ofSeconds(20)).until(() -> jobs.get(job).state().equals("SUCCEEDED"));
            } else {
                var tasks = labelContext.getBean(AudioTaskRepository.class);
                await().atMost(Duration.ofSeconds(20)).until(() -> tasks.owned(job, actor).getState().equals("COMPLETED"));
                var audio = labelContext.getBean(AudioTaskService.class).get(job, actor).result().audio().getFirst();
                assertThat(labelContext.getBean(ArtifactProvenance.class).purpose(MediaReference.id(audio)))
                        .isEqualTo("FORMAL_PRINCIPAL_SHOOT");
            }
        }
        var task = VideoTask.builder().projectId(project).shotId(shot.getId()).modelId(video.getId())
                .productionRunId(runId).runEpoch(resumed.runEpoch()).prompt(shot.getVideoPrompt()).duration(4).ratio("16:9").count(1).build();
        var submission = labelContext.getBean(GenerationSubmissionService.class).video(task, "shoot",
                ResourceCommandContext.user(actor, null), null);
        assertThat(submission.id()).isNotBlank();
        var jobs = labelContext.getBean(GenerationJobRepository.class);
        await().atMost(Duration.ofSeconds(30)).until(() -> jobs.jobs(submission.id()).getFirst().state().equals("SUCCEEDED"));
        var finished = labelContext.getBean(VideoGenerationService.class).listItems(submission.taskId()).getFirst();
        assertThat(finished.getVideoUrl()).isNotBlank();
        shot.setDuration(BigDecimal.valueOf(4));
        shot.setVideoUrl(finished.getVideoUrl());
        storyboardItemMapper.updateById(shot);
        var delivery = labelContext.getBean(DeliverySnapshotService.class);
        var ticket = delivery.freeze(project, board.episode(), runId, null);
        delivery.sign(project, board.episode(), ticket, null, actor.userId());
        // 这段回环媒体来自正弦音源，识别端也使用固定的录音与字幕测试回执。
        Mockito.doReturn(Optional.of("再见")).when(speech).transcribe(Mockito.any(), Mockito.anyLong(), Mockito.anyLong());
        Mockito.doReturn(new SubtitleOcrVerifier.Reading("再见", .99)).when(captions)
                .read(Mockito.any(), Mockito.anyLong(), Mockito.any());
        var master = RenderAwait.publish(labelContext.getBean(PerformanceSoundscapeMasteringService.class), delivery,
                labelContext.getBean(PerformanceSoundscapeMasteringService.class)
                .renderMasteredEpisode(project, new PerformanceSoundscapeMasteringService.MasterRenderRequest(
                        board.episode(), null, 320, 180, 12, false, null, null), actor, false));
        assertThat(master.masteredVideoMediaId()).isNotBlank();
    }

    private Fixture setupBoard(long project) {
        var board = Storyboard.builder().projectId(project).ownerType(1).ownerId(actor.userId())
                .title("分镜").version(0).build();
        storyboardMapper.insert(board);
        var episode = StoryboardEpisode.builder().storyboardId(board.getId()).episodeNumber(1)
                .title("正篇").version(0).build();
        storyboardEpisodeMapper.insert(episode);
        var scene = StoryboardScene.builder().storyboardId(board.getId()).episodeId(episode.getId())
                .sceneNumber("S1").sceneHeading("山门").version(0).build();
        storyboardSceneMapper.insert(scene);
        return new Fixture(project, episode.getId(), scene.getId(), board.getId());
    }
}

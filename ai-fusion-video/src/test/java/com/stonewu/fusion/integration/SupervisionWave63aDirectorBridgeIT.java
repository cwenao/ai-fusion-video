package com.stonewu.fusion.integration;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.common.security.crypto.CredentialCipher;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.entity.project.ProjectMember;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.storyboard.StoryboardScene;
import com.stonewu.fusion.entity.supervision.director.DirectorAudit;
import com.stonewu.fusion.entity.supervision.phase2b.EventOutboxEntity;
import com.stonewu.fusion.entity.supervision.phase2a.VlmCriticReportEntity;
import com.stonewu.fusion.entity.supervision.phase3b.ScreeningRoomNoteEntity;
import com.stonewu.fusion.entity.system.User;
import com.stonewu.fusion.mapper.ai.AiModelMapper;
import com.stonewu.fusion.mapper.ai.ApiConfigMapper;
import com.stonewu.fusion.mapper.supervision.director.DirectorAuditMapper;
import com.stonewu.fusion.mapper.supervision.director.OrcaChannelMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.ScreeningRoomNoteMapper;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.generation.ProjectGenerationScope;
import com.stonewu.fusion.service.generation.ProjectMediaPipeline;
import com.stonewu.fusion.service.mcp.McpProjectCredentials;
import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.supervision.*;
import com.stonewu.fusion.service.system.SystemConfigService;
import com.stonewu.fusion.mapper.supervision.OverrideAuthorizationMapper;
import com.stonewu.fusion.entity.supervision.OverrideAuthorizationEntity;
import com.stonewu.fusion.service.supervision.kernel.EpisodeScheduleCircuitBreakerService.*;
import com.stonewu.fusion.service.supervision.kernel.RunEpochService;
import com.stonewu.fusion.service.supervision.phase2a.OpenAiCompatibleVisionProvider;
import com.stonewu.fusion.service.supervision.phase2b.*;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.*;

@TestPropertySource(properties = {"afv.security.config-encryption.write-enabled=true",
        "afv.security.config-encryption.master-key=0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdee",
        "afv.ops.readonly-token=31415926-abcd-4702-b3ea-8238dbaadb21",
        "afv.security.outbound.allowlist=127.0.0.1", "app.supervision.orca.poll-ms=3600000"})
class SupervisionWave63aDirectorBridgeIT extends SupervisionPhase5IntegrationSupport {
    @Autowired ProductionRunRuntimeService runs;
    @Autowired SystemConfigService settings;
    @Autowired OverrideAuthorizationMapper overrides;
    @Autowired RunEpochService epochs;
    @Autowired ReshootPlanService plans;
    @Autowired CritiqueRulePromotionService rules;
    @Autowired ScreeningRoomNoteMapper notes;
    @Autowired DirectorAuditMapper audit;
    @Autowired OrcaApprovalBridge bridge;
    @Autowired OrcaChannelMapper channels;
    @Autowired DecisionInboxService inbox;
    @Autowired ReactiveEventOutboxService events;
    @Autowired ApiConfigMapper apis;
    @Autowired AiModelMapper models;
    @Autowired CredentialCipher cipher;
    @Autowired OpenAiCompatibleVisionProvider vision;
    private final HttpClient client = HttpClient.newHttpClient();
    private User owner;
    private Fixture f;
    private CanvasActor actor;
    private String jwt;
    private String mcp;
    private String base;
    private HttpServer server;
    private final String secret = UUID.randomUUID().toString();

    @BeforeEach
    void prepare() {
        owner = user();
        actor = new CanvasActor(owner.getId(), null);
        f = fixture(owner, 1);
        jwt = jwt(owner);
        base = "/api/supervision/projects/" + f.project();
        mcp = mcpCredentials.issue(Long.toString(f.project()), actor, "监督", McpProjectCredentials.READ_WRITE, 3600).token();
    }

    @AfterEach
    void close() {
        if (server != null) {
            server.stop(0);
        }
        client.close();
    }

    private String footage() throws Exception {
        var path = Files.createTempFile(tempDir, "source-", ".mp4");
        mediaHelper.runFfmpeg(List.of("-f", "lavfi", "-i", "testsrc2=size=320x180:rate=12:duration=3",
                "-f", "lavfi", "-i", "sine=frequency=440:duration=3", "-c:v", "libx264",
                "-pix_fmt", "yuv420p", "-c:a", "aac", path.toString()), 30);
        return mediaHelper.ingestGuide(f.project(), path, "source.mp4", "video/mp4", "original", actor,
                ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT, MediaKind.VIDEO).id();
    }

    private JsonNode get(String tail) throws Exception {
        var response = rawRequest(jwt, "GET", base + tail, Map.of());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return mapper.readTree(response.body()).path("data");
    }

    private JsonNode post(String tail, Object body) throws Exception {
        return restPost(jwt, base + tail, body).path("data");
    }

    // 后组最后一镜漂移时，前组不能被回滚，后组首镜也不能提前签收。
    @Test
    void driftReopensOnlyTheEntireAffectedGroup() throws Exception {
        flyway.validate();
        var clip = footage();
        var first = shot(f, 1, clip);
        var second = shot(f, 2, clip);
        var scene = StoryboardScene.builder().storyboardId(f.board()).episodeId(f.episode()).sceneNumber("S2")
                .sceneHeading("庭院").version(0).build();
        storyboardSceneMapper.insert(scene);
        var other = new Fixture(f.project(), f.episode(), scene.getId(), f.board());
        var third = shot(other, 3, clip);
        var last = shot(other, 4, clip);
        var groups = get("/signoff/groups?episodeId=" + f.episode());
        assertThat(groups.size()).isEqualTo(2);
        assertThat(groups.at("/1/shots").size()).isEqualTo(2);
        storyboardItemMapper.update(null, Wrappers.<StoryboardItem>lambdaUpdate().eq(StoryboardItem::getId, last.getId())
                .set(StoryboardItem::getGeneratedVideoUrl, "media://" + UUID.randomUUID()));
        var result = post("/signoff/groups", Map.of("groups", groups, "lockApproved", true));
        assertThat(result.at("/0/status").asText()).isEqualTo("SIGNED");
        assertThat(result.at("/1/status").asText()).isEqualTo("REOPENED");
        assertThat(result.at("/1/conflicts/0/current/targetId").asLong()).isEqualTo(last.getId());
        assertThat(result.at("/1/conflicts/0/current/dependencyDigest"))
                .isNotEqualTo(result.at("/1/conflicts/0/expected/dependencyDigest"));
        for (var item : List.of(first, second)) {
            assertThat(governanceService.getSnapshot(f.project(), "shot", item.getId()).state()).isEqualTo("LOCKED");
        }
        for (var item : List.of(third, last)) {
            assertThat(governanceService.getSnapshot(f.project(), "shot", item.getId()).state()).isEqualTo("DRAFT");
        }
    }

    // 真转码、双路计费、放量前后及通过后片源再漂移。
    @Test
    void representativeBudgetScheduleAndRelease() throws Exception {
        var clip = footage();
        var ids = new ArrayList<Long>();
        for (int i = 1; i <= 4; i++) {
            ids.add(shot(f, i, clip).getId());
        }
        long run = runs.createOrGetRun(f.project(), new ProductionRunRuntimeService.CreateOrGetRunRequest(
                "trial", "E1", "director", "reviewer"), owner.getId()).id();
        var schedule = new Plan(LocalDateTime.now().plusDays(1), 0.95, 800, 1000, List.of(
                new Branch("video", List.of(), List.of(5000L, 9000L), 500),
                new Branch("voice", List.of(), List.of(2000L, 3000L), 100)));
        epochs.control(f.project(), run, "schedule", new RunEpochService.Change(1, null, null, schedule, null), owner.getId());
        var source = new ReshootPlanService.Source("global", f.project(), run, 1);
        var impact = post("/lineage/impact", source);
        assertThat(impact.path("affectedShots").size()).isEqualTo(4);
        assertThat(impact.path("representativeRequired").asBoolean()).isTrue();
        assertThat(impact.path("estimatedIncrementalMaxUnits").asLong()).isPositive()
                .isGreaterThanOrEqualTo(impact.path("estimatedIncrementalMinUnits").asLong());
        assertThat(impact.hasNonNull("projectedCompletionAt")).isTrue();
        assertThat(impact.path("latestStartAt").size()).isEqualTo(2);
        assertThat(impact.path("deadlineBreach").asBoolean()).isFalse();
        var scope = new ProjectGenerationScope(f.project(), ProjectMediaPipeline.VIDEO, f.scene(), ids, true,
                "request", "principal", Map.of(), run, 1L);
        assertThatThrownBy(() -> plans.requireBulk(scope)).isInstanceOf(SupervisionException.class);
        var shot = impact.at("/affectedShots/0");
        var request = Map.of("requestId", "pair-1", "source", source, "representativeShotId", ids.getFirst(),
                "targetVersion", shot.path("targetVersion"), "dependencyDigest", shot.path("dependencyDigest"),
                "variants", List.of("LOW", "WARM"));
        settings.setValue(DispatchGuard.KEY, "true");
        try {
            assertThat(rawPost(jwt, base + "/tournaments/representative", request).statusCode()).isEqualTo(503);
            assertThat(plans.totals(f.project()).reservedUnits()).isZero();
        } finally {
            settings.setValue(DispatchGuard.KEY, "false");
        }
        var trial = post("/tournaments/representative", request);
        assertThat(trial.path("candidates").size()).isEqualTo(2);
        assertThat(post("/tournaments/representative", request)).isEqualTo(trial);
        long total = 0;
        for (var candidate : trial.path("candidates")) {
            assertThat(candidate.path("videoUrl").asText()).startsWith("/api/media-content/");
            assertThat(candidate.path("audioUrl").asText()).startsWith("/api/media-content/");
            assertThat(candidate.path("durationMs").asLong()).isBetween(2800L, 3300L);
            assertThat(candidate.path("evidenceGrade").asText()).isEqualTo("LOCAL_PROBE");
            total += candidate.path("actualUnits").asLong();
        }
        assertThat(total).isPositive();
        assertThat(post("/lineage/impact", source).path("spentActualUnits").asLong()).isEqualTo(total);
        var approval = Map.of("representativeApproved", true, "sessionId", trial.path("sessionId"),
                "targetVersion", trial.path("targetVersion"), "dependencyDigest", trial.path("dependencyDigest"),
                "scopeDigest", trial.path("scopeDigest"));
        assertThat(rawPost(jwt, base + "/lineage/approve-representative", approval).statusCode()).isEqualTo(409);
        post("/decisions/" + trial.path("decisionId").asText() + "/decide", Map.of("action", "SELECT_WINNER",
                "expectedVersion", 0, "winnerCandidateId", trial.at("/candidates/0/candidateId")));
        post("/lineage/approve-representative", approval);
        plans.requireBulk(scope);
        assertThat(get("/director/progress").at("/budget/spentActualUnits").asLong()).isEqualTo(total);
        storyboardItemMapper.update(null, Wrappers.<StoryboardItem>lambdaUpdate().eq(StoryboardItem::getId, ids.getFirst())
                .set(StoryboardItem::getVideoPrompt, "重新定调"));
        assertThatThrownBy(() -> plans.requireBulk(scope)).isInstanceOf(SupervisionException.class);
    }

    @Test
    void changedScheduleCannotBeApprovedWithOriginalHold() throws Exception {
        long run = runs.createOrGetRun(f.project(), new ProductionRunRuntimeService.CreateOrGetRunRequest(
                "schedule", "E1", "director", "reviewer"), owner.getId()).id();
        var branches = List.of(new Branch("video", List.of(), List.of(5000L), 0));
        var late = new Plan(LocalDateTime.now().minusMinutes(1), 0.9, 0, 0, branches);
        assertThatThrownBy(() -> epochs.control(f.project(), run, "schedule",
                new RunEpochService.Change(1, null, null, late, null), owner.getId()))
                .isInstanceOf(RunEpochService.Held.class);
        var card = get("/director/decisions").at("/0/items/0");
        assertThat(card.path("dependencyDigest").asText()).hasSize(64);
        var revised = new Plan(LocalDateTime.now().plusHours(1), 0.9, 0, 0, branches);
        epochs.control(f.project(), run, "schedule", new RunEpochService.Change(2, null, null, revised, null), owner.getId());
        var denied = rawPost(jwt, base + "/decisions/" + card.path("decisionId").asText() + "/decide",
                Map.of("action", "APPROVE_SCHEDULE", "expectedVersion", 0));
        assertThat(denied.statusCode()).as(denied.body()).isEqualTo(409);
        assertThat(denied.body()).contains("APPROVAL_EVIDENCE_STALE");
    }

    private JsonNode submit(String category, long id) throws Exception {
        return post("/decisions", Map.of("decisionType", "EPISODE_CUT".equals(category)
                ? "MILESTONE_LOCK" : "EXCEPTION_ESCALATION", "category", category,
                "title", "外部不可见 " + secret, "targetKind", "shot", "targetId", id));
    }

    private String grant(long shot, String action) throws Exception {
        var id = submit("LOCKED_OVERRIDE", shot).path("id").asLong();
        var request = Map.of("action", "GRANT_OVERRIDE", "allowedAction", action, "overrideTtlMinutes", 300);
        var path = "/decisions/" + id + "/decide";
        assertThat(rawPost(mcp, base + path, request).statusCode()).isIn(401, 403);
        var token = post(path, request).path("overrideToken").asText();
        assertThat(token).startsWith("ovr-");
        var saved = overrides.selectOne(Wrappers.<OverrideAuthorizationEntity>lambdaQuery()
                .eq(OverrideAuthorizationEntity::getDecisionId, id));
        assertThat(saved.getAuthToken()).isNotEqualTo(token);
        assertThat(saved.getExpiresAt()).isBeforeOrEqualTo(LocalDateTime.now().plusMinutes(15));
        assertThat(saved.getAllowedAction()).isEqualTo(action);
        assertThat(get("/decisions/" + id).toString()).doesNotContain(token);
        return token;
    }

    private HttpResponse<String> transition(String auth, long shot, String token) throws Exception {
        var req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + base + "/governance/transition"))
                .header("Authorization", "Bearer " + auth).header("Content-Type", "application/json")
                .header("X-Fusion-Override-Token", token)
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(Map.of(
                        "targetKind", "shot", "targetId", shot, "targetState", "IN_REVIEW")))).build();
        return client.send(req, HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void grantsAreBoundAndAtomicAndNeverReemitted() throws Exception {
        var shot = emptyShot(f);
        long id = shot.getId();
        lock(f, "shot", id, owner);
        var second = user();
        projectMemberMapper.insert(ProjectMember.builder().projectId(f.project()).userId(second.getId()).role(2).build());
        var wrongAction = grant(id, "CANVAS_REDLINE");
        assertThat(transition(jwt, id, wrongAction).statusCode()).isEqualTo(403);
        var stale = grant(id, "GOVERNANCE_TRANSITION");
        storyboardItemMapper.update(null, Wrappers.<StoryboardItem>lambdaUpdate().eq(StoryboardItem::getId, id)
                .set(StoryboardItem::getVersion, 6));
        assertThat(transition(jwt, id, stale).statusCode()).isEqualTo(409);
        var token = grant(id, "GOVERNANCE_TRANSITION");
        assertThat(transition(jwt(second), id, token).statusCode()).isEqualTo(403);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var barrier = new CyclicBarrier(2);
            Callable<Integer> apply = () -> {
                barrier.await();
                return transition(jwt, id, token).statusCode();
            };
            var left = pool.submit(apply);
            var right = pool.submit(apply);
            assertThat(List.of(left.get(), right.get()).stream().filter(code -> code == 200).count()).isOne();
        }
        assertThat(transition(jwt, id, token).statusCode()).isIn(403, 409, 423);
        assertThat(audit.selectCount(Wrappers.<DirectorAudit>lambdaQuery().eq(DirectorAudit::getProjectId, f.project())
                .eq(DirectorAudit::getOperation, "CONSUME_GOVERNANCE_TRANSITION"))).isOne();
        assertThat(get("/director/review?episodeId=" + f.episode()).toString()).doesNotContain(token);
        events.publishEvent(f.project(), null, "RUN_STAGE_UPDATED", "shot", id, Map.of("note", token));
        assertThat(eventOutboxMapper.selectList(Wrappers.<EventOutboxEntity>lambdaQuery()
                .eq(EventOutboxEntity::getProjectId, f.project())).toString()).doesNotContain(token);
        assertThat(callMcpRpc(mcp, "resources/read", Map.of("uri", "fusion://projects/" + f.project()
                + "/events/cursors")).toString()).doesNotContain(token);
    }

    // 同一令牌先产生事务内校验错误，回滚后必须仍可在原目标消费一次。
    @Test
    void redlineRollsBackGrantWhenFrameIsOutsideClip() throws Exception {
        String media = footage();
        var shot = shot(f, 1, media);
        lock(f, "shot", shot.getId(), owner);
        critics.insert(VlmCriticReportEntity.builder().projectId(f.project()).targetKind("shot")
                .targetId(shot.getId()).mediaResourceId(media).providerMode("LOCAL_DETERMINISTIC")
                .overallScore(30).verdict("SELF_HEAL_REQUIRED")
                .defectFramesJson(mapper.writeValueAsString(List.of(Map.of(
                        "timestampSec", 2.85, "code", "IDENTITY_BLEED")))).build());
        var triage = restPost(jwt, f.url("attention-triage/build"), Map.of("episodeId", f.episode())).path("data");
        var token = grant(shot.getId(), "CANVAS_REDLINE");
        var path = URI.create("http://localhost:" + port + f.url("canvas-redline/to-prescription"));
        for (int time : List.of(4000, 2400, 2500)) {
            String body = mapper.writeValueAsString(Map.of("episodeId", f.episode(),
                    "previewId", triage.at("/previews/0/id").asLong(), "frameTimeMs", time,
                    "defect", "IDENTITY_BLEED", "box", List.of(.1, .1, .3, .2)));
            var req = HttpRequest.newBuilder(path).header("Authorization", "Bearer " + jwt)
                    .header("Content-Type", "application/json").header("X-Fusion-Override-Token", token)
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build();
            var response = client.send(req, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).as(response.body()).isEqualTo(time == 4000 ? 400 : time == 2400 ? 200 : 403);
        }
        assertThat(storyboardItemMapper.selectById(shot.getId()).getVideoLocked()).isTrue();
        assertThat(audit.selectCount(Wrappers.<DirectorAudit>lambdaQuery().eq(DirectorAudit::getProjectId, f.project())
                .eq(DirectorAudit::getOperation, "CONSUME_CANVAS_REDLINE"))).isOne();
    }

    @Test
    void promotionRequiresReplayAndOnlyAffectsSubsequentWork() throws Exception {
        var shot = emptyShot(f);
        lock(f, "shot", shot.getId(), owner);
        var before = storyboardItemMapper.selectById(shot.getId()).getVersion();
        var note = ScreeningRoomNoteEntity.builder().projectId(f.project()).episodeId(f.episode())
                .resolvedShotId(shot.getId()).episodeTimecodeMs(0L).actionType("ROUTE_REPAIR")
                .directorComment("不要冷光").createdAt(LocalDateTime.now()).build();
        notes.insert(note);
        var draft = post("/critique-rules", new CritiqueRulePromotionService.Draft("SCREENING_NOTE", note.getId(),
                "保持暖光", List.of("夕阳"), List.of("冷光"), List.of(), List.of(f.scene()), 1, 2));
        assertThat(draft.at("/potentialFalseImpactShots/0/lockState").asText()).isEqualTo("LOCKED");
        assertThat(draft.at("/rule/status").asText()).isEqualTo("DRAFT_REPLAYED");
        assertThat(rules.constraints(f.project(), shot.getId())).isEmpty();
        var path = "/critique-rules/" + draft.at("/rule/id").asText();
        assertThat(get("/director/decisions").size()).isEqualTo(1);
        assertThat(rawPost(jwt, base + path + "/activate", Map.of("version", 0, "replayDigest", "old"))
                .statusCode()).isEqualTo(409);
        var confirm = Map.of("version", 0, "replayDigest", draft.path("replayDigest"));
        assertThat(rawPost(mcp, base + path + "/activate", confirm).statusCode()).isIn(401, 403);
        assertThat(post(path + "/activate", confirm).at("/rule/version").asInt()).isOne();
        assertThat(rules.constraints(f.project(), shot.getId())).containsExactly("保持暖光");
        post(path + "/revoke", Map.of("version", 1));
        assertThat(rules.constraints(f.project(), shot.getId())).isEmpty();
        assertThat(storyboardItemMapper.selectById(shot.getId()).getVersion()).isEqualTo(before);
        assertThat(governanceService.getSnapshot(f.project(), "shot", shot.getId()).state()).isEqualTo("LOCKED");
    }

    private HttpResponse<String> callback(String body, String key) throws Exception {
        var req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + base + "/external-approvals/callback"))
                .header("Content-Type", "application/json")
                .header("X-Fusion-Signature", WebhookUrlValidator.signHmacSha256(key, f.project() + "." + body))
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        return client.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private String signedInput(JsonNode decision, String external, long stamp) throws Exception {
        return mapper.writeValueAsString(new OrcaApprovalBridge.Callback(UUID.randomUUID().toString(), stamp, external,
                decision.path("id").asLong(), decision.path("version").asInt(),
                decision.at("/evidence/targetVersion").asInt(), decision.at("/evidence/dependencyDigest").asText(),
                "APPROVE_AND_LOCK", null));
    }

    @Test
    void signedL3OnlyAndOneWinnerEvenWhenBrowserAndOrcaRace() throws Exception {
        var bodies = new CopyOnWriteArrayList<String>();
        var status = new AtomicInteger(200);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/review", exchange -> {
            try (exchange) {
                var body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                if (!WebhookUrlValidator.signHmacSha256(secret, body).equals(
                        exchange.getRequestHeaders().getFirst("X-Fusion-Signature"))) {
                    exchange.sendResponseHeaders(403, -1);
                    return;
                }
                bodies.add(body);
                exchange.sendResponseHeaders(status.get(), -1);
            }
        });
        server.start();
        var path = base + "/external-approvals/";
        assertThat(rawRequest(jwt, "PUT", path + "channel", Map.of("enabled", true, "secretKey", secret,
                "targetUrl", "http://127.0.0.1:" + server.getAddress().getPort() + "/review")).statusCode()).isEqualTo(200);
        assertThat(channels.selectList(null).getFirst().getSecretKey()).startsWith("enc:v1:");
        var link = Map.of("enabled", true, "externalId", "editor", "userId", owner.getId());
        assertThat(rawRequest(jwt, "PUT", path + "bindings", link).statusCode()).isEqualTo(200);
        var shot = emptyShot(f);
        submit("LOCKED_OVERRIDE", shot.getId());
        submit("REWORK_LIMIT", shot.getId());
        bridge.dispatch();
        assertThat(bodies).isEmpty();
        var item = submit("EPISODE_CUT", shot.getId());
        bridge.dispatch();
        bridge.dispatch();
        assertThat(bodies).hasSize(1);
        assertThat(bodies.getFirst()).contains("::orca-visual", "MILESTONE_GATE", "deepLink")
                .doesNotContain(secret, "ovr-", "X-Fusion-Override-Token", "media://");
        long now = Instant.now().getEpochSecond();
        var input = signedInput(item, "editor", now);
        var denied = callback(signedInput(item, "missing", now), secret);
        assertThat(denied.statusCode()).as(denied.body()).isEqualTo(403);
        assertThat(denied.body()).contains("deepLink");
        assertThat(callback(input, "tampered").statusCode()).isEqualTo(403);
        assertThat(callback(signedInput(item, "editor", now - 301), secret).statusCode()).isEqualTo(403);
        assertThat(callback(input.replace(item.at("/evidence/dependencyDigest").asText(), "changed"), secret)
                .statusCode()).isEqualTo(409);
        var disabled = Map.of("enabled", false, "externalId", "editor", "userId", owner.getId());
        assertThat(rawRequest(jwt, "PUT", path + "bindings", disabled).statusCode()).isEqualTo(200);
        assertThat(callback(input, secret).statusCode()).isEqualTo(403);
        assertThat(rawRequest(jwt, "PUT", path + "bindings", link).statusCode()).isEqualTo(200);
        var admin = user();
        var member = ProjectMember.builder().projectId(f.project()).userId(admin.getId()).role(2).build();
        projectMemberMapper.insert(member);
        assertThat(rawRequest(jwt, "PUT", path + "bindings", Map.of("enabled", true, "externalId", "former",
                "userId", admin.getId())).statusCode()).isEqualTo(200);
        projectMemberMapper.deleteById(member.getId());
        assertThat(callback(signedInput(item, "former", now), secret).statusCode()).isEqualTo(403);
        var start = new CyclicBarrier(2);
        long id = item.path("id").asLong();
        try (var pool = Executors.newFixedThreadPool(2)) {
            var web = pool.submit(() -> {
                start.await();
                return rawPost(jwt, base + "/decisions/" + id + "/decide", Map.of("action", "APPROVE_AND_LOCK"));
            });
            var orca = pool.submit(() -> {
                start.await();
                return callback(input, secret);
            });
            var response = orca.get(20, TimeUnit.SECONDS);
            assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
            assertThat(web.get().statusCode()).isEqualTo(response.body().contains("APPLIED") ? 409 : 200);
        }
        assertThat(callback(input, secret).body()).contains("REPLAY");
        assertThat(countEvents(f.project(), "DECISION_RESOLVED")).isOne();
        assertThat(inbox.get(f.project(), id).version()).isOne();
        var drifted = emptyShot(f);
        var stale = submit("EPISODE_CUT", drifted.getId());
        bridge.dispatch();
        storyboardItemMapper.update(null, Wrappers.<StoryboardItem>lambdaUpdate()
                .eq(StoryboardItem::getId, drifted.getId()).set(StoryboardItem::getVideoPrompt, "改变构图"));
        assertThat(callback(signedInput(stale, "editor", now), secret).statusCode()).isEqualTo(409);
        assertThat(inbox.get(f.project(), stale.path("id").asLong()).status()).isEqualTo("PENDING");
        var locked = emptyShot(f);
        lock(f, "shot", locked.getId(), owner);
        var protectedDecision = submit("EPISODE_CUT", locked.getId());
        bridge.dispatch();
        var forbidden = callback(signedInput(protectedDecision, "editor", now)
                .replace("APPROVE_AND_LOCK", "REJECT_WITH_INSTRUCTIONS"), secret);
        assertThat(forbidden.statusCode()).isEqualTo(403);
        assertThat(storyboardItemMapper.selectById(locked.getId()).getVideoLocked()).isTrue();
        status.set(503);
        var next = submit("EPISODE_CUT", emptyShot(f).getId());
        bridge.dispatch();
        assertThat(bodies).hasSize(4);
        assertThat(post("/decisions/" + next.path("id").asText() + "/decide",
                Map.of("action", "APPROVE_AND_LOCK")).path("status").asText()).isEqualTo("APPROVED_LOCKED");
    }

    private HttpResponse<String> ops(String token) throws Exception {
        var req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/ops/queue-summary"));
        if (token != null) {
            req.header("Authorization", "Bearer " + token);
        }
        return client.send(req.GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void eventBacklogAndAgeNeverExposeContent() throws Exception {
        var token = "31415926-abcd-4702-b3ea-8238dbaadb21";
        var before = mapper.readTree(ops(token).body()).at("/queues/afv_event_outbox");
        for (var status : List.of("PENDING", "DEAD_LETTER")) {
            var now = LocalDateTime.now().minusSeconds(3600);
            eventOutboxMapper.insert(EventOutboxEntity.builder().projectId(f.project()).eventType("RUN_STAGE_UPDATED")
                    .aggregateKind("shot").aggregateId(1L).payloadJson(mapper.writeValueAsString(Map.of("secret", secret)))
                    .status(status).attemptCount(1).maxAttempts(1).nextAttemptAt(now).createTime(now).updateTime(now).build());
        }
        var response = ops(token);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        var after = mapper.readTree(response.body()).at("/queues/afv_event_outbox");
        assertThat(after.path("pending_count").asLong()).isEqualTo(before.path("pending_count").asLong() + 1);
        assertThat(after.path("dead_letter_count").asLong()).isEqualTo(before.path("dead_letter_count").asLong() + 1);
        assertThat(after.path("oldest_undelivered_age_seconds").asLong()).isBetween(3599L, 3610L);
        assertThat(response.body()).doesNotContain(secret, "ovr-", "payload", "http://");
        assertThat(ops(null).statusCode()).isIn(401, 403);
        assertThat(ops("invalid").statusCode()).isIn(401, 403);
        assertThat(ops(jwt).statusCode()).isIn(401, 403);
    }

    @Test
    void invalidResourceNumbersAndIncompleteVisionChannel() throws Exception {
        for (var query : List.of("limit=99999999999999999999999999", "cursor=9223372036854775808",
                "limit=2147483648", "runId=9223372036854775808", "cursor=abc")) {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/mcp"))
                    .header("Authorization", "Bearer " + mcp).header("Content-Type", "application/json")
                    .header("Accept", "application/json, text/event-stream").header("MCP-Protocol-Version", "2025-06-18")
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(Map.of(
                            "jsonrpc", "2.0", "id", 1, "method", "resources/read", "params",
                            Map.of("uri", "fusion://projects/" + f.project() + "/events/cursors?" + query))))).build();
            var body = client.send(request, HttpResponse.BodyHandlers.ofString()).body();
            assertThat(mapper.readTree(body).at("/error/code").asInt()).as(body).isEqualTo(400);
            assertThat(body).contains("INVALID_ARGUMENT").doesNotContain("NumberFormatException");
        }
        for (int i = 0; i < 2; i++) {
            var api = ApiConfig.builder().name("视觉 " + i).platform("openai").apiUrl("https://vision.invalid")
                    .apiKey(i == 0 ? "" : cipher.write(secret)).status(1).build();
            apis.insert(api);
            models.insert(AiModel.builder().name("视觉 " + i).code("v-" + i).status(1).modelType(1).supportVision(true)
                    .defaultModel(true).sort(i).apiConfigId(api.getId()).modelProtocol("openai").config("{}").build());
            assertThat(vision.isAvailable()).isEqualTo(i == 1);
        }
    }
}

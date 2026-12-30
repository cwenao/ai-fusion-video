package com.stonewu.fusion.integration;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.dto.supervision.phase5a.Phase5aContracts.*;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.project.Project;
import com.stonewu.fusion.entity.project.ProjectMember;
import com.stonewu.fusion.entity.storyboard.Storyboard;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.storyboard.StoryboardScene;
import com.stonewu.fusion.entity.supervision.IdempotencyLedgerEntity;
import com.stonewu.fusion.entity.supervision.phase2b.EventOutboxEntity;
import com.stonewu.fusion.entity.supervision.phase3b.ShotTierRoutingPlanEntity;
import com.stonewu.fusion.entity.supervision.phase4a.MangaFxLayerSpecEntity;
import com.stonewu.fusion.entity.supervision.phase4b.AgentWorkbenchSessionEntity;
import com.stonewu.fusion.entity.system.User;
import com.stonewu.fusion.mapper.asset.AssetMapper;
import com.stonewu.fusion.mapper.project.ProjectMapper;
import com.stonewu.fusion.mapper.project.ProjectMemberMapper;
import com.stonewu.fusion.mapper.supervision.OverrideAuthorizationMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardEpisodeMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardSceneMapper;
import com.stonewu.fusion.mapper.supervision.IdempotencyLedgerMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.EventOutboxMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.NarrativeBeatNodeMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.ShotTierRoutingPlanMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.MangaFxLayerSpecMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.AgentWorkbenchSessionMapper;
import com.stonewu.fusion.mapper.supervision.phase5a.ActionSequenceStripMapper;
import com.stonewu.fusion.mapper.system.UserMapper;
import com.stonewu.fusion.security.TokenService;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.mcp.McpProjectCredentials;
import com.stonewu.fusion.service.media.MediaIntakeService;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.service.supervision.DecisionInboxService;
import com.stonewu.fusion.service.supervision.ImpactLineageService;
import com.stonewu.fusion.service.supervision.MediaPrecheckService;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetGovernanceState;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.TargetLeaseService;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import com.stonewu.fusion.service.supervision.phase2b.ProductionRunRuntimeService;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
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

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;


@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SupervisionPhase5aCapabilitiesIT {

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
    ProjectMemberMapper members;
    @Autowired
    OverrideAuthorizationMapper grants;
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
    ObjectMapper mapper;

    private final HttpClient http = HttpClient.newHttpClient();

    @Autowired
    ProductionRunRuntimeService runs;
    @Autowired
    DecisionInboxService decisions;
    @Autowired
    EventOutboxMapper events;
    @Autowired
    IdempotencyLedgerMapper ledger;
    @Autowired
    NarrativeBeatNodeMapper beats;
    @Autowired
    MangaFxLayerSpecMapper effects;
    @Autowired
    ShotTierRoutingPlanMapper plans;
    @Autowired
    ActionSequenceStripMapper strips;
    @Autowired
    Phase2aManagedMediaHelper media;
    @Autowired
    Flyway flyway;
    @Autowired
    MediaPrecheckService checks;
    @Autowired
    ImpactLineageService lineage;
    @Autowired
    AgentWorkbenchSessionMapper sessions;

    private CanvasActor actor;
    private Long project;
    private Long foreign;
    private String jwt;
    private String mcp;
    private String base;
    private StoryboardEpisode episode;
    private StoryboardScene scene;

    @BeforeEach
    void createFixture() {
        var user = createUser();
        actor = new CanvasActor(user.getId(), null);
        jwt = tokenService.createToken(user.getId(), user.getUsername(), null).getAccessToken();
        project = createProject(user.getId(), "动作验收").getId();
        foreign = createProject(user.getId(), "隔离项目").getId();
        base = "/api/projects/" + project + "/supervision/phase5a";
        mcp = mcpCredentials.issue(project.toString(), actor, "phase5a", McpProjectCredentials.READ_WRITE, 3600).token();
        var board = Storyboard.builder().projectId(project).title("主分镜").version(0).build();
        storyboardMapper.insert(board);
        episode = StoryboardEpisode.builder().storyboardId(board.getId()).episodeNumber(1).title("初遇").version(0).build();
        episodeMapper.insert(episode);
        scene = StoryboardScene.builder().storyboardId(board.getId()).episodeId(episode.getId()).sceneNumber("1-1")
                .sceneHeading("山门").sortOrder(0).version(0).build();
        sceneMapper.insert(scene);
    }

    @Test
    void locksOnceThroughMcpDerivesBeatsAndNeverMutatesFromOverview() throws Exception {
        flyway.validate();
        var hero = asset(project, "霜");
        var other = asset(foreign, "甲");
        var request = new LinkedHashMap<String, Object>();
        request.put("episodeId", episode.getId().toString());
        request.put("targetDurationSec", 12);
        request.put("newCharacterBudgetMax", 0);
        request.put("newSceneBudgetMax", 0);
        request.put("newPropBudgetMax", 1);
        var opener = Map.of("sceneCode", "山门", "blockType", "VISUAL_ACTION", "estimatedDurationMs", 1000,
                "visualActionText", "霜拔剑", "newAssetDeclarations", List.of(new AssetDeclaration("character", "霜"),
                        new AssetDeclaration("prop", "剑")));
        request.put("blocks", List.of(opener, dialogue(other)));
        expectError("/script-ir/compile-and-gate", request, 403, "ACCESS_DENIED");
        request.put("blocks", List.of(opener, dialogue(hero)));
        var checked = post("/script-ir/compile-and-gate", request);
        assertThat(checked.at("/script/gateStatus").asText()).isEqualTo("PASSED");
        assertThat(checked.path("extractionDraft").size()).isEqualTo(1);
        var lock = Map.of("episodeId", episode.getId().toString(), "scriptVersion", 1);
        assertThat(tool("fusion_script_ir_lock_and_derive", lock).toString()).contains("HUMAN_APPROVAL_REQUIRED");
        var grant = governanceService.issueOverrideAuthorization(project, null, TargetKinds.STORYBOARD_EPISODE,
                episode.getId(), "SINGLE_USE", actor.userId(), "锁稿", 10);
        var authorized = new LinkedHashMap<String, Object>(lock);
        authorized.put("overrideToken", grant.getAuthToken());
        authorized.put("requestId", "derive-script-once");
        var locked = tool("fusion_script_ir_lock_and_derive", authorized);
        assertThat(locked.toString()).contains("LOCKED", "derivedBeatCount");
        assertThat(locked.at("/structuredContent/data/replayed").asText()).isEqualTo("false");
        var receipt = ledger.selectOne(Wrappers.<IdempotencyLedgerEntity>lambdaQuery()
                .eq(IdempotencyLedgerEntity::getProjectId, project)
                .eq(IdempotencyLedgerEntity::getRequestId, "derive-script-once"));
        assertThat(receipt.getRunId()).isNull();
        authorized.remove("overrideToken");
        authorized.put("dispatchId", "redispatch");
        authorized.put("holderId", "replacement-worker");
        var replay = tool("fusion_script_ir_lock_and_derive", authorized);
        assertThat(replay.at("/structuredContent/data/replayed").asText()).isEqualTo("true");
        authorized.put("scriptVersion", 2);
        assertThat(tool("fusion_script_ir_lock_and_derive", authorized).toString()).contains("IDEMPOTENCY_CONFLICT");
        assertThat(beats.selectForUpdate(project, 1, 2).getSummary()).contains("住手");
        assertThat(tool("fusion_script_ir_compile_and_gate", request).toString()).contains("HUMAN_APPROVAL_REQUIRED");
        request.put("overrideToken", grant.getAuthToken());
        assertThat(tool("fusion_script_ir_compile_and_gate", request).toString()).contains("HUMAN_APPROVAL_REQUIRED");
        var before = ledger.selectCount(null);
        assertThat(tool("fusion_phase5a_overview_get", Map.of()).toString()).contains("LOCKED");
        assertThat(ledger.selectCount(null)).isEqualTo(before);
        assertThat(eventCount("SCRIPT_IR_LOCKED_AND_DERIVED")).isOne();
        request.remove("overrideToken");
        request.put("expectedVersion", 1);
        assertThat(post("/script-ir/compile-and-gate", request).at("/script/scriptVersion").asInt()).isEqualTo(2);
        assertThat(post("/script-ir/lock-and-derive", new Lock(episode.getId(), 2)).at("/script/derivedBeatCount").asInt())
                .isEqualTo(2);
    }

    @Test
    void rendersManagedClipsAndInvalidatesStaleOutputUnderFourConcurrentWriters() throws Exception {
        String source = video(project);
        // 首镜只有生成视频，其余镜头使用手工绑定视频，实际合成须能连续读取两类来源。
        var one = shot(1, null);
        one.setGeneratedVideoUrl(MediaReference.of(source));
        shotMapper.updateById(one);
        var two = shot(2, source);
        var three = shot(3, source);
        var spec = new TimeRemap(.5, 2.0, "TWOS", 120);
        var motions = List.of(motion(one, "WIND_UP"), motion(two, "DASH"), motion(three, "CLASH"));
        var request = new Sequence(episode.getId(), "fight", "交锋", motions, spec);
        String path = "/action-sequence/upsert-and-gate";
        var start = new CountDownLatch(1);
        var ready = new CountDownLatch(4);
        try (var pool = Executors.newFixedThreadPool(4)) {
            var results = new ArrayList<Future<JsonNode>>();
            for (int i = 0; i < 4; i++) {
                results.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return post(path, request);
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (var future : results) {
                assertThat(future.get(25, TimeUnit.SECONDS).path("momentumGateStatus").asText()).isEqualTo("PASSED");
            }
        }
        var saved = post(path, request);
        var slots = mapper.readTree(saved.path("compiledMotionSlotsJson").asText()).get(1).path("slots");
        assertThat(slots.size()).isEqualTo(8);
        assertThat(slots.path("atomicActionArc").asText()).contains("DASH", "剑势向右");
        var lease = SupervisionTestActor.as(actor.userId(), () -> leaseService.acquire(project, List.of(new TargetLeaseService.LeaseTarget(
                TargetKinds.STORYBOARD_SCENE, scene.getId())), "director", "d1", 60, "排练")).getFirst();
        expectError(path, request, 409, "LEASE_CONFLICT");
        SupervisionTestActor.as(actor.userId(), () -> leaseService.release(project, lease.leaseToken(), "director"));
        effects.insert(MangaFxLayerSpecEntity.builder().projectId(project).shotId(three.getId())
                .impactFlashFramesJson("[{\"startFrame\":12,\"endFrame\":14,\"invert\":false}]").build());
        String render = "/action-hitstop/render";
        expectError(render, Map.of("sequenceCode", "fight", "timeRemapSpec", Map.of("slowMoFactor", .5,
                "fastStepFactor", 2, "animeStepCadence", "TWOS", "hitStopFreezeMs", 160.1)), 400, "BAD_REQUEST");
        var rendered = post(render, new Render("fight", spec));
        String mediaId = rendered.path("renderedSequenceMediaId").asText();
        Path file = media.copyManagedMediaToTemp(project, mediaId, actor, "verify-", ".mp4");
        try {
            var probe = media.probeFile(file);
            assertThat(probe.hasVideo() && probe.hasAudio()).isTrue();
            assertThat(probe.durationSec()).isBetween(3.55, 3.75);
        } finally {
            media.deleteQuietly(file);
        }
        var renamed = new Sequence(episode.getId(), "fight", "山门交锋", motions, spec);
        assertThat(post(path, renamed).path("renderedSequenceMediaId").asText()).isEqualTo(mediaId);
        var updated = new Sequence(episode.getId(), "fight", "交锋", motions, new TimeRemap(.5, 2.0, "THREES", 160));
        post(path, updated);
        assertThat(strips.selectById(rendered.path("id").asLong()).getRenderedSequenceMediaId()).isNull();
        Path tiny = tempDir.resolve("tiny.mp4");
        media.runFfmpeg(List.of("-f", "lavfi", "-i", "testsrc=s=1x8:r=24:d=1", "-c:v", "libx264",
                "-pix_fmt", "yuv444p", tiny.toString()), 20);
        var narrow = mediaIntakeService.result(tiny, "tiny.mp4", "video/mp4", "tiny-" + project, project,
                ResourceCommandContext.user(actor, null));
        two.setVideoUrl(MediaReference.of(narrow.id()));
        shotMapper.updateById(two);
        expectError(render, new Render("fight", spec), 400, "宽高均须至少为 2 像素");
        two.setVideoUrl(MediaReference.of(video(foreign)));
        shotMapper.updateById(two);
        expectError(render, new Render("fight", spec), 403, "ACCESS_DENIED");
        expectError(render, new Render("fight", new TimeRemap(Double.NaN, 2.0, "TWOS", 120)), 400, "BAD_REQUEST");
    }

    @Test
    void pinsAcrossStagesRestoresFieldChangesAndEscalatesRoundFive() throws Exception {
        var run = runs.createOrGetRun(project, new ProductionRunRuntimeService.CreateOrGetRunRequest(
                "production", "1", "director", null), actor.userId());
        var keys = new ArrayList<String>();
        var heroes = new ArrayList<Asset>();
        for (int i = 0; i < 12; i++) {
            var hero = asset(project, "角色" + i);
            heroes.add(hero);
            keys.add("ASSET:" + hero.getId());
            governanceService.transition(project, TargetKinds.ASSET, hero.getId(), null,
                    TargetGovernanceState.APPROVED, actor.userId(), "已通过", null, true);
        }
        String path = "/run/delta-review/compile";
        var baseline = post(path, new Review(run.id(), null, "SCRIPT", 0, "A", false, keys, "REJECTED"));
        var firstTarget = mapper.readTree(baseline.path("changedTargetsDiffJson").asText()).path(keys.getFirst());
        assertThat(firstTarget.path("snapshotSha256").asText()).matches("[0-9a-f]{64}");
        expectError(path, new Review(run.id(), null, "SHOT_PLAN", 0, "B", false, keys, "REJECTED"),
                409, "REVIEWER_SESSION_CONFLICT");
        expectError(path, new Review(run.id(), null, "SCRIPT", 6, "A", false, keys, "REJECTED"), 400, "BAD_REQUEST");
        var hero = heroes.getFirst();
        hero.setDescription("改为夜景");
        assetMapper.updateById(hero);
        for (int round = 1; round <= 5; round++) {
            var delta = post(path, new Review(run.id(), null, "SCRIPT", round, "A", false, keys, "REJECTED"));
            assertThat(delta.path("noiseReductionRatio").asDouble()).isGreaterThanOrEqualTo(.75);
            assertThat(delta.path("baselineSnapshotSha256")).isEqualTo(baseline.path("currentSnapshotSha256"));
            if (round == 1) {
                assertThat(delta.path("changedTargetsDiffJson").asText()).contains("改为夜景").doesNotContain("aiPrompt");
                assertThat(mapper.readTree(delta.path("unchangedPassedDigestsJson").asText()).size()).isEqualTo(11);
            }
            baseline = delta;
        }
        assertThat(baseline.path("reviewVerdict").asText()).isEqualTo("ESCALATED_TO_HUMAN");
        assertThat(decisions.list(project, "PENDING", "EXCEPTION_ESCALATION")).hasSize(1);
    }

    @Test
    void verifiesWorkbenchAndRunOwnershipAndIncludesMeasuredDownstreamGate() throws Exception {
        var own = runs.createOrGetRun(project, new ProductionRunRuntimeService.CreateOrGetRunRequest(
                "review", "1", "director", "pinned"), actor.userId());
        var other = runs.createOrGetRun(foreign, new ProductionRunRuntimeService.CreateOrGetRunRequest(
                "review", "1", "director", "pinned"), actor.userId());
        var hero = asset(project, "晖");
        var targets = List.of("ASSET:" + hero.getId());
        var session = AgentWorkbenchSessionEntity.builder().principalKey("web:u:" + actor.userId() + ":t:0").runId(other.id()).projectId(foreign)
                .stageCode("SCRIPT").holderId("worker").scopeTargetKey("ASSET:" + asset(foreign, "岚").getId())
                .gateChecklistJson("[]").curatedToolNamesJson("[]").build();
        sessions.insert(session);
        String path = "/run/delta-review/compile";
        expectError(path, new Review(other.id(), null, "SCRIPT", 0, "pinned", false, targets, "PENDING"),
                403, "ACCESS_DENIED");
        expectError(path, new Review(own.id(), session.getId(), "SCRIPT", 0, "pinned", false, targets, "PENDING"),
                403, "ACCESS_DENIED");
        var mediaId = video(project);
        var downstream = shot(1, mediaId);
        var report = checks.runPrecheck(new MediaPrecheckService.PrecheckRequest(project, TargetKinds.SHOT,
                downstream.getId(), mediaId, null, 1.0, null, null, true, actor.userId()), actor);
        lineage.addEdge(project, TargetKinds.ASSET, hero.getId(), TargetKinds.SHOT, downstream.getId(), "DEPENDS_ON");
        var pending = post(path, new Review(own.id(), null, "SCRIPT", 0, "pinned", false, targets, "PENDING"));
        var receipts = mapper.readTree(pending.path("impactedLineageGateReceiptsJson").asText());
        assertThat(receipts.path("SHOT:" + downstream.getId()).path("id").asLong()).isEqualTo(report.id());
        assertThat(mapper.readTree(pending.path("unresolvedBlockersJson").asText())).isNotEmpty();
        expectError(path, new Review(own.id(), null, "SCRIPT", 0, "pinned", false, targets, "PASSED"),
                400, "BAD_REQUEST");
        var editor = createUser();
        members.insert(ProjectMember.builder().projectId(project).userId(editor.getId()).role(3).build());
        var reset = rawPost(tokenService.createToken(editor.getId(), editor.getUsername(), null).getAccessToken(),
                base + path, new Review(own.id(), null, "SCRIPT", 0, "other", true, targets, "REJECTED"));
        assertThat(reset.statusCode()).isEqualTo(403);
        assertThat(reset.body()).contains("HUMAN_APPROVAL_REQUIRED");
        var settled = post(path, new Review(own.id(), null, "SCRIPT", 0, "pinned", false, targets, "REJECTED"));
        assertThat(settled.path("id")).isEqualTo(pending.path("id"));
        assertThat(settled.path("reviewVerdict").asText()).isEqualTo("REJECTED");
        var rebound = post(path, new Review(own.id(), null, "SHOT_PLAN", 0, "new", true, targets, "PENDING"));
        assertThat(rebound.path("pinnedReviewerSessionId").asText()).isEqualTo("new");
        expectError(path, new Review(own.id(), null, "SCRIPT", 1, "pinned", false, targets, "PENDING"),
                409, "REVIEWER_SESSION_CONFLICT");
    }

    @Test
    void enforcesServerWhitelistAndPreservesLockedSourceAndOneEscalation() throws Exception {
        var shot = shot(1, null);
        governanceService.transition(project, TargetKinds.SHOT, shot.getId(), null, TargetGovernanceState.LOCKED,
                actor.userId(), "锁稿", null, true);
        String path = "/provider-gateway/execute-or-record";
        var change = new Gateway("VIDEO", "main", "H3", "SHOT", shot.getId(), 1,
                "AUTHORIZED_TIER_FAILOVER", 410L, "backup", "H2", null);
        expectError(path, change, 403, "UNAUTHORIZED_MODEL_FAILOVER");
        plans.insert(ShotTierRoutingPlanEntity.builder().projectId(project).shotId(shot.getId())
                .shotTier("S_HERO").shotArchetype("CLIMAX_ACTION").selectedModelCode("H3")
                .selectedGenerationMode("FIRST_LAST_FRAME_FLF").dialectFamily("STRUCTURED_8SLOT_H3")
                .budgetPoolTarget("PRODUCTION_POOL").fallbackChainJson("[\"H3\",\"H2\"]").build());
        assertThat(post(path, change).at("/audit/whitelistPolicyRef").asText()).contains("S_HERO");
        expectError(path, new Gateway("VIDEO", "main", "H1", "SHOT", shot.getId(), 1,
                "TIMEOUT", 400L, "main", "H1", 1L), 403, "UNAUTHORIZED_MODEL_FAILOVER");
        var response = post(path, new Gateway("VIDEO", "main", "H3", "SHOT", shot.getId(), 1,
                "SAFETY_FALSE_POSITIVE_SANITIZED", 240L, "main", "H3", null));
        byte[] bytes = shot.getVideoPrompt().getBytes(StandardCharsets.UTF_8);
        assertThat(response.at("/audit/originalPromptSha256").asText())
                .isEqualTo(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
        assertThat(response.at("/audit/sanitizedPromptCopy").asText()).contains("剑气光弧迸射", "寒芒突进");
        assertThat(shotMapper.selectById(shot.getId()).getVideoPrompt()).isEqualTo(shot.getVideoPrompt());
        assertThat(eventCount("PROVIDER_GATEWAY_FAILOVER_OR_SANITIZED")).isEqualTo(2);
        assertThat(response.at("/audit/rollingP95Ms").asLong()).isEqualTo(410);
        for (int attempt : List.of(3, 4)) {
            var blocked = post(path, new Gateway("VIDEO", "main", "H3", "SHOT", shot.getId(), attempt,
                    "TIMEOUT", 700L, "main", "H3", null));
            assertThat(blocked.at("/audit/outcomeType").asText()).isEqualTo("ESCALATED_BLOCKED");
        }
        assertThat(decisions.list(project, "PENDING", "EXCEPTION_ESCALATION")).hasSize(1);
    }

    @Test
    void invalidRetryRetainsSingleUseAuthorizationForCorrectedInput() throws Exception {
        var shot = shot(1, null);
        shot.setDuration(new BigDecimal("1.5"));
        shotMapper.updateById(shot);
        governanceService.transition(project, TargetKinds.SHOT, shot.getId(), null, TargetGovernanceState.LOCKED,
                actor.userId(), "锁稿", null, true);
        var approval = governanceService.issueOverrideAuthorization(project, null, TargetKinds.SHOT, shot.getId(),
                "SINGLE_USE", actor.userId(), "本次重试", 10);
        ObjectNode input = mapper.valueToTree(new Gateway("VIDEO", "main", "H3", "SHOT", shot.getId(), 1,
                "TIMEOUT", 100L, "main", "H3", Long.MAX_VALUE));
        input.put("projectId", project.toString()).put("requestId", "invalid-retry")
                .put("targetId", shot.getId().toString()).put("retryModelId", Long.toString(Long.MAX_VALUE))
                .put("overrideToken", approval.getAuthToken());
        var call = Map.<String, Object>of("name", "fusion_provider_gateway_execute_or_record", "arguments", input);
        var rejected = callMcpRpc(mcp, "tools/call", call);
        // 1.5 秒现在是合法帧合同，下一道真实开拍门禁仍须拒绝，且不得消耗授权。
        assertThat(rejected.toString()).contains("FORMAL_ADMISSION_DENIED", "ANIMATIC_APPROVED")
                .doesNotContain("ROUTING_DURATION_INVALID");
        assertThat(grants.selectById(approval.getId()).getRemainingUses()).isOne();
        shot = shotMapper.selectById(shot.getId());
        shot.setDuration(BigDecimal.ONE);
        shot.setFirstFrameImageUrl(MediaReference.of(video(foreign)));
        shotMapper.updateById(shot);
        input.put("requestId", "foreign-frame");
        assertThat(callMcpRpc(mcp, "tools/call", call).toString()).contains("ACCESS_DENIED");
        assertThat(grants.selectById(approval.getId()).getRemainingUses()).isOne();
    }

    private long eventCount(String type) {
        return events.selectCount(Wrappers.<EventOutboxEntity>lambdaQuery().eq(EventOutboxEntity::getProjectId, project)
                .eq(EventOutboxEntity::getEventType, type));
    }

    private Asset asset(Long owner, String name) {
        var hero = Asset.builder().userId(actor.userId()).projectId(owner).type("character").name(name)
                .aiPrompt("月下折扇与流苏，青衫，山门。".repeat(70)).description("日景")
                .ownerType(1).ownerId(actor.userId()).version(0).build();
        assetMapper.insert(hero);
        return hero;
    }

    private Map<String, Object> dialogue(Asset hero) {
        return Map.of("sceneCode", "山门", "blockType", "DIALOGUE", "estimatedDurationMs", 2000,
                "speakerCharacterId", hero.getId().toString(), "dialogueText", "住手！");
    }

    private StoryboardItem shot(int index, String id) {
        var shot = StoryboardItem.builder().storyboardId(episode.getStoryboardId()).storyboardEpisodeId(episode.getId())
                .storyboardSceneId(scene.getId()).sortOrder(index).shotNumber("1-1-" + index).duration(BigDecimal.ONE)
                .videoUrl(id == null ? null : MediaReference.of(id)).videoPrompt("挥剑斩击，刺杀").version(0).build();
        shotMapper.insert(shot);
        return shot;
    }

    private Motion motion(StoryboardItem item, String phase) {
        return new Motion(item.getId(), phase, 10.0, 15.0, 5.0, "NONE", "剑势向右");
    }

    private String video(Long owner) throws Exception {
        Path path = tempDir.resolve(owner + ".mp4");
        media.runFfmpeg(List.of("-f", "lavfi", "-i", "testsrc2=s=320x180:r=24:d=1",
                "-f", "lavfi", "-i", "sine=frequency=330:duration=1", "-c:v", "libx264", "-preset", "ultrafast",
                "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest", path.toString()), 20);
        return mediaIntakeService.result(path, "clip.mp4", "video/mp4", "it-" + owner, owner,
                ResourceCommandContext.user(actor, null)).id();
    }

    private JsonNode post(String path, Object body) throws Exception {
        return restPost(jwt, base + path, body).path("data");
    }

    private void expectError(String path, Object body, int status, String error) throws Exception {
        var response = rawPost(jwt, base + path, body);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(response.body()).contains(error);
    }

    private JsonNode tool(String name, Map<String, ?> input) throws Exception {
        var args = new LinkedHashMap<String, Object>(input);
        args.put("projectId", project.toString());
        if (!name.equals("fusion_phase5a_overview_get")) {
            args.putIfAbsent("requestId", UUID.randomUUID().toString());
        }
        return callMcpRpc(mcp, "tools/call", Map.of("name", name, "arguments", args));
    }

    private User createUser() {
        User user = User.builder()
                .username("p5a_" + UUID.randomUUID().toString().substring(0, 8))
                .password("$2a$10$dummyhashdummyhashdummyhashdummyhashdummyhashdummyhash1")
                .nickname("Phase5A验收")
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

    private JsonNode restPost(String jwt, String path, Object body) throws Exception {
        HttpResponse<String> resp = rawPost(jwt, path, body);
        assertThat(resp.statusCode()).as("POST %s body=%s", path, resp.body()).isEqualTo(200);
        JsonNode root = mapper.readTree(resp.body());
        assertThat(root.path("code").asInt()).as("POST %s body=%s", path, resp.body()).isEqualTo(0);
        return root;
    }

    private String bearer(String value) {
        var headers = new HttpHeaders();
        headers.setBearerAuth(value);
        return headers.getFirst(HttpHeaders.AUTHORIZATION);
    }

    private HttpResponse<String> rawPost(String jwt, String path, Object body) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header(HttpHeaders.AUTHORIZATION, bearer(jwt))
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
                .build();
        return http.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode callMcpRpc(String token, String method, Map<String, Object> params) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/mcp"))
                .header(HttpHeaders.AUTHORIZATION, bearer(token))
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

package com.stonewu.fusion.integration;

import com.stonewu.fusion.entity.media.MediaBindingEntity;
import com.stonewu.fusion.mapper.media.MediaBindingMapper;
import com.stonewu.fusion.entity.media.MediaResourceEntity;
import com.stonewu.fusion.mapper.media.MediaResourceMapper;
import org.springframework.context.ApplicationContext;
import com.stonewu.fusion.service.supervision.ApprovalDependencyDigestService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.entity.ai.AgentRun;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.asset.AssetItem;
import com.stonewu.fusion.entity.generation.GenerationSubmissionEntity;
import com.stonewu.fusion.entity.generation.ImageItem;
import com.stonewu.fusion.entity.generation.ImageTask;
import com.stonewu.fusion.entity.project.Project;
import com.stonewu.fusion.entity.project.ProjectMember;
import com.stonewu.fusion.entity.script.Script;
import com.stonewu.fusion.entity.script.ScriptEpisode;
import com.stonewu.fusion.entity.script.ScriptSceneItem;
import com.stonewu.fusion.entity.storyboard.Storyboard;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.storyboard.StoryboardScene;
import com.stonewu.fusion.entity.supervision.ComputeLedgerEntity;
import com.stonewu.fusion.entity.supervision.IdempotencyLedgerEntity;
import com.stonewu.fusion.entity.supervision.OverrideAuthorizationEntity;
import com.stonewu.fusion.entity.system.User;
import com.stonewu.fusion.mapper.ai.AgentRunMapper;
import com.stonewu.fusion.mapper.ai.AiModelMapper;
import com.stonewu.fusion.mapper.ai.ApiConfigMapper;
import com.stonewu.fusion.mapper.asset.AssetItemMapper;
import com.stonewu.fusion.mapper.asset.AssetMapper;
import com.stonewu.fusion.mapper.generation.GenerationSubmissionMapper;
import com.stonewu.fusion.mapper.generation.ImageItemMapper;
import com.stonewu.fusion.mapper.generation.ImageTaskMapper;
import com.stonewu.fusion.mapper.project.ProjectMapper;
import com.stonewu.fusion.mapper.project.ProjectMemberMapper;
import com.stonewu.fusion.mapper.script.ScriptEpisodeMapper;
import com.stonewu.fusion.mapper.script.ScriptMapper;
import com.stonewu.fusion.mapper.script.ScriptSceneItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardEpisodeMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardSceneMapper;
import com.stonewu.fusion.mapper.supervision.ComputeLedgerMapper;
import com.stonewu.fusion.mapper.supervision.IdempotencyLedgerMapper;
import com.stonewu.fusion.mapper.supervision.OverrideAuthorizationMapper;
import com.stonewu.fusion.mapper.system.UserMapper;
import com.stonewu.fusion.security.TokenService;
import com.stonewu.fusion.service.ai.run.kernel.AgentKernelSnapshotPayload;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.canvas.model.CanvasValueType;
import com.stonewu.fusion.service.generation.ProjectMediaCompletion;
import com.stonewu.fusion.service.generation.job.GenerationRequestRepository;
import com.stonewu.fusion.service.mcp.McpProjectCredentials;
import com.stonewu.fusion.service.mcp.McpProjectFailure;
import com.stonewu.fusion.service.media.MediaIntakeService;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.resource.ResourceCommandService;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.service.resource.model.ResourcePatchCommand;
import com.stonewu.fusion.service.supervision.BudgetObservabilityService;
import com.stonewu.fusion.service.supervision.IdempotencyLedgerService;
import com.stonewu.fusion.service.supervision.ImpactLineageService;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.SupervisionRequestContext;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetGovernanceState;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.TargetLeaseService;
import com.stonewu.fusion.service.supervision.runtime.ExecutionPrincipal;
import com.stonewu.fusion.service.supervision.runtime.PrincipalScope;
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

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 五项核心能力端到端集成、安全边界与并发竞态回归测试
 * （真实 Spring Boot HTTP + MySQL 8.4 + Flyway V1.1.4.4.8 + Redis + FFmpeg + Managed Media + Fusion MCP）
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SupervisionFiveCapabilitiesIT {
    @Autowired
    ApplicationContext context;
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
        properties.add("video.compose.ffmpeg-path", () -> "ffmpeg");
        properties.add("video.compose.ffprobe-path", () -> "ffprobe");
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
    AgentRunMapper agentRunMapper;
    @Autowired
    ImageTaskMapper imageTaskMapper;
    @Autowired
    ImageItemMapper imageItemMapper;
    @Autowired
    GenerationSubmissionMapper submissionMapper;
    @Autowired
    GenerationRequestRepository generationRequests;
    @Autowired
    ComputeLedgerMapper computeLedgerMapper;
    @Autowired
    OverrideAuthorizationMapper overrideMapper;
    @Autowired
    TokenService tokenService;
    @Autowired
    McpProjectCredentials mcpCredentials;
    @Autowired
    MediaIntakeService mediaIntakeService;
    @Autowired
    ProjectMediaCompletion projectMediaCompletion;
    @Autowired
    MediaResourceMapper mediaRecords;
    @Autowired
    MediaBindingMapper mediaBindings;
    @Autowired
    ResourceCommandService resourceCommandService;
    @Autowired
    TargetGovernanceService governanceService;
    @Autowired
    TargetLeaseService leaseService;
    @Autowired
    IdempotencyLedgerService idempotencyLedger;
    @Autowired
    ImpactLineageService lineageService;
    @Autowired
    BudgetObservabilityService budgetService;
    @Autowired
    CanvasJson json;
    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    AiModelMapper models;
    @Autowired
    ProjectMemberMapper members;
    @Autowired
    ApiConfigMapper providers;
    @Autowired
    IdempotencyLedgerMapper reservations;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void concurrentMcpWritesAndVideoAdmissionsAreScopedToCredentials() throws Exception {
        var owner = createUser();
        var actor = new CanvasActor(owner.getId(), null);
        var project = createProject(owner.getId(), "凭证隔离").getId();
        String id = project.toString();
        var first = mcpCredentials.issue(id, actor, "执行一", McpProjectCredentials.READ_WRITE, 3600);
        var second = mcpCredentials.issue(id, actor, "执行二", McpProjectCredentials.READ_WRITE, 3600);
        var board = Storyboard.builder().projectId(project).title("并行制作").ownerType(1)
                .ownerId(owner.getId()).version(0).build();
        storyboardMapper.insert(board);
        var ep = StoryboardEpisode.builder().storyboardId(board.getId()).episodeNumber(1).version(0).build();
        storyboardEpisodeMapper.insert(ep);
        var scene = StoryboardScene.builder().storyboardId(board.getId()).episodeId(ep.getId())
                .sceneNumber("1").version(0).build();
        storyboardSceneMapper.insert(scene);
        var shot = StoryboardItem.builder().storyboardId(board.getId()).storyboardEpisodeId(ep.getId())
                .storyboardSceneId(scene.getId()).shotNumber("1").content("夜景").videoPrompt("窗外下雨")
                .generatedVideoUrl("/media/completed.mp4").version(0).build();
        storyboardItemMapper.insert(shot);
        String target = "SHOT:" + shot.getId();
        String tool = "fusion_dead_end_memory_record_or_list";
        var write = Map.<String, Object>of("projectId", id, "requestId", "same", "action", "RECORD",
                "scopeTargetKey", target, "stageCode", "VIDEO_PROMPT", "failedMutationSummary", "晃动",
                "rejectionCode", "SHAKE", "avoidanceDirective", "固定机位");
        try (var pool = Executors.newFixedThreadPool(2)) {
            var ready = new CountDownLatch(2);
            var calls = new ArrayList<Future<JsonNode>>();
            for (int index = 0; index < 2; index++) {
                calls.add(pool.submit(() -> {
                    ready.countDown();
                    assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
                    return mcpCall(first.token(), tool, write);
                }));
            }
            int executed = 0;
            for (var call : calls) {
                var response = call.get(30, TimeUnit.SECONDS);
                if (response.path("ok").asBoolean()) {
                    assertThat(response.at("/data/memory/hitCount").asInt()).isOne();
                    if (!response.at("/data/replayed").asBoolean()) {
                        executed++;
                    }
                } else {
                    assertThat(response.at("/error/code").asText()).isEqualTo("REQUEST_IN_PROGRESS");
                }
            }
            assertThat(executed).isOne();
        }
        var replayArgs = new HashMap<>(write);
        replayArgs.put("holderId", "redispatched");
        replayArgs.put("activeOnly", null);
        assertThat(mcpCall(first.token(), tool, replayArgs).at("/data/replayed").asBoolean()).isTrue();
        assertThat(mcpCall(second.token(), tool, write).at("/data/memory/hitCount").asInt()).isEqualTo(2);

        var checkout = Map.<String, Object>of("projectId", id, "requestId", "checkout", "holderId", "worker-1",
                "stageCode", "VIDEO_PROMPT", "scopeTargetKey", target);
        var session = mcpCall(first.token(), "fusion_workbench_checkout", checkout).at("/data/session");
        long leaseId = session.at("/leaseIds/0").asLong();
        assertThat(leaseId).isPositive();
        String proof = session.at("/leaseTokens/0").asText();
        var targetArgs = Map.<String, Object>of("projectId", id, "targetKind", "shot", "targetId", shot.getId().toString());
        String jwt = tokenService.createToken(owner.getId(), owner.getUsername(), null).getAccessToken();
        var base = "/api/supervision/projects/" + project;
        for (var response : List.of(mcpCall(second.token(), "fusion_governance_lease_list", targetArgs),
                mcpCall(second.token(), "fusion_governance_state_get", targetArgs),
                restGet(jwt, base + "/leases"), restGet(jwt, base + "/governance/target?targetKind=shot&targetId=" + shot.getId()))) {
            assertThat(response.findValue("leaseId").asLong()).isEqualTo(leaseId);
            assertThat(response.findValue("ownedByCurrentPrincipal").asBoolean()).isFalse();
            assertThat(response.findValue("leaseToken")).isNull();
            assertThat(response.findValue("leaseTokens")).isNull();
        }
        assertThat(restGet(jwt, "/api/projects/" + project + "/supervision/phase4b/workbench/sessions?holderId=worker-1")
                .path("data").size()).isZero();
        var otherWorker = new HashMap<>(checkout);
        otherWorker.put("requestId", "checkout-other");
        otherWorker.put("holderId", "worker-2");
        assertThat(mcpCall(first.token(), "fusion_workbench_checkout", otherWorker)
                .at("/error/code").asText()).isEqualTo("LEASE_CONFLICT");
        assertThat(mcpCall(second.token(), "fusion_workbench_checkout", checkout)
                .at("/error/code").asText()).isEqualTo("LEASE_CONFLICT");
        var stolen = Map.<String, Object>of("projectId", id, "requestId", "stolen", "holderId", "worker-1",
                "leaseToken", proof);
        for (String op : List.of("fusion_governance_lease_renew", "fusion_governance_lease_release")) {
            assertThat(mcpCall(second.token(), op, stolen).at("/error/code").asText()).isEqualTo("LEASE_CONFLICT");
        }
        var transition = new HashMap<>(targetArgs);
        transition.putAll(stolen);
        transition.put("targetState", "IN_REVIEW");
        transition.put("expectedVersion", 0);
        assertThat(mcpCall(second.token(), "fusion_governance_state_transition", transition)
                .at("/error/code").asText()).isEqualTo("LEASE_CONFLICT");
        transition.remove("leaseToken");
        // 激活 VIDEO_PROMPT 后，越界状态流转在进入租约层之前即被拒绝。
        assertThat(mcpCall(first.token(), "fusion_governance_state_transition", transition)
                .at("/error/code").asText()).isEqualTo("ACCESS_DENIED");
        var commit = Map.<String, Object>of("projectId", id, "requestId", "abort", "holderId", "worker-1",
                "sessionId", session.path("id").asText(), "abort", true, "leaseTokens", List.of(proof));
        assertThat(mcpCall(second.token(), "fusion_workbench_commit_stage", commit)
                .at("/error/code").asText()).isEqualTo("HOLDER_MISMATCH");
        var released = mcpCall(first.token(), "fusion_workbench_commit_stage", commit);
        assertThat(released.at("/data/session/sessionStatus").asText()).isEqualTo("ABORTED");
        assertThat(released.findValue("leaseTokens")).isNull();

        // 只验收真实异步受理、计费和回执。编排地址限定本用例的应用端口，无外部模型。
        var local = ApiConfig.builder().name("本地受理").platform("openai_compatible").textProtocol("openai")
                .apiUrl("http://127.0.0.1:" + port + "/admission-only").apiKey(UUID.randomUUID().toString()).build();
        providers.insert(local);
        var model = AiModel.builder().name("本地受理").code("admission-only").modelType(1)
                .apiConfigId(local.getId()).modelProtocol("openai").config("{}").build();
        models.insert(model);
        var routed = AiModel.builder().name("本地视频").code("routed-video").modelType(3)
                .apiConfigId(local.getId()).modelProtocol("openai").config("{}").build();
        models.insert(routed);
        new FormalShootFixture(context).prepare(project, ep.getId(), owner.getId(), routed.getId(),
                List.of(shot.getId()), "窗外下雨");
        var video = Map.<String, Object>of("projectId", id, "requestId", "same-video",
                "sceneId", scene.getId().toString(), "shotId", shot.getId().toString(),
                "orchestrationModelId", model.getId().toString());
        var runs = new ArrayList<String>();
        for (var credential : List.of(first, second)) {
            var admitted = mcpCall(credential.token(), "fusion_storyboard_video_generate", video);
            assertThat(admitted.at("/error/code").asText()).isEmpty();
            String runId = admitted.at("/data/runId").asText();
            assertThat(runId).isNotBlank();
            runs.add(runId);
            var replay = mcpCall(credential.token(), "fusion_storyboard_video_generate", video);
            assertThat(replay.at("/data/replayed").asBoolean()).isTrue();
            assertThat(replay.at("/data/runId").asText()).isEqualTo(runId);
            assertThat(budgetService.isRunAlreadyCharged(project, runId)).isTrue();
        }
        assertThat(runs).doesNotHaveDuplicates();
        assertThat(mcpCall(second.token(), "fusion_generation_get", Map.of("projectId", id, "runId", runs.getFirst()))
                .at("/error/code").asText()).isEqualTo("RESOURCE_NOT_FOUND");
    }

    private Long createLeaseShot(Long projectId, Long ownerId) {
        Storyboard board = Storyboard.builder()
                .projectId(projectId).title("并发分镜").ownerType(1).ownerId(ownerId).version(0).build();
        storyboardMapper.insert(board);
        StoryboardEpisode episode = StoryboardEpisode.builder()
                .storyboardId(board.getId()).episodeNumber(1).title("第一集").version(0).build();
        storyboardEpisodeMapper.insert(episode);
        StoryboardScene scene = StoryboardScene.builder().storyboardId(board.getId()).episodeId(episode.getId())
                .sceneNumber("1-1").sceneHeading("街头").version(0).build();
        storyboardSceneMapper.insert(scene);
        StoryboardItem target = StoryboardItem.builder().storyboardId(board.getId())
                .storyboardEpisodeId(episode.getId()).storyboardSceneId(scene.getId())
                .shotNumber("1").content("抢占目标").version(0).build();
        storyboardItemMapper.insert(target);
        return target.getId();
    }

    @Test
    void revokedAndDowngradedCredentialsCannotReplayAndOnlyManagersCanForceRelease() throws Exception {
        var owner = createUser();
        var editor = createUser();
        var project = createProject(owner.getId(), "释放权限").getId();
        Long shotId = createLeaseShot(project, owner.getId());
        var member = ProjectMember.builder().userId(editor.getId()).projectId(project).role(3).build();
        members.insert(member);
        var actor = new CanvasActor(editor.getId(), null);
        var credential = mcpCredentials.issue(project.toString(), actor, "受限执行", McpProjectCredentials.READ_WRITE, 3600);
        var args = Map.<String, Object>of("projectId", project.toString(), "requestId", "original",
                "holderId", "worker", "targets", List.of(Map.of("targetKind", "shot", "targetId", shotId.toString())));
        String acquire = "fusion_governance_lease_acquire";
        var grant = mcpCall(credential.token(), acquire, args).at("/data/leases/0");
        long leaseId = grant.path("leaseId").asLong();
        assertThat(leaseId).isPositive();
        String editorJwt = tokenService.createToken(editor.getId(), editor.getUsername(), null).getAccessToken();
        String ownerJwt = tokenService.createToken(owner.getId(), owner.getUsername(), null).getAccessToken();
        String path = "/api/supervision/projects/" + project + "/leases/release";
        var force = Map.of("leaseId", leaseId, "force", true);
        assertThat(restPostRaw(editorJwt, path, force).statusCode()).isEqualTo(403);
        assertThat(restPostRaw(ownerJwt, path, Map.of("holderId", "worker",
                "leaseToken", grant.path("leaseToken").asText())).statusCode()).isEqualTo(409);
        var newRequest = new HashMap<>(args);
        newRequest.put("requestId", "reacquire");
        assertThat(mcpCall(credential.token(), acquire, newRequest).at("/error/code").asText()).isEqualTo("LEASE_CONFLICT");
        member.setRole(4);
        members.updateById(member);
        assertThat(restPostRaw(editorJwt, path, force).statusCode()).isEqualTo(403);
        assertThat(mcpCall(credential.token(), acquire, args).at("/error/code").asText()).isEqualTo("ACCESS_DENIED");
        member.setRole(3);
        members.updateById(member);
        var principal = new ExecutionPrincipal(editor.getId(), null, credential.credentialId());
        mcpCredentials.revoke(project.toString(), credential.credentialId(), actor);
        assertThatThrownBy(() -> PrincipalScope.runWith(principal, "worker", () ->
                leaseService.renew(project, grant.path("leaseToken").asText(), "worker", 60)))
                .isInstanceOfSatisfying(McpProjectFailure.class, ex -> assertThat(ex.getCode()).isEqualTo(401));
        assertThat(PrincipalScope.current()).isNull();
        var summary = restPost(ownerJwt, path, force).path("data");
        assertThat(summary.path("leaseId").asLong()).isEqualTo(leaseId);
        assertThat(summary.path("status").asText()).isEqualTo("RELEASED");
        assertThat(summary.has("leaseToken")).isFalse();
    }

    @Test
    void failedAndExpiredReservationsCanRetryWithoutStaleCompletion() {
        var user = createUser().getId();
        var project = createProject(user, "过期执行隔离").getId();
        SupervisionTestActor.as(user, () -> {
            var params = Map.of("shot", 1);
            var failure = new IllegalStateException("中断");
            assertThatThrownBy(() -> idempotencyLedger.executeIdempotent(project, user, "TEST", "retry", params, () -> {
                MediaIoBoundary.requireOutsideTransaction();
                throw failure;
            })).isSameAs(failure);
            var row = reservations.selectOne(Wrappers.<IdempotencyLedgerEntity>lambdaQuery()
                    .eq(IdempotencyLedgerEntity::getProjectId, project));
            assertThat(row.getStatus()).isEqualTo("FAILED");
            assertThat(row.getErrorCode()).isNotBlank();
            var success = new IdempotencyLedgerService.LedgerResult("new", json.object(params), false);
            assertThatThrownBy(() -> idempotencyLedger.executeIdempotent(project, user, "TEST", "retry", params, () -> {
                MediaIoBoundary.requireOutsideTransaction();
                assertThatThrownBy(() -> idempotencyLedger.executeIdempotent(
                        project, user, "TEST", "retry", params, () -> success))
                        .isInstanceOfSatisfying(SupervisionException.class, ex -> {
                            assertThat(ex.getCode()).isEqualTo(409);
                            assertThat(ex.getErrorCode()).isEqualTo("REQUEST_IN_PROGRESS");
                        });
                reservations.update(null, Wrappers.<IdempotencyLedgerEntity>lambdaUpdate()
                        .eq(IdempotencyLedgerEntity::getId, row.getId())
                        .set(IdempotencyLedgerEntity::getLockedUntil, LocalDateTime.now().minusSeconds(1)));
                idempotencyLedger.executeIdempotent(project, user, "TEST", "retry", params, () -> success);
                return new IdempotencyLedgerService.LedgerResult("expired", json.object(params), false);
            })).isInstanceOfSatisfying(SupervisionException.class,
                    ex -> assertThat(ex.getErrorCode()).isEqualTo("EXECUTION_SUPERSEDED"));
            assertThat(reservations.selectById(row.getId()).getRunId()).isEqualTo("new");
            return null;
        });
    }

    @Test
    void endToEndFiveCapabilitiesOverRealRestAndMcp() throws Exception {
        // 0. 准备真实用户、JWT、MCP 写凭证与项目创作数据
        User user = createUser();
        CanvasActor actor = new CanvasActor(user.getId(), null);
        String jwt = tokenService.createToken(user.getId(), user.getUsername(), null).getAccessToken();

        Project project = createProject(user.getId(), "五能力验收短剧");
        Long projectId = project.getId();

        Project foreignProject = createProject(user.getId(), "隔离跨项目验证");
        var mcpCred = mcpCredentials.issue(projectId.toString(), actor, "验收写凭证", McpProjectCredentials.READ_WRITE, 3600);
        String mcpToken = mcpCred.token();

        Script script = Script.builder()
                .projectId(projectId)
                .title("总剧本")
                .ownerType(1)
                .ownerId(user.getId())
                .scope(2)
                .version(0)
                .build();
        scriptMapper.insert(script);

        ScriptEpisode sEp = ScriptEpisode.builder()
                .scriptId(script.getId())
                .episodeNumber(1)
                .title("第 1 集")
                .version(0)
                .build();
        scriptEpisodeMapper.insert(sEp);

        Asset heroAsset = Asset.builder()
                .userId(user.getId())
                .projectId(projectId)
                .type("character")
                .name("林舟")
                .ownerType(1)
                .ownerId(user.getId())
                .version(0)
                .build();
        assetMapper.insert(heroAsset);

        AssetItem heroItem = AssetItem.builder()
                .assetId(heroAsset.getId())
                .itemType("front")
                .name("林舟-雨夜风衣")
                .aiPrompt("冷色调雨夜风衣立绘")
                .imageUrl("/media/hero.png")
                .version(0)
                .build();
        assetItemMapper.insert(heroItem);

        ScriptSceneItem scene1 = ScriptSceneItem.builder()
                .scriptId(script.getId())
                .episodeId(sEp.getId())
                .sceneNumber("1-1")
                .sceneHeading("外景 旧书店 雨夜")
                .characterAssetIds(json.write(List.of(heroAsset.getId())))
                .version(0)
                .build();
        scriptSceneMapper.insert(scene1);

        ScriptSceneItem scene2Missing = ScriptSceneItem.builder()
                .scriptId(script.getId())
                .episodeId(sEp.getId())
                .sceneNumber("1-2")
                .sceneHeading("内景 阁楼 深夜")
                .sceneAssetId(999999L) // 故意制造悬空引用
                .version(0)
                .build();
        scriptSceneMapper.insert(scene2Missing);

        Storyboard board = Storyboard.builder()
                .projectId(projectId)
                .scriptId(script.getId())
                .title("总分镜")
                .ownerType(1)
                .ownerId(user.getId())
                .version(0)
                .build();
        storyboardMapper.insert(board);

        StoryboardEpisode bEp = StoryboardEpisode.builder()
                .storyboardId(board.getId())
                .scriptEpisodeId(sEp.getId())
                .episodeNumber(1)
                .title("第 1 集分镜")
                .version(0)
                .build();
        storyboardEpisodeMapper.insert(bEp);

        StoryboardScene bScene1 = StoryboardScene.builder()
                .storyboardId(board.getId())
                .episodeId(bEp.getId())
                .sceneNumber("1-1")
                .sceneHeading("外景 旧书店 雨夜")
                .version(0)
                .build();
        storyboardSceneMapper.insert(bScene1);

        StoryboardItem shot1Independent = StoryboardItem.builder()
                .storyboardId(board.getId())
                .storyboardEpisodeId(bEp.getId())
                .storyboardSceneId(bScene1.getId())
                .shotNumber("S01")
                .content("雨滴敲打书店玻璃特写")
                .videoPrompt("慢动作雨滴滑落旧书店橱窗")
                .generatedVideoUrl("/media/shot1.mp4")
                .version(0)
                .build();
        storyboardItemMapper.insert(shot1Independent);

        StoryboardItem shot2Dependent = StoryboardItem.builder()
                .storyboardId(board.getId())
                .storyboardEpisodeId(bEp.getId())
                .storyboardSceneId(bScene1.getId())
                .shotNumber("S01") // 故意重复镜号
                .content("林舟推门进入书店")
                .videoPrompt("林舟身穿雨衣推开木门")
                .characterIds(json.write(List.of(heroItem.getId())))
                .generatedVideoUrl("/media/shot2.mp4")
                .version(0)
                .build();
        storyboardItemMapper.insert(shot2Dependent);

        StoryboardItem shot3Dependent = StoryboardItem.builder()
                .storyboardId(board.getId())
                .storyboardEpisodeId(bEp.getId())
                .storyboardSceneId(bScene1.getId())
                .shotNumber("S03")
                .content("林舟拿起桌上信封")
                .videoPrompt("中景，林舟伸手拿起旧信封")
                .characterIds(json.write(List.of(heroItem.getId())))
                .generatedVideoUrl("/media/shot3.mp4")
                .version(0)
                .build();
        storyboardItemMapper.insert(shot3Dependent);

        // =========================================================================
        // 能力一：乐观锁、TTL 并发租约、幂等账本、锁稿防覆写与授权放行
        // =========================================================================
        var transOk = mcpCall(mcpToken, "fusion_governance_state_transition", Map.of(
                "projectId", projectId.toString(),
                "requestId", "tr-1",
                "targetKind", "assetItem",
                "targetId", heroItem.getId().toString(),
                "expectedVersion", 0,
                "targetState", "IN_REVIEW"));
        assertThat(transOk.at("/ok").asBoolean()).isTrue();
        assertThat(transOk.at("/data/governance/version").asInt()).isEqualTo(1);

        var versionConflict = mcpCall(mcpToken, "fusion_governance_state_transition", Map.of(
                "projectId", projectId.toString(),
                "requestId", "tr-stale",
                "targetKind", "assetItem",
                "targetId", heroItem.getId().toString(),
                "expectedVersion", 0,
                "targetState", "DRAFT"));
        assertThat(versionConflict.at("/ok").asBoolean()).isFalse();
        assertThat(versionConflict.at("/error/code").asText()).isEqualTo("VERSION_CONFLICT");

        var replay = SupervisionTestActor.as(user.getId(), () -> idempotencyLedger.executeIdempotent(projectId, user.getId(), "GEN_TEST", "idem-1",
                Map.of("target", 1), () -> new IdempotencyLedgerService.LedgerResult("run-001", json.object(Map.of("runId", "run-001")), false)));
        assertThat(replay.replayed()).isFalse();
        var replay2 = SupervisionTestActor.as(user.getId(), () -> idempotencyLedger.executeIdempotent(projectId, user.getId(), "GEN_TEST", "idem-1",
                Map.of("target", 1), () -> new IdempotencyLedgerService.LedgerResult("run-002", json.object(Map.of("runId", "run-002")), false)));
        assertThat(replay2.replayed()).isTrue();
        assertThat(replay2.runId()).isEqualTo("run-001");
        assertThatThrownBy(() -> SupervisionTestActor.as(user.getId(), () -> idempotencyLedger.executeIdempotent(projectId, user.getId(), "GEN_TEST", "idem-1",
                Map.of("target", 999), () -> new IdempotencyLedgerService.LedgerResult("run-003", json.object(Map.of()), false))))
                .isInstanceOf(SupervisionException.class)
                .extracting(ex -> ((SupervisionException) ex).getErrorCode())
                .isEqualTo("IDEMPOTENCY_CONFLICT");

        var leaseA = mcpCall(mcpToken, "fusion_governance_lease_acquire", Map.of(
                "projectId", projectId.toString(),
                "requestId", "lease-a-1",
                "holderId", "worker-A",
                "dispatchId", "dispatch-01",
                "ttlSeconds", 120,
                "targets", List.of(Map.of("targetKind", "assetItem", "targetId", heroItem.getId().toString()))));
        assertThat(leaseA.at("/ok").asBoolean()).isTrue();
        String leaseTokenA = leaseA.at("/data/leases/0/leaseToken").asText();

        var leaseConflict = mcpCall(mcpToken, "fusion_governance_lease_acquire", Map.of(
                "projectId", projectId.toString(),
                "requestId", "lease-b-1",
                "holderId", "worker-B",
                "targets", List.of(Map.of("targetKind", "assetItem", "targetId", heroItem.getId().toString()))));
        assertThat(leaseConflict.at("/error/code").asText()).isEqualTo("LEASE_CONFLICT");

        assertThatThrownBy(() -> SupervisionTestActor.as(user.getId(), () -> SupervisionRequestContext.runWith(
                new SupervisionRequestContext.Scope("worker-B", "d-2", null, false),
                () -> resourceCommandService.patch(
                        new ResourcePatchCommand("patch-conflict-1", CanvasValueType.ASSET_ITEM, heroItem.getId(),
                                0, json.object(Map.of("name", "非法覆写")), 0),
                        ResourceCommandContext.user(actor, null)))))
                .isInstanceOf(SupervisionException.class)
                .extracting(ex -> ((SupervisionException) ex).getErrorCode())
                .isEqualTo("LEASE_CONFLICT");

        var renewed = mcpCall(mcpToken, "fusion_governance_lease_renew", Map.of(
                "projectId", projectId.toString(),
                "requestId", "lease-a-renew",
                "leaseToken", leaseTokenA,
                "holderId", "worker-A",
                "ttlSeconds", 240));
        assertThat(renewed.at("/ok").asBoolean()).isTrue();

        var released = mcpCall(mcpToken, "fusion_governance_lease_release", Map.of(
                "projectId", projectId.toString(),
                "requestId", "lease-a-release",
                "leaseToken", leaseTokenA,
                "holderId", "worker-A"));
        assertThat(released.at("/ok").asBoolean()).isTrue();

        // =========================================================================
        // 能力二：确定性 4 维 Gate + 托管媒体安全预检（含 P1-3 跨项目拒绝与 media:// 解析）
        // =========================================================================
        var badGate = mcpCall(mcpToken, "fusion_governance_gate_check", Map.of(
                "projectId", projectId.toString(),
                "requireMediaReady", true));
        assertThat(badGate.at("/ok").asBoolean()).isTrue();
        assertThat(badGate.at("/data/passed").asBoolean()).isFalse();
        assertThat(badGate.at("/data/metrics/missingSceneIds").toString()).contains(scene2Missing.getId().toString());
        assertThat(badGate.at("/data/metrics/danglingReferenceCount").asInt()).isGreaterThanOrEqualTo(1);
        assertThat(badGate.at("/data/metrics/duplicateShotCount").asInt()).isGreaterThanOrEqualTo(1);

        scene2Missing.setSceneAssetId(heroAsset.getId());
        scriptSceneMapper.updateById(scene2Missing);
        StoryboardScene bScene2 = StoryboardScene.builder()
                .storyboardId(board.getId())
                .episodeId(bEp.getId())
                .sceneNumber("1-2")
                .sceneHeading("内景 阁楼 深夜")
                .version(0)
                .build();
        storyboardSceneMapper.insert(bScene2);
        StoryboardItem shot4Scene2 = StoryboardItem.builder()
                .storyboardId(board.getId())
                .storyboardEpisodeId(bEp.getId())
                .storyboardSceneId(bScene2.getId())
                .shotNumber("S04")
                .content("阁楼台灯下拆信")
                .videoPrompt("暖黄台灯照亮拆信双手")
                .generatedVideoUrl("/media/shot4.mp4")
                .version(0)
                .build();
        storyboardItemMapper.insert(shot4Scene2);
        shot2Dependent.setShotNumber("S02");
        storyboardItemMapper.updateById(shot2Dependent);

        var goodGate = restPost(jwt, "/api/supervision/projects/" + projectId + "/gates/evaluate",
                Map.of("requireMediaReady", true));
        assertThat(goodGate.at("/data/passed").asBoolean()).isTrue();
        assertThat(goodGate.at("/data/metrics/scriptSceneCoveragePct").asDouble()).isEqualTo(100.0);

        // 2.2 将真实 FFmpeg 视频样本注册为项目托管媒体，使用 media://... URL 触发安全预检
        Path okVideo = tempDir.resolve("ok-shot1-" + UUID.randomUUID() + ".mp4");
        runFfmpeg("-f", "lavfi", "-i", "testsrc2=size=320x180:rate=24:duration=2",
                "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000:duration=2",
                "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest", okVideo.toString());
        var managedOk = mediaIntakeService.result(okVideo, "ok-shot1.mp4", "video/mp4",
                "intake-ok-" + UUID.randomUUID(), projectId, ResourceCommandContext.user(actor, null));

        var precheckOk = restPost(jwt, "/api/supervision/projects/" + projectId + "/prechecks/run", Map.of(
                "targetKind", "shot",
                "targetId", shot1Independent.getId(),
                "mediaUrl", MediaReference.of(managedOk.id()),
                "expectedDurationSec", 2.0,
                "expectAudio", true));
        assertThat(precheckOk.at("/data/passed").asBoolean()).isTrue();
        assertThat(precheckOk.at("/data/governanceState").asText()).isEqualTo("IN_REVIEW");
        assertThat(precheckOk.at("/data/mediaResourceId").asText()).isEqualTo(managedOk.id());

        Path blackVideo = tempDir.resolve("bad-shot4-" + UUID.randomUUID() + ".mp4");
        runFfmpeg("-f", "lavfi", "-i", "color=c=black:s=320x180:r=24:d=2",
                "-f", "lavfi", "-i", "anullsrc=r=48000:cl=stereo",
                "-t", "2", "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest", blackVideo.toString());
        var managedBad = mediaIntakeService.result(blackVideo, "bad-shot4.mp4", "video/mp4",
                "intake-bad-" + UUID.randomUUID(), projectId, ResourceCommandContext.user(actor, null));

        var precheckBad = restPost(jwt, "/api/supervision/projects/" + projectId + "/prechecks/run", Map.of(
                "targetKind", "shot",
                "targetId", shot4Scene2.getId(),
                "mediaResourceId", managedBad.id(),
                "expectAudio", true));
        assertThat(precheckBad.at("/data/passed").asBoolean()).isFalse();
        assertThat(precheckBad.at("/data/status").asText()).isEqualTo("PRECHECK_FAILED");
        assertThat(precheckBad.at("/data/defectCodes").toString()).contains("BLACK_SCREEN_DETECTED");

        // P1-3: 跨项目托管媒体预检被确定性拒绝 (403 ACCESS_DENIED)，且传入非托管宿主机路径被拒绝 (400)
        var foreignMedia = mediaIntakeService.result(okVideo, "foreign.mp4", "video/mp4",
                "intake-foreign-" + UUID.randomUUID(), foreignProject.getId(), ResourceCommandContext.user(actor, null));
        HttpResponse<String> crossProjectResp = restPostRaw(jwt, "/api/supervision/projects/" + projectId + "/prechecks/run", Map.of(
                "targetKind", "shot",
                "targetId", shot1Independent.getId(),
                "mediaResourceId", foreignMedia.id()));
        assertThat(crossProjectResp.statusCode()).isEqualTo(403);
        assertThat(crossProjectResp.body()).contains("ACCESS_DENIED");

        HttpResponse<String> hostPathResp = restPostRaw(jwt, "/api/supervision/projects/" + projectId + "/prechecks/run", Map.of(
                "targetKind", "shot",
                "targetId", shot1Independent.getId(),
                "mediaUrl", "/etc/passwd"));
        assertThat(hostPathResp.statusCode()).isEqualTo(400);

        // =========================================================================
        // 能力三：人类决策台锁稿 -> 防覆写拦截 -> 单次覆写授权放行
        // =========================================================================
        var milestone = mcpCall(mcpToken, "fusion_decision_submit", Map.of(
                "projectId", projectId.toString(),
                "requestId", "dec-asset-lock",
                "decisionType", "MILESTONE_LOCK",
                "category", "ASSET_LOOKDEV",
                "title", "林舟定妆基准图定稿锁稿",
                "targetKind", "assetItem",
                "targetId", heroItem.getId().toString()));
        assertThat(milestone.at("/ok").asBoolean()).isTrue();
        long lockDecisionId = milestone.at("/data/decision/id").asLong();

        var approvedLock = restPost(jwt, "/api/supervision/projects/" + projectId + "/decisions/" + lockDecisionId + "/decide",
                Map.of("action", "APPROVE_AND_LOCK", "note", "风衣质感与眼神光定妆合格，锁稿作为全剧标杆"));
        assertThat(approvedLock.at("/data/status").asText()).isEqualTo("APPROVED_LOCKED");

        assertThatThrownBy(() -> resourceCommandService.patch(
                new ResourcePatchCommand("overwrite-blocked", CanvasValueType.ASSET_ITEM, heroItem.getId(),
                        0, json.object(Map.of("name", "私自篡改定妆")), 0),
                ResourceCommandContext.user(actor, null)))
                .isInstanceOf(SupervisionException.class)
                .extracting(ex -> ((SupervisionException) ex).getErrorCode())
                .isEqualTo("LOCKED_OVERWRITE_FORBIDDEN");

        var overrideReq = mcpCall(mcpToken, "fusion_decision_submit", Map.of(
                "projectId", projectId.toString(),
                "requestId", "dec-override-1",
                "decisionType", "EXCEPTION_ESCALATION",
                "category", "LOCKED_OVERRIDE",
                "title", "申请微调林舟雨夜风衣领口细节",
                "targetKind", "assetItem",
                "targetId", heroItem.getId().toString()));
        long overrideDecisionId = overrideReq.at("/data/decision/id").asLong();

        var overrideGranted = restPost(jwt, "/api/supervision/projects/" + projectId + "/decisions/" + overrideDecisionId + "/decide",
                Map.of("action", "GRANT_OVERRIDE", "grantMode", "SINGLE_USE", "note", "允许单次微调领口"));
        String grantId = overrideGranted.at("/data/overrideGrantId").asText();
        assertThat(grantId).matches("grant-[0-9a-f]{32}");

        var queriedDecision = mcpCall(mcpToken, "fusion_decision_get", Map.of(
                "projectId", projectId.toString(),
                "decisionId", Long.toString(overrideDecisionId)));
        // 站内批准人独占授权令牌，项目凭证只能读回裁决状态。
        assertThat(queriedDecision.at("/data/decision/status").asText()).isEqualTo("OVERRIDE_GRANTED");
        assertThat(queriedDecision.toString()).doesNotContain(grantId);

        // =========================================================================
        // 能力四：全链路血缘同步、批量局部签收、上游变更级联标脏、最小重跑清单
        // =========================================================================
        var syncedLineage = mcpCall(mcpToken, "fusion_lineage_sync", Map.of(
                "projectId", projectId.toString(),
                "requestId", "lin-sync-1"));
        assertThat(syncedLineage.at("/ok").asBoolean()).isTrue();
        assertThat(syncedLineage.at("/data/edgeCount").asInt()).isGreaterThanOrEqualTo(4);

        var firstApproval = dependencies.target(projectId, "shot", shot1Independent.getId());
        var thirdApproval = dependencies.target(projectId, "shot", shot3Dependent.getId());
        var rejection = dependencies.target(projectId, "shot", shot2Dependent.getId());
        var signOff = restPost(jwt, "/api/supervision/projects/" + projectId + "/signoff/batch", Map.of(
                "approvals", List.of(
                        Map.of("targetKind", "shot", "targetId", shot1Independent.getId(), "note", "镜头1合格锁稿",
                                "targetVersion", firstApproval.targetVersion(), "dependencyDigest", firstApproval.dependencyDigest()),
                        Map.of("targetKind", "shot", "targetId", shot3Dependent.getId(), "note", "镜头3合格锁稿",
                                "targetVersion", thirdApproval.targetVersion(), "dependencyDigest", thirdApproval.dependencyDigest())),
                "rejections", List.of(
                        Map.of("targetKind", "shot", "targetId", shot2Dependent.getId(),
                                "defectTags", List.of("CHARACTER_COLLAPSE", "LIP_SYNC_MISMATCH"),
                                "timecode", "00:01.2",
                                "note", "角色侧脸崩坏且口型偏慢",
                                "targetVersion", rejection.targetVersion(), "dependencyDigest", rejection.dependencyDigest())),
                "lockApproved", true));
        assertThat(signOff.at("/data/approvedTargets")).hasSize(2);
        assertThat(signOff.at("/data/rejectedTargets")).hasSize(1);
        // P2: 锁定镜头同步 StoryboardItem.videoLocked = true
        assertThat(storyboardItemMapper.selectById(shot1Independent.getId()).getVideoLocked()).isTrue();

        var diff = restGet(jwt, "/api/supervision/projects/" + projectId
                + "/signoff/diff?targetKind=shot&targetId=" + shot2Dependent.getId());
        assertThat(diff.at("/data/revisions")).isNotEmpty();
        assertThat(diff.at("/data/governance/state").asText()).isEqualTo("REJECTED");

        SupervisionTestActor.as(user.getId(), () -> SupervisionRequestContext.runWith(
                new SupervisionRequestContext.Scope("worker-A", "d-3", grantId, false),
                () -> resourceCommandService.patch(
                        new ResourcePatchCommand("patch-with-override", CanvasValueType.ASSET_ITEM, heroItem.getId(),
                                0, json.object(Map.of("name", "林舟-雨夜风衣v2")), 0),
                        ResourceCommandContext.user(actor, null))));

        var shot3Gov = governanceService.getSnapshot(projectId, TargetKinds.SHOT, shot3Dependent.getId());
        var shot1Gov = governanceService.getSnapshot(projectId, TargetKinds.SHOT, shot1Independent.getId());
        assertThat(shot3Gov.state()).isEqualTo(TargetGovernanceState.DIRTY.name());
        assertThat(shot3Gov.dirtySourceKind()).isEqualTo(TargetKinds.ASSET_ITEM);
        assertThat(shot3Gov.dirtySourceId()).isEqualTo(heroItem.getId());
        assertThat(shot1Gov.state()).isEqualTo(TargetGovernanceState.LOCKED.name());

        var manifest = mcpCall(mcpToken, "fusion_lineage_manifest_get", Map.of("projectId", projectId.toString()));
        assertThat(manifest.at("/ok").asBoolean()).isTrue();
        String manifestJson = manifest.toString();
        assertThat(manifestJson).contains(shot3Dependent.getId().toString());
        assertThat(manifestJson).contains(shot4Scene2.getId().toString());
        assertThat(manifestJson).doesNotContain("\"targetId\":" + shot1Independent.getId());

        // =========================================================================
        // 能力五：审美回流记忆读取、工序漏斗大盘、算力超预算硬拦截与提额解锁
        // =========================================================================
        var aestheticCtx = mcpCall(mcpToken, "fusion_aesthetic_context_get", Map.of("projectId", projectId.toString()));
        assertThat(aestheticCtx.at("/ok").asBoolean()).isTrue();
        assertThat(aestheticCtx.at("/data/exemplars")).isNotEmpty();
        assertThat(aestheticCtx.at("/data/avoidanceRules")).isNotEmpty();
        assertThat(aestheticCtx.at("/data/promptConstraintBlock").asText()).contains("CHARACTER_COLLAPSE");

        restPut(jwt, "/api/supervision/projects/" + projectId + "/budget", Map.of(
                "maxComputeUnits", 60,
                "warningThresholdPct", 80,
                "imageUnitCost", 10,
                "videoUnitCost", 50,
                "hardStopEnabled", true));

        budgetService.checkAndConsume(projectId, "STORYBOARD_VIDEO", 1, "run-v1", "req-v1", user.getId());

        SupervisionException budgetEx = null;
        try {
            budgetService.checkAndConsume(projectId, "STORYBOARD_VIDEO", 1, "run-v2", "req-v2", user.getId());
        } catch (SupervisionException ex) {
            budgetEx = ex;
        }
        assertThat(budgetEx).isNotNull();
        assertThat(budgetEx.getErrorCode()).isEqualTo("BUDGET_EXCEEDED");
        long budgetDecisionId = Long.parseLong(budgetEx.getDetails().get("decisionId").toString());

        var topUp = restPost(jwt, "/api/supervision/projects/" + projectId + "/decisions/" + budgetDecisionId + "/decide",
                Map.of("action", "APPROVE_BUDGET_TOPUP", "approvedBudgetUnits", 200, "note", "批准追加本集补拍算力"));
        assertThat(topUp.at("/data/status").asText()).isEqualTo("BUDGET_APPROVED");

        var afterTopUp = budgetService.checkAndConsume(projectId, "STORYBOARD_VIDEO", 1, "run-v2", "req-v2", user.getId());
        assertThat(afterTopUp.consumedUnits()).isEqualTo(100);
        assertThat(afterTopUp.maxComputeUnits()).isEqualTo(260);

        var funnel = mcpCall(mcpToken, "fusion_observability_funnel_get", Map.of("projectId", projectId.toString()));
        assertThat(funnel.at("/ok").asBoolean()).isTrue();
        assertThat(funnel.at("/data/budget/consumedUnits").asInt()).isEqualTo(100);
        assertThat(funnel.at("/data/budget/videoRuns").asInt()).isEqualTo(2);
    }

    /**
     * [P0-1] 回归测试：
     * 用例 A：持有活跃写入租约期间，后台 ProjectMediaCompletion.poll() 异步回填生成图片成功且不被自身租约阻断；
     * 用例 B：LOCKED 资产凭 SINGLE_USE overrideToken 授权重生成，入口消费令牌后后台回填成功写回新图并触发下游血缘标脏，
     * 再次无新令牌修改仍确定性返回 LOCKED_OVERWRITE_FORBIDDEN。
     */
    @Test
    void p0_asyncCompletionWritebackWithActiveLeaseAndSingleUseOverrideAndCascade() throws Exception {
        User user = createUser();
        CanvasActor actor = new CanvasActor(user.getId(), null);
        Project project = createProject(user.getId(), "P0-1异步回填验收");
        Long projectId = project.getId();

        Asset asset = Asset.builder()
                .userId(user.getId()).projectId(projectId).type("character").name("苏白")
                .ownerType(1).ownerId(user.getId()).version(0).build();
        assetMapper.insert(asset);

        AssetItem item = AssetItem.builder()
                .assetId(asset.getId()).itemType("front").name("苏白-初始立绘")
                .aiPrompt("初始立绘提示词").version(0).build();
        assetItemMapper.insert(item);

        Storyboard board = Storyboard.builder()
                .projectId(projectId).title("分镜").ownerType(1).ownerId(user.getId()).version(0).build();
        storyboardMapper.insert(board);
        StoryboardEpisode ep = StoryboardEpisode.builder()
                .storyboardId(board.getId()).episodeNumber(1).title("E1").version(0).build();
        storyboardEpisodeMapper.insert(ep);
        StoryboardScene sc = StoryboardScene.builder()
                .storyboardId(board.getId()).episodeId(ep.getId()).sceneNumber("1-1").sceneHeading("大厅").version(0).build();
        storyboardSceneMapper.insert(sc);
        StoryboardItem downstreamShot = StoryboardItem.builder()
                .storyboardId(board.getId()).storyboardEpisodeId(ep.getId()).storyboardSceneId(sc.getId())
                .shotNumber("S1").content("苏白登场").characterIds(json.write(List.of(item.getId()))).version(0).build();
        storyboardItemMapper.insert(downstreamShot);

        // 建立血缘并锁定下游镜头
        lineageService.syncFromProject(projectId);
        governanceService.transition(projectId, TargetKinds.SHOT, downstreamShot.getId(), 0,
                TargetGovernanceState.LOCKED, user.getId(), "下游镜头先锁稿", null, true);

        // 用例 A：worker-A 持有活跃写入租约，后台线程无 SupervisionRequestContext 调用 ProjectMediaCompletion.poll() 回填新图
        var acquired = SupervisionTestActor.as(user.getId(), () -> leaseService.acquire(projectId, List.of(new TargetLeaseService.LeaseTarget("assetItem", item.getId())),
                "worker-A", "disp-p01", 300, "generating"));
        String managedImg1 = createManagedPng(projectId, actor, Color.CYAN, "img-a");
        // 混版时旧工作者已入库但尚未回填的图像没有用途，仍须保留租约、版本和真实绑定。
        String originalImage = MediaReference.id(managedImg1);
        assertThat(mediaRecords.update(null, Wrappers.<MediaResourceEntity>lambdaUpdate()
                .eq(MediaResourceEntity::getId, originalImage).set(MediaResourceEntity::getPurpose, null))).isOne();
        Object pollResultA = runAssetCompletionPoll(projectId, actor, asset.getId(), item.getId(), 0, 0, managedImg1, "新立绘提示词A");
        assertThat(pollResultA).isNotNull();
        AssetItem afterA = assetItemMapper.selectById(item.getId());
        assertThat(afterA.getImageUrl()).isEqualTo(managedImg1);
        assertThat(mediaBindings.selectList(Wrappers.<MediaBindingEntity>lambdaQuery()
                .eq(MediaBindingEntity::getResourceId, item.getId())
                .eq(MediaBindingEntity::getResourceType, "assetItem")
                .eq(MediaBindingEntity::getFieldName, "imageUrl"))).singleElement().satisfies(binding -> {
                    assertThat(binding.getMediaId()).isEqualTo(originalImage);
                    assertThat(binding.getPurpose()).isNull();
                });
        assertThat(afterA.getVersion()).isEqualTo(1);

        // 释放租约并锁定上游资产 + 恢复下游镜头为 LOCKED
        SupervisionTestActor.as(user.getId(), () -> leaseService.release(projectId, acquired.getFirst().leaseToken(), "worker-A"));
        governanceService.transition(projectId, TargetKinds.ASSET_ITEM, item.getId(), null,
                TargetGovernanceState.LOCKED, user.getId(), "定妆锁稿", null, true);
        governanceService.transition(projectId, TargetKinds.SHOT, downstreamShot.getId(), null,
                TargetGovernanceState.LOCKED, user.getId(), "重新锁稿", null, true);

        // 用例 B：签发 SINGLE_USE overrideToken -> 模拟 MCP 入口消费为 remainingUses=0 -> 后台异步回填成功并触发下游血缘标脏！
        OverrideAuthorizationEntity singleUse = governanceService.issueOverrideAuthorization(
                projectId, null, TargetKinds.ASSET_ITEM, item.getId(), "SINGLE_USE", user.getId(), "允许单次重绘", 60);
        governanceService.requireWritable(projectId, TargetKinds.ASSET_ITEM, item.getId(),
                true, true, singleUse.getAuthToken(), false);
        assertThat(overrideMapper.selectById(singleUse.getId()).getRemainingUses()).isZero();

        Asset assetAfterA = assetMapper.selectById(asset.getId());
        String managedImg2 = createManagedPng(projectId, actor, Color.MAGENTA, "img-b");
        Object pollResultB = runAssetCompletionPoll(projectId, actor, asset.getId(), item.getId(),
                afterA.getVersion(), assetAfterA.getVersion(), managedImg2, "覆写重绘提示词B");
        assertThat(pollResultB).isNotNull();
        assertThat(assetItemMapper.selectById(item.getId()).getImageUrl()).isEqualTo(managedImg2);

        // 验证下游血缘级联标脏在受信回填中照常触发
        var downstreamAfter = governanceService.getSnapshot(projectId, TargetKinds.SHOT, downstreamShot.getId());
        assertThat(downstreamAfter.state()).isEqualTo(TargetGovernanceState.DIRTY.name());
        assertThat(downstreamAfter.dirtySourceKind()).isEqualTo(TargetKinds.ASSET_ITEM);
        assertThat(downstreamAfter.dirtySourceId()).isEqualTo(item.getId());

        // 再次无新令牌发起 regenerate=true 必须确定性拦截 LOCKED_OVERWRITE_FORBIDDEN
        assertThatThrownBy(() -> governanceService.requireWritable(
                projectId, TargetKinds.ASSET_ITEM, item.getId(), true, true, singleUse.getAuthToken(), false))
                .isInstanceOf(SupervisionException.class)
                .extracting(ex -> ((SupervisionException) ex).getErrorCode())
                .isEqualTo("LOCKED_OVERWRITE_FORBIDDEN");
    }

    /**
     * [P0-2] 回归测试：
     * 用例 A：设置项目剩余预算恰好等于 1x（10 单元），MCP 入口扣减一次后，子执行器以 parentRunId=mcp-... 复用同一 runId 不再二次扣费；
     * 用例 B：携带 SINGLE_USE 令牌与有限预算对非本项目目标发起 MCP 生成，请求拒绝且预算与令牌剩余次数均保持不变。
     */
    @Test
    void p0_mcpGenerationChargesExactly1xAndNeverBurnsBudgetOrTokenOnForeignTarget() throws Exception {
        User user = createUser();
        CanvasActor actor = new CanvasActor(user.getId(), null);
        Project projectA = createProject(user.getId(), "P0-2预算精确扣费");
        Project projectB = createProject(user.getId(), "P0-2外项目");
        Long projectId = projectA.getId();

        // 预算硬上限恰好等于 1x（10 单元）
        budgetService.updateBudgetConfig(projectId, 10, 80, 10, 50, true);

        String mcpRootRunId = "mcp-" + "a".repeat(60);
        // 入口一次扣减 10 单元
        var afterEntry = budgetService.checkAndConsume(projectId, "ASSET_IMAGE", 1, mcpRootRunId, "req-1x", user.getId());
        assertThat(afterEntry.consumedUnits()).isEqualTo(10);

        // 模拟后台执行器携带同一 rootRunId 再次调用 checkAndConsume：因 runId 已入账，幂等跳过二次扣费且不会报 BUDGET_EXCEEDED！
        var afterExecutor = budgetService.checkAndConsume(projectId, "ASSET_IMAGE", 1, mcpRootRunId, "tool-req-1", user.getId());
        assertThat(afterExecutor.consumedUnits()).isEqualTo(10);
        assertThat(budgetService.isRunAlreadyCharged(projectId, mcpRootRunId)).isTrue();
        Long ledgerCount = computeLedgerMapper.selectCount(Wrappers.<ComputeLedgerEntity>lambdaQuery()
                .eq(ComputeLedgerEntity::getProjectId, projectId)
                .eq(ComputeLedgerEntity::getRunId, mcpRootRunId));
        assertThat(ledgerCount).isEqualTo(1L);

        // 用例 B：先在本项目签发授权，再将资产归属改为外项目，验证历史授权也不能越权生成。
        Asset foreignAsset = Asset.builder()
                .userId(user.getId()).projectId(projectId).type("character").name("外项目角色")
                .ownerType(1).ownerId(user.getId()).version(0).build();
        assetMapper.insert(foreignAsset);
        AssetItem foreignItem = AssetItem.builder()
                .assetId(foreignAsset.getId()).itemType("front").name("外项目立绘").version(0).build();
        assetItemMapper.insert(foreignItem);

        budgetService.updateBudgetConfig(projectId, 100, 80, 10, 50, true);
        OverrideAuthorizationEntity tokenRow = governanceService.issueOverrideAuthorization(
                projectId, null, TargetKinds.ASSET_ITEM, foreignItem.getId(), "SINGLE_USE", user.getId(), "测试", 60);
        foreignAsset.setProjectId(projectB.getId());
        assetMapper.updateById(foreignAsset);
        assertThatThrownBy(() -> governanceService.issueOverrideAuthorization(
                projectId, null, TargetKinds.ASSET_ITEM, foreignItem.getId(), "SINGLE_USE", user.getId(), "测试", 60))
                .isInstanceOfSatisfying(SupervisionException.class, ex -> assertThat(ex.getCode()).isEqualTo(403));
        var cred = mcpCredentials.issue(projectId.toString(), actor, "P02凭证", McpProjectCredentials.READ_WRITE, 3600);

        var resp = mcpCall(cred.token(), "fusion_asset_image_generate", Map.of(
                "projectId", projectId.toString(),
                "requestId", "foreign-gen-1",
                "assetItemId", foreignItem.getId().toString(),
                "imageModelId", "6",
                "regenerate", true,
                "overrideToken", tokenRow.getAuthToken()));
        assertThat(resp.at("/ok").asBoolean()).isFalse();
        assertThat(resp.at("/error/code").asText()).isEqualTo("RESOURCE_NOT_FOUND");
        assertThat(budgetService.getBudgetStatus(projectId).consumedUnits()).isEqualTo(10);
        assertThat(overrideMapper.selectById(tokenRow.getId()).getRemainingUses()).isEqualTo(1);
    }

    /**
     * [P1-4] 并发竞态回归测试（真实 MySQL 8.4 InnoDB 行锁验证）：
     * - 8 线程同时抢占同一目标租约 -> 精确 1 个成功，7 个 LEASE_CONFLICT；
     * - 8 线程并发扣减算力（每次 30 单元，上限 100 单元）-> 精确 3 个成功（consumed=90），5 个 BUDGET_EXCEEDED，零丢账零超扣。
     */
    @Test
    void p1_concurrentLeaseRaceAndBudgetConcurrencyStayStrictlySafe() throws Exception {
        User user = createUser();
        Project project = createProject(user.getId(), "P1-4并发竞态压测");
        Long projectId = project.getId();
        int threads = 8;

        // 使用当前项目中尚无治理行的真实镜头，覆盖冷初始化和 8 线程抢占同一租约。
        Long shotId = createLeaseShot(projectId, user.getId());
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch leaseReady = new CountDownLatch(threads);
            CountDownLatch leaseGo = new CountDownLatch(1);
            AtomicInteger leaseSuccess = new AtomicInteger();
            AtomicInteger leaseConflict = new AtomicInteger();
            List<Future<?>> leaseFutures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                final String holder = "worker-" + i;
                leaseFutures.add(pool.submit(() -> {
                    leaseReady.countDown();
                    try {
                        leaseGo.await(10, TimeUnit.SECONDS);
                        SupervisionTestActor.as(user.getId(), () -> leaseService.acquire(projectId,
                                List.of(new TargetLeaseService.LeaseTarget("shot", shotId)),
                                holder, "disp-" + holder, 120, "concurrent-test"));
                        leaseSuccess.incrementAndGet();
                    } catch (SupervisionException ex) {
                        if ("LEASE_CONFLICT".equals(ex.getErrorCode())) {
                            leaseConflict.incrementAndGet();
                        } else {
                            throw ex;
                        }
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                }));
            }
            assertThat(leaseReady.await(10, TimeUnit.SECONDS)).isTrue();
            leaseGo.countDown();
            for (Future<?> f : leaseFutures) {
                f.get(30, TimeUnit.SECONDS);
            }
            assertThat(leaseSuccess.get()).isEqualTo(1);
            assertThat(leaseConflict.get()).isEqualTo(threads - 1);
            assertThat(SupervisionTestActor.as(user.getId(), () -> leaseService.listActive(projectId, "shot", shotId))).hasSize(1);

            // 2. 8 线程并发扣减预算（上限 100，每次 30 单元 -> 精确 3 成功、5 拒绝、总消耗 90）
            budgetService.updateBudgetConfig(projectId, 100, 80, 30, 50, true);
            CountDownLatch budgetReady = new CountDownLatch(threads);
            CountDownLatch budgetGo = new CountDownLatch(1);
            AtomicInteger budgetSuccess = new AtomicInteger();
            AtomicInteger budgetExceeded = new AtomicInteger();
            List<Future<?>> budgetFutures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                final int idx = i;
                budgetFutures.add(pool.submit(() -> {
                    budgetReady.countDown();
                    try {
                        budgetGo.await(10, TimeUnit.SECONDS);
                        budgetService.checkAndConsume(projectId, "ASSET_IMAGE", 1,
                                "conc-run-" + idx, "conc-req-" + idx, user.getId());
                        budgetSuccess.incrementAndGet();
                    } catch (SupervisionException ex) {
                        if ("BUDGET_EXCEEDED".equals(ex.getErrorCode())) {
                            budgetExceeded.incrementAndGet();
                        } else {
                            throw ex;
                        }
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                }));
            }
            assertThat(budgetReady.await(10, TimeUnit.SECONDS)).isTrue();
            budgetGo.countDown();
            for (Future<?> f : budgetFutures) {
                f.get(30, TimeUnit.SECONDS);
            }
            assertThat(budgetSuccess.get()).isEqualTo(3);
            assertThat(budgetExceeded.get()).isEqualTo(threads - 3);
            var finalBudget = budgetService.getBudgetStatus(projectId);
            assertThat(finalBudget.consumedUnits()).isEqualTo(90);
            assertThat(finalBudget.consumedUnits()).isLessThanOrEqualTo(finalBudget.maxComputeUnits());
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * [P1-5 + P2] 回归测试：
     * 批量多目标决策单 [shotA, shotB] 执行 GRANT_OVERRIDE 返回共享 overrideToken，
     * 对 shotA 与 shotB 各自生效 1 次，对未授权的 shotC 拒绝，且对 shotA 第 2 次复用拒绝；
     * 同时验证锁定/解锁同步维护 StoryboardItem.videoLocked。
     */
    @Test
    void p1_batchDecisionGrantOverrideAppliesSharedTokenToAllAuthorizedTargetsOnly() throws Exception {
        User user = createUser();
        String jwt = tokenService.createToken(user.getId(), user.getUsername(), null).getAccessToken();
        Project project = createProject(user.getId(), "P1-5批量覆写令牌");
        Long projectId = project.getId();

        Storyboard board = Storyboard.builder()
                .projectId(projectId).title("分镜").ownerType(1).ownerId(user.getId()).version(0).build();
        storyboardMapper.insert(board);
        StoryboardEpisode ep = StoryboardEpisode.builder()
                .storyboardId(board.getId()).episodeNumber(1).title("E1").version(0).build();
        storyboardEpisodeMapper.insert(ep);
        StoryboardScene sc = StoryboardScene.builder()
                .storyboardId(board.getId()).episodeId(ep.getId()).sceneNumber("1-1").sceneHeading("街头").version(0).build();
        storyboardSceneMapper.insert(sc);

        StoryboardItem shotA = StoryboardItem.builder()
                .storyboardId(board.getId()).storyboardEpisodeId(ep.getId()).storyboardSceneId(sc.getId())
                .shotNumber("S1").content("镜头A").version(0).build();
        StoryboardItem shotB = StoryboardItem.builder()
                .storyboardId(board.getId()).storyboardEpisodeId(ep.getId()).storyboardSceneId(sc.getId())
                .shotNumber("S2").content("镜头B").version(0).build();
        StoryboardItem shotC = StoryboardItem.builder()
                .storyboardId(board.getId()).storyboardEpisodeId(ep.getId()).storyboardSceneId(sc.getId())
                .shotNumber("S3").content("镜头C").version(0).build();
        storyboardItemMapper.insert(shotA);
        storyboardItemMapper.insert(shotB);
        storyboardItemMapper.insert(shotC);

        // 三个镜头全部锁稿并同步 videoLocked=true
        governanceService.transition(projectId, TargetKinds.SHOT, shotA.getId(), 0, TargetGovernanceState.LOCKED, user.getId(), "锁A", null, true);
        governanceService.transition(projectId, TargetKinds.SHOT, shotB.getId(), 0, TargetGovernanceState.LOCKED, user.getId(), "锁B", null, true);
        governanceService.transition(projectId, TargetKinds.SHOT, shotC.getId(), 0, TargetGovernanceState.LOCKED, user.getId(), "锁C", null, true);
        assertThat(storyboardItemMapper.selectById(shotA.getId()).getVideoLocked()).isTrue();
        assertThat(storyboardItemMapper.selectById(shotB.getId()).getVideoLocked()).isTrue();

        // 提交仅覆盖 [shotA, shotB] 的批量覆写申请单并执行 GRANT_OVERRIDE
        var created = restPost(jwt, "/api/supervision/projects/" + projectId + "/decisions", Map.of(
                "decisionType", "EXCEPTION_ESCALATION",
                "category", "LOCKED_OVERRIDE",
                "title", "批量申请微调 S1 与 S2",
                "targetKind", "shot",
                "targetId", shotA.getId(),
                "targetIds", List.of(shotA.getId(), shotB.getId())));
        long decisionId = created.at("/data/id").asLong();

        var granted = restPost(jwt, "/api/supervision/projects/" + projectId + "/decisions/" + decisionId + "/decide",
                Map.of("action", "GRANT_OVERRIDE", "grantMode", "SINGLE_USE", "note", "批准批量单次覆写"));
        String sharedGrantId = granted.at("/data/overrideGrantId").asText();
        assertThat(sharedGrantId).matches("grant-[0-9a-f]{32}");
        assertThat(granted.at("/data/overrideGrantIdsByTarget/" + shotA.getId()).asText()).isEqualTo(sharedGrantId);
        assertThat(granted.at("/data/overrideGrantIdsByTarget/" + shotB.getId()).asText()).isEqualTo(sharedGrantId);

        SupervisionTestActor.as(user.getId(), () -> {
            // shotA 与 shotB 均可凭同一 sharedGrantId 执行受控覆写
            governanceService.requireWritable(projectId, TargetKinds.SHOT, shotA.getId(), true, true, sharedGrantId, false);
            governanceService.requireWritable(projectId, TargetKinds.SHOT, shotB.getId(), true, true, sharedGrantId, false);

            // 未授权的 shotC 被确定性拒绝
            assertThatThrownBy(() -> governanceService.requireWritable(
                    projectId, TargetKinds.SHOT, shotC.getId(), true, true, sharedGrantId, false))
                    .isInstanceOf(SupervisionException.class)
                    .extracting(ex -> ((SupervisionException) ex).getErrorCode())
                    .isEqualTo("ACCESS_DENIED");

            // shotA 已被消费 1 次，再次复用被确定性拒绝
            assertThatThrownBy(() -> governanceService.requireWritable(
                    projectId, TargetKinds.SHOT, shotA.getId(), true, true, sharedGrantId, false))
                    .isInstanceOf(SupervisionException.class)
                    .extracting(ex -> ((SupervisionException) ex).getErrorCode())
                    .isEqualTo("LOCKED_OVERWRITE_FORBIDDEN");

            return null;
        });

        // 显式解锁 shotC 时同步 videoLocked = false
        governanceService.transition(projectId, TargetKinds.SHOT, shotC.getId(), null, TargetGovernanceState.DRAFT, user.getId(), "解锁C", null, true);
        assertThat(storyboardItemMapper.selectById(shotC.getId()).getVideoLocked()).isFalse();
    }

    private Object runAssetCompletionPoll(Long projectId, CanvasActor actor, Long assetId, Long assetItemId,
                                          int itemVersion, int assetVersion, String managedImageRef, String prompt) {
        String runId = "run-asset-" + UUID.randomUUID().toString().substring(0, 8);
        String toolCallId = "tc-" + UUID.randomUUID().toString().substring(0, 8);
        LocalDateTime now = agentRunMapper.selectDatabaseNow();

        var snapshot = new AgentKernelSnapshotPayload(2, "asset_image_executor", "asset", "desc", "prompt", Map.of(),
                3, "cfg", 1, "provider", "model", json.object(Map.of()), List.of(), "test");
        AgentRun run = AgentRun.builder()
                .runId(runId)
                .conversationId(runId)
                .userId(actor.userId())
                .actorTeamId(actor.teamId())
                .projectId(projectId)
                .agentType("asset_image_executor")
                .kernelFingerprint("test")
                .agentDefinitionSnapshotJson(json.write(snapshot))
                .agentStateSessionId(runId)
                .status("WAITING_EXTERNAL")
                .waitingToolCallId(toolCallId)
                .waitExpiresAt(now.plusMinutes(5))
                .ownerInstanceId("worker")
                .ownerEpoch(1L)
                .leaseUntil(now.plusMinutes(5))
                .deadlineAt(now.plusMinutes(5))
                .startedAt(now)
                .build();
        agentRunMapper.insert(run);

        ImageTask task = ImageTask.builder()
                .taskId(UUID.randomUUID().toString())
                .userId(actor.userId())
                .projectId(projectId)
                .prompt(prompt)
                .count(1)
                .status(2)
                .successCount(1)
                .build();
        imageTaskMapper.insert(task);

        ImageItem imgItem = ImageItem.builder()
                .taskId(task.getId())
                .imageUrl(managedImageRef)
                .status(2)
                .build();
        imageItemMapper.insert(imgItem);

        var origin = new ResourceCommandContext(actor, "agent", null, runId, toolCallId, "project-media-waiter", 1L);
        GenerationSubmissionEntity submission = GenerationSubmissionEntity.builder()
                .id(UUID.randomUUID().toString())
                .scopeKey(generationRequests.scope(origin))
                .requestId("sub-" + UUID.randomUUID().toString().substring(0, 8))
                .requestHash("a".repeat(64))
                .kind("IMAGE")
                .taskId(task.getId())
                .publicTaskId(task.getTaskId())
                .projectId(projectId)
                .actorUserId(actor.userId())
                .actorTeamId(actor.teamId())
                .contextJson(json.write(origin))
                .modelSnapshotJson("{}")
                .apiConfigId(1L)
                .apiConfigHash("b".repeat(64))
                .state("SUCCEEDED")
                .cancelRequested(false)
                .revision(1L)
                .createdAt(now)
                .updatedAt(now)
                .build();
        submissionMapper.insert(submission);

        var input = json.object(Map.of(
                "reviewTargetId", assetItemId,
                "expectedVersion", itemVersion,
                "assetId", assetId,
                "expectedParentVersion", assetVersion));
        return projectMediaCompletion.poll(run, toolCallId, input);
    }

    private String createManagedPng(Long projectId, CanvasActor actor, Color color, String prefix) throws Exception {
        Path png = tempDir.resolve(prefix + "-" + UUID.randomUUID() + ".png");
        BufferedImage img = new BufferedImage(128, 128, BufferedImage.TYPE_INT_RGB);
        var g = img.createGraphics();
        g.setColor(color);
        g.fillRect(0, 0, 128, 128);
        g.dispose();
        ImageIO.write(img, "png", png.toFile());
        var resource = mediaIntakeService.result(png, prefix + ".png", "image/png",
                "intake-" + prefix + "-" + UUID.randomUUID(), projectId, ResourceCommandContext.user(actor, null));
        return MediaReference.of(resource.id());
    }

    private User createUser() {
        User user = User.builder()
                .username("director_" + UUID.randomUUID().toString().substring(0, 6))
                .password("$2a$10$dummyhashdummyhashdummyhashdummyhashdummyhashdummyhash1")
                .nickname("总导演")
                .status(1)
                .build();
        userMapper.insert(user);
        return user;
    }

    private Project createProject(Long ownerId, String name) {
        Project project = Project.builder()
                .name(name)
                .ownerType(1)
                .ownerId(ownerId)
                .scope(2)
                .status(1)
                .version(0)
                .build();
        projectMapper.insert(project);
        return project;
    }

    private JsonNode restGet(String jwt, String path) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .GET()
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).withFailMessage("GET %s failed: %s", path, resp.body()).isEqualTo(200);
        return objectMapper.readTree(resp.body());
    }

    private HttpResponse<String> restPostRaw(String jwt, String path, Object body) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                .build();
        return http.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode restPost(String jwt, String path, Object body) throws Exception {
        HttpResponse<String> resp = restPostRaw(jwt, path, body);
        assertThat(resp.statusCode()).withFailMessage("POST %s failed: %s", path, resp.body()).isEqualTo(200);
        return objectMapper.readTree(resp.body());
    }

    private JsonNode restPut(String jwt, String path, Object body) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .PUT(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).withFailMessage("PUT %s failed: %s", path, resp.body()).isEqualTo(200);
        return objectMapper.readTree(resp.body());
    }

    private JsonNode mcpCall(String mcpToken, String toolName, Map<String, Object> arguments) throws Exception {
        Map<String, Object> rpc = Map.of(
                "jsonrpc", "2.0",
                "id", UUID.randomUUID().toString(),
                "method", "tools/call",
                "params", Map.of("name", toolName, "arguments", arguments));
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/mcp"))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + mcpToken)
                .header(HttpHeaders.ACCEPT, "application/json, text/event-stream")
                .header("MCP-Protocol-Version", "2025-06-18")
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(rpc)))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        assertThat(resp.statusCode()).withFailMessage("MCP %s failed: %s", toolName, resp.body()).isEqualTo(200);
        return objectMapper.readTree(resp.body()).at("/result/structuredContent");
    }

    private void runFfmpeg(String... args) throws Exception {
        String[] cmd = new String[args.length + 4];
        cmd[0] = "ffmpeg";
        cmd[1] = "-v";
        cmd[2] = "error";
        cmd[3] = "-y";
        System.arraycopy(args, 0, cmd, 4, args.length);
        Process process = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes());
        int exit = process.waitFor();
        assertThat(exit).withFailMessage("ffmpeg 生成样本失败: " + output).isZero();
    }
}

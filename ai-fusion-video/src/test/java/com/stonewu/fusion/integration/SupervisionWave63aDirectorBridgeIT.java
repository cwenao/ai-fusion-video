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
import com.stonewu.fusion.entity.system.Role;
import com.stonewu.fusion.entity.system.UserRole;
import com.stonewu.fusion.mapper.system.RoleMapper;
import com.stonewu.fusion.mapper.system.UserRoleMapper;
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
import com.stonewu.fusion.entity.supervision.DecisionInboxEntity;
import com.stonewu.fusion.entity.supervision.phase2b.ProductionRunEntity;
import com.stonewu.fusion.mapper.supervision.DecisionInboxMapper;
import com.stonewu.fusion.mapper.supervision.director.CritiqueRuleMapper;
import com.stonewu.fusion.mapper.supervision.director.RepresentativeTrialMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.TournamentCandidateMapper;
import com.stonewu.fusion.entity.supervision.director.CritiqueRule;
import com.stonewu.fusion.entity.supervision.director.RepresentativeTrial;
import com.stonewu.fusion.entity.supervision.phase2b.TournamentCandidateEntity;
import com.stonewu.fusion.entity.generation.VideoTask;
import com.stonewu.fusion.service.generation.job.PaidDispatchService;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.RowBounds;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.context.annotation.Bean;
import com.stonewu.fusion.mapper.supervision.phase2b.ProductionRunMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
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
    @Autowired RoleMapper roles;
    @Autowired UserRoleMapper memberships;

    private void enableAdmin() {
        var role = roles.selectOne(Wrappers.<Role>lambdaQuery().eq(Role::getCode, "admin"));
        var membership = new UserRole();
        membership.setRoleId(role.getId());
        membership.setUserId(owner.getId());
        memberships.insert(membership);
        jwt = jwt(owner);
    }

    @Autowired ImpactLineageService impacts;
    @Autowired PaidDispatchService paid;
    @Autowired VariantTournamentService tournaments;
    @Autowired RepresentativeTrialMapper trialRows;
    @Autowired TournamentCandidateMapper candidates;
    @Autowired CritiqueRuleMapper ruleRows;
    @Autowired WriteBarrier barrier;
    @Autowired ProductionRunRuntimeService runs;
    @Autowired ProductionRunMapper runRows;
    @Autowired DecisionInboxMapper decisionRows;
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

    @TestConfiguration
    static class BarrierConfig {
        @Bean
        WriteBarrier writeBarrier() {
            return new WriteBarrier();
        }
    }

    // 使用真实 SQL，在第二次插入落库后、事务提交前注入故障。通道测试在扫描与读取之间撤销配置。
    @Intercepts({
            @Signature(type = Executor.class, method = "update", args = {MappedStatement.class, Object.class}),
            @Signature(type = Executor.class, method = "query",
                    args = {MappedStatement.class, Object.class, RowBounds.class, ResultHandler.class})
    })
    static class WriteBarrier implements Interceptor {
        private volatile String statement;
        private final AtomicInteger remaining = new AtomicInteger();
        private CountDownLatch reached;
        private CountDownLatch release;

        void arm(String name, int count) {
            reached = new CountDownLatch(1);
            release = new CountDownLatch(1);
            remaining.set(count);
            statement = name;
        }

        @Override
        public Object intercept(Invocation invocation) throws Throwable {
            Object result = invocation.proceed();
            var id = ((MappedStatement) invocation.getArgs()[0]).getId();
            if (id.equals(statement) && remaining.decrementAndGet() == 0) {
                statement = null;
                reached.countDown();
                if (!release.await(20, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("等待并发请求超时");
                }
                if (id.endsWith(".insert")) {
                    throw new IllegalStateException("第二路写入中断");
                }
            }
            return result;
        }
    }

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

    @Test
    void missingLegacyProofsRemainReadableAndNeverAuthorize() throws Exception {
        var target = emptyShot(f);
        for (var raw : Arrays.asList(null, "{broken", "null")) {
            decisionRows.insert(DecisionInboxEntity.builder().projectId(f.project()).title("待确认")
                    .decisionType("EXCEPTION_ESCALATION").category("REWORK_LIMIT").evidenceJson(raw)
                    .status("PENDING").version(0).build());
        }
        for (var expires : Arrays.asList(null, LocalDateTime.now().plusMinutes(5))) {
            overrides.insert(OverrideAuthorizationEntity.builder().projectId(f.project()).targetKind("shot")
                    .targetId(target.getId()).expiresAt(expires).grantMode("SINGLE_USE").grantedBy(owner.getId())
                    .authToken(UUID.randomUUID().toString()).remainingUses(1).build());
        }
        assertThat(get("/director/decisions")).hasSize(3);
        var grants = get("/director/review?episodeId=" + f.episode()).path("overrides");
        assertThat(grants).hasSize(2);
        grants.forEach(g -> assertThat(g.path("status").asText()).isEqualTo("EXPIRED"));
    }

    @Test
    void malformedGroupCannotAbortAnotherGroupBeforeItsTransaction() throws Exception {
        String clip = footage();
        var a = shot(f, 1, clip);
        var scene = StoryboardScene.builder().storyboardId(f.board()).episodeId(f.episode())
                .sceneNumber("S2").sceneHeading("院外").version(0).build();
        storyboardSceneMapper.insert(scene);
        var other = new Fixture(f.project(), f.episode(), scene.getId(), f.board());
        var b = shot(other, 2, clip);
        var c = shot(other, 3, clip);
        var groups = get("/signoff/groups?episodeId=" + f.episode());
        var bad = groups.get(1);
        ((ArrayNode) bad.path("shots")).add(bad.at("/shots/1"));
        var result = post("/signoff/groups", Map.of("groups", List.of(bad, groups.get(0)), "lockApproved", true));
        assertThat(result.at("/0/status").asText()).isEqualTo("REOPENED");
        assertThat(result.at("/0/conflicts/0/expected/targetId").asLong()).isEqualTo(c.getId());
        assertThat(result.at("/1/status").asText()).isEqualTo("SIGNED");
        assertThat(governanceService.getSnapshot(f.project(), "shot", a.getId()).state()).isEqualTo("LOCKED");
        for (var item : List.of(b, c)) {
            assertThat(governanceService.getSnapshot(f.project(), "shot", item.getId()).state()).isEqualTo("DRAFT");
        }
    }

    @Test
    void upstreamDirtyPropagationFreezesOnlyAffectedShotsWithoutAPreview() {
        var untouched = emptyShot(f);
        var affected = new ArrayList<Long>();
        for (int i = 0; i < 4; i++) {
            long shotId = emptyShot(f).getId();
            affected.add(shotId);
            impacts.addEdge(f.project(), "storyboardScene", f.scene(), "shot", shotId, "DEPENDS_ON");
        }
        impacts.propagateDirty(f.project(), "storyboardScene", f.scene(), "场景重设", owner.getId());
        for (var id : affected) {
            assertThatThrownBy(() -> plans.requireProduction(f.project(), null, null, List.of(id)))
                    .isInstanceOfSatisfying(SupervisionException.class,
                            error -> assertThat(error.getErrorCode()).isEqualTo("REPRESENTATIVE_REQUIRED"));
        }
        plans.requireProduction(f.project(), null, null, List.of(untouched.getId()));
    }

    @Test
    void partialFailureClosesSessionAndReplayNeverPublishesHalfASnapshot() throws Exception {
        var shot = shot(f, 1, footage());
        long run = runs.createOrGetRun(f.project(), new ProductionRunRuntimeService.CreateOrGetRunRequest(
                "partial", "E1", "director", "reviewer"), owner.getId()).id();
        var source = new ReshootPlanService.Source("global", f.project(), run, 1);
        var proof = plans.preview(f.project(), source).affectedShots().getFirst();
        var request = new RepresentativeTrialService.Request("partial", source, shot.getId(),
                proof.targetVersion(), proof.dependencyDigest(), null);
        String path = "/tournaments/representative";
        barrier.arm(TournamentCandidateMapper.class.getName() + ".insert", 2);
        try (var pool = Executors.newSingleThreadExecutor()) {
            var response = pool.submit(() -> rawPost(jwt, base + path, request));
            long session;
            try {
                assertThat(barrier.reached.await(30, TimeUnit.SECONDS)).isTrue();
                var trial = trialRows.selectOne(Wrappers.<RepresentativeTrial>lambdaQuery()
                        .eq(RepresentativeTrial::getProjectId, f.project()));
                session = trial.getSessionId();
                assertThat(candidates.selectCount(Wrappers.<TournamentCandidateEntity>lambdaQuery()
                        .eq(TournamentCandidateEntity::getSessionId, session))).isOne();
                var replay = post(path, request);
                assertThat(replay.path("status").asText()).isEqualTo("RENDERING");
                assertThat(replay.path("candidates")).isEmpty();
                assertThat(get("/tournaments/" + session + "/compare")).isEqualTo(replay);
                assertThat(tournaments.listSessions(f.project(), "OPEN")).isEmpty();
            } finally {
                barrier.release.countDown();
            }
            assertThat(response.get().statusCode()).isEqualTo(409);
            var failed = post(path, request);
            assertThat(failed.path("status").asText()).isEqualTo("FAILED");
            assertThat(failed.path("candidates")).isEmpty();
            assertThat(tournaments.getSession(f.project(), session).status()).isEqualTo("CANCELLED");
            assertThat(candidates.selectOne(Wrappers.<TournamentCandidateEntity>lambdaQuery()
                    .eq(TournamentCandidateEntity::getSessionId, session)).getStatus()).isEqualTo("ARCHIVED");
            assertThat(plans.totals(f.project()).reservedUnits()).isZero();
            assertThat(get("/director/decisions")).isEmpty();
            assertThat(post(path, new RepresentativeTrialService.Request("retry", source, shot.getId(),
                    proof.targetVersion(), proof.dependencyDigest(), null)).path("status").asText()).isEqualTo("READY");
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
        post("/lineage/confirm-scope", Map.of("source", source, "scopeDigest", impact.path("scopeDigest")));
        // 同一冻结范围拆成两镜、单镜，甚至省略批次身份也不能逃逸。
        for (var id : ids) {
            assertThatThrownBy(() -> paid.video(VideoTask.builder().projectId(f.project()).shotId(id)
                    .productionRunId(run).runEpoch(1L).build(), null, null))
                    .isInstanceOfSatisfying(SupervisionException.class,
                            error -> assertThat(error.getErrorCode()).isEqualTo("REPRESENTATIVE_REQUIRED"));
            assertThatThrownBy(() -> plans.requireProduction(f.project(), null, null, List.of(id)))
                    .isInstanceOf(SupervisionException.class);
            assertThatThrownBy(() -> plans.requireBulk(new ProjectGenerationScope(f.project(),
                    ProjectMediaPipeline.VIDEO, f.scene(), List.of(id), true, "one", "caller", Map.of(), run, 1L)))
                    .isInstanceOf(SupervisionException.class);
        }
        assertThatThrownBy(() -> plans.requireProduction(f.project(), run, 1L, ids.subList(1, 3)))
                .isInstanceOf(SupervisionException.class);
        assertThatThrownBy(() -> plans.requireDirective(f.project(), 998L, List.of(ids.getFirst())))
                .isInstanceOf(SupervisionException.class);
        var single = callMcpRpc(mcp, "tools/call", Map.of("name", "fusion_storyboard_video_generate",
                "arguments", Map.of("projectId", String.valueOf(f.project()), "shotId", ids.getFirst().toString(),
                        "sceneId", String.valueOf(f.scene()), "regenerate", true,
                        "orchestrationModelId", "1", "requestId", "split-one")));
        assertThat(single.toString()).contains("REPRESENTATIVE_REQUIRED");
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
        assertThat(trial.path("trialMode").asText()).isEqualTo("LOCAL_PREVIEW");
        assertThat(total).isZero();
        assertThat(plans.totals(f.project()).reservedUnits()).isZero();
        assertThat(post("/lineage/impact", source).path("spentActualUnits").asLong()).isEqualTo(total);
        var approval = Map.of("representativeApproved", true, "sessionId", trial.path("sessionId"),
                "targetVersion", trial.path("targetVersion"), "dependencyDigest", trial.path("dependencyDigest"),
                "scopeDigest", trial.path("scopeDigest"));
        assertThat(rawPost(jwt, base + "/lineage/approve-representative", approval).statusCode()).isEqualTo(409);
        post("/decisions/" + trial.path("decisionId").asText() + "/decide", Map.of("action", "SELECT_WINNER",
                "expectedVersion", 0, "winnerCandidateId", trial.at("/candidates/0/candidateId")));
        post("/lineage/approve-representative", approval);
        plans.requireBulk(scope);
        plans.requireProduction(f.project(), run, 1L, ids.subList(1, 3));
        plans.requireProduction(f.project(), run, 1L, List.of(ids.getFirst()));
        // 同代次计划已经超期或暂停时，旧的批准记录不能放行。
        var late = new Plan(LocalDateTime.now().minusHours(1), 0.95, 800, 1000, schedule.remaining());
        runRows.update(null, Wrappers.<ProductionRunEntity>lambdaUpdate().eq(ProductionRunEntity::getId, run)
                .set(ProductionRunEntity::getScheduleJson, mapper.writeValueAsString(late)));
        assertThatThrownBy(() -> plans.requireBulk(scope)).isInstanceOf(SupervisionException.class);
        runRows.update(null, Wrappers.<ProductionRunEntity>lambdaUpdate().eq(ProductionRunEntity::getId, run)
                .set(ProductionRunEntity::getScheduleJson, mapper.writeValueAsString(schedule))
                .set(ProductionRunEntity::getStatus, "PAUSED"));
        assertThatThrownBy(() -> plans.requireBulk(scope)).isInstanceOf(SupervisionException.class);
        runRows.update(null, Wrappers.<ProductionRunEntity>lambdaUpdate().eq(ProductionRunEntity::getId, run)
                .set(ProductionRunEntity::getStatus, "RUNNING"));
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
        String grantId;
        if ("CANVAS_REDLINE".equals(action)) {
            assertThat(rawPost(jwt, base + path, request).statusCode()).isEqualTo(409);
            var decision = get("/decisions/" + id);
            var target = Map.of("targetKind", "shot", "targetId", shot, "decisionId", id, "decisionVersion", 0,
                    "targetVersion", decision.at("/evidence/targetVersion").asInt());
            var preview = post("/overrides/preview", target);
            grantId = post("/overrides/confirm", Map.of("target", target, "previewDigest",
                    preview.path("previewDigest").asText())).path("overrideGrantId").asText();
        } else {
            grantId = post(path, request).path("overrideGrantId").asText();
        }
        assertThat(grantId).matches("grant-[0-9a-f]{32}");
        var saved = overrides.selectOne(Wrappers.<OverrideAuthorizationEntity>lambdaQuery()
                .eq(OverrideAuthorizationEntity::getDecisionId, id));
        assertThat(saved.getAuthToken()).isNotEqualTo(grantId);
        assertThat(saved.getExpiresAt()).isBeforeOrEqualTo(LocalDateTime.now().plusMinutes(15));
        assertThat(saved.getAllowedAction()).isEqualTo(action);
        assertThat(get("/decisions/" + id).toString()).doesNotContain(grantId);
        return grantId;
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
        assertThat(transition(jwt, id, token).statusCode()).isEqualTo(409);
        assertThat(audit.selectOne(Wrappers.<DirectorAudit>lambdaQuery().eq(DirectorAudit::getProjectId, f.project())
                .eq(DirectorAudit::getOperation, "CONSUME_GOVERNANCE_TRANSITION")).getActorId()).isEqualTo(owner.getId());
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
        var overview = rawRequest(jwt, "GET", f.url("overview?episodeId=" + f.episode()), null);
        var target = mapper.readTree(overview.body()).at("/data/redlineProtection/targetsByShot/" + shot.getId() + "/0");
        assertThat(target.path("targetKind").asText()).isEqualTo("shot");
        assertThat(target.path("targetId").asLong()).isEqualTo(shot.getId());
        assertThat(target.path("targetVersion").asInt(-1)).isEqualTo(storyboardItemMapper.selectById(shot.getId()).getVersion());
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
            assertThat(response.statusCode()).as(response.body()).isEqualTo(time == 4000 ? 400 : time == 2400 ? 200 : 409);
        }
        assertThat(storyboardItemMapper.selectById(shot.getId()).getVideoLocked()).isTrue();
        assertThat(audit.selectCount(Wrappers.<DirectorAudit>lambdaQuery().eq(DirectorAudit::getProjectId, f.project())
                .eq(DirectorAudit::getOperation, "CONSUME_CANVAS_REDLINE"))).isOne();
    }

    @Test
    void invalidHistoricalCastAndEmptyRulePayloadsReturnActionableErrors() throws Exception {
        var shot = emptyShot(f);
        var note = ScreeningRoomNoteEntity.builder().projectId(f.project()).episodeId(f.episode())
                .resolvedShotId(shot.getId()).episodeTimecodeMs(0L).actionType("ROUTE_REPAIR")
                .directorComment("低饱和").createdAt(LocalDateTime.now()).build();
        notes.insert(note);
        var good = new CritiqueRulePromotionService.Draft("SCREENING_NOTE", note.getId(),
                "低饱和", List.of("薄雾"), List.of("艳红"), List.of(), List.of(), 1, 1);
        ObjectNode invalidIds = mapper.valueToTree(good);
        invalidIds.put("characterIds", "[broken");
        var invalidResponse = rawPost(jwt, base + "/critique-rules", invalidIds);
        assertThat(invalidResponse.statusCode()).isEqualTo(400);
        assertThat(invalidResponse.body()).contains("INVALID_ARGUMENT");
        var draft = post("/critique-rules", good);
        long id = draft.at("/rule/id").asLong();
        var confirm = Map.of("version", 0, "replayDigest", draft.path("replayDigest"));
        for (String invalid : List.of("{}", "[null]", "[1.25]", "[\"9999999999999999999999999\"]")) {
            storyboardItemMapper.update(null, Wrappers.<StoryboardItem>lambdaUpdate()
                    .eq(StoryboardItem::getId, shot.getId()).set(StoryboardItem::getCharacterIds, invalid));
            var rejected = rawPost(jwt, base + "/critique-rules", good);
            assertThat(rejected.statusCode()).as(rejected.body()).isEqualTo(400);
            assertThat(rejected.body()).contains("INVALID_ARGUMENT");
        }
        storyboardItemMapper.update(null, Wrappers.<StoryboardItem>lambdaUpdate()
                .eq(StoryboardItem::getId, shot.getId()).set(StoryboardItem::getCharacterIds, "[]"));
        ruleRows.update(null, Wrappers.<CritiqueRule>lambdaUpdate().eq(CritiqueRule::getId, id)
                .set(CritiqueRule::getSceneIdsJson, "{}"));
        var path = base + "/critique-rules/" + id + "/activate";
        assertThat(rawPost(jwt, path, confirm).statusCode()).isEqualTo(400);
        ruleRows.update(null, Wrappers.<CritiqueRule>lambdaUpdate().eq(CritiqueRule::getId, id)
                .set(CritiqueRule::getSceneIdsJson, "[]").set(CritiqueRule::getNegativeExamplesJson, "[]"));
        assertThat(rawPost(jwt, path, confirm).statusCode()).isEqualTo(400);
        assertThat(ruleRows.selectById(id).getStatus()).isEqualTo("DRAFT_REPLAYED");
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
        for (var examples : List.of(List.<String>of(), List.of(" "), List.of("正常", ""))) {
            var invalid = new CritiqueRulePromotionService.Draft("SCREENING_NOTE", note.getId(), "保持暖光",
                    examples, List.of("冷光"), List.of(), List.of(), 1, 2);
            assertThat(rawPost(jwt, base + "/critique-rules", invalid).statusCode()).isEqualTo(400);
        }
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
    @ExtendWith(OutputCaptureExtension.class)
    void channelDeletedAfterScanDoesNotAttemptDelivery(CapturedOutput output) throws Exception {
        assertThat(OverrideRedaction.clean(null)).isNull();
        enableAdmin();
        var path = base + "/external-approvals/channel";
        assertThat(rawRequest(jwt, "PUT", path, Map.of("enabled", true, "secretKey", secret,
                "targetUrl", "http://127.0.0.1:1/review")).statusCode()).isEqualTo(200);
        var item = submit("EPISODE_CUT", emptyShot(f).getId());
        barrier.arm(DecisionInboxMapper.class.getName() + ".pendingExternal", 1);
        try (var pool = Executors.newSingleThreadExecutor()) {
            var delivery = pool.submit(bridge::dispatch);
            try {
                assertThat(barrier.reached.await(10, TimeUnit.SECONDS)).isTrue();
                channels.deleteById(channels.selectList(null).stream().filter(c -> c.getProjectId() == f.project())
                        .findFirst().orElseThrow().getId());
            } finally {
                barrier.release.countDown();
            }
            delivery.get();
        }
        assertThat(output.getAll()).doesNotContain("外部裁决投递中止", "外部通知失败");
        assertThat(inbox.get(f.project(), item.path("id").asLong()).status()).isEqualTo("PENDING");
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
        enableAdmin();
        var path = base + "/external-approvals/";
        assertThat(rawRequest(jwt, "PUT", path + "channel", Map.of("enabled", true, "secretKey", secret,
                "targetUrl", "http://127.0.0.1:" + server.getAddress().getPort() + "/review")).statusCode()).isEqualTo(200);
        assertThat(channels.selectList(null).stream().filter(c -> c.getProjectId() == f.project())
                .findFirst().orElseThrow().getSecretKey()).startsWith("enc:v1:");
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
        assertThat(get("/director/decisions").findValuesAsText("orcaStatus"))
                .contains("DELIVERED").doesNotContain("PENDING");
        assertThat(bodies.getFirst()).contains("::orca-visual", "MILESTONE_GATE", "deepLink",
                        "/projects/" + f.project() + "/supervision?task=decide&decisionId=" + item.path("id").asLong())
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
        var reviewer = user();
        projectMemberMapper.insert(ProjectMember.builder().projectId(f.project()).userId(reviewer.getId()).role(2).build());
        assertThat(rawRequest(jwt, "PUT", path + "bindings", Map.of("enabled", true, "externalId", "reviewer",
                "userId", reviewer.getId())).statusCode()).isEqualTo(200);
        var external = submit("EPISODE_CUT", emptyShot(f).getId());
        bridge.dispatch();
        var signed = signedInput(external, "reviewer", now);
        assertThat(callback(signed, secret).body()).contains("APPLIED");
        assertThat(callback(signed, secret).body()).contains("REPLAY");
        assertThat(audit.selectOne(Wrappers.<DirectorAudit>lambdaQuery().eq(DirectorAudit::getProjectId, f.project())
                .eq(DirectorAudit::getSubjectId, external.path("id").asLong())
                .eq(DirectorAudit::getOperation, "ORCA_DECIDED")).getActorId()).isEqualTo(reviewer.getId());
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
        assertThat(bodies).hasSize(5);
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

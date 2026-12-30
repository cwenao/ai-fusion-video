package com.stonewu.fusion.integration;

import org.junit.jupiter.api.RepeatedTest;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.entity.supervision.phase2b.ProductionRunEntity;
import com.stonewu.fusion.entity.supervision.phase2b.EventOutboxEntity;
import com.stonewu.fusion.mapper.supervision.phase2b.ProductionRunMapper;
import com.stonewu.fusion.mapper.supervision.ProjectBudgetMapper;
import com.stonewu.fusion.entity.supervision.DispatchPlan;
import com.stonewu.fusion.mapper.supervision.DispatchPlanMapper;
import com.stonewu.fusion.entity.supervision.phase3b.ShotTierRoutingPlanEntity;
import com.stonewu.fusion.mapper.supervision.phase3b.ShotTierRoutingPlanMapper;
import com.stonewu.fusion.entity.generation.AudioTask;
import com.stonewu.fusion.entity.generation.ImageTask;
import com.stonewu.fusion.entity.generation.RemoteGenerationJobEntity;
import com.stonewu.fusion.mapper.generation.AudioTaskMapper;
import com.stonewu.fusion.mapper.generation.RemoteGenerationJobMapper;
import com.stonewu.fusion.service.generation.audio.AudioTaskData;
import com.stonewu.fusion.service.generation.audio.AudioTaskRepository;
import com.stonewu.fusion.service.generation.audio.AudioTaskRunner;
import com.stonewu.fusion.service.generation.audio.AudioTaskService;
import com.stonewu.fusion.service.generation.job.GenerationJobRepository;
import com.stonewu.fusion.service.generation.job.GenerationSubmissionService;
import com.stonewu.fusion.service.generation.job.GenerationJobException;
import com.stonewu.fusion.service.generation.job.GenerationPreparedRequest;
import com.stonewu.fusion.service.generation.job.PaidDispatchService;
import com.stonewu.fusion.service.generation.ProjectGenerationScope;
import com.stonewu.fusion.service.generation.ProjectMediaPipeline;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.service.ai.agentscope.AgentScopePipelineRunService;
import com.stonewu.fusion.controller.ai.vo.AiChatReqVO;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.service.supervision.phase5a.RetryReplayFixture;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.context.ApplicationContext;
import com.stonewu.fusion.entity.asset.AssetItem;
import com.stonewu.fusion.mapper.asset.AssetItemMapper;
import com.stonewu.fusion.common.security.ssrf.OutboundPolicy;
import org.assertj.core.api.ThrowableAssert;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.dto.supervision.phase5a.Phase5aContracts.Gateway;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.supervision.OrphanArtifact;
import com.stonewu.fusion.entity.supervision.phase3b.SeasonEpisodeDagNodeEntity;
import com.stonewu.fusion.entity.system.Role;
import com.stonewu.fusion.entity.system.User;
import com.stonewu.fusion.entity.system.UserRole;
import com.stonewu.fusion.mapper.ai.AiModelMapper;
import com.stonewu.fusion.mapper.ai.ApiConfigMapper;
import com.stonewu.fusion.mapper.supervision.OrphanArtifactMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.SeasonEpisodeDagNodeMapper;
import com.stonewu.fusion.mapper.system.RoleMapper;
import com.stonewu.fusion.mapper.system.UserRoleMapper;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.generation.transport.GenerationHttpClients;
import com.stonewu.fusion.service.mcp.McpProjectCredentials;
import com.stonewu.fusion.service.supervision.BudgetObservabilityService;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.kernel.*;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService.*;
import com.stonewu.fusion.service.supervision.kernel.EpisodeScheduleCircuitBreakerService.*;
import com.stonewu.fusion.service.supervision.kernel.RunEpochService.Change;
import com.stonewu.fusion.service.supervision.phase2b.ProductionRunRuntimeService;
import com.stonewu.fusion.service.supervision.phase3b.SeasonBatchDagAndCircuitBreakerService;
import com.stonewu.fusion.service.supervision.phase3b.SeasonBatchDagAndCircuitBreakerService.*;
import com.stonewu.fusion.service.supervision.phase5a.DeltaReviewAndProviderGatewayService;
import com.stonewu.fusion.service.supervision.runtime.ExecutionPrincipal;
import com.sun.net.httpserver.HttpServer;
import okhttp3.Request;
import okhttp3.RequestBody;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.*;

@TestPropertySource(properties = {"afv.security.config-encryption.write-enabled=true",
        "afv.security.config-encryption.master-key=0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdee"})
class SupervisionWave62aAutonomyKernelIT extends SupervisionPhase5IntegrationSupport {
    @Autowired CanvasJson json;
    @Autowired ApplicationContext context;
    @Autowired ProductionRunMapper runs;
    @Autowired ProjectBudgetMapper pools;
    @Autowired DispatchPlanMapper plans;
    @Autowired ShotTierRoutingPlanMapper routes;
    @Autowired GenerationSubmissionService submissions;
    @Autowired GenerationJobRepository jobs;
    @Autowired RemoteGenerationJobMapper jobRows;
    @Autowired PaidDispatchService paid;
    @Autowired AudioTaskService audio;
    @Autowired AudioTaskRepository audioTasks;
    @Autowired AudioTaskMapper audioRows;
    @Autowired AudioTaskRunner audioRunner;
    @Autowired AgentScopePipelineRunService pipelines;
    @Autowired RunEpochService epochs;
    @Autowired ProductionRunRuntimeService runtime;
    @Autowired BudgetObservabilityService budgets;
    @Autowired SeasonBatchDagAndCircuitBreakerService dag;
    @Autowired SeasonEpisodeDagNodeMapper nodes;
    @Autowired ChargeLedgerService charges;
    @Autowired ProviderBilling billing;
    @Autowired OrphanArtifactMapper orphans;
    @Autowired TransactionTemplate tx;
    @Autowired RoleMapper roles;
    @Autowired UserRoleMapper memberships;
    @Autowired EpisodeScheduleCircuitBreakerService schedules;
    @Autowired AssetItemMapper items;
    @Autowired DispatchQueue queue;
    @Autowired DeltaReviewAndProviderGatewayService gateway;
    @Autowired ApiConfigMapper apis;
    @Autowired AiModelMapper models;

    private User owner;
    private Fixture fixture;
    private long project;
    private long run;
    private Long snapshot;
    private ExecutionPrincipal principal;

    @BeforeEach
    void start() {
        owner = user();
        fixture = fixture(owner, 1);
        project = fixture.project();
        // 固定旧项目额度，验证退费与分支不能突破已配置的 1000 单元。
        budgets.updateBudgetConfig(project, 1000, null, null, null, true, null);
        principal = new ExecutionPrincipal(owner.getId(), null, "credential-1");
        var created = runtime.createOrGetRun(project, new ProductionRunRuntimeService.CreateOrGetRunRequest(
                "first", "E01", "director", "reviewer"), owner.getId());
        run = created.id();
        snapshot = created.snapshotId();
    }

    private Intent intent(String key, Integer quote) {
        return new Intent(project, run, 1L, key, "shot-" + project, "VIDEO", quote, owner.getId());
    }

    private void rejected(String code, ThrowableAssert.ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOfSatisfying(SupervisionException.class, failure -> {
            assertThat(failure.getErrorCode()).isEqualTo(code);
            assertThat(failure.getDetails()).containsEntry("retryable", false);
        });
    }

    private <T> List<T> race(Callable<T> operation) throws Exception {
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var barrier = new CyclicBarrier(100);
            var actions = new ArrayList<Future<T>>();
            for (int i = 0; i < 100; i++) {
                actions.add(workers.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    return operation.call();
                }));
            }
            var results = new ArrayList<T>();
            for (var action : actions) {
                results.add(action.get(30, TimeUnit.SECONDS));
            }
            return results;
        }
    }

    private CompleteNodeRequest completion(ClaimNodeResult claim) {
        return new CompleteNodeRequest("SUCCEEDED", 17, run, "forged", claim.attempt(),
                claim.leaseToken(), claim.runEpoch());
    }

    @Test
    void oneHundredContendersCannotReuseAnotherCredentialOrAnExpiredAttempt() throws Exception {
        var batch = dag.createAndStartBatch(project, new CreateBatchRequest("chaos", "并发", List.of(1), 1,
                500, "BALANCED_SHOWRUNNER", Map.of(), 30));
        var claimed = race(() -> dag.claimNextReadyNode(project, batch.id(), "forged", principal, run, 1L))
                .stream().filter(ClaimNodeResult::claimed).toList();
        assertThat(claimed).hasSize(1);
        var first = claimed.getFirst();
        long node = first.node().id();
        var impostor = new ExecutionPrincipal(owner.getId(), null, "credential-2");
        rejected("STALE_ATTEMPT_SUPERSEDED", () ->
                dag.completeDagNode(project, batch.id(), node, completion(first), impostor));
        nodes.update(null, Wrappers.<SeasonEpisodeDagNodeEntity>lambdaUpdate()
                .eq(SeasonEpisodeDagNodeEntity::getId, node)
                .set(SeasonEpisodeDagNodeEntity::getClaimExpiresAt, LocalDateTime.now().minusSeconds(1)));
        var second = dag.claimNextReadyNode(project, batch.id(), "forged", principal, run, 1L);
        assertThat(second.attempt()).isEqualTo(2L);
        assertThat(second.leaseToken()).isNotEqualTo(first.leaseToken());
        rejected("STALE_ATTEMPT_SUPERSEDED", () ->
                dag.completeDagNode(project, batch.id(), node, completion(first), principal));
        var accepted = race(() -> {
            try {
                dag.completeDagNode(project, batch.id(), node, completion(second), principal);
                return true;
            } catch (SupervisionException failure) {
                assertThat(failure.getErrorCode()).isEqualTo("STALE_ATTEMPT_SUPERSEDED");
                return false;
            }
        });
        assertThat(accepted).filteredOn(Boolean::booleanValue).hasSize(1);
        String key = "race-" + project;
        charges.reserve(intent(key, 100), null);
        charges.begin(key);
        charges.accepted(key);
        var bill = new Bill("transaction-" + project, 43, "CHARGED");
        assertThat(race(() -> charges.settle(project, key, bill).getActualUnits())).containsOnly(43);
        assertThat(budgets.getBudgetStatus(project).remainingUnits()).isEqualTo(957);
    }

    @Test
    void lowerVideoQuoteReplacesOnlyOnePrepaidTargetAndZeroChargeRequiresATerminalBill() {
        String root = "root-" + project;
        budgets.checkAndConsume(project, "STORYBOARD_VIDEO", 2, root, "prepay", owner.getId());
        assertThat(budgets.getBudgetStatus(project).remainingUnits()).isEqualTo(900);
        String key = "discount-" + project;
        charges.reserve(intent(key, 17), root);
        charges.begin(key);
        charges.accepted(key);
        assertThat(budgets.getBudgetStatus(project).remainingUnits()).isEqualTo(933);
        charges.settle(project, key, new Bill("cancelled-" + project, 0, "CANCELLED_ZERO"));
        assertThat(budgets.getBudgetStatus(project).remainingUnits()).isEqualTo(950);
        String second = key + "-second";
        charges.reserve(intent(second, 75), root);
        assertThat(budgets.getBudgetStatus(project).remainingUnits()).isEqualTo(925);
        charges.begin(second);
        charges.accepted(second);
        charges.settle(project, second, new Bill("final-" + project, 61, "CHARGED"));
        assertThat(budgets.getBudgetStatus(project).remainingUnits()).isEqualTo(939);
    }

    @Test
    void disconnectAfterChargeQueriesOriginalKeyAndRequiresAuditedAdministrator() throws Exception {
        String key = "lost-" + project;
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var paid = new AtomicInteger();
        var queried = new AtomicInteger();
        server.createContext("/submit", exchange -> {
            if (key.equals(exchange.getRequestHeaders().getFirst("X-Fusion-Submission-Key"))) {
                paid.incrementAndGet();
            }
            exchange.close();
        });
        server.createContext("/billing/submissions/" + key, exchange -> {
            queried.incrementAndGet();
            exchange.sendResponseHeaders(202, -1);
            exchange.close();
        });
        server.start();
        try {
            var api = ApiConfig.builder().apiUrl("http://127.0.0.1:" + server.getAddress().getPort())
                    .outboundPolicy(new OutboundPolicy("127.0.0.1:" + server.getAddress().getPort()))
                    .apiKey("test").build();
            charges.reserve(intent(key, 90), null);
            charges.begin(key);
            assertThatThrownBy(() -> ProviderBilling.submit(api, key, () -> {
                var request = new Request.Builder().url(api.getApiUrl() + "/submit")
                        .post(RequestBody.create("{}", null)).build();
                try (var response = GenerationHttpClients.singleRequestBuilder().build().newCall(request).execute()) {
                    return response.code();
                } catch (IOException failure) {
                    throw new UncheckedIOException(failure);
                }
            })).isInstanceOf(UncheckedIOException.class);
            billing.verify(api, "{\"submissionBilling\":true}", key, true);
            assertThat(queried.get()).isOne();
            assertThat(paid.get()).isOne();
            assertThat(charges.find(key).getStatus()).isEqualTo(ChargeLedgerService.UNKNOWN);
            rejected(ChargeLedgerService.UNKNOWN, () -> charges.begin(key));
            rejected(ChargeLedgerService.UNKNOWN, () -> charges.reserve(intent(key + "-again", 80), null));
            assertThat(budgets.getBudgetStatus(project).remainingUnits()).isEqualTo(910);
            var bill = new Bill("receipt-" + project, 53, "CHARGED");
            var audit = new Reconciliation(bill, "账单流水原件", "人工核对供应商账单");
            rejected(ChargeLedgerService.UNKNOWN, () -> charges.settle(project, key, bill));
            assertThatThrownBy(() -> charges.reconcile(project, key, audit, principal))
                    .isInstanceOfSatisfying(SupervisionException.class, e -> assertThat(e.getCode()).isEqualTo(403));
            String url = "/api/projects/" + project + "/supervision/phase2b/charges/" + key + "/reconcile";
            assertThat(rawPost(jwt(owner), url, audit).statusCode()).isEqualTo(403);
            var admin = roles.selectOne(Wrappers.<Role>lambdaQuery().eq(Role::getCode, "admin"));
            var membership = new UserRole();
            membership.setUserId(owner.getId());
            membership.setRoleId(admin.getId());
            memberships.insert(membership);
            restPost(jwt(owner), url, audit);
            assertThat(budgets.getBudgetStatus(project).remainingUnits()).isEqualTo(947);
            charges.reserve(intent(key + "-new", 80), null);
            rejected("QUOTE_UNBOUNDED", () -> charges.reserve(intent(key + "-missing", null), null));
            assertThat(runtime.getRun(project, run).status()).isEqualTo("PAUSED");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void pauseFencesLateMediaAndBranchesCannotMintMoney() throws Exception {
        var current = shot(fixture, 1, UUID.randomUUID().toString());
        String key = "late-" + project;
        charges.reserve(intent(key, 800), null);
        charges.begin(key);
        charges.accepted(key);
        var pause = epochs.control(project, run, "pause", new Change(1, null, null, null, null), owner.getId());
        assertThat(pause.runEpoch()).isEqualTo(2);
        assertThat(pause.inFlightJobs()).containsExactly(key);
        var cancellations = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/cancel/" + key, exchange -> {
            cancellations.incrementAndGet();
            exchange.sendResponseHeaders(202, -1);
            exchange.close();
        });
        server.start();
        try {
            assertThat(billing.requestCancel(key, false, () -> {
                var request = new Request.Builder().url("http://127.0.0.1:" + server.getAddress().getPort()
                        + "/cancel/" + key).post(RequestBody.create("{}", null)).build();
                try (var response = GenerationHttpClients.singleRequestBuilder().build().newCall(request).execute()) {
                    return response.code() == 202;
                } catch (IOException failure) {
                    throw new UncheckedIOException(failure);
                }
            })).isTrue();
            assertThat(cancellations.get()).isOne();
        } finally {
            server.stop(0);
        }
        assertThat(budgets.getBudgetStatus(project).remainingUnits()).isEqualTo(200);
        var response = rawPost(jwt(owner), "/api/projects/" + project + "/supervision/phase2b/runs/" + run
                + "/advance-stage", Map.of("stageCode", "STORY_SYNOPSIS", "action", "START", "runEpoch", 1));
        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(response.body()).contains("STALE_EPOCH_SUPERSEDED", "RECHECKOUT", "\"retryable\":false");
        var grant = mcpCredentials.issue(Long.toString(project), new CanvasActor(owner.getId(), null),
                "执行", McpProjectCredentials.READ_WRITE, 3600);
        var rpc = callMcpRpc(grant.token(), "tools/call", Map.of("name", "fusion_run_stage_advance",
                "arguments", Map.of("projectId", Long.toString(project), "runId", Long.toString(run),
                        "stageCode", "STORY_SYNOPSIS", "action", "START", "runEpoch", 1, "requestId", "late")));
        assertThat(rpc.toString()).contains("STALE_EPOCH_SUPERSEDED", "RECHECKOUT", "retryable");
        for (int i = 0; i < 2; i++) {
            tx.executeWithoutResult(status -> assertThat(charges.isolate(key, List.of("old-media"))).isTrue());
            charges.settle(project, key, new Bill("bill-" + key, 720, "CHARGED"));
        }
        assertThat(orphans.selectList(Wrappers.<OrphanArtifact>lambdaQuery().eq(OrphanArtifact::getRunId, run)))
                .singleElement().satisfies(row -> assertThat(row.getMediaJson()).contains("old-media"));
        assertThat(storyboardItemMapper.selectById(current.getId()).getVideoUrl()).isEqualTo(current.getVideoUrl());
        var branch = epochs.control(project, run, "fork", new Change(2, snapshot, "branch", null, null), owner.getId());
        var restored = epochs.control(project, run, "rollback", new Change(2, snapshot, null, null, null), owner.getId());
        assertThat(branch.budgetPoolId()).isEqualTo(restored.budgetPoolId());
        assertThat(epochs.history(project, branch.runId()).getFirst().getParentSnapshotId()).isEqualTo(snapshot);
        assertThat(restored.runEpoch()).isEqualTo(3);
        rejected("BUDGET_EXCEEDED", () -> charges.reserve(new Intent(project, branch.runId(), branch.runEpoch(),
                key + "-fork", "shot", "IMAGE", 281, owner.getId()), null));
        assertThat(budgets.getBudgetStatus(project).remainingUnits()).isEqualTo(280);
    }

    @Test
    void jointTailAndBuffersStopEpisodeEvenWhenEachSingleP90Fits() {
        var now = LocalDateTime.now();
        var durations = List.of(1000L, 1000L, 1000L, 1000L, 1000L, 1000L, 1000L, 1000L, 1000L, 1000L, 60000L);
        var branches = IntStream.range(0, 10).mapToObj(i -> new Branch("shot-" + i, List.of(), durations, 3000)).toList();
        var plan = new Plan(now.plusSeconds(55), .90, 5000, 2000, branches);
        var result = schedules.evaluate(plan, now);
        assertThat(result).isEqualTo(schedules.evaluate(plan, now));
        assertThat(result.completion()).isEqualTo(now.plusSeconds(70));
        assertThat(result.latestStartAt().values()).containsOnly(now.plusSeconds(44));
        rejected("SCHEDULE_DEADLINE_BREACH", () -> epochs.control(project, run, "schedule",
                new Change(1, null, null, plan, null), owner.getId()));
        assertThat(runtime.getRun(project, run).status()).isEqualTo("PAUSED");
        var extended = new Plan(now.plusMinutes(5), .90, 5000, 2000, branches);
        epochs.control(project, run, "schedule", new Change(2, null, null, extended, null), owner.getId());
        var resumed = epochs.control(project, run, "resume", new Change(2, snapshot, null, null, "批准延期"), owner.getId());
        assertThat(resumed.status()).isEqualTo("RUNNING");
    }

    @Test
    void slowAdmissionAndRetryReturnDurableIdsWithoutWaitingForTheProvider() throws Exception {
        var actor = new CanvasActor(owner.getId(), null);
        var api = ApiConfig.builder().name("异步通道").platform("openai_compatible")
                .apiUrl("http://127.0.0.1:" + port + "/no-external").apiKey("test").build();
        apis.insert(api);
        var model = AiModel.builder().name("image").code("IMAGE").modelType(2).status(1)
                .apiConfigId(api.getId()).modelProtocol("openai").config("{}").build();
        models.insert(model);
        var asset = Asset.builder().userId(owner.getId()).projectId(project).name("道具").type("character")
                .ownerType(1).ownerId(owner.getId()).aiPrompt("山门").build();
        assetMapper.insert(asset);
        var item = AssetItem.builder().assetId(asset.getId()).itemType("character").name("角色").build();
        items.insert(item);
        var grant = mcpCredentials.issue(Long.toString(project), actor, "生成", McpProjectCredentials.READ_WRITE, 3600);
        var args = Map.of("projectId", Long.toString(project), "requestId", "async",
                "assetItemId", item.getId().toString(), "imageModelId", model.getId().toString(),
                "productionRunId", Long.toString(run), "runEpoch", 1);
        long start = System.nanoTime();
        var response = callMcpRpc(grant.token(), "tools/call", Map.of("name", "fusion_asset_image_generate",
                "arguments", args)).path("structuredContent");
        long elapsed = Duration.ofNanos(System.nanoTime() - start).toMillis();
        assertThat(elapsed).isLessThanOrEqualTo(2000);
        System.out.println("MCP 生成受理耗时 " + elapsed + " 毫秒");
        String job = response.at("/data/runId").asText();
        assertThat(job).as(response.toString()).startsWith("mcp-");
        assertThat(queue.find(job).getJobId()).isEqualTo(job);
        String channel = "api:" + api.getId();
        var before = LocalDateTime.now();
        var retry = gateway.executeOrRecord(project, new Gateway("IMAGE", channel, model.getCode(), "ASSET",
                asset.getId(), 2, "TIMEOUT", 100L, channel, model.getCode(), model.getId()), actor);
        var stored = queue.find(retry.retryTaskId());
        assertThat(stored.getNextRetryAt()).isAfterOrEqualTo(before.plusNanos(999000000));
        assertThat(stored.getStatus()).isEqualTo("QUEUED");
        flyway.validate();
    }

    private void clearLegacyFields() {
        runs.update(null, Wrappers.<ProductionRunEntity>lambdaUpdate().eq(ProductionRunEntity::getId, run)
                .set(ProductionRunEntity::getRunEpoch, null).set(ProductionRunEntity::getBudgetPoolId, null));
    }

    @Test
    void legacyFirstChargeBindsExistingPoolAndRejectsForeignPool() {
        clearLegacyFields();
        var row = charges.reserve(intent("legacy-" + project, 13), null);
        assertThat(runs.selectById(run).getBudgetPoolId()).isEqualTo(row.getBudgetPoolId());
        var other = pools.ensurePool(fixture(owner, 2).project());
        runs.update(null, Wrappers.<ProductionRunEntity>lambdaUpdate().eq(ProductionRunEntity::getId, run)
                .set(ProductionRunEntity::getBudgetPoolId, other.getId()));
        rejected("STALE_EPOCH_SUPERSEDED", () -> charges.reserve(intent("wrong-" + project, 12), null));
        assertThat(budgets.getBudgetStatus(project).remainingUnits()).isEqualTo(987);
    }

    @RepeatedTest(5)
    void concurrentFirstPoolCreationAndLegacySnapshotNeverReverseLocks() throws Exception {
        clearLegacyFields();
        pools.deleteById(pools.ensurePool(project).getId());
        var barrier = new CyclicBarrier(2);
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var freeze = workers.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return runtime.bindReviewer(project, run, new ProductionRunRuntimeService.BindReviewerRequest(
                        "reviewer", false, null), false);
            });
            var reserve = workers.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return charges.reserve(intent("cold-" + project, 50), null);
            });
            assertThat(freeze.get(10, TimeUnit.SECONDS).budgetPoolId())
                    .isEqualTo(reserve.get(10, TimeUnit.SECONDS).getBudgetPoolId());
        }
        assertThat(budgets.getBudgetStatus(project).remainingUnits()).isEqualTo(19950);
    }

    @ParameterizedTest
    @ValueSource(strings = {"fork", "rollback"})
    void deadlineBreachKeepsRequestedParentAndFrozenPlan(String action) {
        var source = epochs.history(project, run).getFirst();
        epochs.control(project, run, "pause", new Change(1, null, null, null, null), owner.getId());
        var shot = shot(fixture, 1, UUID.randomUUID().toString());
        routes.insert(ShotTierRoutingPlanEntity.builder().projectId(project).shotId(shot.getId())
                .shotTier("A_CORE").shotArchetype("DIALOGUE_ACTING").selectedModelCode("changed")
                .selectedGenerationMode("VIDEO").dialectFamily("H3").budgetPoolTarget("PRODUCTION_POOL")
                .planVersion(5L).compiledDialectPrompt("分叉前变更提示词").build());
        var overdue = new Plan(LocalDateTime.now().minusMinutes(1), .9, 100, 200, List.of());
        epochs.control(project, run, "schedule", new Change(2, null, null, overdue, null), owner.getId());
        assertThat(epochs.history(project, run).getFirst().getInputsJson()).isNotEqualTo(source.getInputsJson());
        rejected("SCHEDULE_DEADLINE_BREACH", () -> epochs.control(project, run, action,
                new Change(2, source.getId(), "derived", null, null), owner.getId()));
        String code = "fork".equals(action) ? "derived" : "first";
        var derived = runtime.listRuns(project).stream().filter(r -> code.equals(r.runCode())).findFirst().orElseThrow();
        assertThat(derived.status()).isEqualTo("PAUSED");
        var saved = epochs.history(project, derived.id()).getFirst();
        assertThat(saved.getParentSnapshotId()).isEqualTo(source.getId());
        assertThat(saved.getParentVersion()).isEqualTo(source.getRunVersion());
        assertThat(saved).usingRecursiveComparison().comparingOnlyFields("seed", "inputsJson", "routingPlanVersion",
                "routingDigest", "refPackDigest", "decisionDigest", "promptDigest").isEqualTo(source);
    }

    @Test
    void allOversizedScheduleFieldsAreInvalidRequests() throws Exception {
        for (String field : List.of("sample", "queue", "review", "mastering")) {
            var branch = new Branch("video", List.of(), List.of(field.equals("sample") ? Long.MAX_VALUE : 1L),
                    field.equals("queue") ? Long.MAX_VALUE : 0);
            var invalid = new Plan(LocalDateTime.now().plusDays(1), 0.9,
                    field.equals("review") ? Long.MAX_VALUE : 0,
                    field.equals("mastering") ? Long.MAX_VALUE : 0, List.of(branch));
            var response = rawPost(jwt(owner), "/api/projects/" + project + "/supervision/phase2b/runs/" + run
                    + "/schedule", new Change(1, null, null, invalid, null));
            assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
            assertThat(response.body()).contains("INVALID_ARGUMENT");
        }
    }

    @Test
    void rejectedLeaseAndPausedDispatchLeaveNeitherReservationNorCharge() {
        var actor = new CanvasActor(owner.getId(), null);
        var api = ApiConfig.builder().name("未外发").platform("openai_compatible")
                .apiUrl("http://127.0.0.1:" + port + "/no-external").apiKey("test").build();
        apis.insert(api);
        var model = AiModel.builder().name("image").code("IMAGE-" + project).modelType(2).status(1)
                .apiConfigId(api.getId()).modelProtocol("openai").config("{}").build();
        models.insert(model);
        var accepted = tx.execute(status -> {
            var record = submissions.image(ImageTask.builder().projectId(project).productionRunId(run)
                    .runEpoch(1L).modelId(model.getId()).count(1).prompt("试镜").build(),
                    "unsent-" + project, ResourceCommandContext.user(actor, null), null);
            jobRows.update(null, Wrappers.<RemoteGenerationJobEntity>lambdaUpdate()
                    .eq(RemoteGenerationJobEntity::getSubmissionId, record.id())
                    .set(RemoteGenerationJobEntity::getNextPollAt, jobs.now().plusHours(1)));
            return record;
        });
        var job = jobs.jobs(accepted.id()).getFirst();
        assertThatThrownBy(() -> paid.beginSubmission(accepted, job, GenerationPreparedRequest.ordinary()))
                .isInstanceOf(GenerationJobException.class);
        assertThat(charges.find(job.id())).isNull();
        var paused = epochs.control(project, run, "pause", new Change(1, null, null, null, null), owner.getId());
        assertThat(paused.inFlightJobs()).isEmpty();
        rejected("STALE_EPOCH_SUPERSEDED", () -> paid.beginSubmission(accepted, job, GenerationPreparedRequest.ordinary()));
        assertThat(budgets.getBudgetStatus(project).remainingUnits()).isEqualTo(1000);
    }

    @Test
    void failedAdmissionAndEpochChangeOnlyRefundUnallocatedCredit() {
        var actor = new CanvasActor(owner.getId(), null);
        for (boolean failure : List.of(true, false)) {
            String root = "mcp-" + UUID.randomUUID();
            budgets.checkAndConsume(project, "ASSET_IMAGE", 2, root, root, owner.getId());
            var scope = new ProjectGenerationScope(project, ProjectMediaPipeline.ASSET, null, List.of(1L, 2L),
                    false, "request", principal.key(), Map.of(), run, 1L);
            tx.executeWithoutResult(status -> {
                charges.lockDispatch();
                pipelines.startProjectGeneration(new AiChatReqVO().setProjectId(project), actor, root, scope).subscribe();
                due(root);
                var claimed = queue.claim("MCP_GENERATION");
                assertThat(claimed.getJobId()).isEqualTo(root);
                queue.finish(claimed, failure ? null : root);
            });
            if (failure) {
                assertThat(budgets.getBudgetStatus(project).remainingUnits()).isEqualTo(1000);
            } else {
                String key = "uncertain-" + project;
                charges.reserveAndBegin(intent(key, 15), root);
                charges.freezeUnknown(key);
                epochs.control(project, run, "pause", new Change(1, null, null, null, null), owner.getId());
                queue.releaseTerminalCredits();
                queue.releaseTerminalCredits();
                assertThat(budgets.getBudgetStatus(project).remainingUnits()).isEqualTo(985);
                assertThat(charges.find(key).getStatus()).isEqualTo(ChargeLedgerService.UNKNOWN);
            }
        }
    }

    private void due(String job) {
        plans.update(null, Wrappers.<DispatchPlan>lambdaUpdate().eq(DispatchPlan::getJobId, job)
                .set(DispatchPlan::getNextRetryAt, LocalDateTime.of(2000, 1, 1, 0, 0)));
    }

    @Test
    void randomizedEncryptionReplaysOnePlanAndExpiredClaimsTerminateOnce() {
        var actor = new CanvasActor(owner.getId(), null);
        var api = ApiConfig.builder().name("幂等重试").platform("openai_compatible")
                .apiUrl("http://127.0.0.1:" + port + "/no-external").apiKey("test").build();
        apis.insert(api);
        var model = AiModel.builder().name("retry-image").code("RETRY-" + project).modelType(2).status(1)
                .apiConfigId(api.getId()).modelProtocol("openai").config("{}").build();
        models.insert(model);
        var asset = Asset.builder().userId(owner.getId()).projectId(project).name("灯笼").type("prop")
                .ownerType(1).ownerId(owner.getId()).aiPrompt("灯笼").build();
        assetMapper.insert(asset);
        String channel = "api:" + api.getId();
        var request = new Gateway("IMAGE", channel, model.getCode(), "ASSET", asset.getId(), 1, "TIMEOUT",
                100L, channel, model.getCode(), model.getId());
        var health = RetryReplayFixture.record(context, project, request, actor);
        String job = RetryReplayFixture.enqueue(context, request, actor, health);
        var first = queue.find(job);
        assertThat(first.getPayloadJson()).contains("enc:v1:");
        assertThat(first.getBusinessDigest()).hasSize(64);
        assertThat(RetryReplayFixture.enqueue(context, request, actor, health)).isEqualTo(job);
        assertThat(queue.find(job).getPayloadJson()).isEqualTo(first.getPayloadJson());
        tx.executeWithoutResult(status -> {
            charges.lockDispatch();
            for (int i = 1; i <= first.getMaxAttempts(); i++) {
                due(job);
                var claim = queue.claim("PROVIDER_RETRY");
                assertThat(claim.getJobId()).isEqualTo(job);
                assertThat(claim.getAttemptCount()).isEqualTo(i);
                due(job);
                var now = LocalDateTime.now();
                assertThat(queue.claim("PROVIDER_RETRY")).isNull();
                queue.finish(claim, "late-success");
                if (i < first.getMaxAttempts()) {
                    assertThat(queue.find(job).getNextRetryAt()).isAfter(now.plusNanos(i * 1000000000L - 10000000));
                }
            }
            assertThat(queue.find(job).getStatus()).isEqualTo("FAILED");
            assertThat(eventOutboxMapper.selectCount(Wrappers.<EventOutboxEntity>lambdaQuery()
                    .eq(EventOutboxEntity::getAggregateId, first.getId())
                    .eq(EventOutboxEntity::getEventType, "DISPATCH_PLAN_SETTLED"))).isOne();
        });
    }

    @Test
    void audioVerifiesEpochAndProjectBeforeAcceptingEvenARepeatedRequest() throws Exception {
        epochs.control(project, run, "pause", new Change(1, null, null, null, null), owner.getId());
        long other = fixture(owner, 2).project();
        for (long target : List.of(project, other)) {
            var request = new AudioTaskData.Create(1L, "stale-" + project,
                    new AudioTaskData.Input("对白", List.of(), "Kore"), target, run, 1L);
            var response = rawPost(jwt(owner), "/api/generation/audio/submit", request);
            assertThat(response.statusCode()).as(response.body()).isEqualTo(409);
            assertThat(response.body()).contains("STALE_EPOCH_SUPERSEDED", "RECHECKOUT", "\"retryable\":false");
        }
    }

    @Test
    void staleAudioCannotRetrySavingAndLostLeaseNeverEntersPaidSubmission() {
        var actor = new CanvasActor(owner.getId(), null);
        var api = ApiConfig.builder().name("语音通道").platform("gemini")
                .apiUrl("http://127.0.0.1:" + port + "/no-external").apiKey("test").build();
        apis.insert(api);
        var model = AiModel.builder().name("语音").code("gemini-2.5-flash-preview-tts").modelType(4)
                .apiConfigId(api.getId()).modelProtocol("gemini").status(1).config("{}").build();
        models.insert(model);
        budgets.updateBudgetConfig(project, null, null, null, null, true, 15);
        var input = new AudioTaskData.Input("山门", List.of(), "Kore");
        var task = new AudioTask();
        task.setId(UUID.randomUUID().toString());
        task.setRequestId("voice-" + project);
        task.setUserId(owner.getId());
        task.setProjectId(project);
        task.setProductionRunId(run);
        task.setRunEpoch(1L);
        task.setModelId(model.getId());
        task.setModelName(model.getName());
        task.setApiConfigId(api.getId());
        task.setModelSnapshotJson(json.write(model));
        task.setApiRouteJson(json.write(new AudioTaskData.Route(api.getPlatform(), api.getApiUrl(), null)));
        task.setInputJson(json.write(input));
        task.setInputHash(json.hash(input));
        task.setState("RUNNING");
        task.setLeaseOwner("live");
        task.setLeaseUntil(LocalDateTime.now().plusDays(1));
        audioTasks.insert(task);
        var lost = audioRows.selectById(task.getId());
        lost.setLeaseOwner("expired");
        assertThatThrownBy(() -> audioRunner.submit(lost)).isInstanceOf(BusinessException.class)
                .hasMessageContaining("任务执行已停止");
        assertThat(charges.find(task.getId())).isNull();
        charges.startAudio(project, task.getId(), "audio:" + json.hash(input), owner.getId(), run, 1L);
        charges.accepted(task.getId());
        audioRows.update(null, Wrappers.<AudioTask>lambdaUpdate().eq(AudioTask::getId, task.getId())
                .set(AudioTask::getOutputJson, "{}"));
        epochs.control(project, run, "pause", new Change(1, null, null, null, null), owner.getId());
        audioTasks.finish(audioRows.selectById(task.getId()), "COMPLETED",
                new AudioTaskData.Result(null, List.of("media://" + UUID.randomUUID())), null);
        assertThat(audioRows.selectById(task.getId()).getOutputJson()).isNull();
        assertThat(audio.get(task.getId(), actor).canRetrySave()).isFalse();
        assertThatThrownBy(() -> audio.retrySave(task.getId(), actor)).isInstanceOf(BusinessException.class);
        assertThat(orphans.selectCount(Wrappers.<OrphanArtifact>lambdaQuery()
                .eq(OrphanArtifact::getSubmissionKey, task.getId()))).isOne();
    }
}

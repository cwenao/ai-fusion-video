package com.stonewu.fusion.integration;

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

class SupervisionWave62aAutonomyKernelIT extends SupervisionPhase5IntegrationSupport {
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
}

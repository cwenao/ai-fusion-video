package com.stonewu.fusion.integration;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.common.security.ssrf.OutboundPolicy;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.entity.project.ProjectMember;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.mcp.McpProjectCredentials;
import com.stonewu.fusion.service.supervision.OrcaApprovalBridge;
import com.stonewu.fusion.service.supervision.phase2b.WebhookUrlValidator;
import java.time.Instant;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import com.stonewu.fusion.entity.supervision.*;
import com.stonewu.fusion.entity.supervision.phase2a.TimelineManifestEntity;
import com.stonewu.fusion.entity.supervision.phase2b.EventOutboxEntity;
import com.stonewu.fusion.entity.supervision.phase3a.NarrativeEpisodeContractEntity;
import com.stonewu.fusion.entity.supervision.phase4a.TableReadSessionEntity;
import com.stonewu.fusion.mapper.ai.AiModelMapper;
import com.stonewu.fusion.mapper.ai.ApiConfigMapper;
import com.stonewu.fusion.mapper.supervision.*;
import com.stonewu.fusion.mapper.supervision.phase2a.TimelineManifestMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.NarrativeEpisodeContractMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.TableReadSessionMapper;
import com.stonewu.fusion.service.generation.transport.GenerationHttpClients;
import com.stonewu.fusion.service.supervision.BudgetObservabilityService;
import com.stonewu.fusion.service.supervision.BusinessIntentLedger;
import com.stonewu.fusion.substrate.v1.PermitFreezeV1;
import com.stonewu.fusion.service.supervision.FormalAdmissionService;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService.*;
import com.stonewu.fusion.service.supervision.kernel.ProviderBilling;
import com.sun.net.httpserver.HttpServer;
import okhttp3.Request;
import okhttp3.RequestBody;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import static org.assertj.core.api.Assertions.*;

class SupervisionWave71aProtocolAndIntentLedgerIT extends Wave71aSupport {
    @Autowired ChargeLedgerService charges;
    @Autowired BudgetObservabilityService budgets;
    @Autowired ChargeReservationMapper reservations;
    @Autowired ProviderBilling billing;

    @DynamicPropertySource
    static void orcaProperties(DynamicPropertyRegistry properties) {
        String key = UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "");
        properties.add("afv.security.config-encryption.master-key", () -> key);
        properties.add("afv.security.config-encryption.write-enabled", () -> true);
        properties.add("afv.security.outbound.allowlist", () -> "127.0.0.1");
        properties.add("app.supervision.orca.poll-ms", () -> 3600000);
    }

    private JsonNode rpc(String query, String profile, String method, Map<String, ?> parameters) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/mcp" + query))
                .header("Authorization", "Bearer " + token)
                .header("X-Fusion-Profile", profile).header("X-Fusion-Envelope", "compact")
                .header("Content-Type", "application/json").header("Accept", "application/json, text/event-stream")
                .header("MCP-Protocol-Version", "2025-06-18")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(Map.of("jsonrpc", "2.0",
                        "id", 1, "method", method, "params", parameters)))).build();
        var result = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(result.statusCode()).isEqualTo(200);
        return mapper.readTree(result.body()).required("result");
    }

    @Test
    void roleAndStageFilterDiscoveryDirectCallsAndNestedSubmissions() throws Exception {
        var first = rpc("", "bootstrap", "tools/list", Map.of());
        assertThat(first.required("tools").findValuesAsText("name")).contains("fusion_work_claim",
                "fusion_work_submit", "fusion_work_subscribe", "fusion_work_handover", "fusion_tool_catalog")
                .doesNotContain("fusion_attention_triage_decide", "fusion_executive_brief_choose_option");
        var query = "?role=writer&stage=SCRIPT";
        assertThat(rpc(query, "", "tools/list", Map.of()).required("tools").findValuesAsText("name"))
                .contains("fusion_script_create", "fusion_script_batch_create").doesNotContain("fusion_asset_create");
        var body = Map.of("episodeId", Long.toString(f.episode()), "runId", Long.toString(run), "expectedVersion", 1);
        var args = new HashMap<String, Object>(body);
        args.put("requestId", "outside");
        args.put("projectId", Long.toString(f.project()));
        var entry = Map.of("projectId", Long.toString(f.project()), "requestId", "nested",
                "tool", "fusion_table_read_request", "arguments", body);
        for (var call : List.of(Map.of("name", "fusion_table_read_request", "arguments", args),
                Map.of("name", "fusion_work_submit", "arguments", entry))) {
            var result = rpc(query, "", "tools/call", call);
            assertThat(result.at("/structuredContent/reason").asText()).isEqualTo("ACCESS_DENIED");
            assertThat(result.path("content").size()).isZero();
        }
        var readOnly = rpc("?role=reader&stage=SCRIPT", "", "tools/list", Map.of());
        assertThat(readOnly.path("tools").findValuesAsText("name")).contains("fusion_script_get")
                .doesNotContain("fusion_work_submit", "fusion_script_create");
        assertThat(call("attention_triage_decide", Map.of()).path("reason").asText()).isEqualTo("HUMAN_APPROVAL_REQUIRED");
        assertThat(call("executive_brief_choose_option", Map.of()).path("reason").asText())
                .isEqualTo("HUMAN_APPROVAL_REQUIRED");
    }

    @Test
    void handoverValidatesTheExactSummaryAndSubscriptionSharesTheExistingCursor() throws Exception {
        String summary = "第三镜通过预检，等待听审";
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(summary.getBytes(StandardCharsets.UTF_8)));
        var entry = new HashMap<String, Object>(Map.of("requestId", "handover", "runId", Long.toString(run),
                "runEpoch", 1, "summary", summary, "summaryDigest", digest));
        assertThat(call("work_handover", entry).at("/data/status").asText()).isEqualTo("VALIDATED");
        entry.put("requestId", "tampered");
        entry.put("summary", "第三镜已锁稿");
        assertThat(call("work_handover", entry).path("reason").asText()).isEqualTo("INVALID_ARGUMENT");
        var pulled = call("work_subscribe", Map.of("requestId", "pull", "tool", "fusion_event_outbox_pull",
                "arguments", Map.of("consumerId", "director", "runId", Long.toString(run))));
        long cursor = pulled.at("/data/nextCursor").asLong();
        assertThat(cursor).isPositive();
        var ack = call("work_subscribe", Map.of("requestId", "ack", "tool", "fusion_event_cursor_ack",
                "arguments", Map.of("consumerId", "director", "lastEventId", cursor)));
        assertThat(ack.at("/data/cursor/lastEventId").asLong()).isEqualTo(cursor);
        assertThat(call("event_outbox_pull", Map.of("consumerId", "director"))
                .at("/data/acknowledgedCursor").asLong()).isEqualTo(cursor);
    }

    @Test
    void allProjectsCredentialUsesOnlyTheRequestedProjectsActiveWorkbench() throws Exception {
        token = mcpCredentials.issue("all", new CanvasActor(owner.getId(), null), "多项目",
                McpProjectCredentials.READ_WRITE, 3600).token();
        var other = fixture(owner, 2);
        var third = fixture(owner, 3);
        checkout(f, "SCRIPT");
        checkout(other, "ASSET_ANCHOR");
        checkout(third, "SHOT_PLAN");
        var catalog = call("tool_catalog", Map.of());
        assertThat(catalog.at("/data/tools").findValuesAsText("name"))
                .contains("fusion_script_create").doesNotContain("fusion_asset_create", "fusion_storyboard_create");
        var assets = projectCall(other, "tool_catalog", Map.of());
        assertThat(assets.at("/data/tools").findValuesAsText("name"))
                .contains("fusion_asset_create").doesNotContain("fusion_script_create");
        assertThat(projectCall(other, "asset_list", Map.of("kind", "asset")).path("ok").asBoolean()).isTrue();
        assertThat(projectCall(third, "storyboard_get", Map.of("kind", "storyboard", "id", Long.toString(third.board())))
                .path("ok").asBoolean()).isTrue();
        assertThat(call("asset_list", Map.of("kind", "asset")).path("reason").asText()).isEqualTo("ACCESS_DENIED");
        var list = rpc("", "", "tools/list", Map.of());
        assertThat(list.required("tools").findValuesAsText("name"))
                .contains("fusion_script_create", "fusion_asset_create", "fusion_storyboard_create");
    }

    private void checkout(Fixture project, String stage) throws Exception {
        var response = projectCall(project, "work_claim", Map.of("tool", "fusion_workbench_checkout",
                "holderId", "worker", "requestId", "checkout-" + stage, "arguments",
                Map.of("scopeTargetKey", "SHOT:" + emptyShot(project).getId(), "stageCode", stage)));
        assertThat(response.at("/data/session/stageCode").asText()).as(response.path("error").toString()).isEqualTo(stage);
    }

    private JsonNode projectCall(Fixture project, String tool, Map<String, ?> parameters) throws Exception {
        var args = new HashMap<String, Object>(parameters);
        args.put("projectId", Long.toString(project.project()));
        return callMcpRpc(token, "tools/call", Map.of("name", "fusion_" + tool, "arguments", args))
                .required("structuredContent");
    }

    @Test
    void chargeListFindsFrozenSceneByAnyCoveredShotWithoutIgnoringOtherFilters() throws Exception {
        charges.reserveAndBegin(intent("group-order", "whole", 50), null, Set.of("shot:7", "shot:8"));
        charges.freezeUnknown("group-order");
        charges.reserve(intent("unrelated-order", "shot:70", 5), null);
        String path = "/api/projects/" + f.project() + "/supervision/phase2b/charges?targetKey=";
        var admin = admin();
        for (String target : List.of("shot:7", "shot:8", "whole")) {
            var result = rawRequest(admin, "GET", path + target + "&status=FROZEN_UNKNOWN_CHARGE", Map.of());
            assertThat(result.statusCode()).isEqualTo(200);
            var rows = mapper.readTree(result.body()).required("data");
            assertThat(rows.findValuesAsText("submissionKey")).containsExactly("group-order");
        }
        for (String filter : List.of("shot:7&status=RESERVED", "shot:7&beforeId=" + charges.find("group-order").getId(),
                "shot:9", "shot:")) {
            var result = rawRequest(admin, "GET", path + filter, Map.of());
            assertThat(mapper.readTree(result.body()).required("data")).isEmpty();
        }
    }

    // 只使用隔离库和本地计数器，核对服务端占位与跨系统协议，不向供应商发送请求。
    @Test
    void unknownOutcomeFreezesBothLedgersAndNeverPostsTwice() {
        var intents = labelContext.getBean(BusinessIntentLedger.class);
        String key = "unknown-" + run;
        var body = mapper.createObjectNode().put("businessIntentKey", key).put("shotId", "7");
        var posts = new AtomicInteger();
        var permit = new PermitFreezeV1(PermitFreezeV1.Mode.FREEZE_ON_UNKNOWN_OUTCOME, key);
        var claim = Map.<String, Object>of("op", "claim", "now", 1, "until", 5, "epoch", 1, "params", key);
        assertThat(permit.apply(claim, Map.of())).isEqualTo("CLAIMED");
        Supplier<JsonNode> attempt = () -> intents.execute(f.project(), "actor", "fusion_storyboard_video_generate",
                key, body, () -> {
                    posts.incrementAndGet();
                    charges.reserveAndBegin(intent(key, "shot:7", 50), null);
                    assertThat(permit.apply(Map.of("op", "intent", "epoch", 1, "now", 2), Map.of()))
                            .isEqualTo("REGISTERED");
                    assertThat(permit.apply(Map.of("op", "consume", "permit", key + ".1", "epoch", 1, "now", 3),
                            Map.of())).isEqualTo("CONSUMED");
                    assertThat(permit.apply(Map.of("op", "post", "epoch", 1, "now", 4), Map.of())).isEqualTo("SENT");
                    assertThat(permit.apply(Map.of("op", "timeout", "epoch", 1, "now", 5), Map.of())).isEqualTo("FROZEN");
                    charges.freezeUnknown(key);
                    throw new IllegalStateException("供应商回执超时");
                });
        assertThatThrownBy(attempt::get).isInstanceOf(IllegalStateException.class).hasMessage("供应商回执超时");
        assertThatThrownBy(attempt::get).isInstanceOfSatisfying(SupervisionException.class,
                ex -> assertThat(ex.getErrorCode()).isEqualTo("REQUEST_IN_PROGRESS"));
        var row = labelContext.getBean(BusinessIntentMapper.class).selectOne(Wrappers.<BusinessIntent>lambdaQuery()
                .eq(BusinessIntent::getProjectId, f.project()).eq(BusinessIntent::getBusinessIntentKey, key));
        assertThat(row.getStatus()).isEqualTo("IN_PROGRESS");
        assertThat(charges.find(key).getStatus()).isEqualTo("FROZEN_UNKNOWN_CHARGE");
        assertThatThrownBy(() -> charges.reserveAndBegin(intent(key + "-retry", "shot:7", 50), null))
                .isInstanceOfSatisfying(SupervisionException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo("FROZEN_UNKNOWN_CHARGE"));
        assertThat(budgets.getBudgetStatus(f.project()).consumedUnits()).isEqualTo(50);
        assertThat(posts.get()).isOne();
        var result = permit.apply(Map.of("op", "claim", "now", 10, "until", 15, "epoch", 2, "params", key), Map.of());
        assertThat(permit.snapshot(result)).containsEntry("result", "FROZEN").containsEntry("locked", true)
                .containsEntry("state", "PENDING_RECONCILE").containsEntry("posts", 1L);
    }

    private Intent intent(String key, String target, int units) {
        return new Intent(f.project(), run, 1L, key, target, "VIDEO", units, owner.getId());
    }

    private <T> List<T> race(List<Callable<T>> calls) throws Exception {
        var barrier = new CyclicBarrier(calls.size());
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var futures = new ArrayList<Future<T>>();
            for (var call : calls) {
                futures.add(workers.submit(() -> {
                    barrier.await(5, TimeUnit.SECONDS);
                    return call.call();
                }));
            }
            List<T> results = new ArrayList<>();
            for (var task : futures) {
                results.add(task.get(30, TimeUnit.SECONDS));
            }
            return results;
        }
    }

    private AiModel model(long channel, int kind) {
        String name = "local-" + UUID.randomUUID();
        var model = AiModel.builder().name(name).code(name).modelType(kind).status(1)
                .apiConfigId(channel).modelProtocol("openai").config("{}").build();
        labelContext.getBean(AiModelMapper.class).insert(model);
        return model;
    }

    @Test
    void threeEntrancesShareOnePaidDispatchAndOnePrepayment() throws Exception {
        flyway.validate();
        assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("1.1.4.4.34");
        var api = ApiConfig.builder().name("本地受理").platform("openai_compatible")
                .apiUrl("http://127.0.0.1:" + port + "/admission-only").apiKey(UUID.randomUUID().toString()).build();
        labelContext.getBean(ApiConfigMapper.class).insert(api);
        var video = model(api.getId(), 3);
        var text = model(api.getId(), 1);
        var shot = emptyShot(f);
        shot.setVideoPrompt("雨夜街角");
        shot.setDuration(BigDecimal.valueOf(4));
        storyboardItemMapper.updateById(shot);
        new FormalShootFixture(labelContext).prepare(f.project(), f.episode(), owner.getId(), video.getId(),
                List.of(shot.getId()), shot.getVideoPrompt());
        var args = new HashMap<String, Object>(Map.of("shotId", shot.getId().toString(),
                "sceneId", Long.toString(f.scene()), "orchestrationModelId", text.getId().toString()));
        var single = new HashMap<>(args);
        single.put("businessIntentKey", "shared");
        single.put("requestId", "single");
        var batch = new HashMap<>(single);
        batch.put("shotIds", List.of(batch.remove("shotId")));
        batch.put("requestId", "batch");
        var unified = Map.of("businessIntentKey", "shared", "requestId", "unified",
                "tool", "fusion_storyboard_video_generate", "arguments", args);
        List<JsonNode> results = race(List.of(() -> call("storyboard_video_generate", single),
                () -> call("storyboard_video_batch_generate", batch), () -> call("work_submit", unified)));
        for (var result : results) {
            assertThat(result.path("ok").asBoolean()).as(result.path("error").toString()).isTrue();
            assertThat(result.at("/data/runId").asText()).isNotBlank().isEqualTo(results.getFirst().at("/data/runId").asText());
        }
        assertThat(ledger.selectCount(Wrappers.<ComputeLedgerEntity>lambdaQuery()
                .eq(ComputeLedgerEntity::getProjectId, f.project()))).isOne();
        single.put("regenerate", true);
        assertThat(call("storyboard_video_generate", single).at("/error/code").asText())
                .isEqualTo("BUSINESS_INTENT_CONFLICT");
        assertThat(budgets.getBudgetStatus(f.project()).consumedUnits()).isEqualTo(50);
    }

    @Test
    void fixedLockOrderProtectsOnePrepaidShareAndUnknownExposure() throws Exception {
        String root = "prepay-" + f.project();
        budgets.checkAndConsume(f.project(), "STORYBOARD_VIDEO", 1, root, root, owner.getId());
        var sibling = labelContext.getAutowireCapableBeanFactory().createBean(ChargeLedgerService.class);
        List<Callable<String>> tasks = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            String key = "channel-" + i;
            var instance = i % 2 == 0 ? charges : sibling;
            tasks.add(() -> {
                try {
                    instance.reserveAndBegin(intent(key, "shot:7", 80), root);
                    return key;
                } catch (SupervisionException denied) {
                    assertThat(denied.getErrorCode()).isEqualTo(ChargeLedgerService.UNKNOWN);
                    return "";
                }
            });
        }
        var winners = race(tasks).stream().filter(s -> !s.isEmpty()).toList();
        assertThat(winners).hasSize(1);
        String original = winners.getFirst();
        assertThat(charges.find(original).getPrepaidUnits()).isEqualTo(50);
        charges.freezeUnknown(original);
        assertThatThrownBy(() -> charges.reserve(intent("retry", "shot:7", 60), null))
                .isInstanceOf(SupervisionException.class);
        assertThatThrownBy(() -> charges.reserveAndBegin(intent("scene", "whole", 40), root, Set.of("shot:7", "shot:9")))
                .isInstanceOfSatisfying(SupervisionException.class, ex ->
                        assertThat(ex.getErrorCode()).isEqualTo(ChargeLedgerService.UNKNOWN));
        charges.reserveAndBegin(intent("other", "shot:8", 30), root);
        assertThat(charges.find("other").getPrepaidUnits()).isZero();
        assertThat(budgets.getBudgetStatus(f.project()).consumedUnits()).isEqualTo(110);
        reservations.update(null, Wrappers.<ChargeReservation>lambdaUpdate()
                .eq(ChargeReservation::getSubmissionKey, original)
                .set(ChargeReservation::getAmountUpperBoundProven, false));
        assertThatThrownBy(() -> charges.reserve(intent("next", "shot:9", 1), null))
                .isInstanceOfSatisfying(SupervisionException.class, ex ->
                        assertThat(ex.getErrorCode()).isEqualTo(ChargeLedgerService.UNKNOWN));
    }

    @Test
    void confirmingAnAlreadyPostedBillAddsOneAuditWithoutASecondDebit() throws Exception {
        String key = "posted-" + run;
        var bill = new Bill("order-" + run, 35, "CHARGED");
        charges.reserveAndBegin(intent(key, "shot:6", 50), null);
        charges.accepted(key);
        charges.settle(f.project(), key, bill);
        String path = "/api/projects/" + f.project() + "/supervision/phase2b/charges/" + key + "/reconcile";
        String admin = admin();
        restPost(admin, path, new Reconciliation(bill, "原始回单", "复核通过"));
        restPost(admin, path, new Reconciliation(bill, "不同凭据", "重复请求"));
        assertThat(charges.find(key).getEvidence()).isEqualTo("原始回单");
        assertThat(budgets.getBudgetStatus(f.project()).consumedUnits()).isEqualTo(35);
        assertThat(rawPost(admin, path, new Reconciliation(new Bill(bill.externalBillingId(), 36, "CHARGED"),
                "不同凭据", "异额请求")).statusCode()).isEqualTo(400);
    }

    @Test
    void localBillSandboxQueriesOnceAndRecordsLateOverspendWithImmutableAudit() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var submissions = new AtomicInteger();
        var queries = new AtomicInteger();
        String key = "late-" + run;
        server.createContext("/submit", exchange -> {
            submissions.incrementAndGet();
            exchange.close();
        });
        server.createContext("/billing/submissions/" + key, exchange -> {
            queries.incrementAndGet();
            exchange.sendResponseHeaders(202, -1);
            exchange.close();
        });
        server.start();
        try {
            String address = "127.0.0.1:" + server.getAddress().getPort();
            var api = ApiConfig.builder().apiUrl("http://" + address).outboundPolicy(new OutboundPolicy(address))
                    .apiKey(UUID.randomUUID().toString()).build();
            charges.reserveAndBegin(intent(key, "shot:8", 25), null);
            assertThatThrownBy(() -> ProviderBilling.submit(api, key, () -> {
                var request = new Request.Builder().url(api.getApiUrl() + "/submit")
                        .post(RequestBody.create("{}", null)).build();
                try (var response = GenerationHttpClients.singleRequestBuilder().build().newCall(request).execute()) {
                    return response.code();
                } catch (IOException failure) {
                    throw new UncheckedIOException(failure);
                }
            })).isInstanceOf(UncheckedIOException.class);
            charges.accepted(key);
            billing.verify(api, mapper.writeValueAsString(Map.of("submissionBilling", true)), key, true);
            assertThat(submissions.get()).isOne();
            assertThat(queries.get()).isOne();
            assertThat(charges.find(key).getStatus()).isEqualTo(ChargeLedgerService.UNKNOWN);
            var audit = new Reconciliation(new Bill("local-" + key, 20100, "CHARGED"), "沙盒回执", "复核迟到实扣");
            var path = "/api/projects/" + f.project() + "/supervision/phase2b/charges/" + key + "/reconcile";
            assertThat(rawPost(jwt(owner), path, audit).statusCode()).isEqualTo(403);
            var admin = admin();
            restPost(admin, path, audit);
            restPost(admin, path, audit);
            assertThat(charges.find(key).getLateChargeExceeded()).isTrue();
            assertThat(budgets.getBudgetStatus(f.project()).consumedUnits()).isEqualTo(20100);
            assertThat(labelContext.getBean(ChargeReconciliationMapper.class).selectList(
                    Wrappers.<ChargeReconciliation>lambdaQuery().eq(ChargeReconciliation::getProjectId, f.project())))
                    .singleElement().satisfies(row -> assertThat(row.getAuditJson()).contains("BUDGET_EXCEEDED", key));
            assertThatThrownBy(() -> charges.reserve(intent("stop", "shot:10", 1), null))
                    .isInstanceOfSatisfying(SupervisionException.class, ex ->
                            assertThat(ex.getErrorCode()).isEqualTo("BUDGET_EXCEEDED"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void realRenderedEvidenceRequiresIndependentSignatureAndWakesTheBoundRun() throws Exception {
        signRenderedEvidence(null);
    }

    @Test
    void signedOrcaReviewRequiresCurrentSystemAdminAndTheDeliveredEvidence() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String secret = UUID.randomUUID().toString();
        server.createContext("/review", exchange -> {
            try (exchange) {
                String raw = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                var signature = exchange.getRequestHeaders().getFirst("X-Fusion-Signature");
                boolean signed = WebhookUrlValidator.signHmacSha256(secret, raw).equals(signature);
                exchange.sendResponseHeaders(signed ? 200 : 403, -1);
            }
        });
        server.start();
        try {
            String path = "/api/supervision/projects/" + f.project() + "/external-approvals/";
            String admin = admin();
            var manager = user();
            projectMemberMapper.insert(ProjectMember.builder().projectId(f.project()).userId(manager.getId()).role(2).build());
            assertThat(rawRequest(admin, "PUT", path + "channel", Map.of("enabled", true, "secretKey", secret,
                    "targetUrl", "http://127.0.0.1:" + server.getAddress().getPort() + "/review")).statusCode()).isEqualTo(200);
            var binding = Map.of("externalId", "director", "userId", owner.getId(), "enabled", true);
            assertThat(rawRequest(jwt(manager), "PUT", path + "bindings", binding).statusCode()).isEqualTo(403);
            assertThat(rawRequest(admin, "PUT", path + "bindings", binding).statusCode()).isEqualTo(200);
            assertThat(rawRequest(admin, "PUT", path + "bindings", Map.of("enabled", true, "externalId", "manager",
                    "userId", manager.getId())).statusCode()).isEqualTo(200);
            signRenderedEvidence(secret);
        } finally {
            server.stop(0);
        }
    }

    private HttpResponse<String> callback(String secret, String external, JsonNode data, int decisionOffset,
                                          int targetOffset, String digest) throws Exception {
        var body = mapper.writeValueAsString(new OrcaApprovalBridge.Callback(UUID.randomUUID().toString(),
                Instant.now().getEpochSecond(), external, data.required("decisionId").asLong(),
                data.required("decisionVersion").asInt() + decisionOffset, data.required("targetVersion").asInt() + targetOffset,
                digest, "APPROVE_AND_LOCK", null));
        String path = "/api/supervision/projects/" + f.project() + "/external-approvals/callback";
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Content-Type", "application/json")
                .header("X-Fusion-Signature", WebhookUrlValidator.signHmacSha256(secret, f.project() + "." + body))
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }

    private void signRenderedEvidence(String secret) throws Exception {
        var shot = emptyShot(f);
        new FormalShootFixture(labelContext).prepare(f.project(), f.episode(), owner.getId(), null,
                List.of(shot.getId()), "街角", true, false);
        var contracts = labelContext.getBean(NarrativeEpisodeContractMapper.class);
        var contract = contracts.selectOne(Wrappers.<NarrativeEpisodeContractEntity>lambdaQuery()
                .eq(NarrativeEpisodeContractEntity::getProjectId, f.project()));
        var commit = Map.of("episodeNumber", 1, "episodeId", Long.toString(f.episode()), "requestId", "commit",
                "expectedVersion", contract.getVersion());
        var result = call("narrative_gate_commit", commit);
        assertThat(result.at("/data/gatePassed").asBoolean()).as(result.toString()).isTrue();
        assertThat(call("narrative_gate_commit", commit).at("/data/replayed").asBoolean()).isTrue();
        assertThat(contracts.selectById(contract.getId()).getGatePassed()).isOne();
        var reads = labelContext.getBean(TableReadSessionMapper.class);
        var read = reads.selectOne(Wrappers.<TableReadSessionEntity>lambdaQuery()
                .eq(TableReadSessionEntity::getProjectId, f.project()));
        var manifests = labelContext.getBean(TimelineManifestMapper.class);
        var manifest = manifests.selectOne(Wrappers.<TimelineManifestEntity>lambdaQuery()
                .eq(TimelineManifestEntity::getProjectId, f.project()));
        var admin = secret == null ? admin() : jwt(owner);
        var member = user();
        var manager = user();
        projectMemberMapper.insert(ProjectMember.builder().projectId(f.project()).userId(manager.getId()).role(2).build());
        var foreign = user();
        fixture(foreign, 1);
        projectMemberMapper.insert(ProjectMember.builder().projectId(f.project()).userId(member.getId()).role(3).build());
        var expected = new HashMap<Long, JsonNode>();
        for (boolean audio : List.of(true, false)) {
            var tool = audio ? "table_read_request" : "animatic_request";
            var args = new HashMap<String, Object>(Map.of("requestId", tool, "runId", Long.toString(run),
                    audio ? "episodeId" : "manifestId", audio ? Long.toString(f.episode()) : manifest.getId().toString(),
                    "expectedVersion", audio ? read.getTargetVersion() : manifest.getVersion()));
            var response = call(tool, args);
            assertThat(response.path("status").asText()).as(response.toString()).isEqualTo("PENDING_HUMAN");
            var data = response.required("data");
            if (secret != null) {
                // 已送达的旧卡片也必须拒签，不能将已替代单当作成功重放。
                labelContext.getBean(OrcaApprovalBridge.class).dispatch();
                args.put("requestId", tool + "-refresh");
                var refreshed = call(tool, args).required("data");
                assertThat(refreshed.required("decisionId")).isNotEqualTo(data.required("decisionId"));
                var stale = callback(secret, "director", data, 0, 0, data.required("dependencyDigest").asText());
                assertThat(stale.statusCode()).as(stale.body()).isEqualTo(409);
                assertThat(stale.body()).contains("APPROVAL_EVIDENCE_STALE");
                data = refreshed;
            }
            String path = "/api/supervision/projects/" + f.project() + "/decisions/" + data.path("decisionId").asText() + "/decide";
            var body = new HashMap<String, Object>(Map.of("action", "APPROVE_AND_LOCK", "expectedVersion", 0,
                    "targetVersion", data.required("targetVersion").intValue(), "dependencyDigest", "stale"));
            assertThat(rawPost(admin, path, body).statusCode()).isEqualTo(409);
            body.put("dependencyDigest", data.required("dependencyDigest").asText());
            assertThat(rawPost(jwt(member), path, body).statusCode()).isEqualTo(403);
            assertThat(rawPost(jwt(manager), path, body).statusCode()).isEqualTo(403);
            assertThat(rawPost(jwt(foreign), path, body).statusCode()).isEqualTo(403);
            expected.put(data.required("decisionId").asLong(), data);
            if (secret == null) {
                restPost(admin, path, body);
            } else {
                labelContext.getBean(OrcaApprovalBridge.class).dispatch();
                String digest = data.required("dependencyDigest").asText();
                assertThat(callback(secret, "manager", data, 0, 0, digest).statusCode()).isEqualTo(403);
                assertThat(callback(secret, "director", data, 1, 0, digest).statusCode()).isEqualTo(403);
                assertThat(callback(secret, "director", data, 0, 1, digest).statusCode()).isEqualTo(409);
                assertThat(callback(secret, "director", data, 0, 0, "stale").statusCode()).isEqualTo(409);
                assertThat(callback(secret, "director", data, 0, 0, digest).body()).contains("APPLIED");
            }
        }
        assertThat(reads.selectById(read.getId()).getHumanApproved()).isOne();
        assertThat(manifests.selectById(manifest.getId()).getAnimaticApproved()).isOne();
        labelContext.getBean(FormalAdmissionService.class).require(f.project(), shot.getId());
        assertThat(eventOutboxMapper.selectList(Wrappers.<EventOutboxEntity>lambdaQuery()
                .eq(EventOutboxEntity::getRunId, run).eq(EventOutboxEntity::getEventType, "DECISION_RESOLVED")))
                .hasSize(2).allSatisfy(event -> {
                    var payload = mapper.readTree(event.getPayloadJson());
                    var decision = expected.remove(payload.required("decisionId").asLong());
                    assertThat(decision).isNotNull();
                    assertThat(payload.required("projectId").asLong()).isEqualTo(f.project());
                    assertThat(payload.required("decidedBy").asLong()).isEqualTo(owner.getId());
                    for (String field : List.of("runId", "targetKind", "targetId", "targetVersion")) {
                        assertThat(payload.required(field).asText()).isEqualTo(decision.required(field).asText());
                    }
                });
    }
}

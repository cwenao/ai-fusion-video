package com.stonewu.fusion.integration;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.common.security.ssrf.OutboundPolicy;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.entity.ai.ApiConfig;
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
import static org.assertj.core.api.Assertions.*;

class SupervisionWave71aProtocolAndIntentLedgerIT extends Wave71aSupport {
    @Autowired ChargeLedgerService charges;
    @Autowired BudgetObservabilityService budgets;
    @Autowired ChargeReservationMapper reservations;
    @Autowired ProviderBilling billing;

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
        assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("1.1.4.4.24");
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
            var audit = new Reconciliation(new Bill("local-" + key, 1100, "CHARGED"), "沙盒回执", "复核迟到实扣");
            var path = "/api/projects/" + f.project() + "/supervision/phase2b/charges/" + key + "/reconcile";
            assertThat(rawPost(jwt(owner), path, audit).statusCode()).isEqualTo(403);
            var admin = admin();
            restPost(admin, path, audit);
            restPost(admin, path, audit);
            assertThat(charges.find(key).getLateChargeExceeded()).isTrue();
            assertThat(budgets.getBudgetStatus(f.project()).consumedUnits()).isEqualTo(1100);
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
        var admin = admin();
        for (boolean audio : List.of(true, false)) {
            var tool = audio ? "table_read_request" : "animatic_request";
            var response = call(tool, Map.of("requestId", tool, "runId", Long.toString(run),
                    audio ? "episodeId" : "manifestId", audio ? Long.toString(f.episode()) : manifest.getId().toString(),
                    "expectedVersion", audio ? read.getTargetVersion() : manifest.getVersion()));
            assertThat(response.path("status").asText()).as(response.toString()).isEqualTo("PENDING_HUMAN");
            var data = response.required("data");
            String path = "/api/supervision/projects/" + f.project() + "/decisions/" + data.path("decisionId").asText() + "/decide";
            var body = new HashMap<String, Object>(Map.of("action", "APPROVE_AND_LOCK", "expectedVersion", 0,
                    "targetVersion", data.required("targetVersion").intValue(), "dependencyDigest", "stale"));
            assertThat(rawPost(admin, path, body).statusCode()).isEqualTo(409);
            body.put("dependencyDigest", data.required("dependencyDigest").asText());
            restPost(admin, path, body);
        }
        assertThat(reads.selectById(read.getId()).getHumanApproved()).isOne();
        assertThat(manifests.selectById(manifest.getId()).getAnimaticApproved()).isOne();
        labelContext.getBean(FormalAdmissionService.class).require(f.project(), shot.getId());
        assertThat(eventOutboxMapper.selectList(Wrappers.<EventOutboxEntity>lambdaQuery()
                .eq(EventOutboxEntity::getRunId, run).eq(EventOutboxEntity::getEventType, "DECISION_RESOLVED")))
                .hasSize(2).allSatisfy(event -> assertThat(event.getPayloadJson()).contains("projectId", "runId",
                        "decisionId", "targetKind", "targetId", "targetVersion"));
    }
}

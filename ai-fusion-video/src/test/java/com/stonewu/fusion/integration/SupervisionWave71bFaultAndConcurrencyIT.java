package com.stonewu.fusion.integration;

import com.stonewu.fusion.service.ai.ProviderAuthorization;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.entity.supervision.phase2b.ProductionRunEntity;
import com.stonewu.fusion.mapper.supervision.DecisionInboxMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.ProductionRunMapper;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.generation.job.GenerationJobCommands;
import com.stonewu.fusion.service.generation.job.GenerationJobRepository;
import com.stonewu.fusion.service.supervision.kernel.EpisodeScheduleCircuitBreakerService.Plan;
import com.stonewu.fusion.common.security.ssrf.OutboundPolicy;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.entity.supervision.ChargeReconciliation;
import com.stonewu.fusion.entity.supervision.ComputeLedgerEntity;
import com.stonewu.fusion.entity.supervision.kernel.AgentHandover;
import com.stonewu.fusion.entity.supervision.kernel.GenerationSnapshotProjection;
import com.stonewu.fusion.mapper.supervision.kernel.GenerationSnapshotProjectionMapper;
import com.stonewu.fusion.entity.supervision.phase2b.EventOutboxEntity;
import com.stonewu.fusion.entity.supervision.phase3b.SeasonEpisodeDagNodeEntity;
import com.stonewu.fusion.mapper.supervision.ChargeReconciliationMapper;
import com.stonewu.fusion.mapper.supervision.kernel.AgentHandoverMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.SeasonEpisodeDagNodeMapper;
import com.stonewu.fusion.service.generation.job.GenerationSnapshots;
import com.stonewu.fusion.service.generation.transport.GenerationHttpClients;
import com.stonewu.fusion.service.supervision.BudgetObservabilityService;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService.Bill;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService.Intent;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService.Reconciliation;
import com.stonewu.fusion.service.supervision.kernel.ProviderBilling;
import com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService;
import okhttp3.Request;
import okhttp3.RequestBody;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

class SupervisionWave71bFaultAndConcurrencyIT extends Wave71bSandbox {
    @Autowired ReactiveEventOutboxService events;
    @Autowired GenerationSnapshots snapshots;
    @Autowired GenerationSnapshotProjectionMapper projections;
    @Autowired TransactionTemplate transactions;
    @Autowired ChargeLedgerService charges;
    @Autowired ProviderBilling billing;
    @Autowired BudgetObservabilityService budgets;
    @Autowired ChargeReconciliationMapper audits;
    @Autowired SeasonEpisodeDagNodeMapper nodes;
    @Autowired AgentHandoverMapper handovers;
    @Autowired ProductionRunMapper runs;
    @Autowired DecisionInboxMapper decisions;
    @Autowired GenerationJobCommands commands;
    @Autowired GenerationJobRepository jobs;

    @TestFactory
    List<DynamicTest> faults() {
        return List.of(dynamicTest("01 断线后按响应位点续读", this::reconnect),
                dynamicTest("02 裁剪后恢复在途和产物", this::prune),
                dynamicTest("03 续租转派和限时跨凭证查单", this::handover),
                dynamicTest("04 重投和重复实扣回执", this::duplicate),
                dynamicTest("05 受理断线只查单并冻结，迟到实扣人工核销", this::unknown),
                dynamicTest("06 单条批量与统一意图并发", this::raceIntent),
                dynamicTest("07 未签旧签与非管理员", this::signatures),
                dynamicTest("08 活跃租约仅允许持有人删除", this::leaseDelete),
                dynamicTest("09 创建交接遇到工期违约仍持久化停机决策", () -> deadline(false)),
                dynamicTest("10 接受交接遇到工期违约仍持久化停机决策", () -> deadline(true)),
                dynamicTest("11 同工序竞争、回执重放、即时撤权与定向交接", this::competeAndRevoke),
                dynamicTest("12 排队分镜帧取消后归还预占并发布唯一终态", this::cancelQueuedFrame));
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }

    private String project() throws Exception {
        return callMcpRpc(credential, "tools/call", Map.of("name", "fusion_project_create", "arguments",
                Map.of("name", "故障注入", "requestId", key()))).at("/structuredContent/data/projectId").asText();
    }

    private JsonNode call(String token, String project, String name, Map<String, ?> body) throws Exception {
        var args = new HashMap<String, Object>(body);
        args.put("projectId", project);
        if (!List.of("generation_get", "media_get", "event_outbox_pull").contains(name)) {
            args.putIfAbsent("requestId", key());
        }
        return callMcpRpc(token, "tools/call", Map.of("name", "fusion_" + name, "arguments", args))
                .required("structuredContent");
    }

    private JsonNode data(JsonNode response) {
        assertThat(response.path("ok").asBoolean()).as(response.path("error").toString()).isTrue();
        return response.required("data");
    }

    private void denied(JsonNode response) {
        assertThat(response.at("/error/code").asText()).as(response.toString()).isEqualTo("ACCESS_DENIED");
    }

    private long sse(long project, long after, boolean header) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/projects/" + project
                + "/supervision/phase2b/events/stream?afterCursor=" + (header ? 0 : after)))
                .header("Authorization", ProviderAuthorization.bearer(ApiConfig.builder().apiKey(administrator).build()))
                .timeout(Duration.ofSeconds(10));
        if (header) {
            request.header("Last-Event-ID", Long.toString(after));
        }
        try (var http = HttpClient.newHttpClient();
             var lines = http.send(request.GET().build(), HttpResponse.BodyHandlers.ofLines()).body()) {
            return lines.filter(line -> line.startsWith("id:")).map(line -> Long.parseLong(line.substring(3).trim()))
                    .findFirst().orElseThrow();
        }
    }

    private void reconnect() throws Exception {
        long project = Long.parseLong(project());
        long first = events.publishEvent(project, null, "REVIEW_REQUESTED", "shot", 1L, Map.of()).id();
        assertThat(sse(project, 0, false)).isEqualTo(first);
        long second = events.publishEvent(project, null, "REVIEW_REQUESTED", "shot", 2L, Map.of()).id();
        assertThat(sse(project, first, true)).isEqualTo(second);
        long third = events.publishEvent(project, null, "REVIEW_REQUESTED", "shot", 3L, Map.of()).id();
        assertThat(sse(project, second, false)).isEqualTo(third);
        assertThat(data(call(credential, Long.toString(project), "event_outbox_pull", Map.of("afterCursor", first)))
                .required("events").findValuesAsText("id")).containsExactly(Long.toString(second), Long.toString(third));
    }

    private String frame(Wave71bJourney j) throws Exception {
        int version = j.call("storyboard_get", Map.of("kind", "shot", "id", j.shot)).required("version").asInt();
        return j.write("storyboard_frame_generate", Map.of("shotId", j.shot, "expectedVersion", version,
                "purpose", "ANIMATIC_GUIDE_FRAME", "frameType", "first", "imageModelId", imageModel,
                "productionRunId", j.run, "runEpoch", 1)).required("jobId").asText();
    }

    private void prune() throws Exception {
        try (var client = new Wave71bClient.Jdk(port, credential)) {
            var j = new Wave71bJourney(client);
            j.prepare(frame, wave);
            String job = frame(j);
            var done = j.event("MEDIA_GENERATION_TERMINAL");
            assertThat(done.required("jobId").asText()).isEqualTo(job);
            assertThat(done.required("mediaResourceIds").size()).isOne();
            imageEntered = new CountDownLatch(1);
            imageGate = new CountDownLatch(1);
            try {
                String pending = frame(j);
                assertThat(imageEntered.await(12, TimeUnit.SECONDS)).isTrue();
                long project = Long.parseLong(j.project);
                long high = events.publishEvent(project, null, "REVIEW_REQUESTED", "shot", Long.valueOf(j.shot), Map.of()).id();
                eventOutboxMapper.delete(Wrappers.<EventOutboxEntity>lambdaQuery()
                        .eq(EventOutboxEntity::getProjectId, project).lt(EventOutboxEntity::getId, high));
                var rebuilt = j.write("work_subscribe", Map.of("tool", "fusion_event_outbox_pull",
                        "arguments", Map.of("afterCursor", j.cursor, "waitMs", 2000)));
                assertThat(rebuilt.required("status").asText()).isEqualTo("SNAPSHOT_REBUILD_REQUIRED");
                j.cursor = rebuilt.at("/snapshot/watermarkEventId").asLong();
                assertThat(j.cursor).isEqualTo(high);
                var tasks = rebuilt.at("/snapshot/generations");
                assertThat(tasks).isEqualTo(client.read(j.project + "/runs/snapshots").required("generations"));
                assertThat(tasks.findValuesAsText("jobId")).containsExactly(job, pending);
                assertThat(tasks.at("/0/mediaResourceIds")).isEqualTo(done.required("mediaResourceIds"));
                assertThat(tasks.at("/1/status").asText()).isIn("RUNNING", "SUBMITTING");
                imageGate.countDown();
                assertThat(j.event("MEDIA_GENERATION_TERMINAL").required("jobId").asText()).isEqualTo(pending);
                assertThat(countEvents(project, "MEDIA_GENERATION_TERMINAL")).isOne();
                // 模拟升级前已有产物但没有投影的任务。只读重建不得补发终态。
                projections.delete(Wrappers.<GenerationSnapshotProjection>lambdaQuery()
                        .eq(GenerationSnapshotProjection::getProjectId, project)
                        .eq(GenerationSnapshotProjection::getJobId, job));
                var history = client.read(j.project + "/runs/snapshots").required("generations");
                assertThat(history.findValuesAsText("jobId")).containsExactlyInAnyOrder(job, pending);
                assertThat(history.at("/1/mediaResourceIds")).isEqualTo(done.required("mediaResourceIds"));
                assertThat(countEvents(project, "MEDIA_GENERATION_TERMINAL")).isOne();
            } finally {
                imageGate.countDown();
            }
        }
    }

    private <T> List<T> race(List<Callable<T>> calls) throws Exception {
        var start = new CyclicBarrier(calls.size());
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var pending = calls.stream().map(c -> executor.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return c.call();
            })).toList();
            var results = new ArrayList<T>();
            for (var job : pending) {
                results.add(job.get(30, TimeUnit.SECONDS));
            }
            return results;
        }
    }

    private JsonNode claim(String token, Wave71bJourney j, String batch, String worker, JsonNode lease) throws Exception {
        var body = new HashMap<String, Object>(Map.of("workerId", worker, "batchId", batch, "linkedRunId", j.run,
                "roleQueue", "SCRIPT", "runEpoch", 1));
        var wrapper = new HashMap<String, Object>(Map.of("tool", "fusion_season_dag_claim_next", "arguments", body));
        if (lease != null) {
            body.put("action", "RENEW");
            body.put("nodeId", lease.at("/node/id").asText());
            body.put("attempt", lease.required("attempt").asInt());
            body.put("leaseEpoch", lease.required("leaseEpoch").asInt());
            wrapper.put("leaseToken", lease.required("leaseToken").asText());
        }
        return call(token, j.project, "work_claim", wrapper);
    }

    private void handover() throws Exception {
        try (var client = new Wave71bClient.Jdk(port, credential)) {
            var j = new Wave71bJourney(client);
            j.prepare(frame, wave);
            String job = frame(j);
            String media = j.event("MEDIA_GENERATION_TERMINAL").at("/mediaResourceIds/0").asText();
            String batch = j.write("season_batch_create_and_start", Map.of("batchCode", "S1", "episodeNumbers", List.of(1)))
                    .at("/batch/id").asText();
            assertThat(j.write("season_dag_claim_next", Map.of("batchId", batch, "workerId", "A", "roleQueue", "EDIT",
                    "linkedRunId", j.run, "runEpoch", 1)).required("claimed").asBoolean()).isFalse();
            var first = data(claim(credential, j, batch, "A", null));
            var heartbeat = data(claim(credential, j, batch, "A", first));
            assertThat(heartbeat.required("leaseEpoch")).isEqualTo(first.required("leaseEpoch"));
            assertThat(heartbeat.at("/node/heartbeatAt").asText()).isNotBlank();
            var nodeId = first.at("/node/id").asText();
            String summary = "接管首帧核验";
            var create = new HashMap<String, Object>(Map.of("action", "CREATE", "summary", summary, "summaryDigest",
                    Wave71bJourney.sha(summary.getBytes(StandardCharsets.UTF_8)), "runId", j.run, "runEpoch", 1,
                    "taskRef", job, "toRole", "STORYBOARD", "dagNodeId", nodeId, "evidenceVersion", 1));
            create.put("attempt", first.required("attempt").asInt());
            create.put("leaseEpoch", first.required("leaseEpoch").asInt());
            create.put("leaseToken", first.required("leaseToken").asText());
            String code = j.write("work_handover", create).required("handoverCode").asText();
            var accept = Map.of("action", "ACCEPT", "handoverCode", code);
            denied(call(second, j.project, "generation_get", Map.of("jobId", job)));
            denied(call(third, j.project, "work_handover", accept));
            nodes.update(Wrappers.<SeasonEpisodeDagNodeEntity>lambdaUpdate()
                    .eq(SeasonEpisodeDagNodeEntity::getId, Long.valueOf(nodeId))
                    .set(SeasonEpisodeDagNodeEntity::getClaimExpiresAt, LocalDateTime.now().minusMinutes(1)));
            var next = data(claim(second, j, batch, "B", null));
            assertThat(next.required("attempt").asLong()).isEqualTo(first.required("attempt").asLong() + 1);
            assertThat(next.required("leaseEpoch").asLong()).isEqualTo(first.required("leaseEpoch").asLong() + 1);
            assertThat(next.required("leaseToken")).isNotEqualTo(first.required("leaseToken"));
            assertThat(claim(credential, j, batch, "A", first).at("/error/code").asText())
                    .isEqualTo("STALE_ATTEMPT_SUPERSEDED");
            assertThat(call(credential, j.project, "season_dag_node_complete", Map.of("nodeId", nodeId, "batchId", batch,
                    "workerId", "A", "linkedRunId", j.run, "runEpoch", 1, "attempt", 1, "leaseEpoch", 1,
                    "leaseToken", first.required("leaseToken").asText())).at("/error/code").asText())
                    .isEqualTo("STALE_ATTEMPT_SUPERSEDED");
            denied(call(credential, j.project, "work_handover", create));
            assertThat(nodes.selectById(nodeId).getClaimedByWorker()).isEqualTo("B");
            data(call(second, j.project, "work_claim", Map.of("tool", "fusion_workbench_checkout", "holderId", "B",
                    "arguments", Map.of("scopeTargetKey", "SHOT:" + j.shot, "stageCode", "SHOT_PLAN"))));
            var ticket = data(call(second, j.project, "work_handover", accept));
            assertThat(ticket.required("receiptDigest").asText()).hasSize(64);
            assertThat(data(call(second, j.project, "generation_get", Map.of("jobId", job)))
                    .at("/mediaResourceIds/0").asText()).isEqualTo(media);
            assertThat(data(call(second, j.project, "media_get", Map.of("mediaResourceId", media)))
                    .required("sha256").asText()).isEqualTo(Wave71bJourney.sha(Files.readAllBytes(frame)));
            denied(call(second, project(), "generation_get", Map.of("jobId", job)));
            denied(call(third, j.project, "generation_get", Map.of("jobId", job)));
            handovers.update(Wrappers.<AgentHandover>lambdaUpdate().eq(AgentHandover::getHandoverCode, code)
                    .set(AgentHandover::getExpiresAt, LocalDateTime.now().minusMinutes(1)));
            denied(call(second, j.project, "generation_get", Map.of("jobId", job)));
        }
    }

    private void duplicate() throws Exception {
        try (var client = new Wave71bClient.Jdk(port, second)) {
            var j = new Wave71bJourney(client);
            j.prepare(frame, wave);
            String job = frame(j);
            long project = Long.parseLong(j.project);
            var terminal = j.event("MEDIA_GENERATION_TERMINAL");
            String submission = terminal.required("submissionKey").asText();
            var bill = new Bill("order-" + job, 3, "CHARGED");
            assertThat(charges.find(job).getStatus()).isEqualTo("ACCRUED_PENDING_RECONCILE");
            assertThat(charges.find(job).getActualUnits()).isNull();
            Callable<String> callback = () -> {
                transactions.executeWithoutResult(status -> {
                    charges.lockDispatch();
                    snapshots.project(submission);
                });
                return charges.settle(project, job, bill).getStatus();
            };
            assertThat(race(List.of(callback, callback, callback))).containsOnly("SETTLED");
            assertThat(countEvents(project, "MEDIA_GENERATION_TERMINAL")).isEqualTo(1L);
            assertThat(budgets.getBudgetStatus(project).consumedUnits()).isEqualTo(3);
            var receipt = new Reconciliation(bill, "沙盒实扣回单", "管理员核对");
            var path = "/api/projects/" + project + "/supervision/phase2b/charges/" + job + "/reconcile";
            restPost(administrator, path, receipt);
            restPost(administrator, path, receipt);
            assertThat(audits.selectCount(Wrappers.<ChargeReconciliation>lambdaQuery()
                    .eq(ChargeReconciliation::getProjectId, project))).isEqualTo(1L);
            assertThat(budgets.getBudgetStatus(project).consumedUnits()).isEqualTo(3);
        }
    }

    private void unknown() throws Exception {
        long project = Long.parseLong(project());
        String job = key();
        var submitted = new AtomicInteger();
        var queries = new AtomicInteger();
        server.createContext("/submit", exchange -> {
            submitted.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            exchange.close();
        });
        server.createContext("/billing/submissions/" + job, exchange -> {
            queries.incrementAndGet();
            exchange.sendResponseHeaders(202, -1);
            exchange.close();
        });
        String host = "127.0.0.1:" + server.getAddress().getPort();
        var api = ApiConfig.builder().apiUrl("http://" + host).outboundPolicy(new OutboundPolicy(host))
                .apiKey(key()).build();
        var intent = new Intent(project, null, null, job, "shot:8", "VIDEO", 25, actorId);
        assertThat(charges.reserve(intent, null).getStatus()).isEqualTo("RESERVED");
        charges.begin(job);
        assertThatThrownBy(() -> ProviderBilling.submit(api, job, () -> {
            var request = new Request.Builder().url(api.getApiUrl() + "/submit").post(RequestBody.create("{}", null)).build();
            try (var response = GenerationHttpClients.singleRequestBuilder().build().newCall(request).execute()) {
                return response.code();
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        })).isInstanceOf(UncheckedIOException.class);
        billing.verify(api, mapper.writeValueAsString(Map.of("submissionBilling", true)), job, true);
        assertThat(submitted.get()).isOne();
        assertThat(queries.get()).isOne();
        assertThat(charges.find(job).getStatus()).isEqualTo(ChargeLedgerService.UNKNOWN);
        assertThatThrownBy(() -> charges.reserve(new Intent(project, null, null, key(), "shot:8", "VIDEO", 25, actorId),
                null)).isInstanceOf(SupervisionException.class);
        var receipt = new Reconciliation(new Bill("late-" + job, 20100, "CHARGED"), "沙盒回单", "确认迟到实扣");
        restPost(administrator, "/api/projects/" + project + "/supervision/phase2b/charges/" + job + "/reconcile", receipt);
        assertThat(charges.find(job).getLateChargeExceeded()).isTrue();
        assertThat(budgets.getBudgetStatus(project).consumedUnits()).isEqualTo(20100);
        assertThat(audits.selectList(Wrappers.<ChargeReconciliation>lambdaQuery()
                .eq(ChargeReconciliation::getProjectId, project))).singleElement()
                .satisfies(row -> assertThat(row.getAuditJson()).contains("BUDGET_EXCEEDED", job));
    }

    private void raceIntent() throws Exception {
        try (var client = new Wave71bClient.Jdk(port, third)) {
            var j = new Wave71bJourney(client);
            for (var ticket : j.prepare(frame, wave)) {
                sign(j.project, ticket);
            }
            expectedShot = j.shot;
            int before = videoSubmits.get();
            var args = new HashMap<String, Object>(Map.of("shotId", j.shot, "sceneId", j.scene,
                    "orchestrationModelId", textModel, "productionRunId", j.run, "runEpoch", 1));
            var single = new HashMap<>(args);
            single.put("businessIntentKey", "same-shot");
            var batch = new HashMap<>(single);
            batch.put("shotIds", List.of(batch.remove("shotId")));
            var work = Map.of("tool", "fusion_storyboard_video_generate", "arguments", args,
                    "businessIntentKey", "same-shot");
            List<JsonNode> orders = race(List.of(
                    () -> call(third, j.project, "storyboard_video_generate", single),
                    () -> call(third, j.project, "storyboard_video_batch_generate", batch),
                    () -> call(third, j.project, "work_submit", work)));
            for (var response : orders) {
                assertThat(data(response).required("runId")).isEqualTo(orders.getFirst().at("/data/runId"));
            }
            single.put("regenerate", true);
            assertThat(call(third, j.project, "storyboard_video_generate", single).at("/error/code").asText())
                    .isEqualTo("BUSINESS_INTENT_CONFLICT");
            assertThat(j.event("DISPATCH_PLAN_SETTLED").required("status").asText()).isEqualTo("ACCEPTED");
            assertThat(j.event("MEDIA_GENERATION_TERMINAL").required("terminalStatus").asText()).isEqualTo("SUCCEEDED");
            assertThat(j.event("MEDIA_GENERATION_TERMINAL").required("stage").asText()).isEqualTo("WRITEBACK");
            assertThat(videoSubmits.get() - before).isOne();
            assertThat(ledger.selectCount(Wrappers.<ComputeLedgerEntity>lambdaQuery()
                    .eq(ComputeLedgerEntity::getProjectId, Long.valueOf(j.project)))).isEqualTo(1L);
            // 三种入口共用一次视频单，编排推理的预占独立于视频成本。
            var ledgerRows = charges.recent(Long.parseLong(j.project), null);
            assertThat(ledgerRows).filteredOn(order -> "VIDEO".equals(order.getModality()))
                    .singleElement().satisfies(order -> assertThat(order.getQuoteUpperBound()).isEqualTo(10));
            var inference = ledgerRows.stream().filter(order -> "LLM".equals(order.getModality())).toList();
            assertThat(inference).isNotEmpty().allSatisfy(order -> {
                assertThat(order.getQuoteUpperBound()).isOne();
                assertThat(order.getActualUnits()).isNull();
            });
            assertThat(ledgerRows).hasSize(1 + inference.size());
            assertThat(budgets.getBudgetStatus(Long.valueOf(j.project)).consumedUnits()).isEqualTo(10 + inference.size());
        }
    }

    private void signatures() throws Exception {
        try (var client = new Wave71bClient.Jdk(port, second)) {
            var j = new Wave71bJourney(client);
            var tickets = j.prepare(frame, wave);
            var args = Map.of("shotId", j.shot, "sceneId", j.scene, "orchestrationModelId", textModel,
                    "productionRunId", j.run, "runEpoch", 1);
            var unsigned = call(second, j.project, "storyboard_video_generate", args);
            assertThat(unsigned.at("/error/code").asText()).isEqualTo("FORMAL_ADMISSION_DENIED");
            String outsider = jwt(user());
            for (var ticket : tickets) {
                var path = "/api/supervision/projects/" + j.project + "/decisions/" + ticket.required("decisionId").asText()
                        + "/decide";
                var body = new HashMap<String, Object>(Map.of("action", "APPROVE_AND_LOCK", "expectedVersion", 0,
                        "targetVersion", ticket.required("targetVersion").asInt(),
                        "dependencyDigest", ticket.required("dependencyDigest").asText()));
                assertThat(rawPost(outsider, path, body).statusCode()).isEqualTo(403);
                body.put("targetVersion", ticket.required("targetVersion").asInt() + 1);
                assertThat(rawPost(administrator, path, body).statusCode()).isEqualTo(409);
                body.put("targetVersion", ticket.required("targetVersion").asInt());
                body.put("dependencyDigest", "stale");
                assertThat(rawPost(administrator, path, body).statusCode()).isEqualTo(409);
            }
            long project = Long.parseLong(j.project);
            assertThat(countEvents(project, "DECISION_RESOLVED")).isZero();
            assertThat(countEvents(project, "DISPATCH_PLAN_SETTLED")).isZero();
            assertThat(budgets.getBudgetStatus(project).consumedUnits()).isZero();
        }
    }

    private void leaseDelete() throws Exception {
        String project = project();
        var asset = data(call(credential, project, "asset_create", Map.of("kind", "asset",
                "fields", Map.of("name", "灯笼", "type", "prop")))).required("resource");
        String id = asset.required("id").asText();
        var lease = data(call(credential, project, "governance_lease_acquire", Map.of("holderId", "A",
                "targets", List.of(Map.of("targetKind", "asset", "targetId", id)))));
        var args = Map.of("holderId", "A", "leaseToken", lease.at("/leases/0/leaseToken").asText(),
                "kind", "asset", "targets", List.of(Map.of("id", id, "expectedVersion", asset.required("version").asInt())));
        assertThat(call(second, project, "asset_batch_delete", args).at("/error/code").asText()).isEqualTo("LEASE_CONFLICT");
        data(call(credential, project, "asset_batch_delete", args));
        assertThat(assetMapper.selectById(id)).isNull();
    }

    private Map<String, Object> offer(Wave71bJourney j, String job) throws Exception {
        String summary = "首帧已生成，请核验";
        return Map.of("action", "CREATE", "summary", summary, "summaryDigest",
                Wave71bJourney.sha(summary.getBytes(StandardCharsets.UTF_8)), "runId", j.run, "runEpoch", 1,
                "taskRef", job, "toRole", "STORYBOARD", "evidenceVersion", 1);
    }

    private String checkout(Wave71bJourney j, String token, String worker) throws Exception {
        var session = data(call(token, j.project, "work_claim", Map.of("tool", "fusion_workbench_checkout",
                "holderId", worker, "arguments", Map.of("scopeTargetKey", "SHOT:" + j.shot, "stageCode", "SHOT_PLAN"))))
                .required("session");
        assertThat(session.required("stageCode").asText()).isEqualTo("SHOT_PLAN");
        return session.at("/leaseTokens/0").asText();
    }

    private void deadline(boolean accepting) throws Exception {
        String owner = clientCredentials.get(accepting ? 1 : 0);
        try (var client = new Wave71bClient.Jdk(port, owner)) {
            var j = new Wave71bJourney(client);
            j.prepare(frame, wave);
            var create = offer(j, frame(j));
            j.event("MEDIA_GENERATION_TERMINAL");
            JsonNode ticket = null;
            String receiver = clientCredentials.get(5);
            if (accepting) {
                ticket = j.write("work_handover", create);
                checkout(j, receiver, "receiver");
            }
            // 将实际运行的截止时间推进至过去，触发下一次业务入口的工期检查。
            long runId = Long.parseLong(j.run);
            var plan = new Plan(LocalDateTime.now().minusMinutes(1), 0.95, 0, 0, List.of());
            runs.update(Wrappers.<ProductionRunEntity>lambdaUpdate().eq(ProductionRunEntity::getId, runId)
                    .set(ProductionRunEntity::getScheduleJson, mapper.writeValueAsString(plan)));
            var response = accepting
                    ? call(receiver, j.project, "work_handover", Map.of("action", "ACCEPT",
                            "handoverCode", ticket.required("handoverCode").asText()))
                    : call(owner, j.project, "work_handover", create);
            assertThat(response.at("/error/code").asText()).as(response.toString()).isEqualTo("SCHEDULE_DEADLINE_BREACH");
            long decisionId = response.at("/error/details/decisionId").asLong();
            assertThat(decisionId).isPositive();
            var row = runs.selectById(runId);
            assertThat(row.getStatus()).isEqualTo("PAUSED");
            assertThat(row.getRunEpoch()).isEqualTo(2L);
            assertThat(row.getHoldDecisionId()).isEqualTo(decisionId);
            var decision = decisions.selectById(decisionId);
            assertThat(decision).isNotNull();
            assertThat(decision.getProjectId()).isEqualTo(Long.valueOf(j.project));
            assertThat(decision.getCategory()).isEqualTo("SCHEDULE_DEADLINE_BREACH");
            assertThat(decision.getStatus()).isEqualTo("PENDING");
            assertThat(mapper.readTree(decision.getEvidenceJson()).required("runId").asLong()).isEqualTo(runId);
            var tickets = handovers.selectList(Wrappers.<AgentHandover>lambdaQuery()
                    .eq(AgentHandover::getProjectId, row.getProjectId()));
            if (accepting) {
                assertThat(tickets).singleElement().satisfies(t -> assertThat(t.getStatus()).isEqualTo("OPEN"));
            } else {
                assertThat(tickets).isEmpty();
            }
        }
    }

    private void replay(String token, String project, Map<String, ?> args, JsonNode original) throws Exception {
        var retry = data(call(token, project, "work_handover", args));
        assertThat(original.required("replayed").asBoolean()).isFalse();
        assertThat(retry.required("replayed").asBoolean()).isTrue();
        ObjectNode expected = original.deepCopy();
        expected.put("replayed", true);
        assertThat(retry).isEqualTo(expected);
    }

    private void competeAndRevoke() throws Exception {
        String owner = clientCredentials.get(2);
        String a = clientCredentials.get(3);
        String b = clientCredentials.get(4);
        try (var client = new Wave71bClient.Jdk(port, owner)) {
            var j = new Wave71bJourney(client);
            j.prepare(frame, wave);
            String job = frame(j);
            j.event("MEDIA_GENERATION_TERMINAL");
            var create = offer(j, job);
            var open = j.write("work_handover", create);
            // 工作台授予查单范围，写租约互斥。A 释放写租约后保留工序会话，B 再检出同一镜头。
            String lease = checkout(j, a, "A");
            data(call(a, j.project, "governance_lease_release", Map.of("holderId", "A", "leaseToken", lease)));
            checkout(j, b, "B");
            String code = open.required("handoverCode").asText();
            for (String receiver : List.of(a, b)) {
                assertThat(data(call(receiver, j.project, "work_handover", Map.of("action", "GET", "handoverCode", code)))
                        .required("status").asText()).isEqualTo("OPEN");
            }
            var accept = Map.of("action", "ACCEPT", "handoverCode", code, "requestId", key());
            List<JsonNode> results = race(List.of(() -> call(a, j.project, "work_handover", accept),
                    () -> call(b, j.project, "work_handover", accept)));
            int winner = results.getFirst().required("ok").asBoolean() ? 0 : 1;
            String receiver = List.of(a, b).get(winner);
            var accepted = data(results.get(winner));
            denied(results.get(1 - winner));
            assertThat(accepted.required("status").asText()).isEqualTo("ACCEPTED");
            assertThat(accepted.required("receiptDigest").asText()).hasSize(64);
            var query = Map.of("jobId", job);
            data(call(receiver, j.project, "generation_get", query));
            denied(call(List.of(a, b).get(1 - winner), j.project, "generation_get", query));
            var cancel = Map.of("action", "CANCEL", "handoverCode", code, "requestId", key());
            var cancelled = data(call(owner, j.project, "work_handover", cancel));
            assertThat(cancelled.required("status").asText()).isEqualTo("CANCELLED");
            denied(call(receiver, j.project, "generation_get", query));
            replay(receiver, j.project, accept, accepted);
            replay(owner, j.project, cancel, cancelled);
            denied(call(receiver, j.project, "generation_get", query));

            var directed = new HashMap<>(create);
            directed.put("toPrincipalKey", accepted.required("acceptedByPrincipalKey").asText());
            var target = j.write("work_handover", directed);
            var directedAccept = Map.of("action", "ACCEPT", "handoverCode", target.required("handoverCode").asText());
            denied(call(List.of(a, b).get(1 - winner), j.project, "work_handover", directedAccept));
            data(call(receiver, j.project, "work_handover", directedAccept));
        }
    }

    private void cancelQueuedFrame() throws Exception {
        try (var occupying = new Wave71bClient.Jdk(port, clientCredentials.get(3));
             var queued = new Wave71bClient.Jdk(port, clientCredentials.get(4))) {
            var first = new Wave71bJourney(occupying);
            var next = new Wave71bJourney(queued);
            first.prepare(frame, wave);
            next.prepare(frame, wave);
            long projectId = Long.parseLong(next.project);
            var model = models.selectById(imageModel);
            // 让另一个项目实际占满通道，保证本项目已提交预占、尚未外发。
            models.update(Wrappers.<AiModel>lambdaUpdate().eq(AiModel::getId, model.getId())
                    .set(AiModel::getMaxConcurrency, 1));
            imageEntered = new CountDownLatch(1);
            imageGate = new CountDownLatch(1);
            try {
                frame(first);
                assertThat(imageEntered.await(12, TimeUnit.SECONDS)).isTrue();
                String id = frame(next);
                var job = jobs.get(id);
                assertThat(job.phase()).isEqualTo("NEW");
                assertThat(job.state()).isIn("QUEUED", "READY");
                var reservation = charges.find(id);
                assertThat(reservation.getStatus()).isEqualTo("RESERVED");
                assertThat(reservation.getQuoteUpperBound()).isPositive();
                assertThat(budgets.getBudgetStatus(projectId).consumedUnits()).isEqualTo(reservation.getQuoteUpperBound());
                var submission = jobs.submission(job.submissionId());
                var actor = new CanvasActor(actorId, null);
                assertThat(commands.cancel(submission.kind(), submission.taskId(), actor)).isTrue();
                assertThat(charges.find(id).getStatus()).isEqualTo("RELEASED");
                assertThat(budgets.getBudgetStatus(projectId).consumedUnits()).isZero();
                var terminal = next.event("MEDIA_GENERATION_TERMINAL");
                assertThat(terminal.required("jobId").asText()).isEqualTo(id);
                assertThat(terminal.required("terminalStatus").asText()).isEqualTo("CANCELLED");
                assertThat(commands.cancel(submission.kind(), submission.taskId(), actor)).isFalse();
                assertThat(countEvents(projectId, "MEDIA_GENERATION_TERMINAL")).isOne();
            } finally {
                imageGate.countDown();
                models.update(Wrappers.<AiModel>lambdaUpdate().eq(AiModel::getId, model.getId())
                        .set(AiModel::getMaxConcurrency, model.getMaxConcurrency()));
            }
            assertThat(first.event("MEDIA_GENERATION_TERMINAL").required("terminalStatus").asText()).isEqualTo("SUCCEEDED");
        }
    }
}

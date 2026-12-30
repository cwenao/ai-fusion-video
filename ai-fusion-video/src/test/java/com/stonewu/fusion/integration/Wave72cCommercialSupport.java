package com.stonewu.fusion.integration;

import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.mapper.generation.AudioTaskMapper;
import com.stonewu.fusion.mapper.system.SystemConfigMapper;
import com.stonewu.fusion.service.ai.ApiConfigService;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.generation.audio.AudioTaskData;
import com.stonewu.fusion.service.generation.audio.AudioTaskService;
import com.stonewu.fusion.service.supervision.BudgetObservabilityService;
import com.stonewu.fusion.service.supervision.kernel.*;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService.*;
import com.sun.net.httpserver.HttpExchange;
import org.springframework.beans.factory.annotation.Autowired;
import java.io.IOException;
import java.nio.file.Files;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;

/** 本地回环执行真实派发、对象存储及账务事务，不向外部供应商发单。 */
abstract class Wave72cCommercialSupport extends Wave71bSandbox {
    @Autowired ChargeLedgerService charges;
    @Autowired BudgetObservabilityService budgets;
    @Autowired AudioTaskService audio;
    @Autowired AudioTaskMapper tasks;
    @Autowired SystemConfigMapper settings;
    @Autowired ApiConfigService configs;
    @Autowired AuthoritativePricingService pricing;
    final Set<String> orders = new LinkedHashSet<>();
    final AtomicInteger lookups = new AtomicInteger();
    final CountDownLatch entered = new CountDownLatch(1);
    final CountDownLatch release = new CountDownLatch(1);
    String backup;
    volatile boolean reject;
    volatile boolean confirmed;
    volatile String failed;
    String audition;
    final Map<String, Integer> invoices = new ConcurrentHashMap<>();
    volatile String timeoutKey;

    int version(Wave71bJourney j) throws Exception {
        return j.call("storyboard_get", Map.of("kind", "shot", "id", j.shot)).required("version").asInt();
    }

    String path(long project) {
        return "/api/projects/" + project + "/supervision/phase2b/";
    }

    Bill bill(String key, int units) {
        return new Bill("local-" + key, units, units > 0 ? "CHARGED" : "FAILED_ZERO");
    }

    void audit(String key, String modality, int units, int bound) throws Exception {
        var row = charges.find(key);
        assertThat(row.getModality()).isEqualTo(modality);
        assertThat(row.getQuoteUpperBound()).isEqualTo(bound);
        String url = path(row.getProjectId()) + "charges/" + key;
        var audit = new Reconciliation(bill(key, units), "本地桩回单", "核对实扣");
        restPost(administrator, url + "/reconcile", audit);
        restPost(administrator, url + "/reconcile", audit);
        var detail = mapper.readTree(rawRequest(administrator, "GET", url + "/review", Map.of()).body()).required("data");
        assertThat(detail.required("audits").size()).isOne();
        assertThat(detail.at("/order/actualUnits").asInt()).isEqualTo(units);
        assertThat(detail.at("/order/status").asText()).isEqualTo("SETTLED");
        if (units > 0) {
            assertThat(detail.at("/price/sampleCount").asLong()).isPositive();
        }
        assertThat(orders.add(key)).isTrue();
        System.out.printf("SANDBOX %s %s %s %s %d %d %s%n", modality, row.getProviderCode(), row.getSpecKey(), key,
                bound, units, row.getStatus());
    }

    void send(HttpExchange exchange, String mime, byte[] data) throws IOException {
        try (exchange) {
            exchange.getResponseHeaders().set("Content-Type", mime);
            exchange.sendResponseHeaders(200, data.length);
            exchange.getResponseBody().write(data);
        }
    }

    void speechRoutes() {
        var model = models.selectById(voiceModel);
        model.setConfig("{\"submissionBilling\":true}");
        models.updateById(model);
        var api = ApiConfig.builder().platform("openai_compatible").name("备路")
                .apiUrl(base()).apiKey(cipher.write(UUID.randomUUID().toString())).build();
        apis.insert(api);
        var speech = AiModel.builder().apiConfigId(api.getId()).name("备路").code("tts-1").modelType(4)
                .status(1).config(model.getConfig()).build();
        models.insert(speech);
        backup = speech.getId().toString();
        server.createContext("/v1/audio/speech", exchange -> {
            var input = mapper.readTree(exchange.getRequestBody());
            assertThat(input.path("voice").asText()).isEqualTo("alloy");
            submissionKeys.add(exchange.getRequestHeaders().getFirst("X-Fusion-Submission-Key"));
            send(exchange, "audio/wav", Files.readAllBytes(wave));
        });
        server.createContext("/billing/submissions/", exchange -> {
            lookups.incrementAndGet();
            String key = exchange.getRequestURI().getPath().substring("/billing/submissions/".length());
            if (key.equals(timeoutKey)) {
                exchange.sendResponseHeaders(504, -1);
                exchange.close();
                return;
            }
            if (reject && !confirmed) {
                exchange.sendResponseHeaders(404, -1);
                exchange.close();
                return;
            }
            int units = key.equals(failed) ? 0 : invoices.getOrDefault(key, 5);
            send(exchange, "application/json", mapper.writeValueAsBytes(Map.of("submissionKey", key,
                    "terminal", true, "terminalState", bill(key, units).terminalState(), "actualUnits", units,
                    "externalBillingId", bill(key, units).externalBillingId())));
        });
    }

    Map<String, Object> args(Wave71bJourney j, String model) throws Exception {
        return new HashMap<>(Map.of("businessIntentKey", "tts-" + UUID.randomUUID(), "projectId", j.project, "shotId", j.shot, "expectedVersion", version(j),
                "purpose", "TABLE_READ_VOICE_SAMPLE", "voice", model.equals(backup) ? "alloy" : "Kore",
                "audioModelId", model, "productionRunId", j.run, "runEpoch", 1, "requestId", UUID.randomUUID().toString()));
    }

    void refused(Wave71bJourney j) throws Exception {
        int count = submissionKeys.size();
        var response = j.client.call("dialogue_tts_submit", args(j, backup));
        assertThat(response.path("ok").asBoolean()).isFalse();
        assertThat(charges.recent(Long.parseLong(j.project), null)).hasSize(orders.size() + (reject ? 1 : 0));
        assertThat(submissionKeys).hasSize(count);
    }

    void completed(String key) {
        await().atMost(Duration.ofSeconds(25)).untilAsserted(() -> {
            var row = tasks.selectById(key);
            assertThat(row.getState()).as(row.getErrorMessage()).isEqualTo("COMPLETED");
            assertThat(row.getResultJson()).contains("media://");
            assertThat(charges.find(key).getStatus()).isEqualTo("SETTLED");
        });
    }

    void speech(Wave71bJourney j, int primaryCount) throws Exception {
        long project = Long.parseLong(j.project);
        budgets.updateBudgetConfig(project, 1000, null, null, null, true, 4);
        var sample = audio.create(new AudioTaskData.Create(Long.valueOf(backup), UUID.randomUUID().toString(),
                new AudioTaskData.Input("再见", List.of(), "alloy"), project, null, null), new CanvasActor(actorId, null));
        audition = sample.id();
        completed(sample.id());
        audit(sample.id(), "AUDIO", 5, 4);
        refused(j);
        // 供应商实际扣费为 5，显式提高硬顶后才允许后续报价。
        budgets.updateBudgetConfig(project, 1000, null, null, null, true, 5);
        for (int index = 0; index < primaryCount; index++) {
            String key = j.call("dialogue_tts_submit", args(j, voiceModel)).required("jobId").asText();
            completed(key);
            audit(key, "AUDIO", 5, 5);
        }
        restPost(administrator, path(project) + "tts/auditions", Map.of("shotId", j.shot,
                "auditionTaskId", sample.id(), "expiresAt", LocalDateTime.now().plusDays(1)));
        reject = true;
        server.createContext("/v1beta/models/", exchange -> {
            try (exchange) {
                submissionKeys.add(exchange.getRequestHeaders().getFirst("X-Fusion-Submission-Key"));
                exchange.getRequestBody().readAllBytes();
                entered.countDown();
                try {
                    release.await(15, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                exchange.getResponseHeaders().set("Retry-After", "3");
                exchange.sendResponseHeaders(429, -1);
            }
        });
        failed = j.call("dialogue_tts_submit", args(j, voiceModel)).required("jobId").asText();
        try {
            assertThat(entered.await(15, TimeUnit.SECONDS)).isTrue();
            assertThat(charges.find(failed).getStatus()).isEqualTo("SUBMITTING");
            refused(j);
        } finally {
            release.countDown();
        }
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(charges.find(failed).getStatus()).isEqualTo(ChargeLedgerService.UNKNOWN);
            var task = tasks.selectById(failed);
            assertThat(Duration.between(task.getUpdateTime(), task.getNextPollAt()).toSeconds()).isEqualTo(3);
        });
        refused(j);
        confirmed = true;
        assertThat(restPost(administrator, path(project) + "charges/" + failed + "/verify", Map.of())
                .at("/data/terminalState").asText()).isEqualTo("FAILED_ZERO");
        audit(failed, "AUDIO", 0, 5);
        String key = j.call("dialogue_tts_submit", args(j, backup)).required("jobId").asText();
        completed(key);
        audit(key, "AUDIO", 5, 5);
        assertThat(budgets.getBudgetStatus(project).consumedUnits()).isEqualTo((primaryCount + 2) * 5);
        assertThat(lookups.get()).isGreaterThanOrEqualTo(primaryCount + 4);
    }

    String base() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

}

package com.stonewu.fusion.integration;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.common.security.ssrf.OutboundPolicy;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.entity.system.SystemConfig;
import com.stonewu.fusion.mapper.generation.AudioTaskMapper;
import com.stonewu.fusion.mapper.system.SystemConfigMapper;
import com.stonewu.fusion.service.ai.ApiConfigService;
import com.stonewu.fusion.service.mcp.McpProjectCredentials;
import com.stonewu.fusion.service.ai.comfyui.ComfyUiTiming;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.generation.audio.AudioTaskData;
import com.stonewu.fusion.service.generation.audio.AudioTaskService;
import com.stonewu.fusion.service.generation.transport.GenerationProviderFailure;
import com.stonewu.fusion.service.supervision.BudgetObservabilityService;
import com.stonewu.fusion.service.supervision.kernel.*;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService.*;
import com.stonewu.fusion.service.supervision.phase2b.WebhookUrlValidator;
import com.stonewu.fusion.service.supervision.phase5a.ProviderTraffic;
import com.sun.net.httpserver.HttpExchange;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;

/** 本地回环执行真实派发、对象存储及账务事务，不向外部供应商发单。 */
class SupervisionWave72cCommercialResilienceIT extends Wave71bSandbox {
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

    @Test
    void commercialLoop() throws Exception {
        flyway.validate();
        assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("1.1.4.4.29");
        operations();
        traffic();
        speechRoutes();
        try (var client = new Wave71bClient.Jdk(port, credential)) {
            var j = new Wave71bJourney(client);
            j.prepare(frame, wave);
            speech(j);
        }
        for (int index = 0; index < 6; index++) {
            try (var client = new Wave71bClient.Jdk(port, clientCredentials.get(index))) {
                var j = new Wave71bJourney(client);
                j.prepare(frame, wave);
                String key = j.write("storyboard_frame_generate", Map.of("shotId", j.shot,
                        "expectedVersion", version(j), "purpose", "ANIMATIC_GUIDE_FRAME", "frameType", "first",
                        "imageModelId", imageModel, "productionRunId", j.run, "runEpoch", 1)).required("jobId").asText();
                var done = j.event("MEDIA_GENERATION_TERMINAL");
                assertThat(done.required("mediaResourceIds").size()).isOne();
                if (index == 0) {
                    callback(key);
                }
                audit(key, "IMAGE", 14, index == 0 ? 10 : 14);
            }
            try (var client = new Wave71bClient.Jdk(port, mcpCredentials.issue("all",
                    new CanvasActor(actorId, null), "视频项目 " + index, McpProjectCredentials.READ_WRITE, 3600).token())) {
                var j = new Wave71bJourney(client);
                for (var ticket : j.prepare(frame, wave)) {
                    sign(j.project, ticket);
                }
                expectedShot = j.shot;
                j.write("work_submit", Map.of("tool", "fusion_storyboard_video_generate",
                        "businessIntentKey", "video-" + j.shot, "arguments", Map.of("shotId", j.shot,
                                "sceneId", j.scene, "orchestrationModelId", textModel,
                                "productionRunId", j.run, "runEpoch", 1)));
                assertThat(j.event("DISPATCH_PLAN_SETTLED").required("status").asText()).isEqualTo("ACCEPTED");
                var generated = j.event("MEDIA_GENERATION_TERMINAL");
                assertThat(generated.required("terminalStatus").asText()).isEqualTo("SUCCEEDED");
                assertThat(j.event("MEDIA_GENERATION_TERMINAL").required("stage").asText()).isEqualTo("WRITEBACK");
                audit(charges.recent(Long.parseLong(j.project), null).getFirst().getSubmissionKey(),
                        "VIDEO", 12, index == 0 ? 10 : 12);
            }
        }
        assertThat(orders).hasSize(20);
        assertThat(submissionKeys).containsExactlyInAnyOrderElementsOf(orders);
        assertThat(videoSubmits.get()).isEqualTo(6);
    }

    private int version(Wave71bJourney j) throws Exception {
        return j.call("storyboard_get", Map.of("kind", "shot", "id", j.shot)).required("version").asInt();
    }

    private String path(long project) {
        return "/api/projects/" + project + "/supervision/phase2b/";
    }

    private Bill bill(String key, int units) {
        return new Bill("local-" + key, units, units > 0 ? "CHARGED" : "FAILED_ZERO");
    }

    private void audit(String key, String modality, int units, int bound) throws Exception {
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
        System.out.printf("W72C %s %s %s %s %d %d %s%n", modality, row.getProviderCode(), row.getSpecKey(), key,
                bound, units, row.getStatus());
    }

    private void send(HttpExchange exchange, String mime, byte[] data) throws IOException {
        try (exchange) {
            exchange.getResponseHeaders().set("Content-Type", mime);
            exchange.sendResponseHeaders(200, data.length);
            exchange.getResponseBody().write(data);
        }
    }

    private void speechRoutes() {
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
            if (reject && !confirmed) {
                exchange.sendResponseHeaders(404, -1);
                exchange.close();
                return;
            }
            int units = key.equals(failed) ? 0 : 5;
            send(exchange, "application/json", mapper.writeValueAsBytes(Map.of("submissionKey", key,
                    "terminal", true, "terminalState", bill(key, units).terminalState(), "actualUnits", units,
                    "externalBillingId", bill(key, units).externalBillingId())));
        });
    }

    private Map<String, Object> args(Wave71bJourney j, String model) throws Exception {
        return new HashMap<>(Map.of("projectId", j.project, "shotId", j.shot, "expectedVersion", version(j),
                "purpose", "TABLE_READ_VOICE_SAMPLE", "voice", model.equals(backup) ? "alloy" : "Kore",
                "audioModelId", model, "productionRunId", j.run, "runEpoch", 1, "requestId", UUID.randomUUID().toString()));
    }

    private void refused(Wave71bJourney j) throws Exception {
        int count = submissionKeys.size();
        var response = j.client.call("dialogue_tts_submit", args(j, backup));
        assertThat(response.path("ok").asBoolean()).isFalse();
        assertThat(charges.recent(Long.parseLong(j.project), null)).hasSize(orders.size() + (reject ? 1 : 0));
        assertThat(submissionKeys).hasSize(count);
    }

    private void completed(String key) {
        await().atMost(Duration.ofSeconds(25)).untilAsserted(() -> {
            var row = tasks.selectById(key);
            assertThat(row.getState()).as(row.getErrorMessage()).isEqualTo("COMPLETED");
            assertThat(row.getResultJson()).contains("media://");
            assertThat(charges.find(key).getStatus()).isEqualTo("SETTLED");
        });
    }

    private void speech(Wave71bJourney j) throws Exception {
        long project = Long.parseLong(j.project);
        budgets.updateBudgetConfig(project, 1000, null, null, null, true, 4);
        var sample = audio.create(new AudioTaskData.Create(Long.valueOf(backup), UUID.randomUUID().toString(),
                new AudioTaskData.Input("再见", List.of(), "alloy"), project, null, null), new CanvasActor(actorId, null));
        completed(sample.id());
        audit(sample.id(), "AUDIO", 5, 4);
        refused(j);
        for (int index = 0; index < 5; index++) {
            String key = j.call("dialogue_tts_submit", args(j, voiceModel)).required("jobId").asText();
            completed(key);
            audit(key, "AUDIO", 5, index == 0 ? 4 : 5);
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
        assertThat(budgets.getBudgetStatus(project).consumedUnits()).isEqualTo(35);
        assertThat(lookups.get()).isGreaterThanOrEqualTo(9);
    }

    private String base() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private void traffic() {
        var now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        var traffic = new ProviderTraffic();
        traffic.acquire(now, 2, 2, 3);
        assertThatThrownBy(() -> traffic.acquire(now, 2, 2, 3)).isInstanceOf(ProviderTraffic.Deferred.class);
        traffic.acquire(now, 1, 2, 3);
        assertThatThrownBy(() -> traffic.acquire(now, 1, 2, 100)).isInstanceOf(ProviderTraffic.Deferred.class);
        for (int i = 0; i < 3; i++) {
            traffic.outcome(now, new IOException());
        }
        assertThatThrownBy(() -> traffic.check(now.plusSeconds(29))).isInstanceOf(ProviderTraffic.Deferred.class);
        traffic.acquire(now.plusSeconds(60), 1, 2, 3);
        assertThatThrownBy(() -> traffic.check(now.plusSeconds(61))).isInstanceOf(ProviderTraffic.Deferred.class);
        traffic.outcome(now.plusSeconds(62), null);
        traffic.check(now.plusSeconds(63));
        String date = DateTimeFormatter.RFC_1123_DATE_TIME.format(now.plusSeconds(47).atZone(ZoneOffset.UTC));
        assertThat(ProviderTraffic.retrySeconds(GenerationProviderFailure.http(503, "", date), now)).isEqualTo(47);
    }

    private void callback(String key) throws Exception {
        var row = charges.find(key);
        String provider = row.getProviderCode();
        String secret = UUID.randomUUID().toString().replace("-", "");
        String shortSecret = secret.substring(1);
        var config = SystemConfig.builder().configKey("provider_callback_" + provider + "_secret")
                .configValue(cipher.write(shortSecret)).build();
        settings.insert(config);
        String raw = mapper.writeValueAsString(new ProviderCallbacks.Notice("settle-01", key, bill(key, 14)));
        long timestamp = Instant.now().getEpochSecond();
        // 即使签名匹配，弱密钥与损坏密文也只能返回相同的拒绝结果。
        var weak = notify(provider, timestamp, raw, shortSecret);
        assertThat(weak.statusCode()).isEqualTo(403);
        config.setConfigValue("enc:v1:" + UUID.randomUUID());
        settings.updateById(config);
        var damaged = notify(provider, timestamp, raw, secret);
        assertThat(damaged.statusCode()).isEqualTo(403);
        assertThat(mapper.readTree(damaged.body()).path("msg")).isEqualTo(mapper.readTree(weak.body()).path("msg"));
        config.setConfigValue(cipher.write(secret));
        settings.updateById(config);
        assertThat(notify(provider, timestamp, "{", secret).statusCode()).isEqualTo(400);
        assertThat(notify(provider, timestamp, raw + "{}", secret).statusCode()).isEqualTo(400);
        assertThat(notify(provider, timestamp, raw, UUID.randomUUID().toString()).statusCode()).isEqualTo(403);
        assertThat(notify(provider, timestamp - 301, raw, secret).statusCode()).isEqualTo(403);
        assertThat(charges.find(key).getStatus()).isEqualTo("ACCEPTED");
        var accepted = notify(provider, timestamp, raw, secret);
        assertThat(accepted.statusCode()).isEqualTo(200);
        assertThat(mapper.readTree(accepted.body()).required("data").booleanValue()).isTrue();
        var duplicate = notify(provider, timestamp, raw, secret);
        assertThat(duplicate.statusCode()).isEqualTo(200);
        assertThat(mapper.readTree(duplicate.body()).required("data").isBoolean()).isTrue();
        assertThat(mapper.readTree(duplicate.body()).required("data").booleanValue()).isFalse();
        assertThat(pricing.find(provider, row.getModality(), row.getSpecKey()).getSampleCount()).isOne();
    }

    private HttpResponse<String> notify(String provider, long timestamp, String raw, String secret) throws Exception {
        String signature = WebhookUrlValidator.signHmacSha256(secret, provider + "." + timestamp + "." + raw);
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/generation/callbacks/" + provider))
                .header("Content-Type", "application/json").header("X-Fusion-Timestamp", Long.toString(timestamp))
                .header("X-Fusion-Signature", signature).POST(HttpRequest.BodyPublishers.ofString(raw)).build();
        try (var http = HttpClient.newHttpClient()) {
            return http.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }

    private void rename(Long id, String replacement) {
        configs.updateApiConfig(id, "更新名称", null, null, null, null, null, null, null,
                null, null, null, null, null, replacement, null, null, null, null, null, false, false, false);
    }

    private void operations() throws Exception {
        String plain = UUID.randomUUID().toString();
        String damaged = "enc:v1:" + UUID.randomUUID();
        var api = ApiConfig.builder().name("历史").platform("openai_compatible").apiUrl(base()).apiKey(plain).build();
        apis.insert(api);
        rename(api.getId(), null);
        assertThat(apis.selectById(api.getId()).getApiKey().startsWith("enc:v1:")).isTrue();
        apis.update(null, Wrappers.<ApiConfig>lambdaUpdate().eq(ApiConfig::getId, api.getId())
                .set(ApiConfig::getApiKey, damaged));
        rename(api.getId(), plain);
        assertThat(configs.getById(api.getId()).getApiKey().equals(plain)).isTrue();
        apis.update(null, Wrappers.<ApiConfig>lambdaUpdate().eq(ApiConfig::getId, api.getId())
                .set(ApiConfig::getApiKey, plain).set(ApiConfig::getAppSecret, damaged));
        String migration = "/api/system/security/credentials/migrate";
        for (int step = 0; step < 3; step++) {
            var result = restPost(administrator, migration, step == 0 ? Map.of() : Map.of("dryRun", false));
            assertThat(result.toString().contains(plain) || result.toString().contains("enc:")).isFalse();
            var count = result.at("/data/afv_api_config");
            assertThat(count.path("damaged").asInt()).isOne();
            assertThat(count.path("changed").asInt()).isEqualTo(step == 1 ? 1 : 0);
            assertThat(apis.selectById(api.getId()).getApiKey().startsWith("enc:v1:")).isEqualTo(step != 0);
        }
        // 历史明文可装入列但加密后超长，显式清空不能先走保留旧值的分支。
        apis.update(null, Wrappers.<ApiConfig>lambdaUpdate().eq(ApiConfig::getId, api.getId())
                .set(ApiConfig::getApiKey, plain.repeat(14)).set(ApiConfig::getAppSecret, plain.repeat(1600)));
        configs.updateApiConfig(api.getId(), null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, true, true, false);
        var cleared = apis.selectById(api.getId());
        assertThat(cleared.getApiKey() == null && cleared.getAppSecret() == null).isTrue();
        assertThatThrownBy(() -> new OutboundPolicy("").resolve("http://10.2.3.4")).isInstanceOf(OutboundPolicy.Denied.class);
        var policy = OutboundPolicy.configured("", "10.2.3.4,169.254.169.254");
        assertThat(policy.resolve("http://10.2.3.4").port()).isEqualTo(80);
        assertThatThrownBy(() -> policy.resolve("http://169.254.169.254")).isInstanceOf(OutboundPolicy.Denied.class);
        server.createContext("/system_stats", exchange -> send(exchange, "application/json",
                mapper.writeValueAsBytes(Map.of("system", Map.of("comfyui_version", "0.30.0")))));
        server.createContext("/features", exchange -> send(exchange, "application/json", mapper.writeValueAsBytes(Map.of())));
        var comfy = ApiConfig.builder().platform("comfyui").name("探测").apiUrl(base()).build();
        apis.insert(comfy);
        var response = rawRequest(administrator, "GET", "/api/system/security/comfyui/" + comfy.getId() + "/probe", Map.of());
        assertThat(mapper.readTree(response.body()).at("/data/supported").asBoolean()).isTrue();
        for (int type : List.of(2, 3)) {
            var timing = ComfyUiTiming.of(AiModel.builder().modelType(type).config("""
                    {"comfyuiPollIntervalMillis":6100,"comfyuiTimeoutMillis":8400}
                    """).build());
            assertThat(timing.seconds()).isEqualTo(7);
            var start = LocalDateTime.now();
            assertThat(timing.remaining(start, start.plusSeconds(9))).isNegative();
        }
    }
}

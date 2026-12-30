package com.stonewu.fusion.integration;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.common.security.ssrf.OutboundPolicy;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.entity.system.SystemConfig;
import com.stonewu.fusion.service.mcp.McpProjectCredentials;
import com.stonewu.fusion.service.ai.comfyui.ComfyUiTiming;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.generation.transport.GenerationProviderFailure;
import com.stonewu.fusion.service.supervision.kernel.*;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService.*;
import com.stonewu.fusion.service.supervision.phase2b.WebhookUrlValidator;
import com.stonewu.fusion.service.supervision.phase5a.ProviderTraffic;
import org.junit.jupiter.api.Test;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.time.format.DateTimeFormatter;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

/** 本地回环执行真实派发、对象存储及账务事务，不向外部供应商发单。 */
class SupervisionWave72cCommercialResilienceIT extends Wave72cCommercialSupport {
    @Test
    void commercialLoop() throws Exception {
        flyway.validate();
        assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("1.1.4.4.31");
        operations();
        traffic();
        speechRoutes();
        try (var client = new Wave71bClient.Jdk(port, credential)) {
            var j = new Wave71bJourney(client);
            j.prepare(frame, wave);
            speech(j, 5);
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
        assertThat(charges.find(key).getStatus()).isEqualTo("ACCRUED_PENDING_RECONCILE");
        assertThat(charges.find(key).getActualUnits()).isNull();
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

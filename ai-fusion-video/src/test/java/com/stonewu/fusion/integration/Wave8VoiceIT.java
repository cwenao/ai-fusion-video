package com.stonewu.fusion.integration;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.entity.generation.AudioTask;
import com.stonewu.fusion.entity.supervision.TtsFailoverAudition;
import com.stonewu.fusion.mapper.generation.AudioTaskMapper;
import com.stonewu.fusion.mapper.supervision.TtsFailoverAuditionMapper;
import com.stonewu.fusion.service.generation.audio.AudioTaskData;
import com.stonewu.fusion.service.generation.audio.AudioTaskService;
import com.stonewu.fusion.service.generation.audio.DialogueAuditions;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;

class Wave8VoiceIT extends SupervisionWave72Support {
    @Autowired AudioTaskService audio;
    @Autowired AudioTaskMapper tasks;
    @Autowired ChargeLedgerService ledger;
    @Autowired DialogueAuditions auditions;
    @Autowired TtsFailoverAuditionMapper approvals;

    @Test
    void nativeMp3BothEncodingsAndOneApprovalForWholeSeason() throws Exception {
        var shot = shot(f, 1, video(3));
        var mp3 = Files.createTempFile(tempDir, "voice-", ".mp3");
        mediaHelper.runFfmpeg(List.of("-f", "lavfi", "-i", "sine=frequency=390:duration=1",
                "-c:a", "libmp3lame", mp3.toString()), 30);
        byte[] bytes = Files.readAllBytes(mp3);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        var downloads = new AtomicInteger();
        server.createContext("/clip", exchange -> {
            try (exchange) {
                if (exchange.getRequestHeaders().containsKey("Authorization")) {
                    exchange.sendResponseHeaders(403, -1);
                    return;
                }
                downloads.incrementAndGet();
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.createContext("/v1/t2a_v2", exchange -> {
            try (exchange) {
                var request = mapper.readTree(exchange.getRequestBody());
                requestsSeen.add(request);
                String clip = "url".equals(request.path("output_format").asText()) ? base + "/clip"
                        : HexFormat.of().formatHex(bytes);
                int code = "拒绝".equals(request.path("text").asText()) ? 1001 : 0;
                exchange.getResponseHeaders().set("x-request-id", UUID.randomUUID().toString());
                byte[] result = mapper.writeValueAsBytes(Map.of("base_resp", Map.of("status_code", code),
                        "trace_id", "", "data", Map.of("status", 2, "audio", clip),
                        "extra_info", Map.of("usage_characters", 2, "audio_length", 1000)));
                exchange.sendResponseHeaders(200, result.length);
                exchange.getResponseBody().write(result);
            }
        });
        server.start();
        var api = ApiConfig.builder().platform("openai_compatible").name("隔离配音")
                .apiUrl(base).autoAppendV1Path(false).apiKey(cipher.write(UUID.randomUUID().toString())).build();
        apis.insert(api);
        var primary = sample(api.getId(), "speech-02-hd", "url", "您好");
        var sample = sample(api.getId(), "speech-02-turbo", "hex", "您好");
        assertThat(downloads.get()).isOne();
        assertThat(requestsSeen).hasSize(2);
        for (var request : requestsSeen) {
            assertThat(request.at("/voice_setting/voice_id").asText()).isEqualTo("narrator");
            assertThat(request.at("/voice_setting/speed").asDouble()).isEqualTo(1.2);
            assertThat(request.at("/voice_setting/emotion").asText()).isEqualTo("happy");
        }
        var input = mapper.readValue(primary.getInputJson(), AudioTaskData.Input.class);
        assertThatThrownBy(() -> auditions.bindRetry(sample, primary, input)).isInstanceOf(SupervisionException.class)
                .extracting("errorCode").isEqualTo("VOICE_CAST_EQUIVALENT_UNAPPROVED");
        restPost(jwt(owner), "/api/projects/" + f.project() + "/supervision/phase2b/tts/auditions",
                Map.of("shotId", shot.getId(), "auditionTaskId", sample.getId(), "expiresAt", LocalDateTime.now().plusDays(1)));
        for (int i = 1; i <= 250; i++) {
            sample.setShotId((long) i);
            auditions.bindRetry(sample, primary, input);
            var mapped = mapper.readValue(sample.getInputJson(), AudioTaskData.Input.class);
            assertThat(mapped.voice()).isEqualTo("narrator");
            assertThat(mapped.speechRate()).isEqualByComparingTo("1.2");
            assertThat(mapped.emotion()).isEqualTo("happy");
        }
        assertThat(approvals.selectList(Wrappers.<TtsFailoverAudition>lambdaQuery()
                .eq(TtsFailoverAudition::getProjectId, f.project()))).singleElement().satisfies(row -> {
                    assertThat(row.getAuthorizedBy()).isEqualTo(owner.getId());
                    assertThat(row.getAuthorizedAt()).isNotNull();
                    assertThat(row.getAuditionMediaDigest()).isNotBlank();
                });
        var model = mapper.readValue(sample.getModelSnapshotJson(), AiModel.class);
        for (var config : List.of(Map.of("language", "en-US"), Map.of("modelVersion", "revision-2"))) {
            model.setConfig(mapper.writeValueAsString(config));
            sample.setModelSnapshotJson(mapper.writeValueAsString(model));
            assertThatThrownBy(() -> auditions.bindRetry(sample, primary, input)).isInstanceOf(SupervisionException.class)
                    .extracting("errorCode").isEqualTo("VOICE_CAST_EQUIVALENT_UNAPPROVED");
        }
        var failed = sample(api.getId(), "speech-02-hd", "hex", "拒绝");
        var order = ledger.find(failed.getId());
        assertThat(order.getStatus()).isEqualTo(ChargeLedgerService.UNKNOWN);
        assertThat(order.getProviderRequestId()).isNotBlank();
        assertThat(order.getRawUsageJson()).contains("1001");
    }

    private AudioTask sample(long api, String code, String format, String text) throws Exception {
        var model = AiModel.builder().apiConfigId(api).name(code).code(code).modelType(4).status(1)
                .config(mapper.writeValueAsString(Map.of("outputFormat", format, "language", "zh-CN"))).build();
        if ("拒绝".equals(text)) {
            model = models.selectOne(Wrappers.<AiModel>lambdaQuery().eq(AiModel::getApiConfigId, api)
                    .eq(AiModel::getCode, code));
        } else {
            models.insert(model);
        }
        var input = new AudioTaskData.Input(text, List.of(), "narrator", new BigDecimal("1.2"), "happy", null, null);
        var job = audio.create(new AudioTaskData.Create(model.getId(), UUID.randomUUID().toString(), input,
                f.project(), null, null), actor);
        boolean failed = "拒绝".equals(text);
        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            var task = tasks.selectById(job.id());
            assertThat(task.getState()).as(task.getErrorMessage()).isEqualTo(failed ? "FAILED" : "COMPLETED");
            if (!failed) {
                assertThat(task.getResultJson()).contains("media://");
                assertThat(ledger.find(job.id()).getStatus()).isEqualTo(ChargeLedgerService.ACCRUED);
                assertThat(ledger.find(job.id()).getRawUsageJson()).contains("usage_characters");
            }
        });
        return tasks.selectById(job.id());
    }
}

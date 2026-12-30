package com.stonewu.fusion.integration;

import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.entity.generation.AudioTask;
import com.stonewu.fusion.service.media.MediaReference;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.storyboard.*;
import com.stonewu.fusion.entity.supervision.*;
import com.stonewu.fusion.mapper.supervision.*;
import com.stonewu.fusion.service.supervision.*;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService.*;
import com.stonewu.fusion.service.supervision.phase2b.ProductionRunRuntimeService;
import com.stonewu.fusion.service.supervision.phase2b.ProductionRunRuntimeService.*;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.*;

class Wave8AuditIT extends Wave8AudioSupport {
    @Test
    void localProviderReceiptAndStorageAreVisibleWithoutRawResponseOrSignature() throws Exception {
        var file = Files.createTempFile(tempDir, "audit-", ".mp3");
        mediaHelper.runFfmpeg(List.of("-f", "lavfi", "-i", "sine=frequency=390:duration=1",
                "-c:a", "libmp3lame", file.toString()), 30);
        var bytes = HexFormat.of().formatHex(Files.readAllBytes(file));
        var trace = UUID.randomUUID().toString();
        var sentinel = UUID.randomUUID().toString();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/t2a_v2", exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                exchange.getResponseHeaders().set("x-request-id", trace);
                var result = mapper.writeValueAsBytes(Map.of("base_resp", Map.of("status_code", 0),
                        "trace_id", trace, "data", Map.of("status", 2, "audio", bytes),
                        "extra_info", Map.of("usage_characters", 2, "audio_length", 1000,
                                "privateUrl", "https://invalid.example/object?expires=3600&proof=" + sentinel)));
                exchange.sendResponseHeaders(200, result.length);
                exchange.getResponseBody().write(result);
            }
        });
        server.start();
        var api = ApiConfig.builder().platform("openai_compatible").name("隔离实账")
                .apiUrl("http://127.0.0.1:" + server.getAddress().getPort()).autoAppendV1Path(false)
                .apiKey(cipher.write(sentinel)).build();
        apis.insert(api);
        var job = sample(api.getId(), "speech-02-hd", "hex", "您好");
        var receipt = ledger.find(job.getId());
        var mediaId = MediaReference.id(mapper.readTree(job.getResultJson()).at("/audio/0").asText());
        var actorKey = mcpCredentials.authenticate("Bearer " + token).credentialId();
        tasks.update(null, Wrappers.<AudioTask>lambdaUpdate().eq(AudioTask::getId, job.getId())
                .set(AudioTask::getMcpCredentialId, actorKey));
        var generation = call("generation_get", Map.of("jobId", job.getId()));
        var media = call("media_get", Map.of("mediaResourceId", mediaId));
        var resource = callMcpRpc(token, "resources/read", Map.of("uri",
                "fusion://projects/" + f.project() + "/budget-schedule/ledger"));
        var ledgerView = mapper.readTree(resource.at("/contents/0/text").asText());
        for (var row : List.of(generation.path("data"), media.path("data"), ledgerView.at("/items/0"))) {
            assertThat(row.path("providerRequestId").asText()).as(row.toString()).isEqualTo(trace);
            assertThat(row.path("billingEvidenceHash").asText()).hasSize(64).isEqualTo(receipt.getBillingEvidenceHash());
            assertThat(row.path("settlementState").asText()).isEqualTo("ACCRUED_PENDING_RECONCILE");
            assertThat(row.path("storageCode").asText()).isEqualTo("s3");
        }
        assertThat(List.of(generation, media, resource).toString())
                .doesNotContain(sentinel, "invalid.example", "privateUrl", "enc:v1:", "rawUsage");
    }
}

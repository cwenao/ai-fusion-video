package com.stonewu.fusion.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** 只依赖协议，记录请求、响应的完整 JSON 线长，包含媒体块。 */
abstract class Wave71bClient implements AutoCloseable {
    final ObjectMapper codec = new ObjectMapper();
    final String base;
    final String credential;
    int calls;
    long chars;
    long bytes;
    long tokens35;
    long tokens40;

    Wave71bClient(int port, String credential) {
        this.base = "http://127.0.0.1:" + port + "/api/mcp";
        this.credential = credential;
    }

    abstract JsonNode rpc(String profile, String method, Map<String, ?> params) throws Exception;

    void measure(String wire) {
        int length = wire.codePointCount(0, wire.length());
        chars += length;
        bytes += wire.getBytes(StandardCharsets.UTF_8).length;
        tokens35 += (long) Math.ceil(length / 3.5);
        tokens40 += Math.ceilDiv(length, 4);
    }

    void initialize() throws Exception {
        var start = rpc("", "initialize", Map.of("protocolVersion", "2025-06-18", "capabilities", Map.of(),
                "clientInfo", Map.of("name", getClass().getSimpleName(), "version", "1")));
        assertThat(start.required("protocolVersion").asText()).isEqualTo("2025-06-18");
        assertThat(rpc("BOOTSTRAP", "tools/list", Map.of()).required("tools").findValuesAsText("name"))
                .contains("fusion_work_submit", "fusion_work_subscribe");
        assertThat(rpc("MEDIA", "tools/list", Map.of()).required("tools").findValuesAsText("name"))
                .contains("fusion_media_transfer", "fusion_media_get");
    }

    JsonNode call(String name, Map<String, ?> args) throws Exception {
        return rpc("", "tools/call", Map.of("name", "fusion_" + name, "arguments", args)).required("structuredContent");
    }

    JsonNode read(String path) throws Exception {
        var read = rpc("", "resources/read", Map.of("uri", "fusion://projects/" + path));
        return codec.readTree(read.at("/contents/0/text").asText());
    }

    static final class Jdk extends Wave71bClient {
        private final HttpClient client = HttpClient.newHttpClient();

        Jdk(int port, String credential) {
            super(port, credential);
        }

        @Override
        JsonNode rpc(String profile, String method, Map<String, ?> params) throws Exception {
            String body = codec.writeValueAsString(Map.of("jsonrpc", "2.0", "id", ++calls, "method", method, "params", params));
            measure(body);
            var request = HttpRequest.newBuilder(URI.create(base)).header("Authorization", "Bearer " + credential)
                    .header("X-Fusion-Profile", profile).header("X-Fusion-Envelope", "compact")
                    .header("Content-Type", "application/json").header("Accept", "application/json, text/event-stream")
                    .header("MCP-Protocol-Version", "2025-06-18").timeout(Duration.ofSeconds(40))
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            measure(response.body());
            var envelope = codec.readTree(response.body());
            assertThat(envelope.path("id").asInt()).isEqualTo(calls);
            return envelope.required("result");
        }

        @Override
        public void close() {
            client.close();
        }
    }

    static final class Ok extends Wave71bClient {
        private final OkHttpClient client = new OkHttpClient.Builder().readTimeout(40, TimeUnit.SECONDS)
                .retryOnConnectionFailure(false).build();

        Ok(int port, String credential) {
            super(port, credential);
        }

        @Override
        JsonNode rpc(String profile, String method, Map<String, ?> params) throws IOException {
            var wire = codec.createObjectNode().put("jsonrpc", "2.0").put("method", method).put("id", "r" + ++calls);
            wire.set("params", codec.valueToTree(params));
            measure(wire.toString());
            var request = new Request.Builder().url(base + "?profile=" + profile)
                    .header("Authorization", "Bearer " + credential).header("Accept", "application/json, text/event-stream")
                    .header("MCP-Protocol-Version", "2025-06-18").header("X-Fusion-Envelope", "compact")
                    .post(RequestBody.create(wire.toString(), MediaType.parse("application/json"))).build();
            try (var response = client.newCall(request).execute()) {
                assertThat(response.code()).isEqualTo(200);
                String raw = response.body().string();
                measure(raw);
                var result = codec.readTree(raw);
                assertThat(result.required("id").asText()).isEqualTo("r" + calls);
                return result.required("result");
            }
        }

        @Override
        public void close() {
            client.connectionPool().evictAll();
            client.dispatcher().executorService().shutdown();
        }
    }
}

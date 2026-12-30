package com.stonewu.fusion.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.springframework.test.context.DynamicPropertyRegistry;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 原有尾帧接力与事件集成用例走完整 HTTP 多模态协议，禁止本地打分代替远程检查。 */
final class MeasuredVisionFixture {
    private final HttpServer server;

    MeasuredVisionFixture(DynamicPropertyRegistry properties, String transcript) throws IOException {
        var json = new ObjectMapper();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat/completions", exchange -> {
            try (exchange) {
                var parts = json.readTree(exchange.getRequestBody()).at("/messages/1/content");
                if (parts.findValues("input_audio").isEmpty() || parts.findValues("image_url").isEmpty()) {
                    exchange.sendResponseHeaders(400, -1);
                    return;
                }
                var result = json.createObjectNode();
                for (String field : List.of("characterConsistency", "sceneLightingContinuity", "framingCameraAdherence",
                        "actionBeatCompletion", "motionAnatomyIntegrity", "overallScore")) {
                    result.put(field, 94);
                }
                result.putArray("defectFrames");
                result.put("transcript", transcript);
                var checks = result.putObject("checks");
                for (String field : List.of("transcription", "timbre", "lipsync", "subtitle", "dynamics")) {
                    checks.put(field, "PASS");
                }
                result.set("strata", json.valueToTree(BlindLabelFixture.STRATA));
                byte[] body = json.writeValueAsBytes(Map.of("choices", List.of(Map.of("message",
                        Map.of("content", result.toString())))));
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        var key = UUID.randomUUID().toString();
        properties.add("app.supervision.vlm.api-key", () -> key);
        properties.add("app.supervision.vlm.endpoint",
                () -> "http://127.0.0.1:" + server.getAddress().getPort() + "/chat/completions");
        properties.add("afv.security.outbound.allowlist", () -> "127.0.0.1");
    }

    void stop() {
        server.stop(0);
    }
}

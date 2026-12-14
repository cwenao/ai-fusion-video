package com.stonewu.fusion.service.ai.codex;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Map;
import java.util.regex.Pattern;

/** 仅通过本次登录专用的标准输入输出与 Codex App Server 通信。 */
final class CodexLoginProtocol {
    private static final int MAX_FRAME_BYTES = 64 * 1024;
    private static final String DEVICE_URL = "https://auth.openai.com/codex/device";
    private static final Pattern USER_CODE = Pattern.compile("[A-Z0-9]{3,8}-[A-Z0-9]{3,8}");
    private static final Pattern LOGIN_ID = Pattern.compile("[a-zA-Z0-9-]{1,64}");

    private final ObjectMapper json;
    private final BufferedInputStream input;
    private final OutputStream output;

    CodexLoginProtocol(Process process, ObjectMapper json) {
        this.json = json;
        input = new BufferedInputStream(process.getInputStream());
        output = process.getOutputStream();
    }

    CodexLoginService.DeviceCode start() throws IOException {
        send(Map.of("id", 1, "method", "initialize", "params", Map.of(
                "clientInfo", Map.of("name", "fusion_video", "title", "Fusion", "version", "1.0.0"))));
        result(1);
        send(Map.of("method", "initialized"));
        send(Map.of("id", 2, "method", "account/login/start", "params", Map.of("type", "chatgptDeviceCode")));
        JsonNode response = result(2);
        String id = response.path("loginId").textValue();
        String code = response.path("userCode").textValue();
        if (!"chatgptDeviceCode".equals(response.path("type").textValue())
                || !DEVICE_URL.equals(response.path("verificationUrl").textValue())
                || id == null || !LOGIN_ID.matcher(id).matches()
                || code == null || !USER_CODE.matcher(code).matches()) {
            throw new IOException("Invalid Codex device authorization response");
        }
        return new CodexLoginService.DeviceCode(id, DEVICE_URL, code);
    }

    void cancel(String loginId) throws IOException {
        send(Map.of("id", 3, "method", "account/login/cancel", "params", Map.of("loginId", loginId)));
    }

    boolean awaitCompletion(String loginId) throws IOException {
        while (true) {
            JsonNode message = read();
            JsonNode params = message.path("params");
            if ("account/login/completed".equals(message.path("method").textValue())
                    && loginId.equals(params.path("loginId").textValue())) {
                return params.path("success").isBoolean() && params.path("success").booleanValue();
            }
        }
    }

    private void send(Map<String, Object> message) throws IOException {
        output.write(json.writeValueAsBytes(message));
        output.write('\n');
        output.flush();
    }

    private JsonNode result(int id) throws IOException {
        while (true) {
            JsonNode message = read();
            if (message.has("id")) {
                if (!message.path("id").isInt() || message.get("id").intValue() != id
                        || message.has("error") || !message.path("result").isObject()) {
                    throw new IOException("Codex login request failed");
                }
                return message.get("result");
            }
        }
    }

    private JsonNode read() throws IOException {
        var frame = new ByteArrayOutputStream();
        while (frame.size() < MAX_FRAME_BYTES) {
            int b = input.read();
            if (b < 0) {
                throw new IOException("Codex login process ended");
            }
            if (b == '\n') {
                JsonNode message = json.readTree(frame.toByteArray());
                if (!message.isObject()) {
                    throw new IOException("Invalid Codex login message");
                }
                return message;
            }
            frame.write(b);
        }
        throw new IOException("Codex login message too large");
    }
}

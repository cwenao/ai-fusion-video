package com.stonewu.fusion.service.generation.audio;

import com.stonewu.fusion.service.ai.ProviderAuthorization;
import cn.hutool.json.JSONObject;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.service.ai.ProviderBaseUrl;
import com.stonewu.fusion.service.ai.google.GoogleAudioProtocol;
import com.stonewu.fusion.service.ai.proxy.AiProxySupport;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.generation.transport.GenerationHttpClients;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

record MiniMaxDialogueTtsProvider(CanvasJson json) implements DialogueTtsProvider {
    private static final int LIMIT = 32 * 1024 * 1024;

    @Override
    public Supplier<AudioTaskData.Received> prepare(ApiConfig api, AiModel model, AudioTaskData.Input input,
                                                   List<String> sources, JSONObject config) {
        if (api.getApiKey() == null || api.getApiKey().isBlank()) {
            throw new BusinessException("请配置配音渠道密钥");
        }
        var base = ProviderBaseUrl.requireHttp(api);
        var url = base.newBuilder();
        if (!base.encodedPath().matches(".*/v1/?")) {
            url.addPathSegment("v1");
        }
        var voice = new JSONObject().set("voice_id", input.voice());
        if (input.speechRate() != null) {
            voice.set("speed", input.speechRate());
        }
        if (input.emotion() != null && !input.emotion().isBlank()) {
            voice.set("emotion", input.emotion());
        }
        var body = new JSONObject().set("model", model.getCode()).set("text", input.text())
                .set("stream", false).set("voice_setting", voice)
                .set("audio_setting", new JSONObject().set("format", "mp3"))
                .set("output_format", config.getStr("outputFormat", "hex"));
        var request = new Request.Builder().url(url.addPathSegment("t2a_v2").build())
                .header("Authorization", ProviderAuthorization.bearer(api))
                .post(RequestBody.create(body.toString(), MediaType.get("application/json"))).build();
        var client = AiProxySupport.applyToOkHttp(GenerationHttpClients.providerRequestBuilder(), api)
                .callTimeout(120, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS).build();
        return () -> submit(client, request, config);
    }

    private AudioTaskData.Received submit(OkHttpClient client, Request request, JSONObject config) {
        GenerationHttpClients.requireNoTransaction();
        try (var response = client.newCall(request).execute()) {
            var result = json.read(new String(read(response, LIMIT * 2 + 65536), StandardCharsets.UTF_8), JsonNode.class);
            String trace = result.path("trace_id").asText("");
            String requestId = trace.isBlank() ? response.header("x-request-id") : trace;
            int code = result.at("/base_resp/status_code").asInt(-1);
            if (code != 0) {
                throw new Rejected(code, requestId);
            }
            if (result.at("/data/status").asInt(2) != 2) {
                throw invalid();
            }
            String value = result.at("/data/audio").asText();
            byte[] audio;
            if (value.startsWith("https://") || value.startsWith("http://")) {
                var url = HttpUrl.get(value);
                var origin = request.url();
                boolean same = url.scheme().equals(origin.scheme()) && url.host().equals(origin.host())
                        && url.port() == origin.port();
                if (!same && !(url.isHttps() && url.port() == 443
                        && url.host().equals(config.getStr("audioDownloadHost")))) {
                    throw invalid();
                }
                try (var file = client.newCall(new Request.Builder().url(url).build()).execute()) {
                    audio = read(file, LIMIT);
                }
            } else {
                audio = HexFormat.of().parseHex(value);
            }
            if (audio.length < 4 || audio.length > LIMIT || !(audio[0] == 'I' && audio[1] == 'D' && audio[2] == '3'
                    || audio[0] == -1 && (audio[1] & 0xe0) == 0xe0)) {
                throw invalid();
            }
            var part = new GoogleAudioProtocol.Audio(Base64.getEncoder().encodeToString(audio), "audio/mpeg");
            return new AudioTaskData.Received("normalized", json.write(new GoogleAudioProtocol.Output("", List.of(part))),
                    requestId,
                    result.has("extra_info") ? result.get("extra_info").toString() : null);
        } catch (IOException | IllegalArgumentException failure) {
            throw invalid();
        }
    }

    private byte[] read(Response response, int limit) throws IOException {
        if (!response.isSuccessful() || response.body() == null) {
            throw invalid();
        }
        byte[] bytes = response.body().byteStream().readNBytes(limit + 1);
        if (bytes.length > limit) {
            throw invalid();
        }
        return bytes;
    }

    static final class Rejected extends BusinessException {
        final int status;
        final String trace;

        Rejected(int status, String trace) {
            super(502, "配音渠道拒绝请求，请核对声线和配置");
            this.status = status;
            this.trace = trace;
        }
    }

    private BusinessException invalid() {
        return new BusinessException(502, "未收到有效配音，请核对渠道账单");
    }
}

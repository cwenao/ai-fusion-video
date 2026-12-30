package com.stonewu.fusion.service.generation.audio;

import com.stonewu.fusion.service.ai.ProviderAuthorization;
import com.stonewu.fusion.service.ai.ProviderBaseUrl;
import cn.hutool.json.JSONObject;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.service.ai.google.GoogleAudioProtocol;
import java.util.List;
import java.util.function.Supplier;
import com.stonewu.fusion.service.ai.proxy.AiProxySupport;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.generation.transport.GenerationHttpClients;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import java.io.IOException;
import java.util.Base64;
import java.util.concurrent.TimeUnit;

record OpenAiCompatibleDialogueTtsProvider(CanvasJson json) implements DialogueTtsProvider {
    static HttpUrl speechUrl(ApiConfig api) {
        var base = ProviderBaseUrl.requireHttp(api);
        var url = base.newBuilder();
        if (!Boolean.FALSE.equals(api.getAutoAppendV1Path()) && !base.encodedPath().matches(".*/v1/?")) {
            url.addPathSegment("v1");
        }
        return url.addPathSegments("audio/speech").build();
    }

    @Override
    public Supplier<AudioTaskData.Received> prepare(ApiConfig api, AiModel model, AudioTaskData.Input input,
                                                    List<String> sources, JSONObject config) {
        if (api.getApiKey() == null || api.getApiKey().isBlank()) {
            throw new BusinessException("请配置配音渠道密钥");
        }
        var body = new JSONObject().set("model", model.getCode()).set("input", input.text())
                .set("voice", input.voice()).set("response_format", "wav");
        if (input.directorInstructions() != null && !input.directorInstructions().isEmpty()) {
            body.set("instructions", String.join("\n", input.directorInstructions()));
        }
        if (input.speechRate() != null) {
            body.set("speed", input.speechRate());
        }
        var request = new Request.Builder().url(speechUrl(api))
                .header("Authorization", ProviderAuthorization.bearer(api))
                .post(RequestBody.create(body.toString(), MediaType.get("application/json"))).build();
        var client = AiProxySupport.applyToOkHttp(GenerationHttpClients.providerRequestBuilder(), api)
                .callTimeout(90, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS).build();
        return () -> {
            GenerationHttpClients.requireNoTransaction();
            try (var response = client.newCall(request).execute()) {
                if (!response.isSuccessful() || response.body() == null) {
                    throw new BusinessException(502, "配音请求未成功，请核对渠道账单");
                }
                byte[] wav = response.body().byteStream().readNBytes(32 * 1024 * 1024 + 1);
                if (wav.length > 32 * 1024 * 1024 || wav.length < 44 || wav[0] != 'R' || wav[1] != 'I'
                        || wav[2] != 'F' || wav[3] != 'F' || wav[8] != 'W' || wav[9] != 'A'
                        || wav[10] != 'V' || wav[11] != 'E') {
                    throw new GoogleAudioProtocol.InvalidOutput("配音渠道未返回有效的 WAV 音频");
                }
                var audio = new GoogleAudioProtocol.Audio(Base64.getEncoder().encodeToString(wav), "audio/wav");
                return new AudioTaskData.Received("normalized", json.write(new GoogleAudioProtocol.Output("", List.of(audio))),
                        response.header("x-request-id"), null);
            } catch (IOException failure) {
                throw new BusinessException(502, "配音结果待确认，请核对渠道账单");
            }
        };
    }
}

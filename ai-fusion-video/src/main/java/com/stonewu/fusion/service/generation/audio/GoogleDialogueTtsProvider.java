package com.stonewu.fusion.service.generation.audio;

import cn.hutool.json.JSONObject;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.service.ai.google.GoogleAudioProtocol;
import java.util.List;
import java.util.function.Supplier;
import com.stonewu.fusion.service.ai.google.GoogleNativeApi;

record GoogleDialogueTtsProvider(GoogleNativeApi google) implements DialogueTtsProvider {
    @Override
    public Supplier<AudioTaskData.Received> prepare(ApiConfig api, AiModel model, AudioTaskData.Input input,
                                                    List<String> sources, JSONObject config) {
        var spec = GoogleAudioProtocol.request(model, input, sources, config, google.developerApi(api));
        String endpoint = "interactions".equals(spec.operation()) ? google.interactionsUrl(api)
                : google.modelUrl(api, model.getCode(), spec.operation());
        var request = google.post(api, endpoint, spec.body());
        return () -> {
            var response = google.execute(api, request);
            return new AudioTaskData.Received(spec.operation(), response.toString(),
                    response.getStr("responseId", response.getStr("id")), response.getStr("usageMetadata"));
        };
    }
}

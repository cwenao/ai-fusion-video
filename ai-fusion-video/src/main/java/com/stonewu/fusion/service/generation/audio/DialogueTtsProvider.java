package com.stonewu.fusion.service.generation.audio;

import cn.hutool.json.JSONObject;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.service.ai.google.GoogleAudioProtocol;
import java.util.List;
import java.util.function.Supplier;
import com.stonewu.fusion.service.ai.google.GoogleModelFamily;

public interface DialogueTtsProvider {
    static boolean minimax(ApiConfig api, AiModel model) {
        return ("minimax".equals(api.getPlatform()) || backup(api))
                && ("speech-02-turbo".equals(model.getCode()) || "speech-02-hd".equals(model.getCode()));
    }

    static boolean backup(ApiConfig api) {
        return backupPlatform(api.getPlatform());
    }

    static boolean backupPlatform(String platform) {
        return "openai_compatible".equals(platform) || "openai".equals(platform);
    }

    static void requireModel(ApiConfig api, AiModel model) {
        if (!Integer.valueOf(4).equals(model.getModelType())
                || !(minimax(api, model) || (backup(api) ? model.getCode().contains("tts")
                : GoogleModelFamily.googlePlatform(api.getPlatform())
                && Integer.valueOf(4).equals(GoogleModelFamily.type(model.getCode()))))) {
            throw new BusinessException("请选择受支持的音频生成模型");
        }
    }

    static void validate(ApiConfig api, AiModel model, AudioTaskData.Input input, JSONObject config) {
        if (backup(api) || minimax(api, model)) {
            if (input.sampleMediaId() != null) {
                throw new BusinessException(409, "此渠道不支持参考样音，请选择预设声线");
            }
            if (input.voice() == null || input.voice().isBlank()) {
                throw new BusinessException("请选择配音声线");
            }
        } else {
            GoogleAudioProtocol.requireVoiceReference(model, input, config);
        }
    }

    Supplier<AudioTaskData.Received> prepare(ApiConfig api, AiModel model, AudioTaskData.Input input,
                                             List<String> sources, JSONObject config);
}

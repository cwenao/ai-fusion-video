package com.stonewu.fusion.service.ai.codex;

import cn.hutool.crypto.digest.DigestUtil;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.entity.ai.ApiConfig;

public final class CodexLocalAgent {
    public static final String PROVIDER_ID = "codex_cli";
    public static final String MODEL_CODE = "codex";
    public static final String MODEL_NAME = "本地 Codex";
    public static final String SETUP_KEY = DigestUtil.sha256Hex("fusion:local-agent:codex");

    private CodexLocalAgent() {
    }

    public static void validateConfig(ApiConfig config) {
        if (!PROVIDER_ID.equals(config.getProviderId()) && !PROVIDER_ID.equals(config.getPlatform())
                && !SETUP_KEY.equals(config.getProviderSetupKey())) {
            return;
        }
        if (!SETUP_KEY.equals(config.getProviderSetupKey()) || !PROVIDER_ID.equals(config.getProviderId())
                || !PROVIDER_ID.equals(config.getPlatform()) || !PROVIDER_ID.equals(config.getTextProtocol())
                || config.getApiUrl() != null || config.getApiKey() != null
                || config.getAppId() != null || config.getAppSecret() != null
                || config.getImageProtocol() != null || config.getVideoProtocol() != null
                || config.getProxyType() != null || config.getModelId() != null
                || !Boolean.FALSE.equals(config.getAutoAppendV1Path())) {
            throw new BusinessException(400, "本地 Codex 通过「发现本地 Agent」添加，连接由后端管理");
        }
    }

    public static void validateModel(ApiConfig config, AiModel model, String protocol) {
        if (config == null || !PROVIDER_ID.equals(config.getProviderId())) {
            return;
        }
        if (!MODEL_CODE.equals(model.getCode()) || !PROVIDER_ID.equals(protocol)
                || !PROVIDER_ID.equals(model.getModelProtocol())
                || model.getCapabilityPresetCode() != null || model.getConfig() != null
                || !model.getMultimodalInputTypes().isEmpty()
                || Boolean.TRUE.equals(model.getSupportReasoning())) {
            throw new BusinessException(400, "本地 Codex 仅支持内置的文本模型配置");
        }
    }
}

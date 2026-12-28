package com.stonewu.fusion.service.ai;

import cn.hutool.core.util.StrUtil;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.service.ai.comfyui.client.ComfyUiNativeClient;
import com.stonewu.fusion.service.ai.sonilo.SoniloAudioClient;
import okhttp3.HttpUrl;

import java.util.Locale;
import java.util.Optional;

/** 默认地址在配置表中存为 NULL。Vertex 的区域名仅供原生协议使用，不是账单地址。 */
public final class ProviderBaseUrl {
    private ProviderBaseUrl() {
    }

    static String normalizedPlatform(String platform) {
        return platform == null ? "" : platform.strip().toLowerCase(Locale.ROOT);
    }

    public static String defaultValue(String platform) {
        return switch (normalizedPlatform(platform)) {
            case "openai_compatible", "openai" -> "https://api.openai.com";
            case "gemini" -> "https://generativelanguage.googleapis.com";
            case "newapi" -> "https://docs.newapi.ai";
            case "volcengine" -> "https://ark.cn-beijing.volces.com";
            case "vertex_ai" -> "us-central1";
            case "googleflowreverseapi" -> "http://localhost:8000";
            case "dashscope" -> "https://dashscope.aliyuncs.com";
            case "anthropic" -> "https://api.anthropic.com";
            case "ollama" -> "http://localhost:11434";
            case "comfyui" -> ComfyUiNativeClient.DEFAULT_BASE_URL;
            case SoniloAudioClient.PLATFORM -> SoniloAudioClient.DEFAULT_BASE_URL;
            default -> null;
        };
    }

    static String forStorage(String platform, String value) {
        if (StrUtil.isBlank(value)) {
            return null;
        }
        var trimmed = value.trim();
        var standard = defaultValue(platform);
        if (standard != null && trimmed.replaceAll("/+$", "").equalsIgnoreCase(standard.replaceAll("/+$", ""))) {
            return null;
        }
        return trimmed;
    }

    public static Optional<HttpUrl> http(ApiConfig api) {
        String value = StrUtil.isBlank(api.getApiUrl()) ? defaultValue(api.getPlatform()) : api.getApiUrl().trim();
        if (value == null || !value.regionMatches(true, 0, "https://", 0, 8)
                && !value.regionMatches(true, 0, "http://", 0, 7)) {
            return Optional.empty();
        }
        return Optional.ofNullable(HttpUrl.parse(value))
                .filter(url -> url.username().isEmpty() && url.password().isEmpty()
                        && url.query() == null && url.fragment() == null);
    }

    public static HttpUrl requireHttp(ApiConfig api) {
        return http(api).orElseThrow(() -> new BusinessException(400, "请检查供应商渠道地址"));
    }
}

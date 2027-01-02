package com.stonewu.fusion.service.system;

import java.util.function.BooleanSupplier;
import com.stonewu.fusion.service.ai.ProviderBaseUrl;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.service.ai.ApiConfigService;
import com.stonewu.fusion.service.ai.comfyui.ComfyUiWorkflowService;
import com.stonewu.fusion.service.ai.proxy.AiProxySupport;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.generation.transport.GenerationHttpClients;
import lombok.RequiredArgsConstructor;
import okhttp3.HttpUrl;
import okhttp3.Request;
import org.springframework.stereotype.Service;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
public class ComfyUiConnectivityProbe {
    private final InteractiveAdmin admin;
    private final ApiConfigService configs;
    private final CanvasJson json;

    public record Result(String version, boolean supported, int featureCount) {
    }

    public Result probe(long configId) {
        return probe(configId, () -> Files.exists(Path.of("/.dockerenv")) || Files.exists(Path.of("/run/.containerenv"))
                || System.getenv("KUBERNETES_SERVICE_HOST") != null);
    }

    Result probe(long configId, BooleanSupplier container) {
        GenerationHttpClients.requireNoTransaction();
        admin.require();
        var api = configs.getById(configId);
        if (api == null || !ComfyUiWorkflowService.PLATFORM.equals(api.getPlatform())) {
            throw new BusinessException(404, "请选择 ComfyUI 渠道");
        }
        try {
            var url = ProviderBaseUrl.requireHttp(api);
            if (url.port() == 8188 && Set.of("localhost", "127.0.0.1", "::1").contains(url.host())
                    && container.getAsBoolean()) {
                throw new BusinessException(409, "容器内 localhost 指向容器自身，请配置 host.docker.internal 并加入出站白名单");
            }
            api.getComfyUiPolicy().resolve(api.getApiUrl().trim());
            String version = get(api, url, "system_stats").path("system").path("comfyui_version").asText();
            var features = get(api, url, "features");
            if (!features.isObject() || !version.matches("[0-9]{1,6}[.][0-9]{1,6}[.][0-9]{1,6}")) {
                throw new IOException();
            }
            String[] parts = version.split("[.]");
            return new Result(version, Integer.parseInt(parts[0]) > 0 || Integer.parseInt(parts[1]) >= 30, features.size());
        } catch (IOException | IllegalArgumentException failure) {
            throw new BusinessException(502, "无法核验 ComfyUI，请检查地址、出站白名单及服务版本");
        }
    }

    private JsonNode get(ApiConfig api, HttpUrl base, String path) throws IOException {
        var url = base.newBuilder().addPathSegment(path).build();
        var client = AiProxySupport.applyToComfyUi(GenerationHttpClients.singleRequestBuilder(), api)
                .callTimeout(5, TimeUnit.SECONDS).build();
        var request = new Request.Builder().url(url);
        if (api.getApiKey() != null) {
            request.header("Authorization", "Bearer " + api.getApiKey());
        }
        try (var response = client.newCall(request.build()).execute()) {
            if (!response.isSuccessful()) {
                throw new IOException();
            }
            var body = response.peekBody(262145);
            if (body.contentLength() > 262144) {
                throw new IOException();
            }
            return json.read(body.string(), JsonNode.class);
        }
    }
}

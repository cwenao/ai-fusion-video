package com.stonewu.fusion.service.ai;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.common.PageResult;
import com.stonewu.fusion.common.security.crypto.CredentialCipher;
import com.stonewu.fusion.service.system.ConfigSecrets;
import com.stonewu.fusion.common.security.ssrf.OutboundPolicy;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.mapper.ai.AiModelMapper;
import com.stonewu.fusion.mapper.ai.ApiConfigMapper;
import com.stonewu.fusion.service.ai.codex.CodexLocalAgent;
import com.stonewu.fusion.service.ai.proxy.AiProxySupport;
import com.stonewu.fusion.service.ai.provider.VertexAiAuthentication;
import com.stonewu.fusion.service.ai.catalog.ProviderCatalogService;
import com.stonewu.fusion.service.ai.sonilo.SoniloAudioClient;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Locale;

@Service
@RequiredArgsConstructor
public class ApiConfigService {

    private final ApiConfigMapper apiConfigMapper;
    private final PlatformTransactionManager transactions;
    private final CredentialCipher cipher;
    private final OutboundPolicy outbound;
    private final ObjectProvider<ChatModelFactory> chatModelFactoryProvider;
    private final ProviderCatalogService providerCatalog;
    private final AiModelMapper aiModelMapper;

    @CacheEvict(value = "episodeBgmConfig", allEntries = true)
    @Transactional(propagation = Propagation.NEVER)
    public Long createApiConfig(ApiConfig apiConfig) {
        var stored = prepareForInsert(apiConfig);
        apiConfigMapper.insert(stored);
        apiConfig.setId(stored.getId());
        return stored.getId();
    }

    /** 在快速配置的短事务之前完成 DNS 校验与加密，连接指纹仍使用内部明文。 */
    public ApiConfig prepareForInsert(ApiConfig apiConfig) {
        apiConfig.setApiKey(ConfigSecrets.validate(apiConfig.getApiKey(), "API 密钥", 512));
        apiConfig.setAppSecret(ConfigSecrets.validate(apiConfig.getAppSecret(), "应用密钥", 65535));
        apiConfig.setProxyPassword(ConfigSecrets.validate(apiConfig.getProxyPassword(), "代理密码", 255));
        normalizeProviderBinding(apiConfig);
        applyPlatformDefaults(apiConfig);
        if (apiConfig.getAutoAppendV1Path() == null) {
            apiConfig.setAutoAppendV1Path(true);
        }
        apiConfig.setTextProtocol(normalizeProtocol(apiConfig.getTextProtocol()));
        apiConfig.setImageProtocol(normalizeProtocol(apiConfig.getImageProtocol()));
        apiConfig.setVideoProtocol(normalizeProtocol(apiConfig.getVideoProtocol()));
        validateConnection(apiConfig);
        apiConfig.setApiUrl(normalizeApiUrl(apiConfig.getPlatform(), apiConfig.getApiUrl()));
        normalizeProxyConfig(apiConfig);
        CodexLocalAgent.validateConfig(apiConfig);
        return apiConfig.toBuilder()
                .apiKey(cipher.write(apiConfig.getApiKey()))
                .appSecret(cipher.write(apiConfig.getAppSecret()))
                .proxyPassword(cipher.write(apiConfig.getProxyPassword())).build();
    }

    @CacheEvict(value = "episodeBgmConfig", allEntries = true)
    @Transactional(propagation = Propagation.NEVER)
    public void updateApiConfig(Long id, String name, String platform, String providerId,
                                String textProtocol, String imageProtocol, String videoProtocol,
                                String apiUrl,
                                Boolean autoAppendV1Path,
                                String proxyType, String proxyHost, Integer proxyPort,
                                String proxyUsername, String proxyPassword,
                                String apiKey, String appId, String appSecret,
                                Long modelId, Integer status, String remark,
                                boolean clearApiKey, boolean clearAppSecret, boolean clearProxyPassword) {
        apiKey = ConfigSecrets.validate(apiKey, "API 密钥", 512);
        appSecret = ConfigSecrets.validate(appSecret, "应用密钥", 65535);
        proxyPassword = ConfigSecrets.validate(proxyPassword, "代理密码", 255);
        if (clearApiKey && apiKey != null || clearAppSecret && appSecret != null
                || clearProxyPassword && proxyPassword != null) {
            throw new BusinessException(400, "清空凭据时不能同时填写新值");
        }
        ApiConfig original = apiConfigMapper.selectById(id);
        if (original == null) {
            throw new BusinessException(404, "API配置不存在");
        }
        // 显式替换的列无需解密旧值。其余列仍必须通过解密和渠道校验。
        ApiConfig config = decode(original.toBuilder()
                .apiKey(apiKey != null || clearApiKey ? null : original.getApiKey())
                .appSecret(appSecret != null || clearAppSecret ? null : original.getAppSecret())
                .proxyPassword(proxyPassword != null || clearProxyPassword ? null : original.getProxyPassword()).build());
        String effectivePlatform = platform != null ? platform : config.getPlatform();
        if (name != null) {
            config.setName(name);
        }
        if (platform != null) {
            config.setPlatform(platform);
        }
        if (providerId != null) {
            config.setProviderId(providerId);
        }
        if (textProtocol != null) {
            config.setTextProtocol(normalizeProtocol(textProtocol));
        }
        if (imageProtocol != null) {
            config.setImageProtocol(normalizeProtocol(imageProtocol));
        }
        if (videoProtocol != null) {
            config.setVideoProtocol(normalizeProtocol(videoProtocol));
        }
        if (apiUrl != null) {
            config.setApiUrl(apiUrl.trim());
        }
        if (autoAppendV1Path != null) {
            config.setAutoAppendV1Path(autoAppendV1Path);
        }
        if (proxyType != null) {
            config.setProxyType(proxyType);
        }
        if (proxyHost != null) {
            config.setProxyHost(proxyHost);
        }
        if (proxyPort != null) {
            config.setProxyPort(proxyPort);
        }
        if (proxyUsername != null) {
            config.setProxyUsername(proxyUsername);
        }
        if (proxyPassword != null || clearProxyPassword || StrUtil.isBlank(config.getProxyUsername())) {
            config.setProxyPassword(proxyPassword);
        }
        if (apiKey != null || clearApiKey) {
            config.setApiKey(apiKey);
        }
        if (appId != null) {
            config.setAppId(appId);
        }
        if (appSecret != null || clearAppSecret) {
            config.setAppSecret(appSecret);
        }
        if (modelId != null) {
            config.setModelId(modelId);
        }
        if (status != null) {
            config.setStatus(status);
        }
        if (remark != null) {
            config.setRemark(remark);
        }
        applyPlatformDefaults(config);
        normalizeProviderBinding(config);
        normalizeProxyConfig(config);
        boolean dropProxyPassword = clearProxyPassword || config.getProxyType() == null
                || config.getProxyUsername() == null;
        validateConnection(config);
        config.setApiUrl(normalizeApiUrl(effectivePlatform, config.getApiUrl()));
        CodexLocalAgent.validateConfig(config);
        // 只回填明文，锁内比对完整快照，避免覆盖并发更新。
        config.setApiKey(apiKey == null
                ? retained(original.getApiKey(), "API 密钥", 512) : cipher.write(config.getApiKey()));
        config.setAppSecret(appSecret == null
                ? retained(original.getAppSecret(), "应用密钥", 65535) : cipher.write(config.getAppSecret()));
        config.setProxyPassword(dropProxyPassword ? null : proxyPassword == null
                ? retained(original.getProxyPassword(), "代理密码", 255) : cipher.write(config.getProxyPassword()));
        new TransactionTemplate(transactions).executeWithoutResult(statusValue -> {
            if (!original.equals(apiConfigMapper.selectByIdForUpdate(id))) {
                throw new BusinessException(409, "API 配置已变化，请重新加载后保存");
            }
            for (var model : aiModelMapper.selectList(new LambdaQueryWrapper<AiModel>().eq(AiModel::getApiConfigId, id))) {
                providerCatalog.validateProtocol(config, model.getModelProtocol());
            }
            apiConfigMapper.update(config, new LambdaUpdateWrapper<ApiConfig>()
                    .eq(ApiConfig::getId, id)
                    .set(clearApiKey, ApiConfig::getApiKey, null)
                    .set(clearAppSecret, ApiConfig::getAppSecret, null)
                    .set(dropProxyPassword, ApiConfig::getProxyPassword, null));
        });
        evictModelCaches();
    }

    @CacheEvict(value = "episodeBgmConfig", allEntries = true)
    @Transactional
    public void deleteApiConfig(Long id) {
        apiConfigMapper.update(null, new LambdaUpdateWrapper<ApiConfig>()
                .eq(ApiConfig::getId, id)
                .eq(ApiConfig::getProviderSetupKey, CodexLocalAgent.SETUP_KEY)
                .set(ApiConfig::getProviderSetupKey, null));
        apiConfigMapper.deleteById(id);
        evictModelCaches();
    }

    private String retained(String value, String label, int capacity) {
        return value == null || value.startsWith("enc:") ? null : ConfigSecrets.retain(cipher, value, label, capacity);
    }

    public ApiConfig getById(Long id) {
        return decode(apiConfigMapper.selectById(id));
    }

    public ApiConfig decode(ApiConfig row) {
        if (row == null) {
            return null;
        }
        var result = row.toBuilder().outboundPolicy(outbound).apiKey(cipher.read(row.getApiKey()))
                .appSecret(cipher.read(row.getAppSecret()))
                .proxyPassword(cipher.read(row.getProxyPassword())).build();
        result.setCreateTime(row.getCreateTime());
        result.setUpdateTime(row.getUpdateTime());
        result.setDeleted(row.getDeleted());
        return result;
    }

    public void validateConnection(ApiConfig config) {
        config.setOutboundPolicy(outbound);
        String platform = normalizedPlatform(config.getPlatform());
        String url = StrUtil.trim(config.getApiUrl());
        if (StrUtil.isBlank(url)
                && ("comfyui".equals(platform) || "ollama".equals(platform) || "googleflowreverseapi".equals(platform))) {
            url = getPlatformDefaultApiUrl(platform);
        }
        if (StrUtil.isNotBlank(url)) {
            boolean region = ("vertex_ai".equals(platform) || VertexAiAuthentication.API_KEY_PLATFORM.equals(platform))
                    && url.matches("[a-z0-9-]+");
            if (!region) {
                if (url.contains("?")) {
                    throw new BusinessException(400, "API 地址不能包含查询参数");
                }
                outbound.resolve(url);
            }
        }
        if (AiProxySupport.isSupportedProxyType(config.getProxyType())) {
            Integer port = config.getProxyPort();
            if (StrUtil.isBlank(config.getProxyHost()) || port == null) {
                throw new BusinessException(400, "请填写代理地址和端口");
            }
            outbound.proxy(config.getProxyHost().trim(), port);
        }
    }

    public void validateModelType(ApiConfig config, Integer modelType) {
        if (modelType == null || modelType < 1 || modelType > 4) {
            throw new BusinessException(400, "请选择文字、图像、视频或音频生成类型");
        }
        if (config != null && config.getProviderId() != null
                && !providerCatalog.require(config.getProviderId()).supportedModelTypes().contains(modelType)) {
            throw new BusinessException(400, "当前提供商不支持所选模型类型");
        }
    }

    public void validateModelProtocol(ApiConfig config, String protocol) {
        providerCatalog.validateProtocol(config, protocol);
    }

    public PageResult<ApiConfig> getPage(String name, String platform, Integer status, int pageNo, int pageSize) {
        LambdaQueryWrapper<ApiConfig> wrapper = new LambdaQueryWrapper<>();
        wrapper.like(name != null, ApiConfig::getName, name)
                .eq(platform != null, ApiConfig::getPlatform, platform)
                .eq(status != null, ApiConfig::getStatus, status)
                .orderByDesc(ApiConfig::getId);
        return PageResult.of(apiConfigMapper.selectPage(new Page<>(pageNo, pageSize), wrapper)).map(this::decode);
    }

    public List<ApiConfig> getEnabledList() {
        return apiConfigMapper.selectList(new LambdaQueryWrapper<ApiConfig>().eq(ApiConfig::getStatus, 1)).stream().map(this::decode).toList();
    }

    /**
     * 按平台标识获取启用的 API 配置列表
     */
    public List<ApiConfig> getListByPlatform(String platform) {
        return apiConfigMapper.selectList(new LambdaQueryWrapper<ApiConfig>()
                .eq(ApiConfig::getStatus, 1)
                .eq(ApiConfig::getPlatform, platform)).stream().map(this::decode).toList();
    }

    /**
     * 按多个平台标识获取启用的 API 配置列表
     */
    public List<ApiConfig> getListByPlatforms(List<String> platforms) {
        return apiConfigMapper.selectList(new LambdaQueryWrapper<ApiConfig>()
                .eq(ApiConfig::getStatus, 1)
                .in(ApiConfig::getPlatform, platforms)).stream().map(this::decode).toList();
    }

    private String normalizeApiUrl(String platform, String apiUrl) {
        if (StrUtil.isBlank(apiUrl)) {
            return null;
        }
        String normalizedApiUrl = apiUrl.trim();
        String defaultApiUrl = getPlatformDefaultApiUrl(platform);
        if (StrUtil.isNotBlank(defaultApiUrl) && isSameApiUrl(normalizedApiUrl, defaultApiUrl)) {
            return null;
        }
        return normalizedApiUrl;
    }

    private String normalizeProtocol(String protocol) {
        if (StrUtil.isBlank(protocol)) {
            return null;
        }
        return protocol.trim().toLowerCase().replace(' ', '_').replace('-', '_');
    }

    private void normalizeProxyConfig(ApiConfig config) {
        String proxyType = AiProxySupport.normalizeProxyType(config.getProxyType());
        if (AiProxySupport.TYPE_NONE.equals(proxyType)) {
            config.setProxyType(null);
            config.setProxyHost(null);
            config.setProxyPort(null);
            config.setProxyUsername(null);
            config.setProxyPassword(null);
            return;
        }
        if (!AiProxySupport.isSupportedProxyType(proxyType)) {
            throw new BusinessException("不支持的代理类型: " + config.getProxyType());
        }
        if (StrUtil.isBlank(config.getProxyHost())) {
            throw new BusinessException("启用代理时代理主机不能为空");
        }
        Integer proxyPort = config.getProxyPort();
        if (proxyPort == null || proxyPort <= 0 || proxyPort > 65535) {
            throw new BusinessException("启用代理时代理端口必须在 1-65535 之间");
        }
        String proxyUsername = StrUtil.trim(config.getProxyUsername());
        if (StrUtil.isBlank(proxyUsername)) {
            if (StrUtil.isNotBlank(config.getProxyPassword())) {
                throw new BusinessException(400, "启用代理认证时代理用户名不能为空");
            }
            config.setProxyUsername(null);
            config.setProxyPassword(null);
        } else {
            config.setProxyUsername(proxyUsername);
        }
        config.setProxyType(proxyType);
        config.setProxyHost(config.getProxyHost().trim());
    }

    private boolean isSameApiUrl(String currentApiUrl, String defaultApiUrl) {
        return normalizeComparableApiUrl(currentApiUrl)
                .equalsIgnoreCase(normalizeComparableApiUrl(defaultApiUrl));
    }

    private String normalizeComparableApiUrl(String apiUrl) {
        if (StrUtil.isBlank(apiUrl)) {
            return "";
        }
        return apiUrl.trim().replaceAll("/+$", "");
    }

    private static String normalizedPlatform(String platform) {
        return platform == null ? "" : platform.strip().toLowerCase(Locale.ROOT);
    }

    private String getPlatformDefaultApiUrl(String platform) {
        return switch (normalizedPlatform(platform)) {
            case "openai_compatible", "openai" -> "https://api.openai.com";
            case "newapi" -> "https://docs.newapi.ai";
            case "volcengine" -> "https://ark.cn-beijing.volces.com";
            case "vertex_ai" -> "us-central1";
            case "googleflowreverseapi" -> "http://localhost:8000";
            case "dashscope" -> "https://dashscope.aliyuncs.com";
            case "anthropic" -> "https://api.anthropic.com";
            case "ollama" -> "http://localhost:11434";
            case "comfyui" -> "http://localhost:8188";
            case SoniloAudioClient.PLATFORM -> SoniloAudioClient.DEFAULT_BASE_URL;
            default -> null;
        };
    }

    private void applyPlatformDefaults(ApiConfig config) {
        if (config == null || StrUtil.isBlank(config.getPlatform())) {
            return;
        }
        if (VertexAiAuthentication.usesApiKey(config)) {
            config.setApiKey(VertexAiAuthentication.requireApiKey(config));
            config.setAutoAppendV1Path(false);
            return;
        }
        if (SoniloAudioClient.PLATFORM.equalsIgnoreCase(config.getPlatform())) {
            SoniloAudioClient.requireApiKey(config);
            // 音频生成接入：只有地址与密钥，不参与文本 / 图片 / 视频协议路由
            config.setTextProtocol(null);
            config.setImageProtocol(null);
            config.setVideoProtocol(null);
            config.setAutoAppendV1Path(false);
            return;
        }
        if (!"comfyui".equalsIgnoreCase(config.getPlatform())) {
            return;
        }
        config.setTextProtocol(null);
        if (StrUtil.isBlank(config.getImageProtocol())) {
            config.setImageProtocol("comfyui");
        }
        if (StrUtil.isBlank(config.getVideoProtocol())) {
            config.setVideoProtocol("comfyui");
        }
        if (!"comfyui".equalsIgnoreCase(config.getImageProtocol())
                || !"comfyui".equalsIgnoreCase(config.getVideoProtocol())) {
            throw new BusinessException(400, "ComfyUI 图片和视频默认协议必须为 comfyui");
        }
        config.setAutoAppendV1Path(false);
    }

    private void evictModelCaches() {
        ChatModelFactory chatModelFactory = chatModelFactoryProvider.getIfAvailable();
        if (chatModelFactory != null) {
            chatModelFactory.evictAll();
        }
    }

    private void normalizeProviderBinding(ApiConfig config) {
        config.setProviderId(StrUtil.isBlank(config.getProviderId()) ? null : config.getProviderId().trim());
        providerCatalog.validateBinding(config);
        providerCatalog.validateProtocol(config, config.getTextProtocol());
        providerCatalog.validateProtocol(config, config.getImageProtocol());
        providerCatalog.validateProtocol(config, config.getVideoProtocol());
    }
}

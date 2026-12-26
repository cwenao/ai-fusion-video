package com.stonewu.fusion.service.system;

import com.stonewu.fusion.service.supervision.DispatchGuard;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.common.security.crypto.CredentialCipher;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.stonewu.fusion.entity.system.SystemConfig;
import com.stonewu.fusion.mapper.system.SystemConfigMapper;
import com.stonewu.fusion.service.media.MediaReference;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.Caching;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;
import java.util.LinkedHashMap;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 系统配置服务
 */
@Service
public class SystemConfigService {

    public static final String SITE_BASE_URL_KEY = "site_base_url";
    public static final String RESOURCE_BASE_URL_KEY = "resource_base_url";
    public static final String LOCAL_AGENT_ENABLED_KEY = "local_agent_enabled";
    public static final String DEVICE_EVENT_PREFIX = "device-group:";
    private static final String PRESET_URL_PREFIX = "art_preset_url:";

    public record LocalAgentDisabled() {
    }

    private final SystemConfigMapper systemConfigMapper;
    private final PresetArtStyleResourceResolver presetArtStyleResourceResolver;
    private final Boolean codexDeployment;
    private final CredentialCipher cipher;
    private final TransactionOperations transactions;

    public SystemConfigService(SystemConfigMapper systemConfigMapper,
                               PresetArtStyleResourceResolver presetArtStyleResourceResolver,
                               @Value("${fusion.local-agent.codex.enabled:}") Boolean codexDeployment,
                               CredentialCipher cipher,
                               TransactionOperations transactions) {
        this.transactions = transactions;
        this.cipher = cipher;
        this.systemConfigMapper = systemConfigMapper;
        this.presetArtStyleResourceResolver = presetArtStyleResourceResolver;
        this.codexDeployment = codexDeployment;
    }

    /**
     * 获取配置值
     */
    @Cacheable(value = "systemConfig", key = "#key", unless = "#result == null",
            condition = "#key != '" + LOCAL_AGENT_ENABLED_KEY + "' && !#root.target.sensitiveKey(#key)")
    public String getValue(String key) {
        if (LOCAL_AGENT_ENABLED_KEY.equals(key)) {
            return Boolean.toString(isLocalAgentEnabled());
        }
        SystemConfig config = findByKey(key);
        if (config == null) {
            return null;
        }
        return sensitiveKey(config.getConfigKey()) ? cipher.read(config.getConfigValue()) : config.getConfigValue();
    }

    public boolean sensitiveKey(String key) {
        return ConfigSecrets.sensitive(key);
    }

    public record SecretState(String mask, boolean hasSecret) {
    }

    public Object adminValue(String key) {
        String value = getValue(key);
        if (sensitiveKey(key)) {
            String mask = ConfigSecrets.mask(value);
            return new SecretState(mask, mask != null);
        }
        return value;
    }

    // 不把部署限制和实时开关合成的结果写入跨进程、跨重启共享的缓存。
    public boolean isLocalAgentEnabled() {
        return !localAgentLocked() && localAgentEnabled(findByKey(LOCAL_AGENT_ENABLED_KEY));
    }

    private boolean localAgentLocked() {
        return Boolean.FALSE.equals(codexDeployment);
    }

    private boolean localAgentEnabled(SystemConfig stored) {
        if (stored == null) {
            return Boolean.TRUE.equals(codexDeployment);
        }
        return parseLocalAgentEnabled(stored.getConfigValue());
    }

    private boolean parseLocalAgentEnabled(String value) {
        return switch (value) {
            case "true" -> true;
            case "false" -> false;
            case null, default -> throw new BusinessException(400, "请为本地 Agent 发现选择开启或关闭");
        };
    }

    private SystemConfig findByKey(String key) {
        var row = systemConfigMapper.selectOne(new LambdaQueryWrapper<SystemConfig>().eq(SystemConfig::getConfigKey, key));
        // MySQL 排序规则允许大小写和重音等价，不能用别名绕过密钥判定。
        if (row != null && !row.getConfigKey().equals(key)) {
            throw new BusinessException(400, "请使用原始配置名称");
        }
        return row;
    }

    @Cacheable("artPresetUrls")
    public Map<String, String> getArtPresetUrls(List<String> presetKeys) {
        List<String> keys = presetKeys.stream().map(key -> PRESET_URL_PREFIX + key).toList();
        var rows = systemConfigMapper.selectList(new LambdaQueryWrapper<SystemConfig>()
                .select(SystemConfig::getConfigKey, SystemConfig::getConfigValue)
                .in(SystemConfig::getConfigKey, keys));
        Map<String, String> urls = new HashMap<>();
        for (SystemConfig row : rows) {
            urls.put(row.getConfigKey().substring(PRESET_URL_PREFIX.length()), row.getConfigValue());
        }
        return urls;
    }

    @Transactional(propagation = Propagation.NEVER)
    @CacheEvict(value = {"systemConfig", "artPresetUrls"}, allEntries = true)
    public void setValues(Map<String, String> configs) {
        saveSettings(configs, List.of());
    }

    /** 在短事务前完成校验和加密，所有设置仍须原子落库。 */
    @Transactional(propagation = Propagation.NEVER)
    @CacheEvict(value = {"systemConfig", "artPresetUrls"}, allEntries = true)
    public void saveSettings(Map<String, String> configs, List<String> clearSecrets) {
        Map<String, String> prepared = new LinkedHashMap<>();
        configs.forEach((key, value) -> prepare(prepared, key, value));
        for (String key : clearSecrets) {
            if (!sensitiveKey(key) || prepared.containsKey(key) || PromptTemplateService.ownsKey(key)) {
                throw new BusinessException(400, "请选择要清空的凭据，不能同时填写新值");
            }
        }
        transactions.executeWithoutResult(status -> {
            for (String key : clearSecrets) {
                SystemConfig row = findByKey(key);
                if (row != null) {
                    systemConfigMapper.update(null, new LambdaUpdateWrapper<SystemConfig>()
                            .eq(SystemConfig::getId, row.getId()).set(SystemConfig::getConfigValue, null));
                }
            }
            prepared.forEach(this::persist);
        });
    }

    /**
     * 设置配置值（不存在则创建）
     */
    @Caching(evict = {
            @CacheEvict(value = "systemConfig", key = "#key"),
            @CacheEvict(value = "artPresetUrls", allEntries = true, condition = "#key.startsWith('" + PRESET_URL_PREFIX + "')")
    })
    public void setValue(String key, String value) {
        Map<String, String> prepared = new LinkedHashMap<>();
        prepare(prepared, key, value);
        prepared.forEach(this::persist);
    }

    private void prepare(Map<String, String> prepared, String key, String value) {
        if (DispatchGuard.KEY.equalsIgnoreCase(key) && !"true".equals(value) && !"false".equals(value)) {
            throw new BusinessException(400, "请选择开启或关闭生成暂停开关");
        }
        if (PromptTemplateService.ownsKey(key)) {
            throw new BusinessException(400, "请在提示词模板管理中保存模板");
        }
        String normalizedValue = normalizeConfigValue(key, value);
        if (sensitiveKey(key)) {
            String secret = ConfigSecrets.validate(value, "系统凭据", 65535);
            if (secret == null) {
                return;
            }
            normalizedValue = cipher.write(secret);
        }
        prepared.put(key, normalizedValue);
    }

    private void persist(String key, String normalizedValue) {
        SystemConfig existing = findByKey(key);
        if (key.regionMatches(true, 0, DEVICE_EVENT_PREFIX, 0, DEVICE_EVENT_PREFIX.length())
                || existing != null && existing.getConfigKey().startsWith(DEVICE_EVENT_PREFIX)) {
            throw new BusinessException(400, "请在设备队列登记或解除外部占用");
        }
        if (existing != null) {
            existing.setConfigValue(normalizedValue);
            systemConfigMapper.updateById(existing);
        } else {
            SystemConfig config = SystemConfig.builder()
                    .configKey(key)
                    .configValue(normalizedValue)
                    .build();
            systemConfigMapper.insert(config);
        }
    }

    /**
     * 获取所有配置
     */
    public List<SystemConfig> getAll() {
        var configs = new ArrayList<>(systemConfigMapper.selectList(
                new LambdaQueryWrapper<SystemConfig>()
                        .notLikeRight(SystemConfig::getConfigKey, PromptTemplateService.KEY_PREFIX)
                        .notLikeRight(SystemConfig::getConfigKey, DEVICE_EVENT_PREFIX)
                        .orderByAsc(SystemConfig::getConfigKey)));
        SystemConfig agent = configs.stream().filter(config -> LOCAL_AGENT_ENABLED_KEY.equals(config.getConfigKey()))
                .findFirst().orElse(null);
        boolean enabled = !localAgentLocked() && localAgentEnabled(agent);
        if (agent == null) {
            agent = SystemConfig.builder().configKey(LOCAL_AGENT_ENABLED_KEY).build();
            configs.add(agent);
        }
        agent.setConfigValue(Boolean.toString(enabled));
        agent.setReadOnly(localAgentLocked());
        for (var config : configs) {
            if (sensitiveKey(config.getConfigKey())) {
                String mask = ConfigSecrets.mask(cipher.read(config.getConfigValue()));
                config.setConfigValue(mask);
                config.setHasSecret(mask != null);
            }
        }
        return configs;
    }

    /**
     * 获取站点访问域名
     */
    public String getSiteBaseUrl() {
        return normalizeBaseUrl(getValue(SITE_BASE_URL_KEY));
    }

    /**
     * 获取供外部服务访问后端资源的公网地址。
     */
    public String getPublicResourceBaseUrl() {
        return normalizeBaseUrl(getValue(RESOURCE_BASE_URL_KEY));
    }

    /**
     * 获取布尔配置值。
     */
    public boolean getBooleanValue(String key, boolean defaultValue) {
        String value = getValue(key);
        if (StrUtil.isBlank(value)) {
            return defaultValue;
        }
        return Boolean.parseBoolean(value);
    }

    /**
     * 是否允许公开注册。
     */
    public boolean isRegistrationEnabled() {
        return getBooleanValue("allow_register", false);
    }

    /**
     * 设置是否允许公开注册。
     */
    public void setRegistrationEnabled(boolean enabled) {
        setValue("allow_register", Boolean.toString(enabled));
    }

    /**
     * 将相对路径解析为完整的公网可访问 URL
     * <p>
     * 1. 已是完整 URL (http/https) → 直接返回
     * 2. 预设画风图 (/art-styles/** 或 /api/art-styles/**) 统一映射到后端静态资源端点 /api/art-styles/**
     * 3. 其他相对路径在有 resource_base_url 时直接拼接
     * 4. 没有资源公网地址时，相对路径无法解析为公网 URL，返回 null
     */
    public String resolvePublicUrl(String relativePath) {
        if (StrUtil.isBlank(relativePath) || MediaReference.managed(relativePath)) {
            return null;
        }
        // 已经是完整 URL（如 OSS 直链）
        if (relativePath.startsWith("http://") || relativePath.startsWith("https://")) {
            return relativePath;
        }
        String normalizedPath = relativePath.startsWith("/") ? relativePath : "/" + relativePath;
        if (presetArtStyleResourceResolver.isPresetArtStylePath(normalizedPath)) {
            String apiPath = presetArtStyleResourceResolver.toApiPath(normalizedPath);
            if (StrUtil.isBlank(apiPath)) {
                return null;
            }
            String resourceBaseUrl = getPublicResourceBaseUrl();
            if (StrUtil.isBlank(resourceBaseUrl)) {
                return null;
            }
            return resourceBaseUrl + apiPath;
        }
        // 拼接后端资源公网地址
        String resourceBaseUrl = getPublicResourceBaseUrl();
        if (StrUtil.isNotBlank(resourceBaseUrl)) {
            return resourceBaseUrl + normalizedPath;
        }
        return null;
    }

    private String normalizeConfigValue(String key, String value) {
        if (LOCAL_AGENT_ENABLED_KEY.equals(key)) {
            if (localAgentLocked()) {
                throw new BusinessException(409, "当前部署已禁用本地 Agent 发现，请联系部署管理员");
            }
            return Boolean.toString(parseLocalAgentEnabled(value));
        }
        if (!SITE_BASE_URL_KEY.equals(key) && !RESOURCE_BASE_URL_KEY.equals(key)) {
            return value;
        }
        String normalized = normalizeBaseUrl(value);
        if (StrUtil.isBlank(normalized)) {
            return "";
        }
        try {
            URI uri = new URI(normalized);
            boolean httpProtocol = "http".equalsIgnoreCase(uri.getScheme())
                    || "https".equalsIgnoreCase(uri.getScheme());
            if (!httpProtocol || StrUtil.isBlank(uri.getHost())) {
                throw new BusinessException("公网地址必须是完整的 http:// 或 https:// URL");
            }
            if (uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null) {
                throw new BusinessException("公网地址不能包含认证信息、查询参数或锚点");
            }
            if (RESOURCE_BASE_URL_KEY.equals(key)
                    && uri.getPath() != null
                    && uri.getPath().replaceAll("/+$", "").endsWith("/api")) {
                throw new BusinessException("后端资源公网地址应填写根地址，不能包含末尾 /api");
            }
            return normalized;
        } catch (URISyntaxException e) {
            throw new BusinessException("公网地址格式不正确: " + value);
        }
    }

    private String normalizeBaseUrl(String value) {
        if (StrUtil.isBlank(value)) {
            return value;
        }
        return value.trim().replaceAll("/+$", "");
    }
}

package com.stonewu.fusion.service.storage;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.common.security.crypto.CredentialCipher;
import com.stonewu.fusion.common.security.ssrf.OutboundPolicy;
import com.stonewu.fusion.entity.storage.StorageConfig;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.Locale;

/**
 * Resolves persisted storage configuration into object storage client settings.
 */
@Component
@RequiredArgsConstructor
public class ObjectStorageConfigResolver {

    private final StorageProviderRegistry providerRegistry;
    private final CredentialCipher cipher;
    private final OutboundPolicy outbound;

    public ResolvedObjectStorageConfig resolve(StorageConfig config) {
        MediaIoBoundary.requireOutsideTransaction();
        Location location = location(config, true);
        String endpoint = location.endpoint();
        outbound.resolve(endpoint);
        String accessKey = cipher.read(config.getAccessKey());
        String secretKey = cipher.read(config.getSecretKey());
        String region = location.region();
        StorageProviderProfile profile = location.profile();
        String provider = profile.provider();
        if (StorageProviderRegistry.VOLCENGINE_TOS.equals(provider)) {
            return new ResolvedObjectStorageConfig(config, profile, provider, endpoint, config.getBucketName(),
                    accessKey, secretKey, region, null, config.getBasePath(),
                    config.getCustomDomain(), false, false, null);
        }

        JSONObject options = StorageConfigOptions.parseOrEmpty(config.getOptions());
        String signingRegion = StrUtil.blankToDefault(
                StorageConfigOptions.getString(options, "signingRegion"),
                StrUtil.blankToDefault(region, "us-east-1")
        );

        return new ResolvedObjectStorageConfig(
                config,
                profile,
                provider,
                endpoint,
                config.getBucketName(),
                accessKey,
                secretKey,
                region,
                signingRegion,
                config.getBasePath(),
                config.getCustomDomain(),
                StorageConfigOptions.getBoolean(options, "pathStyleAccessEnabled", profile.pathStyleAccessEnabled()),
                StorageConfigOptions.getBoolean(options, "chunkedEncodingEnabled", profile.chunkedEncodingEnabled()),
                StrUtil.blankToDefault(StorageConfigOptions.getString(options, "checksumCalculation"), "WHEN_REQUIRED")
        );
    }

    // 默认配置可能在锁内校验。仅检查结构，不解析 DNS，也不解密。
    public void validate(StorageConfig config) {
        location(config, true);
    }

    void validateForSave(StorageConfig config, boolean requireKeys) {
        outbound.resolve(location(config, requireKeys).endpoint());
    }

    private record Location(StorageProviderProfile profile, String region, String endpoint) {
    }

    private Location location(StorageConfig config, boolean requireKeys) {
        if (config == null) {
            throw new BusinessException(400, "对象存储配置为空");
        }
        if (!StorageTypes.isObjectStorage(config.getType())) {
            throw new BusinessException(400, "不是对象存储配置: " + config.getType());
        }

        String provider = resolveProvider(config);
        StorageProviderProfile profile = providerRegistry.get(provider);

        String region = StrUtil.blankToDefault(config.getRegion(), profile.defaultRegion());
        boolean tos = StorageProviderRegistry.VOLCENGINE_TOS.equals(provider);
        if (tos) {
            if (region == null || !region.trim().matches("[a-z0-9]+(?:-[a-z0-9]+)+")) {
                throw new BusinessException(400, "火山引擎 TOS 需要填写存储桶地域，例如 cn-beijing");
            }
            region = region.trim();
        }
        String endpoint = resolveEndpoint(config.getEndpoint(), profile, region);
        validateRequired(config, endpoint, profile, requireKeys);
        if (tos) {
            validateTosEndpoint(endpoint);
        }
        return new Location(profile, region, endpoint);
    }

    public String resolveProvider(StorageConfig config) {
        String legacyProvider = StorageTypes.legacyProvider(config.getType());
        if (StrUtil.isNotBlank(legacyProvider)) {
            return legacyProvider;
        }
        return StrUtil.blankToDefault(config.getProvider(), StorageProviderRegistry.GENERIC_S3)
                .trim().toLowerCase(Locale.ROOT);
    }

    private String resolveEndpoint(String configuredEndpoint, StorageProviderProfile profile, String region) {
        if (StrUtil.isNotBlank(configuredEndpoint)) {
            return normalizeEndpoint(configuredEndpoint);
        }
        if (StrUtil.isBlank(profile.endpointTemplate())) {
            return null;
        }
        if (StrUtil.isBlank(region)) {
            throw new BusinessException(400, profile.label() + " 未配置 endpoint 时必须填写 region");
        }
        return normalizeEndpoint(profile.endpointTemplate().replace("{region}", region));
    }

    public String normalizeEndpoint(String endpoint) {
        if (StrUtil.isBlank(endpoint)) {
            return null;
        }
        String value = endpoint.trim();
        if (!value.startsWith("http://") && !value.startsWith("https://")) {
            value = "https://" + value;
        }
        return value.replaceAll("/+$", "");
    }

    private void validateTosEndpoint(String endpoint) {
        URI uri;
        try {
            uri = URI.create(endpoint);
        } catch (IllegalArgumentException failure) {
            throw new BusinessException(400, "火山引擎 TOS 访问端点格式无效");
        }
        if (uri.getHost() == null || uri.getUserInfo() != null || !uri.getPath().isEmpty()
                || uri.getQuery() != null || uri.getFragment() != null) {
            throw new BusinessException(400, "火山引擎 TOS 访问端点应为地域服务域名");
        }
    }

    private void validateRequired(StorageConfig config, String endpoint, StorageProviderProfile profile, boolean requireKeys) {
        if (StrUtil.isBlank(endpoint) && profile.endpointRequired()) {
            throw new BusinessException(400, "S3 存储配置缺少 endpoint");
        }
        if (StrUtil.isBlank(config.getBucketName())) {
            throw new BusinessException(400, profile.label() + " 缺少存储桶名称");
        }
        if (requireKeys && (StrUtil.isBlank(config.getAccessKey()) || StrUtil.isBlank(config.getSecretKey()))) {
            throw new BusinessException(400, profile.label() + " 缺少 Access Key 或 Secret Key");
        }
    }
}

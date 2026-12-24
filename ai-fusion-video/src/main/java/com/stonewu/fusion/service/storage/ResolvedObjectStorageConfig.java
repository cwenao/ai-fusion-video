package com.stonewu.fusion.service.storage;

import cn.hutool.crypto.digest.DigestUtil;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.stonewu.fusion.entity.storage.StorageConfig;

/**
 * 对象存储配置及 S3 兼容厂商的协议选项。
 */
public record ResolvedObjectStorageConfig(
        StorageConfig source,
        StorageProviderProfile profile,
        String provider,
        String endpoint,
        String bucketName,
        @JsonIgnore String accessKey,
        @JsonIgnore String secretKey,
        String region,
        String signingRegion,
        String basePath,
        String customDomain,
        boolean pathStyleAccessEnabled,
        boolean chunkedEncodingEnabled,
        String checksumCalculation
) {
    /** 缓存键仅保留摘要。长度区分凭据边界，轮换任一字段都应更换客户端。 */
    String credentialFingerprint() {
        return DigestUtil.sha256Hex(accessKey.length() + ":" + accessKey + secretKey);
    }

    @Override
    public String toString() {
        return "ResolvedObjectStorageConfig[provider=" + provider + ", bucketName=" + bucketName + "]";
    }
}

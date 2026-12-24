package com.stonewu.fusion.service.storage;

import cn.hutool.core.util.StrUtil;

import java.util.Locale;

/**
 * Storage type and legacy provider helpers.
 */
public final class StorageTypes {

    public static final String LOCAL = "local";
    public static final String S3 = "s3";

    private StorageTypes() {
    }

    public static String normalizeType(String type) {
        if (StrUtil.isBlank(type)) {
            return LOCAL;
        }
        String normalized = type.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "aliyun_oss", "tencent_cos" -> S3;
            default -> normalized;
        };
    }

    public static String legacyProvider(String type) {
        if (StrUtil.isBlank(type)) {
            return null;
        }
        return switch (type.trim().toLowerCase(Locale.ROOT)) {
            case "aliyun_oss" -> "aliyun_oss";
            case "tencent_cos" -> "tencent_cos";
            default -> null;
        };
    }

    public static boolean isObjectStorage(String type) {
        return S3.equals(normalizeType(type));
    }
}

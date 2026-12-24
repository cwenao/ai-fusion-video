package com.stonewu.fusion.service.system;

import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.common.security.crypto.CredentialCipher;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;

public final class ConfigSecrets {
    private static final Pattern SENSITIVE = Pattern.compile(
            "(?:^|_)(?:password|secret|secret_key|api_key|token|access_key|private_key|passphrase)$");

    private ConfigSecrets() {
    }

    public static boolean sensitive(String key) {
        String normalized = key.strip().toLowerCase(Locale.ROOT).replace('-', '_').replace('.', '_');
        return !normalized.startsWith("art_preset_url:") && !normalized.startsWith("device_group:")
                && SENSITIVE.matcher(normalized).find();
    }

    public static boolean supplied(String input) {
        return input != null && !input.isBlank() && !input.strip().matches("[^*•]{0,4}[*•]{4,8}[^*•]{0,4}");
    }

    public static String mask(String value) {
        return value == null || value.isBlank() ? null : "****";
    }

    public static String validate(String value, String label, int capacity) {
        if (!supplied(value)) {
            return null;
        }
        // 同时覆盖供应商 trim() 的控制字符和 strip() 的 Unicode 空白，保留原始凭据内容。
        if (value.trim().stripLeading().regionMatches(true, 0, "enc:", 0, 4)) {
            throw new BusinessException(400, label + "请填写原始凭据");
        }
        int limit = CredentialCipher.maxPlaintextBytes(capacity);
        if (value.length() > limit || value.getBytes(StandardCharsets.UTF_8).length > limit) {
            throw new BusinessException(400, label + "加密存储上限为 " + limit + " 个 UTF-8 字节，请缩短后重试");
        }
        return value;
    }
}

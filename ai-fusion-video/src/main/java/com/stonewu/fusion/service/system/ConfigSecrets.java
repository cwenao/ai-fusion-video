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

    /** 更新留空时保留密文，历史明文在首次保存时按当前写开关迁移。 */
    public static String retain(CredentialCipher cipher, String stored, String label, int capacity) {
        if (stored == null || stored.startsWith("enc:")) {
            return stored;
        }
        if (stored.getBytes(StandardCharsets.UTF_8).length > CredentialCipher.maxPlaintextBytes(capacity)) {
            throw new BusinessException(400, label + "过长，请重新填写");
        }
        return cipher.write(stored);
    }

    public static String validate(String value, String label, int capacity) {
        if (value == null) {
            return null;
        }
        // 先排除保留前缀，再识别掩码。混排的控制字符和 Unicode 空格不改变实际写入值。
        int start = 0;
        while (start < value.length()) {
            char ch = value.charAt(start);
            if (!Character.isISOControl(ch) && !Character.isWhitespace(ch) && !Character.isSpaceChar(ch)
                    && Character.getType(ch) != Character.FORMAT) {
                break;
            }
            start++;
        }
        if (value.regionMatches(true, start, "enc:", 0, 4)) {
            throw new BusinessException(400, label + "请填写原始凭据");
        }
        if (start == value.length() || !supplied(value)) {
            return null;
        }
        int limit = CredentialCipher.maxPlaintextBytes(capacity);
        if (value.length() > limit || value.getBytes(StandardCharsets.UTF_8).length > limit) {
            throw new BusinessException(400, label + "加密存储上限为 " + limit + " 个 UTF-8 字节，请缩短后重试");
        }
        return value;
    }
}

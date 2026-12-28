package com.stonewu.fusion.common.security.crypto;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/** 版本化封装。密钥只保存在进程内，历史明文仅在没有保留前缀时接受。 */
public final class CredentialCipher {
    private static final String PREFIX = "enc:v1:";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder BASE64 = Base64.getEncoder();
    private final SecretKeySpec key;
    private final boolean writeEnabled;

    public CredentialCipher(String encoded, boolean writeEnabled) {
        this.writeEnabled = writeEnabled;
        if (!writeEnabled && encoded.isBlank()) {
            key = null;
            return;
        }
        byte[] raw;
        try {
            raw = encoded.matches("[0-9A-Fa-f]{64}") ? HexFormat.of().parseHex(encoded)
                    : Base64.getDecoder().decode(encoded);
        } catch (IllegalArgumentException invalid) {
            throw invalidKey();
        }
        if (raw.length != 32 || HexFormat.of().formatHex(raw).matches("(.{2,32})\\1+")) {
            throw invalidKey();
        }
        key = new SecretKeySpec(raw, "AES");
    }

    private static IllegalArgumentException invalidKey() {
        return new IllegalArgumentException("配置加密需要随机 32 字节主密钥（Base64 或 64 位十六进制）");
    }

    public static int maxPlaintextBytes(int capacity) {
        // 7 字符版本头、16 字符 IV、一个分隔符和 16 字节认证标签。
        return (capacity - 24) / 4 * 3 - 16;
    }

    public boolean writeEnabled() {
        return writeEnabled;
    }

    public String write(String value) {
        if (value == null) {
            return null;
        }
        if (value.startsWith("enc:")) {
            read(value);
            return value;
        }
        if (!writeEnabled) {
            return value;
        }
        byte[] iv = new byte[12];
        RANDOM.nextBytes(iv);
        byte[] sealed = transform(Cipher.ENCRYPT_MODE, iv, value.getBytes(StandardCharsets.UTF_8));
        return PREFIX + BASE64.encodeToString(iv) + ":" + BASE64.encodeToString(sealed);
    }

    public String read(String stored) {
        if (stored == null || !stored.startsWith("enc:")) {
            return stored;
        }
        if (!stored.startsWith(PREFIX) || stored.length() <= 24 || stored.charAt(23) != ':') {
            throw unreadable();
        }
        byte[] iv = decode(stored.substring(PREFIX.length(), 23));
        byte[] sealed = decode(stored.substring(24));
        if (iv.length != 12 || sealed.length < 16) {
            throw unreadable();
        }
        return new String(transform(Cipher.DECRYPT_MODE, iv, sealed), StandardCharsets.UTF_8);
    }

    private byte[] decode(String value) {
        try {
            byte[] bytes = Base64.getDecoder().decode(value);
            if (!BASE64.encodeToString(bytes).equals(value)) {
                throw unreadable();
            }
            return bytes;
        } catch (IllegalArgumentException invalid) {
            throw unreadable();
        }
    }

    private byte[] transform(int mode, byte[] iv, byte[] data) {
        if (key == null) {
            throw unreadable();
        }
        try {
            Cipher aes = Cipher.getInstance("AES/GCM/NoPadding");
            aes.init(mode, key, new GCMParameterSpec(128, iv));
            return aes.doFinal(data);
        } catch (GeneralSecurityException invalid) {
            throw unreadable();
        }
    }

    private static IllegalStateException unreadable() {
        return new IllegalStateException("配置凭据处理失败，请检查主密钥和存储数据");
    }
}

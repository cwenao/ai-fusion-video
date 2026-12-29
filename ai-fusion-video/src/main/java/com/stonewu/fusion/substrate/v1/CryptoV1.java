package com.stonewu.fusion.substrate.v1;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.HexFormat;

public final class CryptoV1 {
    private static final HexFormat HEX = HexFormat.of();
    private static final byte[] HEADER = HEX.parseHex("302a300506032b6570032100");

    private CryptoV1() {
    }

    static byte[] unhex(String value, int size) {
        if (value == null || value.length() != size * 2 || !value.matches("[0-9a-f]+")) {
            throw new IllegalArgumentException("无效的十六进制编码");
        }
        return HEX.parseHex(value);
    }

    public static byte[] spki(byte[] raw) {
        if (raw == null || raw.length != 32) {
            throw new IllegalArgumentException("Ed25519 公钥须为 32 字节");
        }
        byte[] der = Arrays.copyOf(HEADER, 44);
        System.arraycopy(raw, 0, der, HEADER.length, raw.length);
        return der;
    }

    public static byte[] rawKey(byte[] der) {
        if (der == null || der.length != 44 || !Arrays.equals(HEADER, 0, HEADER.length, der, 0, HEADER.length)) {
            throw new IllegalArgumentException("无效的 Ed25519 SPKI");
        }
        return Arrays.copyOfRange(der, HEADER.length, der.length);
    }

    public static String sign(PrivateKey key, byte[] data) {
        if (key == null || data == null) {
            throw new IllegalArgumentException("请提供 Ed25519 私钥和签名内容");
        }
        try {
            Signature signer = Signature.getInstance("Ed25519");
            signer.initSign(key);
            signer.update(data);
            return HEX.formatHex(signer.sign());
        } catch (GeneralSecurityException ex) {
            throw new IllegalArgumentException("Ed25519 签名失败", ex);
        }
    }

    public static boolean verify(byte[] der, byte[] data, String signature) {
        if (data == null) {
            return false;
        }
        try {
            rawKey(der);
            var key = KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(der));
            Signature verifier = Signature.getInstance("Ed25519");
            verifier.initVerify(key);
            verifier.update(data);
            return verifier.verify(unhex(signature, 64));
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            return false;
        }
    }

    // S1 机器通道固定 32 字节密钥，按 RFC 2104 使用 SHA-256 的 64 字节块。
    static byte[] machineMac(byte[] secret, byte[] data) {
        if (secret == null || secret.length != 32 || data == null) {
            throw new IllegalArgumentException("请提供 32 字节机器密钥和签名内容");
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(pad(secret, 0x36));
            byte[] inner = digest.digest(data);
            digest.update(pad(secret, 0x5c));
            return digest.digest(inner);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("无法计算机器通道签名", ex);
        }
    }

    public static boolean verifyMac(byte[] secret, byte[] data, String signature) {
        try {
            return MessageDigest.isEqual(machineMac(secret, data), unhex(signature, 32));
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private static byte[] pad(byte[] secret, int value) {
        byte[] block = Arrays.copyOf(secret, 64);
        for (int i = 0; i < block.length; i++) {
            block[i] ^= (byte) value;
        }
        return block;
    }
}

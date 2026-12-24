package com.stonewu.fusion.common.security.crypto;

import org.junit.jupiter.api.Test;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

import static org.assertj.core.api.Assertions.*;

class CredentialCipherTests {
    @Test
    void randomizedAuthenticatedEnvelopeRejectsTamperingAndNeverDowngrades() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        var cipher = new CredentialCipher(Base64.getEncoder().encodeToString(bytes), true);
        var rolling = new CredentialCipher(HexFormat.of().formatHex(bytes), false);
        String value = "密钥".repeat(10);
        String encrypted = cipher.write(value);
        assertThat(encrypted).startsWith("enc:v1:").isNotEqualTo(cipher.write(value));
        assertThat(cipher.write(encrypted)).isEqualTo(encrypted);
        assertThat(rolling.read(encrypted)).isEqualTo(value);
        assertThat(rolling.write(value)).isEqualTo(value);
        assertThat(cipher.read(value)).isEqualTo(value);
        bytes[0] ^= 1;
        var wrong = new CredentialCipher(HexFormat.of().formatHex(bytes), true);
        assertThatThrownBy(() -> wrong.read(encrypted)).isInstanceOf(IllegalStateException.class);
        var missing = new CredentialCipher("", false);
        assertThatThrownBy(() -> missing.read(encrypted)).isInstanceOf(IllegalStateException.class);
        for (String invalid : new String[]{"enc:v2:abc", "enc:v1:a:b", encrypted.substring(0, 30) + "AAAA" + encrypted.substring(34)}) {
            assertThatThrownBy(() -> cipher.read(invalid)).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> cipher.write(invalid)).isInstanceOf(IllegalStateException.class);
        }
        for (String key : new String[]{"", "short", "0".repeat(64), "not-base64!".repeat(4)}) {
            assertThatThrownBy(() -> new CredentialCipher(key, true)).isInstanceOf(IllegalArgumentException.class);
        }
    }
}

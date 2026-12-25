package com.stonewu.fusion.ops;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeout;

class OpsRedactorTests {
    private final String token = UUID.randomUUID().toString();
    private final OpsRedactor redactor = new OpsRedactor(token);

    @ParameterizedTest
    @ValueSource(strings = {"Bearer ", "bAsIc ", "eyJxxx.eyJxxx.", "sk-", "AIza", "AKIA", "ASIA", "LTAI",
            "ghp_", "github_pat_", "xoxb-", "xoxp-", "EnC:v1:"})
    void hidesStandaloneCredentials(String prefix) {
        assertThat(redactor.clean("失败 " + prefix + "Leak_998877")).isEqualTo("失败 [已脱敏]");
    }

    @ParameterizedTest
    @ValueSource(strings = {"api_key", "apikey", "secret", "secret_key", "app_secret", "password", "passwd",
            "pwd", "token", "access_token", "refresh_token", "signature", "sig", "access_key", "authorization",
            "private_key", "master_key", "x-api-key"})
    void hidesValuesInLogsAndJson(String name) {
        for (String assignment : new String[]{name + "=leak", name + " : leak",
                "\"" + name + "\":\"leak \\\" field\"", "'" + name + "' : 'leak field'"}) {
            assertThat(redactor.clean(assignment)).doesNotContain("leak", "field").contains("[已脱敏]");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"key", "token", "secret", "password", "sig", "signature", "access_key", "api_key",
            "code", "otp", "X-Amz-Signature", "X-Amz-Credential", "X-Amz-Security-Token"})
    void hidesUrlCredentialsAndQuery(String key) {
        assertThat(redactor.clean("https://alice:pa%24s@host/404?" + key + "=first%2Fvalue&" + key + "=second"))
                .doesNotContain("alice", "pa%24s", "first", "value", "second").contains("host/404");
    }

    @ParameterizedTest
    @ValueSource(strings = {"验证码为", "校验码：", "动态码是 ", "OTP ", "OTP code: ", "verification code is ", "verify code: ",
            "SMS code ", "captcha "})
    void hidesVerificationCodes(String prefix) {
        assertThat(redactor.clean(prefix + "A3B8Z2，请保密")).doesNotContain("A3B8Z2");
        assertThat(redactor.clean(prefix + "918372")).doesNotContain("918372");
    }

    @Test
    void protectsPersonalDataAndBareOpsToken() {
        assertThat(redactor.clean("13812345678 +86 139-0000-1111 +12025550123 a.b+tag@example.org " + token))
                .isEqualTo("[已脱敏] [已脱敏] [已脱敏] [已脱敏] [已脱敏]");
        assertThat(redactor.clean("5Q6R19 is your verification code")).doesNotContain("5Q6R19");
    }

    @Test
    void handlesLongWhitespaceAndQuotedCodes() {
        assertTimeout(Duration.ofSeconds(2), () -> {
            assertThat(redactor.clean("HTTP 5000" + " ".repeat(60000) + "timeout")).isEqualTo("HTTP 5000 timeout");
            assertThat(redactor.clean("{\"verification code\":\"KP2319\"}")).doesNotContain("KP2319");
        });
    }

    @Test
    void preservesDiagnosticsAndCutsAfterRedactionByCodePoint() {
        String message = "HTTP 503: task-123 worker queue full, captcha failed，重试 3 次，error_code=TIMEOUT";
        assertThat(redactor.clean(message)).isEqualTo(message);
        assertThat(redactor.clean("错\r\n\t误\u0000\u2028 信息")).isEqualTo("错 误 信息");
        assertThat(redactor.clean(null)).isEmpty();
        String prefix = "文".repeat(255);
        assertThat(redactor.clean(prefix + "🎥尾")).isEqualTo(prefix + "🎥");
        assertThat(redactor.clean("x".repeat(246) + " Bearer " + token)).endsWith("[已脱敏]");
        assertThat(redactor.clean("password=\"" + "x".repeat(60000) + "\"")).isEqualTo("[已脱敏]");
    }
}

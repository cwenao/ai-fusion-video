package com.stonewu.fusion.common.security;

import com.stonewu.fusion.convert.ai.ApiConfigConvert;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.service.ai.ProviderConfigurationFingerprint;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.system.ConfigSecrets;
import org.junit.jupiter.api.Test;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AdminCredentialTests {
    @Test
    void connectionFingerprintStillChangesWhenSecretChangesButJsonNeverShowsCredentials() {
        var json = new CanvasJson(new ObjectMapper());
        var config = ApiConfig.builder().apiKey("first-key").build();
        String initial = ProviderConfigurationFingerprint.of(config, json);
        assertThat(json.write(config)).doesNotContain("first-key");
        config.setApiKey("second-key");
        assertThat(ProviderConfigurationFingerprint.of(config, json)).isNotEqualTo(initial);
        assertThat(ConfigSecrets.supplied("sk-****1234")).isFalse();
        assertThat(ConfigSecrets.supplied("abcd••••1234")).isFalse();
        assertThat(ConfigSecrets.sensitive("mail_password")).isTrue();
        assertThat(ConfigSecrets.sensitive("provider_access_key")).isTrue();
        assertThat(ConfigSecrets.sensitive("art_preset_url:style_token")).isFalse();
        assertThat(ConfigSecrets.sensitive("mail_password_enabled")).isFalse();
        assertThat(ConfigSecrets.sensitive("service_token_path")).isFalse();
    }

    @Test
    void adminReadsMustNotExposeSecretsEvenForShortValues() {
        var config = ApiConfig.builder().apiKey("12345678").appSecret("private-json-value")
                .proxyPassword("password").build();
        var response = ApiConfigConvert.INSTANCE.convert(config);
        assertThat(response.getApiKey()).isEqualTo("****");
        assertThat(response.getAppSecret()).isEqualTo("****");
        assertThat(response.getProxyPassword()).isEqualTo("****");
        assertThat(ApiConfigConvert.INSTANCE.convertList(List.of(config))).containsExactly(response);
        assertThat(config.toString()).doesNotContain("12345678", "private-json-value", "password");
    }
}

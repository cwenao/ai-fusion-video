package com.stonewu.fusion.common.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.common.security.crypto.CredentialCipher;
import com.stonewu.fusion.common.security.ssrf.OutboundPolicy;
import com.stonewu.fusion.controller.ai.vo.ApiConfigSaveReqVO;
import com.stonewu.fusion.convert.ai.ApiConfigConvert;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.service.ai.ApiConfigService;
import com.stonewu.fusion.service.ai.ProviderConfigurationFingerprint;
import com.stonewu.fusion.service.ai.catalog.ProviderCatalogService;
import com.stonewu.fusion.service.ai.catalog.ProviderDiscoveryService;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.system.ConfigSecrets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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

    @ParameterizedTest
    @ValueSource(strings = {" enc:v1:forged", "\tENC:v1:forged", "　enc:v2:forged", "\u0001enc:v1:forged"})
    void rejectsReservedEnvelopeBeforeProviderNormalization(String value) {
        assertThatThrownBy(() -> ConfigSecrets.validate(value, "API 密钥", 512))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getCode()).isEqualTo(400));
    }

    @Test
    void emptyUrlCannotBypassLocalProviderPolicyDuringSavePreparation() throws IOException {
        var catalog = new ProviderCatalogService(new ObjectMapper());
        var service = new ApiConfigService(null, null, new CredentialCipher("", false),
                new OutboundPolicy(""), null, null, catalog, null);
        var config = ApiConfig.builder().name("local").platform("Ollama").apiUrl("").build();
        assertThatThrownBy(() -> service.prepareForInsert(config)).isInstanceOf(OutboundPolicy.Denied.class);
    }

    @Test
    void discoveryRejectsForgedEnvelopeBeforeLookingUpStoredCredentials() throws IOException {
        var catalog = new ProviderCatalogService(new ObjectMapper());
        var request = new ApiConfigSaveReqVO();
        request.setProviderId("metaso");
        request.setId(1L);
        request.setApiKey(" enc:v1:forged");
        var discovery = new ProviderDiscoveryService(catalog, null, List.of());
        assertThatThrownBy(() -> discovery.resolveConfiguration(request))
                .isInstanceOfSatisfying(BusinessException.class, error -> assertThat(error.getCode()).isEqualTo(400));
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

package com.stonewu.fusion.config;

import com.stonewu.fusion.common.security.crypto.CredentialCipher;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

import java.util.Map;

import static org.assertj.core.api.Assertions.*;

class ConfigSecurityConfigurationTests {
    @Test
    void productionAndMixedProfilesRejectMissingOrInvalidMasterKeysBeforeServing() {
        for (String profiles : new String[]{"prod", "docker", "prod,test", "local"}) {
            try (var context = context(profiles, "", true, false)) {
                assertThatThrownBy(context::refresh).hasStackTraceContaining("AFV_CONFIG_ENCRYPTION_MASTER_KEY");
            }
        }
        try (var context = context("test", "", true, true)) {
            assertThatThrownBy(context::refresh).hasStackTraceContaining("AFV_CONFIG_ENCRYPTION_MASTER_KEY");
        }
        try (var context = context("prod", "placeholder", true, true)) {
            assertThatThrownBy(context::refresh).hasStackTraceContaining("AFV_CONFIG_ENCRYPTION_MASTER_KEY");
        }
    }

    @Test
    void developmentAllowsExplicitTestKeyButKeylessRollingReaderFailsClosed() {
        try (var test = context("test", "", true, false);
             var rolling = context("prod", "", false, true)) {
            test.refresh();
            rolling.refresh();
            String sealed = test.getBean(CredentialCipher.class).write("sample");
            var reader = rolling.getBean(CredentialCipher.class);
            assertThat(reader.read("sample")).isEqualTo("sample");
            assertThatThrownBy(() -> reader.read(sealed)).isInstanceOf(IllegalStateException.class);
        }
    }

    private AnnotationConfigApplicationContext context(String profiles, String key, boolean write, boolean strict) {
        var context = new AnnotationConfigApplicationContext();
        var environment = context.getEnvironment();
        environment.setActiveProfiles(profiles.split(","));
        environment.getPropertySources().addFirst(new MapPropertySource("fixture", Map.of(
                "afv.security.config-encryption.master-key", key,
                "afv.security.config-encryption.write-enabled", write,
                "afv.security.config-encryption.strict", strict)));
        context.register(ConfigSecurityConfiguration.class);
        return context;
    }
}

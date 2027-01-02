package com.stonewu.fusion.config;

import com.stonewu.fusion.common.security.crypto.CredentialCipher;
import com.stonewu.fusion.common.security.ssrf.OutboundPolicy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Set;
import java.util.HexFormat;

@Configuration(proxyBeanMethods = false)
@Slf4j
public class ConfigSecurityConfiguration {
    private static final String PREFIX = "afv.security.config-encryption.";
    private static final String DEVELOPMENT_KEY = Base64.getEncoder().encodeToString(
            "dev-only-afv-config-key-00000001".getBytes(StandardCharsets.UTF_8));

    @Bean
    public OutboundPolicy outboundPolicy(Environment environment) {
        return configuredPolicy(environment, false);
    }

    public record ComfyUiOutbound(OutboundPolicy policy) {
    }

    @Bean
    public ComfyUiOutbound comfyUiOutbound(Environment environment) {
        return new ComfyUiOutbound(configuredPolicy(environment,
                environment.getProperty("fusion.comfyui-sandbox", Boolean.class, false)));
    }

    private OutboundPolicy configuredPolicy(Environment environment, boolean sandbox) {
        String legacy = environment.getProperty("afv.security.outbound.allowlist", "");
        String hosts = environment.getProperty("afv.security.ssrf.allowlisted-hosts", "");
        return OutboundPolicy.configured(legacy, hosts,
                environment.getProperty("fusion.allow-mock-providers", Boolean.class, false), sandbox);
    }

    @Bean
    public CredentialCipher credentialCipher(Environment environment) {
        String key = environment.getProperty(PREFIX + "master-key", "");
        boolean enabled = environment.getProperty(PREFIX + "write-enabled", Boolean.class, true);
        String[] profiles = environment.getActiveProfiles();
        boolean development = profiles.length > 0 && Arrays.stream(profiles).allMatch(Set.of("dev", "test")::contains)
                && !environment.getProperty(PREFIX + "strict", Boolean.class, false);
        if (development && key.isBlank()) {
            log.warn("当前使用仅供开发测试的配置加密密钥，请勿用于生产");
            key = DEVELOPMENT_KEY;
        } else if (DEVELOPMENT_KEY.equals(key)
                || HexFormat.of().formatHex(Base64.getDecoder().decode(DEVELOPMENT_KEY)).equalsIgnoreCase(key)
                || DEVELOPMENT_KEY.replace("=", "").equals(key)) {
            throw new IllegalArgumentException("请更换 AFV_CONFIG_ENCRYPTION_MASTER_KEY 开发占位密钥");
        }
        if (!enabled) {
            log.warn("配置凭据处于滚动升级阶段，新凭据将以明文保存");
        }
        try {
            return new CredentialCipher(key, enabled);
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("请配置 AFV_CONFIG_ENCRYPTION_MASTER_KEY，使用 openssl rand -base64 32 生成", invalid);
        }
    }
}

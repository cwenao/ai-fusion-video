package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.common.security.ssrf.OutboundPolicy;
import com.stonewu.fusion.config.ConfigSecurityConfiguration;
import com.stonewu.fusion.service.supervision.phase3a.Phase3aMediaSignalHelper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.*;

class Wave8ProviderGuardTests {
    @ParameterizedTest
    @ValueSource(strings = {"http://localhost:8080", "http://127.0.0.1", "http://127.1.2.3", "http://[::1]",
            "http://0.0.0.0", "http://example.local.", "mock://remote", "https://stub.example.org"})
    void allowlistCannotEnableMockProviders(String endpoint) {
        var environment = new MockEnvironment().withProperty("afv.security.outbound.allowlist",
                "127.0.0.0/8,::1/128,localhost,example.local,stub.example.org");
        var config = new ConfigSecurityConfiguration();
        assertThatThrownBy(() -> config.outboundPolicy(environment).resolve(endpoint)).isInstanceOf(OutboundPolicy.Denied.class);
        environment.setProperty("fusion.allow-mock-providers", "false");
        assertThatThrownBy(() -> config.outboundPolicy(environment).resolve(endpoint)).isInstanceOf(OutboundPolicy.Denied.class);
    }

    @Test
    void sandboxStillRequiresTheDeploymentAllowlist() {
        assertThat(OutboundPolicy.configured("127.0.0.1", "", true).resolve("http://127.0.0.1").addresses()).hasSize(1);
        assertThatThrownBy(() -> OutboundPolicy.configured("", "", true).resolve("http://127.0.0.1"))
                .isInstanceOf(OutboundPolicy.Denied.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "Summary: I: -16.0 LUFS", "Summary: Peak: -2.0 dBFS", "TPK: -3.2 -2.1"})
    void partialMetersNeverCountAsMeasured(String log) {
        var meter = new Phase3aMediaSignalHelper(null);
        assertThatThrownBy(() -> meter.parseEbur128Output(log)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void deterministicTermsCoverSpacingAndExtensionsWithoutMatchingOrdinaryDrama() {
        assertThat(HealthReviewBoundary.matches("雨停后她推开房门", "改善睡眠")).isFalse();
        for (var term : "降糖 降压 降脂 治疗 治愈 根治 抗癌 防癌 药效 临床疗效 保健功效 替代药物 滋补疗效 调理内分泌 改善睡眠 降·血糖".split(" ")) {
            assertThat(HealthReviewBoundary.matches(term, "改善睡眠")).as(term).isTrue();
        }
    }
}

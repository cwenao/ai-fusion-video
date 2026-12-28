package com.stonewu.fusion.service.supervision.phase5a;

import com.stonewu.fusion.service.generation.transport.GenerationProviderFailure;
import org.junit.jupiter.api.Test;
import java.io.IOException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.CompletableFuture;
import java.time.format.DateTimeFormatter;

import static org.assertj.core.api.Assertions.*;

class ProviderTrafficTests {
    private final Instant now = Instant.parse("2026-12-29T00:00:00Z");

    @Test
    void capsNumericAndAbsoluteDelaysIncludingOversizedDecimal() {
        var far = DateTimeFormatter.RFC_1123_DATE_TIME.format(now.plusSeconds(2147483647).atZone(ZoneOffset.UTC));
        for (String value : new String[]{"2147483647", "9".repeat(48), far}) {
            var failure = GenerationProviderFailure.http(429, "", value);
            assertThat(ProviderTraffic.retrySeconds(failure, now)).isEqualTo(300);
            assertThat(ProviderTraffic.retrySeconds(failure, now, 60)).isEqualTo(60);
            assertThat(ProviderTraffic.retrySeconds(failure, now, Integer.MAX_VALUE)).isEqualTo(600);
            var configured = new ProviderTraffic(60);
            configured.outcome(now, failure);
            assertThatThrownBy(() -> configured.check(now.plusSeconds(59))).isInstanceOf(ProviderTraffic.Deferred.class);
            configured.check(now.plusSeconds(60));
        }
    }

    @Test
    void onlyTheHalfOpenRequestMayReleaseItsOwnProbe() {
        var window = new ProviderTraffic();
        for (int i = 0; i < 3; i++) {
            window.outcome(now, new IOException());
        }
        window.acquire(now.plusSeconds(30), 1, 10, 10);
        CompletableFuture.runAsync(() -> window.outcome(now.plusSeconds(31), null)).join();
        assertThatThrownBy(() -> window.check(now.plusSeconds(32))).isInstanceOf(ProviderTraffic.Deferred.class);
        window.outcome(now.plusSeconds(33), null);
        window.check(now.plusSeconds(34));
    }

    @Test
    void lateResponsesNeverShortenActiveRetryOrProbe() {
        var window = new ProviderTraffic();
        window.outcome(now, GenerationProviderFailure.http(503, "", "240"));
        window.outcome(now.plusSeconds(1), new IOException());
        window.outcome(now.plusSeconds(2), GenerationProviderFailure.http(429, "", "10"));
        window.outcome(now.plusSeconds(3), null);
        assertThatThrownBy(() -> window.check(now.plusSeconds(239))).isInstanceOf(ProviderTraffic.Deferred.class);
        window.check(now.plusSeconds(240));

        var probe = new ProviderTraffic();
        for (int i = 0; i < 3; i++) {
            probe.outcome(now, new IOException());
        }
        probe.acquire(now.plusSeconds(30), 1, 10, 10);
        probe.outcome(now.plusSeconds(31), new IOException());
        assertThatThrownBy(() -> probe.check(now.plusSeconds(149))).isInstanceOf(ProviderTraffic.Deferred.class);
        probe.check(now.plusSeconds(150));
    }
}

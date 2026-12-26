package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.service.supervision.kernel.EpisodeScheduleCircuitBreakerService;
import com.stonewu.fusion.service.supervision.kernel.EpisodeScheduleCircuitBreakerService.Branch;
import com.stonewu.fusion.service.supervision.kernel.EpisodeScheduleCircuitBreakerService.Plan;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

class EpisodeScheduleBoundsTests {
    @Test
    void longestLegalSerialPlanIncludesBothBuffersWithoutNanosecondOverflow() {
        long duration = Duration.ofDays(90).toMillis();
        var branches = IntStream.range(0, 512).mapToObj(i -> new Branch("shot-" + i,
                i == 0 ? List.of() : List.of("shot-" + (i - 1)), List.of(duration), duration)).toList();
        var now = LocalDateTime.of(2026, 12, 26, 0, 0);
        var deadline = now.plusDays(92340);
        var forecast = new EpisodeScheduleCircuitBreakerService()
                .evaluate(new Plan(deadline, .99, duration, duration, branches), now);
        assertThat(forecast.completion()).isEqualTo(deadline);
        assertThat(forecast.latestStartAt().get("shot-0")).isEqualTo(now);
        assertThat(forecast.breach()).isFalse();
    }
}

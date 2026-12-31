package com.stonewu.fusion.service.supervision;

import org.springframework.context.ApplicationEventPublisher;
import com.stonewu.fusion.mapper.supervision.ChargeReservationMapper;
import com.stonewu.fusion.service.supervision.kernel.BurnRateBreaker;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class BurnRateBreakerTests {
    @Test
    void independentLimitsAllowExactBalanceAndRejectAnExtraUnit() {
        var ledger = mock(ChargeReservationMapper.class);
        var breaker = new BurnRateBreaker(ledger, new BurnRateBreaker.Limits(100L, Map.of(1L, 10L)),
                mock(ApplicationEventPublisher.class));
        when(ledger.hourlyUnits(null, "queued")).thenReturn(70L);
        when(ledger.hourlyUnits(1L, "queued")).thenReturn(9L);
        breaker.admit(1, 1, "queued");
        breaker.admit(2, 30, "queued");
        assertThatThrownBy(() -> breaker.admit(1, 2, "queued")).extracting("errorCode")
                .isEqualTo("BURN_RATE_BREAKER_TRIPPED");
        assertThatThrownBy(() -> breaker.admit(2, 31, "queued")).extracting("errorCode")
                .isEqualTo("BURN_RATE_BREAKER_TRIPPED");
    }
}

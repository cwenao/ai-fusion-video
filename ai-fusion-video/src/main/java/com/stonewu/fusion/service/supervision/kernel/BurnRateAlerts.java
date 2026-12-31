package com.stonewu.fusion.service.supervision.kernel;

import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
import com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
@RequiredArgsConstructor
public class BurnRateAlerts {
    private final ReactiveEventOutboxService outbox;

    // 预占被拒绝时业务事务会回滚。等原事务释放调度锁后，独立登记告警和事件游标。
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMPLETION)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void persist(BurnRateBreaker.Tripped alert) {
        outbox.publishEvent(alert.project(), null, Phase2bEventTypes.CROSS_EPISODE_CIRCUIT_TRIPPED,
                "project", alert.project(), Map.of("reason", "BURN_RATE_BREAKER_TRIPPED",
                        "scope", alert.scope(), "spent", alert.spent(),
                        "quote", alert.quote(), "hourlyLimit", alert.limit(), "windowMinutes", 60));
    }
}

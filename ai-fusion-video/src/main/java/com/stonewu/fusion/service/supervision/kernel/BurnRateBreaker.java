package com.stonewu.fusion.service.supervision.kernel;

import org.springframework.context.ApplicationEventPublisher;
import com.stonewu.fusion.mapper.supervision.ChargeReservationMapper;
import com.stonewu.fusion.service.supervision.SupervisionException;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Component
@EnableConfigurationProperties(BurnRateBreaker.Limits.class)
@RequiredArgsConstructor
public class BurnRateBreaker {
    @ConfigurationProperties("afv.burn-rate")
    public record Limits(Long hourlyUnits, Map<Long, Long> projects) {
        public Limits {
            projects = projects == null ? Map.of() : Map.copyOf(projects);
        }
    }

    private final ChargeReservationMapper ledger;
    private final Limits limits;
    private final ApplicationEventPublisher events;

    public record Watermark(long projectUnits, Long projectLimit, Long globalLimit, boolean tripped) {
    }

    public Watermark status(long project) {
        long units = ledger.hourlyUnits(project, null);
        Long local = limits.projects().get(project);
        Long global = limits.hourlyUnits();
        return new Watermark(units, local, global, local != null && units >= local
                || global != null && ledger.hourlyUnits(null, null) >= global);
    }

    record Tripped(long project, String scope, long spent, int quote, long limit) {
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void admit(long project, int quote, String exclude) {
        Long local = limits.projects().get(project);
        if (local == null && limits.hourlyUnits() == null) {
            return;
        }
        ledger.lockHourlyWindow();
        check(project, quote, exclude, null, limits.hourlyUnits());
        check(project, quote, exclude, project, local);
    }

    private void check(long project, int quote, String exclude, Long scope, Long limit) {
        if (limit == null) {
            return;
        }
        long spent = ledger.hourlyUnits(scope, exclude);
        if (limit < spent || quote > limit - spent) {
            String level = scope == null ? "GLOBAL" : "PROJECT";
            events.publishEvent(new Tripped(project, level, spent, quote, limit));
            log.warn("BURN_RATE_BREAKER_TRIPPED project={} scope={} spent={} quote={} limit={}",
                    project, level, spent, quote, limit);
            throw new SupervisionException(409, "BURN_RATE_BREAKER_TRIPPED", "近一小时用量超限，请稍后再提交",
                    Map.of("scope", level, "hourlyLimit", limit));
        }
    }
}

package com.stonewu.fusion.service.supervision.phase5a;

import com.stonewu.fusion.service.generation.transport.GenerationProviderFailure;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayDeque;

/** 单个渠道的滚动分钟配额与半开探针。窗口互斥只覆盖计数，不持锁调用网络。 */
public final class ProviderTraffic {
    public static class Deferred extends RuntimeException {
        public final int seconds;

        public Deferred(int seconds) {
            super("渠道繁忙，已延后执行");
            this.seconds = seconds;
        }
    }

    private record Use(Instant at, int tokens) {
    }

    private final ArrayDeque<Use> requests = new ArrayDeque<>();
    private long used;
    private int failures;
    private Instant blocked = Instant.MIN;

    public static int retrySeconds(Throwable error, Instant now) {
        var response = GenerationProviderFailure.find(error);
        if (response == null || response.httpStatus() != 429 && response.httpStatus() != 503) {
            return 0;
        }
        String header = response.retryAfter();
        if (header == null) {
            return 5;
        }
        try {
            if (header.strip().matches("[0-9]+")) {
                return (int) Math.clamp(Long.parseLong(header.strip()), 1, Integer.MAX_VALUE);
            }
            var until = ZonedDateTime.parse(header.strip(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
            return seconds(now, until);
        } catch (DateTimeParseException | NumberFormatException invalid) {
            return 5;
        }
    }

    private static int seconds(Instant now, Instant until) {
        return (int) Math.clamp(Duration.between(now, until).plusNanos(999999999).getSeconds(), 1, Integer.MAX_VALUE);
    }

    public synchronized void check(Instant now) {
        if (blocked.isAfter(now)) {
            throw new Deferred(seconds(now, blocked));
        }
    }

    public synchronized void acquire(Instant now, int tokens, int rpm, int tpm) {
        check(now);
        if (rpm < 1 || tpm < 1) {
            throw new IllegalArgumentException("渠道限额须为正整数");
        }
        while (!requests.isEmpty() && !requests.getFirst().at().plusSeconds(60).isAfter(now)) {
            used -= requests.removeFirst().tokens();
        }
        if (tokens > tpm) {
            throw new IllegalArgumentException("请求超过渠道每分钟额度，请缩短输入");
        }
        long balance = used + tokens;
        int count = requests.size() + 1;
        if (count > rpm || balance > tpm) {
            for (var use : requests) {
                balance -= use.tokens();
                if (--count <= rpm && balance <= tpm) {
                    throw new Deferred(seconds(now, use.at().plusSeconds(60)));
                }
            }
        }
        if (failures >= 3) {
            blocked = now.plusSeconds(120);
        }
        used += tokens;
        requests.addLast(new Use(now, tokens));
    }

    public synchronized void outcome(Instant now, Throwable error) {
        if (error == null) {
            if (failures >= 3) {
                blocked = Instant.MIN;
            }
            failures = 0;
            return;
        }
        int delay = retrySeconds(error, now);
        if (++failures >= 3) {
            delay = Math.max(delay, 30);
        }
        blocked = now.plusSeconds(delay);
    }
}

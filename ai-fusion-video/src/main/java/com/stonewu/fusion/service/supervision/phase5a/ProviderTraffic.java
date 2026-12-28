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
    public static final int DEFAULT_MAX_SECONDS = 300;
    public static final String RETRY_LIMIT = "${afv.generation.max-retry-after-seconds:" + DEFAULT_MAX_SECONDS + "}";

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
    private Instant probeUntil = Instant.MIN;
    private long probeOwner;
    private final int maxSeconds;

    public ProviderTraffic() {
        this(DEFAULT_MAX_SECONDS);
    }

    public ProviderTraffic(int maxSeconds) {
        this.maxSeconds = maxSeconds;
    }

    public static int retrySeconds(Throwable error, Instant now) {
        return retrySeconds(error, now, DEFAULT_MAX_SECONDS);
    }

    public static int retrySeconds(Throwable error, Instant now, int configuredMax) {
        var response = GenerationProviderFailure.find(error);
        if (response == null || response.httpStatus() != 429 && response.httpStatus() != 503) {
            return 0;
        }
        int limit = Math.clamp(configuredMax, 1, 600);
        if (response.retryAfter() == null) {
            return Math.min(5, limit);
        }
        String header = response.retryAfter().strip();
        if (header.matches("[0-9]+")) {
            // 累加至上限即停止，避免超长十进制溢出后变成短退避。
            int value = 0;
            for (int i = 0; i < header.length() && value < limit; i++) {
                value = value * 10 + (header.charAt(i) - '0');
            }
            return Math.clamp(value, 1, limit);
        }
        try {
            var until = ZonedDateTime.parse(header, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
            return Math.min(seconds(now, until), limit);
        } catch (DateTimeParseException invalid) {
            return Math.min(5, limit);
        }
    }

    private static int seconds(Instant now, Instant until) {
        return (int) Math.clamp(Duration.between(now, until).plusNanos(999999999).getSeconds(), 1, Integer.MAX_VALUE);
    }

    public synchronized void check(Instant now) {
        Instant until = blocked.isAfter(probeUntil) ? blocked : probeUntil;
        if (until.isAfter(now)) {
            throw new Deferred(seconds(now, until));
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
            // 同一次提交或轮询在同一工作线程同步收发，只有探针自身可以提前结束半开期。
            probeOwner = Thread.currentThread().threadId();
            probeUntil = now.plusSeconds(120);
        }
        used += tokens;
        requests.addLast(new Use(now, tokens));
    }

    public synchronized void outcome(Instant now, Throwable error) {
        boolean probe = probeOwner == Thread.currentThread().threadId();
        if (probe) {
            probeOwner = 0;
        }
        if (error == null) {
            if (probe) {
                probeUntil = Instant.MIN;
            }
            if (probe || failures < 3) {
                failures = 0;
            }
            return;
        }
        int delay = retrySeconds(error, now, maxSeconds);
        failures = Math.min(3, failures + 1);
        if (failures >= 3) {
            delay = Math.max(delay, 30);
        }
        if (delay > 0) {
            Instant until = now.plusSeconds(delay);
            if (until.isAfter(blocked)) {
                blocked = until;
            }
        }
    }
}

package com.stonewu.fusion.service.supervision.kernel;

import com.stonewu.fusion.service.supervision.SupervisionException;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.*;

@Service
public class EpisodeScheduleCircuitBreakerService {
    public record Branch(String key, List<String> dependencies, List<Long> durationSamplesMs, long queueMs) {
    }

    public record Plan(LocalDateTime deadline, double confidence, long humanReviewBufferMs,
                       long masteringBufferMs, List<Branch> remaining) {
    }

    public record Forecast(LocalDateTime completion, Map<String, LocalDateTime> latestStartAt,
                           boolean breach, Map<String, Long> jointDurationMs) {
    }

    // 单段最多 90 天，512 个串行节点的排队、执行和两项缓冲之和仍可安全转换为纳秒。
    private static final long MAX_MS = 90L * 24 * 60 * 60 * 1000;

    private boolean invalid(long millis) {
        return millis < 0 || millis > MAX_MS;
    }

    private static final int SAMPLES = 4096;

    // 每个样本只抽取一次公共祖先。前向取汇合最大值，反向计算各任务到交付的剩余分布。
    public Forecast evaluate(Plan plan, LocalDateTime now) {
        if (plan == null || plan.deadline() == null || !(plan.confidence() > 0 && plan.confidence() <= 1)
                || invalid(plan.humanReviewBufferMs()) || invalid(plan.masteringBufferMs())
                || plan.remaining() == null || plan.remaining().size() > 512) {
            throw SupervisionException.invalid("请检查交期和置信度，单项缓冲应在 0 至 90 天之间");
        }
        var pending = new TreeMap<String, Branch>();
        for (var b : plan.remaining()) {
            if (b == null || b.key() == null || b.key().isBlank() || pending.put(b.key(), b) != null
                    || b.dependencies() == null || b.durationSamplesMs() == null || b.durationSamplesMs().isEmpty()
                    || b.durationSamplesMs().stream().anyMatch(t -> t == null || invalid(t)) || invalid(b.queueMs())) {
                throw SupervisionException.invalid("请检查任务及依赖，排队与单次耗时应在 0 至 90 天之间");
            }
        }
        var order = new ArrayList<Branch>();
        var index = new HashMap<String, Integer>();
        while (!pending.isEmpty()) {
            var next = pending.values().stream().filter(b -> index.keySet().containsAll(b.dependencies()))
                    .findFirst().orElseThrow(() -> SupervisionException.invalid("任务依赖缺失或成环"));
            index.put(next.key(), order.size());
            order.add(pending.remove(next.key()));
        }
        int n = order.size();
        int[][] dependencies = order.stream().map(b -> b.dependencies().stream()
                .mapToInt(index::get).toArray()).toArray(int[][]::new);
        long[][] remaining = new long[n][SAMPLES];
        long[] total = new long[SAMPLES];
        var random = new Random(62021L);
        for (int sample = 0; sample < SAMPLES; sample++) {
            long[] finish = new long[n];
            long[] cost = new long[n];
            for (int i = 0; i < n; i++) {
                Branch branch = order.get(i);
                var times = branch.durationSamplesMs();
                cost[i] = Math.addExact(branch.queueMs(), times.get(random.nextInt(times.size())));
                long start = 0;
                for (int predecessor : dependencies[i]) {
                    start = Math.max(start, finish[predecessor]);
                }
                finish[i] = Math.addExact(start, cost[i]);
                total[sample] = Math.max(total[sample], finish[i]);
            }
            for (int i = n - 1; i >= 0; i--) {
                remaining[i][sample] = Math.addExact(remaining[i][sample], cost[i]);
                for (int predecessor : dependencies[i]) {
                    remaining[predecessor][sample] = Math.max(remaining[predecessor][sample], remaining[i][sample]);
                }
            }
        }
        int quantile = (int) Math.ceil(plan.confidence() * SAMPLES) - 1;
        long buffer = Math.addExact(plan.humanReviewBufferMs(), plan.masteringBufferMs());
        Arrays.sort(total);
        var completion = now.plusNanos(Math.multiplyExact(Math.addExact(buffer, total[quantile]), 1000000L));
        var latest = new LinkedHashMap<String, LocalDateTime>();
        for (int i = 0; i < n; i++) {
            Arrays.sort(remaining[i]);
            long duration = Math.addExact(buffer, remaining[i][quantile]);
            latest.put(order.get(i).key(), plan.deadline().minusNanos(Math.multiplyExact(duration, 1000000L)));
        }
        return new Forecast(completion, latest, completion.isAfter(plan.deadline())
                || latest.values().stream().anyMatch(now::isAfter), Map.of(
                        "p50", buffer + total[(int) Math.ceil(0.50 * SAMPLES) - 1],
                        "p90", buffer + total[(int) Math.ceil(0.90 * SAMPLES) - 1],
                        "p95", buffer + total[(int) Math.ceil(0.95 * SAMPLES) - 1]));
    }
}

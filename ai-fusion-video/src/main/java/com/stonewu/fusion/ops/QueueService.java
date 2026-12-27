package com.stonewu.fusion.ops;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.Assert;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.ToLongFunction;

@Service
public class QueueService {
    private final QueueMapper mapper;
    private final OpsRedactor redactor;
    private final int threshold;

    public QueueService(QueueMapper mapper, OpsRedactor redactor,
                        @Value("${afv.ops.submission-stalled-seconds}") int threshold) {
        Assert.isTrue(threshold > 0, "受理卡滞阈值必须为正数");
        this.mapper = mapper;
        this.redactor = redactor;
        this.threshold = threshold;
    }

    @Transactional(readOnly = true, timeout = 5)
    public QueueSummary snapshot(QueueSummary.Health health) {
        String checkedAt = Instant.now().toString();
        var queues = new QueueSummary.Queues(media(), remote(), submissions(), outbox(), mapper.events());
        var errors = mapper.recentErrors().stream().map(row -> new QueueSummary.RecentError(
                row.source(), row.jobId(), row.state(), redactor.clean(row.code()), redactor.clean(row.message()),
                row.occurredAt().toInstant(ZoneOffset.UTC).toString())).toList();
        return new QueueSummary("1.0", checkedAt, "ai-fusion-video", health, queues, errors);
    }

    private QueueSummary.Media media() {
        var rows = mapper.media();
        Map<String, Long> statuses = new TreeMap<>();
        Map<String, Map<String, Long>> kinds = new TreeMap<>();
        for (var row : rows) {
            statuses.merge(row.state(), count(row.total()), Math::addExact);
            kinds.computeIfAbsent(row.kind(), ignored -> new TreeMap<>()).put(row.state(), count(row.total()));
        }
        return new QueueSummary.Media(sum(rows, QueueMapper.MediaRow::total), statuses, kinds,
                sum(rows, QueueMapper.MediaRow::errors), sum(rows, QueueMapper.MediaRow::expired),
                sum(rows, QueueMapper.MediaRow::timedOut));
    }

    private QueueSummary.Remote remote() {
        var rows = mapper.remote();
        Map<String, Long> states = new TreeMap<>();
        rows.forEach(row -> states.put(row.state(), count(row.total())));
        return new QueueSummary.Remote(sum(rows, QueueMapper.RemoteRow::total), states,
                sum(rows, QueueMapper.RemoteRow::held), sum(rows, QueueMapper.RemoteRow::timedOut),
                sum(rows, QueueMapper.RemoteRow::expired), sum(rows, QueueMapper.RemoteRow::activeErrors),
                sum(rows, QueueMapper.RemoteRow::allErrors));
    }

    private QueueSummary.Submission submissions() {
        var rows = mapper.submissions(threshold);
        Map<String, Long> states = new TreeMap<>();
        rows.forEach(row -> states.put(row.state(), count(row.total())));
        return new QueueSummary.Submission(sum(rows, QueueMapper.SubmissionRow::total), states,
                sum(rows, QueueMapper.SubmissionRow::stalled), threshold);
    }

    private QueueSummary.Outbox outbox() {
        var rows = mapper.outbox();
        Map<String, Long> states = new TreeMap<>();
        rows.forEach(row -> states.put(row.state(), count(row.total())));
        return new QueueSummary.Outbox(sum(rows, QueueMapper.OutboxRow::total), states,
                states.getOrDefault("PENDING", 0L), sum(rows, QueueMapper.OutboxRow::retried),
                sum(rows, QueueMapper.OutboxRow::overdue));
    }

    private static long count(long value) {
        return Math.max(0, value);
    }

    private static <T> long sum(List<T> rows, ToLongFunction<T> field) {
        return rows.stream().mapToLong(field).map(QueueService::count).reduce(0, Math::addExact);
    }
}

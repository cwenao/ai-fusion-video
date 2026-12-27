package com.stonewu.fusion.ops;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface QueueMapper {
    record MediaRow(String kind, String state, long total, long errors, long expired, long timedOut) {
    }

    record RemoteRow(String state, long total, long held, long timedOut, long expired,
                     long activeErrors, long allErrors) {
    }

    record SubmissionRow(String state, long total, long stalled) {
    }

    record OutboxRow(String state, long total, long retried, long overdue) {
    }

    record ErrorRow(String source, String jobId, String state, String code, String message, LocalDateTime occurredAt) {
    }

    List<MediaRow> media();

    List<RemoteRow> remote();

    List<SubmissionRow> submissions(@Param("threshold") int threshold);

    List<OutboxRow> outbox();

    QueueSummary.Events events();

    List<ErrorRow> recentErrors();
}

package com.stonewu.fusion.ops;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Map;

public record QueueSummary(
        @JsonProperty("schema_version") String schemaVersion,
        @JsonProperty("checked_at") String checkedAt,
        @JsonProperty("service") String service,
        @JsonProperty("health") Health health,
        @JsonProperty("queues") Queues queues,
        @JsonProperty("recent_errors") List<RecentError> recentErrors) {

    public record Health(@JsonProperty("status") String status,
                         @JsonProperty("database") String database,
                         @JsonProperty("redis") String redis) {
    }

    public record Queues(@JsonProperty("afv_media_job") Media media,
                         @JsonProperty("afv_remote_generation_job") Remote remote,
                         @JsonProperty("afv_generation_submission") Submission submission,
                         @JsonProperty("afv_async_outbox") Outbox outbox,
                         @JsonProperty("afv_event_outbox") Events events) {
    }

    public record Events(@JsonProperty("pending_count") long pendingCount,
                         @JsonProperty("dead_letter_count") long deadLetterCount,
                         @JsonProperty("oldest_undelivered_age_seconds") long oldestUndeliveredAgeSeconds) {
    }

    public record Media(@JsonProperty("total") long total,
                        @JsonProperty("by_status") Map<String, Long> byStatus,
                        @JsonProperty("by_kind_status") Map<String, Map<String, Long>> byKindStatus,
                        @JsonProperty("error_non_empty_count") long errors,
                        @JsonProperty("expired_lease_count") long expired,
                        @JsonProperty("timed_out_count") long timedOut) {
    }

    public record Remote(@JsonProperty("total") long total,
                         @JsonProperty("by_state") Map<String, Long> byState,
                         @JsonProperty("permit_held_count") long held,
                         @JsonProperty("timed_out_count") long timedOut,
                         @JsonProperty("expired_lease_count") long expired,
                         @JsonProperty("consecutive_errors_active_count") long activeErrors,
                         @JsonProperty("consecutive_errors_total_count") long allErrors) {
    }

    public record Submission(@JsonProperty("total") long total,
                             @JsonProperty("by_state") Map<String, Long> byState,
                             @JsonProperty("stalled_count") long stalled,
                             @JsonProperty("stalled_threshold_seconds") int threshold) {
    }

    public record Outbox(@JsonProperty("total") long total,
                         @JsonProperty("by_state") Map<String, Long> byState,
                         @JsonProperty("pending_count") long pending,
                         @JsonProperty("high_attempt_active_count") long retried,
                         @JsonProperty("overdue_pending_count") long overdue) {
    }

    public record RecentError(@JsonProperty("source_table") String sourceTable,
                              @JsonProperty("job_id") String jobId,
                              @JsonProperty("state") String state,
                              @JsonProperty("error_code") String errorCode,
                              @JsonProperty("message") String message,
                              @JsonProperty("occurred_at") String occurredAt) {
    }
}

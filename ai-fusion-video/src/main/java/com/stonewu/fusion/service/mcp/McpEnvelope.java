package com.stonewu.fusion.service.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.stonewu.fusion.service.canvas.CanvasJson;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

import java.util.List;
import java.util.Set;
import static com.stonewu.fusion.service.mcp.McpProjectTool.*;

final class McpEnvelope {
    private static final Set<McpProjectTool> AGGREGATES = Set.of(SCRIPT_BATCH_GET, ASSET_BATCH_GET,
            STORYBOARD_BATCH_GET, STORYBOARD_VIDEO_BATCH_GET, MEDIA_BATCH_GET, PROMPT_BATCH_GET,
            SCREENING_WORKSPACE_GET, PHASE5A_OVERVIEW_GET, PHASE5B_OVERVIEW_GET);
    private static final Set<String> FIELDS = Set.of("id", "kind", "version", "status", "state", "count", "total",
            "projectId", "runId", "shotId", "episodeId", "sceneId", "targetId", "targetKind", "targetVersion",
            "assetId", "assetItemId", "mediaId", "mediaResourceId", "parentId", "parentVersion", "decisionId",
            "dependencyDigest", "summaryRef", "digest", "passed", "gatePassed", "qcPassed", "verdict", "nextCursor",
            "page", "pageSize", "hasMore", "locked", "revision", "jobId", "manifestId", "summaryId");
    private static final Set<String> EVIDENCE = Set.of("missingGates", "targetKind", "targetId", "targetVersion",
            "expectedVersion", "currentVersion", "lockedVersion", "shotId", "episodeId", "decisionId",
            "dependencyDigest", "expectedDigest", "currentDigest", "resourceId", "resourceType", "version", "runId");

    private record State(String status, String reason, String action, int retryMs, int severity) {
    }

    private static State classify(String code, boolean error) {
        return switch (code) {
            case "FORMAL_ADMISSION_DENIED" -> new State("ACTION_REQUIRED", code, "COMPLETE_GATES", 0, 4);
            case "APPROVAL_EVIDENCE_STALE" -> new State("ACTION_REQUIRED", code, "RESUBMIT_EVIDENCE", 0, 4);
            case "TARGET_LOCKED", "VIDEO_LOCKED", "LOCKED_OVERWRITE_FORBIDDEN" -> new State("PENDING_HUMAN", code, "REQUEST_OVERRIDE", 0, 4);
            case "REQUEST_IN_PROGRESS", "RATE_LIMITED", "TOO_MANY_REQUESTS", "RETRYABLE_CONFLICT",
                 "TEMPORARILY_UNAVAILABLE" -> new State("RETRYABLE", code, "WAIT_ASYNC", 1500, 3);
            case "VERSION_CONFLICT", "LEASE_CONFLICT", "STALE_EPOCH_SUPERSEDED", "STALE_ATTEMPT_SUPERSEDED",
                 "ROUTING_PLAN_STALE" -> new State("ACTION_REQUIRED", code, "RECHECKOUT", 0, 4);
            case "SELF_HEAL_REQUIRED", "RETRY_ALLOWED" -> new State("ACTION_REQUIRED", code, "SELF_HEAL", 0, 4);
            case "HUMAN_APPROVAL_REQUIRED", "FROZEN_UNKNOWN_CHARGE", "BUDGET_EXCEEDED", "DISPATCH_GUARD_ACTIVE",
                 "QUOTE_UNBOUNDED", "SCHEDULE_DEADLINE_BREACH", "UNKNOWN", "UNKNOWN_SUBMISSION", "HELD", "PAUSED",
                 "NEEDS_REVIEW", "ESCALATED_TO_HUMAN", "PENDING", "PENDING_HUMAN", "COMMON_CAUSE", "HALTED",
                 "TIER_BLOCKED", "HUMAN_REVIEW", "LIMIT_REACHED", "REWORK_LIMIT", "REVIEW_INCOMPLETE" ->
                    new State("PENDING_HUMAN", code, "HUMAN_REVIEW", 0, 5);
            case "DEGRADED", "PARTIAL", "PARTIAL_FAILURE", "DEGRADED_SUCCESS" ->
                    new State("ACTION_REQUIRED", code, "HUMAN_REVIEW", 0, 3);
            case "FAILED", "ERROR", "REVOKED", "CANCELLED", "CANCELED", "EXHAUSTED_ESCALATED", "NO_OUTPUT", "FAIL", "REJECTED", "ABORTED", "TIMED_OUT",
                 "INTERNAL_ERROR", "ACCESS_DENIED", "BLOCKED", "EXPIRED" -> new State("FAILED", code, "ABORT", 0, 6);
            case "GATE_FAILED", "QC_FAILED" -> new State("ACTION_REQUIRED", code, "COMPLETE_GATES", 0, 3);
            case "QUEUED", "RUNNING", "IN_PROGRESS", "SUBMITTING", "PROCESSING", "REVIEWING" ->
                    new State("IN_PROGRESS", code, "WAIT_ASYNC", 0, 1);
            default -> error ? new State("FAILED", code, "FIX_INPUT", 0, 6)
                    : new State("DONE", "OK", "DONE", 0, 0);
        };
    }

    private static State inspect(JsonNode node, State state) {
        if (node.isArray()) {
            for (var item : node) {
                state = inspect(item, state);
            }
        } else if (node.isObject()) {
            for (var field : node.properties()) {
                var value = field.getValue();
                boolean failed = value.isBoolean() && !value.asBoolean() || value.isIntegralNumber() && value.asInt() == 0;
                String code = switch (field.getKey()) {
                    case "status", "verdict" -> value.asText();
                    case "passed", "gatePassed" -> failed ? "GATE_FAILED" : "";
                    case "qcPassed" -> failed ? "QC_FAILED" : "";
                    case "terminal" -> failed ? "IN_PROGRESS" : "";
                    default -> "";
                };
                if (!code.isEmpty()) {
                    var candidate = classify(code, false);
                    if (candidate.severity() > state.severity()) {
                        state = candidate;
                    }
                }
                if (value.isContainerNode()) {
                    state = inspect(value, state);
                }
            }
        }
        return state;
    }

    private static ObjectNode project(JsonNode source, int depth) {
        var result = JsonNodeFactory.instance.objectNode();
        for (var field : source.properties()) {
            var value = field.getValue();
            String key = field.getKey();
            if (FIELDS.contains(key) && value.isValueNode()) {
                result.set(key, value);
            } else if (depth > 0 && value.isArray()) {
                result.put(key + "Count", value.size());
                var rows = result.putArray(key);
                for (int i = 0; i < Math.min(value.size(), 25); i++) {
                    var item = project(value.get(i), depth - 1);
                    if (!item.isEmpty()) {
                        rows.add(item);
                    }
                }
                if (rows.isEmpty()) {
                    result.remove(key);
                }
            } else if (depth > 0 && value.isObject()) {
                var item = project(value, depth - 1);
                if (!item.isEmpty()) {
                    result.set(key, item);
                }
            }
        }
        return result;
    }

    static CallToolResult build(CanvasJson json, McpProjectTool tool, ObjectNode value, boolean error,
                                boolean compact, ObjectNode args) {
        var data = value.path("data");
        var state = error ? classify(value.at("/error/code").asText(), true) : inspect(data, classify("", false));
        value.put("status", state.status()).put("reason", state.reason()).put("nextAction", state.action())
                .put("retryable", state.retryMs() > 0).put("retryAfterMs", state.retryMs());
        var refs = value.putArray("evidenceRefs");
        if (state.severity() > 1) {
            var proof = value.objectNode();
            for (var node : List.of(args, data, value.at("/error/details"))) {
                for (String field : EVIDENCE) {
                    if (node.hasNonNull(field)) {
                        proof.set(field, node.get(field));
                    }
                }
            }
            if (!proof.isEmpty()) {
                refs.add(proof);
            }
        }
        if (compact && !error && AGGREGATES.contains(tool)) {
            value.set("data", project(data, 3).put("digest", json.hash(data)));
        }
        var builder = CallToolResult.builder().isError(error).structuredContent(value);
        return compact ? builder.content(List.of()).build() : builder.addTextContent(json.write(value)).build();
    }
}

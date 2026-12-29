package com.stonewu.fusion.service.supervision;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.entity.supervision.DecisionInboxEntity;
import java.util.*;

public record DecisionRisk(int tier, long costImpact, int affectedCount, Long slackSeconds) {
    public static final Comparator<DecisionRisk> ORDER = Comparator.comparingInt(DecisionRisk::tier)
            .thenComparing(Comparator.comparingLong(DecisionRisk::costImpact).reversed())
            .thenComparing(Comparator.comparingInt(DecisionRisk::affectedCount).reversed())
            .thenComparing(DecisionRisk::slackSeconds, Comparator.nullsLast(Long::compare));

    public static DecisionRisk of(DecisionInboxEntity row, JsonNode data, int count, Long slack, String state) {
        String codes = row.getCategory() + " " + data.path("faultCode").asText() + " "
                + data.path("errorCode").asText() + " " + data.path("status").asText();
        int tier = codes.contains("COMPLIANCE_VETO") || codes.contains("CSO_VETO") || codes.contains("LEGAL_BLOCK") || codes.contains("COMPLIANCE_REVIEW") || codes.contains("CSO_REVIEW")
                ? 0 : codes.contains("FROZEN_UNKNOWN_CHARGE") ? 1
                : codes.contains("DEGRADED") || grade(data).equals("DEGRADED") ? 2 : "ESCALATED".equals(state) ? 3 : 4;
        long amount = data.path("costImpact").asLong(data.path("potentialLossUnits")
                .asLong(Objects.requireNonNullElse(row.getRequestedBudgetUnits(), 0)));
        return new DecisionRisk(tier, Math.max(0, amount), Math.max(count, data.path("affectedShotIds").size()), slack);
    }

    public static String grade(JsonNode data) {
        String grade = data.path("evidenceGrade").asText("UNKNOWN");
        return grade.contains("DEGRADED") ? "DEGRADED" : grade;
    }

    public static String cause(DecisionInboxEntity row, JsonNode data) {
        for (String name : List.of("rootCause", "faultCode", "errorCode", "conflictSource", "upstreamDigest", "runId")) {
            if (!data.path(name).asText().isBlank()) {
                return row.getCategory() + ":" + OverrideRedaction.clean(data.get(name).asText());
            }
        }
        return row.getCategory() + ":" + Objects.requireNonNullElse(row.getDependencyDigest(), "decision-" + row.getId());
    }

    public static JsonNode sanitize(JsonNode node) {
        if (node instanceof ObjectNode obj) {
            var fields = obj.fields();
            while (fields.hasNext()) {
                var field = fields.next();
                if (field.getKey().matches("(?i).*(token|secret|password|credential|api.?key|authorization).*")) {
                    fields.remove();
                }
            }
        }
        node.forEach(DecisionRisk::sanitize);
        return node;
    }
}

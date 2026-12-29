package com.stonewu.fusion.service.mcp;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static com.stonewu.fusion.dto.supervision.phase5b.Phase5b.*;

final class McpProjectPhase5bSchemas {
    private static final Map<String, Object> ID = Map.of("type", "string", "pattern", "^[1-9][0-9]{0,18}$");
    private static final Map<String, Object> TEXT = Map.of("type", "string", "minLength", 1, "maxLength", 64);

    private McpProjectPhase5bSchemas() {
    }

    static boolean handles(McpProjectTool tool) {
        return switch (tool) {
            case ATTENTION_TRIAGE_BUILD, ATTENTION_TRIAGE_DECIDE, CANVAS_REDLINE_TO_PRESCRIPTION,
                 STUDIO_IP_VAULT_PROMOTE, STUDIO_IP_VAULT_FORK, SEASON_CANON_HANDOVER, PHASE5B_OVERVIEW_GET,
                 CRITIQUE_RULE_QUERY, CRITIQUE_RULE_DRAFT -> true;
            default -> false;
        };
    }

    static Map<String, Object> buildSchema(McpProjectTool tool, Map<String, Object> params, List<String> required) {
        if (tool.write) {
            params.put("holderId", Map.of("type", "string", "minLength", 1, "maxLength", 128));
            params.put("dispatchId", Map.of("type", "string", "minLength", 1, "maxLength", 128));
        }
        switch (tool) {
            case CRITIQUE_RULE_QUERY -> {
                params.put("action", Map.of("type", "string", "enum", List.of("LIST", "GET", "REPLAY", "COMPLIANCE_STATS")));
                params.put("ruleId", ID);
                params.put("episodeId", ID);
                params.put("characterId", ID);
                required.add("action");
            }
            case CRITIQUE_RULE_DRAFT -> {
                params.put("sourceKind", Map.of("type", "string", "enum", List.of("CANVAS_REDLINE", "SCREENING_NOTE")));
                params.put("sourceId", ID);
                params.put("constraintText", Map.of("type", "string", "minLength", 1));
                for (var name : List.of("positiveExamples", "negativeExamples")) {
                    params.put(name, Map.of("type", "array", "minItems", 1, "items", Map.of("type", "string")));
                }
                for (var name : List.of("characterIds", "sceneIds")) {
                    params.put(name, Map.of("type", "array", "items", ID, "uniqueItems", true));
                }
                params.put("effectiveFromEpisode", Map.of("type", "integer", "minimum", 1));
                params.put("effectiveToEpisode", Map.of("type", "integer", "minimum", 1));
                params.put("priorityTier", Map.of("type", "string", "enum",
                        List.of("HARD_COMPLIANCE", "CANON_FACT", "STYLE_PREFERENCE")));
                params.put("priorityWeight", Map.of("type", "integer"));
                params.put("conflictGroupKey", Map.of("type", "string", "maxLength", 96));
                required.addAll(List.of("sourceKind", "sourceId", "constraintText", "positiveExamples",
                        "negativeExamples", "characterIds", "sceneIds", "effectiveFromEpisode", "effectiveToEpisode"));
            }
            case PHASE5B_OVERVIEW_GET -> params.put("episodeId", ID);
            case ATTENTION_TRIAGE_BUILD -> {
                params.put("episodeId", ID);
                required.add("episodeId");
            }
            case ATTENTION_TRIAGE_DECIDE -> {
                params.put("episodeId", ID);
                params.put("previewId", ID);
                params.put("revision", TEXT);
                params.put("decision", choice(Decision.values()));
                params.put("humanAction", Map.of("type", "boolean"));
                required.addAll(List.of("episodeId", "revision", "decision"));
            }
            case CANVAS_REDLINE_TO_PRESCRIPTION -> {
                params.put("overrideToken", Map.of("type", "string", "minLength", 1, "maxLength", 128));
                params.put("episodeId", ID);
                params.put("previewId", ID);
                params.put("frameTimeMs", Map.of("type", "integer", "minimum", 0, "maximum", 2147483647));
                params.put("box", Map.of("type", "array", "minItems", 4, "maxItems", 4,
                        "items", Map.of("type", "number", "minimum", 0, "maximum", 1)));
                params.put("defect", choice(Defect.values()));
                required.addAll(List.of("episodeId", "previewId", "frameTimeMs", "box", "defect"));
            }
            case STUDIO_IP_VAULT_PROMOTE -> {
                params.put("assetCategory", choice(Category.values()));
                params.put("sourceAssetId", ID);
                params.put("title", Map.of("type", "string", "minLength", 1, "maxLength", 160));
                params.put("vaultCode", Map.of("type", "string", "pattern", "^[A-Za-z0-9_-]{1,64}$"));
                params.put("genreTags", Map.of("type", "array", "items", TEXT, "maxItems", 20));
                required.addAll(List.of("assetCategory", "sourceAssetId", "title", "vaultCode"));
            }
            case STUDIO_IP_VAULT_FORK -> {
                params.put("vaultItemId", ID);
                params.put("targetId", ID);
                params.put("voiceShotId", ID);
                params.put("targetShotIds", Map.of("type", "array", "items", ID, "minItems", 3,
                        "maxItems", 10, "uniqueItems", true));
                required.addAll(List.of("vaultItemId", "targetId"));
            }
            case SEASON_CANON_HANDOVER -> {
                params.put("sourceProjectId", ID);
                params.put("sourceFinalEpisodeId", ID);
                params.put("targetEntryEpisodeId", ID);
                params.put("targetBindings", Map.of("type", "object", "additionalProperties", TEXT));
                required.addAll(List.of("sourceProjectId", "sourceFinalEpisodeId", "targetEntryEpisodeId"));
            }
            default -> throw new IllegalArgumentException(tool.name());
        }
        return Map.of("type", "object", "properties", params, "required", required, "additionalProperties", false);
    }

    private static Map<String, Object> choice(Enum<?>[] choices) {
        return Map.of("type", "string", "enum", Arrays.stream(choices).map(Enum::name).toList());
    }
}

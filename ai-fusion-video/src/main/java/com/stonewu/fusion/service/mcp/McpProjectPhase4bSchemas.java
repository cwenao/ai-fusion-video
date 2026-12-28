package com.stonewu.fusion.service.mcp;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Phase 4B 16 个新增 Fusion MCP 工具的独立 JSON Schema 定义模块。
 */
final class McpProjectPhase4bSchemas {
    private static final Map<String, Object> ID = pattern("^[1-9][0-9]{0,18}$");
    private static final Map<String, Object> MEDIA_ID = pattern(McpProjectToolSchemas.MEDIA_PATTERN);
    private static final Map<String, Object> TEXT = Map.of("type", "string");
    private static final Map<String, Object> BOOLEAN = Map.of("type", "boolean");
    private static final Map<String, Object> SHORT_TOKEN = Map.of("type", "string", "minLength", 1, "maxLength", 128);
    private static final Map<String, Object> STAGE_CODE = choice(
            "SCRIPT", "ASSET_ANCHOR", "SHOT_PLAN", "VIDEO_PROMPT",
            "VIDEO_SUBMIT", "SURGICAL_REPAIR", "MASTER_RELEASE");
    private static final Map<String, Object> OPTION_CODE = choice(
            "OPTION_A_SALVAGE", "OPTION_B_HERO_UPGRADE", "OPTION_C_WAIVER");
    private static final Map<String, Object> PLATFORM_PROFILE = choice(
            "DOUYIN_9X16", "HONGGUO_9X16", "KUAISHOU_9X16", "BILIBILI_16X9", "REELSHORT_9X16");

    private McpProjectPhase4bSchemas() {
    }

    static boolean handles(McpProjectTool tool) {
        return switch (tool) {
            case WORKBENCH_CHECKOUT, WORKBENCH_COMMIT_STAGE,
                 WORLD_STATE_DELTA_APPLY, WORLD_STATE_CONTINUITY_GATE,
                 GOLDEN_DRIFT_EVALUATE, DEAD_END_MEMORY_RECORD_OR_LIST,
                 EXECUTIVE_BRIEF_GENERATE_OR_GET, EXECUTIVE_BRIEF_CHOOSE_OPTION,
                 DIRECTOR_DIRECTIVE_DRY_RUN, DIRECTOR_DIRECTIVE_EXECUTE, DIRECTOR_DIRECTIVE_LIST,
                 RELEASE_SAFE_ZONE_PRECHECK, RELEASE_BUNDLE_PACKAGE,
                 RETENTION_TELEMETRY_INGEST, RETENTION_ATTRIBUTION_ANALYZE,
                 RETENTION_PLAYBOOK_RECOMMENDATIONS -> true;
            default -> false;
        };
    }

    static Map<String, Object> buildSchema(McpProjectTool tool, Map<String, Object> params, List<String> required) {
        switch (tool) {
            case WORKBENCH_CHECKOUT -> {
                required(params, required, "stageCode", STAGE_CODE);
                required(params, required, "scopeTargetKey", SHORT_TOKEN);
                required(params, required, "holderId", SHORT_TOKEN);
                params.put("runId", ID);
                params.put("dispatchId", SHORT_TOKEN);
                params.put("episodeNo", integer(1, 1000));
                params.put("tokenBudget", integer(400, 16000));
                params.put("maxBytes", integer(128, 64000));
                params.put("maxEstimatedTokens", integer(64, 16000));
                params.put("leaseTtlSeconds", integer(30, 3600));
            }
            case WORKBENCH_COMMIT_STAGE -> {
                required(params, required, "sessionId", ID);
                required(params, required, "holderId", SHORT_TOKEN);
                params.put("completedGateCodes", array(SHORT_TOKEN, 0, 16));
                params.put("gateCodes", array(SHORT_TOKEN, 0, 16));
                params.put("passedGateCodes", array(SHORT_TOKEN, 0, 16));
                params.put("abort", BOOLEAN);
                params.put("commitNote", Map.of("type", "string", "maxLength", 1000));
            }
            case WORLD_STATE_DELTA_APPLY -> {
                required(params, required, "episodeNo", integer(1, 1000));
                required(params, required, "entityKey", SHORT_TOKEN);
                params.put("entryLocationSceneCode", SHORT_TOKEN);
                params.put("entryActiveVariantId", ID);
                params.put("entryInjuryStateTag", SHORT_TOKEN);
                params.put("entryProps", array(SHORT_TOKEN, 0, 50));
                params.put("entryTimelineMarker", SHORT_TOKEN);
                params.put("variantSwitch", ID);
                params.put("injuryUpdate", SHORT_TOKEN);
                params.put("propAcquire", array(SHORT_TOKEN, 0, 50));
                params.put("propLose", array(SHORT_TOKEN, 0, 50));
                params.put("locationMove", SHORT_TOKEN);
                params.put("relationshipDelta", Map.of("type", "object"));
                params.put("timelineMarker", SHORT_TOKEN);
                params.put("lockExitSnapshot", BOOLEAN);
            }
            case WORLD_STATE_CONTINUITY_GATE -> {
                required(params, required, "fromEpisodeNo", integer(1, 999));
                required(params, required, "toEpisodeNo", integer(2, 1000));
            }
            case GOLDEN_DRIFT_EVALUATE -> {
                params.put("episodeId", ID);
                params.put("characterId", ID);
                required(params, required, "episodeNo", integer(1, 1000));
                params.put("baselineEpisodeNo", integer(1, 1000));
                params.put("baselineMediaId", MEDIA_ID);
                params.put("candidateMediaId", MEDIA_ID);
                params.put("identityFeatureDrift", number(0.0, 1.0));
                params.put("dialogueLines", array(TEXT, 0, 200));
                params.put("forbiddenPhrases", array(SHORT_TOKEN, 0, 64));
                params.put("circuitTripThreshold", number(0.1, 1.0));
                params.put("haltAutopilotOnTrip", Map.of("type", "boolean", "default", true,
                        "description", "仅控制评分超阈时是否停驾，泄密、换声、道具错位始终停驾"));
            }
            case DEAD_END_MEMORY_RECORD_OR_LIST -> {
                required(params, required, "action", choice("RECORD", "LIST"));
                params.put("scopeTargetKey", SHORT_TOKEN);
                params.put("stageCode", STAGE_CODE);
                params.put("signatureHash", Map.of("type", "string", "minLength", 8, "maxLength", 64));
                params.put("failedMutationSummary", Map.of("type", "string", "maxLength", 1000));
                params.put("rejectionCode", Map.of("type", "string", "maxLength", 64));
                params.put("avoidanceDirective", Map.of("type", "string", "maxLength", 1000));
                params.put("activeOnly", BOOLEAN);
            }
            case EXECUTIVE_BRIEF_GENERATE_OR_GET -> {
                required(params, required, "decisionId", ID);
                params.put("forceRegenerate", BOOLEAN);
            }
            case EXECUTIVE_BRIEF_CHOOSE_OPTION -> {
                required(params, required, "decisionId", ID);
                required(params, required, "selectedOptionCode", OPTION_CODE);
                params.put("note", Map.of("type", "string", "maxLength", 1000));
                params.put("overrideTtlMinutes", integer(5, 1440));
            }
            case DIRECTOR_DIRECTIVE_DRY_RUN -> {
                params.put("directiveCode", Map.of("type", "string", "minLength", 1, "maxLength", 96));
                params.put("rawDirectiveText", Map.of("type", "string", "maxLength", 2000));
                params.put("scopeSelector", Map.of("type", "object"));
                params.put("patchActions", Map.of("type", "object"));
            }
            case DIRECTOR_DIRECTIVE_EXECUTE -> {
                required(params, required, "directiveCode", Map.of("type", "string", "minLength", 1, "maxLength", 96));
                params.put("confirmBreakLocks", BOOLEAN);
                params.put("propagateDirty", BOOLEAN);
                params.put("executionNote", Map.of("type", "string", "maxLength", 1000));
            }
            case DIRECTOR_DIRECTIVE_LIST -> params.put("status", choice("ALL", "DRY_RUN_READY", "EXECUTED", "CANCELLED"));
            case RELEASE_SAFE_ZONE_PRECHECK -> {
                required(params, required, "episodeId", ID);
                required(params, required, "platformProfile", PLATFORM_PROFILE);
                required(params, required, "masterVideoMediaId", MEDIA_ID);
            }
            case RELEASE_BUNDLE_PACKAGE -> {
                required(params, required, "episodeId", ID);
                required(params, required, "platformProfile", PLATFORM_PROFILE);
                required(params, required, "masterVideoMediaId", MEDIA_ID);
                params.put("coverTitle", Map.of("type", "string", "maxLength", 64));
                params.put("coverBadgeText", Map.of("type", "string", "maxLength", 32));
                params.put("hookDurationSec", number(1.0, 10.0));
                params.put("sourceRunId", SHORT_TOKEN);
            }
            case RETENTION_TELEMETRY_INGEST -> {
                required(params, required, "episodeId", ID);
                required(params, required, "platformProfile", PLATFORM_PROFILE);
                required(params, required, "timecodeBuckets", array(object(properties(
                        "startMs", integer(0, 86_400_000),
                        "endMs", integer(1, 86_400_000),
                        "retentionPct", number(0.0, 100.0)), "startMs", "endMs", "retentionPct"), 1, 500));
                params.put("sampleViews", integer(0, 2_000_000_000));
                params.put("hook3sRetentionRate", number(0.0, 1.0));
                params.put("completionRate", number(0.0, 1.0));
                params.put("paywallConversionRate", number(0.0, 1.0));
            }
            case RETENTION_ATTRIBUTION_ANALYZE -> {
                params.put("telemetryId", ID);
                params.put("episodeId", ID);
                params.put("platformProfile", PLATFORM_PROFILE);
                params.put("shotRecipeBindings", Map.of("type", "object"));
                params.put("writeBackRecipeWeights", BOOLEAN);
            }
            case RETENTION_PLAYBOOK_RECOMMENDATIONS -> params.put("episodeId", ID);
            default -> throw new IllegalStateException("未处理的 Phase 4B 工具 Schema: " + tool);
        }
        if (tool.write) {
            params.putIfAbsent("holderId", SHORT_TOKEN);
            params.putIfAbsent("dispatchId", SHORT_TOKEN);
            params.putIfAbsent("overrideToken", SHORT_TOKEN);
        }
        return object(params, required.toArray(String[]::new));
    }

    private static void required(Map<String, Object> params, List<String> required, String name, Object schema) {
        params.put(name, schema);
        required.add(name);
    }

    private static Map<String, Object> object(Map<String, Object> properties, String... required) {
        return Map.of("type", "object", "properties", Map.copyOf(properties),
                "required", List.of(required), "additionalProperties", false);
    }

    private static Map<String, Object> array(Map<String, Object> items, int min, int max) {
        return Map.of("type", "array", "items", items, "minItems", min, "maxItems", max);
    }

    private static Map<String, Object> choice(String... values) {
        return Map.of("type", "string", "enum", List.of(values));
    }

    private static Map<String, Object> pattern(String value) {
        return Map.of("type", "string", "pattern", value);
    }

    private static Map<String, Object> integer(int min, int max) {
        return Map.of("type", "integer", "minimum", min, "maximum", max);
    }

    private static Map<String, Object> number(double min, double max) {
        return Map.of("type", "number", "minimum", min, "maximum", max);
    }

    private static Map<String, Object> properties(Object... pairs) {
        Map<String, Object> fields = new LinkedHashMap<>();
        for (int index = 0; index < pairs.length; index += 2) {
            fields.put((String) pairs[index], pairs[index + 1]);
        }
        return fields;
    }
}

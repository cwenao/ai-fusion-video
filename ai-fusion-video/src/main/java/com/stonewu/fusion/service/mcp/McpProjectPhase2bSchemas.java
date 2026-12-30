package com.stonewu.fusion.service.mcp;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Phase 2B 19 个新增 Fusion MCP 工具的独立 JSON Schema 定义模块
 */
final class McpProjectPhase2bSchemas {
    private static final Map<String, Object> ID = pattern("^[1-9][0-9]{0,18}$");
    private static final Map<String, Object> MEDIA_ID = pattern(McpProjectToolSchemas.MEDIA_PATTERN);
    private static final Map<String, Object> TEXT = Map.of("type", "string");
    private static final Map<String, Object> BOOLEAN = Map.of("type", "boolean");
    private static final Map<String, Object> SHORT_TOKEN = Map.of("type", "string", "minLength", 1, "maxLength", 128);
    private static final Map<String, Object> GOVERNANCE_TARGET_KIND = choice(
            "script", "scriptEpisode", "scriptScene", "asset", "assetItem",
            "storyboard", "storyboardEpisode", "storyboardScene", "shot");
    private static final Map<String, Object> ANCHOR_TYPE = choice(
            "CHARACTER_LOOKDEV", "SCENE_KEY_VISUAL", "ACTION_STORYBOARD", "VIDEO_PROMPT_VARIANT");
    private static final Map<String, Object> REPAIR_LEVEL = choice(
            "L1_TIMELINE_AUDIO_TRIM", "L2_ANCHORED_CONTROLLED_REGEN", "L3_UPSTREAM_LINEAGE_DIRTY");
    private static final Map<String, Object> EVENT_TYPE = choice(
            "EXTERNAL_DELIVERY_STATUS_CHANGED", "EXTERNAL_DELIVERY_ESCALATED",
            "RUN_STAGE_UPDATED", "REVIEW_REQUESTED", "GENERATION_COMPLETED", "CRITIC_SELF_HEAL_REQUIRED",
            "DECISION_RESOLVED", "TOURNAMENT_RESOLVED", "REPAIR_PRESCRIPTION_ISSUED", "LINEAGE_DIRTY_PROPAGATED",
            // === BEGIN PHASE 3A ===
            "RENDER_TERMINAL", "EPISODE_MASTER_RENDERED", "NARRATIVE_EPISTEMIC_BLOCKED", "STAGE_AXIS_CROSS_BLOCKED",
            // === END PHASE 3A ===
            // === BEGIN PHASE 3B ===
            "MODEL_ROUTE_DEGRADED", "AUTONOMY_AUTO_APPROVED", "TASTE_CALIBRATION_UPDATED",
            "CROSS_EPISODE_CIRCUIT_TRIPPED", "CROSS_EPISODE_CIRCUIT_RECOVERED",
            // === END PHASE 3B ===
            // === BEGIN PHASE 4B ===
            "WORKBENCH_STAGE_COMMITTED", "GOLDEN_DRIFT_CIRCUIT_TRIPPED",
            "EXECUTIVE_BRIEF_RESOLVED", "DIRECTOR_DIRECTIVE_EXECUTED", "RELEASE_BUNDLE_PACKAGED",
            // === END PHASE 4B ===
            // === BEGIN PHASE 4 UNIFIED ===
            "SUBSHOT_SURGERY_SPLICED", "TABLE_READ_APPROVED",
            // === END PHASE 4 UNIFIED ===
            // BEGIN PHASE 5A
            "DISPATCH_PLAN_SETTLED", "MEDIA_GENERATION_TERMINAL", "SCRIPT_IR_LOCKED_AND_DERIVED", "PROVIDER_GATEWAY_FAILOVER_OR_SANITIZED",
            // END PHASE 5A
            // BEGIN PHASE 5B
            "ATTENTION_TRIAGE_DECIDED", "SEASON_CANON_HANDOVER_COMPLETED");
            // END PHASE 5B

    private McpProjectPhase2bSchemas() {
    }

    static boolean handles(McpProjectTool tool) {
        return switch (tool) {
            case TOURNAMENT_CREATE, TOURNAMENT_CANDIDATE_SUBMIT, TOURNAMENT_RESOLVE, BUDGET_POOL_STATUS,
                 REPAIR_ANNOTATE_AND_COMPILE, REPAIR_PRESCRIPTION_LIST, REPAIR_PRESCRIPTION_ACK,
                 RUN_CREATE_OR_GET, RUN_STAGE_ADVANCE, RUN_BIND_REVIEWER,
                 EVENT_SUBSCRIPTION_UPSERT, EVENT_OUTBOX_PULL, EVENT_CURSOR_ACK,
                 TRAJECTORY_RECORD, TRAJECTORY_DIFF_GET,
                 SHOT_RECIPE_DISTILL, SHOT_RECIPE_RECOMMEND, SHOT_RECIPE_FEEDBACK, FLYWHEEL_METRICS_GET -> true;
            default -> false;
        };
    }

    static Map<String, Object> buildSchema(McpProjectTool tool, Map<String, Object> params, List<String> required) {
        switch (tool) {
            case TOURNAMENT_CREATE -> {
                required(params, required, "targetKind", GOVERNANCE_TARGET_KIND);
                required(params, required, "targetId", ID);
                required(params, required, "anchorType", ANCHOR_TYPE);
                required(params, required, "title", Map.of("type", "string", "minLength", 1, "maxLength", 255));
                params.put("brief", TEXT);
                params.put("maxCandidates", integer(2, 4));
            }
            case TOURNAMENT_CANDIDATE_SUBMIT -> {
                required(params, required, "sessionId", ID);
                params.put("branchLabel", Map.of("type", "string", "minLength", 1, "maxLength", 16));
                params.put("strategyTags", array(SHORT_TOKEN, 0, 20));
                params.put("compositionFraming", Map.of("type", "string", "maxLength", 128));
                params.put("cameraMotion", Map.of("type", "string", "maxLength", 128));
                params.put("durationBeatPlan", Map.of("type", "object"));
                params.put("promptText", TEXT);
                params.put("seedValue", Map.of("type", "string", "maxLength", 64));
                params.put("params", Map.of("type", "object"));
                params.put("mediaResourceId", MEDIA_ID);
                params.put("mediaUrl", TEXT);
                params.put("computeUnitsCost", integer(0, 100_000));
                params.put("qualityScore", number(0, 100));
            }
            case TOURNAMENT_RESOLVE -> {
                required(params, required, "sessionId", ID);
                required(params, required, "winnerCandidateId", ID);
                var trait = object(properties(
                        "sourceCandidateId", ID,
                        "dimension", SHORT_TOKEN,
                        "traitNote", TEXT), "sourceCandidateId", "dimension");
                params.put("absorbedTraits", array(trait, 0, 16));
                params.put("directorNote", TEXT);
            }
            case BUDGET_POOL_STATUS, FLYWHEEL_METRICS_GET -> {
            }
            case REPAIR_ANNOTATE_AND_COMPILE -> {
                required(params, required, "targetKind", GOVERNANCE_TARGET_KIND);
                required(params, required, "targetId", ID);
                required(params, required, "directorComment", Map.of("type", "string", "minLength", 1, "maxLength", 2000));
                params.put("frameTimestampMs", integer(0, 86_400_000));
                params.put("regionBox", object(properties(
                        "x", number(0, 1),
                        "y", number(0, 1),
                        "width", number(0.001, 1),
                        "height", number(0.001, 1)), "x", "y", "width", "height"));
                params.put("defectTags", array(SHORT_TOKEN, 0, 10));
                params.put("mediaResourceId", MEDIA_ID);
                params.put("preferredLevel", REPAIR_LEVEL);
                params.put("lockedSeed", Map.of("type", "string", "maxLength", 64));
                params.put("firstFrameAnchorMediaId", MEDIA_ID);
                params.put("lastFrameAnchorMediaId", MEDIA_ID);
                params.put("upstreamSourceKind", GOVERNANCE_TARGET_KIND);
                params.put("upstreamSourceId", ID);
                params.put("autoApplyL1ToTimeline", BOOLEAN);
                params.put("timelineManifestId", ID);
            }
            case REPAIR_PRESCRIPTION_LIST -> {
                params.put("targetKind", GOVERNANCE_TARGET_KIND);
                params.put("targetId", ID);
                params.put("status", choice("ALL", "ISSUED", "ACKNOWLEDGED", "APPLIED", "CANCELLED"));
            }
            case REPAIR_PRESCRIPTION_ACK -> {
                required(params, required, "prescriptionId", ID);
                params.put("status", choice("ACKNOWLEDGED", "APPLIED", "CANCELLED"));
                params.put("ackNote", Map.of("type", "string", "maxLength", 500));
            }
            case RUN_CREATE_OR_GET -> {
                required(params, required, "runCode", Map.of("type", "string", "minLength", 1, "maxLength", 96));
                params.put("episodeRange", Map.of("type", "string", "maxLength", 128));
                params.put("directorAgentId", SHORT_TOKEN);
                params.put("reviewerSessionId", SHORT_TOKEN);
            }
            case RUN_STAGE_ADVANCE -> {
                params.put("runEpoch", Map.of("type", "integer", "minimum", 1));
                required(params, required, "runId", ID);
                required(params, required, "stageCode", Map.of("type", "string", "minLength", 1, "maxLength", 48));
                required(params, required, "action", choice(
                        "START", "SUBMIT_REVIEW", "APPROVE", "REQUEST_REVISION", "FORCE_RELEASE"));
                params.put("reviewerSessionId", SHORT_TOKEN);
                params.put("note", TEXT);
            }
            case RUN_BIND_REVIEWER -> {
                required(params, required, "runId", ID);
                required(params, required, "reviewerSessionId", SHORT_TOKEN);
                params.put("forceRebind", BOOLEAN);
                params.put("reason", Map.of("type", "string", "maxLength", 500));
            }
            case EVENT_SUBSCRIPTION_UPSERT -> {
                required(params, required, "subscriberName", SHORT_TOKEN);
                required(params, required, "targetUrl", Map.of("type", "string", "minLength", 8, "maxLength", 1000));
                params.put("secretKey", Map.of("type", "string", "maxLength", 155,
                        "description", "新建必填，更新留空保留，最多 155 个 UTF-8 字节"));
                params.put("eventTypes", array(EVENT_TYPE, 0, 32));
                params.put("active", BOOLEAN);
                params.put("timeoutMs", integer(500, 30_000));
                params.put("maxRetries", integer(1, 10));
            }
            case EVENT_OUTBOX_PULL -> {
                params.put("renderJobId", ID);
                params.put("renderKind", Map.of("type", "string", "enum",
                        List.of("ANIMATIC_2D", "ROUGH_CUT", "MASTER", "TABLE_READ")));
                params.put("waitMs", integer(0, 25000));
                params.put("afterEventId", Map.of("type", "integer", "minimum", 0, "maximum", Long.MAX_VALUE));
                params.put("afterCursor", Map.of("type", "integer", "minimum", 0, "maximum", Long.MAX_VALUE));
                params.put("eventTypes", array(EVENT_TYPE, 0, 32));
                params.put("runId", ID);
                params.put("consumerId", SHORT_TOKEN);
                params.put("limit", integer(1, 200));
            }
            case EVENT_CURSOR_ACK -> {
                required(params, required, "consumerId", SHORT_TOKEN);
                required(params, required, "lastEventId", Map.of("type", "integer", "minimum", 0, "maximum", Long.MAX_VALUE));
            }
            case TRAJECTORY_RECORD -> {
                required(params, required, "targetKind", GOVERNANCE_TARGET_KIND);
                required(params, required, "targetId", ID);
                params.put("episodeNumber", integer(1, 1000));
                params.put("durationSec", number(0.1, 300));
                params.put("actionBeatCount", integer(0, 50));
                params.put("promptDimensions", Map.of("type", "object"));
                params.put("promptText", TEXT);
                params.put("refMediaIds", array(MEDIA_ID, 0, 16));
                params.put("modelCode", SHORT_TOKEN);
                params.put("modelParams", Map.of("type", "object"));
                params.put("precheckScore", number(0, 100));
                params.put("gateScore", number(0, 100));
                params.put("repairLevel", choice("INITIAL", "L1", "L2", "L3"));
                params.put("computeUnitsCost", integer(0, 100_000));
                params.put("verdictStatus", choice("PENDING", "ONE_SHOT_APPROVED", "APPROVED", "REJECTED", "DIRTY"));
                params.put("recipeId", ID);
            }
            case TRAJECTORY_DIFF_GET -> {
                required(params, required, "targetKind", GOVERNANCE_TARGET_KIND);
                required(params, required, "targetId", ID);
            }
            case SHOT_RECIPE_DISTILL -> {
                required(params, required, "title", Map.of("type", "string", "minLength", 1, "maxLength", 255));
                required(params, required, "genreStyleTag", Map.of("type", "string", "minLength", 1, "maxLength", 64));
                required(params, required, "sceneCategory", Map.of("type", "string", "minLength", 1, "maxLength", 64));
                required(params, required, "framingScale", Map.of("type", "string", "minLength", 1, "maxLength", 64));
                required(params, required, "cameraMotion", Map.of("type", "string", "minLength", 1, "maxLength", 64));
                params.put("scope", choice("PROJECT", "GLOBAL"));
                params.put("optimalDurationMinSec", number(0.5, 60));
                params.put("optimalDurationMaxSec", number(0.5, 60));
                params.put("continuityLinkMode", Map.of("type", "string", "maxLength", 64));
                params.put("promptSlotSkeleton", Map.of("type", "object"));
                params.put("refBindingPattern", array(SHORT_TOKEN, 0, 16));
                params.put("negativeGuardTerms", array(Map.of("type", "string", "maxLength", 200), 0, 32));
                params.put("modelParams", Map.of("type", "object"));
                params.put("sourceTargetKind", GOVERNANCE_TARGET_KIND);
                params.put("sourceTargetId", ID);
                params.put("sourceStepId", ID);
            }
            case SHOT_RECIPE_RECOMMEND -> {
                params.put("genreStyleTag", Map.of("type", "string", "maxLength", 64));
                params.put("sceneCategory", Map.of("type", "string", "maxLength", 64));
                params.put("framingScale", Map.of("type", "string", "maxLength", 64));
                params.put("cameraMotion", Map.of("type", "string", "maxLength", 64));
                params.put("targetDurationSec", number(0.5, 60));
                params.put("includeGlobal", BOOLEAN);
                params.put("topK", integer(1, 20));
            }
            case SHOT_RECIPE_FEEDBACK -> {
                required(params, required, "recipeId", ID);
                required(params, required, "approved", BOOLEAN);
                params.put("note", Map.of("type", "string", "maxLength", 500));
            }
            default -> throw new IllegalStateException("未处理的 Phase 2B 工具 Schema: " + tool);
        }
        if (tool.write) {
            params.putIfAbsent("holderId", Map.of("type", "string", "minLength", 1, "maxLength", 128));
            params.putIfAbsent("dispatchId", Map.of("type", "string", "minLength", 1, "maxLength", 128));
            params.putIfAbsent("overrideToken", Map.of("type", "string", "minLength", 1, "maxLength", 128));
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

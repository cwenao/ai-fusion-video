package com.stonewu.fusion.service.mcp;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Phase 3B 16 个新增 Fusion MCP 工具的独立 JSON Schema 定义模块。
 */
final class McpProjectPhase3bSchemas {
    private static final Map<String, Object> ID = pattern("^[1-9][0-9]{0,18}$");
    private static final Map<String, Object> MEDIA_ID = pattern(McpProjectToolSchemas.MEDIA_PATTERN);
    private static final Map<String, Object> TEXT = Map.of("type", "string");
    private static final Map<String, Object> BOOLEAN = Map.of("type", "boolean");
    private static final Map<String, Object> SHORT_TOKEN = Map.of("type", "string", "minLength", 1, "maxLength", 128);
    private static final Map<String, Object> GOVERNANCE_TARGET_KIND = choice(
            "script", "scriptEpisode", "scriptScene", "asset", "assetItem",
            "storyboard", "storyboardEpisode", "storyboardScene", "shot");
    private static final Map<String, Object> SHOT_TIER = choice("S_HERO", "A_CORE", "B_TRANSITION");
    private static final Map<String, Object> SHOT_ARCHETYPE = choice(
            "OPENING_HOOK", "CLIMAX_ACTION", "DIALOGUE_ACTING", "OTS_REVERSE",
            "AMBIENT_ESTABLISHING", "PROP_CUTAWAY");
    private static final Map<String, Object> GENERATION_MODE = choice(
            "FIRST_FRAME_I2V", "FIRST_LAST_FRAME_FLF", "MULTI_SUBJECT_R2V", "STATIC_25D_MOTION");
    private static final Map<String, Object> DIALECT_FAMILY = choice(
            "STRUCTURED_8SLOT_H3", "NATURAL_FLF_MOTION", "INDEXED_SUBJECT_R2V", "KEN_BURNS_25D_SPEC");
    private static final Map<String, Object> OUTCOME_CODE = choice(
            "FIRST_PASS_APPROVED", "TIMEOUT", "SAFETY_FALSE_POSITIVE", "MOTION_COLLAPSE");
    private static final Map<String, Object> MOTION_PRESET = choice(
            "SLOW_PUSH_IN", "SLOW_PULL_OUT", "PAN_LEFT_TO_RIGHT", "PAN_RIGHT_TO_LEFT");
    private static final Map<String, Object> AUTONOMY_MODE = choice(
            "CONSERVATIVE", "BALANCED_SHOWRUNNER", "OVERNIGHT_AUTOPILOT", "CUSTOM");
    private static final Map<String, Object> OVERRIDE_TYPE = choice("REJECT_FALSE_PASS", "APPROVE_FALSE_FAIL");
    private static final Map<String, Object> TASTE_DIMENSION = choice(
            "CHARACTER_FACE_TEXTURE", "LIGHTING_MOOD", "CAMERA_PACING", "MOTION_STYLE", "COLOR_GRADING");

    private McpProjectPhase3bSchemas() {
    }

    static boolean handles(McpProjectTool tool) {
        return switch (tool) {
            case MODEL_PROFILE_UPSERT, MODEL_PROFILE_LIST, SHOT_TIER_CLASSIFY_AND_ROUTE,
                 SHOT_ROUTE_REPORT_OUTCOME, SHOT_B_TIER_25D_RENDER,
                 AUTONOMY_POLICY_UPSERT, AUTONOMY_GATE_EVALUATE, TASTE_CALIBRATION_RECORD,
                 TASTE_CALIBRATION_PACK_GET, SCREENING_WORKSPACE_GET,
                 SEASON_BATCH_DRY_RUN, SEASON_BATCH_CREATE_AND_START, SEASON_DAG_CLAIM_NEXT,
                 SEASON_DAG_NODE_COMPLETE, SEASON_CIRCUIT_TRIP, SEASON_CIRCUIT_RECOVER -> true;
            default -> false;
        };
    }

    static Map<String, Object> buildSchema(McpProjectTool tool, Map<String, Object> params, List<String> required) {
        switch (tool) {
            case MODEL_PROFILE_UPSERT -> {
                required(params, required, "modelCode", SHORT_TOKEN);
                required(params, required, "generationMode", GENERATION_MODE);
                required(params, required, "dialectFamily", DIALECT_FAMILY);
                params.put("displayName", SHORT_TOKEN);
                params.put("minDurationSec", number(0.5, 60));
                params.put("maxDurationSec", number(0.5, 60));
                params.put("costUnitsPerSec", number(0, 1000));
                params.put("priorAlpha", integer(1, 1000));
                params.put("priorBeta", integer(1, 1000));
                params.put("fallbackModelCode", SHORT_TOKEN);
                params.put("supportedSeconds", array(integer(1, 60), 1, 60));
                params.put("enabled", BOOLEAN);
            }
            case MODEL_PROFILE_LIST, TASTE_CALIBRATION_PACK_GET -> {
            }
            case SHOT_TIER_CLASSIFY_AND_ROUTE -> {
                required(params, required, "shotId", ID);
                params.put("episodeId", ID);
                params.put("explicitTier", SHOT_TIER);
                params.put("explicitArchetype", SHOT_ARCHETYPE);
                params.put("shotSequenceIndex", integer(1, 10_000));
                params.put("motionIntensityScore", integer(0, 100));
                params.put("hasDialogue", BOOLEAN);
                params.put("subjectCount", integer(1, 20));
                params.put("firstFrameMediaId", MEDIA_ID);
                params.put("lastFrameMediaId", MEDIA_ID);
                params.put("subjectMediaIds", array(MEDIA_ID, 0, 8));
                params.put("sceneMediaId", MEDIA_ID);
                params.put("targetDurationSec", number(0.5, 30));
                params.put("preferZeroGpu25d", BOOLEAN);
                params.put("slotOverrides", Map.of("type", "object"));
            }
            case SHOT_ROUTE_REPORT_OUTCOME -> {
                required(params, required, "shotId", ID);
                required(params, required, "outcomeCode", OUTCOME_CODE);
                params.put("failureDetail", Map.of("type", "string", "maxLength", 1000));
                params.put("slotOverrides", Map.of("type", "object"));
            }
            case SHOT_B_TIER_25D_RENDER -> {
                required(params, required, "shotId", ID);
                required(params, required, "stillImageMediaId", MEDIA_ID);
                params.put("dialogueAudioMediaId", MEDIA_ID);
                params.put("motionPreset", MOTION_PRESET);
                params.put("durationSec", number(1.0, 8.0));
                params.put("width", integer(320, 1920));
                params.put("height", integer(180, 1080));
                params.put("fps", integer(12, 60));
                params.put("writeBackToShot", BOOLEAN);
            }
            case AUTONOMY_POLICY_UPSERT -> {
                params.put("profileMode", AUTONOMY_MODE);
                params.put("bTierAutoApproveMinVlm", integer(0, 100));
                params.put("aTierAutoApproveMinVlm", integer(0, 100));
                params.put("sTierRequireHuman", BOOLEAN);
                params.put("mandatoryHumanGates", array(SHORT_TOKEN, 0, 16));
                params.put("maxCriticRuleDivergence", integer(1, 60));
                params.put("maxBudgetOverrunPct", integer(0, 100));
                params.put("enabled", BOOLEAN);
            }
            case AUTONOMY_GATE_EVALUATE -> {
                required(params, required, "targetKind", GOVERNANCE_TARGET_KIND);
                required(params, required, "targetId", ID);
                params.put("episodeId", ID);
                params.put("milestoneCategory", SHORT_TOKEN);
                params.put("shotTier", SHOT_TIER);
                params.put("rawVlmScore", integer(0, 100));
                params.put("deterministicGatePassed", BOOLEAN);
                params.put("rulesPassed", BOOLEAN);
                params.put("targetVersion", integer(0, Integer.MAX_VALUE));
                params.put("dependencyDigest", Map.of("type", "string", "pattern", "^[0-9a-f]{64}$"));
                params.put("continuityWarningsCount", integer(0, 50));
                params.put("budgetOverrunPct", integer(0, 500));
                params.put("matchedTasteTags", array(SHORT_TOKEN, 0, 20));
                params.put("note", TEXT);
            }
            case TASTE_CALIBRATION_RECORD -> {
                required(params, required, "targetKind", GOVERNANCE_TARGET_KIND);
                required(params, required, "targetId", ID);
                required(params, required, "humanOverrideType", OVERRIDE_TYPE);
                required(params, required, "tasteDimension", TASTE_DIMENSION);
                required(params, required, "tasteTag", Map.of("type", "string", "minLength", 1, "maxLength", 64));
                params.put("mediaId", MEDIA_ID);
                params.put("vlmScoreAtOverride", integer(0, 100));
                params.put("vlmVerdictAtOverride", SHORT_TOKEN);
                params.put("directorNote", Map.of("type", "string", "maxLength", 1000));
                params.put("scorePenaltyOrBoost", integer(-30, 30));
            }
            case SCREENING_WORKSPACE_GET -> {
                params.put("episodeId", ID);
                params.put("manifestId", ID);
            }
            case SEASON_BATCH_DRY_RUN -> params.put("episodeNumbers", array(integer(1, 1000), 1, 100));
            case SEASON_BATCH_CREATE_AND_START -> {
                required(params, required, "batchCode", Map.of("type", "string", "minLength", 1, "maxLength", 96));
                required(params, required, "episodeNumbers", array(integer(1, 1000), 1, 100));
                params.put("title", Map.of("type", "string", "maxLength", 255));
                params.put("maxParallelEpisodes", integer(1, 10));
                params.put("budgetCapUnits", integer(0, 10_000_000));
                params.put("autonomyProfileMode", AUTONOMY_MODE);
                params.put("episodeSharedAssetIds", Map.of("type", "object"));
                params.put("estimatedUnitsPerVideoStage", integer(0, 100_000));
            }
            case SEASON_DAG_CLAIM_NEXT -> {
                params.put("roleQueue", choice("SCRIPT", "ART", "STORYBOARD", "QC", "EDIT"));
                params.put("action", choice("CLAIM", "RENEW"));
                params.put("nodeId", ID);
                params.put("attempt", integer(1, Integer.MAX_VALUE));
                params.put("leaseEpoch", integer(1, Integer.MAX_VALUE));
                required(params, required, "batchId", ID);
                required(params, required, "workerId", SHORT_TOKEN);
                params.put("linkedRunId", ID);
                params.put("runEpoch", Map.of("type", "integer", "minimum", 1));
            }
            case SEASON_DAG_NODE_COMPLETE -> {
                params.put("leaseEpoch", integer(1, Integer.MAX_VALUE));
                required(params, required, "batchId", ID);
                required(params, required, "nodeId", ID);
                params.put("status", choice("SUCCEEDED", "FAILED", "WAITING_HUMAN"));
                params.put("actualUnits", integer(0, 10_000_000));
                params.put("linkedRunId", ID);
                params.put("workerId", SHORT_TOKEN);
                required(params, required, "attempt", Map.of("type", "integer", "minimum", 1));
                required(params, required, "runEpoch", Map.of("type", "integer", "minimum", 1));
                required(params, required, "leaseToken", SHORT_TOKEN);
            }
            case SEASON_CIRCUIT_TRIP -> {
                required(params, required, "batchId", ID);
                required(params, required, "dirtyTargetKind", GOVERNANCE_TARGET_KIND);
                required(params, required, "dirtyTargetId", ID);
                params.put("sourceEpisodeNumber", integer(0, 1000));
                params.put("reason", Map.of("type", "string", "maxLength", 1000));
                params.put("markTargetDirty", BOOLEAN);
            }
            case SEASON_CIRCUIT_RECOVER -> {
                required(params, required, "batchId", ID);
                required(params, required, "circuitEventId", ID);
                params.put("reason", Map.of("type", "string", "maxLength", 1000));
            }
            default -> throw new IllegalStateException("未处理的 Phase 3B 工具 Schema: " + tool);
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
}

package com.stonewu.fusion.service.mcp;

import java.util.List;
import java.util.Map;

final class McpProjectPhase5aSchemas {
    private static final Map<String, Object> ID = Map.of("type", "string", "pattern", "^[1-9][0-9]{0,18}$");
    private static final Map<String, Object> TOKEN = string(128);
    private static final Map<String, Object> BUDGET = integer(0, Integer.MAX_VALUE);
    private static final Map<String, Object> REMAP = object(Map.of(
            "slowMoFactor", number(.45, .60), "fastStepFactor", number(1.8, 2.4),
            "animeStepCadence", choice("TWOS", "THREES"), "hitStopFreezeMs", integer(80, 160)),
            "slowMoFactor", "fastStepFactor", "animeStepCadence", "hitStopFreezeMs");
    private static final Map<String, Object> MOTION = object(Map.of(
            "shotId", ID, "phase", choice("WIND_UP", "DASH", "CLASH", "RECOIL", "POSE"),
            "entryVectorDeg", number(0, 360), "exitVectorDeg", number(0, 360),
            "momentumLevel", number(0, 100), "cutBridgeType", choice("NONE", "IMPACT_CLASH_REVERSAL", "WHIP_PAN_BRIDGE"),
            "pose", string(500)), "shotId", "phase", "entryVectorDeg", "exitVectorDeg", "momentumLevel", "pose");
    private static final Map<String, Object> ASSET = object(Map.of("type", choice("character", "scene", "prop"),
            "name", TOKEN), "type", "name");
    private static final Map<String, Object> BLOCK = object(Map.of(
            "sceneCode", string(64), "blockType", choice("VISUAL_ACTION", "DIALOGUE", "INNER_OS", "VO_NARRATION", "CLIFFHANGER_HOOK"),
            "speakerCharacterId", ID, "referencedSceneRigId", ID, "newAssetDeclarations", array(ASSET, 0, 100),
            "visualActionText", string(8000), "dialogueText", string(8000), "estimatedDurationMs", integer(10, 600000),
            "cliffhangerRefCode", string(64), "cliffhangerPayoffEpisodeNo", integer(1, Integer.MAX_VALUE)),
            "sceneCode", "blockType", "estimatedDurationMs");

    private McpProjectPhase5aSchemas() {
    }

    static boolean handles(McpProjectTool tool) {
        return switch (tool) {
            case SCRIPT_IR_COMPILE_AND_GATE, SCRIPT_IR_LOCK_AND_DERIVE, ACTION_SEQUENCE_UPSERT_AND_GATE,
                 ACTION_HITSTOP_RENDER, RUN_DELTA_REVIEW_COMPILE, PROVIDER_GATEWAY_EXECUTE_OR_RECORD,
                 PHASE5A_OVERVIEW_GET -> true;
            default -> false;
        };
    }

    static Map<String, Object> buildSchema(McpProjectTool tool, Map<String, Object> params, List<String> required) {
        Map<String, Object> fields = switch (tool) {
            case SCRIPT_IR_COMPILE_AND_GATE -> Map.of("episodeId", ID,
                    "targetDurationSec", Map.of("type", "number", "exclusiveMinimum", 0),
                    "newCharacterBudgetMax", BUDGET, "newSceneBudgetMax", BUDGET, "newPropBudgetMax", BUDGET,
                    "blocks", array(BLOCK, 1, 500));
            case SCRIPT_IR_LOCK_AND_DERIVE -> Map.of("episodeId", ID, "scriptVersion", integer(1, Integer.MAX_VALUE));
            case ACTION_SEQUENCE_UPSERT_AND_GATE -> Map.of("episodeId", ID, "sequenceCode", string(64),
                    "title", TOKEN, "shots", array(MOTION, 3, 10), "timeRemapSpec", REMAP);
            case ACTION_HITSTOP_RENDER -> Map.of("sequenceCode", string(64), "timeRemapSpec", REMAP);
            case RUN_DELTA_REVIEW_COMPILE -> Map.of("runId", ID, "stageCode", string(48), "roundNo", integer(0, 5),
                    "pinnedReviewerSessionId", TOKEN, "targetKeys", array(TOKEN, 1, 500),
                    "reviewVerdict", choice("PENDING", "PASSED", "REJECTED"));
            case PROVIDER_GATEWAY_EXECUTE_OR_RECORD -> Map.of("modality", choice("IMAGE", "VIDEO", "TTS"),
                    "primaryProviderCode", string(96), "primaryModelCode", TOKEN,
                    "targetKind", choice("ASSET", "SHOT", "asset", "shot"), "targetId", ID,
                    "attemptNo", integer(1, Integer.MAX_VALUE), "latencyMs", Map.of("type", "integer", "minimum", 0),
                    "effectiveProviderCode", string(96), "effectiveModelCode", TOKEN,
                    "outcomeType", choice("SUCCESS", "RATE_LIMITED_429", "TIMEOUT", "SAFETY_FALSE_POSITIVE_SANITIZED",
                            "SAME_MODEL_ENDPOINT_SWITCH", "AUTHORIZED_TIER_FAILOVER", "ESCALATED_BLOCKED"));
            case PHASE5A_OVERVIEW_GET -> Map.of();
            default -> throw new IllegalArgumentException(tool.name());
        };
        params.putAll(fields);
        required.addAll(fields.keySet().stream().sorted().toList());
        if (tool.write) {
            params.put("holderId", TOKEN);
            params.put("dispatchId", TOKEN);
            params.put("overrideToken", TOKEN);
        }
        if (tool == McpProjectTool.SCRIPT_IR_COMPILE_AND_GATE) {
            params.put("expectedVersion", BUDGET);
        }
        if (tool == McpProjectTool.RUN_DELTA_REVIEW_COMPILE) {
            params.put("workbenchSessionId", ID);
        }
        if (tool == McpProjectTool.PROVIDER_GATEWAY_EXECUTE_OR_RECORD) {
            params.put("retryModelId", Map.of("type", "string", "pattern", "^[1-9][0-9]{0,18}$",
                    "description", "指定后将提交实际重试并消耗额度，实际供应商填写 api:<配置编号>"));
        }
        return object(params, required.toArray(String[]::new));
    }

    private static Map<String, Object> string(int max) {
        return Map.of("type", "string", "minLength", 1, "maxLength", max);
    }

    private static Map<String, Object> object(Map<String, Object> fields, String... required) {
        return Map.of("type", "object", "properties", fields, "required", List.of(required), "additionalProperties", false);
    }

    private static Map<String, Object> choice(String... choices) {
        return Map.of("type", "string", "enum", List.of(choices));
    }

    private static Map<String, Object> array(Object items, int min, int max) {
        return Map.of("type", "array", "items", items, "minItems", min, "maxItems", max);
    }

    private static Map<String, Object> number(double min, double max) {
        return Map.of("type", "number", "minimum", min, "maximum", max);
    }

    private static Map<String, Object> integer(int min, int max) {
        return Map.of("type", "integer", "minimum", min, "maximum", max);
    }
}

package com.stonewu.fusion.service.mcp;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Phase 3A 15 个 Fusion MCP 工具独立 JSON Schema 定义器，保持与 Phase 3B 零冲突隔离。
 */
final class McpProjectPhase3aSchemas {
    private static final Map<String, Object> ID = Map.of("type", "string", "pattern", "^[1-9][0-9]{0,18}$");
    private static final Map<String, Object> MEDIA_ID = Map.of(
            "type", "string", "pattern", McpProjectToolSchemas.MEDIA_PATTERN);
    private static final Map<String, Object> TEXT = Map.of("type", "string");
    private static final Map<String, Object> NON_BLANK = Map.of("type", "string", "pattern", "\\S");
    private static final Map<String, Object> BOOLEAN = Map.of("type", "boolean");
    private static final Map<String, Object> VERSION = Map.of("type", "integer", "minimum", 0, "maximum", Integer.MAX_VALUE);
    private static final Map<String, Object> POS_INT = Map.of("type", "integer", "minimum", 1, "maximum", 100000);
    private static final Map<String, Object> NON_NEG_INT = Map.of("type", "integer", "minimum", 0, "maximum", 10000000);
    private static final Map<String, Object> SCORE = Map.of("type", "integer", "minimum", 0, "maximum", 100);
    private static final Map<String, Object> NUMBER = Map.of("type", "number", "minimum", 0, "maximum", 86400);

    private McpProjectPhase3aSchemas() {
    }

    static boolean populate(McpProjectTool tool, Map<String, Object> params, List<String> required) {
        switch (tool) {
            case NARRATIVE_CONTRACT_UPSERT -> {
                req(params, required, "episodeNumber", POS_INT);
                params.put("episodeId", ID);
                params.put("openingHookType", TEXT);
                params.put("openingHookDeadlineSec", Map.of("type", "number", "minimum", 0.5, "maximum", 30));
                params.put("targetDurationSec", Map.of("type", "number", "minimum", 15, "maximum", 3600));
                params.put("maxBeatGapSec", Map.of("type", "number", "minimum", 5, "maximum", 300));
                params.put("maxPureDialogueRunSec", Map.of("type", "number", "minimum", 3, "maximum", 180));
                params.put("cliffhangerType", TEXT);
                params.put("cliffhangerPayoffEpisode", POS_INT);
                params.put("isFinale", BOOLEAN);
                var arcNode = obj(props("atSec", NUMBER, "tensionScore", SCORE, "label", TEXT), "atSec", "tensionScore");
                params.put("emotionalArc", array(arcNode, 0, 50));
                params.put("expectedVersion", VERSION);
                return true;
            }
            case NARRATIVE_BEAT_UPSERT -> {
                req(params, required, "episodeNumber", POS_INT);
                req(params, required, "beatOrder", POS_INT);
                req(params, required, "beatType", choice(
                        "OPENING_3S_HOOK", "INCITING_SPARK", "CONFLICT_ESCALATION",
                        "REVERSAL_PAYOFF", "INFO_REVEAL", "EMOTIONAL_BREATH", "CLIFFHANGER_CUT"));
                req(params, required, "summary", NON_BLANK);
                params.put("sceneId", ID);
                params.put("startEstSec", NUMBER);
                params.put("durationEstSec", Map.of("type", "number", "minimum", 0.2, "maximum", 600));
                params.put("dialogueChars", NON_NEG_INT);
                params.put("actionDensityScore", SCORE);
                params.put("tensionScore", SCORE);
                params.put("referencedFactCodes", array(TEXT, 0, 50));
                params.put("linkedShotIds", array(ID, 0, 50));
                params.put("actorAssetIds", array(ID, 0, 50));
                params.put("expectedVersion", VERSION);
                return true;
            }
            case FORESHADOW_LEDGER_UPSERT -> {
                req(params, required, "threadCode", NON_BLANK);
                req(params, required, "title", NON_BLANK);
                req(params, required, "plantedEpisode", POS_INT);
                req(params, required, "expectedPayoffEpisode", POS_INT);
                params.put("description", TEXT);
                params.put("plantedBeatId", ID);
                params.put("actualPayoffEpisode", POS_INT);
                params.put("actualPayoffBeatId", ID);
                params.put("clueAssetId", ID);
                params.put("status", choice("PLANTED", "REINFORCED", "PAID_OFF", "WAIVED"));
                params.put("expectedVersion", VERSION);
                return true;
            }
            case EPISTEMIC_STATE_UPSERT -> {
                req(params, required, "factCode", NON_BLANK);
                req(params, required, "factStatement", NON_BLANK);
                req(params, required, "characterAssetId", ID);
                req(params, required, "knowledgeMode", choice("UNKNOWN", "SUSPECTS", "KNOWS_TRUTH", "MISLED"));
                params.put("leakKeywords", array(TEXT, 0, 50));
                params.put("knownFromEpisode", POS_INT);
                params.put("knownFromBeatOrder", NON_NEG_INT);
                params.put("notes", TEXT);
                params.put("expectedVersion", VERSION);
                return true;
            }
            case NARRATIVE_GATE_EVALUATE -> {
                params.put("episodeNumber", POS_INT);
                params.put("beatOrder", NON_NEG_INT);
                params.put("includeSeasonMap", BOOLEAN);
                params.put("includeContextSlice", BOOLEAN);
                params.put("characterAssetIds", array(ID, 0, 50));
                params.put("tokenBudgetChars", Map.of("type", "integer", "minimum", 300, "maximum", 40000));
                return true;
            }
            case STAGE_BLOCKING_UPSERT -> {
                req(params, required, "shotId", ID);
                req(params, required, "camera", obj(props(
                        "camX", Map.of("type", "number"),
                        "camZ", Map.of("type", "number"),
                        "lookAtX", Map.of("type", "number"),
                        "lookAtZ", Map.of("type", "number"),
                        "fovDeg", Map.of("type", "number", "minimum", 15, "maximum", 130),
                        "elevation", choice("EYE_LEVEL", "LOW_ANGLE", "HIGH_ANGLE"),
                        "rigPreset", choice("ESTABLISHING", "OTS_A_TO_B", "OTS_B_TO_A", "TWO_SHOT", "SINGLE_CU")),
                        "camX", "camZ", "lookAtX", "lookAtZ"));
                var actorObj = obj(props(
                        "assetId", ID,
                        "variantId", ID,
                        "label", TEXT,
                        "x", Map.of("type", "number"),
                        "z", Map.of("type", "number"),
                        "facingDeg", Map.of("type", "number"),
                        "posture", TEXT,
                        "heldPropAssetId", ID,
                        "heldPropHand", choice("LEFT", "RIGHT", "BOTH", "NONE"),
                        "repositioned", BOOLEAN,
                        "previewMediaId", MEDIA_ID), "x", "z", "facingDeg");
                req(params, required, "actors", array(actorObj, 0, 24));
                params.put("sceneId", ID);
                params.put("stageWidthM", Map.of("type", "number", "minimum", 2, "maximum", 200));
                params.put("stageDepthM", Map.of("type", "number", "minimum", 2, "maximum", 200));
                params.put("primaryAxisAAssetId", ID);
                params.put("primaryAxisBAssetId", ID);
                params.put("intentionalAxisCross", BOOLEAN);
                params.put("expectedVersion", VERSION);
                return true;
            }
            case STAGE_BLOCKING_VALIDATE_SCENE -> {
                req(params, required, "sceneId", ID);
                params.put("maxStepMeters", Map.of("type", "number", "minimum", 0.5, "maximum", 50));
                return true;
            }
            case STAGE_KEYFRAME_PAIR_COMPOSE -> {
                req(params, required, "shotId", ID);
                params.put("firstKeyframeMediaId", MEDIA_ID);
                params.put("lastKeyframeMediaId", MEDIA_ID);
                params.put("syncToPromptSpec", BOOLEAN);
                return true;
            }
            case STAGE_BLOCKING_GET -> {
                req(params, required, "shotId", ID);
                return true;
            }
            case PERFORMANCE_DIALOGUE_ROUTE -> {
                req(params, required, "shotId", ID);
                req(params, required, "deliveryMode", choice(
                        "ON_SCREEN_LIPSYNC", "INNER_MONOLOGUE_OS", "OFF_SCREEN_VO", "NON_VERBAL_BREATH"));
                params.put("characterAssetId", ID);
                params.put("dialogueText", TEXT);
                params.put("emotionStyle", TEXT);
                params.put("prosodyMarkers", Map.of("type", "object"));
                params.put("dialogueAudioMediaId", MEDIA_ID);
                params.put("lipsyncVideoMediaId", MEDIA_ID);
                params.put("syncToPromptSpec", BOOLEAN);
                params.put("expectedVersion", VERSION);
                return true;
            }
            case PERFORMANCE_LIPSYNC_VERIFY -> {
                req(params, required, "shotId", ID);
                params.put("dialogueAudioMediaId", MEDIA_ID);
                params.put("lipsyncVideoMediaId", MEDIA_ID);
                return true;
            }
            case SOUNDSCAPE_CUE_REGISTER -> {
                req(params, required, "cueCode", NON_BLANK);
                req(params, required, "category", choice("BGM", "SFX_IMPACT", "SFX_WHOOSH", "SFX_AMBIENCE"));
                req(params, required, "title", NON_BLANK);
                params.put("moodTags", array(TEXT, 0, 20));
                params.put("bpm", Map.of("type", "integer", "minimum", 30, "maximum", 300));
                params.put("hitPointMs", NON_NEG_INT);
                params.put("audioMediaId", MEDIA_ID);
                params.put("synthesizePreset", choice(
                        "BGM_WARM_PAD", "BGM_TENSE_PULSE", "SFX_IMPACT_HIT", "SFX_WHOOSH_SWISH", "AMBIENCE_RAIN_ROOM"));
                params.put("synthesizeDurationSec", Map.of("type", "number", "minimum", 0.4, "maximum", 60));
                params.put("expectedVersion", VERSION);
                return true;
            }
            case SOUNDSCAPE_CUE_SEARCH -> {
                params.put("category", choice("ALL", "BGM", "SFX_IMPACT", "SFX_WHOOSH", "SFX_AMBIENCE"));
                params.put("moodKeyword", TEXT);
                return true;
            }
            case SOUNDSCAPE_MIX_PLAN_UPSERT -> {
                req(params, required, "episodeId", ID);
                params.put("timelineManifestId", ID);
                var bgmObj = obj(props(
                        "cueId", ID,
                        "startMs", NON_NEG_INT,
                        "endMs", NON_NEG_INT,
                        "baseGainDb", Map.of("type", "number", "minimum", -40, "maximum", 12),
                        "fadeInMs", NON_NEG_INT,
                        "fadeOutMs", NON_NEG_INT), "cueId", "startMs", "endMs");
                var sfxObj = obj(props(
                        "cueId", ID,
                        "shotId", ID,
                        "triggerMs", NON_NEG_INT,
                        "gainDb", Map.of("type", "number", "minimum", -40, "maximum", 12)), "cueId", "triggerMs");
                params.put("bgmSegments", array(bgmObj, 0, 100));
                params.put("sfxEvents", array(sfxObj, 0, 200));
                params.put("duckingEnabled", BOOLEAN);
                params.put("duckingAttenuationDb", Map.of("type", "number", "minimum", -30, "maximum", -1));
                params.put("targetLufs", Map.of("type", "number", "minimum", -24, "maximum", -8));
                params.put("subtitleTheme", choice("COMIC_CHARACTER_BADGE", "CINEMATIC_CLEAN", "VERTICAL_DRAMA_HIGHLIGHT"));
                params.put("expectedVersion", VERSION);
                return true;
            }
            case EPISODE_MASTER_RENDER -> {
                req(params, required, "episodeId", ID);
                params.put("mixPlanId", ID);
                params.put("width", Map.of("type", "integer", "minimum", 320, "maximum", 1920));
                params.put("height", Map.of("type", "integer", "minimum", 180, "maximum", 1080));
                params.put("fps", Map.of("type", "integer", "minimum", 12, "maximum", 60));
                params.put("syncToTimelineManifest", BOOLEAN);
                return true;
            }
            default -> {
                return false;
            }
        }
    }

    private static void req(Map<String, Object> params, List<String> required, String name, Object schema) {
        params.put(name, schema);
        required.add(name);
    }

    private static Map<String, Object> choice(String... values) {
        return Map.of("type", "string", "enum", List.of(values));
    }

    private static Map<String, Object> array(Map<String, Object> items, int min, int max) {
        return Map.of("type", "array", "items", items, "minItems", min, "maxItems", max);
    }

    private static Map<String, Object> obj(Map<String, Object> properties, String... required) {
        return Map.of("type", "object", "properties", Map.copyOf(properties),
                "required", List.of(required), "additionalProperties", false);
    }

    private static Map<String, Object> props(Object... pairs) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put((String) pairs[i], pairs[i + 1]);
        }
        return map;
    }
}

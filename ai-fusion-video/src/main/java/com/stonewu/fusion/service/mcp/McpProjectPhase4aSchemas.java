package com.stonewu.fusion.service.mcp;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Phase 4A 15 个 Fusion MCP 工具独立 JSON Schema 定义器，保持与 Phase 4B 零冲突隔离。
 */
final class McpProjectPhase4aSchemas {
    private static final Map<String, Object> ID = Map.of("type", "string", "pattern", "^[1-9][0-9]{0,18}$");
    private static final Map<String, Object> MEDIA_ID = Map.of(
            "type", "string", "pattern", McpProjectToolSchemas.MEDIA_PATTERN);
    private static final Map<String, Object> TEXT = Map.of("type", "string");
    private static final Map<String, Object> NON_BLANK = Map.of("type", "string", "pattern", "\\S");
    private static final Map<String, Object> BOOLEAN = Map.of("type", "boolean");
    private static final Map<String, Object> NON_NEG_INT = Map.of("type", "integer", "minimum", 0, "maximum", 10000000);

    private McpProjectPhase4aSchemas() {
    }

    static boolean handles(McpProjectTool tool) {
        return switch (tool) {
            case ANCHOR_MATRIX_UPSERT, ANCHOR_MATRIX_COMPLETENESS_GATE, SCALE_LINEUP_COMPOSE,
                 VIEW_AWARE_REF_PACK_COMPILE, VIEW_AWARE_REF_PACK_GET,
                 SUBSHOT_SURGERY_PLAN_CREATE, SUBSHOT_SURGERY_SPLICE_EXECUTE,
                 MANGA_FX_SPEC_UPSERT, MANGA_FX_RENDER, MANGA_FX_SPEC_GET,
                 VOCAL_ACTING_SCORE_UPSERT, SCENE_ACOUSTIC_RIG_UPSERT,
                 VOCAL_PROSODY_EMOTION_GATE, TABLE_READ_RENDER, TABLE_READ_APPROVE_OR_GET -> true;
            default -> false;
        };
    }

    static Map<String, Object> buildSchema(McpProjectTool tool, Map<String, Object> params, List<String> required) {
        populate(tool, params, required);
        if (tool.write) {
            params.putIfAbsent("holderId", Map.of("type", "string", "pattern", "^[A-Za-z0-9._:-]{1,128}$"));
            params.putIfAbsent("dispatchId", Map.of("type", "string", "pattern", "^[A-Za-z0-9._:-]{1,128}$"));
            params.putIfAbsent("overrideToken", Map.of("type", "string", "pattern", "^[A-Za-z0-9._:-]{1,128}$"));
        }
        return Map.of("type", "object", "properties", Map.copyOf(params),
                "required", List.copyOf(required), "additionalProperties", false);
    }

    static boolean populate(McpProjectTool tool, Map<String, Object> params, List<String> required) {
        switch (tool) {
            case ANCHOR_MATRIX_UPSERT -> {
                req(params, required, "targetKind", choice("CHARACTER_VARIANT", "PROP"));
                req(params, required, "targetId", ID);
                params.put("frontMediaId", MEDIA_ID);
                params.put("side3qMediaId", MEDIA_ID);
                params.put("backMediaId", MEDIA_ID);
                params.put("expressionGridMediaId", MEDIA_ID);
                params.put("propDetailMediaId", MEDIA_ID);
                params.put("heightCm", Map.of("type", "number", "minimum", 30, "maximum", 350));
                params.put("bodyRatioTag", TEXT);
                params.put("lockBaseline", BOOLEAN);
                return true;
            }
            case ANCHOR_MATRIX_COMPLETENESS_GATE -> {
                req(params, required, "targetKind", choice("CHARACTER_VARIANT", "PROP"));
                req(params, required, "targetId", ID);
                params.put("cameraAzimuthDeg", Map.of("type", "number", "minimum", -360, "maximum", 360));
                params.put("shotScaleCode", TEXT);
                params.put("shotTier", choice("S_HERO", "A_CORE", "B_TRANSITION"));
                return true;
            }
            case SCALE_LINEUP_COMPOSE -> {
                req(params, required, "boardCode", NON_BLANK);
                req(params, required, "title", NON_BLANK);
                var member = obj(props(
                        "targetId", ID,
                        "label", TEXT,
                        "heightCm", Map.of("type", "number", "minimum", 30, "maximum", 350),
                        "bodyRatioTag", TEXT,
                        "mediaId", MEDIA_ID), "targetId");
                req(params, required, "members", array(member, 1, 12));
                params.put("lockBoard", BOOLEAN);
                return true;
            }
            case VIEW_AWARE_REF_PACK_COMPILE -> {
                req(params, required, "shotId", ID);
                params.put("cameraAzimuthDeg", Map.of("type", "number", "minimum", -360, "maximum", 360));
                params.put("shotScaleCode", TEXT);
                params.put("shotTier", choice("S_HERO", "A_CORE", "B_TRANSITION"));
                params.put("maxSlotBudget", Map.of("type", "integer", "minimum", 1, "maximum", 8));
                params.put("sceneBackdropMediaId", MEDIA_ID);
                params.put("colorTempTag", TEXT);
                var actorObj = obj(props(
                        "characterVariantId", ID,
                        "label", TEXT,
                        "facingDeg", Map.of("type", "number", "minimum", -360, "maximum", 360),
                        "screenXRatio", Map.of("type", "number", "minimum", 0.05, "maximum", 0.95),
                        "depthScale", Map.of("type", "number", "minimum", 0.4, "maximum", 1.5)),
                        "characterVariantId");
                params.put("actors", array(actorObj, 0, 12));
                params.put("propAssetIds", array(ID, 0, 12));
                return true;
            }
            case VIEW_AWARE_REF_PACK_GET -> {
                req(params, required, "shotId", ID);
                return true;
            }
            case SUBSHOT_SURGERY_PLAN_CREATE -> {
                req(params, required, "shotId", ID);
                req(params, required, "sourceVideoMediaId", MEDIA_ID);
                var range = obj(props("startMs", NON_NEG_INT, "endMs", NON_NEG_INT), "startMs", "endMs");
                req(params, required, "keepRanges", array(range, 1, 16));
                params.put("defectRanges", array(range, 0, 16));
                req(params, required, "surgeryStrategy", choice(
                        "TAIL_BRIDGE_GEN", "MID_IMPACT_MASK_BRIDGE", "SPEED_RAMP_TRIM"));
                params.put("diagnosisNote", TEXT);
                return true;
            }
            case SUBSHOT_SURGERY_SPLICE_EXECUTE -> {
                req(params, required, "planId", ID);
                params.put("bridgeClipMediaId", MEDIA_ID);
                params.put("speedFactor", Map.of("type", "number", "minimum", 0.5, "maximum", 2.0));
                params.put("applyToShot", BOOLEAN);
                params.put("applyToTimeline", BOOLEAN);
                return true;
            }
            case MANGA_FX_SPEC_UPSERT -> {
                req(params, required, "shotId", ID);
                params.put("panelLayout", choice(
                        "FULL", "DUAL_DIAGONAL_CLASH", "TRIPLE_STEP_ZOOM", "INSET_REACTION_PIP"));
                params.put("speedlineStyle", choice("NONE", "RADIAL_FOCUS", "DIRECTIONAL_RUSH"));
                var flash = obj(props(
                        "startFrame", NON_NEG_INT,
                        "endFrame", NON_NEG_INT,
                        "invert", BOOLEAN), "startFrame", "endFrame");
                params.put("impactFlashFrames", array(flash, 0, 12));
                var shake = obj(props(
                        "startSec", Map.of("type", "number", "minimum", 0, "maximum", 300),
                        "endSec", Map.of("type", "number", "minimum", 0, "maximum", 300),
                        "amplitudePx", Map.of("type", "integer", "minimum", 2, "maximum", 24),
                        "frequencyHz", Map.of("type", "number", "minimum", 5, "maximum", 80)),
                        "startSec", "endSec", "amplitudePx", "frequencyHz");
                params.put("cameraShakeCurve", array(shake, 0, 12));
                var ono = obj(props(
                        "text", NON_BLANK,
                        "xRatio", Map.of("type", "number", "minimum", 0.05, "maximum", 0.95),
                        "yRatio", Map.of("type", "number", "minimum", 0.05, "maximum", 0.95),
                        "fontSize", Map.of("type", "integer", "minimum", 24, "maximum", 140),
                        "angleDeg", Map.of("type", "number", "minimum", -45, "maximum", 45),
                        "colorHex", Map.of("type", "string", "pattern", "^#[0-9A-Fa-f]{6}$")),
                        "text", "xRatio", "yRatio");
                params.put("onomatopoeiaItems", array(ono, 0, 10));
                params.put("moodLutPreset", choice(
                        "NONE", "MEMORY_DESAT_COOL", "AWAKEN_CRIMSON_CONTRAST", "DREAM_SOFT_BLOOM"));
                params.put("partnerMediaIds", array(MEDIA_ID, 0, 4));
                return true;
            }
            case MANGA_FX_RENDER -> {
                req(params, required, "shotId", ID);
                params.put("sourceVideoMediaId", MEDIA_ID);
                params.put("width", Map.of("type", "integer", "minimum", 320, "maximum", 1920));
                params.put("height", Map.of("type", "integer", "minimum", 180, "maximum", 1080));
                params.put("fps", Map.of("type", "integer", "minimum", 12, "maximum", 60));
                params.put("applyToTimeline", BOOLEAN);
                return true;
            }
            case MANGA_FX_SPEC_GET -> {
                req(params, required, "shotId", ID);
                return true;
            }
            case VOCAL_ACTING_SCORE_UPSERT -> {
                req(params, required, "episodeId", ID);
                req(params, required, "shotId", ID);
                req(params, required, "dialogueText", NON_BLANK);
                req(params, required, "emotionTag", NON_BLANK);
                params.put("lineIndex", Map.of("type", "integer", "minimum", 0, "maximum", 1000));
                params.put("speakerCharacterId", ID);
                params.put("arousalLevel", Map.of("type", "number", "minimum", 0, "maximum", 1));
                params.put("paceMultiplier", Map.of("type", "number", "minimum", 0.75, "maximum", 1.35));
                params.put("beatPausesMs", array(Map.of("type", "integer", "minimum", 0, "maximum", 5000), 0, 20));
                params.put("emphasisTokens", array(TEXT, 0, 30));
                params.put("nonVerbalCue", choice("NONE", "COLD_LAUGH", "GASP", "HIT_GRUNT", "SIGH"));
                params.put("turnTakingMode", choice("SEQUENTIAL", "OVERLAP_INTERRUPT", "TENSION_SILENCE"));
                params.put("transitionOffsetMs", Map.of("type", "integer", "minimum", -3000, "maximum", 10000));
                params.put("sourceAudioMediaId", MEDIA_ID);
                return true;
            }
            case SCENE_ACOUSTIC_RIG_UPSERT -> {
                req(params, required, "sceneId", ID);
                req(params, required, "spacePreset", choice(
                        "DRY_STUDIO", "SMALL_ROOM", "GRAND_HALL", "CAVE_ECHO",
                        "INNER_OS_ETHEREAL", "TELEPATHY_BANDPASS", "OUTDOOR_OPEN"));
                params.put("reverbWetRatio", Map.of("type", "number", "minimum", 0, "maximum", 1));
                params.put("highpassHz", Map.of("type", "integer", "minimum", 20, "maximum", 4000));
                params.put("lowpassHz", Map.of("type", "integer", "minimum", 250, "maximum", 20000));
                params.put("distanceAttenuationDb", Map.of("type", "number", "minimum", -30, "maximum", 12));
                return true;
            }
            case VOCAL_PROSODY_EMOTION_GATE -> {
                params.put("episodeId", ID);
                params.put("shotId", ID);
                params.put("lineIndex", Map.of("type", "integer", "minimum", 0, "maximum", 1000));
                return true;
            }
            case TABLE_READ_RENDER -> {
                req(params, required, "episodeId", ID);
                params.put("includePreviewVideo", BOOLEAN);
                params.put("width", Map.of("type", "integer", "minimum", 320, "maximum", 1920));
                params.put("height", Map.of("type", "integer", "minimum", 180, "maximum", 1080));
                return true;
            }
            case TABLE_READ_APPROVE_OR_GET -> {
                req(params, required, "episodeId", ID);
                req(params, required, "action", choice("GET", "APPROVE"));
                params.put("note", TEXT);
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

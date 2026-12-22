package com.stonewu.fusion.service.mcp;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Phase 2A 15 个 Fusion MCP 工具的独立 JSON Schema 定义器，保持与 Phase 2B 零冲突隔离。
 */
final class McpProjectPhase2aSchemas {
    private static final Map<String, Object> ID = Map.of("type", "string", "pattern", "^[1-9][0-9]{0,18}$");
    private static final Map<String, Object> MEDIA_ID = Map.of(
            "type", "string", "pattern", "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$");
    private static final Map<String, Object> TEXT = Map.of("type", "string");
    private static final Map<String, Object> NON_BLANK = Map.of("type", "string", "pattern", "\\S");
    private static final Map<String, Object> BOOLEAN = Map.of("type", "boolean");
    private static final Map<String, Object> VERSION = Map.of("type", "integer", "minimum", 0, "maximum", Integer.MAX_VALUE);
    private static final Map<String, Object> POS_INT = Map.of("type", "integer", "minimum", 1, "maximum", 100000);
    private static final Map<String, Object> NUMBER = Map.of("type", "number", "minimum", 0, "maximum", 86400);
    private static final Map<String, Object> TARGET_KIND = Map.of("type", "string", "enum", List.of(
            "script", "scriptEpisode", "scriptScene", "asset", "assetItem",
            "storyboard", "storyboardEpisode", "storyboardScene", "shot"));

    private McpProjectPhase2aSchemas() {
    }

    static boolean populate(McpProjectTool tool, Map<String, Object> params, List<String> required) {
        switch (tool) {
            case BIBLE_VARIANT_UPSERT -> {
                req(params, required, "characterAssetId", ID);
                req(params, required, "variantCode", Map.of("type", "string", "minLength", 1, "maxLength", 64));
                req(params, required, "appearanceTraits", NON_BLANK);
                params.put("variantName", TEXT);
                params.put("fromEpisode", POS_INT);
                params.put("fromScene", POS_INT);
                params.put("toEpisode", POS_INT);
                params.put("toScene", POS_INT);
                params.put("costumeDamageTraits", TEXT);
                params.put("referenceMediaIds", array(MEDIA_ID, 0, 16));
                params.put("propAssetIds", array(ID, 0, 32));
                params.put("notes", TEXT);
                params.put("active", BOOLEAN);
                params.put("expectedVersion", VERSION);
                return true;
            }
            case BIBLE_SCENE_RIG_UPSERT -> {
                req(params, required, "sceneId", ID);
                req(params, required, "lightingDirection", NON_BLANK);
                req(params, required, "colorTempTag", NON_BLANK);
                req(params, required, "axis180Rule", NON_BLANK);
                params.put("episodeNumber", POS_INT);
                params.put("sceneCode", TEXT);
                params.put("establishingMasterMediaId", MEDIA_ID);
                params.put("timeWeatherTag", TEXT);
                params.put("characterVariantMap", Map.of("type", "object", "additionalProperties", TEXT));
                params.put("presentPropAssetIds", array(ID, 0, 64));
                params.put("spatialNotes", TEXT);
                params.put("expectedVersion", VERSION);
                return true;
            }
            case CONTEXT_PACK_GET -> {
                params.put("episodeId", ID);
                params.put("sceneId", ID);
                params.put("shotId", ID);
                params.put("tokenBudgetChars", Map.of("type", "integer", "minimum", 300, "maximum", 200000));
                return true;
            }
            case SHOT_PLAN_VALIDATE -> {
                params.put("sceneId", ID);
                params.put("modelProfile", Map.of("type", "string", "enum", List.of("H3_DEFAULT", "H3_FAST_CUT", "H3_SLOW_CINEMA")));
                var shotItem = obj(props(
                        "shotId", ID,
                        "shotNumber", TEXT,
                        "durationSec", NUMBER,
                        "actionDescription", TEXT,
                        "cameraMovement", TEXT,
                        "dialogue", TEXT,
                        "measuredDialogueSec", NUMBER,
                        "transitionLinkMode", Map.of("type", "string", "enum", List.of(
                                "TAIL_TO_HEAD_FRAME", "AXIS_EYELINE_MATCH_CUT", "AUDIO_JL_BRIDGE",
                                "INTENTIONAL_MONTAGE", "SCENE_HARD_CUT")),
                        "intentionalMontage", BOOLEAN));
                params.put("shots", array(shotItem, 1, 200));
                return true;
            }
            case VIDEO_PROMPT_COMPILE -> {
                req(params, required, "shotId", ID);
                params.put("episodeId", ID);
                params.put("sceneId", ID);
                params.put("modelProfile", Map.of("type", "string", "enum", List.of("H3_DEFAULT", "H3_FAST_CUT", "H3_SLOW_CINEMA")));
                params.put("targetDurationSec", Map.of("type", "number", "minimum", 0.5, "maximum", 60));
                params.put("slots", promptSlotsSchema());
                params.put("extraReferenceMediaIds", array(MEDIA_ID, 0, 16));
                params.put("autoInheritBibleAndContinuity", BOOLEAN);
                params.put("syncToStoryboard", BOOLEAN);
                params.put("expectedVersion", VERSION);
                params.put("recipeId", ID);
                return true;
            }
            case VIDEO_PROMPT_COMPLETENESS_GATE -> {
                params.put("shotId", ID);
                params.put("sceneId", ID);
                params.put("modelProfile", Map.of("type", "string", "enum", List.of("H3_DEFAULT", "H3_FAST_CUT", "H3_SLOW_CINEMA")));
                params.put("targetDurationSec", Map.of("type", "number", "minimum", 0.5, "maximum", 60));
                params.put("slots", promptSlotsSchema());
                params.put("rawPromptText", TEXT);
                params.put("minPassScore", Map.of("type", "integer", "minimum", 50, "maximum", 100));
                return true;
            }
            case VLM_CRITIC_EVALUATE -> {
                req(params, required, "targetKind", TARGET_KIND);
                req(params, required, "targetId", ID);
                req(params, required, "mediaResourceId", MEDIA_ID);
                params.put("gridLayout", Map.of("type", "string", "enum", List.of("2x2", "3x2")));
                params.put("maxSelfHealAttempts", Map.of("type", "integer", "minimum", 1, "maximum", 5));
                params.put("minOverallScore", Map.of("type", "integer", "minimum", 50, "maximum", 100));
                params.put("minDimensionScore", Map.of("type", "integer", "minimum", 40, "maximum", 100));
                params.put("referenceMediaIds", array(MEDIA_ID, 0, 8));
                return true;
            }
            case VLM_CRITIC_GET -> {
                req(params, required, "targetKind", TARGET_KIND);
                req(params, required, "targetId", ID);
                return true;
            }
            case VOICE_CAST_UPSERT -> {
                req(params, required, "characterAssetId", ID);
                req(params, required, "voiceCode", NON_BLANK);
                params.put("voiceName", TEXT);
                params.put("speechRate", Map.of("type", "number", "minimum", 0.5, "maximum", 2.0));
                params.put("defaultEmotion", TEXT);
                params.put("sampleMediaId", MEDIA_ID);
                params.put("notes", TEXT);
                params.put("expectedVersion", VERSION);
                return true;
            }
            case DIALOGUE_AUDIO_BIND -> {
                req(params, required, "shotId", ID);
                params.put("episodeId", ID);
                params.put("sceneId", ID);
                params.put("characterAssetId", ID);
                params.put("voiceCode", TEXT);
                params.put("dialogueText", TEXT);
                params.put("audioMediaId", MEDIA_ID);
                params.put("generateGuideTrack", BOOLEAN);
                params.put("guideDurationSec", Map.of("type", "number", "minimum", 0.3, "maximum", 30));
                params.put("leadLagMs", Map.of("type", "integer", "minimum", -5000, "maximum", 5000));
                params.put("syncShotDuration", BOOLEAN);
                params.put("expectedVersion", VERSION);
                return true;
            }
            case ANIMATIC_RENDER -> {
                params.put("manifestId", ID);
                params.put("episodeId", ID);
                params.put("sceneId", ID);
                params.put("title", TEXT);
                params.put("width", Map.of("type", "integer", "minimum", 320, "maximum", 1280));
                params.put("height", Map.of("type", "integer", "minimum", 180, "maximum", 720));
                params.put("fps", Map.of("type", "integer", "minimum", 12, "maximum", 30));
                params.put("submitMilestoneLock", BOOLEAN);
                return true;
            }
            case TIMELINE_MANIFEST_UPSERT -> {
                params.put("episodeId", ID);
                params.put("sceneId", ID);
                params.put("title", TEXT);
                params.put("fps", Map.of("type", "integer", "minimum", 12, "maximum", 60));
                params.put("width", Map.of("type", "integer", "minimum", 320, "maximum", 1920));
                params.put("height", Map.of("type", "integer", "minimum", 180, "maximum", 1080));
                var vClip = obj(props(
                        "shotId", ID,
                        "shotNumber", TEXT,
                        "sceneId", ID,
                        "mediaResourceId", MEDIA_ID,
                        "mediaKind", Map.of("type", "string", "enum", List.of("VIDEO", "IMAGE")),
                        "trimInSec", NUMBER,
                        "trimOutSec", NUMBER,
                        "playbackRate", Map.of("type", "number", "minimum", 0.25, "maximum", 4.0),
                        "cameraPreset", Map.of("type", "string", "enum", List.of("STATIC", "ZOOM_IN", "ZOOM_OUT", "PAN_LEFT", "PAN_RIGHT")),
                        "transitionMode", TEXT,
                        "subtitleText", TEXT), "shotId");
                req(params, required, "videoClips", array(vClip, 1, 500));
                var dClip = obj(props(
                        "shotId", ID,
                        "mediaResourceId", MEDIA_ID,
                        "timelineStartSec", NUMBER,
                        "leadLagMs", Map.of("type", "integer", "minimum", -5000, "maximum", 5000),
                        "durationSec", NUMBER,
                        "volume", Map.of("type", "number", "minimum", 0, "maximum", 2.0)), "mediaResourceId");
                params.put("dialogueClips", array(dClip, 0, 500));
                var bClip = obj(props(
                        "clipType", Map.of("type", "string", "enum", List.of("BGM", "SFX")),
                        "mediaResourceId", MEDIA_ID,
                        "timelineStartSec", NUMBER,
                        "durationSec", NUMBER,
                        "baseVolume", Map.of("type", "number", "minimum", 0, "maximum", 1.5),
                        "duckingVolume", Map.of("type", "number", "minimum", 0, "maximum", 1.0)), "mediaResourceId");
                params.put("bgmSfxClips", array(bClip, 0, 100));
                var sCue = obj(props(
                        "shotId", ID,
                        "startSec", NUMBER,
                        "endSec", NUMBER,
                        "text", TEXT,
                        "speaker", TEXT));
                params.put("subtitleCues", array(sCue, 0, 1000));
                params.put("expectedVersion", VERSION);
                return true;
            }
            case TIMELINE_HOT_SWAP_SHOT -> {
                req(params, required, "shotId", ID);
                req(params, required, "newMediaId", MEDIA_ID);
                params.put("episodeId", ID);
                params.put("expectedVersion", VERSION);
                return true;
            }
            case TIMELINE_RENDER_ROUGH_CUT -> {
                params.put("manifestId", ID);
                params.put("episodeId", ID);
                params.put("sceneId", ID);
                return true;
            }
            case TIMELINE_RESOLVE_TIMECODE -> {
                req(params, required, "manifestId", ID);
                req(params, required, "timecodeSec", NUMBER);
                return true;
            }
            default -> {
                return false;
            }
        }
    }

    private static Map<String, Object> promptSlotsSchema() {
        return obj(props(
                "subjectVariantAnchors", TEXT,
                "sceneLightingAnchor", TEXT,
                "framingAndAxis", TEXT,
                "cameraMovement", TEXT,
                "initialFrameState", TEXT,
                "atomicActionArc", TEXT,
                "endFrameHandoffState", TEXT,
                "styleAndNegativeGuards", TEXT));
    }

    private static void req(Map<String, Object> params, List<String> required, String name, Object schema) {
        params.put(name, schema);
        required.add(name);
    }

    private static Map<String, Object> obj(Map<String, Object> properties, String... required) {
        return Map.of("type", "object", "properties", Map.copyOf(properties),
                "required", List.of(required), "additionalProperties", false);
    }

    private static Map<String, Object> array(Map<String, Object> items, int min, int max) {
        return Map.of("type", "array", "items", items, "minItems", min, "maxItems", max);
    }

    private static Map<String, Object> props(Object... pairs) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put((String) pairs[i], pairs[i + 1]);
        }
        return map;
    }
}

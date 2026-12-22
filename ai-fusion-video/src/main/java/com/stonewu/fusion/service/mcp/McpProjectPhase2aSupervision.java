package com.stonewu.fusion.service.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.mcp.McpProjectCredentials.ProjectGrant;
import com.stonewu.fusion.service.supervision.IdempotencyLedgerService;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService;
import com.stonewu.fusion.service.supervision.phase2a.SeriesBibleService;
import com.stonewu.fusion.service.supervision.phase2a.StoryboardPacingPlannerService;
import com.stonewu.fusion.service.supervision.phase2a.VideoPromptCompilerService;
import com.stonewu.fusion.service.supervision.phase2a.VlmContinuityCriticService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static com.stonewu.fusion.service.mcp.McpProjectValues.id;

/**
 * Phase 2A 15 个 Fusion MCP 工具独立执行处理器。
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.project-mcp.enabled", havingValue = "true")
class McpProjectPhase2aSupervision {
    private final SeriesBibleService bibleService;
    private final StoryboardPacingPlannerService pacingPlanner;
    private final VideoPromptCompilerService promptCompiler;
    private final VlmContinuityCriticService vlmCriticService;
    private final AnimaticAndTimelineService timelineService;
    private final IdempotencyLedgerService idempotencyLedger;
    private final CanvasJson json;

    ObjectNode execute(McpProjectTool tool, ProjectGrant grant, ObjectNode args, String key) {
        long projectId = grant.projectId();
        long actorId = grant.actor().userId();
        return switch (tool) {
            case BIBLE_VARIANT_UPSERT -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                var req = new SeriesBibleService.CharacterVariantUpsertRequest(
                        id(args, "characterAssetId"),
                        args.path("variantCode").asText(),
                        args.path("variantName").asText(null),
                        optInt(args, "fromEpisode"),
                        optInt(args, "fromScene"),
                        optInt(args, "toEpisode"),
                        optInt(args, "toScene"),
                        args.path("appearanceTraits").asText(),
                        args.path("costumeDamageTraits").asText(null),
                        readStringList(args.path("referenceMediaIds")),
                        readLongList(args.path("propAssetIds"), "propAssetIds"),
                        args.path("notes").asText(null),
                        optBool(args, "active"),
                        optInt(args, "expectedVersion"));
                return json.object(Map.of("variant", bibleService.upsertCharacterVariant(projectId, req, actorId)));
            });
            case BIBLE_SCENE_RIG_UPSERT -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                Map<String, String> variantMap = new LinkedHashMap<>();
                if (args.has("characterVariantMap") && args.get("characterVariantMap").isObject()) {
                    args.get("characterVariantMap").fields()
                            .forEachRemaining(e -> variantMap.put(e.getKey(), e.getValue().asText()));
                }
                var req = new SeriesBibleService.SceneRigUpsertRequest(
                        optInt(args, "episodeNumber"),
                        id(args, "sceneId"),
                        args.path("sceneCode").asText(null),
                        args.path("establishingMasterMediaId").asText(null),
                        args.path("lightingDirection").asText(),
                        args.path("colorTempTag").asText(),
                        args.path("axis180Rule").asText(),
                        args.path("timeWeatherTag").asText(null),
                        variantMap,
                        readLongList(args.path("presentPropAssetIds"), "presentPropAssetIds"),
                        args.path("spatialNotes").asText(null),
                        optInt(args, "expectedVersion"));
                return json.object(Map.of("sceneRig", bibleService.upsertSceneRig(projectId, req, actorId)));
            });
            case CONTEXT_PACK_GET -> {
                Long episodeId = optId(args, "episodeId");
                Long sceneId = optId(args, "sceneId");
                Long shotId = optId(args, "shotId");
                Integer budget = optInt(args, "tokenBudgetChars");
                yield json.object(bibleService.getContextPack(projectId, episodeId, sceneId, shotId, budget));
            }
            case SHOT_PLAN_VALIDATE -> {
                Long sceneId = optId(args, "sceneId");
                String profile = args.path("modelProfile").asText(null);
                List<StoryboardPacingPlannerService.ShotPlanInput> shots = null;
                if (args.has("shots") && args.get("shots").isArray()) {
                    shots = new ArrayList<>();
                    for (JsonNode n : args.get("shots")) {
                        shots.add(new StoryboardPacingPlannerService.ShotPlanInput(
                                optId(n, "shotId"),
                                n.path("shotNumber").asText(null),
                                optDouble(n, "durationSec"),
                                n.path("actionDescription").asText(null),
                                n.path("cameraMovement").asText(null),
                                n.path("dialogue").asText(null),
                                optDouble(n, "measuredDialogueSec"),
                                n.path("transitionLinkMode").asText(null),
                                optBool(n, "intentionalMontage")));
                    }
                }
                var report = pacingPlanner.validateShotPlan(projectId,
                        new StoryboardPacingPlannerService.ShotPlanValidateRequest(sceneId, profile, shots));
                yield json.object(report);
            }
            case VIDEO_PROMPT_COMPILE -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                var req = new VideoPromptCompilerService.VideoPromptCompileRequest(
                        optId(args, "episodeId"),
                        optId(args, "sceneId"),
                        id(args, "shotId"),
                        args.path("modelProfile").asText(null),
                        optDouble(args, "targetDurationSec"),
                        parseSlots(args.path("slots")),
                        readStringList(args.path("extraReferenceMediaIds")),
                        optBool(args, "autoInheritBibleAndContinuity"),
                        optBool(args, "syncToStoryboard"),
                        optInt(args, "expectedVersion"),
                        args.path("holderId").asText(null),
                        args.path("overrideToken").asText(null),
                        optId(args, "recipeId"));
                return json.object(Map.of("spec", promptCompiler.compilePrompt(projectId, req, actorId, false)));
            });
            case VIDEO_PROMPT_COMPLETENESS_GATE -> {
                var req = new VideoPromptCompilerService.CompletenessGateRequest(
                        optId(args, "shotId"),
                        optId(args, "sceneId"),
                        args.path("modelProfile").asText(null),
                        optDouble(args, "targetDurationSec"),
                        args.has("slots") ? parseSlots(args.path("slots")) : null,
                        args.path("rawPromptText").asText(null),
                        optInt(args, "minPassScore"));
                yield json.object(promptCompiler.evaluateCompletenessGate(projectId, req));
            }
            case VLM_CRITIC_EVALUATE -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                var req = new VlmContinuityCriticService.CriticEvaluateRequest(
                        args.path("targetKind").asText(),
                        id(args, "targetId"),
                        args.path("mediaResourceId").asText(),
                        args.path("gridLayout").asText("2x2"),
                        optInt(args, "maxSelfHealAttempts"),
                        optInt(args, "minOverallScore"),
                        optInt(args, "minDimensionScore"),
                        readStringList(args.path("referenceMediaIds")));
                return json.object(vlmCriticService.evaluate(projectId, req, grant.actor()));
            });
            case VLM_CRITIC_GET -> {
                var report = vlmCriticService.getLatest(
                        projectId, args.path("targetKind").asText(), id(args, "targetId"));
                Map<String, Object> res = new LinkedHashMap<>();
                res.put("found", report != null);
                res.put("report", report);
                yield json.object(res);
            }
            case VOICE_CAST_UPSERT -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                var req = new AnimaticAndTimelineService.VoiceCastUpsertRequest(
                        id(args, "characterAssetId"),
                        args.path("voiceCode").asText(),
                        args.path("voiceName").asText(null),
                        optDouble(args, "speechRate"),
                        args.path("defaultEmotion").asText(null),
                        args.path("sampleMediaId").asText(null),
                        args.path("notes").asText(null),
                        optInt(args, "expectedVersion"));
                return json.object(Map.of("voiceCast", timelineService.upsertVoiceCast(projectId, req, actorId)));
            });
            case DIALOGUE_AUDIO_BIND -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                var req = new AnimaticAndTimelineService.DialogueAudioBindRequest(
                        optId(args, "episodeId"),
                        optId(args, "sceneId"),
                        id(args, "shotId"),
                        optId(args, "characterAssetId"),
                        args.path("voiceCode").asText(null),
                        args.path("dialogueText").asText(null),
                        args.path("audioMediaId").asText(null),
                        optBool(args, "generateGuideTrack"),
                        optDouble(args, "guideDurationSec"),
                        optInt(args, "leadLagMs"),
                        optBool(args, "syncShotDuration"),
                        optInt(args, "expectedVersion"));
                return json.object(Map.of("dialogueAudio", timelineService.bindDialogueAudio(projectId, req, grant.actor())));
            });
            case ANIMATIC_RENDER -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                var req = new AnimaticAndTimelineService.AnimaticRenderRequest(
                        optId(args, "manifestId"),
                        optId(args, "episodeId"),
                        optId(args, "sceneId"),
                        args.path("title").asText(null),
                        optInt(args, "width"),
                        optInt(args, "height"),
                        optInt(args, "fps"),
                        optBool(args, "submitMilestoneLock"));
                return json.object(timelineService.renderAnimatic(projectId, req, grant.actor()));
            });
            case TIMELINE_MANIFEST_UPSERT -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                var req = new AnimaticAndTimelineService.TimelineManifestUpsertRequest(
                        optId(args, "episodeId"),
                        optId(args, "sceneId"),
                        args.path("title").asText(null),
                        optInt(args, "fps"),
                        optInt(args, "width"),
                        optInt(args, "height"),
                        parseVideoClips(args.path("videoClips")),
                        parseDialogueClips(args.path("dialogueClips")),
                        parseBgmClips(args.path("bgmSfxClips")),
                        parseSubtitleCues(args.path("subtitleCues")),
                        optInt(args, "expectedVersion"));
                return json.object(Map.of("manifest", timelineService.upsertTimelineManifest(projectId, req, actorId)));
            });
            case TIMELINE_HOT_SWAP_SHOT -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                var res = timelineService.refreshShotMediaOnTimeline(
                        projectId,
                        optId(args, "episodeId"),
                        id(args, "shotId"),
                        args.path("newMediaId").asText(),
                        optInt(args, "expectedVersion"),
                        actorId);
                return json.object(res);
            });
            case TIMELINE_RENDER_ROUGH_CUT -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                var req = new AnimaticAndTimelineService.RoughCutRenderRequest(
                        optId(args, "manifestId"),
                        optId(args, "episodeId"),
                        optId(args, "sceneId"));
                return json.object(timelineService.renderRoughCut(projectId, req, grant.actor()));
            });
            case TIMELINE_RESOLVE_TIMECODE -> {
                var resolved = timelineService.resolveTimecode(
                        projectId, id(args, "manifestId"), args.path("timecodeSec").asDouble());
                yield json.object(resolved);
            }
            default -> throw new IllegalStateException("未处理的 Phase 2A 工具: " + tool);
        };
    }

    private ObjectNode executeIdempotent(long projectId, long actorId, String operationCode, ObjectNode args,
                                         Supplier<ObjectNode> action) {
        String requestId = args.path("requestId").asText(null);
        ObjectNode fingerprint = args.deepCopy();
        fingerprint.remove("requestId");
        var res = idempotencyLedger.executeIdempotent(projectId, actorId, operationCode, requestId, fingerprint,
                () -> new IdempotencyLedgerService.LedgerResult(null, action.get(), false));
        ObjectNode data = res.receipt().deepCopy();
        data.put("replayed", res.replayed());
        return data;
    }

    private VideoPromptCompilerService.VideoPromptSlots parseSlots(JsonNode node) {
        if (node == null || !node.isObject()) {
            return new VideoPromptCompilerService.VideoPromptSlots(null, null, null, null, null, null, null, null);
        }
        return new VideoPromptCompilerService.VideoPromptSlots(
                node.path("subjectVariantAnchors").asText(null),
                node.path("sceneLightingAnchor").asText(null),
                node.path("framingAndAxis").asText(null),
                node.path("cameraMovement").asText(null),
                node.path("initialFrameState").asText(null),
                node.path("atomicActionArc").asText(null),
                node.path("endFrameHandoffState").asText(null),
                node.path("styleAndNegativeGuards").asText(null));
    }

    private List<AnimaticAndTimelineService.VideoClip> parseVideoClips(JsonNode arr) {
        List<AnimaticAndTimelineService.VideoClip> list = new ArrayList<>();
        if (arr != null && arr.isArray()) {
            for (JsonNode n : arr) {
                list.add(new AnimaticAndTimelineService.VideoClip(
                        id(n, "shotId"),
                        n.path("shotNumber").asText(null),
                        optId(n, "sceneId"),
                        n.path("mediaResourceId").asText(null),
                        n.path("mediaKind").asText("VIDEO"),
                        n.path("trimInSec").asDouble(0.0),
                        n.path("trimOutSec").asDouble(3.0),
                        n.path("playbackRate").asDouble(1.0),
                        n.path("cameraPreset").asText("STATIC"),
                        n.path("transitionMode").asText("SCENE_HARD_CUT"),
                        n.path("subtitleText").asText(null)));
            }
        }
        return list;
    }

    private List<AnimaticAndTimelineService.DialogueClip> parseDialogueClips(JsonNode arr) {
        List<AnimaticAndTimelineService.DialogueClip> list = new ArrayList<>();
        if (arr != null && arr.isArray()) {
            for (JsonNode n : arr) {
                list.add(new AnimaticAndTimelineService.DialogueClip(
                        optId(n, "shotId"),
                        n.path("mediaResourceId").asText(),
                        n.path("timelineStartSec").asDouble(0.0),
                        n.path("leadLagMs").asInt(0),
                        n.path("durationSec").asDouble(2.0),
                        n.path("volume").asDouble(1.0)));
            }
        }
        return list;
    }

    private List<AnimaticAndTimelineService.BgmSfxClip> parseBgmClips(JsonNode arr) {
        List<AnimaticAndTimelineService.BgmSfxClip> list = new ArrayList<>();
        if (arr != null && arr.isArray()) {
            for (JsonNode n : arr) {
                list.add(new AnimaticAndTimelineService.BgmSfxClip(
                        n.path("clipType").asText("BGM"),
                        n.path("mediaResourceId").asText(),
                        n.path("timelineStartSec").asDouble(0.0),
                        n.path("durationSec").asDouble(10.0),
                        n.path("baseVolume").asDouble(0.65),
                        n.path("duckingVolume").asDouble(0.25)));
            }
        }
        return list;
    }

    private List<AnimaticAndTimelineService.SubtitleCue> parseSubtitleCues(JsonNode arr) {
        List<AnimaticAndTimelineService.SubtitleCue> list = new ArrayList<>();
        if (arr != null && arr.isArray()) {
            for (JsonNode n : arr) {
                list.add(new AnimaticAndTimelineService.SubtitleCue(
                        optId(n, "shotId"),
                        n.path("startSec").asDouble(0.0),
                        n.path("endSec").asDouble(3.0),
                        n.path("text").asText(""),
                        n.path("speaker").asText(null)));
            }
        }
        return list;
    }

    private List<String> readStringList(JsonNode arr) {
        List<String> list = new ArrayList<>();
        if (arr != null && arr.isArray()) {
            for (JsonNode n : arr) {
                list.add(n.asText());
            }
        }
        return list;
    }

    private List<Long> readLongList(JsonNode arr, String field) {
        List<Long> list = new ArrayList<>();
        if (arr != null && arr.isArray()) {
            for (JsonNode n : arr) {
                list.add(McpProjectValues.parseId(n, field));
            }
        }
        return list;
    }

    private Long optId(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            return null;
        }
        return McpProjectValues.parseId(node.get(field), field);
    }

    private Integer optInt(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            return null;
        }
        return node.get(field).intValue();
    }

    private Double optDouble(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            return null;
        }
        return node.get(field).asDouble();
    }

    private Boolean optBool(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            return null;
        }
        return node.get(field).asBoolean();
    }
}

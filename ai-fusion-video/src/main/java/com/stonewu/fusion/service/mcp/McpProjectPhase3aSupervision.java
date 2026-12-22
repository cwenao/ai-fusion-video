package com.stonewu.fusion.service.mcp;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.mcp.McpProjectCredentials.ProjectGrant;
import com.stonewu.fusion.service.supervision.IdempotencyLedgerService;
import com.stonewu.fusion.service.supervision.phase3a.NarrativeBeatEpistemicService;
import com.stonewu.fusion.service.supervision.phase3a.PerformanceSoundscapeMasteringService;
import com.stonewu.fusion.service.supervision.phase3a.SpatialStageBlockingService;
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
 * Phase 3A 15 个 Fusion MCP 工具独立执行处理器。
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.project-mcp.enabled", havingValue = "true")
class McpProjectPhase3aSupervision {
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final NarrativeBeatEpistemicService narrativeService;
    private final SpatialStageBlockingService stageBlockingService;
    private final PerformanceSoundscapeMasteringService soundscapeService;
    private final IdempotencyLedgerService idempotencyLedger;
    private final CanvasJson json;

    ObjectNode execute(McpProjectTool tool, ProjectGrant grant, ObjectNode args, String key) {
        long projectId = grant.projectId();
        long actorId = grant.actor().userId();
        return switch (tool) {
            case NARRATIVE_CONTRACT_UPSERT -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                List<NarrativeBeatEpistemicService.EmotionalArcNode> arc = new ArrayList<>();
                if (args.has("emotionalArc") && args.get("emotionalArc").isArray()) {
                    for (JsonNode n : args.get("emotionalArc")) {
                        arc.add(new NarrativeBeatEpistemicService.EmotionalArcNode(
                                n.path("atSec").asDouble(),
                                n.path("tensionScore").intValue(),
                                n.path("label").asText(null)));
                    }
                }
                var req = new NarrativeBeatEpistemicService.EpisodeContractUpsertRequest(
                        args.path("episodeNumber").intValue(),
                        optId(args, "episodeId"),
                        args.path("openingHookType").asText(null),
                        optDouble(args, "openingHookDeadlineSec"),
                        optDouble(args, "targetDurationSec"),
                        optDouble(args, "maxBeatGapSec"),
                        optDouble(args, "maxPureDialogueRunSec"),
                        args.path("cliffhangerType").asText(null),
                        optInt(args, "cliffhangerPayoffEpisode"),
                        optBool(args, "isFinale"),
                        args.has("emotionalArc") ? arc : null,
                        optInt(args, "expectedVersion"));
                return json.object(Map.of("contract",
                        narrativeService.upsertEpisodeContract(projectId, req, actorId, false)));
            });
            case NARRATIVE_BEAT_UPSERT -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                var req = new NarrativeBeatEpistemicService.BeatNodeUpsertRequest(
                        args.path("episodeNumber").intValue(),
                        optId(args, "sceneId"),
                        args.path("beatOrder").intValue(),
                        args.path("beatType").asText(),
                        optDouble(args, "startEstSec"),
                        optDouble(args, "durationEstSec"),
                        optInt(args, "dialogueChars"),
                        optInt(args, "actionDensityScore"),
                        optInt(args, "tensionScore"),
                        args.path("summary").asText(),
                        readStringList(args.path("referencedFactCodes")),
                        readLongList(args.path("linkedShotIds"), "linkedShotIds"),
                        readLongList(args.path("actorAssetIds"), "actorAssetIds"),
                        optInt(args, "expectedVersion"));
                return json.object(Map.of("beat",
                        narrativeService.upsertBeatNode(projectId, req, actorId)));
            });
            case FORESHADOW_LEDGER_UPSERT -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                var req = new NarrativeBeatEpistemicService.ForeshadowUpsertRequest(
                        args.path("threadCode").asText(),
                        args.path("title").asText(),
                        args.path("description").asText(null),
                        args.path("plantedEpisode").intValue(),
                        optId(args, "plantedBeatId"),
                        args.path("expectedPayoffEpisode").intValue(),
                        optInt(args, "actualPayoffEpisode"),
                        optId(args, "actualPayoffBeatId"),
                        optId(args, "clueAssetId"),
                        args.path("status").asText(null),
                        optInt(args, "expectedVersion"));
                return json.object(Map.of("foreshadow",
                        narrativeService.upsertForeshadow(projectId, req, actorId)));
            });
            case EPISTEMIC_STATE_UPSERT -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                var req = new NarrativeBeatEpistemicService.EpistemicStateUpsertRequest(
                        args.path("factCode").asText(),
                        args.path("factStatement").asText(),
                        readStringList(args.path("leakKeywords")),
                        id(args, "characterAssetId"),
                        optInt(args, "knownFromEpisode"),
                        optInt(args, "knownFromBeatOrder"),
                        args.path("knowledgeMode").asText(),
                        args.path("notes").asText(null),
                        optInt(args, "expectedVersion"));
                return json.object(Map.of("state",
                        narrativeService.upsertEpistemicState(projectId, req, actorId)));
            });
            case NARRATIVE_GATE_EVALUATE -> {
                Map<String, Object> result = new LinkedHashMap<>();
                Integer ep = optInt(args, "episodeNumber");
                if (ep != null) {
                    result.put("episodeGate", narrativeService.evaluateNarrativeGate(projectId, ep, false));
                }
                if (Boolean.TRUE.equals(optBool(args, "includeSeasonMap")) || ep == null) {
                    result.put("seasonHeartbeat", narrativeService.getSeasonHeartbeatMap(projectId));
                }
                if (Boolean.TRUE.equals(optBool(args, "includeContextSlice")) && ep != null) {
                    int beatOrder = args.has("beatOrder") ? args.path("beatOrder").intValue() : 1;
                    result.put("contextSlice", narrativeService.getNarrativeContextSlice(
                            projectId, ep, beatOrder,
                            readLongList(args.path("characterAssetIds"), "characterAssetIds"),
                            optInt(args, "tokenBudgetChars")));
                }
                yield json.object(result);
            }
            case STAGE_BLOCKING_UPSERT -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                JsonNode cam = args.path("camera");
                var cameraRig = new SpatialStageBlockingService.CameraRigInput(
                        cam.path("camX").asDouble(),
                        cam.path("camZ").asDouble(),
                        cam.path("lookAtX").asDouble(),
                        cam.path("lookAtZ").asDouble(),
                        optDouble(cam, "fovDeg"),
                        cam.path("elevation").asText(null),
                        cam.path("rigPreset").asText(null));
                List<SpatialStageBlockingService.StageActorInput> actors = new ArrayList<>();
                for (JsonNode n : args.path("actors")) {
                    actors.add(new SpatialStageBlockingService.StageActorInput(
                            optId(n, "assetId"),
                            optId(n, "variantId"),
                            n.path("label").asText(null),
                            n.path("x").asDouble(),
                            n.path("z").asDouble(),
                            n.path("facingDeg").asDouble(),
                            n.path("posture").asText(null),
                            optId(n, "heldPropAssetId"),
                            n.path("heldPropHand").asText(null),
                            optBool(n, "repositioned"),
                            n.path("previewMediaId").asText(null)));
                }
                var req = new SpatialStageBlockingService.BlockingPlanUpsertRequest(
                        optId(args, "sceneId"),
                        id(args, "shotId"),
                        optDouble(args, "stageWidthM"),
                        optDouble(args, "stageDepthM"),
                        optId(args, "primaryAxisAAssetId"),
                        optId(args, "primaryAxisBAssetId"),
                        optBool(args, "intentionalAxisCross"),
                        actors,
                        cameraRig,
                        optInt(args, "expectedVersion"));
                return json.object(Map.of("plan",
                        stageBlockingService.upsertBlockingPlan(projectId, req, actorId)));
            });
            case STAGE_BLOCKING_VALIDATE_SCENE -> json.object(
                    stageBlockingService.validateSceneSpatialContinuity(
                            projectId, id(args, "sceneId"), optDouble(args, "maxStepMeters"), false));
            case STAGE_KEYFRAME_PAIR_COMPOSE -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                var req = new SpatialStageBlockingService.ComposeKeyframePairRequest(
                        id(args, "shotId"),
                        args.path("firstKeyframeMediaId").asText(null),
                        args.path("lastKeyframeMediaId").asText(null),
                        optBool(args, "syncToPromptSpec"),
                        args.path("holderId").asText(null),
                        args.path("overrideToken").asText(null));
                return json.object(Map.of("anchorPair",
                        stageBlockingService.composeKeyframeAnchorPair(projectId, req, grant.actor(), false)));
            });
            case STAGE_BLOCKING_GET -> json.object(
                    stageBlockingService.getBlockingDetail(projectId, id(args, "shotId")));
            case PERFORMANCE_DIALOGUE_ROUTE -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                Map<String, Object> prosody = args.has("prosodyMarkers") && args.get("prosodyMarkers").isObject()
                        ? json.read(args.get("prosodyMarkers").toString(), MAP_TYPE)
                        : Map.of();
                var req = new PerformanceSoundscapeMasteringService.DialogueRouteRequest(
                        id(args, "shotId"),
                        optId(args, "characterAssetId"),
                        args.path("deliveryMode").asText(),
                        args.path("dialogueText").asText(null),
                        args.path("emotionStyle").asText(null),
                        prosody,
                        args.path("dialogueAudioMediaId").asText(null),
                        args.path("lipsyncVideoMediaId").asText(null),
                        optBool(args, "syncToPromptSpec"),
                        args.path("holderId").asText(null),
                        args.path("overrideToken").asText(null),
                        optInt(args, "expectedVersion"));
                return json.object(Map.of("dialogueTrack",
                        soundscapeService.routeDialoguePerformance(projectId, req, actorId, false)));
            });
            case PERFORMANCE_LIPSYNC_VERIFY -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                var req = new PerformanceSoundscapeMasteringService.LipsyncVerifyRequest(
                        id(args, "shotId"),
                        args.path("dialogueAudioMediaId").asText(null),
                        args.path("lipsyncVideoMediaId").asText(null));
                return json.object(Map.of("dialogueTrack",
                        soundscapeService.verifyLipsyncPerformance(projectId, req, grant.actor())));
            });
            case SOUNDSCAPE_CUE_REGISTER -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                var req = new PerformanceSoundscapeMasteringService.SoundscapeCueRegisterRequest(
                        args.path("cueCode").asText(),
                        args.path("category").asText(),
                        args.path("title").asText(),
                        readStringList(args.path("moodTags")),
                        optInt(args, "bpm"),
                        optInt(args, "hitPointMs"),
                        args.path("audioMediaId").asText(null),
                        args.path("synthesizePreset").asText(null),
                        optDouble(args, "synthesizeDurationSec"),
                        optInt(args, "expectedVersion"));
                return json.object(Map.of("cue",
                        soundscapeService.registerSoundscapeCue(projectId, req, grant.actor())));
            });
            case SOUNDSCAPE_CUE_SEARCH -> json.object(Map.of("cues",
                    soundscapeService.searchSoundscapeCues(
                            projectId,
                            args.path("category").asText(null),
                            args.path("moodKeyword").asText(null))));
            case SOUNDSCAPE_MIX_PLAN_UPSERT -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                List<PerformanceSoundscapeMasteringService.BgmSegment> bgmSegments = new ArrayList<>();
                if (args.has("bgmSegments") && args.get("bgmSegments").isArray()) {
                    for (JsonNode n : args.get("bgmSegments")) {
                        bgmSegments.add(new PerformanceSoundscapeMasteringService.BgmSegment(
                                id(n, "cueId"),
                                n.path("startMs").intValue(),
                                n.path("endMs").intValue(),
                                n.path("baseGainDb").asDouble(-6.0),
                                n.path("fadeInMs").asInt(400),
                                n.path("fadeOutMs").asInt(600)));
                    }
                }
                List<PerformanceSoundscapeMasteringService.SfxEvent> sfxEvents = new ArrayList<>();
                if (args.has("sfxEvents") && args.get("sfxEvents").isArray()) {
                    for (JsonNode n : args.get("sfxEvents")) {
                        sfxEvents.add(new PerformanceSoundscapeMasteringService.SfxEvent(
                                id(n, "cueId"),
                                optId(n, "shotId"),
                                n.path("triggerMs").intValue(),
                                n.path("gainDb").asDouble(0.0)));
                    }
                }
                var req = new PerformanceSoundscapeMasteringService.MixPlanUpsertRequest(
                        id(args, "episodeId"),
                        optId(args, "timelineManifestId"),
                        bgmSegments,
                        sfxEvents,
                        optBool(args, "duckingEnabled"),
                        optDouble(args, "duckingAttenuationDb"),
                        optDouble(args, "targetLufs"),
                        args.path("subtitleTheme").asText(null),
                        optInt(args, "expectedVersion"));
                return json.object(Map.of("mixPlan",
                        soundscapeService.upsertEpisodeMixPlan(projectId, req, actorId)));
            });
            case EPISODE_MASTER_RENDER -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                var req = new PerformanceSoundscapeMasteringService.MasterRenderRequest(
                        id(args, "episodeId"),
                        optId(args, "mixPlanId"),
                        optInt(args, "width"),
                        optInt(args, "height"),
                        optInt(args, "fps"),
                        optBool(args, "syncToTimelineManifest"),
                        args.path("holderId").asText(null),
                        args.path("overrideToken").asText(null));
                return json.object(Map.of("job",
                        soundscapeService.renderMasteredEpisode(projectId, req, grant.actor(), false)));
            });
            default -> throw new IllegalStateException("未处理的 Phase 3A 工具: " + tool);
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

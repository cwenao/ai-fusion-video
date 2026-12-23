package com.stonewu.fusion.service.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.mcp.McpProjectCredentials.ProjectGrant;
import com.stonewu.fusion.service.supervision.IdempotencyLedgerService;
import com.stonewu.fusion.service.supervision.phase4a.Phase4aMediaCompositorHelper;
import com.stonewu.fusion.service.supervision.phase4a.SubShotSurgeryAndMangaFxService;
import com.stonewu.fusion.service.supervision.phase4a.TurnaroundAnchorAndRefPackerService;
import com.stonewu.fusion.service.supervision.phase4a.VocalProsodyAndAcousticService;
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
 * Phase 4A 15 个 Fusion MCP 工具独立执行处理器。
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.project-mcp.enabled", havingValue = "true")
class McpProjectPhase4aSupervision {
    private final TurnaroundAnchorAndRefPackerService anchorService;
    private final SubShotSurgeryAndMangaFxService surgeryFxService;
    private final VocalProsodyAndAcousticService vocalAcousticService;
    private final IdempotencyLedgerService idempotencyLedger;
    private final CanvasJson json;

    ObjectNode execute(McpProjectTool tool, ProjectGrant grant, ObjectNode args, String key) {
        long projectId = grant.projectId();
        long actorId = grant.actor().userId();
        return switch (tool) {
            case ANCHOR_MATRIX_UPSERT -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                var req = new TurnaroundAnchorAndRefPackerService.AnchorMatrixUpsertRequest(
                        args.path("targetKind").asText(),
                        id(args, "targetId"),
                        optText(args, "frontMediaId"),
                        optText(args, "side3qMediaId"),
                        optText(args, "backMediaId"),
                        optText(args, "expressionGridMediaId"),
                        optText(args, "propDetailMediaId"),
                        optDouble(args, "heightCm"),
                        optText(args, "bodyRatioTag"),
                        optBool(args, "lockBaseline"),
                        optText(args, "holderId"),
                        optText(args, "overrideToken"));
                return json.object(Map.of("matrix",
                        anchorService.upsertAnchorMatrix(projectId, req, actorId, false)));
            });
            case ANCHOR_MATRIX_COMPLETENESS_GATE -> executeIdempotent(projectId, actorId, tool.toolName(), args, () ->
                    json.object(anchorService.evaluateCompletenessGate(projectId,
                            new TurnaroundAnchorAndRefPackerService.CompletenessGateRequest(
                                    args.path("targetKind").asText(),
                                    id(args, "targetId"),
                                    optDouble(args, "cameraAzimuthDeg"),
                                    optText(args, "shotScaleCode"),
                                    optText(args, "shotTier"),
                                    optText(args, "holderId"),
                                    optText(args, "dispatchId"),
                                    optText(args, "overrideToken")),
                            false)));
            case SCALE_LINEUP_COMPOSE -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                List<TurnaroundAnchorAndRefPackerService.LineupMemberSpec> members = new ArrayList<>();
                for (JsonNode n : args.path("members")) {
                    members.add(new TurnaroundAnchorAndRefPackerService.LineupMemberSpec(
                            id(n, "targetId"),
                            optText(n, "label"),
                            optDouble(n, "heightCm"),
                            optText(n, "bodyRatioTag"),
                            optText(n, "mediaId")));
                }
                var req = new TurnaroundAnchorAndRefPackerService.ScaleLineupComposeRequest(
                        args.path("boardCode").asText(),
                        args.path("title").asText(),
                        members,
                        optBool(args, "lockBoard"),
                        optText(args, "holderId"),
                        optText(args, "overrideToken"));
                return json.object(Map.of("lineup",
                        anchorService.composeScaleLineupBoard(projectId, req, grant.actor(), false)));
            });
            case VIEW_AWARE_REF_PACK_COMPILE -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                List<TurnaroundAnchorAndRefPackerService.ActorRefInput> actors = new ArrayList<>();
                if (args.has("actors") && args.get("actors").isArray()) {
                    for (JsonNode n : args.get("actors")) {
                        actors.add(new TurnaroundAnchorAndRefPackerService.ActorRefInput(
                                id(n, "characterVariantId"),
                                optText(n, "label"),
                                optDouble(n, "facingDeg"),
                                optDouble(n, "screenXRatio"),
                                optDouble(n, "depthScale")));
                    }
                }
                var req = new TurnaroundAnchorAndRefPackerService.RefPackCompileRequest(
                        id(args, "shotId"),
                        optDouble(args, "cameraAzimuthDeg"),
                        optText(args, "shotScaleCode"),
                        optText(args, "shotTier"),
                        optInt(args, "maxSlotBudget"),
                        optText(args, "sceneBackdropMediaId"),
                        optText(args, "colorTempTag"),
                        args.has("actors") ? actors : null,
                        readLongList(args.path("propAssetIds"), "propAssetIds"),
                        optText(args, "holderId"),
                        optText(args, "overrideToken"));
                return json.object(Map.of("refPack",
                        anchorService.compileViewAwareRefPack(projectId, req, grant.actor(), false)));
            });
            case VIEW_AWARE_REF_PACK_GET -> {
                var pack = anchorService.getShotReferencePack(projectId, id(args, "shotId"));
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("refPack", pack);
                yield json.object(out);
            }
            case SUBSHOT_SURGERY_PLAN_CREATE -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                var req = new SubShotSurgeryAndMangaFxService.SurgeryPlanCreateRequest(
                        id(args, "shotId"),
                        args.path("sourceVideoMediaId").asText(),
                        readRanges(args.path("keepRanges")),
                        readRanges(args.path("defectRanges")),
                        args.path("surgeryStrategy").asText(),
                        optText(args, "diagnosisNote"),
                        optText(args, "holderId"),
                        optText(args, "overrideToken"));
                return json.object(Map.of("plan",
                        surgeryFxService.createSurgeryPlan(projectId, req, grant.actor(), false)));
            });
            case SUBSHOT_SURGERY_SPLICE_EXECUTE -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                var req = new SubShotSurgeryAndMangaFxService.SurgerySpliceRequest(
                        optText(args, "bridgeClipMediaId"),
                        optDouble(args, "speedFactor"),
                        optBool(args, "applyToShot"),
                        optBool(args, "applyToTimeline"),
                        optText(args, "holderId"),
                        optText(args, "overrideToken"));
                return json.object(Map.of("plan",
                        surgeryFxService.executeSurgerySplice(projectId, id(args, "planId"), req, grant.actor(), false)));
            });
            case MANGA_FX_SPEC_UPSERT -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                List<Phase4aMediaCompositorHelper.ImpactFlashFrame> flashes = new ArrayList<>();
                if (args.has("impactFlashFrames") && args.get("impactFlashFrames").isArray()) {
                    for (JsonNode n : args.get("impactFlashFrames")) {
                        flashes.add(new Phase4aMediaCompositorHelper.ImpactFlashFrame(
                                n.path("startFrame").intValue(),
                                n.path("endFrame").intValue(),
                                n.path("invert").asBoolean(true)));
                    }
                }
                List<Phase4aMediaCompositorHelper.ShakeSegment> shakes = new ArrayList<>();
                if (args.has("cameraShakeCurve") && args.get("cameraShakeCurve").isArray()) {
                    for (JsonNode n : args.get("cameraShakeCurve")) {
                        shakes.add(new Phase4aMediaCompositorHelper.ShakeSegment(
                                n.path("startSec").asDouble(),
                                n.path("endSec").asDouble(),
                                n.path("amplitudePx").intValue(),
                                n.path("frequencyHz").asDouble()));
                    }
                }
                List<Phase4aMediaCompositorHelper.OnomatopoeiaItem> onos = new ArrayList<>();
                if (args.has("onomatopoeiaItems") && args.get("onomatopoeiaItems").isArray()) {
                    for (JsonNode n : args.get("onomatopoeiaItems")) {
                        onos.add(new Phase4aMediaCompositorHelper.OnomatopoeiaItem(
                                n.path("text").asText(),
                                n.path("xRatio").asDouble(),
                                n.path("yRatio").asDouble(),
                                n.path("fontSize").asInt(64),
                                n.path("angleDeg").asDouble(0.0),
                                optText(n, "colorHex")));
                    }
                }
                var req = new SubShotSurgeryAndMangaFxService.MangaFxSpecUpsertRequest(
                        id(args, "shotId"),
                        optText(args, "panelLayout"),
                        optText(args, "speedlineStyle"),
                        flashes,
                        shakes,
                        onos,
                        optText(args, "moodLutPreset"),
                        readStringList(args.path("partnerMediaIds")),
                        optText(args, "holderId"),
                        optText(args, "overrideToken"));
                return json.object(Map.of("spec",
                        surgeryFxService.upsertMangaFxSpec(projectId, req, actorId, false)));
            });
            case MANGA_FX_RENDER -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                var req = new SubShotSurgeryAndMangaFxService.MangaFxRenderRequest(
                        id(args, "shotId"),
                        optText(args, "sourceVideoMediaId"),
                        optInt(args, "width"),
                        optInt(args, "height"),
                        optInt(args, "fps"),
                        optBool(args, "applyToTimeline"),
                        optText(args, "holderId"),
                        optText(args, "overrideToken"));
                return json.object(Map.of("spec",
                        surgeryFxService.renderMangaFx(projectId, req, grant.actor(), false)));
            });
            case MANGA_FX_SPEC_GET -> {
                var spec = surgeryFxService.getMangaFxSpec(projectId, id(args, "shotId"));
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("spec", spec);
                yield json.object(out);
            }
            case VOCAL_ACTING_SCORE_UPSERT -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                List<Integer> pauses = new ArrayList<>();
                if (args.has("beatPausesMs") && args.get("beatPausesMs").isArray()) {
                    for (JsonNode n : args.get("beatPausesMs")) {
                        pauses.add(n.intValue());
                    }
                }
                var req = new VocalProsodyAndAcousticService.VocalActingScoreUpsertRequest(
                        id(args, "episodeId"),
                        id(args, "shotId"),
                        optInt(args, "lineIndex"),
                        optId(args, "speakerCharacterId"),
                        args.path("dialogueText").asText(),
                        args.path("emotionTag").asText(),
                        optDouble(args, "arousalLevel"),
                        optDouble(args, "paceMultiplier"),
                        pauses,
                        readStringList(args.path("emphasisTokens")),
                        optText(args, "nonVerbalCue"),
                        optText(args, "turnTakingMode"),
                        optInt(args, "transitionOffsetMs"),
                        optText(args, "sourceAudioMediaId"),
                        optText(args, "holderId"),
                        optText(args, "overrideToken"));
                return json.object(Map.of("score",
                        vocalAcousticService.upsertVocalActingScore(projectId, req, actorId, false)));
            });
            case SCENE_ACOUSTIC_RIG_UPSERT -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                var req = new VocalProsodyAndAcousticService.SceneAcousticRigUpsertRequest(
                        id(args, "sceneId"),
                        args.path("spacePreset").asText(),
                        optDouble(args, "reverbWetRatio"),
                        optInt(args, "highpassHz"),
                        optInt(args, "lowpassHz"),
                        optDouble(args, "distanceAttenuationDb"),
                        optText(args, "holderId"),
                        optText(args, "overrideToken"));
                return json.object(Map.of("rig",
                        vocalAcousticService.upsertSceneAcousticRig(projectId, req, actorId, false)));
            });
            case VOCAL_PROSODY_EMOTION_GATE -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                var req = new VocalProsodyAndAcousticService.ProsodyGateRequest(
                        optId(args, "episodeId"),
                        optId(args, "shotId"),
                        optInt(args, "lineIndex"));
                return json.object(Map.of("report",
                        vocalAcousticService.evaluateProsodyEmotionGate(projectId, req, grant.actor())));
            });
            case TABLE_READ_RENDER -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                var req = new VocalProsodyAndAcousticService.TableReadRenderRequest(
                        id(args, "episodeId"),
                        optBool(args, "includePreviewVideo"),
                        optInt(args, "width"),
                        optInt(args, "height"),
                        optText(args, "holderId"),
                        optText(args, "overrideToken"));
                return json.object(Map.of("session",
                        vocalAcousticService.renderTableRead(projectId, req, grant.actor(), false)));
            });
            case TABLE_READ_APPROVE_OR_GET -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                var req = new VocalProsodyAndAcousticService.TableReadActionRequest(
                        id(args, "episodeId"),
                        args.path("action").asText(),
                        optText(args, "note"),
                        optText(args, "holderId"),
                        optText(args, "overrideToken"));
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("session", vocalAcousticService.approveOrGetTableRead(projectId, req, actorId, false));
                return json.object(out);
            });
            default -> throw new IllegalStateException("未处理的 Phase 4A 工具: " + tool);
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

    private List<Phase4aMediaCompositorHelper.TimeRangeMs> readRanges(JsonNode arr) {
        List<Phase4aMediaCompositorHelper.TimeRangeMs> list = new ArrayList<>();
        if (arr != null && arr.isArray()) {
            for (JsonNode n : arr) {
                list.add(new Phase4aMediaCompositorHelper.TimeRangeMs(
                        n.path("startMs").asLong(),
                        n.path("endMs").asLong()));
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

    private String optText(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            return null;
        }
        String text = node.get(field).asText();
        return text == null || text.isBlank() ? null : text;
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

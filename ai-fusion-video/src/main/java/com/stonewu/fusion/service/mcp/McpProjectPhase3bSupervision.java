package com.stonewu.fusion.service.mcp;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.mcp.McpProjectCredentials.ProjectGrant;
import com.stonewu.fusion.service.supervision.IdempotencyLedgerService;
import com.stonewu.fusion.service.supervision.phase3b.AutonomyPolicyAndScreeningService;
import com.stonewu.fusion.service.supervision.phase3b.ModelTierCapabilityRouterService;
import com.stonewu.fusion.service.supervision.phase3b.SeasonBatchDagAndCircuitBreakerService;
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
 * Fusion MCP Phase 3B 16 个新增工具独立执行层。
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.project-mcp.enabled", havingValue = "true")
class McpProjectPhase3bSupervision {
    private static final TypeReference<Map<String, List<Long>>> SHARED_ASSET_MAP = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, String>> STRING_MAP = new TypeReference<>() {
    };

    private final ModelTierCapabilityRouterService routerService;
    private final AutonomyPolicyAndScreeningService autonomyService;
    private final SeasonBatchDagAndCircuitBreakerService seasonDagService;
    private final IdempotencyLedgerService idempotencyLedgerService;
    private final CanvasJson json;

    ObjectNode execute(McpProjectTool tool, ProjectGrant grant, ObjectNode args, boolean canInvalidateProtected) {
        long projectId = grant.projectId();
        long actorId = grant.actor().userId();
        return switch (tool) {
            case MODEL_PROFILE_UPSERT -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                var req = new ModelTierCapabilityRouterService.ModelProfileUpsertRequest(
                        args.path("modelCode").asText(),
                        args.path("generationMode").asText(),
                        args.path("dialectFamily").asText(),
                        args.path("displayName").asText(null),
                        args.has("minDurationSec") ? args.path("minDurationSec").decimalValue() : null,
                        args.has("maxDurationSec") ? args.path("maxDurationSec").decimalValue() : null,
                        args.has("costUnitsPerSec") ? args.path("costUnitsPerSec").decimalValue() : null,
                        args.has("priorAlpha") ? args.path("priorAlpha").intValue() : null,
                        args.has("priorBeta") ? args.path("priorBeta").intValue() : null,
                        args.path("fallbackModelCode").asText(null),
                        args.has("enabled") ? args.path("enabled").asBoolean() : Boolean.TRUE);
                return json.object(Map.of("profile", routerService.upsertProfile(projectId, req)));
            });
            case MODEL_PROFILE_LIST -> json.object(Map.of("profiles", routerService.listProfiles(projectId)));
            case SHOT_TIER_CLASSIFY_AND_ROUTE -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                var req = new ModelTierCapabilityRouterService.ClassifyAndRouteRequest(
                        args.has("episodeId") ? id(args, "episodeId") : null,
                        id(args, "shotId"),
                        args.path("explicitTier").asText(null),
                        args.path("explicitArchetype").asText(null),
                        args.has("shotSequenceIndex") ? args.path("shotSequenceIndex").intValue() : null,
                        args.has("motionIntensityScore") ? args.path("motionIntensityScore").intValue() : null,
                        args.has("hasDialogue") ? args.path("hasDialogue").asBoolean() : null,
                        args.has("subjectCount") ? args.path("subjectCount").intValue() : null,
                        args.path("firstFrameMediaId").asText(null),
                        args.path("lastFrameMediaId").asText(null),
                        readStringList(args.get("subjectMediaIds")),
                        args.path("sceneMediaId").asText(null),
                        args.has("targetDurationSec") ? args.path("targetDurationSec").doubleValue() : null,
                        args.has("preferZeroGpu25d") ? args.path("preferZeroGpu25d").asBoolean() : Boolean.FALSE,
                        readStringMap(args.get("slotOverrides")));
                return json.object(Map.of("plan", routerService.classifyAndRouteShot(projectId, req)));
            });
            case SHOT_ROUTE_REPORT_OUTCOME -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                var req = new ModelTierCapabilityRouterService.ReportOutcomeRequest(
                        id(args, "shotId"),
                        args.path("outcomeCode").asText(),
                        args.path("failureDetail").asText(null),
                        readStringMap(args.get("slotOverrides")));
                return json.object(routerService.reportRouteOutcomeAndFallback(projectId, req, actorId));
            });
            case SHOT_B_TIER_25D_RENDER -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                var req = new ModelTierCapabilityRouterService.Render25dRequest(
                        id(args, "shotId"),
                        args.path("stillImageMediaId").asText(),
                        args.path("motionPreset").asText("SLOW_PUSH_IN"),
                        args.has("durationSec") ? args.path("durationSec").doubleValue() : null,
                        args.has("width") ? args.path("width").intValue() : null,
                        args.has("height") ? args.path("height").intValue() : null,
                        args.has("fps") ? args.path("fps").intValue() : null,
                        args.has("writeBackToShot") ? args.path("writeBackToShot").asBoolean() : Boolean.FALSE);
                return json.object(routerService.renderBTier25dMotion(projectId, req, grant.actor(), false));
            });
            case AUTONOMY_POLICY_UPSERT -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                var req = new AutonomyPolicyAndScreeningService.UpsertPolicyRequest(
                        args.path("profileMode").asText(null),
                        args.has("bTierAutoApproveMinVlm") ? args.path("bTierAutoApproveMinVlm").intValue() : null,
                        args.has("aTierAutoApproveMinVlm") ? args.path("aTierAutoApproveMinVlm").intValue() : null,
                        args.has("sTierRequireHuman") ? args.path("sTierRequireHuman").asBoolean() : null,
                        args.has("mandatoryHumanGates") ? readStringList(args.get("mandatoryHumanGates")) : null,
                        args.has("maxCriticRuleDivergence") ? args.path("maxCriticRuleDivergence").intValue() : null,
                        args.has("maxBudgetOverrunPct") ? args.path("maxBudgetOverrunPct").intValue() : null,
                        args.has("enabled") ? args.path("enabled").asBoolean() : null);
                return json.object(Map.of("policy", autonomyService.upsertPolicy(projectId, req)));
            });
            case AUTONOMY_GATE_EVALUATE -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                var req = new AutonomyPolicyAndScreeningService.EvaluateAutonomyRequest(
                        args.has("episodeId") ? id(args, "episodeId") : null,
                        args.path("targetKind").asText(),
                        id(args, "targetId"),
                        args.path("milestoneCategory").asText(null),
                        args.path("shotTier").asText(null),
                        args.has("rawVlmScore") ? args.path("rawVlmScore").intValue() : null,
                        args.has("deterministicGatePassed") ? args.path("deterministicGatePassed").asBoolean() : null,
                        args.has("continuityWarningsCount") ? args.path("continuityWarningsCount").intValue() : null,
                        args.has("budgetOverrunPct") ? args.path("budgetOverrunPct").intValue() : null,
                        readStringList(args.get("matchedTasteTags")),
                        args.path("note").asText(null));
                return json.object(Map.of("decision", autonomyService.evaluateAutonomyGate(projectId, req, actorId)));
            });
            case TASTE_CALIBRATION_RECORD -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                var req = new AutonomyPolicyAndScreeningService.RecordTasteRequest(
                        args.path("targetKind").asText(),
                        id(args, "targetId"),
                        args.path("mediaId").asText(null),
                        args.has("vlmScoreAtOverride") ? args.path("vlmScoreAtOverride").intValue() : null,
                        args.path("vlmVerdictAtOverride").asText(null),
                        args.path("humanOverrideType").asText(),
                        args.path("tasteDimension").asText(),
                        args.path("tasteTag").asText(),
                        args.path("directorNote").asText(null),
                        args.has("scorePenaltyOrBoost") ? args.path("scorePenaltyOrBoost").intValue() : null);
                return json.object(Map.of("anchor", autonomyService.recordTasteCalibration(projectId, req, actorId)));
            });
            case TASTE_CALIBRATION_PACK_GET ->
                    json.object(autonomyService.getTasteCalibrationPack(projectId));
            case SCREENING_WORKSPACE_GET -> {
                Long episodeId = args.has("episodeId") ? id(args, "episodeId") : null;
                Long manifestId = args.has("manifestId") ? id(args, "manifestId") : null;
                yield json.object(autonomyService.getScreeningWorkspace(projectId, episodeId, manifestId));
            }
            case SEASON_BATCH_DRY_RUN -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                var req = new SeasonBatchDagAndCircuitBreakerService.DryRunRequest(
                        readIntList(args.get("episodeNumbers")));
                return json.object(Map.of("report", seasonDagService.simulateDryRun(projectId, req)));
            });
            case SEASON_BATCH_CREATE_AND_START -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                var req = new SeasonBatchDagAndCircuitBreakerService.CreateBatchRequest(
                        args.path("batchCode").asText(),
                        args.path("title").asText(null),
                        readIntList(args.get("episodeNumbers")),
                        args.has("maxParallelEpisodes") ? args.path("maxParallelEpisodes").intValue() : null,
                        args.has("budgetCapUnits") ? args.path("budgetCapUnits").intValue() : null,
                        args.path("autonomyProfileMode").asText(null),
                        readSharedAssetMap(args.get("episodeSharedAssetIds")),
                        args.has("estimatedUnitsPerVideoStage")
                                ? args.path("estimatedUnitsPerVideoStage").intValue() : null);
                return json.object(Map.of("batch", seasonDagService.createAndStartBatch(projectId, req)));
            });
            case SEASON_DAG_CLAIM_NEXT -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                var result = seasonDagService.claimNextReadyNode(
                        projectId, id(args, "batchId"), args.path("workerId").asText());
                return json.object(result);
            });
            case SEASON_DAG_NODE_COMPLETE -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                var req = new SeasonBatchDagAndCircuitBreakerService.CompleteNodeRequest(
                        args.path("status").asText("SUCCEEDED"),
                        args.has("actualUnits") ? args.path("actualUnits").intValue() : 0,
                        args.has("linkedRunId") ? id(args, "linkedRunId") : null,
                        args.path("workerId").asText(null));
                var batch = seasonDagService.completeDagNode(
                        projectId, id(args, "batchId"), id(args, "nodeId"), req);
                return json.object(Map.of("batch", batch));
            });
            case SEASON_CIRCUIT_TRIP -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                var req = new SeasonBatchDagAndCircuitBreakerService.TripCircuitRequest(
                        args.has("sourceEpisodeNumber") ? args.path("sourceEpisodeNumber").intValue() : 0,
                        args.path("dirtyTargetKind").asText(),
                        id(args, "dirtyTargetId"),
                        args.path("reason").asText(null),
                        args.has("markTargetDirty") ? args.path("markTargetDirty").asBoolean() : Boolean.TRUE);
                var event = seasonDagService.tripCircuitBreaker(
                        projectId, id(args, "batchId"), req, actorId, canInvalidateProtected);
                return json.object(Map.of("circuitEvent", event));
            });
            case SEASON_CIRCUIT_RECOVER -> executeIdempotent(projectId, actorId, tool.toolName(), args, () -> {
                var req = new SeasonBatchDagAndCircuitBreakerService.RecoverCircuitRequest(
                        id(args, "circuitEventId"),
                        args.path("reason").asText(null));
                var event = seasonDagService.recoverCircuitBreaker(projectId, id(args, "batchId"), req, actorId);
                return json.object(Map.of("circuitEvent", event));
            });
            default -> throw new IllegalStateException("未处理的 Phase 3B MCP 工具: " + tool);
        };
    }

    private ObjectNode executeIdempotent(long projectId, long actorId, String operationCode, ObjectNode args,
                                         Supplier<ObjectNode> action) {
        String requestId = args.path("requestId").asText(null);
        ObjectNode fingerprint = args.deepCopy();
        fingerprint.remove("requestId");
        var res = idempotencyLedgerService.executeIdempotent(projectId, actorId, operationCode, requestId, fingerprint,
                () -> new IdempotencyLedgerService.LedgerResult(null, action.get(), false));
        ObjectNode data = res.receipt().deepCopy();
        data.put("replayed", res.replayed());
        return data;
    }

    private List<String> readStringList(JsonNode node) {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<String> list = new ArrayList<>();
        for (JsonNode item : node) {
            if (item != null && !item.isNull()) {
                list.add(item.asText());
            }
        }
        return list;
    }

    private List<Integer> readIntList(JsonNode node) {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<Integer> list = new ArrayList<>();
        for (JsonNode item : node) {
            if (item != null && item.isNumber()) {
                list.add(item.intValue());
            }
        }
        return list;
    }

    private Map<String, String> readStringMap(JsonNode node) {
        if (node == null || !node.isObject()) {
            return Map.of();
        }
        Map<String, String> parsed = json.read(json.write(node), STRING_MAP);
        return parsed == null ? Map.of() : new LinkedHashMap<>(parsed);
    }

    private Map<String, List<Long>> readSharedAssetMap(JsonNode node) {
        if (node == null || !node.isObject()) {
            return Map.of();
        }
        Map<String, List<Long>> parsed = json.read(json.write(node), SHARED_ASSET_MAP);
        return parsed == null ? Map.of() : new LinkedHashMap<>(parsed);
    }
}

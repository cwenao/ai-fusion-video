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
            case MODEL_PROFILE_UPSERT -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                var req = new ModelTierCapabilityRouterService.ModelProfileUpsertRequest(
                        args.path("modelCode").asText(),
                        args.path("generationMode").asText(),
                        args.path("dialectFamily").asText(),
                        args.path("displayName").asText(null),
                        args.hasNonNull("minDurationSec") ? args.path("minDurationSec").decimalValue() : null,
                        args.hasNonNull("maxDurationSec") ? args.path("maxDurationSec").decimalValue() : null,
                        args.hasNonNull("costUnitsPerSec") ? args.path("costUnitsPerSec").decimalValue() : null,
                        args.hasNonNull("priorAlpha") ? args.path("priorAlpha").intValue() : null,
                        args.hasNonNull("priorBeta") ? args.path("priorBeta").intValue() : null,
                        args.path("fallbackModelCode").asText(null),
                        args.hasNonNull("enabled") ? args.path("enabled").asBoolean() : Boolean.TRUE,
                        args.hasNonNull("supportedSeconds") ? readIntList(args.get("supportedSeconds")) : null);
                return json.object(Map.of("profile", routerService.upsertProfile(projectId, req)));
            });
            case MODEL_PROFILE_LIST -> json.object(Map.of("profiles", routerService.listProfiles(projectId)));
            case SHOT_TIER_CLASSIFY_AND_ROUTE -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                var req = new ModelTierCapabilityRouterService.ClassifyAndRouteRequest(
                        args.hasNonNull("episodeId") ? id(args, "episodeId") : null,
                        id(args, "shotId"),
                        args.path("explicitTier").asText(null),
                        args.path("explicitArchetype").asText(null),
                        args.hasNonNull("shotSequenceIndex") ? args.path("shotSequenceIndex").intValue() : null,
                        args.hasNonNull("motionIntensityScore") ? args.path("motionIntensityScore").intValue() : null,
                        args.hasNonNull("hasDialogue") ? args.path("hasDialogue").asBoolean() : null,
                        args.hasNonNull("subjectCount") ? args.path("subjectCount").intValue() : null,
                        args.path("firstFrameMediaId").asText(null),
                        args.path("lastFrameMediaId").asText(null),
                        readStringList(args.get("subjectMediaIds")),
                        args.path("sceneMediaId").asText(null),
                        args.hasNonNull("targetDurationSec") ? args.path("targetDurationSec").doubleValue() : null,
                        args.hasNonNull("preferZeroGpu25d") ? args.path("preferZeroGpu25d").asBoolean() : null,
                        readStringMap(args.get("slotOverrides")));
                return json.object(Map.of("plan", routerService.classifyAndRouteShot(projectId, req)));
            });
            case SHOT_ROUTE_REPORT_OUTCOME -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                var req = new ModelTierCapabilityRouterService.ReportOutcomeRequest(
                        id(args, "shotId"),
                        args.path("outcomeCode").asText(),
                        args.path("failureDetail").asText(null),
                        readStringMap(args.get("slotOverrides")));
                return json.object(routerService.reportRouteOutcomeAndFallback(projectId, req, actorId));
            });
            case SHOT_B_TIER_25D_RENDER -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                var req = new ModelTierCapabilityRouterService.Render25dRequest(
                        id(args, "shotId"),
                        args.path("stillImageMediaId").asText(),
                        args.path("motionPreset").asText("SLOW_PUSH_IN"),
                        args.hasNonNull("durationSec") ? args.path("durationSec").doubleValue() : null,
                        args.hasNonNull("width") ? args.path("width").intValue() : null,
                        args.hasNonNull("height") ? args.path("height").intValue() : null,
                        args.hasNonNull("fps") ? args.path("fps").intValue() : null,
                        args.hasNonNull("writeBackToShot") ? args.path("writeBackToShot").asBoolean() : Boolean.FALSE,
                        args.path("dialogueAudioMediaId").textValue());
                return json.object(routerService.renderBTier25dMotion(projectId, req, grant.actor(), false));
            });
            case AUTONOMY_POLICY_UPSERT -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                var req = new AutonomyPolicyAndScreeningService.UpsertPolicyRequest(
                        args.path("profileMode").asText(null),
                        args.hasNonNull("bTierAutoApproveMinVlm") ? args.path("bTierAutoApproveMinVlm").intValue() : null,
                        args.hasNonNull("aTierAutoApproveMinVlm") ? args.path("aTierAutoApproveMinVlm").intValue() : null,
                        args.hasNonNull("sTierRequireHuman") ? args.path("sTierRequireHuman").asBoolean() : null,
                        args.hasNonNull("mandatoryHumanGates") ? readStringList(args.get("mandatoryHumanGates")) : null,
                        args.hasNonNull("maxCriticRuleDivergence") ? args.path("maxCriticRuleDivergence").intValue() : null,
                        args.hasNonNull("maxBudgetOverrunPct") ? args.path("maxBudgetOverrunPct").intValue() : null,
                        args.hasNonNull("enabled") ? args.path("enabled").asBoolean() : null);
                return json.object(Map.of("policy", autonomyService.upsertPolicy(projectId, req)));
            });
            case AUTONOMY_GATE_EVALUATE -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                var req = new AutonomyPolicyAndScreeningService.EvaluateAutonomyRequest(
                        args.hasNonNull("episodeId") ? id(args, "episodeId") : null,
                        args.path("targetKind").asText(),
                        id(args, "targetId"),
                        args.path("milestoneCategory").asText(null),
                        args.path("shotTier").asText(null),
                        args.hasNonNull("rawVlmScore") ? args.path("rawVlmScore").intValue() : null,
                        args.has("rulesPassed") ? args.path("rulesPassed").asBoolean(false)
                                && (!args.has("deterministicGatePassed") || args.path("deterministicGatePassed").asBoolean(false))
                                : args.path("deterministicGatePassed").asBoolean(false),
                        args.hasNonNull("continuityWarningsCount") ? args.path("continuityWarningsCount").intValue() : null,
                        args.hasNonNull("budgetOverrunPct") ? args.path("budgetOverrunPct").intValue() : null,
                        readStringList(args.get("matchedTasteTags")),
                        args.path("note").asText(null),
                        args.hasNonNull("targetVersion") ? args.get("targetVersion").intValue() : null,
                        args.path("dependencyDigest").asText(null));
                return json.object(Map.of("decision", autonomyService.evaluateAutonomyGate(projectId, req, actorId)));
            });
            case TASTE_CALIBRATION_RECORD -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                var req = new AutonomyPolicyAndScreeningService.RecordTasteRequest(
                        args.path("targetKind").asText(),
                        id(args, "targetId"),
                        args.path("mediaId").asText(null),
                        args.hasNonNull("vlmScoreAtOverride") ? args.path("vlmScoreAtOverride").intValue() : null,
                        args.path("vlmVerdictAtOverride").asText(null),
                        args.path("humanOverrideType").asText(),
                        args.path("tasteDimension").asText(),
                        args.path("tasteTag").asText(),
                        args.path("directorNote").asText(null),
                        args.hasNonNull("scorePenaltyOrBoost") ? args.path("scorePenaltyOrBoost").intValue() : null);
                return json.object(Map.of("anchor", autonomyService.recordTasteCalibration(projectId, req, actorId)));
            });
            case TASTE_CALIBRATION_PACK_GET ->
                    json.object(autonomyService.getTasteCalibrationPack(projectId));
            case SCREENING_WORKSPACE_GET -> {
                Long episodeId = args.hasNonNull("episodeId") ? id(args, "episodeId") : null;
                Long manifestId = args.hasNonNull("manifestId") ? id(args, "manifestId") : null;
                yield json.object(autonomyService.getScreeningWorkspace(projectId, episodeId, manifestId));
            }
            case SEASON_BATCH_DRY_RUN -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                var req = new SeasonBatchDagAndCircuitBreakerService.DryRunRequest(
                        readIntList(args.get("episodeNumbers")));
                return json.object(Map.of("report", seasonDagService.simulateDryRun(projectId, req)));
            });
            case SEASON_BATCH_CREATE_AND_START -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                var req = new SeasonBatchDagAndCircuitBreakerService.CreateBatchRequest(
                        args.path("batchCode").asText(),
                        args.path("title").asText(null),
                        readIntList(args.get("episodeNumbers")),
                        args.hasNonNull("maxParallelEpisodes") ? args.path("maxParallelEpisodes").intValue() : null,
                        args.hasNonNull("budgetCapUnits") ? args.path("budgetCapUnits").intValue() : null,
                        args.path("autonomyProfileMode").asText(null),
                        readSharedAssetMap(args.get("episodeSharedAssetIds")),
                        args.hasNonNull("estimatedUnitsPerVideoStage")
                                ? args.path("estimatedUnitsPerVideoStage").intValue() : null);
                return json.object(Map.of("batch", seasonDagService.createAndStartBatch(projectId, req)));
            });
            case SEASON_DAG_CLAIM_NEXT -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                String role = args.path("roleQueue").asText(null);
                if ("RENEW".equals(args.path("action").asText())) {
                    var proof = new SeasonBatchDagAndCircuitBreakerService.CompleteNodeRequest(null, null,
                            args.hasNonNull("linkedRunId") ? id(args, "linkedRunId") : null,
                            args.path("workerId").asText(), args.path("attempt").asLong(),
                            args.path("leaseToken").asText(null), args.path("runEpoch").asLong(),
                            args.path("leaseEpoch").asLong());
                    return json.object(seasonDagService.renew(projectId, id(args, "batchId"), id(args, "nodeId"),
                            grant.principal(), proof, role));
                }
                var result = seasonDagService.claimNextReadyNode(
                        projectId, id(args, "batchId"), args.path("workerId").asText(), grant.principal(),
                        args.hasNonNull("linkedRunId") ? id(args, "linkedRunId") : null,
                        args.hasNonNull("runEpoch") ? args.path("runEpoch").asLong() : null, role);
                return json.object(result);
            });
            case SEASON_DAG_NODE_COMPLETE -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                var req = new SeasonBatchDagAndCircuitBreakerService.CompleteNodeRequest(
                        args.path("status").asText("SUCCEEDED"),
                        args.hasNonNull("actualUnits") ? args.path("actualUnits").intValue() : 0,
                        args.hasNonNull("linkedRunId") ? id(args, "linkedRunId") : null,
                        args.path("workerId").asText(null), args.path("attempt").asLong(),
                        args.path("leaseToken").asText(null), args.path("runEpoch").asLong(),
                        args.hasNonNull("leaseEpoch") ? args.path("leaseEpoch").asLong() : null);
                var batch = seasonDagService.completeDagNode(
                        projectId, id(args, "batchId"), id(args, "nodeId"), req, grant.principal());
                return json.object(Map.of("batch", batch));
            });
            case SEASON_CIRCUIT_TRIP -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                var req = new SeasonBatchDagAndCircuitBreakerService.TripCircuitRequest(
                        args.hasNonNull("sourceEpisodeNumber") ? args.path("sourceEpisodeNumber").intValue() : 0,
                        args.path("dirtyTargetKind").asText(),
                        id(args, "dirtyTargetId"),
                        args.path("reason").asText(null),
                        args.hasNonNull("markTargetDirty") ? args.path("markTargetDirty").asBoolean() : Boolean.TRUE);
                var event = seasonDagService.tripCircuitBreaker(
                        projectId, id(args, "batchId"), req, actorId, canInvalidateProtected);
                return json.object(Map.of("circuitEvent", event));
            });
            case SEASON_CIRCUIT_RECOVER -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                var req = new SeasonBatchDagAndCircuitBreakerService.RecoverCircuitRequest(
                        id(args, "circuitEventId"),
                        args.path("reason").asText(null));
                var event = seasonDagService.recoverCircuitBreaker(projectId, id(args, "batchId"), req, actorId);
                return json.object(Map.of("circuitEvent", event));
            });
            default -> throw new IllegalStateException("未处理的 Phase 3B MCP 工具: " + tool);
        };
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

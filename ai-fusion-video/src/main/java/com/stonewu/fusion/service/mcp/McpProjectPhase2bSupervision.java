package com.stonewu.fusion.service.mcp;

import com.stonewu.fusion.service.supervision.LocalRenderJobs;
import org.springframework.beans.factory.annotation.Autowired;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.mcp.McpProjectCredentials.ProjectGrant;
import com.stonewu.fusion.service.supervision.IdempotencyLedgerService;
import com.stonewu.fusion.service.supervision.phase2b.ProductionRunRuntimeService;
import com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService;
import com.stonewu.fusion.service.supervision.phase2b.ShotRecipeFlywheelService;
import com.stonewu.fusion.service.supervision.phase2b.SurgicalRepairRouterService;
import com.stonewu.fusion.service.supervision.phase2b.TrajectoryLedgerService;
import com.stonewu.fusion.service.supervision.phase2b.VariantTournamentService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.stonewu.fusion.service.mcp.McpProjectValues.id;

/**
 * Fusion MCP Phase 2B 19 个新增监督与编排工具独立执行层
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.project-mcp.enabled", havingValue = "true")
class McpProjectPhase2bSupervision {
    private final VariantTournamentService tournamentService;
    private final SurgicalRepairRouterService repairRouterService;
    private final ProductionRunRuntimeService runRuntimeService;
    @Autowired
    private LocalRenderJobs renders;
    private final ReactiveEventOutboxService eventOutboxService;
    private final TrajectoryLedgerService trajectoryLedgerService;
    private final ShotRecipeFlywheelService recipeFlywheelService;
    private final IdempotencyLedgerService idempotencyLedgerService;
    private final CanvasJson json;

    ObjectNode execute(McpProjectTool tool, ProjectGrant grant, ObjectNode args, boolean canInvalidateProtected) {
        long projectId = grant.projectId();
        long actorId = grant.actor().userId();
        return switch (tool) {
            case TOURNAMENT_CREATE -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                var req = new VariantTournamentService.CreateTournamentRequest(
                        args.path("targetKind").asText(),
                        id(args, "targetId"),
                        args.path("anchorType").asText(),
                        args.path("title").asText(),
                        args.path("brief").asText(null),
                        args.hasNonNull("maxCandidates") ? args.path("maxCandidates").intValue() : null);
                var session = tournamentService.createSession(projectId, req, actorId);
                return json.object(Map.of("session", session));
            });
            case TOURNAMENT_CANDIDATE_SUBMIT -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                long sessionId = id(args, "sessionId");
                var req = new VariantTournamentService.SubmitCandidateRequest(
                        args.path("branchLabel").asText(null),
                        readStringList(args.get("strategyTags")),
                        args.path("compositionFraming").asText(null),
                        args.path("cameraMotion").asText(null),
                        readMap(args.get("durationBeatPlan")),
                        args.path("promptText").asText(null),
                        args.path("seedValue").asText(null),
                        readMap(args.get("params")),
                        args.path("mediaResourceId").asText(null),
                        args.path("mediaUrl").asText(null),
                        args.hasNonNull("computeUnitsCost") ? args.path("computeUnitsCost").intValue() : null,
                        args.hasNonNull("qualityScore") ? args.path("qualityScore").decimalValue() : null);
                var candidate = tournamentService.submitCandidate(projectId, sessionId, req, actorId);
                return json.object(Map.of("candidate", candidate));
            });
            case TOURNAMENT_RESOLVE -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                long sessionId = id(args, "sessionId");
                long winnerId = id(args, "winnerCandidateId");
                List<VariantTournamentService.AbsorbedTrait> traits = new ArrayList<>();
                if (args.hasNonNull("absorbedTraits") && args.get("absorbedTraits").isArray()) {
                    for (JsonNode n : args.get("absorbedTraits")) {
                        traits.add(new VariantTournamentService.AbsorbedTrait(
                                id(n, "sourceCandidateId"),
                                n.path("dimension").asText(),
                                n.path("traitNote").asText(null)));
                    }
                }
                var req = new VariantTournamentService.ResolveTournamentRequest(
                        winnerId, traits, args.path("directorNote").asText(null));
                var resolved = tournamentService.resolveSession(projectId, sessionId, req, actorId);
                return json.object(Map.of("session", resolved));
            });
            case BUDGET_POOL_STATUS -> json.object(tournamentService.getBudgetPoolStatus(projectId));
            case REPAIR_ANNOTATE_AND_COMPILE -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                SurgicalRepairRouterService.RegionBox box = null;
                if (args.hasNonNull("regionBox") && args.get("regionBox").isObject()) {
                    JsonNode b = args.get("regionBox");
                    box = new SurgicalRepairRouterService.RegionBox(
                            b.path("x").decimalValue(),
                            b.path("y").decimalValue(),
                            b.path("width").decimalValue(),
                            b.path("height").decimalValue());
                }
                var req = new SurgicalRepairRouterService.AnnotateAndCompileRequest(
                        args.path("targetKind").asText(),
                        id(args, "targetId"),
                        args.hasNonNull("frameTimestampMs") ? args.path("frameTimestampMs").longValue() : null,
                        box,
                        args.path("directorComment").asText(),
                        readStringList(args.get("defectTags")),
                        args.path("mediaResourceId").asText(null),
                        args.path("preferredLevel").asText(null),
                        args.path("lockedSeed").asText(null),
                        args.path("firstFrameAnchorMediaId").asText(null),
                        args.path("lastFrameAnchorMediaId").asText(null),
                        args.hasNonNull("upstreamSourceKind") ? args.path("upstreamSourceKind").asText() : null,
                        args.hasNonNull("upstreamSourceId") ? id(args, "upstreamSourceId") : null,
                        args.hasNonNull("autoApplyL1ToTimeline") ? args.path("autoApplyL1ToTimeline").asBoolean() : Boolean.FALSE,
                        args.hasNonNull("timelineManifestId") ? id(args, "timelineManifestId") : null);
                // 允许管理员将下游置为待复核，不授予 MCP 直接覆写已锁时间线的权限。
                var prescription = repairRouterService.annotateAndCompile(
                        projectId, req, actorId, false, canInvalidateProtected);
                return json.object(Map.of("prescription", prescription));
            });
            case REPAIR_PRESCRIPTION_LIST -> {
                String targetKind = args.hasNonNull("targetKind") ? args.path("targetKind").asText() : null;
                Long targetId = args.hasNonNull("targetId") ? id(args, "targetId") : null;
                String status = args.path("status").asText(null);
                var items = repairRouterService.listPrescriptions(projectId, targetKind, targetId, status);
                yield json.object(Map.of("items", items));
            }
            case REPAIR_PRESCRIPTION_ACK -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                long prescriptionId = id(args, "prescriptionId");
                var req = new SurgicalRepairRouterService.AckPrescriptionRequest(
                        args.path("status").asText("ACKNOWLEDGED"),
                        args.path("ackNote").asText(null));
                var updated = repairRouterService.acknowledgePrescription(projectId, prescriptionId, req, actorId);
                return json.object(Map.of("prescription", updated));
            });
            case RUN_CREATE_OR_GET -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                var req = new ProductionRunRuntimeService.CreateOrGetRunRequest(
                        args.path("runCode").asText(),
                        args.path("episodeRange").asText(null),
                        args.path("directorAgentId").asText(null),
                        args.path("reviewerSessionId").asText(null));
                var run = runRuntimeService.createOrGetRun(projectId, req, actorId);
                return json.object(Map.of("run", run));
            });
            case RUN_STAGE_ADVANCE -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                long runId = id(args, "runId");
                var req = new ProductionRunRuntimeService.AdvanceStageRequest(
                        args.path("stageCode").asText(),
                        args.path("action").asText(),
                        args.path("reviewerSessionId").asText(null),
                        args.path("note").asText(null),
                        args.hasNonNull("runEpoch") ? args.path("runEpoch").asLong() : null);
                var run = runRuntimeService.advanceStage(projectId, runId, req, actorId, false);
                return json.object(Map.of("run", run));
            });
            case RUN_BIND_REVIEWER -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                long runId = id(args, "runId");
                var req = new ProductionRunRuntimeService.BindReviewerRequest(
                        args.path("reviewerSessionId").asText(),
                        args.path("forceRebind").asBoolean(false),
                        args.path("reason").asText(null));
                var run = runRuntimeService.bindReviewer(projectId, runId, req, false);
                return json.object(Map.of("run", run));
            });
            case EVENT_SUBSCRIPTION_UPSERT -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                var req = new ReactiveEventOutboxService.UpsertSubscriptionRequest(
                        args.path("subscriberName").asText(),
                        args.path("targetUrl").asText(),
                        args.path("secretKey").asText(null),
                        readStringList(args.get("eventTypes")),
                        args.hasNonNull("active") ? args.path("active").asBoolean() : Boolean.TRUE,
                        args.hasNonNull("timeoutMs") ? args.path("timeoutMs").intValue() : null,
                        args.hasNonNull("maxRetries") ? args.path("maxRetries").intValue() : null);
                var sub = eventOutboxService.upsertSubscription(projectId, req, actorId);
                return json.object(Map.of("subscription", sub));
            });
            case EVENT_OUTBOX_PULL -> {
                if (args.hasNonNull("renderJobId")) {
                    yield json.object(renders.read(projectId, args.path("renderKind").asText(), id(args, "renderJobId")));
                }
                String cursor = args.hasNonNull("afterCursor") ? "afterCursor" : "afterEventId";
                Long afterEventId = args.hasNonNull(cursor) ? args.path(cursor).longValue() : null;
                List<String> eventTypes = readStringList(args.get("eventTypes"));
                Long runId = args.hasNonNull("runId") ? id(args, "runId") : null;
                String consumerId = args.path("consumerId").asText(null);
                Integer limit = args.hasNonNull("limit") ? args.path("limit").intValue() : null;
                if (args.path("waitMs").asInt() > 0) {
                    yield json.object(eventOutboxService.awaitEvents(projectId, afterEventId, eventTypes, runId,
                            consumerId, limit, args.path("waitMs").asInt()));
                }
                yield json.object(eventOutboxService.pullEvents(
                        projectId, afterEventId, eventTypes, runId, consumerId, limit));
            }
            case EVENT_CURSOR_ACK -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                String consumerId = args.path("consumerId").asText();
                long lastEventId = args.path("lastEventId").longValue();
                var cursor = eventOutboxService.acknowledgeCursor(projectId, consumerId, lastEventId);
                return json.object(Map.of("cursor", cursor));
            });
            case TRAJECTORY_RECORD -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                var req = new TrajectoryLedgerService.RecordStepRequest(
                        args.hasNonNull("episodeNumber") ? args.path("episodeNumber").intValue() : null,
                        args.path("targetKind").asText(),
                        id(args, "targetId"),
                        args.hasNonNull("durationSec") ? args.path("durationSec").decimalValue() : null,
                        args.hasNonNull("actionBeatCount") ? args.path("actionBeatCount").intValue() : null,
                        readMap(args.get("promptDimensions")),
                        args.path("promptText").asText(null),
                        readStringList(args.get("refMediaIds")),
                        args.path("modelCode").asText(null),
                        readMap(args.get("modelParams")),
                        args.hasNonNull("precheckScore") ? args.path("precheckScore").decimalValue() : null,
                        args.hasNonNull("gateScore") ? args.path("gateScore").decimalValue() : null,
                        args.path("repairLevel").asText("INITIAL"),
                        args.hasNonNull("computeUnitsCost") ? args.path("computeUnitsCost").intValue() : null,
                        args.path("verdictStatus").asText("PENDING"),
                        args.hasNonNull("recipeId") ? id(args, "recipeId") : null);
                var step = trajectoryLedgerService.recordStep(projectId, req, actorId);
                return json.object(Map.of("step", step));
            });
            case TRAJECTORY_DIFF_GET -> {
                var diff = trajectoryLedgerService.getTrajectoryDiff(
                        projectId, args.path("targetKind").asText(), id(args, "targetId"));
                yield json.object(diff);
            }
            case SHOT_RECIPE_DISTILL -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                var req = new ShotRecipeFlywheelService.DistillRecipeRequest(
                        args.path("scope").asText("PROJECT"),
                        args.path("title").asText(),
                        args.path("genreStyleTag").asText(),
                        args.path("sceneCategory").asText(),
                        args.path("framingScale").asText(),
                        args.path("cameraMotion").asText(),
                        args.hasNonNull("optimalDurationMinSec") ? args.path("optimalDurationMinSec").decimalValue() : null,
                        args.hasNonNull("optimalDurationMaxSec") ? args.path("optimalDurationMaxSec").decimalValue() : null,
                        args.path("continuityLinkMode").asText(null),
                        readMap(args.get("promptSlotSkeleton")),
                        readStringList(args.get("refBindingPattern")),
                        readStringList(args.get("negativeGuardTerms")),
                        readMap(args.get("modelParams")),
                        args.hasNonNull("sourceTargetKind") ? args.path("sourceTargetKind").asText() : null,
                        args.hasNonNull("sourceTargetId") ? id(args, "sourceTargetId") : null,
                        args.hasNonNull("sourceStepId") ? id(args, "sourceStepId") : null);
                var recipe = recipeFlywheelService.distillRecipe(projectId, req, actorId);
                return json.object(Map.of("recipe", recipe));
            });
            case SHOT_RECIPE_RECOMMEND -> {
                BigDecimal dur = args.hasNonNull("targetDurationSec") ? args.path("targetDurationSec").decimalValue() : null;
                var req = new ShotRecipeFlywheelService.RecommendRecipeRequest(
                        args.path("genreStyleTag").asText(null),
                        args.path("sceneCategory").asText(null),
                        args.path("framingScale").asText(null),
                        args.path("cameraMotion").asText(null),
                        dur,
                        args.path("includeGlobal").asBoolean(true),
                        args.hasNonNull("topK") ? args.path("topK").intValue() : 5);
                var recipes = recipeFlywheelService.recommendRecipes(projectId, req);
                yield json.object(Map.of("recipes", recipes));
            }
            case SHOT_RECIPE_FEEDBACK -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                var req = new ShotRecipeFlywheelService.RecipeFeedbackRequest(
                        id(args, "recipeId"),
                        args.path("approved").asBoolean(),
                        args.path("note").asText(null));
                var updated = recipeFlywheelService.recordFeedback(projectId, req);
                return json.object(Map.of("recipe", updated));
            });
            case FLYWHEEL_METRICS_GET -> json.object(recipeFlywheelService.getFlywheelMetrics(projectId));
            default -> throw new IllegalStateException("未处理的 Phase 2B MCP 工具: " + tool);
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

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private Map<String, Object> readMap(JsonNode node) {
        if (node == null || !node.isObject()) {
            return Map.of();
        }
        return json.read(json.write(node), MAP_TYPE);
    }
}

package com.stonewu.fusion.service.mcp;

import com.stonewu.fusion.service.supervision.SupervisionApproval;
import com.stonewu.fusion.service.supervision.season.DecisionCommands;
import org.springframework.beans.factory.annotation.Autowired;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.mcp.McpProjectCredentials.ProjectGrant;
import com.stonewu.fusion.service.supervision.AestheticMemoryService;
import com.stonewu.fusion.service.supervision.BudgetObservabilityService;
import com.stonewu.fusion.service.supervision.DecisionInboxService;
import com.stonewu.fusion.service.supervision.DeterministicGateService;
import com.stonewu.fusion.service.supervision.IdempotencyLedgerService;
import com.stonewu.fusion.service.supervision.ImpactLineageService;
import com.stonewu.fusion.service.supervision.MediaPrecheckService;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetGovernanceState;
import com.stonewu.fusion.service.supervision.TargetLeaseService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.stonewu.fusion.service.mcp.McpProjectValues.id;

/**
 * Fusion MCP 监督与治理工具执行层（能力一至能力五）
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.project-mcp.enabled", havingValue = "true")
class McpProjectSupervision {
    private final TargetGovernanceService governanceService;
    private final TargetLeaseService leaseService;
    private final IdempotencyLedgerService idempotencyLedgerService;
    private final DeterministicGateService gateService;
    private final MediaPrecheckService precheckService;
    private final DecisionInboxService decisionService;
    @Autowired
    private DecisionCommands decisionCommands;
    private final ImpactLineageService lineageService;
    private final AestheticMemoryService aestheticMemoryService;
    private final BudgetObservabilityService budgetService;
    private final CanvasJson json;

    ObjectNode execute(McpProjectTool tool, ProjectGrant grant, ObjectNode args, String key) {
        long projectId = grant.projectId();
        long actorId = grant.actor().userId();
        return switch (tool) {
            case GOVERNANCE_STATE_GET -> {
                String targetKind = args.path("targetKind").asText();
                long targetId = id(args, "targetId");
                var snapshot = governanceService.getSnapshot(projectId, targetKind, targetId);
                var leases = leaseService.listActive(projectId, targetKind, targetId);
                yield json.object(Map.of("governance", snapshot, "activeLeases", leases));
            }
            case GOVERNANCE_STATE_TRANSITION -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                String targetKind = args.path("targetKind").asText();
                long targetId = id(args, "targetId");
                Integer expectedVersion = args.hasNonNull("expectedVersion") ? args.path("expectedVersion").intValue() : null;
                TargetGovernanceState next = TargetGovernanceState.parse(args.path("targetState").asText());
                String reason = args.path("reason").asText(null);
                String overrideToken = args.path("overrideToken").asText(null);
                String holderId = args.path("holderId").asText(null);
                leaseService.requireWriteAllowed(projectId, targetKind, targetId, holderId);
                var snapshot = governanceService.transition(
                        projectId, targetKind, targetId, expectedVersion, next, actorId, reason, overrideToken, false);
                return json.object(Map.of("governance", snapshot));
            });
            case GOVERNANCE_LEASE_ACQUIRE -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                List<TargetLeaseService.LeaseTarget> targets = new ArrayList<>();
                for (JsonNode node : args.path("targets")) {
                    targets.add(new TargetLeaseService.LeaseTarget(
                            node.path("targetKind").asText(),
                            id(node, "targetId")));
                }
                String holderId = args.path("holderId").asText();
                String dispatchId = args.path("dispatchId").asText(null);
                Integer ttlSeconds = args.hasNonNull("ttlSeconds") ? args.path("ttlSeconds").intValue() : null;
                String purpose = args.path("purpose").asText(null);
                var acquired = leaseService.acquire(projectId, targets, holderId, dispatchId, ttlSeconds, purpose);
                return json.object(Map.of("leases", acquired));
            });
            case GOVERNANCE_LEASE_RENEW -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                var renewed = leaseService.renew(
                        projectId,
                        args.path("leaseToken").asText(),
                        args.path("holderId").asText(null),
                        args.hasNonNull("ttlSeconds") ? args.path("ttlSeconds").intValue() : null);
                return json.object(Map.of("lease", renewed));
            });
            case GOVERNANCE_LEASE_RELEASE -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                var released = leaseService.release(
                        projectId,
                        args.path("leaseToken").asText(),
                        args.path("holderId").asText(null));
                return json.object(Map.of("lease", released));
            });
            case GOVERNANCE_LEASE_LIST -> {
                String targetKind = args.hasNonNull("targetKind") ? args.path("targetKind").asText() : null;
                Long targetId = args.hasNonNull("targetId") ? id(args, "targetId") : null;
                var leases = leaseService.listActive(projectId, targetKind, targetId);
                yield json.object(Map.of("leases", leases));
            }
            case GOVERNANCE_GATE_CHECK -> {
                Long episodeId = args.hasNonNull("episodeId") ? id(args, "episodeId") : null;
                boolean requireMedia = args.path("requireMediaReady").asBoolean(false);
                var report = gateService.evaluate(projectId, episodeId, requireMedia);
                yield json.object(report);
            }
            case MEDIA_PRECHECK_RUN -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                String targetKind = args.path("targetKind").asText();
                long targetId = id(args, "targetId");
                String mediaResourceId = args.path("mediaResourceId").asText(null);
                String mediaUrl = args.path("mediaUrl").asText(null);
                Double expectedDurationSec = args.hasNonNull("expectedDurationSec")
                        ? args.path("expectedDurationSec").asDouble() : null;
                String expectedDialogue = args.path("expectedDialogue").asText(null);
                String recognizedSubtitle = args.path("recognizedSubtitleText").asText(null);
                boolean expectAudio = args.path("expectAudio").asBoolean(false);
                var req = new MediaPrecheckService.PrecheckRequest(
                        projectId, targetKind, targetId, mediaResourceId, mediaUrl,
                        expectedDurationSec, expectedDialogue, recognizedSubtitle, expectAudio, actorId);
                var report = precheckService.runPrecheck(req, grant.actor());
                return json.object(report);
            });
            case MEDIA_PRECHECK_GET -> {
                String targetKind = args.path("targetKind").asText();
                long targetId = id(args, "targetId");
                var report = precheckService.getLatest(projectId, targetKind, targetId);
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("found", report != null);
                result.put("report", report);
                yield json.object(result);
            }
            case DECISION_SUBMIT -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                SupervisionApproval.requireManager(!args.hasNonNull("requesterRole")
                        || "AGENT".equals(args.path("requesterRole").asText()));
                if (args.has("scopeIds")) {
                    var scopes = new ArrayList<DecisionCommands.Scope>();
                    for (var item : args.get("scopeIds")) {
                        scopes.add(new DecisionCommands.Scope(id(item, "id"), null,
                                item.get("targetVersion").intValue(), item.get("dependencyDigest").asText()));
                    }
                    var batch = new DecisionCommands.Batch(args.path("action").asText(null), scopes,
                            args.path("summary").asText(null), args.path("category").asText(null),
                            args.path("targetKind").asText(null), args.path("title").asText(null),
                            args.has("runId") ? id(args, "runId") : null);
                    return json.object(Map.of("results", decisionCommands.submit(projectId, batch)));
                }
                if (args.hasNonNull("action")) {
                    SupervisionApproval.requireManager("freezeDelivery".equals(args.path("action").asText()));
                    var request = decisionService.requestFreeze(projectId, id(args, "episodeId"),
                            args.hasNonNull("runId") ? id(args, "runId") : null, actorId);
                    return json.object(Map.of("decision", request));
                }
                List<Long> targetIds = null;
                if (args.hasNonNull("targetIds")) {
                    targetIds = new ArrayList<>();
                    for (JsonNode n : args.path("targetIds")) {
                        targetIds.add(McpProjectValues.parseId(n, "targetIds"));
                    }
                }
                Map<String, Object> evidence = new LinkedHashMap<>();
                if (args.hasNonNull("evidence") && args.get("evidence").isObject()) {
                    args.get("evidence").fields().forEachRemaining(entry -> evidence.put(entry.getKey(), entry.getValue()));
                }
                var req = new DecisionInboxService.SubmitDecisionRequest(
                        args.path("decisionType").asText(),
                        args.path("category").asText(),
                        args.path("title").asText(),
                        args.path("summary").asText(null),
                        args.hasNonNull("targetKind") ? args.path("targetKind").asText() : null,
                        args.hasNonNull("targetId") ? id(args, "targetId") : null,
                        targetIds,
                        evidence,
                        "AGENT",
                        args.hasNonNull("requestedBudgetUnits") ? args.path("requestedBudgetUnits").intValue() : null,
                        args.path("enforceGateCheck").asBoolean(false));
                var created = decisionService.submit(projectId, req, actorId);
                return json.object(Map.of("decision", created));
            });
            case DECISION_LIST -> {
                String status = args.path("status").asText(null);
                String decisionType = args.path("decisionType").asText(null);
                var items = decisionService.list(projectId, status, decisionType);
                yield json.object(Map.of("items", items));
            }
            case DECISION_GET -> {
                long decisionId = id(args, "decisionId");
                var item = decisionService.get(projectId, decisionId);
                yield json.object(Map.of("decision", item));
            }
            case LINEAGE_SYNC -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                if (args.hasNonNull("edges")) {
                    for (JsonNode edge : args.path("edges")) {
                        lineageService.addEdge(
                                projectId,
                                edge.path("upstreamKind").asText(),
                                id(edge, "upstreamId"),
                                edge.path("downstreamKind").asText(),
                                id(edge, "downstreamId"),
                                edge.path("relationType").asText("DEPENDS_ON"));
                    }
                }
                var synced = lineageService.syncFromProject(projectId);
                return json.object(Map.of("edgeCount", synced.size(), "edges", synced));
            });
            case LINEAGE_MANIFEST_GET -> {
                var manifest = lineageService.getMinimalRerunManifest(projectId);
                yield json.object(manifest);
            }
            case AESTHETIC_CONTEXT_GET -> {
                var context = aestheticMemoryService.getProjectContext(projectId);
                yield json.object(context);
            }
            case OBSERVABILITY_FUNNEL_GET -> {
                var funnel = budgetService.getPipelineFunnel(projectId);
                yield json.object(funnel);
            }
            default -> throw new IllegalStateException("未处理的监督工具: " + tool);
        };
    }
}

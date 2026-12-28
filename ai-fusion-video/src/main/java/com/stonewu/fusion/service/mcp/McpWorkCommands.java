package com.stonewu.fusion.service.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.generation.job.PaidDispatchService;
import com.stonewu.fusion.service.mcp.McpProjectCredentials.ProjectGrant;
import com.stonewu.fusion.service.supervision.BoundedSelfHealService;
import com.stonewu.fusion.service.supervision.DecisionInboxService;
import com.stonewu.fusion.service.supervision.IdempotencyLedgerService;
import com.stonewu.fusion.service.supervision.phase3a.NarrativeBeatEpistemicService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Map;
import static com.stonewu.fusion.service.mcp.McpProjectValues.id;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.project-mcp.enabled", havingValue = "true")
class McpWorkCommands {
    private final IdempotencyLedgerService requests;
    private final NarrativeBeatEpistemicService narrative;
    private final DecisionInboxService decisions;
    private final BoundedSelfHealService repairs;
    private final PaidDispatchService paid;
    private final CanvasJson json;
    private final McpHandoverService handovers;

    ObjectNode execute(McpProjectTool tool, ProjectGrant grant, ObjectNode args) {
        long project = grant.projectId();
        if (tool == McpProjectTool.WORK_HANDOVER && args.hasNonNull("action")
                && !"CREATE".equals(args.path("action").asText())) {
            return handovers.execute(grant, args);
        }
        int version = args.path("expectedVersion").asInt();
        return McpSupervisionArguments.write(requests, grant, tool, args, () -> switch (tool) {
            case NARRATIVE_GATE_COMMIT -> json.object(narrative.commitGate(project, id(args, "episodeId"),
                    args.path("episodeNumber").asInt(), version));
            case TABLE_READ_REQUEST, ANIMATIC_REQUEST -> {
                boolean audio = tool == McpProjectTool.TABLE_READ_REQUEST;
                var review = decisions.requestReview(project, id(args, "runId"), audio,
                        id(args, audio ? "episodeId" : "manifestId"), version, grant.actor().userId());
                yield json.object(Map.of("decisionId", review.id().toString(), "decisionVersion", review.version(),
                        "targetKind", review.targetKind(), "targetId", review.targetId().toString(),
                        "targetVersion", review.evidence().get("targetVersion"), "status", review.status(),
                        "dependencyDigest", review.evidence().get("dependencyDigest"), "runId", args.path("runId")));
            }
            case SELF_HEAL -> {
                JsonNode r = args.get("region");
                var tiers = new ArrayList<String>();
                args.get("modelTiers").forEach(tier -> tiers.add(tier.asText()));
                var request = new BoundedSelfHealService.Request(args.path("requestId").asText(), id(args, "runId"),
                        args.path("runEpoch").asLong(), id(args, "shotId"), version, args.path("faultCode").asText(),
                        args.path("timecodeStartMs").asLong(), args.path("timecodeEndMs").asLong(),
                        new BoundedSelfHealService.Region(r.path("x").asDouble(), r.path("y").asDouble(),
                                r.path("w").asDouble(), r.path("h").asDouble()), args.path("audioShiftMs").asInt(), tiers);
                var candidate = repairs.repair(project, request, grant.actor());
                var result = json.object(Map.of("candidateId", candidate.getId().toString(),
                        "status", candidate.getStatus(), "shotId", args.path("shotId")));
                if (candidate.getDecisionId() != null) {
                    result.put("decisionId", candidate.getDecisionId().toString()).put("verdict", "ESCALATED_TO_HUMAN");
                } else if ("PROMOTED".equals(candidate.getStatus())) {
                    result.put("status", "PENDING");
                }
                yield result;
            }
            case WORK_HANDOVER -> {
                if ("CREATE".equals(args.path("action").asText())) {
                    yield handovers.execute(grant, args);
                }
                String digest = McpProjectCredentials.digest(args.path("summary").asText());
                if (!digest.equals(args.path("summaryDigest").asText())) {
                    throw McpProjectFailure.invalid("summaryDigest", "请核对交接摘要");
                }
                paid.verifyRun(project, id(args, "runId"), args.path("runEpoch").asLong());
                yield json.object(Map.of("status", "VALIDATED", "summaryDigest", digest,
                        "runId", args.path("runId"), "runEpoch", args.path("runEpoch")));
            }
            default -> throw new IllegalArgumentException("不支持的编排命令");
        });
    }
}

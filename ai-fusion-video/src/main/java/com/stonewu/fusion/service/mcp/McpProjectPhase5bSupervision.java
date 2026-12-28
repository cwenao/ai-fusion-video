package com.stonewu.fusion.service.mcp;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.mcp.McpProjectCredentials.ProjectGrant;
import com.stonewu.fusion.service.supervision.IdempotencyLedgerService;
import com.stonewu.fusion.service.supervision.phase5b.AttentionTriageAndCanvasRedlineService;
import com.stonewu.fusion.service.supervision.phase5b.StudioIpVaultAndCanonHandoverService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.stonewu.fusion.service.supervision.CritiqueRulePromotionService;
import com.stonewu.fusion.service.supervision.CritiqueObservations;
import java.util.Map;
import java.util.List;

import static com.stonewu.fusion.dto.supervision.phase5b.Phase5b.*;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.project-mcp.enabled", havingValue = "true")
class McpProjectPhase5bSupervision {
    private final AttentionTriageAndCanvasRedlineService attention;
    private final StudioIpVaultAndCanonHandoverService studio;
    private final IdempotencyLedgerService ledger;
    private final CanvasJson json;
    private final CritiqueRulePromotionService rules;
    private final CritiqueObservations observations;

    ObjectNode execute(McpProjectTool tool, ProjectGrant grant, ObjectNode args) {
        if (tool == McpProjectTool.ATTENTION_TRIAGE_DECIDE) {
            throw humanRequired();
        }
        var actor = grant.actor();
        long project = grant.projectId();
        var body = McpSupervisionArguments.payload(args);
        if (tool == McpProjectTool.CRITIQUE_RULE_QUERY) {
            String action = body.path("action").asText();
            if ("LIST".equals(action)) {
                return json.object(Map.of("rules", rules.list(project, null)));
            }
            long id = McpProjectValues.id(body, "ruleId");
            return switch (action) {
                case "GET" -> json.object(rules.get(project, id));
                case "REPLAY" -> json.object(rules.replay(project, id));
                case "COMPLIANCE_STATS" -> json.object(observations.stats(project, id,
                        body.has("episodeId") ? McpProjectValues.id(body, "episodeId") : null,
                        body.has("characterId") ? McpProjectValues.id(body, "characterId") : null));
                default -> throw humanRequired();
            };
        }
        if (tool == McpProjectTool.PHASE5B_OVERVIEW_GET) {
            return json.object(studio.overview(project, decode(body, Build.class).episodeId(), actor));
        }
        var result = ledger.executeIdempotent(project, actor.userId(), tool.toolName(), args.path("requestId").asText(),
                body, () -> {
                    Object data = switch (tool) {
                        case CRITIQUE_RULE_DRAFT -> rules.draft(project,
                                decode(body, CritiqueRulePromotionService.Draft.class), actor.userId());
                        case ATTENTION_TRIAGE_BUILD -> attention.buildAttentionTriage(project, decode(body, Build.class), actor);
                        case CANVAS_REDLINE_TO_PRESCRIPTION -> attention.compileCanvasRedlineToPrescription(
                                project, decode(body, Redline.class), actor);
                        case STUDIO_IP_VAULT_PROMOTE -> studio.promote(project, decode(body, Promote.class), actor);
                        case STUDIO_IP_VAULT_FORK -> studio.forkVaultItemToProject(project, decode(body, Fork.class), actor);
                        case SEASON_CANON_HANDOVER -> studio.executeSeasonCanonHandover(project, decode(body, Handover.class), actor);
                        default -> throw new IllegalArgumentException(tool.name());
                    };
                    return new IdempotencyLedgerService.LedgerResult(null, json.object(data), false);
                });
        return result.receipt().deepCopy().put("replayed", result.replayed());
    }

    private <T> T decode(ObjectNode body, Class<T> type) {
        try {
            // 协议将编号声明为十进制字符串。仅转换这些已验证字段，数量、时间等仍严格按类型读取。
            var input = body.deepCopy();
            for (String field : List.of("episodeId", "previewId", "sourceAssetId", "vaultItemId", "targetId",
                    "voiceShotId", "sourceId", "sourceProjectId", "sourceFinalEpisodeId", "targetEntryEpisodeId")) {
                if (input.hasNonNull(field)) {
                    input.put(field, McpProjectValues.id(input, field));
                }
            }
            for (var name : List.of("characterIds", "sceneIds")) {
                if (input.hasNonNull(name) && !input.path(name).isEmpty()) {
                    var values = input.putArray(name);
                    McpProjectValues.ids(body, name).forEach(values::add);
                }
            }
            if (input.hasNonNull("targetShotIds")) {
                var ids = input.putArray("targetShotIds");
                McpProjectValues.ids(body, "targetShotIds").forEach(ids::add);
            }
            return McpSupervisionArguments.decode(input, type);
        } catch (IllegalArgumentException ex) {
            throw bad("请检查编号及操作参数");
        }
    }
}

package com.stonewu.fusion.service.mcp;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.mcp.McpProjectCredentials.ProjectGrant;
import com.stonewu.fusion.service.supervision.IdempotencyLedgerService;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.phase4b.AgentWorkbenchAndWorldContinuityService;
import com.stonewu.fusion.service.supervision.phase4b.ExecutiveBriefAndDirectiveService;
import com.stonewu.fusion.service.supervision.phase4b.ReleasePackagerAndRetentionFlywheelService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.stonewu.fusion.service.mcp.McpProjectValues.id;

/**
 * Fusion MCP Phase 4B 16 个新增工具独立执行层。
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.project-mcp.enabled", havingValue = "true")
class McpProjectPhase4bSupervision {
    private static final TypeReference<Map<String, Integer>> INT_MAP = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, Long>> LONG_MAP = new TypeReference<>() {
    };

    private final AgentWorkbenchAndWorldContinuityService workbenchService;
    private final ExecutiveBriefAndDirectiveService executiveService;
    private final ReleasePackagerAndRetentionFlywheelService releaseService;
    private final IdempotencyLedgerService idempotencyLedgerService;
    private final CanvasJson json;

    ObjectNode execute(McpProjectTool tool, ProjectGrant grant, ObjectNode args, String key) {
        long projectId = grant.projectId();
        long actorId = grant.actor().userId();
        return switch (tool) {
            case WORKBENCH_CHECKOUT -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                var req = new AgentWorkbenchAndWorldContinuityService.CheckoutRequest(
                        args.hasNonNull("runId") ? id(args, "runId") : null,
                        args.path("stageCode").asText(),
                        args.path("scopeTargetKey").asText(),
                        args.path("holderId").asText(),
                        args.path("dispatchId").asText(null),
                        args.hasNonNull("episodeNo") ? args.path("episodeNo").intValue() : null,
                        args.hasNonNull("tokenBudget") ? args.path("tokenBudget").intValue() : null,
                        args.hasNonNull("leaseTtlSeconds") ? args.path("leaseTtlSeconds").intValue() : null,
                        args.hasNonNull("maxBytes") ? args.path("maxBytes").intValue() : null,
                        args.hasNonNull("maxEstimatedTokens") ? args.path("maxEstimatedTokens").intValue() : null);
                return json.object(Map.of("session", workbenchService.checkoutWorkbench(projectId, req, actorId)));
            });
            case WORKBENCH_COMMIT_STAGE -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                var req = new AgentWorkbenchAndWorldContinuityService.CommitRequest(
                        id(args, "sessionId"),
                        args.path("holderId").asText(),
                        List.of(),
                        args.hasNonNull("abort") ? args.path("abort").asBoolean() : Boolean.FALSE,
                        args.path("commitNote").asText(null), McpSupervisionArguments.proofs(args));
                return json.object(Map.of("session", workbenchService.commitWorkbenchStage(projectId, req, actorId)));
            });
            case WORLD_STATE_DELTA_APPLY -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                var req = new AgentWorkbenchAndWorldContinuityService.WorldStateDeltaRequest(
                        args.path("episodeNo").intValue(),
                        args.path("entityKey").asText(),
                        args.path("entryLocationSceneCode").asText(null),
                        args.hasNonNull("entryActiveVariantId") ? id(args, "entryActiveVariantId") : null,
                        args.path("entryInjuryStateTag").asText(null),
                        args.hasNonNull("entryProps") ? readStringList(args.get("entryProps")) : null,
                        args.path("entryTimelineMarker").asText(null),
                        args.hasNonNull("variantSwitch") ? id(args, "variantSwitch") : null,
                        args.path("injuryUpdate").asText(null),
                        readStringList(args.get("propAcquire")),
                        readStringList(args.get("propLose")),
                        args.path("locationMove").asText(null),
                        readIntMap(args.get("relationshipDelta")),
                        args.path("timelineMarker").asText(null),
                        args.hasNonNull("lockExitSnapshot") ? args.path("lockExitSnapshot").asBoolean() : Boolean.FALSE,
                        optText(args, "holderId"),
                        optText(args, "dispatchId"),
                        optText(args, "overrideToken"));
                return json.object(Map.of("snapshot", workbenchService.applyWorldStateDelta(projectId, req, actorId, false)));
            });
            case WORLD_STATE_CONTINUITY_GATE -> json.object(workbenchService.evaluateWorldStateContinuityGate(
                    projectId,
                    args.path("fromEpisodeNo").intValue(),
                    args.path("toEpisodeNo").intValue()));
            case GOLDEN_DRIFT_EVALUATE -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                var req = new AgentWorkbenchAndWorldContinuityService.EvaluateGoldenDriftRequest(
                        args.path("episodeNo").intValue(),
                        args.hasNonNull("baselineEpisodeNo") ? args.path("baselineEpisodeNo").intValue() : null,
                        args.path("baselineMediaId").asText(null),
                        args.path("candidateMediaId").asText(null),
                        args.hasNonNull("identityFeatureDrift") ? args.path("identityFeatureDrift").doubleValue() : null,
                        readStringList(args.get("dialogueLines")),
                        readStringList(args.get("forbiddenPhrases")),
                        args.hasNonNull("circuitTripThreshold") ? args.path("circuitTripThreshold").doubleValue() : null,
                        args.hasNonNull("haltAutopilotOnTrip") ? args.path("haltAutopilotOnTrip").asBoolean() : Boolean.TRUE,
                        args.hasNonNull("episodeId") ? id(args, "episodeId") : null,
                        args.hasNonNull("characterId") ? id(args, "characterId") : null);
                return json.object(Map.of("audit", workbenchService.evaluateGoldenDrift(projectId, req, grant.actor())));
            });
            case DEAD_END_MEMORY_RECORD_OR_LIST -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                String action = args.path("action").asText("LIST");
                if ("RECORD".equalsIgnoreCase(action)) {
                    var req = new AgentWorkbenchAndWorldContinuityService.DeadEndMemoryRequest(
                            action,
                            args.path("scopeTargetKey").asText(null),
                            args.path("stageCode").asText(null),
                            args.path("signatureHash").asText(null),
                            args.path("failedMutationSummary").asText(null),
                            args.path("rejectionCode").asText(null),
                            args.path("avoidanceDirective").asText(null),
                            true);
                    return json.object(Map.of("memory", workbenchService.recordDeadEndMemory(projectId, req)));
                }
                boolean activeOnly = !args.hasNonNull("activeOnly") || args.path("activeOnly").asBoolean();
                return json.object(Map.of("memories", workbenchService.listDeadEndMemories(
                        projectId,
                        args.path("scopeTargetKey").asText(null),
                        args.path("stageCode").asText(null),
                        activeOnly)));
            });
            case EXECUTIVE_BRIEF_GENERATE_OR_GET -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                boolean force = args.hasNonNull("forceRegenerate") && args.path("forceRegenerate").asBoolean();
                return json.object(Map.of("brief", executiveService.generateOrGetExecutiveBrief(
                        projectId, id(args, "decisionId"), force)));
            });
            case EXECUTIVE_BRIEF_CHOOSE_OPTION -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                var req = new ExecutiveBriefAndDirectiveService.ChooseOptionRequest(
                        args.path("selectedOptionCode").asText(),
                        args.path("note").asText(null),
                        args.hasNonNull("overrideTtlMinutes") ? args.path("overrideTtlMinutes").intValue() : null);
                return json.object(executiveService.chooseExecutiveBriefOption(
                        projectId, id(args, "decisionId"), req, actorId, false));
            });
            case DIRECTOR_DIRECTIVE_DRY_RUN -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                var selector = parseScopeSelector(args.get("scopeSelector"));
                var actions = parsePatchActions(args.get("patchActions"));
                var req = new ExecutiveBriefAndDirectiveService.DryRunDirectiveRequest(
                        args.path("directiveCode").asText(null),
                        args.path("rawDirectiveText").asText(null),
                        selector,
                        actions);
                var preview = executiveService.dryRunDirectorDirective(projectId, req);
                var input = new ExecutiveBriefAndDirectiveService.DryRunDirectiveRequest(preview.directiveCode(),
                        req.rawDirectiveText(), selector, actions);
                return json.object(Map.of("directive", preview, "request", input));
            });
            case DIRECTOR_DIRECTIVE_EXECUTE -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                var req = new ExecutiveBriefAndDirectiveService.ExecuteDirectiveRequest(
                        args.path("directiveCode").asText(),
                        args.hasNonNull("confirmBreakLocks") ? args.path("confirmBreakLocks").asBoolean() : Boolean.FALSE,
                        args.hasNonNull("propagateDirty") ? args.path("propagateDirty").asBoolean() : Boolean.FALSE,
                        args.path("executionNote").asText(null),
                        optText(args, "holderId"),
                        optText(args, "dispatchId"),
                        optText(args, "overrideToken"));
                var preview = idempotencyLedgerService.directivePreview(projectId, req.directiveCode());
                if (preview != null && preview.has("request")) {
                    var input = json.read(preview.get("request").toString(),
                            ExecutiveBriefAndDirectiveService.DryRunDirectiveRequest.class);
                    executiveService.confirmDirective(projectId, input, preview.at("/directive/previewDigest").asText());
                }
                return json.object(Map.of("directive", executiveService.executeDirectorDirective(
                        projectId, req, actorId, false)));
            });
            case DIRECTOR_DIRECTIVE_LIST -> json.object(Map.of("directives", executiveService.listDirectorDirectives(
                    projectId, args.path("status").asText(null))));
            case RELEASE_SAFE_ZONE_PRECHECK -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                var req = new ReleasePackagerAndRetentionFlywheelService.SafeZonePrecheckRequest(
                        id(args, "episodeId"),
                        args.path("platformProfile").asText(),
                        args.path("masterVideoMediaId").asText(),
                        optText(args, "holderId"),
                        optText(args, "dispatchId"),
                        optText(args, "overrideToken"));
                return json.object(Map.of("bundle", releaseService.precheckReleaseSafeZone(
                        projectId, req, grant.actor(), false)));
            });
            case RELEASE_BUNDLE_PACKAGE -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                var req = new ReleasePackagerAndRetentionFlywheelService.BundlePackageRequest(
                        id(args, "episodeId"),
                        args.path("platformProfile").asText(),
                        args.path("masterVideoMediaId").asText(),
                        args.path("coverTitle").asText(null),
                        args.path("coverBadgeText").asText(null),
                        args.hasNonNull("hookDurationSec") ? args.path("hookDurationSec").doubleValue() : null,
                        args.path("sourceRunId").asText(null),
                        optText(args, "holderId"),
                        optText(args, "dispatchId"),
                        optText(args, "overrideToken"));
                return json.object(Map.of("bundle", releaseService.packageReleaseBundle(
                        projectId, req, grant.actor(), false)));
            });
            case RETENTION_TELEMETRY_INGEST -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                var req = new ReleasePackagerAndRetentionFlywheelService.IngestRetentionRequest(
                        id(args, "episodeId"),
                        args.path("platformProfile").asText(),
                        args.hasNonNull("sampleViews") ? args.path("sampleViews").longValue() : 0L,
                        args.hasNonNull("hook3sRetentionRate") ? args.path("hook3sRetentionRate").doubleValue() : 0.0,
                        args.hasNonNull("completionRate") ? args.path("completionRate").doubleValue() : 0.0,
                        args.hasNonNull("paywallConversionRate") ? args.path("paywallConversionRate").doubleValue() : 0.0,
                        readBuckets(args.get("timecodeBuckets")),
                        optText(args, "holderId"),
                        optText(args, "dispatchId"),
                        optText(args, "overrideToken"));
                return json.object(Map.of("curve", releaseService.ingestRetentionTelemetry(projectId, req, false)));
            });
            case RETENTION_ATTRIBUTION_ANALYZE -> McpSupervisionArguments.write(idempotencyLedgerService, grant, tool, args, () -> {
                var req = new ReleasePackagerAndRetentionFlywheelService.AnalyzeAttributionRequest(
                        args.hasNonNull("telemetryId") ? id(args, "telemetryId") : null,
                        args.hasNonNull("episodeId") ? id(args, "episodeId") : null,
                        args.path("platformProfile").asText(null),
                        readLongKeyLongMap(args.get("shotRecipeBindings")),
                        args.hasNonNull("writeBackRecipeWeights")
                                ? args.path("writeBackRecipeWeights").asBoolean()
                                : Boolean.FALSE,
                        optText(args, "holderId"),
                        optText(args, "dispatchId"),
                        optText(args, "overrideToken"));
                return json.object(Map.of("attributions", releaseService.analyzeRetentionAttribution(projectId, req, false)));
            });
            case RETENTION_PLAYBOOK_RECOMMENDATIONS -> json.object(
                    releaseService.getRetentionPlaybookRecommendations(
                            projectId, args.hasNonNull("episodeId") ? id(args, "episodeId") : null));
            default -> throw new IllegalStateException("未处理的 Phase 4B MCP 工具: " + tool);
        };
    }

    private ExecutiveBriefAndDirectiveService.ScopeSelector parseScopeSelector(JsonNode node) {
        if (node == null || !node.isObject()) {
            return null;
        }
        return new ExecutiveBriefAndDirectiveService.ScopeSelector(
                readIntList(node.get("episodeNumbers")),
                node.path("sceneKeyword").asText(null),
                node.path("emotionKeyword").asText(null),
                node.path("characterKeyword").asText(null),
                node.path("shotTier").asText(null),
                readLongList(node.get("explicitShotIds")));
    }

    private ExecutiveBriefAndDirectiveService.PatchActions parsePatchActions(JsonNode node) {
        if (node == null || !node.isObject()) {
            return null;
        }
        return new ExecutiveBriefAndDirectiveService.PatchActions(
                node.hasNonNull("maxDurationSec")
                        ? node.get("maxDurationSec").doubleValue() : null,
                node.path("appendNegativeGuard").asText(null),
                node.hasNonNull("bgmDuckingDb")
                        ? node.get("bgmDuckingDb").doubleValue() : null,
                node.path("lutPreset").asText(null),
                node.path("motionPreset").asText(null),
                node.path("setShotTier").asText(null),
                node.path("panelLayout").asText(null),
                node.path("speedlineStyle").asText(null),
                node.path("acousticSpacePreset").asText(null));
    }

    private List<ReleasePackagerAndRetentionFlywheelService.TimecodeBucket> readBuckets(JsonNode node) {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<ReleasePackagerAndRetentionFlywheelService.TimecodeBucket> list = new ArrayList<>();
        for (JsonNode item : node) {
            list.add(new ReleasePackagerAndRetentionFlywheelService.TimecodeBucket(
                    item.path("startMs").longValue(),
                    item.path("endMs").longValue(),
                    item.path("retentionPct").doubleValue()));
        }
        return list;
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

    private List<Long> readLongList(JsonNode node) {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<Long> list = new ArrayList<>();
        for (JsonNode item : node) {
            if (item == null || item.isNull()) {
                continue;
            }
            if (item.isIntegralNumber()) {
                if (!item.canConvertToLong()) {
                    throw SupervisionException.invalid("explicitShotIds 数值超出有效整数范围");
                }
                long val = item.longValue();
                if (val <= 0) {
                    throw SupervisionException.invalid("explicitShotIds 必须为正整数: " + val);
                }
                list.add(val);
            } else {
                list.add(parsePositiveLong(item.asText(), "explicitShotIds"));
            }
        }
        return list;
    }

    private Map<String, Integer> readIntMap(JsonNode node) {
        if (node == null || !node.isObject()) {
            return Map.of();
        }
        Map<String, Integer> parsed = json.read(json.write(node), INT_MAP);
        return parsed == null ? Map.of() : new LinkedHashMap<>(parsed);
    }

    private Map<Long, Long> readLongKeyLongMap(JsonNode node) {
        if (node == null || !node.isObject()) {
            return Map.of();
        }
        Map<String, Long> parsed;
        try {
            parsed = json.read(json.write(node), LONG_MAP);
        } catch (RuntimeException ex) {
            throw SupervisionException.invalid("shotRecipeBindings 键值必须为有效整数 ID");
        }
        if (parsed == null) {
            return Map.of();
        }
        Map<Long, Long> out = new LinkedHashMap<>();
        for (Map.Entry<String, Long> entry : parsed.entrySet()) {
            long shotId = parsePositiveLong(entry.getKey(), "shotRecipeBindings.shotId");
            Long recipeId = entry.getValue();
            if (recipeId == null || recipeId <= 0) {
                throw SupervisionException.invalid("shotRecipeBindings.recipeId 必须为正整数");
            }
            out.put(shotId, recipeId);
        }
        return out;
    }

    private long parsePositiveLong(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            throw SupervisionException.invalid(field + " 必须为正整数");
        }
        try {
            long val = Long.parseLong(raw.trim());
            if (val <= 0) {
                throw SupervisionException.invalid(field + " 必须为正整数");
            }
            return val;
        } catch (NumberFormatException ex) {
            throw SupervisionException.invalid(field + " 格式非法，必须为正整数: " + raw);
        }
    }

    private String optText(JsonNode node, String field) {
        if (node == null || !node.hasNonNull(field)) {
            return null;
        }
        String val = node.get(field).asText();
        return (val == null || val.isBlank()) ? null : val.trim();
    }
}

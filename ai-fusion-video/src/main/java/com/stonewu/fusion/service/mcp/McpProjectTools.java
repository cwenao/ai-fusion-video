package com.stonewu.fusion.service.mcp;

import com.stonewu.fusion.service.supervision.phase2b.ProjectReadModel;
import io.modelcontextprotocol.spec.McpSchema.ReadResourceResult;
import io.modelcontextprotocol.spec.McpSchema.TextResourceContents;
import java.util.regex.Pattern;
import com.stonewu.fusion.service.storyboard.retake.StoryboardRetakes;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasErrorCode;
import com.stonewu.fusion.service.canvas.model.CanvasException;
import com.stonewu.fusion.service.canvas.model.CanvasValueType;
import com.stonewu.fusion.service.generation.job.GenerationJobException;
import com.stonewu.fusion.service.mcp.McpProjectCredentials.Grant;
import com.stonewu.fusion.service.mcp.McpProjectCredentials.ProjectGrant;
import com.stonewu.fusion.service.mcp.McpProjectResources.PageRequest;
import com.stonewu.fusion.service.media.model.MediaException;
import com.stonewu.fusion.service.resource.ResourceCommandService;
import com.stonewu.fusion.service.resource.StoryboardFields;
import com.stonewu.fusion.service.resource.model.*;
import com.stonewu.fusion.service.supervision.BusinessIntentLedger;
import com.stonewu.fusion.service.supervision.season.SeasonChanges;
import com.stonewu.fusion.service.supervision.season.SeasonIntent;
import com.stonewu.fusion.service.supervision.season.SeasonProvider;
import com.stonewu.fusion.service.supervision.SupervisionApproval;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.SupervisionRequestContext;
import com.stonewu.fusion.service.supervision.runtime.PrincipalScope;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.stonewu.fusion.service.canvas.model.CanvasValueType.*;
import static com.stonewu.fusion.service.mcp.McpProjectValues.id;
import com.stonewu.fusion.service.supervision.OverrideRedaction;
import static com.stonewu.fusion.service.mcp.McpProjectValues.ids;
import static com.stonewu.fusion.service.resource.AssetFields.IMAGE_PROMPT;

@Slf4j
@Component
@ConditionalOnProperty(name = "app.project-mcp.enabled", havingValue = "true")
class McpProjectTools {
    private static final Set<String> SHOT_PROMPTS = Set.of("firstFramePrompt", "lastFramePrompt", "videoPrompt");

    private static final Pattern RESOURCE = Pattern.compile(
            "fusion://(?:projects/([1-9][0-9]{0,18})|current)/([a-z/-]+)(?:\\?([a-zA-Z0-9=&]+))?");
    @Autowired
    private ProjectReadModel readModel;
    @Autowired
    private McpMediaTransferService transfers;
    private static final Pattern CHUNK = Pattern.compile(
            "fusion://projects/([1-9][0-9]{0,18})/media/([0-9a-f-]{36})/chunks/([0-9]{1,3})");
    @Autowired
    private McpWorkCommands work;
    @Autowired
    private SeasonIntent season;
    @Autowired
    private SeasonChanges changes;
    @Autowired
    private BusinessIntentLedger intents;

    private static long resourceNumber(String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException invalid) {
            throw McpProjectFailure.invalid("uri", "资源编号或分页参数超出范围");
        }
    }

    ReadResourceResult read(Grant grant, String uri) {
        var block = CHUNK.matcher(uri);
        if (block.matches()) {
            var target = credentials.recheckRead(grant, resourceNumber(block.group(1)));
            var data = transfers.download(target, block.group(2), Integer.parseInt(block.group(3)));
            return new ReadResourceResult(List.of(new TextResourceContents(uri, "application/json", json.write(data))));
        }
        var match = RESOURCE.matcher(uri);
        if (!match.matches()) {
            throw McpProjectFailure.invalid("uri", "资源地址无效");
        }
        long project = match.group(1) == null ? grant.projectId() : resourceNumber(match.group(1));
        credentials.recheckRead(grant, project);
        Map<String, Long> params = new LinkedHashMap<>();
        if (match.group(3) != null) {
            for (String pair : match.group(3).split("&", -1)) {
                var field = pair.split("=", -1);
                if (field.length != 2 || !Set.of("limit", "cursor", "runId").contains(field[0])
                        || !field[1].matches("[0-9]{1,19}") || params.put(field[0], resourceNumber(field[1])) != null) {
                    throw McpProjectFailure.invalid("uri", "资源分页参数无效");
                }
            }
        }
        if (params.getOrDefault("runId", 1L) == 0L || params.getOrDefault("limit", 50L) < 1
                || params.getOrDefault("limit", 50L) > 100) {
            throw McpProjectFailure.invalid("uri", "请检查批次编号，每页数量应为 1 至 100");
        }
        var page = readModel.read(project, match.group(2), params.get("runId"), params.getOrDefault("cursor", 0L),
                params.getOrDefault("limit", 50L).intValue());
        return new ReadResourceResult(List.of(new TextResourceContents(uri, "application/json", OverrideRedaction.clean(json.write(page)))));
    }

    private final McpProjectCredentials credentials;
    private final McpProjectToolSchemas schemas;
    private final McpProjectResources resources;
    private final McpProjectMedia media;
    private final McpProjectGeneration generation;
    private final McpProjectVideos videos;
    private final StoryboardRetakes retakes;
    private final ResourceCommandService commands;
    private final CanvasJson json;
    private final McpProjectProduction production;
    private final McpProjectSupervision supervision;
    // === BEGIN PHASE 2A ===
    private final McpProjectPhase2aSupervision phase2aSupervision;
    // === END PHASE 2A ===
    // === BEGIN PHASE 2B ===
    private final McpProjectPhase2bSupervision phase2bSupervision;
    // === END PHASE 2B ===
    // === BEGIN PHASE 3A ===
    private final McpProjectPhase3aSupervision phase3aSupervision;
    // === END PHASE 3A ===
    // === BEGIN PHASE 3B ===
    private final McpProjectPhase3bSupervision phase3bSupervision;
    // === END PHASE 3B ===
    // === BEGIN PHASE 4A ===
    private final McpProjectPhase4aSupervision phase4aSupervision;
    // === END PHASE 4A ===
    // === BEGIN PHASE 4B ===
    private final McpProjectPhase4bSupervision phase4bSupervision;
    // === END PHASE 4B ===
    // BEGIN PHASE 5A
    private final McpProjectPhase5aSupervision phase5aSupervision;
    // END PHASE 5A

    // BEGIN PHASE 5B
    private final McpProjectPhase5bSupervision phase5bSupervision;
    // END PHASE 5B

    @Autowired
    McpProjectTools(McpProjectCredentials credentials, McpProjectToolSchemas schemas, McpProjectResources resources,
                    McpProjectMedia media, McpProjectGeneration generation, McpProjectVideos videos,
                    StoryboardRetakes retakes, ResourceCommandService commands, CanvasJson json,
                    McpProjectProduction production, McpProjectSupervision supervision,
                    McpProjectPhase2aSupervision phase2aSupervision,
                    McpProjectPhase2bSupervision phase2bSupervision,
                    McpProjectPhase3aSupervision phase3aSupervision,
                    McpProjectPhase3bSupervision phase3bSupervision,
                    McpProjectPhase4aSupervision phase4aSupervision,
                    McpProjectPhase4bSupervision phase4bSupervision,
                    McpProjectPhase5aSupervision phase5aSupervision,
                    McpProjectPhase5bSupervision phase5bSupervision) {
        this.credentials = credentials;
        this.schemas = schemas;
        this.resources = resources;
        this.media = media;
        this.generation = generation;
        this.videos = videos;
        this.retakes = retakes;
        this.commands = commands;
        this.json = json;
        this.production = production;
        this.supervision = supervision;
        this.phase2aSupervision = phase2aSupervision;
        this.phase2bSupervision = phase2bSupervision;
        this.phase3aSupervision = phase3aSupervision;
        this.phase3bSupervision = phase3bSupervision;
        this.phase4aSupervision = phase4aSupervision;
        this.phase4bSupervision = phase4bSupervision;
        this.phase5aSupervision = phase5aSupervision;
        this.phase5bSupervision = phase5bSupervision;
    }

    McpProjectTools(McpProjectCredentials credentials, McpProjectToolSchemas schemas, McpProjectResources resources,
                    McpProjectMedia media, McpProjectGeneration generation, McpProjectVideos videos,
                    StoryboardRetakes retakes, ResourceCommandService commands, CanvasJson json,
                    McpProjectProduction production, McpProjectSupervision supervision,
                    McpProjectPhase2aSupervision phase2aSupervision,
                    McpProjectPhase2bSupervision phase2bSupervision,
                    McpProjectPhase3aSupervision phase3aSupervision,
                    McpProjectPhase3bSupervision phase3bSupervision,
                    McpProjectPhase4aSupervision phase4aSupervision) {
        this(credentials, schemas, resources, media, generation, videos, retakes, commands, json, production,
                supervision, phase2aSupervision, phase2bSupervision, phase3aSupervision, phase3bSupervision,
                phase4aSupervision, null, null, null);
    }

    McpProjectTools(McpProjectCredentials credentials, McpProjectToolSchemas schemas, McpProjectResources resources,
                    McpProjectMedia media, McpProjectGeneration generation, McpProjectVideos videos,
                    StoryboardRetakes retakes, ResourceCommandService commands, CanvasJson json,
                    McpProjectProduction production, McpProjectSupervision supervision,
                    McpProjectPhase2aSupervision phase2aSupervision,
                    McpProjectPhase2bSupervision phase2bSupervision,
                    McpProjectPhase3aSupervision phase3aSupervision,
                    McpProjectPhase3bSupervision phase3bSupervision,
                    McpProjectPhase4bSupervision phase4bSupervision) {
        this(credentials, schemas, resources, media, generation, videos, retakes, commands, json, production,
                supervision, phase2aSupervision, phase2bSupervision, phase3aSupervision, phase3bSupervision,
                null, phase4bSupervision, null, null);
    }

    McpProjectTools(McpProjectCredentials credentials, McpProjectToolSchemas schemas, McpProjectResources resources,
                    McpProjectMedia media, McpProjectGeneration generation, McpProjectVideos videos,
                    StoryboardRetakes retakes, ResourceCommandService commands, CanvasJson json,
                    McpProjectProduction production, McpProjectSupervision supervision,
                    McpProjectPhase2aSupervision phase2aSupervision,
                    McpProjectPhase2bSupervision phase2bSupervision,
                    McpProjectPhase3aSupervision phase3aSupervision,
                    McpProjectPhase3bSupervision phase3bSupervision) {
        this(credentials, schemas, resources, media, generation, videos, retakes, commands, json, production,
                supervision, phase2aSupervision, phase2bSupervision, phase3aSupervision, phase3bSupervision,
                null, null, null, null);
    }

    McpProjectTools(McpProjectCredentials credentials, McpProjectToolSchemas schemas, McpProjectResources resources,
                    McpProjectMedia media, McpProjectGeneration generation, McpProjectVideos videos,
                    StoryboardRetakes retakes, ResourceCommandService commands, CanvasJson json,
                    McpProjectProduction production, McpProjectSupervision supervision,
                    McpProjectPhase2aSupervision phase2aSupervision,
                    McpProjectPhase2bSupervision phase2bSupervision,
                    McpProjectPhase3aSupervision phase3aSupervision) {
        this(credentials, schemas, resources, media, generation, videos, retakes, commands, json, production,
                supervision, phase2aSupervision, phase2bSupervision, phase3aSupervision, null);
    }

    McpProjectTools(McpProjectCredentials credentials, McpProjectToolSchemas schemas, McpProjectResources resources,
                    McpProjectMedia media, McpProjectGeneration generation, McpProjectVideos videos,
                    StoryboardRetakes retakes, ResourceCommandService commands, CanvasJson json,
                    McpProjectProduction production, McpProjectSupervision supervision,
                    McpProjectPhase2aSupervision phase2aSupervision,
                    McpProjectPhase2bSupervision phase2bSupervision,
                    McpProjectPhase3bSupervision phase3bSupervision) {
        this(credentials, schemas, resources, media, generation, videos, retakes, commands, json, production,
                supervision, phase2aSupervision, phase2bSupervision, null, phase3bSupervision);
    }

    McpProjectTools(McpProjectCredentials credentials, McpProjectToolSchemas schemas, McpProjectResources resources,
                    McpProjectMedia media, McpProjectGeneration generation, McpProjectVideos videos,
                    StoryboardRetakes retakes, ResourceCommandService commands, CanvasJson json,
                    McpProjectProduction production, McpProjectSupervision supervision,
                    McpProjectPhase2aSupervision phase2aSupervision,
                    McpProjectPhase2bSupervision phase2bSupervision) {
        this(credentials, schemas, resources, media, generation, videos, retakes, commands, json, production,
                supervision, phase2aSupervision, phase2bSupervision, null, null);
    }

    McpProjectTools(McpProjectCredentials credentials, McpProjectToolSchemas schemas, McpProjectResources resources,
                    McpProjectMedia media, McpProjectGeneration generation, McpProjectVideos videos,
                    StoryboardRetakes retakes, ResourceCommandService commands, CanvasJson json,
                    McpProjectProduction production, McpProjectSupervision supervision,
                    McpProjectPhase2aSupervision phase2aSupervision) {
        this(credentials, schemas, resources, media, generation, videos, retakes, commands, json, production,
                supervision, phase2aSupervision, null);
    }

    McpProjectTools(McpProjectCredentials credentials, McpProjectToolSchemas schemas, McpProjectResources resources,
                    McpProjectMedia media, McpProjectGeneration generation, McpProjectVideos videos,
                    StoryboardRetakes retakes, ResourceCommandService commands, CanvasJson json,
                    McpProjectProduction production, McpProjectSupervision supervision,
                    McpProjectPhase2bSupervision phase2bSupervision) {
        this(credentials, schemas, resources, media, generation, videos, retakes, commands, json, production,
                supervision, null, phase2bSupervision);
    }

    McpProjectTools(McpProjectCredentials credentials, McpProjectToolSchemas schemas, McpProjectResources resources,
                    McpProjectMedia media, McpProjectGeneration generation, McpProjectVideos videos,
                    StoryboardRetakes retakes, ResourceCommandService commands, CanvasJson json,
                    McpProjectProduction production, McpProjectSupervision supervision) {
        this(credentials, schemas, resources, media, generation, videos, retakes, commands, json, production,
                supervision, null, null);
    }

    McpProjectTools(McpProjectCredentials credentials, McpProjectToolSchemas schemas, McpProjectResources resources,
                    McpProjectMedia media, McpProjectGeneration generation, McpProjectVideos videos,
                    StoryboardRetakes retakes, ResourceCommandService commands, CanvasJson json,
                    McpProjectProduction production) {
        this(credentials, schemas, resources, media, generation, videos, retakes, commands, json, production,
                null, null, null);
    }

    private record Outcome(ObjectNode data, ResourceCommandReceipt receipt) {
        static Outcome read(ObjectNode data) {
            return new Outcome(data, null);
        }
    }

    CallToolResult call(McpProjectTool tool, Grant grant, Map<String, Object> arguments) {
        return call(tool, grant, arguments, new McpFacet("", "", "", activeStages(grant)), false);
    }

    List<String> activeStages(Grant grant) {
        return grant.projectId() == 0 ? List.of() : credentials.activeStages(grant, grant.projectId());
    }

    CallToolResult call(McpProjectTool tool, Grant grant, Map<String, Object> arguments, McpFacet facet, boolean compact) {
        return invoke(tool, grant, json.object(arguments == null ? Map.of() : arguments), facet, compact, false);
    }

    private CallToolResult invoke(McpProjectTool tool, Grant grant, ObjectNode args, McpFacet facet,
                                  boolean compact, boolean submitted) {
        Long projectId = null;
        String requestId = null;
        try {
            if (tool == McpProjectTool.ATTENTION_TRIAGE_DECIDE || tool == McpProjectTool.EXECUTIVE_BRIEF_CHOOSE_OPTION
                    || (tool == McpProjectTool.CRITIQUE_RULE_QUERY || tool == McpProjectTool.CRITIQUE_RULE_DRAFT)
                    && List.of("ACTIVATE", "REVOKE").contains(McpFacet.norm(args.path("action").asText()))) {
                throw new McpProjectFailure(403, "HUMAN_APPROVAL_REQUIRED", "请由管理员在站内审批", Map.of());
            }
            var contract = schemas.contract(tool);
            if (tool.ordinal() >= McpProjectTool.GOVERNANCE_STATE_GET.ordinal()) {
                McpSupervisionArguments.omitOptionalNulls(args, contract.definition());
            }
            McpProjectToolSchemas.validate(contract.validator(), args, "arguments");
            if ((tool == McpProjectTool.SEASON_SUBMIT || tool == McpProjectTool.SEASON_CHANGES)
                    && args.has("project")) {
                if (args.has("projectId") && !args.get("projectId").equals(args.get("project"))) {
                    throw McpProjectFailure.invalid("project", "项目编号不一致");
                }
                args.set("projectId", args.remove("project"));
            }
            if (tool == McpProjectTool.SEASON_SUBMIT) {
                args.set("requestId", args.get("idempotencyKey"));
            }
            if (args.has("overrideGrantId")) {
                if (args.has("overrideToken") || !args.path("overrideGrantId").asText().matches("grant-[0-9a-f]{32}")) {
                    throw McpProjectFailure.invalid("overrideGrantId", "请提供一个有效的覆写授权编号");
                }
                // 旧工具的入参名保留至领域边界，只传递非秘密的授权编号。
                args.set("overrideToken", args.remove("overrideGrantId"));
            }
            if (tool != McpProjectTool.PROJECT_CREATE) {
                projectId = id(args, "projectId");
                if (grant.projectId() == 0 && !submitted) {
                    facet = facet.withActiveStages(credentials.activeStages(grant, projectId));
                }
            }
            facet.require(grant, tool, McpFacet.norm(args.path("stageCode").asText()), submitted);
            if (tool == McpProjectTool.WORK_CLAIM || tool == McpProjectTool.WORK_SUBMIT
                    || tool == McpProjectTool.WORK_SUBSCRIBE) {
                var operation = McpWorkRoutes.resolve(tool, args);
                var body = McpWorkRoutes.arguments(operation, args);
                if (operation == McpProjectTool.EVENT_OUTBOX_PULL) {
                    credentials.authorizeProject(grant, id(args, "projectId"), true);
                }
                return invoke(operation, grant, body, facet.routed(operation), compact, true);
            }
            if (tool == McpProjectTool.PROJECT_CREATE) {
                credentials.requireCreation(grant);
                requestId = args.path("requestId").asText();
                String createKey = McpProjectValues.requestKey(json, 0, grant.credentialId(), requestId);
                var fields = json.object(Map.of("name", args.path("name").asText().strip()));
                var receipt = commands.execute(new ResourceCreateCommand(createKey, PROJECT, null, fields),
                        ResourceCommandContext.user(grant.actor(), null));
                projectId = receipt.result().required("id").longValue();
                var created = credentials.authorizeProject(grant, projectId, true);
                var data = json.object(Map.of("projectId", projectId.toString(),
                        "workspace", resources.workspace(created, true)));
                audit(grant, projectId, tool, requestId, receipt.commandId(), "OK");
                return McpEnvelope.build(json, tool, json.object(Map.of("ok", true, "data", data, "requestId", requestId,
                        "commandId", receipt.commandId())), false, compact, args);
            }
            var target = credentials.authorizeProject(grant, projectId, tool.write);
            if (tool == McpProjectTool.TOOL_CATALOG) {
                var filter = new McpFacet("", McpFacet.norm(args.path("role").asText()),
                        McpFacet.norm(args.path("stage").asText()), List.of());
                var keyword = McpFacet.norm(args.path("keyword").asText());
                var items = new ArrayList<Map<String, Object>>();
                boolean writable = credentials.canWrite(target);
                for (var operation : McpProjectTool.values()) {
                    if ((!operation.write || writable) && facet.allows(grant, operation) && filter.allows(grant, operation)
                            && McpFacet.norm(operation.toolName() + operation.description).contains(keyword)) {
                        items.add(Map.of("name", operation.toolName(), "write", operation.write,
                                "description", operation.description));
                    }
                }
                return McpEnvelope.build(json, tool, json.object(Map.of("ok", true, "data", Map.of("tools", items))),
                        false, compact, args);
            }
            if (tool == McpProjectTool.TOURNAMENT_RESOLVE || tool == McpProjectTool.AUTONOMY_POLICY_UPSERT
                    || (tool == McpProjectTool.AUTONOMY_GATE_EVALUATE && args.has("rawVlmScore"))) {
                SupervisionApproval.requireManager(credentials.canManage(target));
            }
            if (tool.write) {
                requestId = args.path("requestId").asText();
            }
            String key = tool.write ? McpProjectValues.requestKey(json, projectId, tool.toolName(), requestId) : null;
            var scope = new SupervisionRequestContext.Scope(
                    args.has("holderId") ? args.path("holderId").asText(null) : null,
                    args.has("dispatchId") ? args.path("dispatchId").asText(null) : null,
                    args.has("overrideToken") ? args.path("overrideToken").asText(null) : null,
                    false, McpSupervisionArguments.proofs(args), false);
            String receiptHolder = switch (tool) {
                case GOVERNANCE_LEASE_ACQUIRE, GOVERNANCE_LEASE_RENEW, GOVERNANCE_LEASE_RELEASE,
                     WORKBENCH_CHECKOUT, WORKBENCH_COMMIT_STAGE -> scope.holderId();
                default -> null;
            };
            var output = PrincipalScope.runWith(target.principal(), receiptHolder,
                    () -> SupervisionRequestContext.runWith(scope, () -> {
                        boolean intent = submitted && McpWorkRoutes.submittable(tool) || args.has("businessIntentKey");
                        if (intent && !BusinessIntentLedger.paid(tool.toolName())) {
                            return intents.execute(target.projectId(), target.principal().key(), tool.toolName(),
                                    args.path("requestId").asText(), McpSupervisionArguments.payload(args),
                                    () -> output(execute(tool, target, args, key)));
                        }
                        return output(execute(tool, target, args, key));
                    }));
            if (tool == McpProjectTool.SEASON_CHANGES
                    || tool == McpProjectTool.EVENT_OUTBOX_PULL && args.path("waitMs").asInt() > 0) {
                credentials.recheckRead(grant, projectId);
            }
            if (tool.write) {
                output.put("requestId", requestId);
            }
            audit(grant, projectId, tool, requestId, output.path("commandId").asText(null), "OK");
            return McpEnvelope.build(json, tool, output, false, compact, args);
        } catch (BusinessException exception) {
            var error = failure(tool, args, exception);
            audit(grant, projectId, tool, requestId, null, error.getErrorCode());
            return error(tool, error, compact, args);
        } catch (RuntimeException unexpected) {
            log.error("MCP 工具异常 credentialId={} projectId={} tool={} type={}", grant.credentialId(),
                    projectId, tool.toolName(), unexpected.getClass().getSimpleName());
            audit(grant, projectId, tool, requestId, null, "INTERNAL_ERROR");
            return error(tool, new McpProjectFailure(500, "INTERNAL_ERROR", "工具执行未完成", Map.of()), compact, args);
        }
    }

    private ObjectNode output(Outcome outcome) {
        var output = json.object(Map.of("ok", true, "data", outcome.data()));
        if (outcome.receipt() != null) {
            output.put("commandId", outcome.receipt().commandId());
            var versions = output.putArray("versions");
            for (ResourceChange change : outcome.receipt().changes()) {
                versions.addObject().put("kind", change.resourceType().code())
                        .put("id", Long.toString(change.resourceId())).put("version", change.version());
            }
        }
        return output;
    }

    ObjectNode seasonAction(SeasonProvider.Action action, ProjectGrant target, ObjectNode args) {
        var tool = McpProjectTool.valueOf(action.name());
        args.put("projectId", Long.toString(target.projectId()));
        McpProjectToolSchemas.validate(schemas.contract(tool).validator(), args, "arguments");
        var key = tool.write ? McpProjectValues.requestKey(json, target.projectId(), tool.toolName(),
                args.required("requestId").asText()) : null;
        return execute(tool, target, args, key).data();
    }

    private Outcome execute(McpProjectTool tool, ProjectGrant grant, ObjectNode args, String key) {
        String kind = args.path("kind").asText();
        return switch (tool) {
            case SEASON_SUBMIT -> {
                var request = new SeasonIntent.Request(id(args, "scriptRef"), args.get("policyRef").asText(),
                        args.get("cap").intValue(), args.get("deadline").asText(), args.get("idempotencyKey").asText());
                yield Outcome.read("check".equals(args.get("mode").asText())
                        ? season.check(grant.projectId(), grant.principal(), request)
                        : season.start(grant.projectId(), grant.principal(), request, args.path("planHash").asText()));
            }
            case SEASON_CHANGES -> Outcome.read(changes.read(grant.projectId(), id(args, "runId"),
                    args.get("cursor").longValue(), args.path("limit").asInt(50), args.path("wait").asInt()));
            case PRODUCTION_SCENE, PRODUCTION_CAPABILITIES, PRODUCTION_PLAN, PRODUCTION_TAKE,
                 PRODUCTION_PROPOSE, EDITOR_CAMERA_LIST, EDITOR_CAMERA_SUGGEST,
                 EDITOR_DOCUMENT_LIST, EDITOR_DOCUMENT_GET,
                 EDITOR_PROPOSAL_GET -> Outcome.read(production.execute(tool, grant, args, key));
            case NARRATIVE_GATE_COMMIT, TABLE_READ_REQUEST, ANIMATIC_REQUEST, SELF_HEAL, WORK_HANDOVER ->
                    Outcome.read(work.execute(tool, grant, args));
            case WORK_CLAIM, WORK_SUBMIT, WORK_SUBSCRIBE, TOOL_CATALOG -> throw new IllegalStateException("编排入口已分发");
            case PROJECT_CREATE -> throw new IllegalStateException("创建项目无需指定已有项目");
            case STORYBOARD_FRAME_GENERATE, DIALOGUE_TTS_SUBMIT ->
                    Outcome.read(generation.submitShot(grant, tool, args, key));
            case WORKSPACE_GET -> Outcome.read(resources.workspace(grant, credentials.canWrite(grant)));
            case WORKSPACE_INITIALIZE -> initialize(grant, args, key);
            case SCRIPT_LIST -> list(grant, McpProjectValues.script(kind), args, null);
            case SCRIPT_GET -> scriptDetail(grant, McpProjectValues.script(kind), args);
            case SCRIPT_BATCH_GET -> batchDetail(grant, McpProjectValues.script(kind), args);
            case SCRIPT_CREATE -> create(grant, McpProjectValues.script(kind), args, key);
            case SCRIPT_BATCH_CREATE -> batchCreate(grant, McpProjectValues.script(kind), args, key);
            case SCRIPT_UPDATE -> update(grant, McpProjectValues.script(kind), args, key);
            case SCRIPT_BATCH_UPDATE -> batchUpdate(grant, McpProjectValues.script(kind), args, key);
            case SCRIPT_DELETE -> delete(grant, McpProjectValues.script(kind), args, key);
            case SCRIPT_BATCH_DELETE -> batchDelete(grant, SCRIPT_SCENE, args, key);
            case SCRIPT_REORDER_SCENES -> reorder(grant, SCRIPT_EPISODE, args, key);
            case STORYBOARD_LIST -> list(grant, McpProjectValues.storyboard(kind), args,
                    McpProjectValues.storyboard(args.path("parentKind").asText()));
            case STORYBOARD_GET -> Outcome.read(resources.detail(grant, McpProjectValues.storyboard(kind),
                    id(args, "id"), false));
            case STORYBOARD_BATCH_GET -> batchDetail(grant, McpProjectValues.storyboard(kind), args);
            case STORYBOARD_CREATE -> create(grant, McpProjectValues.storyboard(kind), args, key);
            case STORYBOARD_BATCH_CREATE -> batchCreate(grant, McpProjectValues.storyboard(kind), args, key);
            case STORYBOARD_UPDATE -> update(grant, McpProjectValues.storyboard(kind), args, key);
            case STORYBOARD_BATCH_UPDATE -> batchUpdate(grant, McpProjectValues.storyboard(kind), args, key);
            case STORYBOARD_DELETE -> delete(grant, McpProjectValues.storyboard(kind), args, key);
            case STORYBOARD_BATCH_DELETE -> batchDelete(grant, McpProjectValues.storyboard(kind), args, key);
            case STORYBOARD_REORDER -> reorder(grant, McpProjectValues.storyboard(args.path("parentKind").asText()), args, key);
            case STORYBOARD_APPEND_SHOTS -> appendShots(grant, args, key);
            case STORYBOARD_VIDEO_GET -> Outcome.read(videos.get(grant, id(args, "sceneId"), id(args, "shotId")));
            case STORYBOARD_VIDEO_HISTORY -> Outcome.read(videos.history(grant, id(args, "sceneId"), id(args, "shotId")));
            case STORYBOARD_VIDEO_BATCH_GET -> {
                long sceneId = id(args, "sceneId");
                yield Outcome.read(args.has("shotIds")
                        ? videos.batchGet(grant, sceneId, ids(args, "shotIds"), null)
                        : videos.batchGet(grant, sceneId, List.of(), PageRequest.from(args)));
            }
            case ASSET_IMAGE_GENERATE, ASSET_IMAGE_BATCH_GENERATE, STORYBOARD_VIDEO_GENERATE,
                 STORYBOARD_VIDEO_BATCH_GENERATE -> new Outcome(generation.start(grant, tool, args, key), null);
            case PRODUCTION_EXECUTE -> Outcome.read(generation.confirmed(grant, tool, args,
                    () -> production.execute(tool, grant, args, key)));
            case STORYBOARD_RETAKE_GENERATE -> Outcome.read(generation.confirmed(grant, tool, args,
                    () -> retakes.execute(tool.retake, retakeArguments(args), grant.actor())));
            case STORYBOARD_RETAKE_INSPECT, STORYBOARD_RETAKE_OPEN, STORYBOARD_RETAKE_STATUS,
                 STORYBOARD_RETAKE_MARK, STORYBOARD_RETAKE_BIND, STORYBOARD_RETAKE_OPTIONS,
                 STORYBOARD_RETAKE_PLAN, STORYBOARD_RETAKE_PREVIEW,
                 STORYBOARD_RETAKE_UNDO, STORYBOARD_RETAKE_CANCEL, STORYBOARD_RETAKE_APPLY,
                 STORYBOARD_RETAKE_MEASURE, STORYBOARD_RETAKE_RESTORE ->
                    Outcome.read(retakes.execute(tool.retake, retakeArguments(args), grant.actor()));
            case GENERATION_GET -> Outcome.read(args.has("jobId")
                    ? generation.shotStatus(grant, args.path("jobId").asText())
                    : generation.status(grant, args.path("runId").textValue()));
            case PROMPT_GET -> prompt(grant, args, null);
            case PROMPT_SET -> prompt(grant, args, key);
            case PROMPT_BATCH_GET, PROMPT_BATCH_SET -> batchPrompt(grant, args, key);
            case ASSET_LIST -> assetList(grant, CanvasValueType.fromCode(kind), args);
            case ASSET_GET -> Outcome.read(resources.detail(grant, CanvasValueType.fromCode(kind), id(args, "id"),
                    false));
            case ASSET_BATCH_GET -> batchDetail(grant, CanvasValueType.fromCode(kind), args);
            case ASSET_CREATE -> create(grant, CanvasValueType.fromCode(kind), args, key);
            case ASSET_BATCH_CREATE -> batchCreate(grant, CanvasValueType.fromCode(kind), args, key);
            case ASSET_UPDATE -> update(grant, CanvasValueType.fromCode(kind), args, key);
            case ASSET_BATCH_UPDATE -> batchUpdate(grant, CanvasValueType.fromCode(kind), args, key);
            case ASSET_BATCH_DELETE -> batchDelete(grant, CanvasValueType.fromCode(kind), args, key);
            case MEDIA_TRANSFER -> Outcome.read(transfers.upload(grant, args));
            case MEDIA_GET -> Outcome.read(args.hasNonNull("chunkIndex")
                    ? transfers.download(grant, args.path("mediaResourceId").asText(), args.get("chunkIndex").asInt())
                    : media.get(grant, args.path("mediaResourceId").asText()));
            case MEDIA_BATCH_GET -> Outcome.read(media.batchGet(grant, args.path("mediaResourceIds")));
            case MEDIA_BIND -> bindMedia(grant, args, key);
            case MEDIA_BATCH_BIND -> batchBindMedia(grant, args, key);
            case GOVERNANCE_STATE_GET, GOVERNANCE_STATE_TRANSITION,
                 GOVERNANCE_LEASE_ACQUIRE, GOVERNANCE_LEASE_RENEW, GOVERNANCE_LEASE_RELEASE, GOVERNANCE_LEASE_LIST,
                 GOVERNANCE_GATE_CHECK, MEDIA_PRECHECK_RUN, MEDIA_PRECHECK_GET,
                 DECISION_SUBMIT, DECISION_LIST, DECISION_GET,
                 LINEAGE_SYNC, LINEAGE_MANIFEST_GET,
                 AESTHETIC_CONTEXT_GET, OBSERVABILITY_FUNNEL_GET -> {
                if (supervision == null) {
                    throw new IllegalStateException("项目监督服务未装配");
                }
                yield Outcome.read(supervision.execute(tool, grant, args, key));
            }
            // === BEGIN PHASE 2A ===
            case BIBLE_VARIANT_UPSERT, BIBLE_SCENE_RIG_UPSERT, CONTEXT_PACK_GET,
                 SHOT_PLAN_VALIDATE, VIDEO_PROMPT_COMPILE, VIDEO_PROMPT_COMPLETENESS_GATE,
                 VLM_CRITIC_EVALUATE, VLM_CRITIC_GET,
                 VOICE_CAST_UPSERT, DIALOGUE_AUDIO_BIND, ANIMATIC_RENDER,
                 TIMELINE_MANIFEST_UPSERT, TIMELINE_HOT_SWAP_SHOT, TIMELINE_RENDER_ROUGH_CUT,
                 TIMELINE_RESOLVE_TIMECODE -> {
                if (phase2aSupervision == null) {
                    throw new IllegalStateException("Phase 2A 项目监督服务未装配");
                }
                yield Outcome.read(phase2aSupervision.execute(tool, grant, args, key));
            }
            // === END PHASE 2A ===
            // === BEGIN PHASE 2B ===
            case TOURNAMENT_CREATE, TOURNAMENT_CANDIDATE_SUBMIT, TOURNAMENT_RESOLVE, BUDGET_POOL_STATUS,
                 REPAIR_ANNOTATE_AND_COMPILE, REPAIR_PRESCRIPTION_LIST, REPAIR_PRESCRIPTION_ACK,
                 RUN_CREATE_OR_GET, RUN_STAGE_ADVANCE, RUN_BIND_REVIEWER,
                 EVENT_SUBSCRIPTION_UPSERT, EVENT_OUTBOX_PULL, EVENT_CURSOR_ACK,
                 TRAJECTORY_RECORD, TRAJECTORY_DIFF_GET,
                 SHOT_RECIPE_DISTILL, SHOT_RECIPE_RECOMMEND, SHOT_RECIPE_FEEDBACK, FLYWHEEL_METRICS_GET -> {
                if (phase2bSupervision == null) {
                    throw new IllegalStateException("Phase 2B 监督服务未装配");
                }
                boolean canInvalidateProtected = tool == McpProjectTool.REPAIR_ANNOTATE_AND_COMPILE
                        && credentials.canManage(grant);
                yield Outcome.read(phase2bSupervision.execute(tool, grant, args, canInvalidateProtected));
            }
            // === END PHASE 2B ===
            // === BEGIN PHASE 3A ===
            case NARRATIVE_CONTRACT_UPSERT, NARRATIVE_BEAT_UPSERT, FORESHADOW_LEDGER_UPSERT,
                 EPISTEMIC_STATE_UPSERT, NARRATIVE_GATE_EVALUATE,
                 STAGE_BLOCKING_UPSERT, STAGE_BLOCKING_VALIDATE_SCENE, STAGE_KEYFRAME_PAIR_COMPOSE,
                 STAGE_BLOCKING_GET,
                 PERFORMANCE_DIALOGUE_ROUTE, PERFORMANCE_LIPSYNC_VERIFY,
                 SOUNDSCAPE_CUE_REGISTER, SOUNDSCAPE_CUE_SEARCH,
                 SOUNDSCAPE_MIX_PLAN_UPSERT, EPISODE_MASTER_RENDER -> {
                if (phase3aSupervision == null) {
                    throw new IllegalStateException("Phase 3A 监督服务未装配");
                }
                yield Outcome.read(phase3aSupervision.execute(tool, grant, args, key));
            }
            // === END PHASE 3A ===
            // === BEGIN PHASE 3B ===
            case MODEL_PROFILE_UPSERT, MODEL_PROFILE_LIST, SHOT_TIER_CLASSIFY_AND_ROUTE,
                 SHOT_ROUTE_REPORT_OUTCOME, SHOT_B_TIER_25D_RENDER,
                 AUTONOMY_POLICY_UPSERT, AUTONOMY_GATE_EVALUATE, TASTE_CALIBRATION_RECORD,
                 TASTE_CALIBRATION_PACK_GET, SCREENING_WORKSPACE_GET,
                 SEASON_BATCH_DRY_RUN, SEASON_BATCH_CREATE_AND_START, SEASON_DAG_CLAIM_NEXT,
                 SEASON_DAG_NODE_COMPLETE, SEASON_CIRCUIT_TRIP, SEASON_CIRCUIT_RECOVER -> {
                if (phase3bSupervision == null) {
                    throw new IllegalStateException("Phase 3B 监督服务未装配");
                }
                boolean canInvalidateProtected = tool == McpProjectTool.SEASON_CIRCUIT_TRIP
                        && credentials.canManage(grant);
                yield Outcome.read(phase3bSupervision.execute(tool, grant, args, canInvalidateProtected));
            }
            // === END PHASE 3B ===
            // === BEGIN PHASE 4A ===
            case ANCHOR_MATRIX_UPSERT, ANCHOR_MATRIX_COMPLETENESS_GATE, SCALE_LINEUP_COMPOSE,
                 VIEW_AWARE_REF_PACK_COMPILE, VIEW_AWARE_REF_PACK_GET,
                 SUBSHOT_SURGERY_PLAN_CREATE, SUBSHOT_SURGERY_SPLICE_EXECUTE,
                 MANGA_FX_SPEC_UPSERT, MANGA_FX_RENDER, MANGA_FX_SPEC_GET,
                 VOCAL_ACTING_SCORE_UPSERT, SCENE_ACOUSTIC_RIG_UPSERT,
                 VOCAL_PROSODY_EMOTION_GATE, TABLE_READ_RENDER, TABLE_READ_APPROVE_OR_GET -> {
                if (phase4aSupervision == null) {
                    throw new IllegalStateException("Phase 4A 监督服务未装配");
                }
                yield Outcome.read(phase4aSupervision.execute(tool, grant, args, key));
            }
            // === END PHASE 4A ===
            // === BEGIN PHASE 4B ===
            case WORKBENCH_CHECKOUT, WORKBENCH_COMMIT_STAGE,
                 WORLD_STATE_DELTA_APPLY, WORLD_STATE_CONTINUITY_GATE,
                 GOLDEN_DRIFT_EVALUATE, DEAD_END_MEMORY_RECORD_OR_LIST,
                 EXECUTIVE_BRIEF_GENERATE_OR_GET, EXECUTIVE_BRIEF_CHOOSE_OPTION,
                 DIRECTOR_DIRECTIVE_DRY_RUN, DIRECTOR_DIRECTIVE_EXECUTE, DIRECTOR_DIRECTIVE_LIST,
                 RELEASE_SAFE_ZONE_PRECHECK, RELEASE_BUNDLE_PACKAGE,
                 RETENTION_TELEMETRY_INGEST, RETENTION_ATTRIBUTION_ANALYZE,
                 RETENTION_PLAYBOOK_RECOMMENDATIONS -> {
                if (phase4bSupervision == null) {
                    throw new IllegalStateException("Phase 4B 监督服务未装配");
                }
                yield Outcome.read(phase4bSupervision.execute(tool, grant, args, key));
            }
            // === END PHASE 4B ===
            // BEGIN PHASE 5A
            case SCRIPT_IR_COMPILE_AND_GATE, SCRIPT_IR_LOCK_AND_DERIVE, ACTION_SEQUENCE_UPSERT_AND_GATE,
                 ACTION_HITSTOP_RENDER, RUN_DELTA_REVIEW_COMPILE, PROVIDER_GATEWAY_EXECUTE_OR_RECORD,
                 PHASE5A_OVERVIEW_GET -> Outcome.read(phase5aSupervision.execute(tool, grant, args));
            // END PHASE 5A
            // BEGIN PHASE 5B
            case ATTENTION_TRIAGE_BUILD, ATTENTION_TRIAGE_DECIDE, CANVAS_REDLINE_TO_PRESCRIPTION,
                 STUDIO_IP_VAULT_PROMOTE, STUDIO_IP_VAULT_FORK, SEASON_CANON_HANDOVER, PHASE5B_OVERVIEW_GET,
                 CRITIQUE_RULE_QUERY, CRITIQUE_RULE_DRAFT ->
                    Outcome.read(phase5bSupervision.execute(tool, grant, args));
            // END PHASE 5B
        };
    }

    private ObjectNode retakeArguments(ObjectNode args) {
        // 补拍领域另有严格 Schema，传输层租约只进入请求上下文。
        var body = args.deepCopy();
        body.remove(List.of("businessIntentKey", "holderId", "leaseToken", "leaseTokens", "dispatchId", "overrideToken"));
        return body;
    }

    private Outcome initialize(ProjectGrant grant, ObjectNode args, String key) {
        var receipt = submit(grant, new InitializeProjectWorkspaceCommand(key, grant.projectId(),
                args.path("expectedVersion").intValue()));
        return new Outcome(resources.workspaceView(grant, receipt.result(), true), receipt);
    }

    private Outcome scriptDetail(ProjectGrant grant, CanvasValueType type, ObjectNode args) {
        return Outcome.read(resources.detail(grant, type, id(args, "id"), includeRawContent(type, args)));
    }

    private Outcome batchDetail(ProjectGrant grant, CanvasValueType type, ObjectNode args) {
        return Outcome.read(resources.batchDetail(grant, type, ids(args, "ids"), includeRawContent(type, args)));
    }

    private boolean includeRawContent(CanvasValueType type, ObjectNode args) {
        if (type == SCRIPT_SCENE && args.has("includeRawContent")) {
            throw McpProjectFailure.invalid("includeRawContent", "原稿参数适用于剧本主档或分集");
        }
        return args.path("includeRawContent").asBoolean(type == SCRIPT_EPISODE);
    }

    private Outcome list(ProjectGrant grant, CanvasValueType child, ObjectNode args, CanvasValueType selectedParent) {
        var parent = selectedParent == null ? McpProjectValues.parent(child) : selectedParent;
        return Outcome.read(resources.children(grant, child, parent, id(args, "parentId"), PageRequest.from(args),
                includeRawContent(child, args)));
    }

    private Outcome assetList(ProjectGrant grant, CanvasValueType type, ObjectNode args) {
        if (type == ASSET) {
            if (args.has("parentId")) {
                throw McpProjectFailure.invalid("parentId", "项目资产列表直接按项目读取");
            }
            return Outcome.read(resources.assets(grant, args.path("assetType").asText(null),
                    args.path("keyword").asText(null), PageRequest.from(args)));
        }
        if (args.has("assetType") || args.has("keyword")) {
            throw McpProjectFailure.invalid(args.has("assetType") ? "assetType" : "keyword",
                    "资产类型和关键词筛选用于资产主档列表");
        }
        return list(grant, type, args, null);
    }

    private Outcome create(ProjectGrant grant, CanvasValueType type, ObjectNode args, String key) {
        var receipt = submit(grant, createCommand(grant, type, args, (ObjectNode) args.path("fields"), key));
        return new Outcome(created(grant, type, receipt.result(), receipt.changes()), receipt);
    }

    private Outcome batchCreate(ProjectGrant grant, CanvasValueType type, ObjectNode args, String key) {
        var entries = new ArrayList<ResourceCommand>();
        for (var item : args.path("items")) {
            entries.add(createCommand(grant, type, args, (ObjectNode) item, key));
        }
        var receipt = submitBatch(grant, type, key, entries);
        var data = json.object(Map.of());
        var items = data.putArray("items");
        for (var item : receipt.result().path("items")) {
            items.add(created(grant, type, (ObjectNode) item, receipt.changes()));
        }
        return new Outcome(data, receipt);
    }

    private ResourceCreateCommand createCommand(ProjectGrant grant, CanvasValueType type, ObjectNode args,
                                                ObjectNode input, String key) {
        schemas.validateFields(type, true, input);
        var fields = McpProjectValues.internalFields(input);
        requireReferences(grant, List.of(fields));
        Long projectId = null;
        if (type == ASSET) {
            if (args.has("parentId") || args.has("expectedParentVersion")) {
                throw McpProjectFailure.invalid("parentId", "项目资产主档直接创建在项目中");
            }
            projectId = grant.projectId();
        } else {
            long parentId = id(args, "parentId");
            if (!args.has("expectedParentVersion")) {
                throw McpProjectFailure.invalid("expectedParentVersion", "创建子对象需要父版本");
            }
            resources.requireHeader(grant, McpProjectValues.parent(type), parentId);
            fields.put(McpProjectValues.parentField(type), parentId)
                    .put("parentVersion", args.path("expectedParentVersion").intValue());
        }
        return new ResourceCreateCommand(key, type, projectId, fields);
    }

    private ObjectNode created(ProjectGrant grant, CanvasValueType type, ObjectNode snapshot, List<ResourceChange> changes) {
        var output = json.object(Map.of("resource", resources.written(grant, type, snapshot, changes)));
        if (type == ASSET) {
            var children = output.putArray("items");
            snapshot.path("items").forEach(item ->
                    children.add(resources.written(grant, ASSET_ITEM, (ObjectNode) item, changes)));
            output.set("initialItem", children.get(0));
        }
        return output;
    }

    private Outcome update(ProjectGrant grant, CanvasValueType type, ObjectNode args, String key) {
        var receipt = submit(grant, updateCommand(grant, type, args, key));
        return new Outcome(written(grant, type, receipt), receipt);
    }

    private Outcome batchUpdate(ProjectGrant grant, CanvasValueType type, ObjectNode args, String key) {
        var entries = new ArrayList<ResourceCommand>();
        var batchParentVersion = args.get("expectedParentVersion");
        for (var target : args.path("targets")) {
            var targetArgs = (ObjectNode) target;
            if (batchParentVersion != null) {
                if (targetArgs.has("expectedParentVersion")) {
                    throw McpProjectFailure.invalid("expectedParentVersion", "请选择统一填写或逐项填写主资产版本");
                }
                targetArgs = targetArgs.objectNode().setAll(targetArgs);
                targetArgs.set("expectedParentVersion", batchParentVersion);
            }
            entries.add(updateCommand(grant, type, targetArgs, key));
        }
        var receipt = submitBatch(grant, type, key, entries);
        var data = json.object(Map.of());
        var items = data.putArray("items");
        for (var item : receipt.result().path("items")) {
            items.add(resources.written(grant, type, (ObjectNode) item, receipt.changes()));
        }
        return new Outcome(data, receipt);
    }

    private ResourcePatchCommand updateCommand(ProjectGrant grant, CanvasValueType type, ObjectNode args, String key) {
        var input = (ObjectNode) args.path("patch");
        schemas.validateFields(type, false, input);
        long target = id(args, "id");
        var fields = McpProjectValues.internalFields(input);
        requireReferences(grant, List.of(fields));
        return patchCommand(grant, type, target, args, key, fields);
    }

    private Outcome delete(ProjectGrant grant, CanvasValueType type, ObjectNode args, String key) {
        long target = id(args, "id");
        resources.requireHeader(grant, type, target, true);
        var receipt = submit(grant, new ResourceDeleteCommand(key, type, target,
                args.path("expectedVersion").intValue()));
        return new Outcome(json.object(Map.of("id", Long.toString(target), "kind", McpProjectValues.kind(type),
                "deleted", true)), receipt);
    }

    private Outcome batchDelete(ProjectGrant grant, CanvasValueType type, ObjectNode args, String key) {
        var targets = new ArrayList<ResourceBatchDeleteCommand.Target>();
        args.path("targets").forEach(target -> targets.add(new ResourceBatchDeleteCommand.Target(
                id(target, "id"), target.path("expectedVersion").intValue())));
        Long parentId = type == ASSET_ITEM ? id(args, "parentId") : null;
        Integer parentVersion = type == ASSET_ITEM ? args.path("expectedParentVersion").intValue() : null;
        var receipt = submit(grant, new ResourceBatchDeleteCommand(key, type, grant.projectId(), parentId,
                parentVersion, targets));
        var output = json.object(Map.of());
        var deleted = output.putArray("deleted");
        receipt.result().path("deleted").forEach(resource -> deleted.addObject()
                .put("id", resource.path("id").asText())
                .put("kind", McpProjectValues.kind(type))
                .put("version", resource.path("version").intValue())
                .put("deleted", true));
        return new Outcome(output, receipt);
    }

    private Outcome reorder(ProjectGrant grant, CanvasValueType parent, ObjectNode args, String key) {
        var child = parent == SCRIPT_EPISODE ? SCRIPT_SCENE : StoryboardFields.child(parent);
        long parentId = id(args, "parentId");
        resources.requireHeader(grant, parent, parentId);
        var ids = new ArrayList<Long>();
        args.path("childIds").forEach(node -> ids.add(McpProjectValues.parseId(node, "childIds")));
        int version = args.path("expectedParentVersion").intValue();
        var command = parent == SCRIPT_EPISODE
                ? new ScriptScenesCommand(key, parentId, version, ScriptScenesCommand.Mode.REORDER, List.of(), ids)
                : new StoryboardChildrenCommand(key, parent, parentId, version, StoryboardChildrenCommand.Mode.REORDER,
                List.of(), ids);
        var receipt = submit(grant, command);
        boolean script = parent == SCRIPT_EPISODE;
        var result = json.object(Map.of("parent", resources.written(grant, parent,
                (ObjectNode) receipt.result().path(script ? "episode" : "parent"), receipt.changes())));
        var children = result.putArray("children");
        receipt.result().path(script ? "scenes" : "children").forEach(node -> children.addObject()
                .put("id", node.path("id").asText()).put("kind", McpProjectValues.kind(child))
                .put("version", node.path("version").intValue()).put("sortOrder", node.path("sortOrder").intValue()));
        return new Outcome(result, receipt);
    }

    private Outcome appendShots(ProjectGrant grant, ObjectNode args, String key) {
        long sceneId = id(args, "sceneId");
        resources.requireHeader(grant, STORYBOARD_SCENE, sceneId);
        var shots = new ArrayList<ObjectNode>();
        args.path("shots").forEach(shot -> shots.add(McpProjectValues.internalFields((ObjectNode) shot)));
        requireReferences(grant, shots);
        var receipt = submit(grant, new StoryboardChildrenCommand(key, STORYBOARD_SCENE, sceneId,
                args.path("expectedParentVersion").intValue(), StoryboardChildrenCommand.Mode.APPEND, shots,
                List.of()));
        var result = json.object(Map.of("parent", resources.written(grant, STORYBOARD_SCENE,
                (ObjectNode) receipt.result().path("parent"), receipt.changes())));
        var items = result.putArray("created");
        var children = receipt.result().path("children");
        for (int index = children.size() - shots.size(); index < children.size(); index++) {
            items.add(resources.written(grant, SHOT, (ObjectNode) children.get(index), receipt.changes()));
        }
        return new Outcome(result, receipt);
    }

    private Outcome prompt(ProjectGrant grant, ObjectNode args, String key) {
        var type = CanvasValueType.fromCode(args.path("targetKind").asText());
        long target = id(args, "targetId");
        String slot = promptSlot(type, args);
        if (key == null) {
            return Outcome.read(resources.prompt(grant, type, target, slot));
        }
        var receipt = submit(grant, promptCommand(grant, type, target, args, key, slot));
        return new Outcome(resources.promptView(type, receipt.result(), slot), receipt);
    }

    private Outcome batchPrompt(ProjectGrant grant, ObjectNode args, String key) {
        var type = CanvasValueType.fromCode(args.path("targetKind").asText());
        String slot = promptSlot(type, args);
        if (key == null) {
            return Outcome.read(resources.batchPrompt(grant, type, ids(args, "targetIds"), slot));
        }
        var entries = new ArrayList<ResourceCommand>();
        for (var target : args.path("targets")) {
            entries.add(promptCommand(grant, type, id(target, "targetId"), (ObjectNode) target, key, slot));
        }
        var receipt = submitBatch(grant, type, key, entries);
        var data = json.object(Map.of());
        var items = data.putArray("items");
        for (var item : receipt.result().path("items")) {
            items.add(resources.promptView(type, (ObjectNode) item, slot));
        }
        return new Outcome(data, receipt);
    }

    private String promptSlot(CanvasValueType type, ObjectNode args) {
        String slot = args.path("slot").asText();
        boolean imagePrompt = IMAGE_PROMPT.equals(slot);
        if (type == SHOT ? !SHOT_PROMPTS.contains(slot)
                : !("aiPrompt".equals(slot) || (type == ASSET_ITEM && imagePrompt))) {
            throw McpProjectFailure.invalid("slot", "提示词槽位与对象类型不匹配");
        }
        return slot;
    }

    private ResourcePatchCommand promptCommand(ProjectGrant grant, CanvasValueType type, long target, ObjectNode args,
                                               String key, String slot) {
        var fields = json.object(Map.of());
        if (IMAGE_PROMPT.equals(slot)) {
            fields.putObject("propertyChanges").set(slot, args.get("text"));
        } else {
            fields.set(slot, args.get("text"));
        }
        return patchCommand(grant, type, target, args, key, fields);
    }

    private Outcome bindMedia(ProjectGrant grant, ObjectNode args, String key) {
        var type = CanvasValueType.fromCode(args.path("targetKind").asText());
        var receipt = submit(grant, bindCommand(grant, type, args, key));
        var data = written(grant, type, receipt);
        data.set("bindings", args.path("bindings"));
        return new Outcome(data, receipt);
    }

    private Outcome batchBindMedia(ProjectGrant grant, ObjectNode args, String key) {
        var type = CanvasValueType.fromCode(args.path("targetKind").asText());
        var entries = new ArrayList<ResourceCommand>();
        for (var target : args.path("targets")) {
            entries.add(bindCommand(grant, type, (ObjectNode) target, key));
        }
        var receipt = submitBatch(grant, type, key, entries);
        var data = json.object(Map.of());
        var items = data.putArray("items");
        var snapshots = receipt.result().path("items");
        for (int index = 0; index < snapshots.size(); index++) {
            var item = items.addObject();
            item.set("resource", resources.written(grant, type, (ObjectNode) snapshots.get(index), receipt.changes()));
            item.set("bindings", args.path("targets").get(index).path("bindings"));
        }
        return new Outcome(data, receipt);
    }

    private ResourceBindMediaCommand bindCommand(ProjectGrant grant, CanvasValueType type, ObjectNode args, String key) {
        long target = id(args, "targetId");
        resources.requireHeader(grant, type, target);
        var parentVersion = parentVersion(type, args);
        var bindings = media.checkedBindings(grant, type, args.path("bindings"));
        return new ResourceBindMediaCommand(key, type, target, args.path("expectedVersion").intValue(), parentVersion,
                bindings);
    }

    private ResourcePatchCommand patchCommand(ProjectGrant grant, CanvasValueType type, long id, ObjectNode args,
                                              String key, ObjectNode patch) {
        resources.requireHeader(grant, type, id);
        return new ResourcePatchCommand(key, type, id, args.path("expectedVersion").intValue(), patch,
                parentVersion(type, args));
    }

    private Integer parentVersion(CanvasValueType type, ObjectNode args) {
        boolean supplied = args.has("expectedParentVersion");
        if (type == ASSET_ITEM && !supplied) {
            throw McpProjectFailure.invalid("expectedParentVersion", "资产项写入需要所属资产版本");
        }
        if (type != ASSET_ITEM && supplied) {
            throw McpProjectFailure.invalid("expectedParentVersion", "此对象更新只接受目标版本");
        }
        return supplied ? args.path("expectedParentVersion").intValue() : null;
    }

    private ResourceCommandReceipt submit(ProjectGrant grant, ResourceCommand command) {
        return commands.execute(command, ResourceCommandContext.user(grant.actor(), null));
    }

    private ResourceCommandReceipt submitBatch(ProjectGrant grant, CanvasValueType type, String key,
                                               List<ResourceCommand> entries) {
        return submit(grant, new ResourceBatchWriteCommand(key, type, grant.projectId(), entries));
    }

    private void requireReferences(ProjectGrant grant, List<ObjectNode> fields) {
        for (var reference : McpProjectValues.references(fields)) {
            resources.requireHeader(grant, reference.type(), reference.id());
        }
    }

    private ObjectNode written(ProjectGrant grant, CanvasValueType type, ResourceCommandReceipt receipt) {
        return json.object(Map.of("resource", resources.written(grant, type, receipt.result(), receipt.changes())));
    }

    private McpProjectFailure failure(McpProjectTool tool, ObjectNode args, BusinessException failure) {
        if (failure instanceof McpProjectFailure direct) {
            return direct;
        }
        if (failure instanceof SupervisionException supervisionFailure) {
            return new McpProjectFailure(supervisionFailure.getCode(), supervisionFailure.getErrorCode(),
                    supervisionFailure.getMessage(), supervisionFailure.getDetails());
        }
        if (failure.getCode() == 429) {
            return new McpProjectFailure(429, "RATE_LIMITED", "请求过于频繁，请稍后重试", Map.of());
        }
        if (failure.getCode() == 404 || failure.getCode() == 410) {
            return McpProjectFailure.missing();
        }
        if (failure.getCode() == 403) {
            return McpProjectFailure.denied();
        }
        if (failure instanceof CanvasException canvas && canvas.getErrorCode() == CanvasErrorCode.VIDEO_LOCKED) {
            var details = new LinkedHashMap<>(canvas.getDetails());
            details.put("shotId", details.get("shotId").toString());
            return new McpProjectFailure(409, "VIDEO_LOCKED", canvas.getMessage(), details);
        }
        if (tool.retake != null && failure.getCode() == 409) {
            return new McpProjectFailure(409, "RETAKE_CONFLICT", failure.getMessage(), Map.of());
        }
        if (failure instanceof CanvasException canvas) {
            return switch (canvas.getErrorCode()) {
                case VERSION_CONFLICT -> versionFailure(tool, args, canvas);
                case REQUEST_CONFLICT -> new McpProjectFailure(409, "REQUEST_CONFLICT", canvas.getMessage(), Map.of());
                default -> McpProjectFailure.invalid("arguments", canvas.getMessage());
            };
        }
        if (failure instanceof MediaException mediaFailure && failure.getCode() != 400) {
            return new McpProjectFailure(failure.getCode(), mediaFailure.getErrorCode(), failure.getMessage(), Map.of());
        }
        if (failure instanceof GenerationJobException generationFailure) {
            return new McpProjectFailure(failure.getCode(), generationFailure.getErrorCode(), failure.getMessage(), Map.of());
        }
        return McpProjectFailure.invalid("arguments", failure.getMessage());
    }

    private McpProjectFailure versionFailure(McpProjectTool tool, ObjectNode args, CanvasException failure) {
        var source = failure.getDetails();
        var details = new LinkedHashMap<String, Object>();
        String resourceKind = (String) source.get("resourceType");
        if (resourceKind != null) {
            details.put("resourceKind", resourceKind);
            details.put("resourceId", source.get("resourceId").toString());
            details.put("currentVersion", source.get("currentVersion"));
        }
        String field = args.has("expectedParentVersion")
                && (tool == McpProjectTool.SCRIPT_CREATE || tool == McpProjectTool.STORYBOARD_CREATE
                    || tool == McpProjectTool.ASSET_CREATE || tool == McpProjectTool.STORYBOARD_APPEND_SHOTS
                    || tool == McpProjectTool.STORYBOARD_REORDER || tool == McpProjectTool.SCRIPT_REORDER_SCENES
                    || "asset".equals(resourceKind)) ? "expectedParentVersion" : "expectedVersion";
        if (source.containsKey("expectedVersion")) {
            details.put("expectedVersion", source.get("expectedVersion"));
        } else if (args.has(field)) {
            details.put("expectedVersion", args.path(field).intValue());
        } else if (resourceKind != null && args.has("targets")) {
            for (var target : args.path("targets")) {
                if (target.path("id").asText().equals(details.get("resourceId"))) {
                    details.put("expectedVersion", target.path("expectedVersion").intValue());
                    break;
                }
            }
        }
        return new McpProjectFailure(409, "VERSION_CONFLICT", failure.getMessage(), details);
    }

    private CallToolResult error(McpProjectTool tool, McpProjectFailure failure, boolean compact, ObjectNode args) {
        var body = json.object(Map.of("ok", false, "error", Map.of("code", failure.getErrorCode(),
                "message", failure.getMessage(), "details", failure.getDetails())));
        return McpEnvelope.build(json, tool, body, true, compact, args);
    }

    private void audit(Grant grant, Long projectId, McpProjectTool tool, String requestId, String commandId, String code) {
        log.info("项目 MCP credentialId={} userId={} projectId={} tool={} requestId={} commandId={} result={}",
                grant.credentialId(), grant.actor().userId(), projectId, tool.toolName(), requestId, commandId,
                code);
    }
}

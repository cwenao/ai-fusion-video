package com.stonewu.fusion.service.mcp;

import com.stonewu.fusion.mapper.supervision.ChargeReservationMapper;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.service.supervision.ComplianceLexicon;
import com.stonewu.fusion.service.supervision.ShotExecutionCompiler;
import java.util.Set;
import com.stonewu.fusion.mapper.generation.ImageItemMapper;
import com.stonewu.fusion.mapper.generation.AudioTaskMapper;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.generation.audio.AudioTaskRepository;
import com.stonewu.fusion.entity.generation.AudioTask;
import com.stonewu.fusion.service.supervision.FormalAdmissionService;
import com.stonewu.fusion.service.supervision.ArtifactPurpose;
import com.stonewu.fusion.service.generation.job.GenerationSubmissionService;
import com.stonewu.fusion.service.generation.job.GenerationJobRepository;
import com.stonewu.fusion.service.generation.job.GenerationSnapshots;
import com.stonewu.fusion.service.generation.audio.AudioTaskService;
import com.stonewu.fusion.service.generation.audio.AudioTaskData;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.entity.generation.ImageTask;
import com.stonewu.fusion.mapper.supervision.ProjectBudgetMapper;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.TransactionDefinition;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.kernel.RunEpochService;
import com.stonewu.fusion.service.supervision.SupervisionException;
import java.util.function.Supplier;
import com.stonewu.fusion.service.supervision.DispatchGuard;
import com.stonewu.fusion.service.supervision.ReshootPlanService;
import com.stonewu.fusion.service.generation.job.PaidDispatchService;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.controller.ai.vo.AiChatReqVO;
import com.stonewu.fusion.entity.ai.AgentRun;
import com.stonewu.fusion.enums.ai.AgentRunStatus;
import com.stonewu.fusion.enums.ai.AgentRuntimeErrorCode;
import com.stonewu.fusion.repository.ai.AgentRunRepository;
import com.stonewu.fusion.service.ai.agentscope.AgentScopePipelineRunService;
import com.stonewu.fusion.service.ai.agentscope.permission.ToolExecutionMode;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.generation.ProjectGenerationScope;
import com.stonewu.fusion.service.generation.ProjectMediaPipeline;
import com.stonewu.fusion.service.mcp.McpProjectCredentials.ProjectGrant;
import com.stonewu.fusion.service.resource.ResourceQueryService;
import com.stonewu.fusion.service.supervision.BudgetObservabilityService;
import com.stonewu.fusion.service.supervision.IdempotencyLedgerService;
import com.stonewu.fusion.service.supervision.IdempotencyLedgerService.LedgerResult;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.TargetLeaseService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static com.stonewu.fusion.service.canvas.model.CanvasValueType.ASSET_ITEM;
import static com.stonewu.fusion.service.mcp.McpProjectValues.id;
import static com.stonewu.fusion.service.mcp.McpProjectValues.ids;

@Component
@ConditionalOnProperty(name = "app.project-mcp.enabled", havingValue = "true")
class McpProjectGeneration {
    @Autowired
    private ChargeReservationMapper auditRows;

    @Autowired
    private ComplianceLexicon lexicon;

    @Autowired
    private ShotExecutionCompiler executionCompiler;

    @Autowired
    private DispatchGuard dispatchGuard;
    @Autowired
    private ReshootPlanService reshoots;

    @Autowired
    private PaidDispatchService paid;

    @Autowired
    private RunEpochService epochs;

    @Autowired
    private ChargeLedgerService charges;
    @Autowired
    private McpHandoverService handovers;
    @Autowired
    private GenerationSnapshots snapshots;


    @Autowired
    private FormalAdmissionService admission;
    @Autowired
    private PlatformTransactionManager transactions;
    @Autowired
    private AudioTaskService audio;
    @Autowired
    private AudioTaskRepository audioTasks;
    @Autowired
    private AudioTaskMapper voices;
    @Autowired
    private ImageItemMapper images;
    @Autowired
    private GenerationSubmissionService submissions;
    @Autowired
    private GenerationJobRepository jobs;
    @Autowired
    private ProjectBudgetMapper budgets;

    private final AgentScopePipelineRunService pipelines;
    private final AgentRunRepository runs;
    private final ResourceQueryService resources;
    private final McpProjectVideos videos;
    private final CanvasJson json;
    private final TargetGovernanceService governanceService;
    private final TargetLeaseService leaseService;
    private final IdempotencyLedgerService idempotencyLedger;
    private final BudgetObservabilityService budgetService;

    @Autowired
    McpProjectGeneration(AgentScopePipelineRunService pipelines,
                         AgentRunRepository runs,
                         ResourceQueryService resources,
                         McpProjectVideos videos,
                         CanvasJson json,
                         TargetGovernanceService governanceService,
                         TargetLeaseService leaseService,
                         IdempotencyLedgerService idempotencyLedger,
                         BudgetObservabilityService budgetService) {
        this.pipelines = pipelines;
        this.runs = runs;
        this.resources = resources;
        this.videos = videos;
        this.json = json;
        this.governanceService = governanceService;
        this.leaseService = leaseService;
        this.idempotencyLedger = idempotencyLedger;
        this.budgetService = budgetService;
    }

    McpProjectGeneration(AgentScopePipelineRunService pipelines,
                         AgentRunRepository runs,
                         ResourceQueryService resources,
                         McpProjectVideos videos,
                         CanvasJson json) {
        this(pipelines, runs, resources, videos, json, null, null, null, null);
    }

    ObjectNode start(ProjectGrant grant, McpProjectTool tool, ObjectNode args, String key) {
        var payload = McpSupervisionArguments.payload(args);
        String requestId = args.path("requestId").asText();
        String runId = ProjectGenerationScope.RUN_ID_PREFIX
                + json.hash(List.of(grant.principal().key(), key)).substring(0, 60);
        var result = idempotencyLedger.executeIdempotent(grant.projectId(), grant.actor().userId(), tool.toolName(),
                requestId, payload, () -> new LedgerResult(runId,
                        submit(grant, tool, args, runId, requestId, json.hash(payload)), false));
        return result.replayed() ? result.receipt().deepCopy().put("replayed", true) : result.receipt();
    }

    ObjectNode confirmed(ProjectGrant grant, McpProjectTool tool, ObjectNode args, Supplier<ObjectNode> action) {
        var result = idempotencyLedger.executeIdempotent(grant.projectId(), grant.actor().userId(), tool.toolName(),
                args.path("requestId").asText(), McpSupervisionArguments.payload(args),
                () -> new LedgerResult(null, action.get(), false));
        return result.replayed() ? result.receipt().deepCopy().put("replayed", true) : result.receipt();
    }

    ObjectNode submitShot(ProjectGrant grant, McpProjectTool tool, ObjectNode args, String key) {
        var tx = new TransactionTemplate(transactions);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return confirmed(grant, tool, args, () -> {
            dispatchGuard.requireOpen();
            long project = grant.projectId();
            long shotId = id(args, "shotId");
            long run = id(args, "productionRunId");
            long epoch = args.path("runEpoch").longValue();
            var purpose = ArtifactPurpose.valueOf(args.path("purpose").asText());
            reshoots.requireProduction(project, run, epoch, List.of(shotId));
            String request = json.hash(List.of(grant.principal().key(), key));
            var voiceTask = tool == McpProjectTool.DIALOGUE_TTS_SUBMIT
                    ? prepareVoice(grant, args, shotId, run, epoch, request, purpose) : null;
            try {
                return tx.execute(status -> {
                    charges.lockDispatch();
                    dispatchGuard.requireOpen();
                    charges.lockShotBudget(project, run, shotId);
                    paid.verifyRun(project, run, epoch);
                    leaseService.requireWriteAllowed(project, TargetKinds.SHOT, shotId, args.path("holderId").asText(null));
                    var shot = purpose == ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT
                            ? admission.require(project, shotId) : admission.owned(project, shotId);
                    if (shot.getVersion() != args.path("expectedVersion").intValue()) {
                        throw new SupervisionException(409, "VERSION_CONFLICT", "请重新读取镜头版本", Map.of());
                    }
                    governanceService.requireWritable(project, TargetKinds.SHOT, shotId, true, false,
                            args.path("overrideToken").asText(null), false);
                    String job;
                    if (tool == McpProjectTool.STORYBOARD_FRAME_GENERATE) {
                        String frame = args.path("frameType").asText();
                        String prompt = "first".equals(frame) ? shot.getFirstFramePrompt() : shot.getLastFramePrompt();
                        var task = ImageTask.builder().projectId(project).userId(grant.actor().userId())
                                .mcpCredentialId(grant.credentialId()).guideShotId(shotId).guideFrame(frame).targetVersion(shot.getVersion())
                                .formalFrame(purpose == ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT)
                                .productionRunId(run).runEpoch(epoch).modelId(id(args, "imageModelId"))
                                .prompt(prompt).count(1).build();
                        var submission = submissions.image(task, request, ResourceCommandContext.user(grant.actor(), null), null);
                        var remote = jobs.jobs(submission.id()).getFirst();
                        paid.reserveFrame(submission, remote);
                        job = remote.id();
                    } else {
                        // 准备与预占之间可能发布新版规则，持派发锁复核实际待发文本。
                        var voice = json.read(voiceTask.getInputJson(), AudioTaskData.Input.class);
                        lexicon.require(project, "TTS", "SHOT", shotId, voice.text());
                        if (voiceTask.getCreateTime() == null) {
                            if (!voiceTask.getShotVersion().equals(shot.getVersion())) {
                                throw SupervisionException.versionConflict(TargetKinds.SHOT, shotId,
                                        voiceTask.getShotVersion(), shot.getVersion());
                            }
                            voiceTask.setMcpCredentialId(grant.credentialId());
                            audioTasks.insert(voiceTask);
                        }
                        job = voiceTask.getId();
                        audioTasks.requireAudition(voiceTask, voice);
                        charges.reserve(charges.audioIntent(project, job, "dialogue:" + shotId, grant.actor().userId(),
                                run, epoch, json.read(voiceTask.getModelSnapshotJson(), AiModel.class),
                                budgets.ensurePool(project).getAudioQuoteUpperBound()), null);
                    }
                    return json.object(Map.of("jobId", job, "status", "QUEUED", "purpose", purpose,
                            "shotId", Long.toString(shotId), "productionRunId", Long.toString(run), "runEpoch", epoch));
                });
            } catch (RunEpochService.Held hold) {
                // 入队、预算和一次性授权一并回滚后，再在同一代次持久化停机裁决。
                throw tx.execute(status -> {
                    charges.lockDispatch();
                    charges.lockShotBudget(project, run, shotId);
                    return epochs.suspend(project, epochs.lock(project, run, epoch),
                            hold.getErrorCode(), grant.actor().userId());
                });
            }
        });
    }

    private AudioTask prepareVoice(ProjectGrant grant, ObjectNode args, long shotId, long run, long epoch,
                                   String request, ArtifactPurpose purpose) {
        var shot = admission.owned(grant.projectId(), shotId);
        String text = shot.getDialogue();
        if (text == null || text.isBlank() || text.length() > 16000) {
            throw SupervisionException.invalid("请先填写镜头对白");
        }
        var compiled = executionCompiler.compile(grant.projectId(), shotId, false);
        var input = executionCompiler.voice(compiled, text, args.path("voice").asText(null));
        var create = new AudioTaskData.Create(id(args, "audioModelId"), request, input, grant.projectId(), run, epoch);
        return audio.prepareDialogue(create, grant.actor(), shotId, shot.getVersion(), purpose);
    }

    private ObjectNode submit(ProjectGrant grant, McpProjectTool tool, ObjectNode args, String runId,
                              String rawRequestId, String requestHash) {
        var existing = runs.findRun(runId);
        if (existing != null) {
            var scope = scope(grant, existing);
            scope.requireSameRequest(requestHash);
            return describe(existing, scope);
        }

        dispatchGuard.requireOpen();
        var scope = switch (tool) {
            case ASSET_IMAGE_GENERATE, ASSET_IMAGE_BATCH_GENERATE -> new ProjectGenerationScope(grant.projectId(),
                    ProjectMediaPipeline.ASSET, null, tool == McpProjectTool.ASSET_IMAGE_GENERATE
                    ? List.of(id(args, "assetItemId")) : ids(args, "assetItemIds"), args.path("regenerate").asBoolean(),
                    requestHash, grant.principal().key());
            case STORYBOARD_VIDEO_GENERATE, STORYBOARD_VIDEO_BATCH_GENERATE -> new ProjectGenerationScope(grant.projectId(),
                    ProjectMediaPipeline.VIDEO, id(args, "sceneId"), tool == McpProjectTool.STORYBOARD_VIDEO_GENERATE
                    ? List.of(id(args, "shotId")) : ids(args, "shotIds"), args.path("regenerate").asBoolean(),
                    requestHash, grant.principal().key(), Map.of(),
                    args.hasNonNull("productionRunId") ? id(args, "productionRunId") : null,
                    args.hasNonNull("runEpoch") ? args.path("runEpoch").asLong() : null);
            default -> throw new IllegalStateException("MCP 工具未登记生成流程");
        };
        if (scope.pipeline() == ProjectMediaPipeline.VIDEO) {
            reshoots.requireBulk(scope);
        }
        // 1. 先执行无副作用的租约与覆写资格预检，不消费令牌、不扣减预算
        verifySupervisionEligibility(grant, scope, args);
        // 2. 完成全部业务参数、模型与跨项目归属校验，非法参数/外项目目标在此阶段直接失败，不消耗单次令牌或算力预算
        var request = request(grant, scope, args);
        var targets = new LinkedHashMap<Long, Object>();
        var digests = new LinkedHashMap<Long, String>();
        for (long id : scope.targetIds()) {
            if (scope.pipeline() == ProjectMediaPipeline.VIDEO) {
                var route = paid.route(grant.projectId(), id);
                var plan = route.plan();
                targets.put(id, Map.of("version", plan.getTargetVersion(), "planVersion", plan.getPlanVersion(),
                        "digest", plan.getRoutingDigest(), "modelId", route.model().getId(), "purpose", plan.getPurpose()));
                digests.put(id, plan.getRoutingDigest());
            } else {
                var item = resources.get(ASSET_ITEM, id, grant.actor());
                var binding = Map.of("version", item.header().version(), "modelId",
                        request.getContext().get("assetImageModelId"), "purpose", "PRE_PRODUCTION_GUIDE");
                targets.put(id, binding);
                digests.put(id, json.hash(binding));
            }
        }
        scope = new ProjectGenerationScope(scope.projectId(), scope.pipeline(), scope.sceneId(), scope.targetIds(),
                scope.regenerate(), scope.requestHash(), scope.principalKey(), digests,
                args.hasNonNull("productionRunId") ? id(args, "productionRunId") : null,
                args.hasNonNull("runEpoch") ? args.path("runEpoch").asLong() : null);
        paid.verifyRun(grant.projectId(), scope.productionRunId(), scope.runEpoch());
        idempotencyLedger.bindGeneration(grant.projectId(), tool.toolName(), rawRequestId, runId, targets);
        dispatchGuard.requireOpen();
        // 3. 全部校验通过后再原子消费覆写令牌并一次性扣减算力预算（按 runId 去重，避免后台执行器二次扣费）
        commitSupervisionGuards(grant, scope, args, runId, rawRequestId);
        try {
            for (Long targetId : scope.targetIds()) {
                String kind = scope.pipeline() == ProjectMediaPipeline.ASSET ? TargetKinds.ASSET_ITEM : TargetKinds.SHOT;
                governanceService.requireWritable(grant.projectId(), kind, targetId, true, scope.regenerate(),
                        args.path("overrideToken").asText(null), false);
            }
            pipelines.startProjectGeneration(request, grant.actor(), runId, scope).subscribe();
        } catch (RuntimeException failure) {
            charges.releaseUnallocated(grant.projectId(), runId);
            throw failure;
        }
        var run = runs.findRun(runId);
        if (run != null) {
            return describe(run, scope(grant, run));
        }
        var receipt = json.object(Map.of("runId", runId, "status", "QUEUED", "terminal", false,
                "targetKind", scope.pipeline() == ProjectMediaPipeline.ASSET ? "assetItem" : "shot",
                "targetIds", scope.targetIds().stream().map(String::valueOf).toList()));
        if (scope.sceneId() != null) {
            receipt.put("sceneId", scope.sceneId().toString());
        }
        return receipt;
    }

    private void verifySupervisionEligibility(ProjectGrant grant, ProjectGenerationScope scope, ObjectNode args) {
        String targetKind = scope.pipeline() == ProjectMediaPipeline.ASSET ? TargetKinds.ASSET_ITEM : TargetKinds.SHOT;
        String holderId = args.path("holderId").asText(null);
        String overrideToken = args.path("overrideToken").asText(null);
        for (Long targetId : scope.targetIds()) {
            leaseService.requireWriteAllowed(grant.projectId(), targetKind, targetId, holderId);
            governanceService.verifyWritableWithoutConsume(
                    grant.projectId(), targetKind, targetId, true, scope.regenerate(), overrideToken, false);
        }
    }

    private void commitSupervisionGuards(ProjectGrant grant, ProjectGenerationScope scope, ObjectNode args,
                                         String runId, String rawRequestId) {
        String targetKind = scope.pipeline() == ProjectMediaPipeline.ASSET ? TargetKinds.ASSET_ITEM : TargetKinds.SHOT;
        String holderId = args.path("holderId").asText(null);
        // 先校验并发租约，再消费单次覆写令牌与算力预算；预算不足在令牌消费前优先阻断，避免烧毁单次令牌
        for (Long targetId : scope.targetIds()) {
            leaseService.requireWriteAllowed(grant.projectId(), targetKind, targetId, holderId);
        }
        String opType = scope.pipeline() == ProjectMediaPipeline.ASSET ? "ASSET_IMAGE" : "STORYBOARD_VIDEO";
        try {
            var targets = new LinkedHashSet<String>();
            for (long targetId : scope.targetIds()) {
                targets.add(targetKind + "Id:" + json.hash(targetId));
            }
            budgetService.consume(grant.projectId(), opType, scope.targetIds().size(), runId,
                    rawRequestId, grant.actor().userId(), targets, scope.productionRunId(),
                    scope.pipeline() == ProjectMediaPipeline.ASSET ? List.of() : scope.targetIds());
        } catch (SupervisionException failure) {
            if (scope.productionRunId() != null && "BUDGET_EXCEEDED".equals(failure.getErrorCode())
                    && failure.getDetails().containsKey("decisionId")) {
                epochs.pauseForBudget(grant.projectId(), scope.productionRunId(), scope.runEpoch(),
                        Long.parseLong(failure.getDetails().get("decisionId").toString()));
            }
            throw failure;
        }
    }

    ObjectNode shotStatus(ProjectGrant grant, String id) {
        var reservation = charges.find(id);
        if (reservation == null || reservation.getProjectId() != grant.projectId()) {
            throw McpProjectFailure.denied();
        }
        var data = json.object(Map.of("jobId", id, "chargeStatus", reservation.getStatus()));
        if ("AUDIO".equals(reservation.getModality())) {
            var task = voices.selectById(id);
            if (task == null || !grant.credentialId().equals(task.getMcpCredentialId())
                    && !handovers.delegated(grant, id, reservation.getRunId(), reservation.getRunEpoch())) {
                throw McpProjectFailure.denied();
            }
            data.put("purpose", task.getPurpose()).put("status", task.getState())
                    .put("terminal", !Set.of("QUEUED", "RUNNING", "INGESTING").contains(task.getState()));
            if ("COMPLETED".equals(task.getState())) {
                var result = json.read(task.getResultJson(), AudioTaskData.Result.class);
                data.set("mediaResourceIds", json.object(Map.of("ids",
                        result.audio().stream().map(MediaReference::id).toList())).get("ids"));
            }
        } else {
            var job = jobs.get(id);
            if (!grant.credentialId().equals(job.input().path("mcpCredentialId").asText())
                    && !handovers.delegated(grant, id, reservation.getRunId(), reservation.getRunEpoch())) {
                throw McpProjectFailure.denied();
            }
            data.put("purpose", job.input().path("formalFrame").asBoolean()
                    ? "FORMAL_PRINCIPAL_SHOOT" : "ANIMATIC_GUIDE_FRAME")
                    .put("status", job.state()).put("terminal", job.terminal());
            if ("SUCCEEDED".equals(job.state())) {
                data.putArray("mediaResourceIds").add(MediaReference.id(images.selectById(job.itemId()).getImageUrl()));
            }
        }
        data.setAll(json.object(auditRows.audit(grant.projectId(), id, null, null).getFirst()));
        return data;
    }

    ObjectNode status(ProjectGrant grant, String runId) {
        var run = runs.findRun(runId);
        if (run == null) {
            String state = pipelines.admissionStatus(runId, grant.principal().key());
            if (state == null) {
                throw McpProjectFailure.missing();
            }
            return json.object(Map.of("runId", runId, "status", state, "terminal", "FAILED".equals(state)));
        }
        if (!Objects.equals(run.getProjectId(), grant.projectId()) || run.getParentRunId() != null) {
            throw McpProjectFailure.denied();
        }
        var scope = ProjectGenerationScope.fromRun(run, json);
        if (scope == null || scope.projectId() != grant.projectId()) {
            throw McpProjectFailure.denied();
        }
        if (grant.principal().key().equals(scope.principalKey())) {
            return describe(run, scope(grant, run));
        }
        // 独立分镜视频不支持批次交接。与排队阶段保持相同的跨凭证不可见语义。
        if (scope.productionRunId() == null && scope.pipeline() == ProjectMediaPipeline.VIDEO) {
            throw McpProjectFailure.missing();
        }
        if (scope.productionRunId() == null || !handovers.delegated(grant, runId, scope.productionRunId(), scope.runEpoch())) {
            throw McpProjectFailure.denied();
        }
        return describe(run, scope);
    }

    private AiChatReqVO request(ProjectGrant grant, ProjectGenerationScope scope, ObjectNode args) {
        boolean asset = scope.pipeline() == ProjectMediaPipeline.ASSET;
        Map<String, Object> context = asset ? assetContext(grant, scope.targetIds(), args)
                : videos.generationContext(grant, scope);
        String title = asset ? "生成资产图片" : "生成分镜视频";
        String message = asset ? "请按已保存的生图提示词为选中的子资产生成图片。"
                : "请为指定场次中选中的镜头生成视频。";
        message += scope.regenerate() ? "允许重新生成这些目标的成品。"
                : "已存在成品的目标请跳过。";
        return new AiChatReqVO().setAgentType(scope.pipeline().root()).setProjectId(grant.projectId())
                .setCategory("pipeline").setTitle(title).setMessage(message).setContext(context)
                .setModelId(args.has("orchestrationModelId") ? id(args, "orchestrationModelId") : null)
                .setGenerationReviewModelId(args.has("reviewModelId") ? id(args, "reviewModelId") : null)
                .setToolExecutionMode(ToolExecutionMode.FULL_ACCESS.name()).setInheritAgentSkills(false);
    }

    private Map<String, Object> assetContext(ProjectGrant grant, List<Long> targetIds, ObjectNode args) {
        var parents = new LinkedHashSet<Long>();
        for (long target : targetIds) {
            var item = resources.get(ASSET_ITEM, target, grant.actor());
            if (!Objects.equals(item.header().projectId(), grant.projectId())) {
                throw McpProjectFailure.missing();
            }
            parents.add(item.data().path("assetId").longValue());
        }
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("selectedAssetIds", List.copyOf(parents));
        context.put("selectedAssetItemIds", targetIds);
        context.put("assetImageModelId", paid.assetModel(grant.projectId(), grant.actor().userId(),
                id(args, "imageModelId")));
        if (args.has("aspectRatio")) {
            context.put("assetImageAspectRatio", args.get("aspectRatio").textValue());
        }
        if (args.has("resolution")) {
            context.put("assetImageResolution", args.get("resolution").textValue());
        }
        return context;
    }

    private ProjectGenerationScope scope(ProjectGrant grant, AgentRun run) {
        if (!Objects.equals(run.getProjectId(), grant.projectId())
                || !Objects.equals(run.getUserId(), grant.actor().userId())
                || !Objects.equals(run.getActorTeamId(), grant.actor().teamId())
                || run.getParentRunId() != null) {
            throw McpProjectFailure.missing();
        }
        var scope = ProjectGenerationScope.fromRun(run, json);
        if (scope == null || !grant.principal().key().equals(scope.principalKey())) {
            throw McpProjectFailure.missing();
        }
        return scope;
    }

    private ObjectNode describe(AgentRun run, ProjectGenerationScope scope) {
        var status = AgentRunStatus.valueOf(run.getStatus());
        var output = json.object(Map.of("runId", run.getRunId(), "status", status.name(), "terminal", status.isTerminal(),
                "targetKind", scope.pipeline() == ProjectMediaPipeline.ASSET ? "assetItem" : "shot",
                "targetIds", scope.targetIds().stream().map(String::valueOf).toList()));
        if (status.isTerminal()) {
            output.set("mediaResourceIds", json.object(Map.of("ids",
                    snapshots.artifacts(scope.projectId(), run.getRunId()))).required("ids"));
        }
        var entries = auditRows.audit(scope.projectId(), null, run.getRunId(), null);
        if (entries.size() == 1) {
            output.setAll(json.object(entries.getFirst()));
        } else if (!entries.isEmpty()) {
            output.set("charges", json.object(Map.of("entries", entries)).get("entries"));
        }
        if (scope.sceneId() != null) {
            output.put("sceneId", scope.sceneId().toString());
        }
        if (status == AgentRunStatus.FAILED) {
            output.put("errorCode", run.getErrorCode());
            if (AgentRuntimeErrorCode.VIDEO_GENERATION_INCOMPLETE.getCode().equals(run.getErrorCode())) {
                output.put("errorMessage", run.getErrorMessage());
            }
        }
        return output;
    }
}

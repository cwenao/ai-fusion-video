package com.stonewu.fusion.service.generation.job;

import com.stonewu.fusion.service.supervision.HealthReviewBoundary;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.generation.ProjectGenerationScope;
import com.stonewu.fusion.service.editor.EditorEditPolicy;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.stonewu.fusion.entity.generation.GenerationSubmissionEntity;
import com.stonewu.fusion.entity.generation.RemoteGenerationJobEntity;
import com.stonewu.fusion.mapper.generation.GenerationSubmissionMapper;
import com.stonewu.fusion.mapper.generation.RemoteGenerationJobMapper;
import com.stonewu.fusion.entity.ai.AgentRun;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.entity.generation.ImageItem;
import com.stonewu.fusion.entity.generation.ImageTask;
import com.stonewu.fusion.entity.generation.VideoItem;
import com.stonewu.fusion.entity.generation.VideoTask;
import com.stonewu.fusion.mapper.ai.AgentRunMapper;
import com.stonewu.fusion.service.ai.comfyui.ComfyUiWorkflowService;
import com.stonewu.fusion.service.ai.comfyui.ComfyUiWorkflowCapabilities;
import cn.hutool.json.JSONUtil;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.agent.node.CanvasAgentNodeGeneration;
import com.stonewu.fusion.service.generation.GenerationExecutionContexts;
import com.stonewu.fusion.service.generation.GenerationKind;
import com.stonewu.fusion.service.generation.GenerationModelCapabilityService;
import com.stonewu.fusion.service.generation.VideoModelRules;
import com.stonewu.fusion.service.generation.image.ImageGenerationService;
import com.stonewu.fusion.service.generation.image.strategy.ImageGenerationStrategyRouter;
import com.stonewu.fusion.service.generation.review.GenerationContentReview.Criteria;
import com.stonewu.fusion.service.generation.review.GenerationContentReview.Selection;
import com.stonewu.fusion.service.generation.review.GenerationReviewAdmission;
import com.stonewu.fusion.service.generation.video.VideoGenerationService;
import com.stonewu.fusion.service.generation.video.strategy.VideoGenerationStrategyRouter;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.service.generation.GenerationStorage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * 原页面、画布和 Agent 共用的受理事务：任务、条目、远端记录和投递一起提交。
 */
@Service
@Slf4j
public class GenerationSubmissionService {
    @Autowired
    private PaidDispatchService dispatch;
    @Autowired
    private HealthReviewBoundary reviewBoundary;

    private final GenerationSubmissionMapper submissions;
    private final RemoteGenerationJobMapper remoteJobs;
    private final CanvasJson json;
    private final GenerationExecutionContexts contexts;
    private final GenerationModelSnapshot models;
    private final GenerationModelCapabilityService capabilities;
    private final ComfyUiWorkflowService workflows;
    private final ImageGenerationService images;
    private final VideoGenerationService videos;
    private final GenerationJobRepository jobs;
    private final GenerationOutbox outbox;
    private final GenerationRequestRepository requests;
    private final ImageGenerationStrategyRouter imageProtocols;
    private final VideoGenerationStrategyRouter videoProtocols;
    private final GenerationInputVersions inputVersions;
    private final CanvasAgentNodeGeneration agentNodes;
    private final GenerationReviewAdmission reviews;
    private final AssetImageReferencePolicy assetImageReferences;
    private final GenerationStorage storage;
    private final EditorEditPolicy editors;
    private final AgentRunMapper agentRunMapper;

    public GenerationSubmissionService(GenerationSubmissionMapper submissions,
                                        RemoteGenerationJobMapper remoteJobs,
                                        CanvasJson json,
                                        GenerationExecutionContexts contexts,
                                        GenerationModelSnapshot models,
                                        GenerationModelCapabilityService capabilities,
                                        ComfyUiWorkflowService workflows,
                                        ImageGenerationService images,
                                        VideoGenerationService videos,
                                        GenerationJobRepository jobs,
                                        GenerationOutbox outbox,
                                        GenerationRequestRepository requests,
                                        ImageGenerationStrategyRouter imageProtocols,
                                        VideoGenerationStrategyRouter videoProtocols,
                                        GenerationInputVersions inputVersions,
                                        CanvasAgentNodeGeneration agentNodes,
                                        GenerationReviewAdmission reviews,
                                        AssetImageReferencePolicy assetImageReferences,
                                        GenerationStorage storage,
                                        EditorEditPolicy editors,
                                        AgentRunMapper agentRunMapper) {
        this.submissions = submissions;
        this.remoteJobs = remoteJobs;
        this.json = json;
        this.contexts = contexts;
        this.models = models;
        this.capabilities = capabilities;
        this.workflows = workflows;
        this.images = images;
        this.videos = videos;
        this.jobs = jobs;
        this.outbox = outbox;
        this.requests = requests;
        this.imageProtocols = imageProtocols;
        this.videoProtocols = videoProtocols;
        this.inputVersions = inputVersions;
        this.agentNodes = agentNodes;
        this.reviews = reviews;
        this.assetImageReferences = assetImageReferences;
        this.storage = storage;
        this.editors = editors;
        this.agentRunMapper = agentRunMapper;
    }

    @CacheEvict(value = {"imageTask", "imageItems"}, allEntries = true)
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public GenerationSubmission image(ImageTask task, String requestId, ResourceCommandContext context,
                                      String nodeRunId) {
        dispatch.lockDispatch();
        return submitImage(task, requestId, context, nodeRunId, null, null, null);
    }

    @CacheEvict(value = {"imageTask", "imageItems"}, allEntries = true)
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public GenerationSubmission image(ImageTask task, String requestId, ResourceCommandContext context,
                                      String nodeRunId, Selection review) {
        dispatch.lockDispatch();
        return submitImage(task, requestId, context, nodeRunId, null, null, review);
    }

    @CacheEvict(value = {"imageTask", "imageItems"}, allEntries = true)
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public GenerationSubmission imageFrozen(ImageTask task, String requestId, ResourceCommandContext context,
                                            String nodeRunId, AiModel model, String apiHash) {
        dispatch.lockDispatch();
        return submitImage(task, requestId, context, nodeRunId, model, apiHash, null);
    }

    public void requireProductionRoutes(long project, List<Long> ids, Map<Long, String> signed) {
        for (long id : ids) {
            var plan = dispatch.route(project, id).plan();
            if (signed == null || !plan.getRoutingDigest().equals(signed.get(id))) {
                throw new SupervisionException(409, "ROUTING_PLAN_STALE", "请重新预检并授权整场计划", Map.of());
            }
        }
    }

    public Map<Long, String> routeDigests(long project, List<Long> ids) {
        return dispatch.routeDigests(project, ids);
    }

    public AiModel routedModel(long project, long shot, String run) {
        return dispatch.route(project, shot, run).model();
    }

    private GenerationSubmission submitImage(ImageTask task, String requestId, ResourceCommandContext context,
                                             String nodeRunId, AiModel frozen, String apiHash, Selection review) {
        String hash = requestHash(task, nodeRunId, review);
        var existing = existing(requestId, hash, GenerationKind.IMAGE, context, task.getProjectId());
        if (existing != null) {
            return existing;
        }
        contexts.prepare(task, context);
        editors.requireGenerationEnabled(task.getProjectId(), GenerationKind.IMAGE);
        var binding = dispatch.image(task, context, frozen);
        if (task.getAssetItemId() != null) {
            String current = json.hash(Map.of("version", task.getTargetVersion(), "modelId", task.getModelId(),
                    "purpose", binding.purpose().name()));
            if (!current.equals(boundDigest(context, task.getAssetItemId(), current))) {
                throw new GenerationJobException(409, "ROUTING_PLAN_STALE", "资产或路由已变化，请重新确认");
            }
        }
        bindRun(binding.snapshot(), context, task.getProjectId());
        validateCommon(task.getPrompt(), task.getCount());
        Criteria criteria = freezeReview(review, GenerationKind.IMAGE, task.getPrompt(), task.getProjectId(), context,
                task.getRefImageUrls());
        var model = frozen == null ? freeze(task.getModelId(), GenerationKind.IMAGE, task.getWorkflowVersionId())
                : models.frozen(frozen, GenerationKind.IMAGE, apiHash);
        if (!model.getId().equals(task.getModelId())) {
            throw GenerationJobException.invalid("冻结模型与生成输入不符");
        }
        task.setWorkflowVersionId(version(model, task.getWorkflowVersionId()));
        capabilities.validateImageTask(model, task);
        storage.require(GenerationKind.IMAGE, context);
        nodeRunId = agentNodes.admit(context, GenerationKind.IMAGE, model, task.getCount(), null, nodeRunId);
        assetImageReferences.enforce(task, context);
        inputVersions.freeze(task, context.actor());
        task.setExecutionContextJson(json.write(GenerationExecutionIdentity.worker(context)));
        task.setTaskId(UUID.randomUUID().toString());
        task.setStatus(0);
        task.setSuccessCount(0);
        task.setId(null);
        images.create(task);
        if (task.getProjectId() != null) {
            reviewBoundary.observe(task.getProjectId(), "RENDER_PROMPT", task.getPrompt());
        }
        String submissionId = insert(GenerationKind.IMAGE, task.getId(), task.getTaskId(), task.getProjectId(),
                requestId, hash, context, nodeRunId, model, criteria, binding, json.object(task));
        var itemIds = new ArrayList<Long>();
        for (int index = 0; index < task.getCount(); index++) {
            var item = images.createItem(ImageItem.builder().taskId(task.getId()).status(0).build());
            itemIds.add(item.getId());
        }
        int batch = imageProtocols.resolve(model, models.requireApi(model.getApiConfigId()))
                .batchSize(task, model, models.requireApi(model.getApiConfigId()));
        insertJobs(submissionId, model.getId(), itemIds, batch, json.object(task), context, task.getProjectId());
        accepted(submissionId);
        return jobs.submission(submissionId);
    }

    @CacheEvict(value = {"videoTask", "videoItems"}, allEntries = true)
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public GenerationSubmission video(VideoTask task, String requestId, ResourceCommandContext context,
                                      String nodeRunId) {
        dispatch.lockDispatch();
        return submitVideo(task, requestId, context, nodeRunId, null, null, null);
    }

    @CacheEvict(value = {"videoTask", "videoItems"}, allEntries = true)
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public GenerationSubmission video(VideoTask task, String requestId, ResourceCommandContext context,
                                      String nodeRunId, Selection review) {
        dispatch.lockDispatch();
        return submitVideo(task, requestId, context, nodeRunId, null, null, review);
    }

    @CacheEvict(value = {"videoTask", "videoItems"}, allEntries = true)
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public GenerationSubmission videoFrozen(VideoTask task, String requestId, ResourceCommandContext context,
                                            String nodeRunId, AiModel model, String apiHash) {
        dispatch.lockDispatch();
        return submitVideo(task, requestId, context, nodeRunId, model, apiHash, null);
    }

    @CacheEvict(value = {"videoTask", "videoItems"}, allEntries = true)
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public GenerationSubmission videoFrozen(VideoTask task, String requestId, ResourceCommandContext context,
                                            String nodeRunId, AiModel model, String apiHash, Selection review) {
        dispatch.lockDispatch();
        return submitVideo(task, requestId, context, nodeRunId, model, apiHash, review);
    }

    private GenerationSubmission submitVideo(VideoTask task, String requestId, ResourceCommandContext context,
                                             String nodeRunId, AiModel frozen, String apiHash, Selection review) {
        String hash = requestHash(task, nodeRunId, review);
        var existing = existing(requestId, hash, GenerationKind.VIDEO, context, task.getProjectId());
        if (existing != null) {
            return existing;
        }
        contexts.prepare(task, context);
        editors.requireGenerationEnabled(task.getProjectId(), GenerationKind.VIDEO);
        if (task.getShotId() != null) {
            var scope = projectScope(context);
            if (scope != null) {
                task.setProductionRunId(scope.productionRunId());
                task.setRunEpoch(scope.runEpoch());
                task.setDependencyDigest(routeDigest(scope, task.getShotId()));
            }
        }
        var binding = task.getGuideAssetItemId() == null ? dispatch.video(task, frozen, context.agentRunId())
                : dispatch.assetPreview(task, frozen, context, nodeRunId);
        bindRun(binding.snapshot(), context, task.getProjectId());
        Criteria criteria = freezeReview(review, GenerationKind.VIDEO, task.getPrompt(), task.getProjectId(), context,
                task.getFirstFrameImageUrl(), task.getLastFrameImageUrl(), task.getReferenceImageUrls(),
                task.getReferenceVideoUrls(), task.getReferenceAudioUrls());
        var model = frozen == null ? freeze(task.getModelId(), GenerationKind.VIDEO, task.getWorkflowVersionId())
                : models.frozen(frozen, GenerationKind.VIDEO, apiHash);
        var modelConfig = capabilities.getMergedModelConfig(model);
        var rules = VideoModelRules.from(modelConfig);
        validateCommon(task.getPrompt(), task.getCount(),
                rules != null && !Boolean.TRUE.equals(rules.promptRequired()));
        if (!model.getId().equals(task.getModelId())) {
            throw GenerationJobException.invalid("冻结模型与生成输入不符");
        }
        task.setWorkflowVersionId(version(model, task.getWorkflowVersionId()));
        if (task.getWatermark() == null && modelConfig.getBool("supportWatermark", true)) {
            task.setWatermark(false);
        }
        if (task.getGenerateAudio() == null
                && capabilities.getMergedModelConfig(model).getBool("supportGenerateAudio", true)) {
            task.setGenerateAudio(
                    rules != null && rules.defaultGenerateAudio() != null ? rules.defaultGenerateAudio() : true);
        }
        capabilities.validateVideoTask(model, task);
        storage.require(GenerationKind.VIDEO, context);
        Integer budgetDuration = rules == null ? task.getDuration() : Integer.valueOf(
                VideoModelRules.budgetSeconds(modelConfig, task.getDuration()));
        nodeRunId = agentNodes.admit(context, GenerationKind.VIDEO, model, task.getCount(), budgetDuration, nodeRunId);
        inputVersions.freeze(task, context.actor());
        inputVersions.validateVideoMedia(task, modelConfig, context.actor());
        task.setExecutionContextJson(json.write(GenerationExecutionIdentity.worker(context)));
        task.setTaskId(UUID.randomUUID().toString());
        task.setStatus(0);
        task.setSuccessCount(0);
        task.setId(null);
        videos.create(task);
        if (task.getProjectId() != null) {
            reviewBoundary.observe(task.getProjectId(), "RENDER_PROMPT", task.getPrompt());
        }
        String submissionId = insert(GenerationKind.VIDEO, task.getId(), task.getTaskId(), task.getProjectId(),
                requestId, hash, context, nodeRunId, model, criteria, binding, json.object(task));
        var itemIds = new ArrayList<Long>();
        for (int index = 0; index < task.getCount(); index++) {
            var item = videos.createItem(VideoItem.builder().taskId(task.getId()).status(0).build());
            itemIds.add(item.getId());
        }
        int batch = videoProtocols.resolve(model).batchSize(task, model, models.requireApi(model.getApiConfigId()));
        insertJobs(submissionId, model.getId(), itemIds, batch, json.object(task), context, task.getProjectId());
        accepted(submissionId);
        return jobs.submission(submissionId);
    }

    private ProjectGenerationScope projectScope(ResourceCommandContext context) {
        if (context.agentRunId() == null) {
            return null;
        }
        String root = resolveRootRunId(context.agentRunId());
        if (!root.startsWith(ProjectGenerationScope.RUN_ID_PREFIX)) {
            return null;
        }
        var scope = ProjectGenerationScope.fromRun(agentRunMapper.selectByRunId(root), json);
        if (scope == null) {
            throw GenerationJobException.invalid("请重新确认批次的生成范围");
        }
        return scope;
    }

    private String boundDigest(ResourceCommandContext context, long targetId, String supplied) {
        var scope = projectScope(context);
        return scope == null ? supplied : routeDigest(scope, targetId);
    }

    private String routeDigest(ProjectGenerationScope scope, long targetId) {
        if (scope.routeDigests() == null || !scope.routeDigests().containsKey(targetId)) {
            throw GenerationJobException.invalid("请重新确认生成目标与路由计划");
        }
        return scope.routeDigests().get(targetId);
    }

    private GenerationSubmission existing(String requestId, String hash, GenerationKind kind,
                                          ResourceCommandContext context, Long project) {
        requests.lock(requestId, context);
        // Agent 按原工具调用身份复用结果，不能通过改写请求编码重复发起付费生成。
        var row = "agent".equals(context.origin())
                ? submissions.selectAgentInvocation(requests.scope(context), context.agentRunId(), context.toolCallId())
                : submissions.selectOne(new LambdaQueryWrapper<GenerationSubmissionEntity>()
                .select(GenerationSubmissionEntity::getId, GenerationSubmissionEntity::getRequestHash,
                        GenerationSubmissionEntity::getKind)
                .eq(GenerationSubmissionEntity::getRequestId, requestId)
                .and(scope -> {
                    scope.eq(GenerationSubmissionEntity::getScopeKey, requests.bindingScope(context, project, kind));
                    if (project != null && "user".equals(context.origin())) {
                        // .20 之前的提交没有用途列，按原入口作用域、项目和动作精确双读。
                        scope.or(old -> old.eq(GenerationSubmissionEntity::getScopeKey, requests.scope(context))
                                .eq(GenerationSubmissionEntity::getProjectId, project)
                                .eq(GenerationSubmissionEntity::getKind, kind.name())
                                .isNull(GenerationSubmissionEntity::getPurpose));
                    }
                }));
        if (row == null) {
            requests.requireNotWithdrawn(requestId, context);
            return null;
        }
        if (!row.getRequestHash().equals(hash) || !row.getKind().equals(kind.name())) {
            throw new GenerationJobException(409, "IDEMPOTENCY_PARAM_DRIFT", "此请求标识已用于不同的生成内容");
        }
        var previous = jobs.submission(row.getId());
        contexts.requireRead(previous.kind(), previous.taskId(), context.actor());
        return previous;
    }

    private Criteria freezeReview(Selection review, GenerationKind kind, String prompt, Long projectId,
                                  ResourceCommandContext context, String... references) {
        if (review == null) {
            return null;
        }
        boolean hasReferences = Stream.of(references)
                .anyMatch(value -> value != null && !value.isBlank() && !value.strip().equals("[]"));
        return reviews.freeze(review, kind, prompt, hasReferences, projectId, context.actor());
    }

    private String requestHash(Object task, String nodeRunId, Selection review) {
        var input = json.object(Map.of("input", task, "nodeRunId", nodeRunId == null ? "" : nodeRunId));
        if (review != null) {
            input.put("reviewModelId", review.modelId());
            if (review.take() != null) {
                input.put("takeScopeDigest", json.hash(review.take()));
            }
            if (review.targetId() != null) {
                input.put("reviewTargetId", review.targetId());
            }
        }
        return json.hash(input);
    }

    private String insert(GenerationKind kind, long taskId, String publicId, Long projectId, String requestId,
                          String hash, ResourceCommandContext context, String nodeRunId, AiModel model,
                          Criteria review, PaidDispatchService.Binding binding, ObjectNode parameters) {
        String id = UUID.randomUUID().toString();
        String apiHash = models.fingerprint(models.requireApi(model.getApiConfigId()));
        if (kind == GenerationKind.IMAGE) {
            binding.snapshot().put("dialect", model.getModelProtocol()).put("modelCode", model.getCode());
        }
        binding.snapshot().put("apiConfigId", model.getApiConfigId());
        // 原始输入含业务请求数量，分批后只允许 count 和本批输出编号不同。
        parameters.remove("count");
        binding.snapshot().put("parameterDigest", json.hash(parameters));
        submissions.insertQueued(GenerationSubmissionEntity.builder().id(id).requestId(requestId)
                .purpose(binding.purpose().name()).routingSnapshotJson(json.write(binding.snapshot()))
                .scopeKey(requests.bindingScope(context, projectId, kind)).requestHash(hash).kind(kind.name()).taskId(taskId)
                .publicTaskId(publicId)
                .actorUserId(context.actor().userId()).actorTeamId(context.actor().teamId()).projectId(projectId)
                .canvasNodeRunId(nodeRunId).contextJson(json.write(context)).modelSnapshotJson(json.write(model))
                .apiConfigId(model.getApiConfigId()).apiConfigHash(apiHash)
                .contentReviewJson(review == null ? null : json.write(review)).build());
        return id;
    }

    private void insertJobs(String submissionId, long modelId, List<Long> itemIds, int batchSize, ObjectNode original,
                            ResourceCommandContext context, Long projectId) {
        if (batchSize < 1 || batchSize > itemIds.size()) {
            throw GenerationJobException.invalid("协议返回了无效的批量大小");
        }
        for (int start = 0; start < itemIds.size(); start += batchSize) {
            var group = itemIds.subList(start, Math.min(itemIds.size(), start + batchSize));
            var input = original.deepCopy();
            input.put("count", group.size());
            var values = input.putArray("_resultItemIds");
            group.forEach(values::add);
            insertJob(submissionId, modelId, group.getFirst(), start, input, context, projectId);
        }
    }

    private void insertJob(String submissionId, long modelId, long itemId, int index, ObjectNode input,
                           ResourceCommandContext context, Long projectId) {
        remoteJobs.insertQueued(RemoteGenerationJobEntity.builder().id(UUID.randomUUID().toString())
                .submissionId(submissionId).itemId(itemId).itemIndex(index).modelId(modelId)
                .actorUserId(context.actor().userId()).projectId(projectId).inputJson(json.write(input)).build());
    }

    private void accepted(String id) {
        outbox.enqueue("generation:" + id + ":1", "GENERATION_ACCEPTED", id, GenerationOutbox.state(id, 1, "QUEUED"));
        log.debug("生成任务已受理: submissionId={}", id);
    }

    private AiModel freeze(Long modelId, GenerationKind kind, Long versionId) {
        return versionId == null ? models.freeze(modelId, kind) : models.freeze(modelId, kind, versionId);
    }

    private Long version(AiModel model, Long requested) {
        if (model.getComfyuiWorkflowId() == null) {
            if (requested != null) {
                throw GenerationJobException.invalid("普通模型不能指定 ComfyUI 工作流版本");
            }
            return null;
        }
        var workflow = workflows.requireWorkflow(model.getComfyuiWorkflowId());
        if (!Integer.valueOf(1).equals(workflow.getStatus())) {
            throw GenerationJobException.invalid("ComfyUI 工作流已停用");
        }
        Long frozenVersion = Boolean.TRUE.equals(model.getGenerationConfigSnapshot())
                ? JSONUtil.parseObj(model.getConfig()).getLong(ComfyUiWorkflowCapabilities.VERSION_KEY) : null;
        if (frozenVersion != null && requested != null && !frozenVersion.equals(requested)) {
            throw GenerationJobException.invalid("工作流版本与已冻结的模型能力不一致");
        }
        Long id = frozenVersion != null ? frozenVersion : requested == null ? workflow.getActiveVersionId() : requested;
        if (id == null) {
            throw GenerationJobException.invalid("ComfyUI 工作流没有发布版本");
        }
        var version = workflows.requireVersion(id);
        if (!Boolean.TRUE.equals(version.getPublished()) || !version.getWorkflowId().equals(workflow.getId())) {
            throw GenerationJobException.invalid("ComfyUI 版本未发布或不属于所选模型");
        }
        return id;
    }

    private void validateCommon(String prompt, Integer count) {
        validateCommon(prompt, count, false);
    }

    private void validateCommon(String prompt, Integer count, boolean mediaPromptOptional) {
        if (!mediaPromptOptional && (prompt == null || prompt.isBlank()) || prompt != null && prompt.length() > 100_000) {
            throw GenerationJobException.invalid("请填写有效的创作要求，最多 100000 字符");
        }
        if (count == null || count < 1 || count > 32) {
            throw GenerationJobException.invalid("一次生成数量必须为 1 至 32");
        }
    }

    private void bindRun(ObjectNode snapshot, ResourceCommandContext context, Long project) {
        if (project == null) {
            return;
        }
        if (context.agentRunId() != null) {
            String root = resolveRootRunId(context.agentRunId());
            if (root.startsWith(ProjectGenerationScope.RUN_ID_PREFIX)) {
                var scope = ProjectGenerationScope.fromRun(agentRunMapper.selectByRunId(root), json);
                snapshot.put("prepaidRun", root);
                snapshot.put("productionRunId", scope.productionRunId());
                snapshot.put("runEpoch", scope.runEpoch());
            }
        }
        dispatch.verifyRun(project, snapshot.hasNonNull("productionRunId") ? snapshot.get("productionRunId").asLong() : null,
                snapshot.hasNonNull("runEpoch") ? snapshot.get("runEpoch").asLong() : null);
    }

    private String resolveRootRunId(String runId) {
        String currentId = runId;
        for (int depth = 0; depth < 6; depth++) {
            AgentRun run = agentRunMapper.selectByRunId(currentId);
            if (run == null || run.getParentRunId() == null || run.getParentRunId().isBlank()) {
                return currentId;
            }
            currentId = run.getParentRunId();
        }
        return currentId;
    }

}

package com.stonewu.fusion.service.generation.job;

import com.stonewu.fusion.service.supervision.ShotFrames;
import com.stonewu.fusion.service.supervision.phase5a.ProviderHealthWindow;
import com.stonewu.fusion.service.supervision.kernel.AuthoritativePricingService;
import com.stonewu.fusion.service.ai.model.AiModelMetadataResolver;
import com.stonewu.fusion.service.supervision.ShotExecutionCompiler;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.ObjectProvider;
import com.stonewu.fusion.service.mcp.McpProjectCredentials;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.kernel.RunEpochService;
import com.stonewu.fusion.service.generation.ProjectMediaVersions;
import java.math.BigDecimal;
import java.util.stream.Collectors;
import java.util.LinkedHashMap;
import java.util.Objects;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import com.stonewu.fusion.mapper.supervision.ProjectBudgetMapper;
import java.util.Map;
import java.util.ArrayList;
import java.util.List;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.generation.GenerationKind;
import com.stonewu.fusion.service.canvas.model.CanvasValueType;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.entity.generation.VideoTask;
import com.stonewu.fusion.entity.generation.ImageTask;
import com.stonewu.fusion.service.supervision.ApprovalDependencyDigestService;
import com.stonewu.fusion.service.supervision.ArtifactPurpose;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.entity.supervision.phase3b.ShotTierRoutingPlanEntity;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.repository.resource.ResourceReadRepository;
import com.stonewu.fusion.mapper.generation.GenerationSubmissionMapper;
import com.stonewu.fusion.service.supervision.phase3b.ModelTierCapabilityRouterService;
import com.stonewu.fusion.service.supervision.LayeredModelDefaultPolicyService;
import com.stonewu.fusion.mapper.supervision.phase3b.ShotTierRoutingPlanMapper;
import com.stonewu.fusion.service.supervision.FormalAdmissionService;
import com.stonewu.fusion.service.supervision.DispatchGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import com.stonewu.fusion.service.supervision.ReshootPlanService;
import com.stonewu.fusion.service.supervision.CritiqueRulePromotionService;

@Service
@RequiredArgsConstructor
public class PaidDispatchService {
    @Autowired
    private AiModelMetadataResolver metadata;

    @Autowired
    private ShotExecutionCompiler executionCompiler;

    private final ObjectProvider<McpProjectCredentials> credentials;
    private final ProviderHealthWindow health;
    private final AuthoritativePricingService pricing;

    public void acquire(GenerationSubmission submission, String prompt) {
        health.acquire(submission.apiConfigId(), prompt);
    }

    public void outcome(GenerationSubmission submission, Throwable failure) {
        health.outcome(submission.apiConfigId(), failure);
    }

    private final ProjectBudgetMapper budgets;
    private final GenerationAttemptRepository attempts;
    private final ChargeLedgerService charges;
    private final RunEpochService epochs;
    private final DispatchGuard guard;
    private final ReshootPlanService reshoots;
    private final CritiqueRulePromotionService critiqueRules;
    private final GenerationModelSnapshot models;
    private final FormalAdmissionService admission;
    private final ShotTierRoutingPlanMapper routes;
    private final LayeredModelDefaultPolicyService policy;
    private final ModelTierCapabilityRouterService router;
    private final GenerationSubmissionMapper submissions;
    private final ResourceReadRepository resources;
    private final ProjectMediaVersions versions;
    private final CanvasJson json;

    public void lockDispatch() {
        charges.lockDispatch();
    }

    public record Route(ShotTierRoutingPlanEntity plan, AiModel model) {
    }

    public record Binding(ArtifactPurpose purpose, ObjectNode snapshot) {
    }

    public Route route(long project, long shot) {
        return route(project, shot, null);
    }

    public Route route(long project, long shot, String run) {
        return select(project, shot, run, true);
    }

    private Route select(long project, long shot, String run, boolean canAdvance) {
        guard.requireOpen();
        var current = admission.require(project, shot, run);
        var plan = routes.selectOne(Wrappers.<ShotTierRoutingPlanEntity>lambdaQuery()
                .eq(ShotTierRoutingPlanEntity::getProjectId, project)
                .eq(ShotTierRoutingPlanEntity::getShotId, shot));
        if (plan == null || plan.getPlanVersion() == null || plan.getFrozenQuoteJson() == null
                || plan.getRoutingDigest() == null || plan.getSelectedModelCode() == null || plan.getStatus() == null
                || plan.getAttemptIndex() == null || plan.getFallbackChainJson() == null
                || plan.getReferenceBindingsJson() == null || plan.getShotTier() == null
                || !current.getVersion().equals(plan.getTargetVersion())
                || !ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT.name().equals(plan.getPurpose())) {
            throw stale();
        }
        if ("EXHAUSTED_ESCALATED".equals(plan.getStatus())) {
            throw exhausted();
        }
        if (!Set.of("ROUTED", "ROUTED_FALLBACK", "FIRST_PASS_APPROVED").contains(plan.getStatus())
                || !ModelTierCapabilityRouterService.VALID_TIERS.contains(plan.getShotTier())
                || !json.read(plan.getFallbackChainJson(), JsonNode.class).path(plan.getAttemptIndex()).asText()
                .equals(plan.getSelectedModelCode())
                || !ApprovalDependencyDigestService.routingDigest(json, plan).equals(plan.getRoutingDigest())) {
            throw stale();
        }
        if ("STATIC_25D_MOTION".equals(plan.getSelectedGenerationMode())) {
            throw exhausted();
        }
        var model = policy.video(project, plan.getSelectedModelCode());
        if (!router.enabled(plan) || model.isEmpty() || !router.eligible(current, model.get())) {
            if (!canAdvance) {
                throw exhausted();
            }
            plan = router.advanceUnavailable(plan);
            if ("EXHAUSTED_ESCALATED".equals(plan.getStatus())) {
                throw exhausted();
            }
            model = policy.video(project, plan.getSelectedModelCode());
        }
        var selected = model.orElseThrow(this::exhausted);
        var refs = json.read(plan.getReferenceBindingsJson(), JsonNode.class);
        ShotFrames.anchor(refs, "first");
        ShotFrames.anchor(refs, "last");
        var quote = json.read(plan.getFrozenQuoteJson(), JsonNode.class);
        var compiled = executionCompiler.compile(project, shot, true);
        if (!compiled.compiledDigest().equals(quote.path("compiledDigest").asText())) {
            throw stale();
        }
        if (!compiled.constraints().isEmpty()) {
            ShotExecutionCompiler.requireTransport(metadata.resolve(selected).modelProtocol());
        }
        var rules = critiqueRules.instructions(project, shot);
        if (rules.isEmpty() ? quote.has("critiqueDigest") : !json.hash(rules).equals(quote.path("critiqueDigest").asText())) {
            throw stale();
        }
        if (quote.path("modelId").asLong() != selected.getId()
                || quote.path("apiConfigId").asLong() != selected.getApiConfigId()) {
            throw stale();
        }
        return new Route(plan, selected);
    }

    /** 预检只读取计划，不做外部调用，也不受应急开关影响。 */
    public Map<Long, String> routeDigests(long project, List<Long> ids) {
        var digests = new LinkedHashMap<Long, String>();
        for (var plan : routes.selectList(Wrappers.<ShotTierRoutingPlanEntity>lambdaQuery()
                .eq(ShotTierRoutingPlanEntity::getProjectId, project)
                .in(ShotTierRoutingPlanEntity::getShotId, ids)
                .isNotNull(ShotTierRoutingPlanEntity::getRoutingDigest))) {
            digests.put(plan.getShotId(), plan.getRoutingDigest());
        }
        return Map.copyOf(digests);
    }

    public long assetModel(long project, long actor, long requested) {
        long selected = imageModel(project, actor, ArtifactPurpose.PRE_PRODUCTION_GUIDE, requested);
        return models.freeze(selected, GenerationKind.IMAGE).getId();
    }

    public long imageModel(long project, long actor, ArtifactPurpose purpose, Long requested) {
        guard.requireOpen();
        if (requested != null) {
            return policy.require(project, requested, GenerationKind.IMAGE).getId();
        }
        return policy.resolve(project, purpose.name(), actor, GenerationKind.IMAGE)
                .orElseThrow(() -> SupervisionException.invalid("请选择图像模型")).getId();
    }

    public Binding image(ImageTask task, ResourceCommandContext context, AiModel frozen) {
        guard.requireOpen();
        Long project = task.getProjectId();
        var purpose = task.getGuideShotId() == null ? ArtifactPurpose.PRE_PRODUCTION_GUIDE
                : ArtifactPurpose.ANIMATIC_GUIDE_FRAME;
        if (Boolean.TRUE.equals(task.getFormalFrame())) {
            if (task.getGuideShotId() == null || task.getRefImageUrls() != null || task.getProductionRunId() == null) {
                throw ambiguous();
            }
            reshoots.requireProduction(project, task.getProductionRunId(), task.getRunEpoch(), List.of(task.getGuideShotId()));
            admission.require(project, task.getGuideShotId());
            purpose = ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT;
        }
        if (task.getGuideShotId() != null && task.getAssetItemId() != null) {
            throw ambiguous();
        }
        Long target = task.getGuideShotId() == null ? task.getAssetItemId() : task.getGuideShotId();
        if (target != null) {
            var header = resources.require(task.getGuideShotId() == null ? CanvasValueType.ASSET_ITEM : CanvasValueType.SHOT,
                    target, false);
            if (project == null || !project.equals(header.projectId()) || task.getTargetVersion() != null
                    && task.getTargetVersion() != header.version()
                    && !versions.compatibleFrame(context.actor(), target, task.getTargetVersion(), header.version(),
                            task.getGuideFrame())) {
                throw stale();
            }
            task.setTargetVersion(header.version());
        }
        if (project != null) {
            task.setModelId(imageModel(project, context.actor().userId(), purpose, task.getModelId()));
            if (frozen != null && !task.getModelId().equals(frozen.getId())) {
                throw stale();
            }
        }
        ShotExecutionCompiler.Compilation compiled = null;
        if (task.getGuideShotId() != null) {
            compiled = executionCompiler.compile(project, target, Boolean.TRUE.equals(task.getFormalFrame()));
            task.setRefImageUrls(executionCompiler.references(task.getRefImageUrls(), List.of(compiled)));
            if (!compiled.constraints().isEmpty()) {
                var selected = frozen == null ? models.freeze(task.getModelId(), GenerationKind.IMAGE) : frozen;
                ShotExecutionCompiler.requireImageTransport(selected.getModelProtocol());
            }
            task.setPrompt(compiled.apply(task.getPrompt()));
            executionCompiler.record(compiled, "FRAME", task);
        }
        ShotExecutionCompiler.AssetPlan asset = null;
        if (task.getAssetItemId() != null) {
            asset = executionCompiler.asset(project, target);
            if (!asset.scopes().isEmpty()) {
                var selected = frozen == null ? models.freeze(task.getModelId(), GenerationKind.IMAGE) : frozen;
                ShotExecutionCompiler.requireImageTransport(selected.getModelProtocol());
                task.setPrompt(asset.apply(task.getPrompt()));
                executionCompiler.recordAsset(asset, target);
            }
        }
        var snapshot = json.object(task);
        if (asset != null) {
            snapshot.put("assetRuleDigest", asset.digest());
        }
        if (compiled != null) {
            snapshot.put("compiledDigest", compiled.compiledDigest());
        }
        if (project != null) {
            var budget = budgets.ensurePool(project);
            snapshot.putObject("frozenQuote").put("unitPrice", budget.getImageUnitCost()).put("quantity", task.getCount());
        }
        snapshot.put("purpose", purpose.name()).put("planVersion", 1).put("tier", "B_TRANSITION");
        snapshot.putArray("orderedFallbackChain").add(task.getModelId());
        return new Binding(purpose, snapshot);
    }

    /** 画布资产动效只供前置预览。目标来自节点已冻结的单一子资产，不从提示词猜测镜头。 */
    public Binding assetPreview(VideoTask task, AiModel frozen, ResourceCommandContext context, String nodeRunId) {
        guard.requireOpen();
        if (task.getProjectId() == null || task.getTargetVersion() == null || task.getShotId() != null
                || task.getProductionShots() != null || task.getRetakeConfirmation() != null
                || frozen == null || context.canvasId() == null || nodeRunId == null) {
            throw ambiguous();
        }
        verifyAssetPreview(task.getProjectId(), task.getGuideAssetItemId(), task.getTargetVersion(), frozen);
        var snapshot = json.object(task);
        var pool = budgets.ensurePool(task.getProjectId());
        snapshot.putObject("frozenQuote").put("unitPrice", pool.getVideoUnitCost());
        snapshot.put("purpose", ArtifactPurpose.PRE_PRODUCTION_GUIDE.name()).put("planVersion", 1)
                .put("modelCode", frozen.getCode()).put("dialect", frozen.getModelProtocol());
        snapshot.putArray("orderedFallbackChain").add(frozen.getId());
        return new Binding(ArtifactPurpose.PRE_PRODUCTION_GUIDE, snapshot);
    }

    private void verifyAssetPreview(long project, long asset, int version, AiModel frozen) {
        var header = resources.require(CanvasValueType.ASSET_ITEM, asset, false);
        var permitted = policy.require(project, frozen.getId(), GenerationKind.VIDEO);
        if (!Objects.equals(header.projectId(), project) || header.version() != version
                || !permitted.getApiConfigId().equals(frozen.getApiConfigId())
                || !permitted.getCode().equals(frozen.getCode())) {
            throw stale();
        }
    }

    public Binding video(VideoTask task, AiModel frozen, String run) {
        guard.requireOpen();
        if (task.getProjectId() == null && task.getShotId() == null && task.getProductionShots() == null) {
            return new Binding(ArtifactPurpose.STANDALONE, json.object(task));
        }
        if (task.getProjectId() == null || task.getShotId() == null
                && (task.getProductionShots() == null || task.getProductionShots().isEmpty())) {
            throw ambiguous();
        }
        var ids = task.getProductionShots() == null ? List.of(task.getShotId())
                : List.copyOf(task.getProductionShots().keySet());
        reshoots.requireProduction(task.getProjectId(), task.getProductionRunId(), task.getRunEpoch(), ids);
        var plans = new ArrayList<ShotTierRoutingPlanEntity>();
        for (long id : ids) {
            var route = select(task.getProjectId(), id, run, frozen == null && task.getDependencyDigest() == null);
            var plan = route.plan();
            Integer expected = task.getProductionShots() == null ? task.getTargetVersion() : task.getProductionShots().get(id);
            if (expected != null && !expected.equals(plan.getTargetVersion())
                    || task.getPlanVersion() != null && !task.getPlanVersion().equals(plan.getPlanVersion())
                    || task.getDependencyDigest() != null && !task.getDependencyDigest().equals(plan.getRoutingDigest())
                    || frozen != null && (!frozen.getId().equals(route.model().getId())
                    || !frozen.getApiConfigId().equals(route.model().getApiConfigId()))) {
                throw stale();
            }
            if ((task.getProductionShots() != null || task.getRetakeConfirmation() != null)
                    && (task.getSignedRoutes() == null || !plan.getRoutingDigest().equals(task.getSignedRoutes().get(id)))) {
                throw stale();
            }
            plans.add(plan);
            task.setModelId(route.model().getId());
        }
        var plan = plans.getFirst();
        if (task.getProductionShots() != null) {
            // 已签整场工作流与每镜选型、方言、顺序一起验签。禁止将整场时长替换为首镜时长。
            String prompt = plans.stream().map(ShotTierRoutingPlanEntity::getCompiledDialectPrompt)
                    .collect(Collectors.joining("\n"));
            if (!prompt.equals(task.getPrompt()) || plans.stream()
                    .anyMatch(p -> !plan.getDialectFamily().equals(p.getDialectFamily()))) {
                throw stale();
            }
        } else if (task.getRetakeConfirmation() != null) {
            // 补拍是已确认的局部区间，保留报价绑定的时长、导帧顺序与动作。
            task.setPlanVersion(plan.getPlanVersion());
            task.setTargetVersion(plan.getTargetVersion());
            task.setDependencyDigest(plan.getRoutingDigest());
        } else {
            task.setTargetVersion(plan.getTargetVersion());
            task.setPlanVersion(plan.getPlanVersion());
            task.setDependencyDigest(plan.getRoutingDigest());
            task.setPrompt(plan.getCompiledDialectPrompt());
            task.setDuration(ShotFrames.purchased(json.read(plan.getFrozenQuoteJson(), JsonNode.class),
                    plan.getSelectedModelCode()));
            var refs = json.read(plan.getReferenceBindingsJson(), JsonNode.class);
            String first = ShotFrames.anchor(refs, "first");
            String last = ShotFrames.anchor(refs, "last");
            if (first != null) {
                task.setFirstFrameImageUrl(MediaReference.of(first));
                task.setGenerateMode("image2video");
            }
            if (last != null) {
                task.setLastFrameImageUrl(MediaReference.of(last));
            }
            if (refs.has("subjectMediaIds")) {
                var images = new ArrayList<String>();
                refs.path("subjectMediaIds").forEach(id -> images.add(MediaReference.of(id.asText())));
                if (refs.has("sceneMediaId")) {
                    images.add(MediaReference.of(refs.path("sceneMediaId").asText()));
                }
                task.setReferenceImageUrls(json.write(images));
            }
        }
        var compiled = ids.stream().map(id -> executionCompiler.compile(task.getProjectId(), id, true)).toList();
        for (var c : compiled) {
            task.setPrompt(c.apply(task.getPrompt()));
        }
        String references = executionCompiler.references(task.getReferenceImageUrls(), compiled);
        if (references != null) {
            var idsInFrames = new HashSet<String>();
            idsInFrames.add(task.getFirstFrameImageUrl());
            idsInFrames.add(task.getLastFrameImageUrl());
            var remaining = new LinkedHashSet<String>();
            for (var image : json.read(references, JsonNode.class)) {
                if (!idsInFrames.contains(image.asText())) {
                    remaining.add(image.asText());
                }
            }
            task.setReferenceImageUrls(remaining.isEmpty() ? null : json.write(remaining));
        }
        task.setDialect(plan.getDialectFamily());
        for (var c : compiled) {
            executionCompiler.record(c, "VIDEO", task);
        }
        var binding = json.object(task);
        binding.set("plans", json.object(Map.of("plans", plans)).get("plans"));
        return new Binding(ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT, binding);
    }

    // 只拦截全新供应商意图，轮询、已受理回执和文件入库均可继续。
    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = RunEpochService.Held.class)
    public GenerationAttemptRepository.Attempt beginSubmission(GenerationSubmission submission,
            RemoteGenerationJob job, GenerationPreparedRequest request) {
        charges.lockDispatch();
        var binding = beforeSend(submission, job);
        if (submission.projectId() != null) {
            reserve(submission, job, binding, true);
        }
        // 租约、取消和尝试状态的最终校验与预占共用事务，失败不会留下未外发的预占。
        return attempts.begin(job.claim(), request);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public JsonNode beforeSend(GenerationSubmission submission, RemoteGenerationJob job) {
        charges.lockDispatch();
        guard.requireOpen();
        var row = submissions.selectById(submission.id());
        if (row.getPurpose() == null || row.getRoutingSnapshotJson() == null) {
            throw stale();
        }
        var binding = json.read(row.getRoutingSnapshotJson(), JsonNode.class);
        var parameters = job.input().deepCopy();
        parameters.remove(List.of("count", "_resultItemIds"));
        if (!submission.id().equals(job.submissionId()) || !submission.model().getId().equals(job.modelId())
                || submission.model().getId() != binding.path("modelId").asLong()
                || binding.path("apiConfigId").asLong() != submission.apiConfigId()
                || !json.hash(parameters).equals(binding.path("parameterDigest").asText())) {
            throw stale();
        }
        if (submission.kind() == GenerationKind.IMAGE && row.getProjectId() != null) {
            if (policy.restricted(row.getProjectId(), GenerationKind.IMAGE)) {
                var model = policy.require(row.getProjectId(), submission.model().getId(), GenerationKind.IMAGE);
                if (!model.getApiConfigId().equals(submission.apiConfigId())) {
                    throw stale();
                }
            }
            if (binding.hasNonNull("mcpCredentialId")) {
                credentials.getObject().recheckPrincipal(binding.get("mcpCredentialId").asText(),
                        row.getProjectId(), submission.context().actor(), true);
            }
            boolean guide = binding.hasNonNull("guideShotId");
            if (ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT.name().equals(row.getPurpose())) {
                reshoots.requireProduction(row.getProjectId(), binding.path("productionRunId").asLong(),
                        binding.path("runEpoch").asLong(), List.of(binding.required("guideShotId").asLong()));
                var shot = admission.require(row.getProjectId(), binding.required("guideShotId").asLong());
                if (shot.getVersion() != binding.required("targetVersion").asInt()) {
                    throw stale();
                }
            }
            if (guide && !executionCompiler.compile(row.getProjectId(), binding.get("guideShotId").asLong(),
                    binding.path("formalFrame").asBoolean()).compiledDigest().equals(binding.path("compiledDigest").asText())) {
                throw stale();
            }
            if (binding.hasNonNull("assetItemId")) {
                var asset = executionCompiler.asset(row.getProjectId(), binding.get("assetItemId").asLong());
                if ((binding.has("assetRuleDigest") || !asset.scopes().isEmpty())
                        && !asset.digest().equals(binding.path("assetRuleDigest").asText())) {
                    throw stale();
                }
            }
            if (guide || binding.hasNonNull("assetItemId")) {
                var header = resources.require(guide ? CanvasValueType.SHOT : CanvasValueType.ASSET_ITEM,
                        binding.path(guide ? "guideShotId" : "assetItemId").asLong(), false);
                int expected = binding.path("targetVersion").asInt(-1);
                if (!Objects.equals(header.projectId(), row.getProjectId())
                        || header.version() != expected && !(guide && versions.compatibleFrame(
                        submission.context().actor(), header.resourceId(), expected, header.version(),
                        binding.path("guideFrame").textValue()))) {
                    throw stale();
                }
            }
        }
        if (submission.kind() == GenerationKind.VIDEO && row.getProjectId() != null) {
            if (ArtifactPurpose.PRE_PRODUCTION_GUIDE.name().equals(row.getPurpose())
                    && row.getCanvasNodeRunId() != null && submission.context().canvasId() != null
                    && binding.hasNonNull("guideAssetItemId") && !binding.hasNonNull("shotId")
                    && !binding.hasNonNull("productionShots")) {
                verifyAssetPreview(row.getProjectId(), binding.path("guideAssetItemId").asLong(),
                        binding.path("targetVersion").asInt(-1), submission.model());
                return binding;
            }
            if (!binding.path("plans").isArray() || binding.path("plans").isEmpty()) {
                throw stale();
            }
            var ids = new ArrayList<Long>();
            binding.path("plans").forEach(plan -> ids.add(plan.path("shotId").asLong()));
            reshoots.requireProduction(row.getProjectId(),
                    binding.hasNonNull("productionRunId") ? binding.get("productionRunId").asLong() : null,
                    binding.hasNonNull("runEpoch") ? binding.get("runEpoch").asLong() : null, ids);
            for (var snapshot : binding.path("plans")) {
                var current = select(row.getProjectId(), snapshot.path("shotId").asLong(),
                        submission.context().agentRunId(), false);
                if (!current.plan().getRoutingDigest().equals(snapshot.path("routingDigest").asText())
                        || !submission.model().getId().equals(current.model().getId())
                        || !submission.model().getApiConfigId().equals(current.model().getApiConfigId())) {
                    throw stale();
                }
            }
        }
        return binding;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void verifyRun(long project, Long runId, Long epoch) {
        charges.lockDispatch();
        if ((runId == null) != (epoch == null)) {
            throw RunEpochService.stale();
        }
        if (runId != null) {
            var run = epochs.lock(project, runId, epoch);
            if (!"RUNNING".equals(run.getStatus())) {
                throw RunEpochService.stale();
            }
        }
    }

    public void reserveFrame(GenerationSubmission submission, RemoteGenerationJob job) {
        health.checkChannel(submission.apiConfigId());
        reserve(submission, job, beforeSend(submission, job), false);
    }

    private void reserve(GenerationSubmission submission, RemoteGenerationJob job, JsonNode binding, boolean begin) {
        Long runId = binding.hasNonNull("productionRunId") ? binding.get("productionRunId").asLong() : null;
        Long epoch = binding.hasNonNull("runEpoch") ? binding.get("runEpoch").asLong() : null;
        String target = "prompt:" + json.hash(binding.path("prompt"));
        var covered = new HashSet<String>();
        var shots = new ArrayList<Long>();
        for (var plan : binding.path("plans")) {
            shots.add(plan.required("shotId").asLong());
            covered.add("shotId:" + json.hash(plan.required("shotId").asLong()));
        }
        for (String field : List.of("shotId", "guideShotId", "assetItemId", "guideAssetItemId", "productionShots")) {
            if (binding.hasNonNull(field)) {
                target = field + ":" + json.hash(binding.get(field));
                if ("guideShotId".equals(field) || "shotId".equals(field)) {
                    shots.add(binding.get(field).asLong());
                    target = "shotId:" + json.hash(binding.get(field).asLong());
                } else if ("guideAssetItemId".equals(field) || "assetItemId".equals(field)) {
                    target = "assetItemId:" + json.hash(binding.get(field).asLong());
                }
                break;
            }
        }
        BigDecimal unit = binding.path("frozenQuote").path("unitPrice").decimalValue();
        if (binding.has("plans")) {
            BigDecimal maxPrice = BigDecimal.ZERO;
            for (var plan : binding.path("plans")) {
                var frozen = json.read(plan.path("frozenQuoteJson").asText(), JsonNode.class);
                BigDecimal price = frozen.path(frozen.has("baseUnitPrice") ? "baseUnitPrice" : "unitPrice").decimalValue();
                if (price.signum() <= 0) {
                    maxPrice = BigDecimal.ZERO;
                    break;
                }
                maxPrice = maxPrice.max(price);
            }
            unit = maxPrice;
        }
        boolean timed = binding.has("plans");
        BigDecimal quantity = BigDecimal.valueOf(job.itemIds().size());
        if (timed) {
            quantity = quantity.multiply(binding.path("duration").decimalValue());
        }
        var quote = pricing.quote(submission.model(), submission.kind().name(), timed ? "second" : "item", unit, quantity);
        var intent = new ChargeLedgerService.Intent(submission.projectId(), runId, epoch, job.id(), target,
                submission.kind().name(), quote.upperBound(), submission.userId(), quote, shots);
        if (begin) {
            charges.reserveAndBegin(intent, binding.path("prepaidRun").textValue(), covered);
        } else {
            charges.reserve(intent, null);
        }
        if (runId != null && binding.has("plans")) {
            epochs.verifyRoutes(epochs.lock(submission.projectId(), runId, epoch), binding.get("plans"));
        }
    }

    private SupervisionException ambiguous() {
        return new SupervisionException(409, "TARGET_CONFIRMATION_REQUIRED", "请明确指定项目和目标镜头", Map.of());
    }

    private SupervisionException stale() {
        return new SupervisionException(409, "ROUTING_PLAN_STALE", "请重新确认目标版本并编制路由计划", Map.of());
    }

    private SupervisionException exhausted() {
        return new SupervisionException(409, "EXHAUSTED_ESCALATED", "没有可用的授权候补模型，请重新规划", Map.of());
    }
}

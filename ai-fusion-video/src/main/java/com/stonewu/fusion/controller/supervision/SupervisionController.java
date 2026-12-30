package com.stonewu.fusion.controller.supervision;

import com.stonewu.fusion.service.supervision.RecheckEvidence;
import com.stonewu.fusion.entity.supervision.DeliverySnapshot;
import com.stonewu.fusion.entity.supervision.MultimodalRecheckHistory;

import org.springframework.beans.factory.annotation.Autowired;

import com.stonewu.fusion.service.supervision.DeliverySnapshotService;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.DirectorDeskService;
import com.stonewu.fusion.service.supervision.DirectorWorkspace;
import com.stonewu.fusion.service.supervision.OverridePreviewService;
import com.stonewu.fusion.service.supervision.FleetAuthority;
import com.stonewu.fusion.service.supervision.OrcaApprovalBridge;
import com.stonewu.fusion.service.supervision.RepresentativeTrialService;
import com.stonewu.fusion.service.supervision.CritiqueRulePromotionService;
import com.stonewu.fusion.service.supervision.ReshootPlanService;
import com.stonewu.fusion.service.supervision.GroupedSignOffService;
import com.stonewu.fusion.entity.supervision.director.CritiqueRule;
import com.stonewu.fusion.service.supervision.CritiqueObservations;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import com.stonewu.fusion.service.generation.GenerationKind;
import com.stonewu.fusion.service.supervision.LayeredModelDefaultPolicyService;
import com.stonewu.fusion.service.supervision.FormalAdmissionService;
import com.stonewu.fusion.common.CommonResult;
import com.stonewu.fusion.entity.supervision.AestheticMemoryEntity;
import com.stonewu.fusion.entity.supervision.TargetLineageEntity;
import com.stonewu.fusion.service.canvas.CanvasAccessPolicy;
import com.stonewu.fusion.service.canvas.CanvasActorResolver;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.supervision.AestheticMemoryService;
import com.stonewu.fusion.service.supervision.BudgetObservabilityService;
import com.stonewu.fusion.service.supervision.DecisionInboxService;
import com.stonewu.fusion.service.supervision.season.DecisionCommands;
import com.stonewu.fusion.service.supervision.DefectTag;
import com.stonewu.fusion.service.supervision.DeterministicGateService;
import com.stonewu.fusion.service.supervision.ImpactLineageService;
import com.stonewu.fusion.service.supervision.MediaPrecheckService;
import com.stonewu.fusion.service.supervision.PartialSignOffService;
import com.stonewu.fusion.service.supervision.SupervisionApproval;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetGovernanceState;
import com.stonewu.fusion.service.supervision.SupervisionRequestContext;
import com.stonewu.fusion.service.supervision.TargetLeaseService;
import com.stonewu.fusion.service.supervision.runtime.LeaseGrantReceipt;
import com.stonewu.fusion.service.supervision.runtime.LeasePublicSummary;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * 面向 Agent 创作与人类监督决策的 5 项核心能力统一 REST 接口
 */
@Tag(name = "监督决策与创作治理")
@RestController
@RequestMapping("/api/supervision/projects/{projectId}")
@RequiredArgsConstructor
public class SupervisionController {
    @Autowired
    private DeliverySnapshotService delivery;

    @Autowired
    private RecheckEvidence rechecks;


    private final SupervisionExceptionHandler errors;

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<CommonResult<Map<String, Object>>> invalidRequest() {
        return errors.handleSupervisionException(SupervisionException.invalid("请检查请求中的编号、列表和字段格式"));
    }

    private final DirectorWorkspace workspace;
    private final OverridePreviewService previews;

    @PostMapping("/overrides/preview")
    public CommonResult<OverridePreviewService.Preview> preview(@PathVariable long projectId,
            @RequestBody OverridePreviewService.Target target) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(previews.preview(projectId, target));
    }

    @PostMapping("/overrides/confirm")
    public CommonResult<DecisionInboxService.DecisionView> confirm(@PathVariable long projectId,
            @RequestBody OverridePreviewService.Confirmation input) {
        return CommonResult.success(previews.confirm(projectId, input, manager(projectId).userId()));
    }

    public record ScopeConfirmation(ReshootPlanService.Source source, String scopeDigest) {
    }

    @PostMapping("/lineage/confirm-scope")
    public CommonResult<ReshootPlanService.Impact> confirmScope(@PathVariable long projectId,
            @RequestBody ScopeConfirmation input) {
        manager(projectId);
        return CommonResult.success(plans.commitScope(projectId, input.source(), input.scopeDigest()));
    }

    private final FleetAuthority authority;
    private final DirectorDeskService desk;
    private final OrcaApprovalBridge bridge;
    private final RepresentativeTrialService trials;
    private final CritiqueRulePromotionService rules;
    private final GroupedSignOffService groups;
    private final ReshootPlanService plans;
    private final CanvasActorResolver actors;
    private final CanvasAccessPolicy access;
    private final TargetGovernanceService governanceService;
    private final TargetLeaseService leaseService;
    private final DeterministicGateService gateService;
    private final FormalAdmissionService admission;
    private final LayeredModelDefaultPolicyService modelPolicies;

    public record ModelPolicyRequest(LayeredModelDefaultPolicyService.Layer layer, String subject,
                                     GenerationKind modality, Long modelId) {
    }

    @Operation(summary = "查看项目模型许可与默认策略")
    @GetMapping("/model-policies")
    public CommonResult<List<LayeredModelDefaultPolicyService.Entry>> modelPolicies(@PathVariable Long projectId) {
        return CommonResult.success(modelPolicies.list(projectId));
    }

    @Operation(summary = "配置项目模型许可或默认策略")
    @PutMapping("/model-policies")
    public CommonResult<Boolean> putModelPolicy(@PathVariable Long projectId, @RequestBody ModelPolicyRequest request) {
        if (request.modelId() == null) {
            throw SupervisionException.invalid("请选择模型");
        }
        modelPolicies.put(projectId, request.layer(), request.subject(), request.modality(), request.modelId());
        return CommonResult.success(true);
    }
    private final MediaPrecheckService precheckService;
    private final DecisionInboxService decisionService;
    private final ImpactLineageService lineageService;
    private final PartialSignOffService signOffService;
    private final AestheticMemoryService aestheticMemoryService;
    private final BudgetObservabilityService budgetService;

    // ==================== 能力一：状态机、锁稿基线与并发租约 ====================

    public record StateTransitionReq(
            String targetKind,
            Long targetId,
            Integer expectedVersion,
            String targetState,
            String reason,
            String overrideToken) {
    }

    public record LeaseAcquireReq(
            List<TargetLeaseService.LeaseTarget> targets,
            String holderId,
            String dispatchId,
            Integer ttlSeconds,
            String purpose) {
    }

    public record LeaseRenewReq(String leaseToken, String holderId, Integer ttlSeconds) {
    }

    public record LeaseReleaseReq(Long leaseId, String leaseToken, String holderId, Boolean force) {
    }

    @Operation(summary = "查询项目目标治理状态列表")
    @GetMapping("/governance/targets")
    public CommonResult<List<TargetGovernanceService.GovernanceSnapshot>> listGovernanceTargets(
            @PathVariable Long projectId,
            @RequestParam(required = false) String targetKind,
            @RequestParam(required = false) String state) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(governanceService.listByProject(projectId, targetKind, state));
    }

    @Operation(summary = "查询单个目标治理状态与活跃租约")
    @GetMapping("/governance/target")
    public CommonResult<Map<String, Object>> getGovernanceTarget(
            @PathVariable Long projectId,
            @RequestParam String targetKind,
            @RequestParam Long targetId) {
        access.requireProject(projectId, actors.current());
        var snapshot = governanceService.getSnapshot(projectId, targetKind, targetId);
        var leases = leaseService.listActive(projectId, targetKind, targetId);
        return CommonResult.success(Map.of("governance", snapshot, "activeLeases", leases));
    }

    @Operation(summary = "执行乐观锁状态流转")
    @PostMapping("/governance/transition")
    public CommonResult<TargetGovernanceService.GovernanceSnapshot> transitionTarget(
            @PathVariable Long projectId,
            @RequestBody StateTransitionReq req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        boolean humanAction = access.canManageProject(projectId, actor);
        leaseService.requireWriteAllowed(projectId, req.targetKind(), req.targetId(),
                SupervisionRequestContext.current().holderId());
        return CommonResult.success(governanceService.transitionFromSite(
                projectId,
                req.targetKind(),
                req.targetId(),
                req.expectedVersion(),
                TargetGovernanceState.parse(req.targetState()),
                actor.userId(),
                req.reason(),
                req.overrideToken(),
                humanAction));
    }

    @Operation(summary = "申请目标写入租约")
    @PostMapping("/leases/acquire")
    public CommonResult<List<LeaseGrantReceipt>> acquireLease(
            @PathVariable Long projectId,
            @RequestBody LeaseAcquireReq req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(leaseService.acquire(
                projectId, req.targets(), req.holderId(), req.dispatchId(), req.ttlSeconds(), req.purpose()));
    }

    @Operation(summary = "续期目标写入租约")
    @PostMapping("/leases/renew")
    public CommonResult<LeaseGrantReceipt> renewLease(
            @PathVariable Long projectId,
            @RequestBody LeaseRenewReq req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(leaseService.renew(
                projectId, req.leaseToken(), req.holderId(), req.ttlSeconds()));
    }

    @Operation(summary = "释放目标写入租约")
    @PostMapping("/leases/release")
    public CommonResult<LeasePublicSummary> releaseLease(
            @PathVariable Long projectId,
            @RequestBody LeaseReleaseReq req) {
        return CommonResult.success(Boolean.TRUE.equals(req.force())
                ? leaseService.forceRelease(projectId, req.leaseId())
                : leaseService.release(projectId, req.leaseToken(), req.holderId()));
    }

    @Operation(summary = "查询项目活跃写入租约")
    @GetMapping("/leases")
    public CommonResult<List<LeasePublicSummary>> listLeases(
            @PathVariable Long projectId,
            @RequestParam(required = false) String targetKind,
            @RequestParam(required = false) Long targetId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(leaseService.listActive(projectId, targetKind, targetId));
    }

    // ==================== 能力二：确定性 Gate 与媒体多模态预检 ====================

    public record GateEvaluateReq(Long episodeId, Boolean requireMediaReady) {
    }

    public record PrecheckRunReq(
            String targetKind,
            Long targetId,
            String mediaResourceId,
            String mediaUrl,
            Double expectedDurationSec,
            String expectedDialogue,
            String recognizedSubtitleText,
            Boolean expectAudio) {
    }

    @Operation(summary = "复核镜头正式开拍条件")
    @GetMapping("/gates/shots/{shotId}/admission")
    public CommonResult<FormalAdmissionService.Readiness> admission(@PathVariable Long projectId,
                                                                      @PathVariable Long shotId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(admission.check(projectId, shotId));
    }

    @Operation(summary = "运行确定性结构 Gate 核验")
    @PostMapping("/gates/evaluate")
    public CommonResult<DeterministicGateService.GateReport> evaluateGates(
            @PathVariable Long projectId,
            @RequestBody(required = false) GateEvaluateReq req) {
        access.requireProject(projectId, actors.current());
        Long episodeId = req == null ? null : req.episodeId();
        boolean requireMedia = req != null && Boolean.TRUE.equals(req.requireMediaReady());
        return CommonResult.success(gateService.evaluate(projectId, episodeId, requireMedia));
    }

    @Operation(summary = "执行成片入审前多模态技术预检")
    @PostMapping("/prechecks/run")
    public CommonResult<MediaPrecheckService.PrecheckReport> runPrecheck(
            @PathVariable Long projectId,
            @RequestBody PrecheckRunReq req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        MediaPrecheckService.PrecheckRequest precheckReq = new MediaPrecheckService.PrecheckRequest(
                projectId,
                req.targetKind(),
                req.targetId(),
                req.mediaResourceId(),
                req.mediaUrl(),
                req.expectedDurationSec(),
                req.expectedDialogue(),
                req.recognizedSubtitleText(),
                Boolean.TRUE.equals(req.expectAudio()),
                actor.userId());
        return CommonResult.success(precheckService.runPrecheck(precheckReq, actor));
    }

    @Operation(summary = "查询项目媒体预检历史记录")
    @GetMapping("/prechecks")
    public CommonResult<List<MediaPrecheckService.PrecheckReport>> listPrechecks(
            @PathVariable Long projectId,
            @RequestParam(required = false) String targetKind,
            @RequestParam(required = false) Long targetId,
            @RequestParam(defaultValue = "30") int limit) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(precheckService.listByProject(projectId, targetKind, targetId, limit));
    }

    // ==================== 能力三：面向人类的里程碑与例外决策台 ====================

    @Operation(summary = "查询决策台事项列表")
    @GetMapping("/decisions")
    public CommonResult<List<DecisionInboxService.DecisionView>> listDecisions(
            @PathVariable Long projectId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String decisionType) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(decisionService.list(projectId, status, decisionType));
    }

    @Operation(summary = "查询单个决策事项详情")
    @GetMapping("/decisions/{decisionId}")
    public CommonResult<DecisionInboxService.DecisionView> getDecision(
            @PathVariable Long projectId,
            @PathVariable Long decisionId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(decisionService.get(projectId, decisionId));
    }

    @Operation(summary = "提交里程碑锁稿或异常升级决策事项")
    @PostMapping("/decisions")
    public CommonResult<DecisionInboxService.DecisionView> submitDecision(
            @PathVariable Long projectId,
            @RequestBody DecisionInboxService.SubmitDecisionRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(decisionService.submit(projectId, req, actor.userId()));
    }

    @Autowired
    private DecisionCommands decisionCommands;

    @PostMapping("/decisions/batch")
    public CommonResult<List<Map<String, Object>>> decideBatch(@PathVariable Long projectId,
                                                               @RequestBody DecisionCommands.Batch request) {
        SupervisionApproval.requireManager(access.canManageProject(projectId, actors.current()));
        return CommonResult.success(decisionCommands.submit(projectId, request));
    }

    @Operation(summary = "人类执行决策裁决动作")
    @PostMapping("/decisions/{decisionId}/decide")
    public CommonResult<DecisionInboxService.DecisionView> decide(
            @PathVariable Long projectId,
            @PathVariable Long decisionId,
            @RequestBody DecisionInboxService.DecideRequest req) {
        CanvasActor actor = actors.current();
        SupervisionApproval.requireManager(access.canManageProject(projectId, actor));
        return CommonResult.success(decisionService.decide(projectId, decisionId, req, actor.userId()));
    }

    // ==================== 能力四：镜头级局部签收、Diff 与血缘级联标脏 ====================

    public record LineageEdgeReq(
            String upstreamKind,
            Long upstreamId,
            String downstreamKind,
            Long downstreamId,
            String relationType) {
    }

    public record LineagePropagateReq(String sourceKind, Long sourceId, String reason) {
    }

    @Operation(summary = "查询标准结构化缺陷标签目录")
    @GetMapping("/signoff/defect-tags")
    public CommonResult<List<Map<String, String>>> listDefectTags(@PathVariable Long projectId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(Arrays.stream(DefectTag.values())
                .map(tag -> Map.of("code", tag.name(), "label", tag.getLabel(), "guidance", tag.getGuidance()))
                .toList());
    }

    @Operation(summary = "执行批量局部签收（一键放行合格项 + 结构化缺陷标签打回问题项）")
    @PostMapping("/signoff/batch")
    public CommonResult<PartialSignOffService.BatchSignOffResult> batchSignOff(
            @PathVariable Long projectId,
            @RequestBody PartialSignOffService.BatchSignOffRequest req) {
        CanvasActor actor = actors.current();
        SupervisionApproval.requireManager(access.canManageProject(projectId, actor));
        return CommonResult.success(signOffService.batchSignOff(projectId, req, actor.userId()));
    }

    @Operation(summary = "查询目标多候选/修订版 Diff 对照")
    @GetMapping("/signoff/diff")
    public CommonResult<PartialSignOffService.TargetDiffView> getTargetDiff(
            @PathVariable Long projectId,
            @RequestParam String targetKind,
            @RequestParam Long targetId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(signOffService.getTargetDiff(projectId, targetKind, targetId));
    }

    @Operation(summary = "从项目当前业务数据同步全链路血缘图")
    @PostMapping("/lineage/sync")
    public CommonResult<List<TargetLineageEntity>> syncLineage(@PathVariable Long projectId) {
        access.requireProjectEditor(projectId, actors.current());
        return CommonResult.success(lineageService.syncFromProject(projectId));
    }

    @Operation(summary = "新增显式血缘依赖边")
    @PostMapping("/lineage/edges")
    public CommonResult<TargetLineageEntity> addLineageEdge(
            @PathVariable Long projectId,
            @RequestBody LineageEdgeReq req) {
        access.requireProjectEditor(projectId, actors.current());
        return CommonResult.success(lineageService.addEdge(
                projectId, req.upstreamKind(), req.upstreamId(),
                req.downstreamKind(), req.downstreamId(), req.relationType()));
    }

    @Operation(summary = "查询项目血缘依赖边")
    @GetMapping("/lineage/edges")
    public CommonResult<List<TargetLineageEntity>> listLineageEdges(@PathVariable Long projectId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(lineageService.listEdges(projectId));
    }

    @Operation(summary = "触发上游变更级联标脏传播")
    @PostMapping("/lineage/propagate")
    public CommonResult<ImpactLineageService.ImpactReport> propagateDirty(
            @PathVariable Long projectId,
            @RequestBody LineagePropagateReq req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(lineageService.propagateDirty(
                projectId, req.sourceKind(), req.sourceId(), req.reason(), actor.userId(),
                access.canManageProject(projectId, actor)));
    }

    @Operation(summary = "获取最小重跑清单（REJECTED + DIRTY + PRECHECK_FAILED）")
    @GetMapping("/lineage/rerun-manifest")
    public CommonResult<ImpactLineageService.MinimalRerunManifest> getRerunManifest(@PathVariable Long projectId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(lineageService.getMinimalRerunManifest(projectId));
    }

    // ==================== 能力五：审美回流记忆与工序/算力可观测 ====================

    public record AestheticRuleCreateReq(
            String ruleType,
            String title,
            String content,
            String defectTag,
            String targetKind,
            Long targetId,
            String mediaUrl) {
    }

    public record AestheticRuleUpdateReq(String title, String content, Boolean active) {
    }

    public record BudgetUpdateReq(
            Integer maxComputeUnits,
            Integer warningThresholdPct,
            Integer imageUnitCost,
            Integer videoUnitCost,
            Boolean hardStopEnabled,
            Integer audioQuoteUpperBound) {
    }

    @Operation(summary = "获取项目级审美与连续性约束上下文")
    @GetMapping("/aesthetic-memory/context")
    public CommonResult<AestheticMemoryService.AestheticContext> getAestheticContext(@PathVariable Long projectId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(aestheticMemoryService.getProjectContext(projectId));
    }

    @Operation(summary = "查询审美记忆规则列表")
    @GetMapping("/aesthetic-memory")
    public CommonResult<List<AestheticMemoryEntity>> listAestheticMemory(
            @PathVariable Long projectId,
            @RequestParam(required = false) String ruleType,
            @RequestParam(required = false) Boolean activeOnly) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(aestheticMemoryService.listAll(projectId, ruleType, activeOnly));
    }

    @Operation(summary = "手动新增审美或连续性约束规则")
    @PostMapping("/aesthetic-memory")
    public CommonResult<AestheticMemoryEntity> createAestheticRule(
            @PathVariable Long projectId,
            @RequestBody AestheticRuleCreateReq req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(aestheticMemoryService.createManualRule(
                projectId, req.ruleType(), req.title(), req.content(),
                req.defectTag(), req.targetKind(), req.targetId(), req.mediaUrl(), actor.userId()));
    }

    @Operation(summary = "更新审美约束规则")
    @PutMapping("/aesthetic-memory/{ruleId}")
    public CommonResult<AestheticMemoryEntity> updateAestheticRule(
            @PathVariable Long projectId,
            @PathVariable Long ruleId,
            @RequestBody AestheticRuleUpdateReq req) {
        access.requireProjectEditor(projectId, actors.current());
        return CommonResult.success(aestheticMemoryService.updateRule(
                projectId, ruleId, req.title(), req.content(), req.active()));
    }

    @Operation(summary = "删除审美约束规则")
    @DeleteMapping("/aesthetic-memory/{ruleId}")
    public CommonResult<Boolean> deleteAestheticRule(
            @PathVariable Long projectId,
            @PathVariable Long ruleId) {
        access.requireProjectEditor(projectId, actors.current());
        aestheticMemoryService.deleteRule(projectId, ruleId);
        return CommonResult.success(true);
    }

    @Operation(summary = "查询项目工序漏斗与算力可观测大盘")
    @GetMapping("/observability/funnel")
    public CommonResult<BudgetObservabilityService.PipelineFunnel> getPipelineFunnel(@PathVariable Long projectId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(budgetService.getPipelineFunnel(projectId));
    }

    @Operation(summary = "查询项目算力预算状态与消耗账本")
    @GetMapping("/budget")
    public CommonResult<BudgetObservabilityService.BudgetStatus> getBudget(@PathVariable Long projectId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(budgetService.getBudgetStatus(projectId));
    }

    @Operation(summary = "更新项目算力预算护栏配置")
    @PutMapping("/budget")
    public CommonResult<BudgetObservabilityService.BudgetStatus> updateBudget(
            @PathVariable Long projectId,
            @RequestBody BudgetUpdateReq req) {
        SupervisionApproval.requireManager(access.canManageProject(projectId, actors.current()));
        return CommonResult.success(budgetService.updateBudgetConfig(
                projectId,
                req.maxComputeUnits(),
                req.warningThresholdPct(),
                req.imageUnitCost(),
                req.videoUnitCost(),
                req.hardStopEnabled(), req.audioQuoteUpperBound()));
    }

    private CanvasActor manager(long project) {
        var actor = actors.current();
        SupervisionApproval.requireManager(access.canManageProject(project, actor));
        return actor;
    }

    @GetMapping("/director/bootstrap")
    public CommonResult<DirectorWorkspace.Bootstrap> bootstrap(@PathVariable long projectId,
            @RequestParam(required = false) Long episodeId, @RequestParam(required = false) Long runId,
            @RequestParam(required = false) String group, @RequestParam(required = false) Long targetId,
            @RequestParam(required = false) String targetKind, @RequestParam(defaultValue = "false") boolean auto) {
        var actor = actors.current();
        access.requireProject(projectId, actor);
        return CommonResult.success(workspace.load(projectId, episodeId, runId, group, targetId, targetKind, auto, actor));
    }

    @GetMapping("/self-heal/candidates/{targetKey}/history")
    public CommonResult<List<DirectorWorkspace.Round>> history(@PathVariable long projectId, @PathVariable String targetKey) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(workspace.history(projectId, targetKey));
    }

    @GetMapping("/director/progress")
    public CommonResult<DirectorDeskService.Progress> progress(@PathVariable long projectId,
            @RequestParam(required = false) Long runId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(desk.progress(projectId, runId));
    }

    @GetMapping("/director/decisions")
    public CommonResult<List<DirectorDeskService.Card>> cards(@PathVariable long projectId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(desk.decisions(projectId));
    }

    @GetMapping("/director/review")
    public CommonResult<DirectorDeskService.Review> review(@PathVariable long projectId, @RequestParam long episodeId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(desk.review(projectId, episodeId));
    }

    @GetMapping("/delivery/{episodeId}/snapshots/{snapshotId}")
    public CommonResult<DeliverySnapshot> inspectDelivery(@PathVariable long projectId,
            @PathVariable long episodeId, @PathVariable long snapshotId) {
        manager(projectId);
        return CommonResult.success(delivery.inspect(projectId, episodeId, snapshotId));
    }

    @GetMapping("/shots/{shotId}/rechecks")
    public CommonResult<List<MultimodalRecheckHistory>> rechecks(@PathVariable long projectId, @PathVariable long shotId,
            @RequestParam(defaultValue = "0") long cursor, @RequestParam(defaultValue = "30") int limit) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(rechecks.list(projectId, shotId, cursor, limit));
    }

    @PostMapping("/delivery/{episodeId}/freeze")
    public CommonResult<DecisionInboxService.DecisionView> requestFreeze(@PathVariable long projectId,
            @PathVariable long episodeId, @RequestParam(required = false) Long runId) {
        var actor = manager(projectId);
        return CommonResult.success(decisionService.requestFreeze(projectId, episodeId, runId, actor.userId()));
    }

    public record SiteSignature(long deliverySnapshotId, String snapshotDigest, String role, String roleCode,
                                String signerRole, Long actorId, Long userId) {
        DeliverySnapshotService.Ticket ticket() {
            SupervisionApproval.requireManager(role == null && roleCode == null && signerRole == null
                    && actorId == null && userId == null);
            return new DeliverySnapshotService.Ticket(deliverySnapshotId, snapshotDigest);
        }
    }

    @PostMapping("/delivery/{episodeId}/sign")
    public CommonResult<DeliverySnapshotService.Ticket> signDelivery(@PathVariable long projectId,
            @PathVariable long episodeId, @RequestBody SiteSignature ticket) {
        return CommonResult.success(groups.signDelivery(projectId, episodeId, ticket.ticket(), manager(projectId).userId()));
    }

    @GetMapping("/signoff/groups")
    public CommonResult<List<GroupedSignOffService.Group>> previewGroups(@PathVariable long projectId,
            @RequestParam long episodeId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(groups.preview(projectId, episodeId));
    }

    @PostMapping("/signoff/groups")
    public CommonResult<List<GroupedSignOffService.Result>> signGroups(@PathVariable long projectId,
            @RequestBody GroupedSignOffService.Request request) {
        return CommonResult.success(groups.submit(projectId, request, manager(projectId).userId()));
    }

    @PostMapping("/lineage/impact")
    public CommonResult<ReshootPlanService.Impact> impact(@PathVariable long projectId,
            @RequestBody ReshootPlanService.Source source) {
        var actor = actors.current();
        access.requireProject(projectId, actor);
        return CommonResult.success(access.canEditProject(projectId, actor)
                ? plans.preview(projectId, source) : plans.evaluate(projectId, source));
    }

    public record ReshootPolicy(int maxDirectBulkReshootShots) {
    }

    @PutMapping("/lineage/reshoot-policy")
    public CommonResult<Boolean> configureReshoots(@PathVariable long projectId, @RequestBody ReshootPolicy policy) {
        manager(projectId);
        plans.configure(projectId, policy.maxDirectBulkReshootShots());
        return CommonResult.success(true);
    }

    @PostMapping("/tournaments/representative")
    public CommonResult<RepresentativeTrialService.Comparison> trial(@PathVariable long projectId,
            @RequestBody RepresentativeTrialService.Request request) {
        var actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(trials.create(projectId, request, actor));
    }

    @GetMapping("/tournaments/{sessionId}/compare")
    public CommonResult<RepresentativeTrialService.Comparison> compare(@PathVariable long projectId,
            @PathVariable long sessionId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(trials.compare(projectId, sessionId));
    }

    @PostMapping("/lineage/approve-representative")
    public CommonResult<ReshootPlanService.Impact> approve(@PathVariable long projectId,
            @RequestBody ReshootPlanService.Approval request) {
        return CommonResult.success(plans.approve(projectId, request, manager(projectId).userId()));
    }

    @PostMapping("/critique-rules")
    public CommonResult<CritiqueRulePromotionService.View> draft(@PathVariable long projectId,
            @RequestBody CritiqueRulePromotionService.Draft input) {
        var actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(rules.draft(projectId, input, actor.userId()));
    }

    @Autowired
    private CritiqueObservations observations;

    @GetMapping("/critique-rules/{ruleId}/compliance")
    public CommonResult<CritiqueObservations.Stats> compliance(@PathVariable long projectId, @PathVariable long ruleId,
            @RequestParam(required = false) Long episodeId, @RequestParam(required = false) Long characterId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(observations.stats(projectId, ruleId, episodeId, characterId));
    }

    @GetMapping("/critique-rules")
    public CommonResult<List<CritiqueRule>> rules(@PathVariable long projectId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(rules.list(projectId, null));
    }

    @GetMapping("/critique-rules/{ruleId}")
    public CommonResult<CritiqueRulePromotionService.View> replay(@PathVariable long projectId,
            @PathVariable long ruleId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(rules.get(projectId, ruleId));
    }

    @PostMapping("/critique-rules/promote-redline")
    public CommonResult<CritiqueRulePromotionService.View> promoteRedline(@PathVariable long projectId,
            @RequestBody CritiqueRulePromotionService.Promotion input) {
        return CommonResult.success(rules.promote(projectId, input, manager(projectId).userId()));
    }

    @PostMapping("/critique-rules/{ruleId}/activate")
    public CommonResult<CritiqueRulePromotionService.View> activate(@PathVariable long projectId,
            @PathVariable long ruleId, @RequestBody CritiqueRulePromotionService.Confirmation input) {
        return CommonResult.success(rules.change(projectId, ruleId, input, true));
    }

    @PostMapping("/critique-rules/{ruleId}/revoke")
    public CommonResult<CritiqueRulePromotionService.View> revoke(@PathVariable long projectId,
            @PathVariable long ruleId, @RequestBody CritiqueRulePromotionService.Confirmation input) {
        return CommonResult.success(rules.change(projectId, ruleId, input, false));
    }

    @GetMapping("/external-approvals/channel")
    public CommonResult<OrcaApprovalBridge.Configuration> configuration(@PathVariable long projectId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(bridge.configuration(projectId));
    }

    @GetMapping("/external-approvals/bindings")
    public CommonResult<List<OrcaApprovalBridge.Binding>> bindings(@PathVariable long projectId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(bridge.configuration(projectId).bindings());
    }

    @PostMapping("/external-approvals/channel/test")
    public CommonResult<Boolean> probe(@PathVariable long projectId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(bridge.probe(projectId));
    }

    @PostMapping("/external-approvals/channel/clear")
    public CommonResult<Boolean> clear(@PathVariable long projectId) {
        access.requireProject(projectId, actors.current());
        bridge.clear(projectId);
        return CommonResult.success(true);
    }

    @PutMapping("/external-approvals/channel")
    public CommonResult<Boolean> channel(@PathVariable long projectId, @RequestBody OrcaApprovalBridge.Channel input) {
        access.requireProject(projectId, actors.current());
        bridge.configure(projectId, input);
        return CommonResult.success(true);
    }

    @PutMapping("/external-approvals/bindings")
    public CommonResult<Boolean> binding(@PathVariable long projectId, @RequestBody OrcaApprovalBridge.Binding input) {
        access.requireProject(projectId, actors.current());
        bridge.bind(projectId, input, authority.requireAdmin());
        return CommonResult.success(true);
    }

    @PostMapping("/external-approvals/callback")
    public CommonResult<OrcaApprovalBridge.Receipt> callback(@PathVariable long projectId,
            @RequestHeader(value = "X-Fusion-Signature", required = false) String signature, @RequestBody String raw) {
        return CommonResult.success(bridge.callback(projectId, signature, raw));
    }
}

package com.stonewu.fusion.controller.supervision.phase3b;

import java.util.Map;
import com.stonewu.fusion.service.supervision.runtime.ExecutionPrincipal;
import com.stonewu.fusion.common.CommonResult;
import com.stonewu.fusion.service.canvas.CanvasAccessPolicy;
import com.stonewu.fusion.service.canvas.CanvasActorResolver;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.supervision.SupervisionApproval;
import com.stonewu.fusion.service.supervision.phase3b.AutonomyPolicyAndScreeningService;
import com.stonewu.fusion.service.supervision.phase3b.ModelTierCapabilityRouterService;
import com.stonewu.fusion.service.supervision.phase3b.SeasonBatchDagAndCircuitBreakerService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Phase 3B 独立 REST 控制器：
 * - 3B-1：镜头 S/A/B 算力分级、异构多模型方言路由与 B 级 2.5D 微动渲染；
 * - 3B-2：策略驱动分级自动驾驶、VLM 审美校准纠偏与总导演沉浸看片室；
 * - 3B-3：整季多集并行 DAG、零算力试算沙盒与跨集血缘实时熔断器。
 */
@Tag(name = "监督决策 Phase 3B（算力路由/自动驾驶看片室/整季并行DAG与熔断）")
@RestController
@RequestMapping("/api/projects/{projectId}/supervision/phase3b")
@RequiredArgsConstructor
public class Phase3bSupervisionController {
    private final CanvasActorResolver actors;
    private final CanvasAccessPolicy access;
    private final ModelTierCapabilityRouterService routerService;
    private final AutonomyPolicyAndScreeningService autonomyService;
    private final SeasonBatchDagAndCircuitBreakerService seasonDagService;

    // ==================== 3B-1: 模型能力画像与 S/A/B 算力分级路由 ====================

    @Operation(summary = "查询项目生效的异构模型能力画像（含平台内置默认画像）")
    @GetMapping("/router/profiles")
    public CommonResult<List<ModelTierCapabilityRouterService.ModelProfileView>> listModelProfiles(
            @PathVariable Long projectId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(routerService.listProfiles(projectId));
    }

    @Operation(summary = "新增或覆盖项目级异构模型能力画像")
    @PostMapping("/router/profiles")
    public CommonResult<ModelTierCapabilityRouterService.ModelProfileView> upsertModelProfile(
            @PathVariable Long projectId,
            @RequestBody ModelTierCapabilityRouterService.ModelProfileUpsertRequest req) {
        access.requireProjectEditor(projectId, actors.current());
        return CommonResult.success(routerService.upsertProfile(projectId, req));
    }

    @Operation(summary = "查询 S/A/B 算力分级与路由汇总（含算力节省估算）")
    @GetMapping("/router/summary")
    public CommonResult<ModelTierCapabilityRouterService.RoutingSummaryView> getRoutingSummary(
            @PathVariable Long projectId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(routerService.getRoutingSummary(projectId));
    }

    @Operation(summary = "查询项目镜头分级路由计划列表")
    @GetMapping("/router/plans")
    public CommonResult<List<ModelTierCapabilityRouterService.RoutingPlanView>> listRoutingPlans(
            @PathVariable Long projectId,
            @RequestParam(required = false) Long episodeId,
            @RequestParam(required = false) String shotTier) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(routerService.listRoutingPlans(projectId, episodeId, shotTier));
    }

    @Operation(summary = "对镜头执行 S/A/B 算力分级、多模型路由与方言提示词编译")
    @PostMapping("/router/classify-and-route")
    public CommonResult<ModelTierCapabilityRouterService.RoutingPlanView> classifyAndRoute(
            @PathVariable Long projectId,
            @RequestBody ModelTierCapabilityRouterService.ClassifyAndRouteRequest req) {
        access.requireProjectEditor(projectId, actors.current());
        return CommonResult.success(routerService.classifyAndRouteShot(projectId, req));
    }

    @Operation(summary = "回填路由执行结果，平滑更新胜率并自动执行故障降级重编译")
    @PostMapping("/router/report-outcome")
    public CommonResult<ModelTierCapabilityRouterService.OutcomeReportResult> reportRouteOutcome(
            @PathVariable Long projectId,
            @RequestBody ModelTierCapabilityRouterService.ReportOutcomeRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(routerService.reportRouteOutcomeAndFallback(projectId, req, actor.userId()));
    }

    @Operation(summary = "对 B 级镜头调用真实 FFmpeg 执行 2.5D 静帧微动渲染（事务外）")
    @PostMapping("/router/render-25d")
    public CommonResult<ModelTierCapabilityRouterService.Render25dResult> renderBTier25d(
            @PathVariable Long projectId,
            @RequestBody ModelTierCapabilityRouterService.Render25dRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        boolean humanAction = access.canManageProject(projectId, actor);
        return CommonResult.success(routerService.renderBTier25dMotion(projectId, req, actor, humanAction));
    }

    // ==================== 3B-2: 分级自动驾驶、VLM 审美校准与沉浸看片室 ====================

    @Operation(summary = "查询项目分级自动驾驶治理策略")
    @GetMapping("/autonomy/policy")
    public CommonResult<AutonomyPolicyAndScreeningService.PolicyView> getAutonomyPolicy(
            @PathVariable Long projectId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(autonomyService.getPolicy(projectId));
    }

    @Operation(summary = "更新项目分级自动驾驶治理策略")
    @PutMapping("/autonomy/policy")
    public CommonResult<AutonomyPolicyAndScreeningService.PolicyView> upsertAutonomyPolicy(
            @PathVariable Long projectId,
            @RequestBody AutonomyPolicyAndScreeningService.UpsertPolicyRequest req) {
        SupervisionApproval.requireManager(access.canManageProject(projectId, actors.current()));
        return CommonResult.success(autonomyService.upsertPolicy(projectId, req));
    }

    @Operation(summary = "执行目标级自动驾驶放行/挂起裁决")
    @PostMapping("/autonomy/evaluate")
    public CommonResult<AutonomyPolicyAndScreeningService.AutonomyDecisionView> evaluateAutonomyGate(
            @PathVariable Long projectId,
            @RequestBody AutonomyPolicyAndScreeningService.EvaluateAutonomyRequest req) {
        CanvasActor actor = actors.current();
        if (req.rawVlmScore() != null) {
            SupervisionApproval.requireManager(access.canManageProject(projectId, actor));
        } else {
            access.requireProjectEditor(projectId, actor);
        }
        return CommonResult.success(autonomyService.evaluateAutonomyGate(projectId, req, actor.userId()));
    }

    @Operation(summary = "查询分级自动驾驶裁决审计流")
    @GetMapping("/autonomy/audits")
    public CommonResult<List<AutonomyPolicyAndScreeningService.AutonomyDecisionView>> listAutonomyAudits(
            @PathVariable Long projectId,
            @RequestParam(required = false) Long episodeId,
            @RequestParam(defaultValue = "40") int limit) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(autonomyService.listDecisionAudits(projectId, episodeId, limit));
    }

    @Operation(summary = "记录人类推翻 VLM 的正负审美校准样本并同步审美记忆库")
    @PostMapping("/taste/calibrations")
    public CommonResult<AutonomyPolicyAndScreeningService.TasteAnchorView> recordTasteCalibration(
            @PathVariable Long projectId,
            @RequestBody AutonomyPolicyAndScreeningService.RecordTasteRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(autonomyService.recordTasteCalibration(projectId, req, actor.userId()));
    }

    public record ToggleAnchorReq(boolean active) {
    }

    @Operation(summary = "启停某条审美校准样本")
    @PutMapping("/taste/calibrations/{anchorId}/toggle")
    public CommonResult<AutonomyPolicyAndScreeningService.TasteAnchorView> toggleTasteCalibration(
            @PathVariable Long projectId,
            @PathVariable Long anchorId,
            @RequestBody ToggleAnchorReq req) {
        access.requireProjectEditor(projectId, actors.current());
        return CommonResult.success(autonomyService.toggleTasteCalibration(projectId, anchorId, req.active()));
    }

    @Operation(summary = "获取项目生效的 VLM 审美校准包（含 Few-Shot 标尺与维度偏移）")
    @GetMapping("/taste/calibration-pack")
    public CommonResult<AutonomyPolicyAndScreeningService.TasteCalibrationPack> getTasteCalibrationPack(
            @PathVariable Long projectId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(autonomyService.getTasteCalibrationPack(projectId));
    }

    @Operation(summary = "查询总导演沉浸看片室聚合工作区")
    @GetMapping("/screening/workspace")
    public CommonResult<AutonomyPolicyAndScreeningService.ScreeningWorkspaceView> getScreeningWorkspace(
            @PathVariable Long projectId,
            @RequestParam(required = false) Long episodeId,
            @RequestParam(required = false) Long manifestId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(autonomyService.getScreeningWorkspace(projectId, episodeId, manifestId));
    }

    @Operation(summary = "提交看片室时间码批注并一键分派返修处方/审美纠偏/批量放行")
    @PostMapping("/screening/actions")
    public CommonResult<AutonomyPolicyAndScreeningService.ScreeningActionResult> submitScreeningAction(
            @PathVariable Long projectId,
            @RequestBody AutonomyPolicyAndScreeningService.SubmitScreeningActionRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        boolean humanAction = access.canManageProject(projectId, actor);
        return CommonResult.success(autonomyService.submitScreeningAction(
                projectId, req, actor.userId(), humanAction));
    }

    // ==================== 3B-3: 整季多集并行 DAG、试算沙盒与跨集血缘熔断 ====================

    @Operation(summary = "执行整季多集开工前零算力试算沙盒")
    @PostMapping("/season/dry-run")
    public CommonResult<SeasonBatchDagAndCircuitBreakerService.DryRunReportView> simulateDryRun(
            @PathVariable Long projectId,
            @RequestBody(required = false) SeasonBatchDagAndCircuitBreakerService.DryRunRequest req) {
        access.requireProjectEditor(projectId, actors.current());
        return CommonResult.success(seasonDagService.simulateDryRun(projectId, req));
    }

    @Operation(summary = "查询整季历史试算沙盒报告")
    @GetMapping("/season/dry-runs")
    public CommonResult<List<SeasonBatchDagAndCircuitBreakerService.DryRunReportView>> listDryRuns(
            @PathVariable Long projectId,
            @RequestParam(defaultValue = "10") int limit) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(seasonDagService.listDryRunReports(projectId, limit));
    }

    @Operation(summary = "查询项目整季并行制片批次列表")
    @GetMapping("/season/batches")
    public CommonResult<List<SeasonBatchDagAndCircuitBreakerService.SeasonBatchView>> listBatches(
            @PathVariable Long projectId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(seasonDagService.listBatches(projectId));
    }

    @Operation(summary = "查询单个整季并行批次与 DAG 节点矩阵")
    @GetMapping("/season/batches/{batchId}")
    public CommonResult<SeasonBatchDagAndCircuitBreakerService.SeasonBatchView> getBatch(
            @PathVariable Long projectId,
            @PathVariable Long batchId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(seasonDagService.getBatch(projectId, batchId));
    }

    @Operation(summary = "创建并启动整季多集并行制片 DAG 批次")
    @PostMapping("/season/batches")
    public CommonResult<SeasonBatchDagAndCircuitBreakerService.SeasonBatchView> createAndStartBatch(
            @PathVariable Long projectId,
            @RequestBody SeasonBatchDagAndCircuitBreakerService.CreateBatchRequest req) {
        access.requireProjectEditor(projectId, actors.current());
        return CommonResult.success(seasonDagService.createAndStartBatch(projectId, req));
    }

    @Operation(summary = "调整整季各集的预算额度")
    @PutMapping("/season/batches/{batchId}/allocations")
    public CommonResult<Map<Integer, Integer>> redistribute(@PathVariable Long projectId, @PathVariable Long batchId,
                                                            @RequestBody Map<Integer, Integer> limits) {
        SupervisionApproval.requireManager(access.canManageProject(projectId, actors.current()));
        return CommonResult.success(seasonDagService.redistribute(projectId, batchId, limits));
    }

    public record ClaimNextReq(String workerId, Long linkedRunId, Long runEpoch) {
    }

    @Operation(summary = "并发安全领活下一个 READY 的 DAG 节点")
    @PostMapping("/season/batches/{batchId}/claim-next")
    public CommonResult<SeasonBatchDagAndCircuitBreakerService.ClaimNodeResult> claimNextReadyNode(
            @PathVariable Long projectId,
            @PathVariable Long batchId,
            @RequestBody ClaimNextReq req) {
        access.requireProjectEditor(projectId, actors.current());
        return CommonResult.success(seasonDagService.claimNextReadyNode(projectId, batchId, req.workerId(),
                principal(), req.linkedRunId(), req.runEpoch()));
    }

    @Operation(summary = "回填 DAG 节点完成状态并自动解锁下游节点")
    @PostMapping("/season/batches/{batchId}/nodes/{nodeId}/complete")
    public CommonResult<SeasonBatchDagAndCircuitBreakerService.SeasonBatchView> completeDagNode(
            @PathVariable Long projectId,
            @PathVariable Long batchId,
            @PathVariable Long nodeId,
            @RequestBody SeasonBatchDagAndCircuitBreakerService.CompleteNodeRequest req) {
        access.requireProjectEditor(projectId, actors.current());
        return CommonResult.success(seasonDagService.completeDagNode(projectId, batchId, nodeId, req, principal()));
    }

    @Operation(summary = "触发跨集血缘实时熔断器冻结受波及其他集数节点")
    @PostMapping("/season/batches/{batchId}/circuit/trip")
    public CommonResult<SeasonBatchDagAndCircuitBreakerService.CircuitEventView> tripCircuitBreaker(
            @PathVariable Long projectId,
            @PathVariable Long batchId,
            @RequestBody SeasonBatchDagAndCircuitBreakerService.TripCircuitRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(seasonDagService.tripCircuitBreaker(projectId, batchId, req, actor.userId(),
                access.canManageProject(projectId, actor)));
    }

    @Operation(summary = "校验脏资产已恢复清洁后解冻跨集熔断节点")
    @PostMapping("/season/batches/{batchId}/circuit/recover")
    public CommonResult<SeasonBatchDagAndCircuitBreakerService.CircuitEventView> recoverCircuitBreaker(
            @PathVariable Long projectId,
            @PathVariable Long batchId,
            @RequestBody SeasonBatchDagAndCircuitBreakerService.RecoverCircuitRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(seasonDagService.recoverCircuitBreaker(projectId, batchId, req, actor.userId()));
    }

    private ExecutionPrincipal principal() {
        var actor = actors.current();
        return new ExecutionPrincipal(actor.userId(), actor.teamId(), null);
    }
}

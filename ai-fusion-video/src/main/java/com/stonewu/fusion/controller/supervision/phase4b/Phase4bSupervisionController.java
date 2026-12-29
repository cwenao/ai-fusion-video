package com.stonewu.fusion.controller.supervision.phase4b;

import com.stonewu.fusion.common.CommonResult;
import com.stonewu.fusion.service.canvas.CanvasAccessPolicy;
import com.stonewu.fusion.service.canvas.CanvasActorResolver;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.supervision.phase4b.AgentWorkbenchAndWorldContinuityService;
import com.stonewu.fusion.service.supervision.phase4b.ExecutiveBriefAndDirectiveService;
import com.stonewu.fusion.service.supervision.phase4b.ReleasePackagerAndRetentionFlywheelService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Phase 4B 独立 REST 控制器：
 * - 能力 4：工序态精简 MCP 工作台、跨集世界状态结算与防漂移/死胡同记忆库；
 * - 能力 5：总导演十秒拍板简报舱与全局导演手令批量编译沙盒；
 * - 能力 6：多端商业投放安全区封装器与观众留存时间码归因飞轮。
 */
@Tag(name = "监督决策 Phase 4B（精简工作台与防漂移/拍板简报与导演手令/安全区投放与留存归因）")
@RestController
@RequestMapping("/api/projects/{projectId}/supervision/phase4b")
@RequiredArgsConstructor
public class Phase4bSupervisionController {
    private final CanvasActorResolver actors;
    private final CanvasAccessPolicy access;
    private final AgentWorkbenchAndWorldContinuityService workbenchService;
    private final ExecutiveBriefAndDirectiveService executiveService;
    private final ReleasePackagerAndRetentionFlywheelService releaseService;

    // ==================== 能力 4：精简工作台 / 世界状态 / 防漂移 / 死胡同记忆 ====================

    @Operation(summary = "检出工序态精简 MCP 工作台并申请目标租约")
    @PostMapping("/workbench/checkout")
    public CommonResult<AgentWorkbenchAndWorldContinuityService.CheckoutReceipt> checkoutWorkbench(
            @PathVariable Long projectId,
            @RequestBody AgentWorkbenchAndWorldContinuityService.CheckoutRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(workbenchService.checkoutWorkbench(projectId, req, actor.userId()));
    }

    @Operation(summary = "提交或中止工序态精简工作台并释放租约")
    @PostMapping("/workbench/commit")
    public CommonResult<AgentWorkbenchAndWorldContinuityService.WorkbenchSessionView> commitWorkbench(
            @PathVariable Long projectId,
            @RequestBody AgentWorkbenchAndWorldContinuityService.CommitRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(workbenchService.commitWorkbenchStage(projectId, req, actor.userId()));
    }

    @Operation(summary = "查询项目工序工作台会话列表")
    @GetMapping("/workbench/sessions")
    public CommonResult<List<AgentWorkbenchAndWorldContinuityService.WorkbenchSessionView>> listWorkbenchSessions(
            @PathVariable Long projectId,
            @RequestParam String holderId,
            @RequestParam(required = false) String status) {
        return CommonResult.success(workbenchService.listWorkbenchSessions(projectId, holderId, status));
    }

    @Operation(summary = "应用单集世界状态变更并计算确定性 EXIT 快照")
    @PostMapping("/world-state/delta")
    public CommonResult<AgentWorkbenchAndWorldContinuityService.WorldStateSnapshotView> applyWorldStateDelta(
            @PathVariable Long projectId,
            @RequestBody AgentWorkbenchAndWorldContinuityService.WorldStateDeltaRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(workbenchService.applyWorldStateDelta(
                projectId, req, actor.userId(), access.canManageProject(projectId, actor)));
    }

    @Operation(summary = "查询跨集世界状态快照")
    @GetMapping("/world-state/snapshots")
    public CommonResult<List<AgentWorkbenchAndWorldContinuityService.WorldStateSnapshotView>> listWorldStateSnapshots(
            @PathVariable Long projectId,
            @RequestParam(required = false) Integer episodeNo) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(workbenchService.listWorldStateSnapshots(projectId, episodeNo));
    }

    public record ContinuityGateReq(int fromEpisodeNo, int toEpisodeNo) {
    }

    @Operation(summary = "执行跨集世界状态连续性门禁校验")
    @PostMapping("/world-state/continuity-gate")
    public CommonResult<AgentWorkbenchAndWorldContinuityService.ContinuityGateResult> evaluateContinuityGate(
            @PathVariable Long projectId,
            @RequestBody ContinuityGateReq req) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(workbenchService.evaluateWorldStateContinuityGate(
                projectId, req.fromEpisodeNo(), req.toEpisodeNo()));
    }

    @Operation(summary = "执行初代黄金基准防漂移评估（事务外执行 Java2D/FFmpeg）")
    @PostMapping("/golden-drift/evaluate")
    public CommonResult<AgentWorkbenchAndWorldContinuityService.GoldenDriftAuditView> evaluateGoldenDrift(
            @PathVariable Long projectId,
            @RequestBody AgentWorkbenchAndWorldContinuityService.EvaluateGoldenDriftRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(workbenchService.evaluateGoldenDrift(projectId, req, actor));
    }

    @Operation(summary = "查询初代黄金基准防漂移审计记录")
    @GetMapping("/golden-drift/audits")
    public CommonResult<List<AgentWorkbenchAndWorldContinuityService.GoldenDriftAuditView>> listGoldenDriftAudits(
            @PathVariable Long projectId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(workbenchService.listGoldenDriftAudits(projectId));
    }

    @Operation(summary = "记录或去重累加死胡同避坑记忆")
    @PostMapping("/dead-end/record")
    public CommonResult<AgentWorkbenchAndWorldContinuityService.DeadEndMemoryView> recordDeadEndMemory(
            @PathVariable Long projectId,
            @RequestBody AgentWorkbenchAndWorldContinuityService.DeadEndMemoryRequest req) {
        access.requireProjectEditor(projectId, actors.current());
        return CommonResult.success(workbenchService.recordDeadEndMemory(projectId, req));
    }

    @Operation(summary = "查询死胡同避坑记忆列表")
    @GetMapping("/dead-end/list")
    public CommonResult<List<AgentWorkbenchAndWorldContinuityService.DeadEndMemoryView>> listDeadEndMemories(
            @PathVariable Long projectId,
            @RequestParam(required = false) String scopeTargetKey,
            @RequestParam(required = false) String stageCode,
            @RequestParam(defaultValue = "true") boolean activeOnly) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(workbenchService.listDeadEndMemories(
                projectId, scopeTargetKey, stageCode, activeOnly));
    }

    // ==================== 能力 5：十秒拍板简报舱与全局导演手令 ====================

    public record GenerateBriefReq(Boolean forceRegenerate) {
    }

    @Operation(summary = "生成或读取指定决策事项的十秒拍板简报与三选一方案卡")
    @PostMapping("/executive-briefs/{decisionId}")
    public CommonResult<ExecutiveBriefAndDirectiveService.ExecutiveBriefView> generateOrGetBrief(
            @PathVariable Long projectId,
            @PathVariable Long decisionId,
            @RequestBody(required = false) GenerateBriefReq req) {
        access.requireProjectEditor(projectId, actors.current());
        boolean force = req != null && Boolean.TRUE.equals(req.forceRegenerate());
        return CommonResult.success(executiveService.generateOrGetExecutiveBrief(projectId, decisionId, force));
    }

    @Operation(summary = "拍板选定十秒简报方案并同事务裁定 Decision Inbox")
    @PostMapping("/executive-briefs/{decisionId}/choose")
    public CommonResult<ExecutiveBriefAndDirectiveService.ChooseOptionResult> chooseBriefOption(
            @PathVariable Long projectId,
            @PathVariable Long decisionId,
            @RequestBody ExecutiveBriefAndDirectiveService.ChooseOptionRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(executiveService.chooseExecutiveBriefOption(
                projectId, decisionId, req, actor.userId(), access.canManageProject(projectId, actor)));
    }

    @Operation(summary = "查询项目十秒拍板简报列表")
    @GetMapping("/executive-briefs")
    public CommonResult<List<ExecutiveBriefAndDirectiveService.ExecutiveBriefView>> listBriefs(
            @PathVariable Long projectId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(executiveService.listExecutiveBriefs(projectId));
    }

    @Operation(summary = "执行全局导演手令零副作用 Dry-Run 编译与账单预览")
    @PostMapping("/directives/dry-run")
    public CommonResult<ExecutiveBriefAndDirectiveService.DirectiveView> dryRunDirective(
            @PathVariable Long projectId,
            @RequestBody ExecutiveBriefAndDirectiveService.DryRunDirectiveRequest req) {
        access.requireProjectEditor(projectId, actors.current());
        return CommonResult.success(executiveService.dryRunDirectorDirective(projectId, req));
    }

    public record ConfirmDirective(ExecutiveBriefAndDirectiveService.DryRunDirectiveRequest request, String previewDigest) {
    }

    @PostMapping("/directives/drafts")
    public CommonResult<ExecutiveBriefAndDirectiveService.DirectiveView> saveDirective(
            @PathVariable Long projectId, @RequestBody ConfirmDirective req) {
        access.requireProjectEditor(projectId, actors.current());
        return CommonResult.success(executiveService.confirmDirective(projectId, req.request(), req.previewDigest()));
    }

    @Operation(summary = "单事务批量执行全局导演手令（撞锁须显式确认破锁）")
    @PostMapping("/directives/execute")
    public CommonResult<ExecutiveBriefAndDirectiveService.DirectiveView> executeDirective(
            @PathVariable Long projectId,
            @RequestBody ExecutiveBriefAndDirectiveService.ExecuteDirectiveRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(executiveService.executeDirectorDirective(
                projectId, req, actor.userId(), access.canManageProject(projectId, actor)));
    }

    @Operation(summary = "查询全局导演手令台账列表")
    @GetMapping("/directives")
    public CommonResult<List<ExecutiveBriefAndDirectiveService.DirectiveView>> listDirectives(
            @PathVariable Long projectId,
            @RequestParam(required = false) String status) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(executiveService.listDirectorDirectives(projectId, status));
    }

    // ==================== 能力 6：多端投放安全区封装器与观众留存归因飞轮 ====================

    @Operation(summary = "执行平台 UI 安全区预检并生成 Java2D 热区预览图（事务外）")
    @PostMapping("/release/safe-zone-precheck")
    public CommonResult<ReleasePackagerAndRetentionFlywheelService.ReleaseBundleView> precheckSafeZone(
            @PathVariable Long projectId,
            @RequestBody ReleasePackagerAndRetentionFlywheelService.SafeZonePrecheckRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(releaseService.precheckReleaseSafeZone(
                projectId, req, actor, access.canManageProject(projectId, actor)));
    }

    @Operation(summary = "封装商业投放发行包（安全区预览图/3张封面/3秒钩子导流片/合规清单）")
    @PostMapping("/release/bundle-package")
    public CommonResult<ReleasePackagerAndRetentionFlywheelService.ReleaseBundleView> packageBundle(
            @PathVariable Long projectId,
            @RequestBody ReleasePackagerAndRetentionFlywheelService.BundlePackageRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(releaseService.packageReleaseBundle(
                projectId, req, actor, access.canManageProject(projectId, actor)));
    }

    @Operation(summary = "查询项目商业投放发行包列表")
    @GetMapping("/release/bundles")
    public CommonResult<List<ReleasePackagerAndRetentionFlywheelService.ReleaseBundleView>> listBundles(
            @PathVariable Long projectId,
            @RequestParam(required = false) Long episodeId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(releaseService.listReleaseBundles(projectId, episodeId));
    }

    @Operation(summary = "回填单集平台观众留存时间码遥测曲线")
    @PostMapping("/retention/telemetry")
    public CommonResult<ReleasePackagerAndRetentionFlywheelService.RetentionCurveView> ingestRetention(
            @PathVariable Long projectId,
            @RequestBody ReleasePackagerAndRetentionFlywheelService.IngestRetentionRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(releaseService.ingestRetentionTelemetry(
                projectId, req, access.canManageProject(projectId, actor)));
    }

    @Operation(summary = "查询观众留存遥测曲线列表")
    @GetMapping("/retention/telemetry")
    public CommonResult<List<ReleasePackagerAndRetentionFlywheelService.RetentionCurveView>> listRetention(
            @PathVariable Long projectId,
            @RequestParam(required = false) Long episodeId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(releaseService.listRetentionCurves(projectId, episodeId));
    }

    @Operation(summary = "执行观众留存时间码归因至镜头与 ShotRecipe 权重飞轮")
    @PostMapping("/retention/analyze")
    public CommonResult<List<ReleasePackagerAndRetentionFlywheelService.ShotAttributionView>> analyzeRetention(
            @PathVariable Long projectId,
            @RequestBody ReleasePackagerAndRetentionFlywheelService.AnalyzeAttributionRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(releaseService.analyzeRetentionAttribution(
                projectId, req, access.canManageProject(projectId, actor)));
    }

    @Operation(summary = "查询防流失编导策略建议汇总")
    @GetMapping("/retention/playbook")
    public CommonResult<ReleasePackagerAndRetentionFlywheelService.PlaybookRecommendationView> getRetentionPlaybook(
            @PathVariable Long projectId,
            @RequestParam(required = false) Long episodeId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(releaseService.getRetentionPlaybookRecommendations(projectId, episodeId));
    }
}

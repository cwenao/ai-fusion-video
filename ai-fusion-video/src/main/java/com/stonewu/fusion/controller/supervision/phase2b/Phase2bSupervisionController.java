package com.stonewu.fusion.controller.supervision.phase2b;

import com.stonewu.fusion.service.supervision.kernel.ChargeReviewService;
import com.stonewu.fusion.service.generation.audio.DialogueAuditions;
import com.stonewu.fusion.mapper.supervision.BlindLabelMapper;
import com.stonewu.fusion.service.supervision.BoundedSelfHealService;
import com.stonewu.fusion.entity.supervision.SelfHealCandidate;
import com.stonewu.fusion.service.supervision.BlindLabelCalibrationService;
import org.springframework.web.bind.annotation.RequestHeader;
import com.stonewu.fusion.service.supervision.kernel.EpisodeScheduleCircuitBreakerService.Forecast;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.runtime.ExecutionPrincipal;
import com.stonewu.fusion.entity.supervision.ChargeReservation;
import com.stonewu.fusion.service.supervision.kernel.RunEpochService;
import com.stonewu.fusion.entity.supervision.RunSnapshot;
import com.stonewu.fusion.common.CommonResult;
import com.stonewu.fusion.entity.supervision.phase2b.EventConsumerCursorEntity;
import com.stonewu.fusion.entity.supervision.phase2b.EventDeliveryLogEntity;
import com.stonewu.fusion.service.canvas.CanvasAccessPolicy;
import com.stonewu.fusion.service.canvas.CanvasActorResolver;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.supervision.SupervisionApproval;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.phase2b.ProductionRunRuntimeService;
import com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService;
import com.stonewu.fusion.service.supervision.phase2b.ShotRecipeFlywheelService;
import com.stonewu.fusion.service.supervision.phase2b.SurgicalRepairRouterService;
import com.stonewu.fusion.service.supervision.phase2b.TrajectoryLedgerService;
import com.stonewu.fusion.service.supervision.phase2b.VariantTournamentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.math.BigDecimal;
import java.util.List;

/**
 * Phase 2B 统一独立 REST & SSE 控制器：
 * - 2B-1：多变体赛马、双预算池核算、帧级框选批注与 L1/L2/L3 微创返修路由；
 * - 2B-2：原生 Production Run 11 工序状态机与事务级 Event Outbox（Webhook + SSE + 游标拉取）；
 * - 2B-3：创作轨迹演化 Diff 与高胜率 ShotRecipe 自进化飞轮。
 */
@Tag(name = "监督决策 Phase 2B（赛马/微创返修/运行时/配方飞轮）")
@RestController
@RequestMapping("/api/projects/{projectId}/supervision/phase2b")
@RequiredArgsConstructor
public class Phase2bSupervisionController {

    private final BoundedSelfHealService selfHeal;
    private final BlindLabelCalibrationService calibration;

    @PostMapping("/self-heal")
    public CommonResult<SelfHealCandidate> repair(@PathVariable Long projectId,
            @RequestBody BoundedSelfHealService.Request request) {
        var actor = actors.current();
        SupervisionApproval.requireManager(access.canManageProject(projectId, actor));
        return CommonResult.success(selfHeal.repair(projectId, request, actor));
    }

    private final CanvasActorResolver actors;

    @GetMapping("/blind-labels/pending")
    public CommonResult<List<BlindLabelMapper.Pending>> pendingLabels(@PathVariable Long projectId,
            @RequestParam(defaultValue = "0") long cursor, @RequestParam(defaultValue = "20") int limit) {
        return CommonResult.success(calibration.pending(projectId, cursor, limit, actors.current()));
    }

    @PostMapping("/blind-labels")
    public CommonResult<List<BlindLabelCalibrationService.Result>> label(@PathVariable Long projectId,
            @RequestBody BlindLabelCalibrationService.Label request) {
        return CommonResult.success(calibration.record(projectId, request, actors.current()));
    }

    @GetMapping("/blind-labels")
    public CommonResult<List<BlindLabelCalibrationService.Result>> calibration(@PathVariable Long projectId) {
        return CommonResult.success(calibration.list(projectId, actors.current()));
    }

    private final CanvasAccessPolicy access;
    private final VariantTournamentService tournamentService;
    private final SurgicalRepairRouterService repairRouterService;
    private final ProductionRunRuntimeService runRuntimeService;
    private final RunEpochService epochs;
    private final ChargeLedgerService charges;
    private final DialogueAuditions auditions;
    private final ChargeReviewService reviews;

    @GetMapping("/charges/{submissionKey}/review")
    public CommonResult<ChargeReviewService.Detail> review(@PathVariable Long projectId, @PathVariable String submissionKey) {
        return CommonResult.success(reviews.detail(projectId, submissionKey));
    }

    @PostMapping("/charges/{submissionKey}/verify")
    public CommonResult<ChargeLedgerService.Bill> verify(@PathVariable Long projectId, @PathVariable String submissionKey) {
        return CommonResult.success(reviews.verify(projectId, submissionKey));
    }

    @PostMapping("/tts/auditions")
    public CommonResult<Long> approveVoice(@PathVariable Long projectId, @RequestBody DialogueAuditions.Approval request) {
        return CommonResult.success(auditions.approve(projectId, request));
    }
    private final ReactiveEventOutboxService eventOutboxService;
    private final TrajectoryLedgerService trajectoryLedgerService;
    private final ShotRecipeFlywheelService recipeFlywheelService;

    // ==================== 2B-1: 多变体赛马与双预算池 ====================

    public record ChargePoolReq(String poolType, int units, String reason) {
    }

    @Operation(summary = "查询探索池与量产池双预算状态")
    @GetMapping("/budget-pools")
    public CommonResult<VariantTournamentService.BudgetPoolStatus> getBudgetPools(@PathVariable Long projectId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(tournamentService.getBudgetPoolStatus(projectId));
    }

    @Operation(summary = "配置探索池与量产池双预算配额")
    @PutMapping("/budget-pools")
    public CommonResult<VariantTournamentService.BudgetPoolStatus> updateBudgetPools(
            @PathVariable Long projectId,
            @RequestBody VariantTournamentService.UpdateBudgetPoolsRequest req) {
        SupervisionApproval.requireManager(access.canManageProject(projectId, actors.current()));
        return CommonResult.success(tournamentService.updateBudgetPools(projectId, req));
    }

    @Operation(summary = "按池原子扣减预算（探索池与量产池严格隔离）")
    @PostMapping("/budget-pools/charge")
    public CommonResult<VariantTournamentService.BudgetPoolStatus> chargeBudgetPool(
            @PathVariable Long projectId,
            @RequestBody ChargePoolReq req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(tournamentService.chargePool(
                projectId, req.poolType(), req.units(), req.reason(), actor.userId()));
    }

    @Operation(summary = "查询项目多变体赛马会话列表")
    @GetMapping("/tournaments")
    public CommonResult<List<VariantTournamentService.TournamentSessionView>> listTournaments(
            @PathVariable Long projectId,
            @RequestParam(required = false) String status) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(tournamentService.listSessions(projectId, status));
    }

    @Operation(summary = "查询单个赛马会话详情")
    @GetMapping("/tournaments/{sessionId}")
    public CommonResult<VariantTournamentService.TournamentSessionView> getTournament(
            @PathVariable Long projectId,
            @PathVariable Long sessionId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(tournamentService.getSession(projectId, sessionId));
    }

    @Operation(summary = "创建多变体探索赛马会话（2..4 路）")
    @PostMapping("/tournaments")
    public CommonResult<VariantTournamentService.TournamentSessionView> createTournament(
            @PathVariable Long projectId,
            @RequestBody VariantTournamentService.CreateTournamentRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(tournamentService.createSession(projectId, req, actor.userId()));
    }

    @Operation(summary = "向赛马会话提交一路候选分支并计入探索池")
    @PostMapping("/tournaments/{sessionId}/candidates")
    public CommonResult<VariantTournamentService.CandidateView> submitCandidate(
            @PathVariable Long projectId,
            @PathVariable Long sessionId,
            @RequestBody VariantTournamentService.SubmitCandidateRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(tournamentService.submitCandidate(projectId, sessionId, req, actor.userId()));
    }

    @Operation(summary = "人类一键选优并跨候选吸收局部特征拍板")
    @PostMapping("/tournaments/{sessionId}/resolve")
    public CommonResult<VariantTournamentService.TournamentSessionView> resolveTournament(
            @PathVariable Long projectId,
            @PathVariable Long sessionId,
            @RequestBody VariantTournamentService.ResolveTournamentRequest req) {
        CanvasActor actor = actors.current();
        SupervisionApproval.requireManager(access.canManageProject(projectId, actor));
        return CommonResult.success(tournamentService.resolveSession(projectId, sessionId, req, actor.userId()));
    }

    // ==================== 2B-1: 帧级时空批注与 L1/L2/L3 微创返修路由 ====================

    @Operation(summary = "提交帧级时空锚点批注并编译 L1/L2/L3 微创返修处方")
    @PostMapping("/repair/annotate-and-compile")
    public CommonResult<SurgicalRepairRouterService.PrescriptionView> annotateAndCompile(
            @PathVariable Long projectId,
            @RequestBody SurgicalRepairRouterService.AnnotateAndCompileRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        boolean humanAction = access.canManageProject(projectId, actor);
        return CommonResult.success(repairRouterService.annotateAndCompile(projectId, req, actor.userId(), humanAction));
    }

    @Operation(summary = "查询项目微创返修处方列表")
    @GetMapping("/repair/prescriptions")
    public CommonResult<List<SurgicalRepairRouterService.PrescriptionView>> listPrescriptions(
            @PathVariable Long projectId,
            @RequestParam(required = false) String targetKind,
            @RequestParam(required = false) Long targetId,
            @RequestParam(required = false) String status) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(repairRouterService.listPrescriptions(projectId, targetKind, targetId, status));
    }

    @Operation(summary = "签收或标记微创返修处方执行回执")
    @PostMapping("/repair/prescriptions/{prescriptionId}/ack")
    public CommonResult<SurgicalRepairRouterService.PrescriptionView> ackPrescription(
            @PathVariable Long projectId,
            @PathVariable Long prescriptionId,
            @RequestBody(required = false) SurgicalRepairRouterService.AckPrescriptionRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        boolean humanAction = access.canManageProject(projectId, actor);
        return CommonResult.success(repairRouterService.acknowledgePrescription(
                projectId, prescriptionId, req, actor.userId(), humanAction));
    }

    public record ApplyL1TimelineReq(Long manifestId) {
    }

    @Operation(summary = "一键将 L1 微创返修处方直通应用至 Phase 2A 声明式多轨粗剪时间线")
    @PostMapping("/repair/prescriptions/{prescriptionId}/apply-timeline")
    public CommonResult<SurgicalRepairRouterService.PrescriptionView> applyL1PrescriptionToTimeline(
            @PathVariable Long projectId,
            @PathVariable Long prescriptionId,
            @RequestBody(required = false) ApplyL1TimelineReq req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        boolean humanAction = access.canManageProject(projectId, actor);
        Long manifestId = req == null ? null : req.manifestId();
        return CommonResult.success(repairRouterService.applyL1PrescriptionToTimeline(
                projectId, prescriptionId, manifestId, actor.userId(), humanAction));
    }

    // ==================== 2B-2: Production Run 状态机与 Event Outbox 总线 ====================

    public record CursorAckReq(String consumerId, long lastEventId) {
    }

    @Operation(summary = "查询项目 Production Run 列表")
    @GetMapping("/runs")
    public CommonResult<List<ProductionRunRuntimeService.ProductionRunView>> listRuns(@PathVariable Long projectId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(runRuntimeService.listRuns(projectId));
    }

    @Operation(summary = "查询单个 Production Run 详情及 11 道工序矩阵")
    @GetMapping("/runs/{runId}")
    public CommonResult<ProductionRunRuntimeService.ProductionRunView> getRun(
            @PathVariable Long projectId,
            @PathVariable Long runId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(runRuntimeService.getRun(projectId, runId));
    }

    @Operation(summary = "创建或幂等获取 Production Run")
    @PostMapping("/runs")
    public CommonResult<ProductionRunRuntimeService.ProductionRunView> createOrGetRun(
            @PathVariable Long projectId,
            @RequestBody ProductionRunRuntimeService.CreateOrGetRunRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(runRuntimeService.createOrGetRun(projectId, req, actor.userId()));
    }

    @Operation(summary = "绑定唯一复用评审会话锁")
    @PostMapping("/runs/{runId}/bind-reviewer")
    public CommonResult<ProductionRunRuntimeService.ProductionRunView> bindReviewer(
            @PathVariable Long projectId,
            @PathVariable Long runId,
            @RequestBody ProductionRunRuntimeService.BindReviewerRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        boolean canManage = access.canManageProject(projectId, actor);
        return CommonResult.success(runRuntimeService.bindReviewer(projectId, runId, req, canManage));
    }

    @Operation(summary = "推进 Production Run 工序状态或修订轮次")
    @PostMapping("/runs/{runId}/advance-stage")
    public CommonResult<ProductionRunRuntimeService.ProductionRunView> advanceStage(
            @PathVariable Long projectId,
            @PathVariable Long runId,
            @RequestBody ProductionRunRuntimeService.AdvanceStageRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        boolean humanAction = access.canManageProject(projectId, actor);
        return CommonResult.success(runRuntimeService.advanceStage(
                projectId, runId, req, actor.userId(), humanAction));
    }

    @Operation(summary = "新增或更新 Webhook 事件订阅")
    @PostMapping("/events/subscriptions")
    public CommonResult<ReactiveEventOutboxService.SubscriptionView> upsertSubscription(
            @PathVariable Long projectId,
            @RequestBody ReactiveEventOutboxService.UpsertSubscriptionRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(eventOutboxService.upsertSubscription(projectId, req, actor.userId()));
    }

    @Operation(summary = "查询项目 Webhook 事件订阅列表")
    @GetMapping("/events/subscriptions")
    public CommonResult<List<ReactiveEventOutboxService.SubscriptionView>> listSubscriptions(
            @PathVariable Long projectId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(eventOutboxService.listSubscriptions(projectId));
    }

    @Operation(summary = "按增量游标拉取 Event Outbox 事件")
    @GetMapping("/events/outbox")
    public CommonResult<ReactiveEventOutboxService.PullEventsResult> pullOutboxEvents(
            @PathVariable Long projectId,
            @RequestParam(required = false) Long afterEventId,
            @RequestParam(required = false) Long afterCursor,
            @RequestHeader(value = "Last-Event-ID", required = false) Long lastEventId,
            @RequestParam(required = false) List<String> eventTypes,
            @RequestParam(required = false) Long runId,
            @RequestParam(required = false) String consumerId,
            @RequestParam(required = false) Integer limit) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(eventOutboxService.pullEvents(
                projectId, lastEventId != null ? lastEventId : afterCursor != null ? afterCursor : afterEventId,
                eventTypes, runId, consumerId, limit));
    }

    @Operation(summary = "确认消费者游标消费位点")
    @PostMapping("/events/cursor/ack")
    public CommonResult<EventConsumerCursorEntity> ackCursor(
            @PathVariable Long projectId,
            @RequestBody CursorAckReq req) {
        access.requireProjectEditor(projectId, actors.current());
        return CommonResult.success(eventOutboxService.acknowledgeCursor(
                projectId, req.consumerId(), req.lastEventId()));
    }

    @Operation(summary = "打开项目实时 SSE 事件推送流")
    @GetMapping(value = "/events/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamEvents(
            @PathVariable Long projectId,
            @RequestParam(required = false) Long afterEventId,
            @RequestParam(required = false) Long afterCursor,
            @RequestHeader(value = "Last-Event-ID", required = false) Long lastEventId,
            @RequestParam(required = false) String consumerId,
            HttpServletResponse response) {
        access.requireProject(projectId, actors.current());
        response.setHeader("Cache-Control", "no-cache, no-store, no-transform");
        response.setHeader("X-Accel-Buffering", "no");
        return eventOutboxService.openEventStream(projectId,
                lastEventId != null ? lastEventId : afterCursor != null ? afterCursor : afterEventId, consumerId);
    }

    @Operation(summary = "查询 Webhook 投递审计日志")
    @GetMapping("/events/deliveries")
    public CommonResult<List<EventDeliveryLogEntity>> listDeliveries(
            @PathVariable Long projectId,
            @RequestParam(required = false) Long eventId,
            @RequestParam(defaultValue = "50") int limit) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(eventOutboxService.listDeliveryLogs(projectId, eventId, limit));
    }

    @Operation(summary = "手动重放死信或历史 Outbox 事件")
    @PostMapping("/events/outbox/{eventId}/replay")
    public CommonResult<ReactiveEventOutboxService.OutboxEventView> replayEvent(
            @PathVariable Long projectId,
            @PathVariable Long eventId) {
        access.requireProjectEditor(projectId, actors.current());
        return CommonResult.success(eventOutboxService.replayEvent(projectId, eventId));
    }

    @Operation(summary = "手动触发一次当前项目的 Outbox 待投递批次分发")
    @PostMapping("/events/dispatch")
    public CommonResult<ReactiveEventOutboxService.DispatchSummary> dispatchPending(
            @PathVariable Long projectId,
            @RequestParam(defaultValue = "20") int batchSize) {
        access.requireProjectEditor(projectId, actors.current());
        return CommonResult.success(eventOutboxService.dispatchPendingBatch(projectId, "manual-api", batchSize));
    }

    // ==================== 2B-3: 创作轨迹透视与高胜率 ShotRecipe 自进化飞轮 ====================

    @Operation(summary = "记录创作目标单轮演化轨迹快照与自动 Diff")
    @PostMapping("/trajectory/steps")
    public CommonResult<TrajectoryLedgerService.TrajectoryStepView> recordTrajectoryStep(
            @PathVariable Long projectId,
            @RequestBody TrajectoryLedgerService.RecordStepRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(trajectoryLedgerService.recordStep(projectId, req, actor.userId()));
    }

    @Operation(summary = "查询单个目标 v0..vN 演化对比与卡壳诊断")
    @GetMapping("/trajectory/diff")
    public CommonResult<TrajectoryLedgerService.TargetTrajectoryDiffView> getTrajectoryDiff(
            @PathVariable Long projectId,
            @RequestParam String targetKind,
            @RequestParam Long targetId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(trajectoryLedgerService.getTrajectoryDiff(projectId, targetKind, targetId));
    }

    @Operation(summary = "查询项目近期修订轨迹列表")
    @GetMapping("/trajectory/recent")
    public CommonResult<List<TrajectoryLedgerService.TrajectoryStepView>> listRecentTrajectory(
            @PathVariable Long projectId,
            @RequestParam(required = false) Integer episodeNumber,
            @RequestParam(defaultValue = "50") int limit) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(trajectoryLedgerService.listRecentProjectSteps(projectId, episodeNumber, limit));
    }

    @Operation(summary = "蒸馏沉淀高胜率镜头配方（ShotRecipe）")
    @PostMapping("/recipes/distill")
    public CommonResult<ShotRecipeFlywheelService.ShotRecipeView> distillRecipe(
            @PathVariable Long projectId,
            @RequestBody ShotRecipeFlywheelService.DistillRecipeRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(recipeFlywheelService.distillRecipe(projectId, req, actor.userId()));
    }

    @Operation(summary = "按场次/景别/运镜/时长召回 Top-K 高胜率镜头配方")
    @GetMapping("/recipes/recommend")
    public CommonResult<List<ShotRecipeFlywheelService.ShotRecipeView>> recommendRecipes(
            @PathVariable Long projectId,
            @RequestParam(required = false) String genreStyleTag,
            @RequestParam(required = false) String sceneCategory,
            @RequestParam(required = false) String framingScale,
            @RequestParam(required = false) String cameraMotion,
            @RequestParam(required = false) BigDecimal targetDurationSec,
            @RequestParam(defaultValue = "true") boolean includeGlobal,
            @RequestParam(defaultValue = "5") int topK) {
        access.requireProject(projectId, actors.current());
        var req = new ShotRecipeFlywheelService.RecommendRecipeRequest(
                genreStyleTag, sceneCategory, framingScale, cameraMotion, targetDurationSec, includeGlobal, topK);
        return CommonResult.success(recipeFlywheelService.recommendRecipes(projectId, req));
    }

    @Operation(summary = "回传配方复用过审/打回反馈以动态升降权")
    @PostMapping("/recipes/feedback")
    public CommonResult<ShotRecipeFlywheelService.ShotRecipeView> feedbackRecipe(
            @PathVariable Long projectId,
            @RequestBody ShotRecipeFlywheelService.RecipeFeedbackRequest req) {
        access.requireProjectEditor(projectId, actors.current());
        return CommonResult.success(recipeFlywheelService.recordFeedback(projectId, req));
    }

    @Operation(summary = "查询飞轮复利指标看板（一次过审率曲线、单镜成本曲线、L1/L2/L3 返修分布）")
    @GetMapping("/flywheel/metrics")
    public CommonResult<ShotRecipeFlywheelService.FlywheelMetricsView> getFlywheelMetrics(
            @PathVariable Long projectId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(recipeFlywheelService.getFlywheelMetrics(projectId));
    }

    @GetMapping("/runs/{runId}/snapshots")
    public CommonResult<List<RunSnapshot>> snapshots(@PathVariable Long projectId, @PathVariable Long runId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(epochs.history(projectId, runId));
    }

    @PostMapping("/runs/{runId}/{action:pause|resume|fork|rollback|ready|start|schedule}")
    public CommonResult<RunEpochService.Receipt> control(@PathVariable Long projectId, @PathVariable Long runId,
            @PathVariable String action, @RequestBody RunEpochService.Change change) {
        var actor = actors.current();
        SupervisionApproval.requireManager(access.canManageProject(projectId, actor));
        return CommonResult.success(epochs.control(projectId, runId, action, change, actor.userId()));
    }

    @PostMapping("/charges/reconcile-window")
    public CommonResult<ChargeLedgerService.Difference> reconcileWindow(@PathVariable Long projectId,
            @RequestBody ChargeLedgerService.Statement request) {
        var actor = actors.current();
        return CommonResult.success(charges.reconcileWindow(projectId, request,
                new ExecutionPrincipal(actor.userId(), actor.teamId(), null)));
    }

    @PostMapping("/charges/{submissionKey}/reconcile")
    public CommonResult<ChargeReservation> reconcile(@PathVariable Long projectId, @PathVariable String submissionKey,
            @RequestBody ChargeLedgerService.Reconciliation request) {
        var actor = actors.current();
        access.requireProject(projectId, actor);
        return CommonResult.success(charges.reconcile(projectId, submissionKey, request,
                new ExecutionPrincipal(actor.userId(), actor.teamId(), null)));
    }

    @GetMapping("/runs/{runId}/schedule")
    public CommonResult<Forecast> forecast(@PathVariable Long projectId, @PathVariable Long runId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(epochs.forecast(projectId, runId));
    }

    @GetMapping("/charges/{submissionKey}")
    public CommonResult<ChargeReservation> charge(@PathVariable Long projectId, @PathVariable String submissionKey) {
        SupervisionApproval.requireManager(access.canManageProject(projectId, actors.current()));
        var row = charges.find(submissionKey);
        if (row == null || !projectId.equals(row.getProjectId())) {
            throw SupervisionException.notFound("预占记录不存在");
        }
        return CommonResult.success(row);
    }

    @GetMapping("/charges")
    public CommonResult<List<ChargeReservation>> charges(@PathVariable Long projectId,
            @RequestParam(required = false) Long beforeId,
            @RequestParam(required = false) String status, @RequestParam(required = false) String targetKey) {
        SupervisionApproval.requireManager(access.canManageProject(projectId, actors.current()));
        return CommonResult.success(charges.recent(projectId, beforeId, status, targetKey));
    }
}

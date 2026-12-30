package com.stonewu.fusion.controller.supervision.phase3a;

import com.stonewu.fusion.service.supervision.LocalRenderJobs;
import com.stonewu.fusion.service.supervision.DeliverySnapshotService;
import com.stonewu.fusion.common.CommonResult;
import com.stonewu.fusion.service.canvas.CanvasAccessPolicy;
import com.stonewu.fusion.service.canvas.CanvasActorResolver;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.supervision.phase3a.NarrativeBeatEpistemicService;
import com.stonewu.fusion.service.supervision.phase3a.PerformanceSoundscapeMasteringService;
import com.stonewu.fusion.service.supervision.phase3a.SpatialStageBlockingService;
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
 * Phase 3A 独立 REST 控制器：漫剧叙事图谱与知情权引擎、2.5D 舞台走位与双关键帧锚定、
 * 对白口型表演路由与多轨声景母带成片管线。
 */
@Tag(name = "监督决策 Phase 3A：叙事知情权、舞台走位与声景母带")
@RestController
@RequestMapping("/api/projects/{projectId}/supervision/phase3a")
@RequiredArgsConstructor
public class Phase3aSupervisionController {
    private final CanvasActorResolver actors;
    private final LocalRenderJobs renders;
    private final DeliverySnapshotService delivery;

    @GetMapping("/renders/{kind}/{id}")
    public CommonResult<LocalRenderJobs.Status> status(@PathVariable long projectId, @PathVariable String kind,
                                                       @PathVariable long id) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(renders.read(projectId, kind, id));
    }

    public record Publication(DeliverySnapshotService.Ticket ticket, String mediaId) {
    }

    @PostMapping("/mastering/{episodeId}/publish")
    public CommonResult<Boolean> publish(@PathVariable long projectId, @PathVariable long episodeId,
                                         @RequestBody Publication request) {
        access.requireProjectManager(projectId, actors.current());
        return CommonResult.success(delivery.publish(projectId, episodeId, request.ticket(), null, request.mediaId()));
    }

    private final CanvasAccessPolicy access;
    private final NarrativeBeatEpistemicService narrativeService;
    private final SpatialStageBlockingService stageBlockingService;
    private final PerformanceSoundscapeMasteringService soundscapeService;

    // ==================== 3A-1: 叙事图谱与跨集知情权 ====================

    @Operation(summary = "查询单集留存契约列表")
    @GetMapping("/narrative/contracts")
    public CommonResult<List<NarrativeBeatEpistemicService.EpisodeContractView>> listContracts(
            @PathVariable Long projectId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(narrativeService.listEpisodeContracts(projectId));
    }

    @Operation(summary = "新增或更新单集留存契约")
    @PostMapping("/narrative/contracts")
    public CommonResult<NarrativeBeatEpistemicService.EpisodeContractView> upsertContract(
            @PathVariable Long projectId,
            @RequestBody NarrativeBeatEpistemicService.EpisodeContractUpsertRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        boolean humanAction = access.canManageProject(projectId, actor);
        return CommonResult.success(narrativeService.upsertEpisodeContract(
                projectId, req, actor.userId(), humanAction));
    }

    @Operation(summary = "查询叙事节拍列表")
    @GetMapping("/narrative/beats")
    public CommonResult<List<NarrativeBeatEpistemicService.BeatNodeView>> listBeats(
            @PathVariable Long projectId,
            @RequestParam(required = false) Integer episodeNumber) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(narrativeService.listBeatNodes(projectId, episodeNumber));
    }

    @Operation(summary = "新增或更新叙事节拍")
    @PostMapping("/narrative/beats")
    public CommonResult<NarrativeBeatEpistemicService.BeatNodeView> upsertBeat(
            @PathVariable Long projectId,
            @RequestBody NarrativeBeatEpistemicService.BeatNodeUpsertRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(narrativeService.upsertBeatNode(projectId, req, actor.userId()));
    }

    @Operation(summary = "查询跨集伏笔投放与回收账本")
    @GetMapping("/narrative/foreshadows")
    public CommonResult<List<NarrativeBeatEpistemicService.ForeshadowView>> listForeshadows(
            @PathVariable Long projectId,
            @RequestParam(required = false) String status) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(narrativeService.listForeshadows(projectId, status));
    }

    @Operation(summary = "新增或更新跨集伏笔记录")
    @PostMapping("/narrative/foreshadows")
    public CommonResult<NarrativeBeatEpistemicService.ForeshadowView> upsertForeshadow(
            @PathVariable Long projectId,
            @RequestBody NarrativeBeatEpistemicService.ForeshadowUpsertRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(narrativeService.upsertForeshadow(projectId, req, actor.userId()));
    }

    @Operation(summary = "查询角色跨集知情权状态矩阵")
    @GetMapping("/narrative/epistemic-states")
    public CommonResult<List<NarrativeBeatEpistemicService.EpistemicStateView>> listEpistemicStates(
            @PathVariable Long projectId,
            @RequestParam(required = false) Long characterAssetId,
            @RequestParam(required = false) String factCode) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(narrativeService.listEpistemicStates(projectId, characterAssetId, factCode));
    }

    @Operation(summary = "新增或更新角色知情权状态")
    @PostMapping("/narrative/epistemic-states")
    public CommonResult<NarrativeBeatEpistemicService.EpistemicStateView> upsertEpistemicState(
            @PathVariable Long projectId,
            @RequestBody NarrativeBeatEpistemicService.EpistemicStateUpsertRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(narrativeService.upsertEpistemicState(projectId, req, actor.userId()));
    }

    @Operation(summary = "评估单集叙事钩子/节奏/知情权/伏笔门禁")
    @PostMapping("/narrative/evaluate/{episodeNumber}")
    public CommonResult<NarrativeBeatEpistemicService.NarrativeGateReport> evaluateNarrativeGate(
            @PathVariable Long projectId,
            @PathVariable int episodeNumber) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(narrativeService.evaluateNarrativeGate(projectId, episodeNumber, true));
    }

    @Operation(summary = "获取全季叙事张力心电图")
    @GetMapping("/narrative/season-heartbeat")
    public CommonResult<NarrativeBeatEpistemicService.SeasonHeartbeatMap> getSeasonHeartbeat(
            @PathVariable Long projectId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(narrativeService.getSeasonHeartbeatMap(projectId));
    }

    @Operation(summary = "按 token 预算获取角色知情权与伏笔上下文切片")
    @GetMapping("/narrative/context-slice")
    public CommonResult<NarrativeBeatEpistemicService.NarrativeContextSlice> getNarrativeContextSlice(
            @PathVariable Long projectId,
            @RequestParam int episodeNumber,
            @RequestParam(defaultValue = "1") int beatOrder,
            @RequestParam(required = false) List<Long> characterAssetIds,
            @RequestParam(required = false) Integer tokenBudgetChars) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(narrativeService.getNarrativeContextSlice(
                projectId, episodeNumber, beatOrder, characterAssetIds, tokenBudgetChars));
    }

    // ==================== 3A-2: 2.5D 舞台走位与首尾关键帧 ====================

    @Operation(summary = "新增或更新镜头 2.5D 舞台走位方案")
    @PostMapping("/stage-blocking")
    public CommonResult<SpatialStageBlockingService.BlockingPlanView> upsertBlockingPlan(
            @PathVariable Long projectId,
            @RequestBody SpatialStageBlockingService.BlockingPlanUpsertRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(stageBlockingService.upsertBlockingPlan(projectId, req, actor.userId()));
    }

    @Operation(summary = "获取单个镜头舞台走位与首尾关键帧锚点对详情")
    @GetMapping("/stage-blocking/{shotId}")
    public CommonResult<SpatialStageBlockingService.BlockingDetailView> getBlockingDetail(
            @PathVariable Long projectId,
            @PathVariable Long shotId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(stageBlockingService.getBlockingDetail(projectId, shotId));
    }

    @Operation(summary = "校验整场 180° 轴线连续性与角色瞬移风险")
    @PostMapping("/stage-blocking/scenes/{sceneId}/validate")
    public CommonResult<SpatialStageBlockingService.SceneSpatialValidationReport> validateScene(
            @PathVariable Long projectId,
            @PathVariable Long sceneId,
            @RequestParam(required = false) Double maxStepMeters) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(stageBlockingService.validateSceneSpatialContinuity(
                projectId, sceneId, maxStepMeters, true));
    }

    @Operation(summary = "渲染双联 2.5D 空间引导图并绑定首尾双关键帧")
    @PostMapping("/stage-blocking/compose-keyframes")
    public CommonResult<SpatialStageBlockingService.KeyframeAnchorPairView> composeKeyframes(
            @PathVariable Long projectId,
            @RequestBody SpatialStageBlockingService.ComposeKeyframePairRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        boolean humanAction = access.canManageProject(projectId, actor);
        return CommonResult.success(stageBlockingService.composeKeyframeAnchorPair(
                projectId, req, actor, humanAction));
    }

    // ==================== 3A-3: 对白口型表演与多轨声景母带 ====================

    @Operation(summary = "查询镜头对白表演与口型门禁记录")
    @GetMapping("/performance/dialogues")
    public CommonResult<List<PerformanceSoundscapeMasteringService.DialogueTrackView>> listDialogues(
            @PathVariable Long projectId,
            @RequestParam(required = false) Long episodeId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(soundscapeService.listDialogueTracks(projectId, episodeId));
    }

    @Operation(summary = "配置镜头对白表演路由与闭嘴/口型约束")
    @PostMapping("/performance/dialogues")
    public CommonResult<PerformanceSoundscapeMasteringService.DialogueTrackView> routeDialogue(
            @PathVariable Long projectId,
            @RequestBody PerformanceSoundscapeMasteringService.DialogueRouteRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        boolean humanAction = access.canManageProject(projectId, actor);
        return CommonResult.success(soundscapeService.routeDialoguePerformance(
                projectId, req, actor.userId(), humanAction));
    }

    @Operation(summary = "执行真实 PCM 声压包络与下半脸口部运动对齐校验")
    @PostMapping("/performance/lipsync-verify")
    public CommonResult<PerformanceSoundscapeMasteringService.DialogueTrackView> verifyLipsync(
            @PathVariable Long projectId,
            @RequestBody PerformanceSoundscapeMasteringService.LipsyncVerifyRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(soundscapeService.verifyLipsyncPerformance(projectId, req, actor));
    }

    @Operation(summary = "检索受管情绪 BGM 与 SFX 声景库")
    @GetMapping("/soundscape/cues")
    public CommonResult<List<PerformanceSoundscapeMasteringService.SoundscapeCueView>> searchCues(
            @PathVariable Long projectId,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String moodKeyword) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(soundscapeService.searchSoundscapeCues(projectId, category, moodKeyword));
    }

    @Operation(summary = "注册受管声景素材或合成原型 BGM/SFX")
    @PostMapping("/soundscape/cues")
    public CommonResult<PerformanceSoundscapeMasteringService.SoundscapeCueView> registerCue(
            @PathVariable Long projectId,
            @RequestBody PerformanceSoundscapeMasteringService.SoundscapeCueRegisterRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(soundscapeService.registerSoundscapeCue(projectId, req, actor));
    }

    @Operation(summary = "查询单集声景混音编排方案")
    @GetMapping("/soundscape/mix-plans")
    public CommonResult<List<PerformanceSoundscapeMasteringService.MixPlanView>> listMixPlans(
            @PathVariable Long projectId,
            @RequestParam(required = false) Long episodeId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(soundscapeService.listMixPlans(projectId, episodeId));
    }

    @Operation(summary = "新增或更新单集声景混音编排方案")
    @PostMapping("/soundscape/mix-plans")
    public CommonResult<PerformanceSoundscapeMasteringService.MixPlanView> upsertMixPlan(
            @PathVariable Long projectId,
            @RequestBody PerformanceSoundscapeMasteringService.MixPlanUpsertRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(soundscapeService.upsertEpisodeMixPlan(projectId, req, actor.userId()));
    }

    @Operation(summary = "查询整集母带成片渲染任务列表")
    @GetMapping("/mastering/jobs")
    public CommonResult<List<PerformanceSoundscapeMasteringService.MasteredEpisodeJobView>> listMasterJobs(
            @PathVariable Long projectId,
            @RequestParam(required = false) Long episodeId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(soundscapeService.listMasterJobs(projectId, episodeId));
    }

    @Operation(summary = "渲染整集 -16 LUFS 声景闪避母带成片（Java2D 漫剧字幕叠层）")
    @PostMapping("/mastering/render")
    public CommonResult<PerformanceSoundscapeMasteringService.MasteredEpisodeJobView> renderMastered(
            @PathVariable Long projectId,
            @RequestBody PerformanceSoundscapeMasteringService.MasterRenderRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        boolean humanAction = access.canManageProject(projectId, actor);
        return CommonResult.success(soundscapeService.renderMasteredEpisode(projectId, req, actor, humanAction));
    }
}

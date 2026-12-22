package com.stonewu.fusion.controller.supervision.phase2a;

import com.stonewu.fusion.common.CommonResult;
import com.stonewu.fusion.service.canvas.CanvasAccessPolicy;
import com.stonewu.fusion.service.canvas.CanvasActorResolver;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService;
import com.stonewu.fusion.service.supervision.phase2a.SeriesBibleService;
import com.stonewu.fusion.service.supervision.phase2a.StoryboardPacingPlannerService;
import com.stonewu.fusion.service.supervision.phase2a.VideoPromptCompilerService;
import com.stonewu.fusion.service.supervision.phase2a.VlmContinuityCriticService;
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
 * Phase 2A 独立 REST 控制器：剧集圣经、防割裂分镜规划、8 维视频提示词编译、
 * 多模态视觉连续性预审、2D Animatic 预演与声明式多轨粗剪时间线。
 */
@Tag(name = "监督决策 Phase 2A：圣经、提示词、视觉预审与多轨时间线")
@RestController
@RequestMapping("/api/projects/{projectId}/supervision/phase2a")
@RequiredArgsConstructor
public class Phase2aSupervisionController {
    private final CanvasActorResolver actors;
    private final CanvasAccessPolicy access;
    private final SeriesBibleService bibleService;
    private final StoryboardPacingPlannerService pacingPlanner;
    private final VideoPromptCompilerService promptCompiler;
    private final VlmContinuityCriticService vlmCriticService;
    private final AnimaticAndTimelineService timelineService;

    // ==================== 2A-1: 剧集圣经与 Context Pack ====================

    @Operation(summary = "查询角色跨集跨场状态变体列表")
    @GetMapping("/bible/variants")
    public CommonResult<List<SeriesBibleService.CharacterVariantView>> listCharacterVariants(
            @PathVariable Long projectId,
            @RequestParam(required = false) Long characterAssetId,
            @RequestParam(required = false) Integer episodeNumber,
            @RequestParam(required = false) Integer sceneNumber) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(bibleService.listCharacterVariants(
                projectId, characterAssetId, episodeNumber, sceneNumber));
    }

    @Operation(summary = "新增或更新角色状态变体（强制校验同项目参考媒体归属）")
    @PostMapping("/bible/variants")
    public CommonResult<SeriesBibleService.CharacterVariantView> upsertCharacterVariant(
            @PathVariable Long projectId,
            @RequestBody SeriesBibleService.CharacterVariantUpsertRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(bibleService.upsertCharacterVariant(projectId, req, actor.userId()));
    }

    @Operation(summary = "查询场次连续性锚点包列表")
    @GetMapping("/bible/scene-rigs")
    public CommonResult<List<SeriesBibleService.SceneRigView>> listSceneRigs(
            @PathVariable Long projectId,
            @RequestParam(required = false) Integer episodeNumber) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(bibleService.listSceneRigs(projectId, episodeNumber));
    }

    @Operation(summary = "新增或更新场次连续性锚点包 SceneRig")
    @PostMapping("/bible/scene-rigs")
    public CommonResult<SeriesBibleService.SceneRigView> upsertSceneRig(
            @PathVariable Long projectId,
            @RequestBody SeriesBibleService.SceneRigUpsertRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(bibleService.upsertSceneRig(projectId, req, actor.userId()));
    }

    @Operation(summary = "单次聚合获取工序级 Context Pack（支持 tokenBudgetChars 自动裁剪）")
    @GetMapping("/context-pack")
    public CommonResult<SeriesBibleService.ContextPackView> getContextPack(
            @PathVariable Long projectId,
            @RequestParam(required = false) Long episodeId,
            @RequestParam(required = false) Long sceneId,
            @RequestParam(required = false) Long shotId,
            @RequestParam(required = false) Integer tokenBudgetChars) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(bibleService.getContextPack(
                projectId, episodeId, sceneId, shotId, tokenBudgetChars));
    }

    // ==================== 2A-1: 分镜时长窗口与防割裂规划引擎 ====================

    @Operation(summary = "查询连续接力镜头链列表")
    @GetMapping("/shot-plan/links")
    public CommonResult<List<StoryboardPacingPlannerService.ContinuityLinkView>> listContinuityLinks(
            @PathVariable Long projectId,
            @RequestParam(required = false) Long sceneId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(pacingPlanner.listContinuityLinks(projectId, sceneId));
    }

    @Operation(summary = "新增或更新相邻镜头连续接力契约")
    @PostMapping("/shot-plan/links")
    public CommonResult<StoryboardPacingPlannerService.ContinuityLinkView> upsertContinuityLink(
            @PathVariable Long projectId,
            @RequestBody StoryboardPacingPlannerService.ContinuityLinkUpsertRequest req) {
        access.requireProjectEditor(projectId, actors.current());
        return CommonResult.success(pacingPlanner.upsertContinuityLink(projectId, req));
    }

    @Operation(summary = "运行分镜时长遵循度与防碎切割裂规划校验，并产出原子拆镜提案")
    @PostMapping("/shot-plan/validate")
    public CommonResult<StoryboardPacingPlannerService.ShotPlanValidationReport> validateShotPlan(
            @PathVariable Long projectId,
            @RequestBody StoryboardPacingPlannerService.ShotPlanValidateRequest req) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(pacingPlanner.validateShotPlan(projectId, req));
    }

    // ==================== 2A-1: 8 维视频提示词编译器与完整度门禁 ====================

    @Operation(summary = "查询已编译的 8 维分镜视频提示词规范列表")
    @GetMapping("/prompts")
    public CommonResult<List<VideoPromptCompilerService.PromptShotSpecView>> listPromptSpecs(
            @PathVariable Long projectId,
            @RequestParam(required = false) Long sceneId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(promptCompiler.listPromptSpecs(projectId, sceneId));
    }

    @Operation(summary = "查询单个镜头的 8 维视频提示词规范")
    @GetMapping("/prompts/{shotId}")
    public CommonResult<VideoPromptCompilerService.PromptShotSpecView> getPromptSpec(
            @PathVariable Long projectId,
            @PathVariable Long shotId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(promptCompiler.getPromptSpec(projectId, shotId));
    }

    @Operation(summary = "编译 8 维结构化视频提示词并自动关联剧集圣经与上镜尾帧锚点")
    @PostMapping("/prompts/compile")
    public CommonResult<VideoPromptCompilerService.PromptShotSpecView> compilePrompt(
            @PathVariable Long projectId,
            @RequestBody VideoPromptCompilerService.VideoPromptCompileRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        boolean humanAction = access.canManageProject(projectId, actor);
        return CommonResult.success(promptCompiler.compilePrompt(projectId, req, actor.userId(), humanAction));
    }

    @Operation(summary = "运行 8 维视频提示词 0-100 完整度与连续性确定性门禁")
    @PostMapping("/prompts/completeness-gate")
    public CommonResult<VideoPromptCompilerService.CompletenessGateReport> evaluateCompletenessGate(
            @PathVariable Long projectId,
            @RequestBody VideoPromptCompilerService.CompletenessGateRequest req) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(promptCompiler.evaluateCompletenessGate(projectId, req));
    }

    // ==================== 2A-2: 多模态视觉连续性预审官 ====================

    @Operation(summary = "执行多模态视觉连续性预审（真实 FFmpeg 抽帧宫格 + 尾帧提取 + 自愈/超限升级）")
    @PostMapping("/vlm-critic/evaluate")
    public CommonResult<VlmContinuityCriticService.CriticReportView> evaluateVlmCritic(
            @PathVariable Long projectId,
            @RequestBody VlmContinuityCriticService.CriticEvaluateRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(vlmCriticService.evaluate(projectId, req, actor));
    }

    @Operation(summary = "查询指定目标最近一次视觉连续性预审报告")
    @GetMapping("/vlm-critic/latest")
    public CommonResult<VlmContinuityCriticService.CriticReportView> getLatestVlmCritic(
            @PathVariable Long projectId,
            @RequestParam String targetKind,
            @RequestParam Long targetId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(vlmCriticService.getLatest(projectId, targetKind, targetId));
    }

    @Operation(summary = "查询项目多模态视觉预审历史流水")
    @GetMapping("/vlm-critic/reports")
    public CommonResult<List<VlmContinuityCriticService.CriticReportView>> listVlmCriticReports(
            @PathVariable Long projectId,
            @RequestParam(required = false) String targetKind,
            @RequestParam(required = false) Long targetId,
            @RequestParam(defaultValue = "30") int limit) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(vlmCriticService.listReports(projectId, targetKind, targetId, limit));
    }

    // ==================== 2A-3: 音色锚点、2D Animatic 与多轨粗剪时间线 ====================

    public record HotSwapRequest(
            Long episodeId,
            Long shotId,
            String newMediaId,
            Integer expectedVersion) {
    }

    @Operation(summary = "查询角色音色锚点绑定列表")
    @GetMapping("/voice-cast")
    public CommonResult<List<AnimaticAndTimelineService.VoiceCastView>> listVoiceCasts(
            @PathVariable Long projectId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(timelineService.listVoiceCasts(projectId));
    }

    @Operation(summary = "新增或更新角色音色锚点")
    @PostMapping("/voice-cast")
    public CommonResult<AnimaticAndTimelineService.VoiceCastView> upsertVoiceCast(
            @PathVariable Long projectId,
            @RequestBody AnimaticAndTimelineService.VoiceCastUpsertRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(timelineService.upsertVoiceCast(projectId, req, actor.userId()));
    }

    @Operation(summary = "查询分镜台词音频与实测时长记录")
    @GetMapping("/dialogue-audio")
    public CommonResult<List<AnimaticAndTimelineService.DialogueAudioView>> listDialogueAudios(
            @PathVariable Long projectId,
            @RequestParam(required = false) Long sceneId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(timelineService.listDialogueAudios(projectId, sceneId));
    }

    @Operation(summary = "绑定分镜台词音频或生成占位导轨并回写 FFprobe 实测时长")
    @PostMapping("/dialogue-audio/bind")
    public CommonResult<AnimaticAndTimelineService.DialogueAudioView> bindDialogueAudio(
            @PathVariable Long projectId,
            @RequestBody AnimaticAndTimelineService.DialogueAudioBindRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        boolean humanAction = access.canManageProject(projectId, actor);
        return CommonResult.success(timelineService.bindDialogueAudio(projectId, req, actor, humanAction));
    }

    @Operation(summary = "查询声明式多轨时间线清单列表")
    @GetMapping("/timeline/manifests")
    public CommonResult<List<AnimaticAndTimelineService.TimelineManifestView>> listTimelineManifests(
            @PathVariable Long projectId,
            @RequestParam(required = false) Long episodeId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(timelineService.listTimelineManifests(projectId, episodeId));
    }

    @Operation(summary = "查询单个时间线清单详情")
    @GetMapping("/timeline/manifests/{manifestId}")
    public CommonResult<AnimaticAndTimelineService.TimelineManifestView> getTimelineManifest(
            @PathVariable Long projectId,
            @PathVariable Long manifestId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(timelineService.getTimelineManifest(projectId, manifestId));
    }

    @Operation(summary = "新增或更新声明式多轨粗剪时间线清单")
    @PostMapping("/timeline/manifests")
    public CommonResult<AnimaticAndTimelineService.TimelineManifestView> upsertTimelineManifest(
            @PathVariable Long projectId,
            @RequestBody AnimaticAndTimelineService.TimelineManifestUpsertRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(timelineService.upsertTimelineManifest(projectId, req, actor.userId()));
    }

    @Operation(summary = "真实 FFmpeg 合成 2D Animatic 动态预演并可选发起 ANIMATIC_PRE_VIZ 锁稿")
    @PostMapping("/timeline/animatic/render")
    public CommonResult<AnimaticAndTimelineService.AnimaticRenderResult> renderAnimatic(
            @PathVariable Long projectId,
            @RequestBody AnimaticAndTimelineService.AnimaticRenderRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(timelineService.renderAnimatic(projectId, req, actor));
    }

    @Operation(summary = "查询生视频前置 Animatic 锁稿就绪状态（animaticApproved）")
    @GetMapping("/timeline/pre-video-readiness")
    public CommonResult<AnimaticAndTimelineService.PreVideoReadinessView> getPreVideoReadiness(
            @PathVariable Long projectId,
            @RequestParam(required = false) Long episodeId,
            @RequestParam(required = false) Long sceneId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(timelineService.getPreVideoReadiness(projectId, episodeId, sceneId));
    }

    @Operation(summary = "单镜热替换：在保留音频桥接与时间线拓扑下替换单个分镜成片素材")
    @PostMapping("/timeline/hot-swap")
    public CommonResult<AnimaticAndTimelineService.HotSwapResult> hotSwapShot(
            @PathVariable Long projectId,
            @RequestBody HotSwapRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        boolean humanAction = access.canManageProject(projectId, actor);
        return CommonResult.success(timelineService.refreshShotMediaOnTimeline(
                projectId, req.episodeId(), req.shotId(), req.newMediaId(),
                req.expectedVersion(), actor.userId(), humanAction));
    }

    @Operation(summary = "真实 FFmpeg 渲染多轨粗剪成片并生成总时间码映射表")
    @PostMapping("/timeline/rough-cut/render")
    public CommonResult<AnimaticAndTimelineService.RoughCutRenderResult> renderRoughCut(
            @PathVariable Long projectId,
            @RequestBody AnimaticAndTimelineService.RoughCutRenderRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(timelineService.renderRoughCut(projectId, req, actor));
    }

    @Operation(summary = "根据粗剪总进度条秒数精确反查所属镜头 shotId 与镜内相对时间")
    @GetMapping("/timeline/manifests/{manifestId}/resolve-timecode")
    public CommonResult<AnimaticAndTimelineService.TimecodeResolution> resolveTimecode(
            @PathVariable Long projectId,
            @PathVariable Long manifestId,
            @RequestParam double timecodeSec) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(timelineService.resolveTimecode(projectId, manifestId, timecodeSec));
    }
}

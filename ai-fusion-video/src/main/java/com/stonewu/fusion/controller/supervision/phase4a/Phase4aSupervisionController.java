package com.stonewu.fusion.controller.supervision.phase4a;

import com.stonewu.fusion.service.supervision.LocalRenderJobs;
import com.stonewu.fusion.common.CommonResult;
import com.stonewu.fusion.service.canvas.CanvasAccessPolicy;
import com.stonewu.fusion.service.canvas.CanvasActorResolver;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.supervision.phase4a.SubShotSurgeryAndMangaFxService;
import com.stonewu.fusion.service.supervision.phase4a.TurnaroundAnchorAndRefPackerService;
import com.stonewu.fusion.service.supervision.phase4a.VocalProsodyAndAcousticService;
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
 * Phase 4A 独立 REST 控制器：多视角定妆锚点与机位感知参考图装配、L1.5 亚镜头微创与漫剧原生分格动效、
 * 可执行对白表演谱与声学空间一致性引擎。
 */
@Tag(name = "监督决策 Phase 4A：定妆锚点、亚镜头微创动效与对白声学表演")
@RestController
@RequestMapping("/api/projects/{projectId}/supervision/phase4a")
@RequiredArgsConstructor
public class Phase4aSupervisionController {
    private final CanvasActorResolver actors;
    private final CanvasAccessPolicy access;
    private final TurnaroundAnchorAndRefPackerService anchorService;
    private final SubShotSurgeryAndMangaFxService surgeryFxService;
    private final VocalProsodyAndAcousticService vocalAcousticService;

    // ==================== 4A-1: 多视角定妆锚点矩阵与参考图装配 ====================

    @Operation(summary = "查询多视角定妆锚点矩阵列表")
    @GetMapping("/anchors")
    public CommonResult<List<TurnaroundAnchorAndRefPackerService.AnchorMatrixView>> listAnchors(
            @PathVariable Long projectId,
            @RequestParam(required = false) String targetKind,
            @RequestParam(required = false) Long targetId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(anchorService.listAnchorMatrices(projectId, targetKind, targetId));
    }

    @Operation(summary = "新增或更新多视角定妆锚点矩阵")
    @PostMapping("/anchors")
    public CommonResult<TurnaroundAnchorAndRefPackerService.AnchorMatrixView> upsertAnchor(
            @PathVariable Long projectId,
            @RequestBody TurnaroundAnchorAndRefPackerService.AnchorMatrixUpsertRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        boolean humanAction = access.canManageProject(projectId, actor);
        return CommonResult.success(anchorService.upsertAnchorMatrix(projectId, req, actor.userId(), humanAction));
    }

    @Operation(summary = "执行定妆矩阵多视角完备度门禁校验")
    @PostMapping("/anchors/completeness-gate")
    public CommonResult<TurnaroundAnchorAndRefPackerService.CompletenessGateReport> anchorCompletenessGate(
            @PathVariable Long projectId,
            @RequestBody TurnaroundAnchorAndRefPackerService.CompletenessGateRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        boolean humanAction = access.canManageProject(projectId, actor);
        return CommonResult.success(anchorService.evaluateCompletenessGate(projectId, req, humanAction));
    }

    @Operation(summary = "查询身高比例尺合成板列表")
    @GetMapping("/scale-lineups")
    public CommonResult<List<TurnaroundAnchorAndRefPackerService.ScaleLineupBoardView>> listScaleLineups(
            @PathVariable Long projectId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(anchorService.listScaleLineupBoards(projectId));
    }

    @Operation(summary = "合成真实身高比例尺 PNG 标定板")
    @PostMapping("/scale-lineups/compose")
    public CommonResult<TurnaroundAnchorAndRefPackerService.ScaleLineupBoardView> composeScaleLineup(
            @PathVariable Long projectId,
            @RequestBody TurnaroundAnchorAndRefPackerService.ScaleLineupComposeRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        boolean humanAction = access.canManageProject(projectId, actor);
        return CommonResult.success(anchorService.composeScaleLineupBoard(projectId, req, actor, humanAction));
    }

    @Operation(summary = "按机位方位角优选参考槽位并合成实拍级首尾锚定板")
    @PostMapping("/ref-packs/compile")
    public CommonResult<TurnaroundAnchorAndRefPackerService.ShotReferencePackView> compileRefPack(
            @PathVariable Long projectId,
            @RequestBody TurnaroundAnchorAndRefPackerService.RefPackCompileRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        boolean humanAction = access.canManageProject(projectId, actor);
        return CommonResult.success(anchorService.compileViewAwareRefPack(projectId, req, actor, humanAction));
    }

    @Operation(summary = "查询镜头机位感知参考图装配包")
    @GetMapping("/ref-packs/{shotId}")
    public CommonResult<TurnaroundAnchorAndRefPackerService.ShotReferencePackView> getRefPack(
            @PathVariable Long projectId,
            @PathVariable Long shotId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(anchorService.getShotReferencePack(projectId, shotId));
    }

    // ==================== 4A-2: L1.5 亚镜头微创与漫剧原生分格动效 ====================

    @Operation(summary = "查询 L1.5 亚镜头微创手术计划列表")
    @GetMapping("/surgery/plans")
    public CommonResult<List<SubShotSurgeryAndMangaFxService.SurgeryPlanView>> listSurgeryPlans(
            @PathVariable Long projectId,
            @RequestParam(required = false) Long shotId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(surgeryFxService.listSurgeryPlans(projectId, shotId));
    }

    @Operation(summary = "创建 L1.5 亚镜头手术计划并提取续接首帧锚点 PNG")
    @PostMapping("/surgery/plans")
    public CommonResult<SubShotSurgeryAndMangaFxService.SurgeryPlanView> createSurgeryPlan(
            @PathVariable Long projectId,
            @RequestBody SubShotSurgeryAndMangaFxService.SurgeryPlanCreateRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        boolean humanAction = access.canManageProject(projectId, actor);
        return CommonResult.success(surgeryFxService.createSurgeryPlan(projectId, req, actor, humanAction));
    }

    @Operation(summary = "执行真实 FFmpeg 亚镜头断点续接缝合")
    @PostMapping("/surgery/plans/{planId}/splice")
    public CommonResult<SubShotSurgeryAndMangaFxService.SurgeryPlanView> executeSurgerySplice(
            @PathVariable Long projectId,
            @PathVariable Long planId,
            @RequestBody(required = false) SubShotSurgeryAndMangaFxService.SurgerySpliceRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        boolean humanAction = access.canManageProject(projectId, actor);
        return CommonResult.success(surgeryFxService.executeSurgerySplice(projectId, planId, req, actor, humanAction));
    }

    @Operation(summary = "查询镜头漫剧原生分格与动效合成层配置")
    @GetMapping("/manga-fx/{shotId}")
    public CommonResult<SubShotSurgeryAndMangaFxService.MangaFxSpecView> getMangaFxSpec(
            @PathVariable Long projectId,
            @PathVariable Long shotId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(surgeryFxService.getMangaFxSpec(projectId, shotId));
    }

    @Operation(summary = "新增或更新镜头漫剧原生分格与动效合成层配置")
    @PostMapping("/manga-fx")
    public CommonResult<SubShotSurgeryAndMangaFxService.MangaFxSpecView> upsertMangaFxSpec(
            @PathVariable Long projectId,
            @RequestBody SubShotSurgeryAndMangaFxService.MangaFxSpecUpsertRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        boolean humanAction = access.canManageProject(projectId, actor);
        return CommonResult.success(surgeryFxService.upsertMangaFxSpec(projectId, req, actor.userId(), humanAction));
    }

    @Operation(summary = "渲染漫剧原生分格、速度线、花字与冲击闪帧震屏成片")
    @PostMapping("/manga-fx/render")
    public CommonResult<SubShotSurgeryAndMangaFxService.MangaFxSpecView> renderMangaFx(
            @PathVariable Long projectId,
            @RequestBody SubShotSurgeryAndMangaFxService.MangaFxRenderRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        boolean humanAction = access.canManageProject(projectId, actor);
        return CommonResult.success(surgeryFxService.renderMangaFx(projectId, req, actor, humanAction));
    }

    // ==================== 4A-3: 对白表演谱、声学空间与 Table Read ====================

    @Operation(summary = "查询对白表演谱列表")
    @GetMapping("/vocal/scores")
    public CommonResult<List<VocalProsodyAndAcousticService.VocalActingScoreView>> listVocalScores(
            @PathVariable Long projectId,
            @RequestParam(required = false) Long episodeId,
            @RequestParam(required = false) Long shotId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(vocalAcousticService.listVocalScores(projectId, episodeId, shotId));
    }

    @Operation(summary = "新增或更新对白表演谱")
    @PostMapping("/vocal/scores")
    public CommonResult<VocalProsodyAndAcousticService.VocalActingScoreView> upsertVocalScore(
            @PathVariable Long projectId,
            @RequestBody VocalProsodyAndAcousticService.VocalActingScoreUpsertRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        boolean humanAction = access.canManageProject(projectId, actor);
        return CommonResult.success(vocalAcousticService.upsertVocalActingScore(projectId, req, actor.userId(), humanAction));
    }

    @Operation(summary = "执行真实 PCM 音画情绪能量对齐门禁检测")
    @PostMapping("/vocal/prosody-gate")
    public CommonResult<VocalProsodyAndAcousticService.ProsodyGateReport> prosodyEmotionGate(
            @PathVariable Long projectId,
            @RequestBody VocalProsodyAndAcousticService.ProsodyGateRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(vocalAcousticService.evaluateProsodyEmotionGate(projectId, req, actor));
    }

    @Operation(summary = "查询场次声学空间配置列表")
    @GetMapping("/acoustics/rigs")
    public CommonResult<List<VocalProsodyAndAcousticService.SceneAcousticRigView>> listAcousticRigs(
            @PathVariable Long projectId,
            @RequestParam(required = false) Long sceneId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(vocalAcousticService.listSceneAcousticRigs(projectId, sceneId));
    }

    @Operation(summary = "新增或更新场次声学空间配置")
    @PostMapping("/acoustics/rigs")
    public CommonResult<VocalProsodyAndAcousticService.SceneAcousticRigView> upsertAcousticRig(
            @PathVariable Long projectId,
            @RequestBody VocalProsodyAndAcousticService.SceneAcousticRigUpsertRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        boolean humanAction = access.canManageProject(projectId, actor);
        return CommonResult.success(vocalAcousticService.upsertSceneAcousticRig(projectId, req, actor.userId(), humanAction));
    }

    @Operation(summary = "渲染整集声学滤波与抢白接力 Table Read 音轨与轻量预览")
    @PostMapping("/table-read/render")
    public CommonResult<LocalRenderJobs.Status> renderTableRead(
            @PathVariable Long projectId,
            @RequestBody VocalProsodyAndAcousticService.TableReadRenderRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        boolean humanAction = access.canManageProject(projectId, actor);
        return CommonResult.success(vocalAcousticService.renderTableRead(projectId, req, actor, humanAction));
    }

    @Operation(summary = "查询单集 Table Read 会话")
    @GetMapping("/table-read/{episodeId}")
    public CommonResult<VocalProsodyAndAcousticService.TableReadSessionView> getTableRead(
            @PathVariable Long projectId,
            @PathVariable Long episodeId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(vocalAcousticService.getTableRead(projectId, episodeId));
    }

    @Operation(summary = "人类总导演审批锁定或查询单集 Table Read 节奏")
    @PostMapping("/table-read/approve")
    public CommonResult<VocalProsodyAndAcousticService.TableReadSessionView> approveTableRead(
            @PathVariable Long projectId,
            @RequestBody VocalProsodyAndAcousticService.TableReadActionRequest req) {
        CanvasActor actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        boolean humanAction = access.canManageProject(projectId, actor);
        return CommonResult.success(vocalAcousticService.approveOrGetTableRead(projectId, req, actor.userId(), humanAction));
    }
}

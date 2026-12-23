package com.stonewu.fusion.controller.supervision.phase5a;

import com.stonewu.fusion.common.CommonResult;
import com.stonewu.fusion.controller.supervision.SupervisionExceptionHandler;
import com.stonewu.fusion.dto.supervision.phase5a.Phase5aContracts.*;
import com.stonewu.fusion.entity.supervision.phase5a.ActionSequenceStripEntity;
import com.stonewu.fusion.entity.supervision.phase5a.RunDeltaReviewPacketEntity;
import com.stonewu.fusion.service.canvas.CanvasAccessPolicy;
import com.stonewu.fusion.service.canvas.CanvasActorResolver;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.phase5a.DeltaReviewAndProviderGatewayService;
import com.stonewu.fusion.service.supervision.phase5a.ExecutableScriptIrAndBudgetGateService;
import com.stonewu.fusion.service.supervision.phase5a.KinematicActionAndHitStopService;

import lombok.RequiredArgsConstructor;

import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.util.Map;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/projects/{projectId}/supervision/phase5a")
public class Phase5aSupervisionController {
    private final SupervisionExceptionHandler exceptions;
    private final CanvasActorResolver actors;
    private final CanvasAccessPolicy access;
    private final ExecutableScriptIrAndBudgetGateService scripts;
    private final KinematicActionAndHitStopService actions;
    private final DeltaReviewAndProviderGatewayService service;

    @PostMapping("/script-ir/compile-and-gate")
    public CommonResult<ScriptResult> compileAndGate(
            @PathVariable Long projectId, @RequestBody Compile req) {
        var actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(scripts.compileAndGate(projectId, req, actor.userId(), access.canManageProject(projectId, actor)));
    }

    @PostMapping("/script-ir/lock-and-derive")
    public CommonResult<ScriptResult> lockAndDeriveScriptIr(
            @PathVariable Long projectId, @RequestBody Lock req) {
        var actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(scripts.lockAndDeriveScriptIr(projectId, req, actor.userId(), access.canManageProject(projectId, actor)));
    }

    @PostMapping("/action-sequence/upsert-and-gate")
    public CommonResult<ActionSequenceStripEntity> upsertAndGate(
            @PathVariable Long projectId, @RequestBody Sequence req) {
        var actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(actions.upsertAndGate(projectId, req, access.canManageProject(projectId, actor)));
    }

    @PostMapping("/action-hitstop/render")
    public CommonResult<ActionSequenceStripEntity> renderActionHitStop(
            @PathVariable Long projectId, @RequestBody Render req) {
        var actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(actions.renderActionHitStop(projectId, req, actor, access.canManageProject(projectId, actor)));
    }

    @PostMapping("/run/delta-review/compile")
    public CommonResult<RunDeltaReviewPacketEntity> compileDeltaReview(
            @PathVariable Long projectId, @RequestBody Review req) {
        var actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(service.compileDeltaReview(projectId, req, actor.userId(), access.canManageProject(projectId, actor)));
    }

    @PostMapping("/provider-gateway/execute-or-record")
    public CommonResult<Health> executeOrRecord(
            @PathVariable Long projectId, @RequestBody Gateway req) {
        var actor = actors.current();
        access.requireProjectEditor(projectId, actor);
        return CommonResult.success(service.executeOrRecord(projectId, req, actor));
    }

    @GetMapping("/script-ir/{episodeId}")
    public CommonResult<ScriptResult> loadScript(@PathVariable Long projectId, @PathVariable Long episodeId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(scripts.loadScript(projectId, episodeId));
    }

    @GetMapping("/overview")
    public CommonResult<Overview> overview(@PathVariable Long projectId) {
        access.requireProject(projectId, actors.current());
        return CommonResult.success(service.overview(projectId));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    public ResponseEntity<CommonResult<Map<String, Object>>> invalidRequest() {
        return exceptions.handleSupervisionException(new SupervisionException(
                400, "BAD_REQUEST", "请检查参数格式和数值范围", Map.of()));
    }
}

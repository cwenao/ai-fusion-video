package com.stonewu.fusion.service.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.dto.supervision.phase5a.Phase5aContracts.*;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.mcp.McpProjectCredentials.ProjectGrant;
import com.stonewu.fusion.service.supervision.IdempotencyLedgerService.LedgerResult;
import com.stonewu.fusion.service.supervision.IdempotencyLedgerService;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.phase5a.DeltaReviewAndProviderGatewayService;
import com.stonewu.fusion.service.supervision.phase5a.ExecutableScriptIrAndBudgetGateService;
import com.stonewu.fusion.service.supervision.phase5a.KinematicActionAndHitStopService;

import lombok.RequiredArgsConstructor;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.project-mcp.enabled", havingValue = "true")
class McpProjectPhase5aSupervision {
    private final ExecutableScriptIrAndBudgetGateService scripts;
    private final KinematicActionAndHitStopService actions;
    private final DeltaReviewAndProviderGatewayService service;
    private final IdempotencyLedgerService ledger;
    private final CanvasJson json;
    private final ObjectMapper mapper;

    ObjectNode execute(McpProjectTool tool, ProjectGrant grant, ObjectNode args) {
        long projectId = grant.projectId();
        if (tool == McpProjectTool.PHASE5A_OVERVIEW_GET) {
            return json.object(service.overview(projectId));
        }
        var actor = grant.actor();
        String requestId = args.path("requestId").asText();
        var input = args.deepCopy();
        input.remove(List.of("projectId", "requestId", "holderId", "dispatchId", "overrideToken"));
        var execution = ledger.executeIdempotent(projectId, actor.userId(), tool.toolName(), requestId, input, () -> {
            Object result = switch (tool) {
                case SCRIPT_IR_COMPILE_AND_GATE ->
                        scripts.compileAndGate(projectId, read(input, Compile.class), actor, false);
                case SCRIPT_IR_LOCK_AND_DERIVE ->
                        scripts.lockAndDeriveScriptIr(projectId, read(input, Lock.class), actor.userId(), false);
                case ACTION_SEQUENCE_UPSERT_AND_GATE ->
                        actions.upsertAndGate(projectId, read(input, Sequence.class), false);
                case ACTION_HITSTOP_RENDER ->
                        actions.renderActionHitStop(projectId, read(input, Render.class), actor, false);
                case RUN_DELTA_REVIEW_COMPILE ->
                        service.compileDeltaReview(projectId, read(input, Review.class), actor.userId(), false);
                case PROVIDER_GATEWAY_EXECUTE_OR_RECORD ->
                        service.executeOrRecord(projectId, read(input, Gateway.class), actor);
                default -> throw new IllegalArgumentException(tool.name());
            };
            return new LedgerResult(requestId, json.object(result), false);
        });
        return execution.receipt().deepCopy().put("replayed", execution.replayed());
    }

    private <T> T read(ObjectNode input, Class<T> type) {
        try {
            return mapper.convertValue(input, type);
        } catch (IllegalArgumentException invalid) {
            throw new SupervisionException(400, "BAD_REQUEST", "请核对编号和请求参数", Map.of());
        }
    }
}

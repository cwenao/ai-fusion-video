package com.stonewu.fusion.service.mcp;

import com.stonewu.fusion.service.supervision.DirectorAuditLog;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.mapper.project.McpProjectCredentialMapper;
import com.stonewu.fusion.repository.ai.AgentRunRepository;
import com.stonewu.fusion.repository.media.MediaResourceRepository;
import com.stonewu.fusion.repository.resource.AssetReadRepository;
import com.stonewu.fusion.repository.resource.ResourceReadRepository;
import com.stonewu.fusion.repository.resource.StoryboardReadRepository;
import com.stonewu.fusion.security.McpProjectSecurity;
import com.stonewu.fusion.service.ai.agentscope.AgentScopePipelineRunService;
import com.stonewu.fusion.service.canvas.CanvasAccessPolicy;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.canvas.run.mcp.CanvasMcpSchemas;
import com.stonewu.fusion.service.mcp.McpProjectCredentials.Grant;
import com.stonewu.fusion.service.media.MediaAccessPolicy;
import com.stonewu.fusion.service.media.MediaIntakeService;
import com.stonewu.fusion.service.resource.ResourceCommandService;
import com.stonewu.fusion.service.resource.ResourceQueryService;
import com.stonewu.fusion.service.resource.StoryboardResourceQueryService;
import com.stonewu.fusion.service.storyboard.VideoEditGuard;
import com.stonewu.fusion.service.storyboard.retake.StoryboardRetakes;
import com.stonewu.fusion.service.supervision.IdempotencyLedgerService;
import com.stonewu.fusion.service.supervision.phase2b.ProductionRunRuntimeService;
import com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService;
import com.stonewu.fusion.service.supervision.phase2b.ShotRecipeFlywheelService;
import com.stonewu.fusion.service.supervision.phase2b.SurgicalRepairRouterService;
import com.stonewu.fusion.service.supervision.phase2b.TrajectoryLedgerService;
import com.stonewu.fusion.service.supervision.phase2b.VariantTournamentService;
import com.stonewu.fusion.service.system.SystemConfigService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 验证 Phase 2B 新增的 19 个 Fusion MCP 工具注册、只读权限拦截与协议路由。
 */
class McpProjectPhase2bSupervisionTests {
    private static final long PROJECT = 22L;
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final CanvasJson json = new CanvasJson(mapper);
    private final CanvasActor actor = new CanvasActor(9L, 3L);
    private final Grant writer = new Grant("writer", PROJECT, actor, McpProjectCredentials.READ_WRITE);
    private final Grant reader = new Grant("reader", PROJECT, actor, McpProjectCredentials.READ);

    private final VariantTournamentService tournamentService = mock(VariantTournamentService.class);
    private final SurgicalRepairRouterService repairRouterService = mock(SurgicalRepairRouterService.class);
    private final ProductionRunRuntimeService runRuntimeService = mock(ProductionRunRuntimeService.class);
    private final ReactiveEventOutboxService eventOutboxService = mock(ReactiveEventOutboxService.class);
    private final TrajectoryLedgerService trajectoryLedgerService = mock(TrajectoryLedgerService.class);
    private final ShotRecipeFlywheelService recipeFlywheelService = mock(ShotRecipeFlywheelService.class);
    private final IdempotencyLedgerService idempotencyLedger = mock(IdempotencyLedgerService.class);
    private final McpProjectEndpoint endpoint;

    McpProjectPhase2bSupervisionTests() {
        var schemas = new McpProjectToolSchemas(new CanvasMcpSchemas(), json);
        var credentials = new McpProjectCredentials(mock(McpProjectCredentialMapper.class), mock(CanvasAccessPolicy.class));
        var media = new McpProjectMedia(mock(MediaResourceRepository.class), mock(MediaAccessPolicy.class),
                mock(MediaIntakeService.class), credentials, json, mock(SystemConfigService.class));
        var resources = mock(ResourceQueryService.class);
        var videos = new McpProjectVideos(resources, mock(StoryboardReadRepository.class), media,
                mock(StoryboardResourceQueryService.class), json, mock(VideoEditGuard.class));
        var generation = new McpProjectGeneration(mock(AgentScopePipelineRunService.class), mock(AgentRunRepository.class),
                resources, videos, json);
        var projects = new McpProjectResources(mock(ResourceReadRepository.class), mock(StoryboardReadRepository.class),
                mock(AssetReadRepository.class), resources, schemas, media, json);
        var phase2b = new McpProjectPhase2bSupervision(
                tournamentService, repairRouterService, runRuntimeService, eventOutboxService,
                trajectoryLedgerService, recipeFlywheelService, idempotencyLedger, json);
        var tools = new McpProjectTools(credentials, schemas, projects, media, generation, videos,
                mock(StoryboardRetakes.class), mock(ResourceCommandService.class), json,
                mock(McpProjectProduction.class), mock(McpProjectSupervision.class), phase2b);
        endpoint = new McpProjectEndpoint(tools, schemas, mock(DirectorAuditLog.class));
    }

    @AfterEach
    void tearDown() {
        endpoint.close();
    }

    @Test
    void registersAll19Phase2bToolsAndEnforcesReadOnlyAndSchemaContracts() throws Exception {
        var listed = rpc(writer, "tools/list", Map.of()).path("tools").findValuesAsText("name");
        assertThat(listed).contains(
                "fusion_tournament_create",
                "fusion_tournament_candidate_submit",
                "fusion_tournament_resolve",
                "fusion_budget_pool_status",
                "fusion_repair_annotate_and_compile",
                "fusion_repair_prescription_list",
                "fusion_repair_prescription_ack",
                "fusion_run_create_or_get",
                "fusion_run_stage_advance",
                "fusion_run_bind_reviewer",
                "fusion_event_subscription_upsert",
                "fusion_event_outbox_pull",
                "fusion_event_cursor_ack",
                "fusion_trajectory_record",
                "fusion_trajectory_diff_get",
                "fusion_shot_recipe_distill",
                "fusion_shot_recipe_recommend",
                "fusion_shot_recipe_feedback",
                "fusion_flywheel_metrics_get");

        // 只读凭证调用写工具被拒绝
        var denied = call(reader, "fusion_tournament_create", Map.of(
                "projectId", "22",
                "requestId", "t-ro-1",
                "targetKind", "shot",
                "targetId", "10",
                "anchorType", "ACTION_STORYBOARD",
                "title", "动作分镜赛马"));
        assertThat(denied.at("/ok").asBoolean()).isFalse();
        assertThat(denied.at("/error/code").asText()).isEqualTo("ACCESS_DENIED");

        // 读工具在只读凭证下正常返回
        when(tournamentService.getBudgetPoolStatus(PROJECT)).thenReturn(
                new VariantTournamentService.BudgetPoolStatus(
                        PROJECT, 300, 60, 240, 20.0, 700, 100, 600, 14.3, true, 1000, 160, 1));
        var poolStatus = call(reader, "fusion_budget_pool_status", Map.of("projectId", "22"));
        assertThat(poolStatus.at("/ok").asBoolean()).isTrue();
        assertThat(poolStatus.at("/data/explorationRemaining").asInt()).isEqualTo(240);

        // 非法 maxCandidates=5 触发 Schema 校验拦截
        var badSchema = call(writer, "fusion_tournament_create", Map.of(
                "projectId", "22",
                "requestId", "t-bad-1",
                "targetKind", "shot",
                "targetId", "10",
                "anchorType", "ACTION_STORYBOARD",
                "title", "超路数赛马",
                "maxCandidates", 5));
        assertThat(badSchema.at("/ok").asBoolean()).isFalse();
        assertThat(badSchema.at("/error/code").asText()).isEqualTo("INVALID_ARGUMENT");

        when(recipeFlywheelService.getFlywheelMetrics(PROJECT)).thenReturn(
                new ShotRecipeFlywheelService.FlywheelMetricsView(
                        PROJECT, 3, 75.0, 45.0, Map.of("L1", 2, "L2", 1, "L3", 0),
                        Map.of("L1", 66.7, "L2", 33.3, "L3", 0.0), List.of(), List.of()));
        var flywheel = call(reader, "fusion_flywheel_metrics_get", Map.of("projectId", "22"));
        assertThat(flywheel.at("/ok").asBoolean()).isTrue();
        assertThat(flywheel.at("/data/overallOneShotApprovalRatePct").asDouble()).isEqualTo(75.0);
    }

    private JsonNode call(Grant grant, String name, Map<String, Object> args) throws Exception {
        return rpc(grant, "tools/call", Map.of("name", name, "arguments", args)).path("structuredContent");
    }

    private JsonNode rpc(Grant grant, String method, Map<String, Object> params) throws Exception {
        var req = new MockHttpServletRequest("POST", McpProjectSecurity.ENDPOINT);
        req.setAttribute(McpProjectSecurity.class.getName() + ".grant", grant);
        req.addHeader("Accept", "application/json, text/event-stream");
        req.addHeader("MCP-Protocol-Version", "2025-06-18");
        req.setContentType("application/json; charset=UTF-8");
        req.setContent(mapper.writeValueAsBytes(Map.of("jsonrpc", "2.0", "id", 1, "method", method, "params", params)));
        var resp = new MockHttpServletResponse();
        endpoint.protocol(req, resp);
        assertThat(resp.getStatus()).isEqualTo(200);
        return mapper.readTree(resp.getContentAsByteArray()).path("result");
    }
}

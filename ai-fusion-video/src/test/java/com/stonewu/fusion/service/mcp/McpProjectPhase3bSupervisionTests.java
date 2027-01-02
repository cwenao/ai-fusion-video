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
import com.stonewu.fusion.service.supervision.AestheticMemoryService;
import com.stonewu.fusion.service.supervision.BudgetObservabilityService;
import com.stonewu.fusion.service.supervision.DecisionInboxService;
import com.stonewu.fusion.service.supervision.DeterministicGateService;
import com.stonewu.fusion.service.supervision.IdempotencyLedgerService;
import com.stonewu.fusion.service.supervision.ImpactLineageService;
import com.stonewu.fusion.service.supervision.MediaPrecheckService;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetLeaseService;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService;
import com.stonewu.fusion.service.supervision.phase2a.SeriesBibleService;
import com.stonewu.fusion.service.supervision.phase2a.StoryboardPacingPlannerService;
import com.stonewu.fusion.service.supervision.phase2a.VideoPromptCompilerService;
import com.stonewu.fusion.service.supervision.phase2a.VlmContinuityCriticService;
import com.stonewu.fusion.service.supervision.phase2b.ProductionRunRuntimeService;
import com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService;
import com.stonewu.fusion.service.supervision.phase2b.ShotRecipeFlywheelService;
import com.stonewu.fusion.service.supervision.phase2b.SurgicalRepairRouterService;
import com.stonewu.fusion.service.supervision.phase2b.TrajectoryLedgerService;
import com.stonewu.fusion.service.supervision.phase2b.VariantTournamentService;
import com.stonewu.fusion.service.supervision.phase3b.AutonomyPolicyAndScreeningService;
import com.stonewu.fusion.service.supervision.phase3b.ModelTierCapabilityRouterService;
import com.stonewu.fusion.service.supervision.phase3b.SeasonBatchDagAndCircuitBreakerService;
import com.stonewu.fusion.service.system.SystemConfigService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * 校验 Phase 3B 新增 16 个 Fusion MCP 工具注册完整、无重名、Schema 均可编译且无 localFilePath 注入字段。
 */
class McpProjectPhase3bSupervisionTests {
    private static final long PROJECT = 99L;
    private static final List<String> PHASE3B_TOOLS = List.of(
            "fusion_model_profile_upsert",
            "fusion_model_profile_list",
            "fusion_shot_tier_classify_and_route",
            "fusion_shot_route_report_outcome",
            "fusion_shot_b_tier_25d_render",
            "fusion_autonomy_policy_upsert",
            "fusion_autonomy_gate_evaluate",
            "fusion_taste_calibration_record",
            "fusion_taste_calibration_pack_get",
            "fusion_screening_workspace_get",
            "fusion_season_batch_dry_run",
            "fusion_season_batch_create_and_start",
            "fusion_season_dag_claim_next",
            "fusion_season_dag_node_complete",
            "fusion_season_circuit_trip",
            "fusion_season_circuit_recover");

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final CanvasJson json = new CanvasJson(mapper);
    private final CanvasActor actor = new CanvasActor(7L, 3L);
    private final Grant writer = new Grant("writer", PROJECT, actor, McpProjectCredentials.READ_WRITE);
    private final McpProjectToolSchemas schemas;
    private final McpProjectEndpoint endpoint;

    McpProjectPhase3bSupervisionTests() {
        schemas = new McpProjectToolSchemas(new CanvasMcpSchemas(), json);
        var credentials = new McpProjectCredentials(mock(McpProjectCredentialMapper.class), mock(CanvasAccessPolicy.class));
        var media = new McpProjectMedia(mock(MediaResourceRepository.class), mock(MediaAccessPolicy.class),
                mock(MediaIntakeService.class), credentials, json, mock(SystemConfigService.class));
        var videos = new McpProjectVideos(mock(ResourceQueryService.class), mock(StoryboardReadRepository.class), media,
                mock(StoryboardResourceQueryService.class), json, mock(VideoEditGuard.class));
        var idempotencyLedger = mock(IdempotencyLedgerService.class);
        var generation = new McpProjectGeneration(mock(AgentScopePipelineRunService.class), mock(AgentRunRepository.class),
                mock(ResourceQueryService.class), videos, json, mock(TargetGovernanceService.class),
                mock(TargetLeaseService.class), idempotencyLedger, mock(BudgetObservabilityService.class));
        var projects = new McpProjectResources(mock(ResourceReadRepository.class), mock(StoryboardReadRepository.class),
                mock(AssetReadRepository.class), mock(ResourceQueryService.class), schemas, media, json);
        var supervision = new McpProjectSupervision(
                mock(TargetGovernanceService.class), mock(TargetLeaseService.class), idempotencyLedger,
                mock(DeterministicGateService.class), mock(MediaPrecheckService.class), mock(DecisionInboxService.class),
                mock(ImpactLineageService.class), mock(AestheticMemoryService.class),
                mock(BudgetObservabilityService.class), json);
        var phase2a = new McpProjectPhase2aSupervision(
                mock(SeriesBibleService.class), mock(StoryboardPacingPlannerService.class),
                mock(VideoPromptCompilerService.class), mock(VlmContinuityCriticService.class),
                mock(AnimaticAndTimelineService.class), idempotencyLedger, json);
        var phase2b = new McpProjectPhase2bSupervision(
                mock(VariantTournamentService.class), mock(SurgicalRepairRouterService.class),
                mock(ProductionRunRuntimeService.class), mock(ReactiveEventOutboxService.class),
                mock(TrajectoryLedgerService.class), mock(ShotRecipeFlywheelService.class),
                idempotencyLedger, json);
        var phase3b = new McpProjectPhase3bSupervision(
                mock(ModelTierCapabilityRouterService.class),
                mock(AutonomyPolicyAndScreeningService.class),
                mock(SeasonBatchDagAndCircuitBreakerService.class),
                idempotencyLedger,
                json);
        var tools = new McpProjectTools(credentials, schemas, projects, media, generation, videos,
                mock(StoryboardRetakes.class), mock(ResourceCommandService.class), json,
                mock(McpProjectProduction.class), supervision, phase2a, phase2b, phase3b);
        endpoint = new McpProjectEndpoint(tools, schemas, mock(DirectorAuditLog.class));
    }

    @AfterEach
    void tearDown() {
        endpoint.close();
    }

    @Test
    void registersAll16Phase3bToolsWithValidSchemasAndNoHostPaths() throws Exception {
        var req = new MockHttpServletRequest("POST", McpProjectSecurity.ENDPOINT);
        req.setAttribute(McpProjectSecurity.class.getName() + ".grant", writer);
        req.addHeader("Accept", "application/json, text/event-stream");
        req.addHeader("MCP-Protocol-Version", "2025-06-18");
        req.setContentType("application/json; charset=UTF-8");
        req.setContent(mapper.writeValueAsBytes(Map.of("jsonrpc", "2.0", "id", 1, "method", "tools/list", "params", Map.of())));
        var resp = new MockHttpServletResponse();
        endpoint.protocol(req, resp);
        assertThat(resp.getStatus()).isEqualTo(200);

        JsonNode toolsNode = mapper.readTree(resp.getContentAsByteArray()).path("result").path("tools");
        List<String> listedNames = new ArrayList<>();
        for (JsonNode toolNode : toolsNode) {
            listedNames.add(toolNode.path("name").asText());
        }
        Set<String> uniqueNames = new LinkedHashSet<>(listedNames);
        assertThat(uniqueNames).hasSameSizeAs(listedNames);
        assertThat(PHASE3B_TOOLS).hasSize(16);
        assertThat(uniqueNames).containsAll(PHASE3B_TOOLS);

        for (McpProjectTool tool : McpProjectTool.values()) {
            var contract = schemas.contract(tool);
            assertThat(contract).as("Missing schema for %s", tool.toolName()).isNotNull();
            assertThat(contract.wire()).doesNotContain("localFilePath");
        }
    }
}

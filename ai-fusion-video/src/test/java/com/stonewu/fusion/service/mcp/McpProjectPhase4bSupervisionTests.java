package com.stonewu.fusion.service.mcp;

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
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
import com.stonewu.fusion.service.supervision.phase2b.ProductionRunRuntimeService;
import com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService;
import com.stonewu.fusion.service.supervision.phase2b.ShotRecipeFlywheelService;
import com.stonewu.fusion.service.supervision.phase2b.SurgicalRepairRouterService;
import com.stonewu.fusion.service.supervision.phase2b.TrajectoryLedgerService;
import com.stonewu.fusion.service.supervision.phase2b.VariantTournamentService;
import com.stonewu.fusion.service.supervision.phase3a.NarrativeBeatEpistemicService;
import com.stonewu.fusion.service.supervision.phase3a.PerformanceSoundscapeMasteringService;
import com.stonewu.fusion.service.supervision.phase3a.SpatialStageBlockingService;
import com.stonewu.fusion.service.supervision.phase3b.AutonomyPolicyAndScreeningService;
import com.stonewu.fusion.service.supervision.phase3b.ModelTierCapabilityRouterService;
import com.stonewu.fusion.service.supervision.phase3b.SeasonBatchDagAndCircuitBreakerService;
import com.stonewu.fusion.service.supervision.phase4b.AgentWorkbenchAndWorldContinuityService;
import com.stonewu.fusion.service.supervision.phase4b.ExecutiveBriefAndDirectiveService;
import com.stonewu.fusion.service.supervision.phase4b.ReleasePackagerAndRetentionFlywheelService;
import com.stonewu.fusion.service.system.SystemConfigService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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
 * 校验 Phase 4B 16 个新增 Fusion MCP 工具全部注册唯一、Schema 完整且无宿主机路径，
 * 并确认 5 个 Phase 4B Event Outbox 事件类型已同步注册。
 */
class McpProjectPhase4bSupervisionTests {
    private static final long PROJECT = 96L;
    private static final List<String> PHASE4B_TOOLS = List.of(
            "fusion_workbench_checkout",
            "fusion_workbench_commit_stage",
            "fusion_world_state_delta_apply",
            "fusion_world_state_continuity_gate",
            "fusion_golden_drift_evaluate",
            "fusion_dead_end_memory_record_or_list",
            "fusion_executive_brief_generate_or_get",
            "fusion_executive_brief_choose_option",
            "fusion_director_directive_dry_run",
            "fusion_director_directive_execute",
            "fusion_director_directive_list",
            "fusion_release_safe_zone_precheck",
            "fusion_release_bundle_package",
            "fusion_retention_telemetry_ingest",
            "fusion_retention_attribution_analyze",
            "fusion_retention_playbook_recommendations");

    private static final List<String> PHASE4B_EVENTS = List.of(
            Phase2bEventTypes.WORKBENCH_STAGE_COMMITTED,
            Phase2bEventTypes.GOLDEN_DRIFT_CIRCUIT_TRIPPED,
            Phase2bEventTypes.EXECUTIVE_BRIEF_RESOLVED,
            Phase2bEventTypes.DIRECTOR_DIRECTIVE_EXECUTED,
            Phase2bEventTypes.RELEASE_BUNDLE_PACKAGED);

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final CanvasJson json = new CanvasJson(mapper);
    private final CanvasActor actor = new CanvasActor(100L, 1L);
    private final Grant writer = new Grant("p4b-rw", PROJECT, actor, McpProjectCredentials.READ_WRITE);
    private final McpProjectToolSchemas schemas = new McpProjectToolSchemas(new CanvasMcpSchemas(), json);
    private McpProjectEndpoint endpoint;

    @BeforeEach
    void setup() {
        var credentials = new McpProjectCredentials(
                mock(McpProjectCredentialMapper.class), mock(CanvasAccessPolicy.class));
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
        var phase3a = new McpProjectPhase3aSupervision(
                mock(NarrativeBeatEpistemicService.class), mock(SpatialStageBlockingService.class),
                mock(PerformanceSoundscapeMasteringService.class), idempotencyLedger, json);
        var phase3b = new McpProjectPhase3bSupervision(
                mock(ModelTierCapabilityRouterService.class), mock(AutonomyPolicyAndScreeningService.class),
                mock(SeasonBatchDagAndCircuitBreakerService.class), idempotencyLedger, json);
        var phase4b = new McpProjectPhase4bSupervision(
                mock(AgentWorkbenchAndWorldContinuityService.class),
                mock(ExecutiveBriefAndDirectiveService.class),
                mock(ReleasePackagerAndRetentionFlywheelService.class),
                idempotencyLedger,
                json);
        var tools = new McpProjectTools(credentials, schemas, projects, media, generation, videos,
                mock(StoryboardRetakes.class), mock(ResourceCommandService.class), json,
                mock(McpProjectProduction.class), supervision, phase2a, phase2b, phase3a, phase3b, phase4b);
        endpoint = new McpProjectEndpoint(tools, schemas);
    }

    @AfterEach
    void tearDown() {
        endpoint.close();
    }

    @Test
    void registersAll16Phase4bToolsAnd5EventTypesWithValidSchemasAndNoHostPaths() throws Exception {
        var req = new MockHttpServletRequest("POST", McpProjectSecurity.ENDPOINT);
        req.setAttribute(McpProjectSecurity.class.getName() + ".grant", writer);
        req.addHeader("Accept", "application/json, text/event-stream");
        req.addHeader("MCP-Protocol-Version", "2025-06-18");
        req.setContentType("application/json; charset=UTF-8");
        req.setContent(mapper.writeValueAsBytes(
                Map.of("jsonrpc", "2.0", "id", 1, "method", "tools/list", "params", Map.of())));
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
        assertThat(PHASE4B_TOOLS).hasSize(16);
        assertThat(uniqueNames).containsAll(PHASE4B_TOOLS);
        assertThat(uniqueNames).hasSizeGreaterThanOrEqualTo(169);

        for (McpProjectTool tool : McpProjectTool.values()) {
            var contract = schemas.contract(tool);
            assertThat(contract).as("Missing schema for %s", tool.toolName()).isNotNull();
            assertThat(contract.wire()).doesNotContain("localFilePath");
        }

        String pullWire = schemas.contract(McpProjectTool.EVENT_OUTBOX_PULL).wire();
        String subWire = schemas.contract(McpProjectTool.EVENT_SUBSCRIPTION_UPSERT).wire();
        assertThat(Phase2bEventTypes.ALL).containsAll(PHASE4B_EVENTS);
        for (String ev : PHASE4B_EVENTS) {
            assertThat(pullWire).contains("\"" + ev + "\"");
            assertThat(subWire).contains("\"" + ev + "\"");
        }
    }
}

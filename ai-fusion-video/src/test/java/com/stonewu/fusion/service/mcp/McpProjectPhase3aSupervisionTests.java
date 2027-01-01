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
import com.stonewu.fusion.service.supervision.phase3a.NarrativeBeatEpistemicService;
import com.stonewu.fusion.service.supervision.phase3a.PerformanceSoundscapeMasteringService;
import com.stonewu.fusion.service.supervision.phase3a.SpatialStageBlockingService;
import com.stonewu.fusion.service.system.SystemConfigService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 校验 Phase 3A 新增 15 个 Fusion MCP 工具注册、Schema 编译、只读权限拦截与宿主机路径拒绝。
 */
class McpProjectPhase3aSupervisionTests {
    private static final long PROJECT = 93L;
    private static final List<String> PHASE3A_TOOLS = List.of(
            "fusion_narrative_contract_upsert",
            "fusion_narrative_beat_upsert",
            "fusion_foreshadow_ledger_upsert",
            "fusion_epistemic_state_upsert",
            "fusion_narrative_gate_evaluate",
            "fusion_stage_blocking_upsert",
            "fusion_stage_blocking_validate_scene",
            "fusion_stage_keyframe_pair_compose",
            "fusion_stage_blocking_get",
            "fusion_performance_dialogue_route",
            "fusion_performance_lipsync_verify",
            "fusion_soundscape_cue_register",
            "fusion_soundscape_cue_search",
            "fusion_soundscape_mix_plan_upsert",
            "fusion_episode_master_render");

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final CanvasJson json = new CanvasJson(mapper);
    private final CanvasActor actor = new CanvasActor(12L, 3L);
    private final Grant writer = new Grant("writer", PROJECT, actor, McpProjectCredentials.READ_WRITE);
    private final Grant reader = new Grant("reader", PROJECT, actor, McpProjectCredentials.READ);
    private final NarrativeBeatEpistemicService narrativeService = mock(NarrativeBeatEpistemicService.class);
    private final SpatialStageBlockingService stageBlockingService = mock(SpatialStageBlockingService.class);
    private final PerformanceSoundscapeMasteringService soundscapeService = mock(PerformanceSoundscapeMasteringService.class);
    private final McpProjectToolSchemas schemas;
    private final McpProjectEndpoint endpoint;

    McpProjectPhase3aSupervisionTests() {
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
        var phase3a = new McpProjectPhase3aSupervision(
                narrativeService, stageBlockingService, soundscapeService, idempotencyLedger, json);
        var tools = new McpProjectTools(credentials, schemas, projects, media, generation, videos,
                mock(StoryboardRetakes.class), mock(ResourceCommandService.class), json,
                mock(McpProjectProduction.class), supervision, phase2a, phase2b, phase3a);
        endpoint = new McpProjectEndpoint(tools, schemas, mock(DirectorAuditLog.class));
    }

    @AfterEach
    void tearDown() {
        endpoint.close();
    }

    @Test
    void registersAll15Phase3aToolsWithValidSchemasAndNoHostLocalPathField() throws Exception {
        JsonNode listed = rpc(writer, "tools/list", Map.of()).path("tools");
        Set<String> names = new LinkedHashSet<>();
        for (JsonNode n : listed) {
            names.add(n.path("name").asText());
        }
        assertThat(names).containsAll(PHASE3A_TOOLS);
        assertThat(PHASE3A_TOOLS).hasSize(15);

        for (String name : PHASE3A_TOOLS) {
            McpProjectTool tool = McpProjectTool.valueOf(name.substring("fusion_".length()).toUpperCase());
            var contract = schemas.contract(tool);
            assertThat(contract).isNotNull();
            assertThat(contract.wire()).doesNotContain("localFilePath");
        }
    }

    @Test
    void blocksReadOnlyWritesAndHostPathsAndServesReadTools() throws Exception {
        // 只读凭证调用写工具被拒
        JsonNode deniedWrite = rpc(reader, "tools/call", Map.of(
                "name", "fusion_narrative_contract_upsert",
                "arguments", Map.of(
                        "projectId", Long.toString(PROJECT),
                        "requestId", "req-ro-1",
                        "episodeNumber", 1)));
        assertThat(deniedWrite.path("isError").asBoolean()).isTrue();

        // 宿主机路径传入 mediaId 字段被 Schema 正则拦截
        JsonNode badMedia = rpc(writer, "tools/call", Map.of(
                "name", "fusion_stage_keyframe_pair_compose",
                "arguments", Map.of(
                        "projectId", Long.toString(PROJECT),
                        "requestId", "req-bad-path",
                        "shotId", "10",
                        "firstKeyframeMediaId", "/etc/passwd")));
        assertThat(badMedia.path("isError").asBoolean()).isTrue();

        // 只读凭证调用读工具正常返回
        when(narrativeService.evaluateNarrativeGate(eq(PROJECT), eq(1), eq(false)))
                .thenReturn(new NarrativeBeatEpistemicService.NarrativeGateReport(
                        PROJECT, 1, true, 100, 95, 1.2, 12.0, 2, 0, 0, List.of()));
        JsonNode okRead = rpc(reader, "tools/call", Map.of(
                "name", "fusion_narrative_gate_evaluate",
                "arguments", Map.of(
                        "projectId", Long.toString(PROJECT),
                        "episodeNumber", 1)));
        assertThat(okRead.path("isError").asBoolean()).isFalse();
        assertThat(okRead.path("structuredContent").path("data").path("episodeGate").path("gatePassed").asBoolean())
                .isTrue();

        when(soundscapeService.searchSoundscapeCues(eq(PROJECT), any(), any())).thenReturn(List.of());
        JsonNode cueRead = rpc(reader, "tools/call", Map.of(
                "name", "fusion_soundscape_cue_search",
                "arguments", Map.of("projectId", Long.toString(PROJECT), "category", "BGM")));
        assertThat(cueRead.path("isError").asBoolean()).isFalse();
    }

    private JsonNode rpc(Grant grant, String method, Map<String, Object> params) throws Exception {
        var req = new MockHttpServletRequest("POST", McpProjectSecurity.ENDPOINT);
        req.setAttribute(McpProjectSecurity.class.getName() + ".grant", grant);
        req.addHeader("Accept", "application/json, text/event-stream");
        req.addHeader("MCP-Protocol-Version", "2025-06-18");
        req.setContentType("application/json; charset=UTF-8");
        req.setContent(mapper.writeValueAsBytes(Map.of(
                "jsonrpc", "2.0", "id", 1, "method", method, "params", params)));
        var resp = new MockHttpServletResponse();
        endpoint.protocol(req, resp);
        assertThat(resp.getStatus()).isEqualTo(200);
        return mapper.readTree(resp.getContentAsByteArray()).path("result");
    }
}

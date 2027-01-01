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
import com.stonewu.fusion.service.supervision.phase3b.AutonomyPolicyAndScreeningService;
import com.stonewu.fusion.service.supervision.phase3b.ModelTierCapabilityRouterService;
import com.stonewu.fusion.service.supervision.phase3b.SeasonBatchDagAndCircuitBreakerService;
import com.stonewu.fusion.service.supervision.phase4a.SubShotSurgeryAndMangaFxService;
import com.stonewu.fusion.service.supervision.phase4a.TurnaroundAnchorAndRefPackerService;
import com.stonewu.fusion.service.supervision.phase4a.VocalProsodyAndAcousticService;
import com.stonewu.fusion.service.system.SystemConfigService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Phase 4A 15 个 Fusion MCP 工具 Schema 合法性、零宿主机路径暴露、只读凭证拦截及 RPC 调用契约测试。
 */
class McpProjectPhase4aSupervisionTests {
    private static final long PROJECT = 404L;

    private static final List<String> PHASE4A_TOOLS = List.of(
            "fusion_anchor_matrix_upsert",
            "fusion_anchor_matrix_completeness_gate",
            "fusion_scale_lineup_compose",
            "fusion_view_aware_ref_pack_compile",
            "fusion_view_aware_ref_pack_get",
            "fusion_subshot_surgery_plan_create",
            "fusion_subshot_surgery_splice_execute",
            "fusion_manga_fx_spec_upsert",
            "fusion_manga_fx_render",
            "fusion_manga_fx_spec_get",
            "fusion_vocal_acting_score_upsert",
            "fusion_scene_acoustic_rig_upsert",
            "fusion_vocal_prosody_emotion_gate",
            "fusion_table_read_render",
            "fusion_table_read_approve_or_get");

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final CanvasJson json = new CanvasJson(mapper);
    private final CanvasActor actor = new CanvasActor(19L, 3L);
    private final Grant writer = new Grant("writer", PROJECT, actor, McpProjectCredentials.READ_WRITE);
    private final Grant reader = new Grant("reader", PROJECT, actor, McpProjectCredentials.READ);
    private final McpProjectToolSchemas schemas;
    private final TurnaroundAnchorAndRefPackerService anchorService = mock(TurnaroundAnchorAndRefPackerService.class);
    private final SubShotSurgeryAndMangaFxService surgeryFxService = mock(SubShotSurgeryAndMangaFxService.class);
    private final VocalProsodyAndAcousticService vocalService = mock(VocalProsodyAndAcousticService.class);
    private final IdempotencyLedgerService idempotencyLedger = mock(IdempotencyLedgerService.class);
    private final McpProjectEndpoint endpoint;

    McpProjectPhase4aSupervisionTests() {
        schemas = new McpProjectToolSchemas(new CanvasMcpSchemas(), json);
        var credentials = new McpProjectCredentials(mock(McpProjectCredentialMapper.class), mock(CanvasAccessPolicy.class));
        var media = new McpProjectMedia(mock(MediaResourceRepository.class), mock(MediaAccessPolicy.class),
                mock(MediaIntakeService.class), credentials, json, mock(SystemConfigService.class));
        var videos = new McpProjectVideos(mock(ResourceQueryService.class), mock(StoryboardReadRepository.class), media,
                mock(StoryboardResourceQueryService.class), json, mock(VideoEditGuard.class));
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
        var phase4a = new McpProjectPhase4aSupervision(
                anchorService, surgeryFxService, vocalService, idempotencyLedger, json);
        var tools = new McpProjectTools(credentials, schemas, projects, media, generation, videos,
                mock(StoryboardRetakes.class), mock(ResourceCommandService.class), json,
                mock(McpProjectProduction.class), supervision, phase2a, phase2b, phase3a, phase3b, phase4a);
        endpoint = new McpProjectEndpoint(tools, schemas, mock(DirectorAuditLog.class));
    }

    @AfterEach
    void cleanup() {
        endpoint.close();
    }

    @Test
    void exposes15Phase4aToolsWithoutLocalFilePathAndBlocksReadOnlyWrites() throws Exception {
        assertThat(PHASE4A_TOOLS).hasSize(15);

        JsonNode listResp = rpc(writer, "tools/list", Map.of());
        Set<String> names = new LinkedHashSet<>();
        for (JsonNode n : listResp.at("/result/tools")) {
            names.add(n.path("name").asText());
            assertThat(n.toString()).doesNotContain("localFilePath");
        }
        assertThat(names).containsAll(PHASE4A_TOOLS);

        // 只读凭证调用写工具（含 table_read_approve_or_get）必须拒绝
        JsonNode deniedWrite = rpc(reader, "tools/call", Map.of(
                "name", "fusion_table_read_approve_or_get",
                "arguments", Map.of("projectId", String.valueOf(PROJECT), "requestId", "ro-1",
                        "episodeId", "1", "action", "APPROVE")));
        assertThat(deniedWrite.at("/result/isError").asBoolean()).isTrue();

        // [P1-1] ANCHOR_MATRIX_COMPLETENESS_GATE 已修正为 write=true：只读凭证必须拦截，且 schema 含租约/覆写字段
        JsonNode deniedGate = rpc(reader, "tools/call", Map.of(
                "name", "fusion_anchor_matrix_completeness_gate",
                "arguments", Map.of("projectId", String.valueOf(PROJECT), "requestId", "ro-gate-1",
                        "targetKind", "CHARACTER_VARIANT", "targetId", "1")));
        assertThat(deniedGate.at("/result/isError").asBoolean()).isTrue();
        assertThat(schemas.contract(McpProjectTool.ANCHOR_MATRIX_COMPLETENESS_GATE).wire())
                .contains("\"holderId\"")
                .contains("\"dispatchId\"")
                .contains("\"overrideToken\"")
                .contains("\"requestId\"");

        // 读写凭证携带 requestId 可正常执行并传入 humanAction=false
        when(idempotencyLedger.executeIdempotent(
                eq(PROJECT),
                eq(actor.userId()),
                eq("fusion_anchor_matrix_completeness_gate"),
                any(),
                any(),
                any()))
                .thenAnswer(inv -> {
                    Supplier<IdempotencyLedgerService.LedgerResult> action = inv.getArgument(5);
                    return action.get();
                });
        when(anchorService.evaluateCompletenessGate(eq(PROJECT), any(), eq(false)))
                .thenReturn(new TurnaroundAnchorAndRefPackerService.CompletenessGateReport(
                        PROJECT, "CHARACTER_VARIANT", 1L, 100, true,
                        List.of("FRONT", "SIDE_3Q", "BACK", "EXPRESSION_GRID"), List.of(), List.of(), "ok"));
        JsonNode gateResp = rpc(writer, "tools/call", Map.of(
                "name", "fusion_anchor_matrix_completeness_gate",
                "arguments", Map.of("projectId", String.valueOf(PROJECT), "requestId", "rw-gate-1",
                        "targetKind", "CHARACTER_VARIANT", "targetId", "1",
                        "holderId", "worker-1", "dispatchId", "disp-1")));
        assertThat(gateResp.at("/result/isError").asBoolean()).isFalse();
        assertThat(gateResp.at("/result/structuredContent/data/gatePassed").asBoolean()).isTrue();
    }

    private JsonNode rpc(Grant grant, String method, Map<String, Object> params) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", McpProjectSecurity.ENDPOINT);
        request.setContentType("application/json; charset=UTF-8");
        request.addHeader("Accept", "application/json, text/event-stream");
        request.addHeader("MCP-Protocol-Version", "2025-06-18");
        request.setAttribute(McpProjectSecurity.class.getName() + ".grant", grant);
        request.setContent(mapper.writeValueAsBytes(Map.of(
                "jsonrpc", "2.0", "id", "p4a-1", "method", method, "params", params)));
        MockHttpServletResponse response = new MockHttpServletResponse();
        endpoint.protocol(request, response);
        assertThat(response.getStatus()).isEqualTo(200);
        return mapper.readTree(response.getContentAsByteArray());
    }
}

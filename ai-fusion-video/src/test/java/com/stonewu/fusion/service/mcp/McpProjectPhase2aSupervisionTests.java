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
import com.stonewu.fusion.service.system.SystemConfigService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 验证 Phase 2A 新增的 15 个 Fusion MCP 工具注册、只读凭证拦截与宿主机路径安全边界。
 */
class McpProjectPhase2aSupervisionTests {
    private static final long PROJECT = 19L;
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final CanvasJson json = new CanvasJson(mapper);
    private final CanvasActor actor = new CanvasActor(8L, 3L);
    private final Grant writer = new Grant("writer", PROJECT, actor, McpProjectCredentials.READ_WRITE);
    private final Grant reader = new Grant("reader", PROJECT, actor, McpProjectCredentials.READ);

    private final SeriesBibleService bibleService = mock(SeriesBibleService.class);
    private final StoryboardPacingPlannerService pacingPlanner = mock(StoryboardPacingPlannerService.class);
    private final VideoPromptCompilerService promptCompiler = mock(VideoPromptCompilerService.class);
    private final VlmContinuityCriticService vlmCriticService = mock(VlmContinuityCriticService.class);
    private final AnimaticAndTimelineService timelineService = mock(AnimaticAndTimelineService.class);
    private final IdempotencyLedgerService idempotencyLedger = mock(IdempotencyLedgerService.class);
    private final McpProjectEndpoint endpoint;

    McpProjectPhase2aSupervisionTests() {
        var schemas = new McpProjectToolSchemas(new CanvasMcpSchemas(), json);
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
                bibleService, pacingPlanner, promptCompiler, vlmCriticService, timelineService, idempotencyLedger, json);
        var tools = new McpProjectTools(credentials, schemas, projects, media, generation, videos,
                mock(StoryboardRetakes.class), mock(ResourceCommandService.class), json,
                mock(McpProjectProduction.class), supervision, phase2a);
        endpoint = new McpProjectEndpoint(tools, schemas, mock(DirectorAuditLog.class));
    }

    @AfterEach
    void closeEndpoint() {
        endpoint.close();
    }

    @Test
    void registersAll15Phase2aToolsAndBlocksHostPathAndReadOnlyWrites() throws Exception {
        var listed = rpc(writer, "tools/list", Map.of()).path("tools").findValuesAsText("name");
        assertThat(listed).contains(
                "fusion_bible_variant_upsert",
                "fusion_bible_scene_rig_upsert",
                "fusion_context_pack_get",
                "fusion_shot_plan_validate",
                "fusion_video_prompt_compile",
                "fusion_video_prompt_completeness_gate",
                "fusion_vlm_critic_evaluate",
                "fusion_vlm_critic_get",
                "fusion_voice_cast_upsert",
                "fusion_dialogue_audio_bind",
                "fusion_animatic_render",
                "fusion_timeline_manifest_upsert",
                "fusion_timeline_hot_swap_shot",
                "fusion_timeline_render_rough_cut",
                "fusion_timeline_resolve_timecode");

        // 只读凭证调用写工具被拒
        var denied = call(reader, "fusion_bible_variant_upsert", Map.of(
                "projectId", String.valueOf(PROJECT),
                "requestId", "ro-1",
                "characterAssetId", "101",
                "variantCode", "battle_damaged",
                "appearanceTraits", "黑短发湿透"));
        assertThat(denied.at("/ok").asBoolean()).isFalse();
        assertThat(denied.at("/error/code").asText()).isEqualTo("ACCESS_DENIED");

        // 禁止在 VLM 预审工具注入宿主机 localFilePath
        var hostPathBlocked = call(writer, "fusion_vlm_critic_evaluate", Map.of(
                "projectId", String.valueOf(PROJECT),
                "requestId", "vlm-host-1",
                "targetKind", "shot",
                "targetId", "301",
                "mediaResourceId", "11111111-1111-4111-8111-111111111111",
                "localFilePath", "/etc/passwd"));
        assertThat(hostPathBlocked.at("/ok").asBoolean()).isFalse();
        assertThat(hostPathBlocked.at("/error/code").asText()).isEqualTo("INVALID_ARGUMENT");
    }

    @Test
    void executesReadToolsOverJsonRpc() throws Exception {
        when(timelineService.resolveTimecode(eq(PROJECT), eq(77L), eq(4.2))).thenReturn(
                new AnimaticAndTimelineService.TimecodeResolution(
                        77L, 4.2, true, 1, 302L, "1-2", 201L, 3.0, 6.5, 1.2,
                        "TAIL_TO_HEAD_FRAME", "11111111-1111-4111-8111-111111111111"));

        var res = call(reader, "fusion_timeline_resolve_timecode", Map.of(
                "projectId", String.valueOf(PROJECT),
                "manifestId", "77",
                "timecodeSec", 4.2));
        assertThat(res.at("/ok").asBoolean()).isTrue();
        assertThat(res.at("/data/shotId").asLong()).isEqualTo(302L);
        assertThat(res.at("/data/relativeOffsetSec").asDouble()).isEqualTo(1.2);

        when(promptCompiler.evaluateCompletenessGate(eq(PROJECT), any())).thenReturn(
                new VideoPromptCompilerService.CompletenessGateReport(
                        PROJECT, 302L, 96, 85, true, Map.of("atomicActionArc", 16),
                        List.of(), List.of(), List.of(), List.of()));
        var gate = call(reader, "fusion_video_prompt_completeness_gate", Map.of(
                "projectId", String.valueOf(PROJECT),
                "shotId", "302"));
        assertThat(gate.at("/ok").asBoolean()).isTrue();
        assertThat(gate.at("/data/passed").asBoolean()).isTrue();
        assertThat(gate.at("/data/completenessScore").asInt()).isEqualTo(96);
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

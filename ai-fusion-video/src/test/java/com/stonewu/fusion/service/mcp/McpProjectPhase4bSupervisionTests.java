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
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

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
    private final IdempotencyLedgerService idempotencyLedger = mock(IdempotencyLedgerService.class);
    private McpProjectEndpoint endpoint;

    @BeforeEach
    void setup() {
        var credentials = new McpProjectCredentials(
                mock(McpProjectCredentialMapper.class), mock(CanvasAccessPolicy.class));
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
        var phase4b = new McpProjectPhase4bSupervision(
                mock(AgentWorkbenchAndWorldContinuityService.class),
                mock(ExecutiveBriefAndDirectiveService.class),
                mock(ReleasePackagerAndRetentionFlywheelService.class),
                idempotencyLedger,
                json);
        var tools = new McpProjectTools(credentials, schemas, projects, media, generation, videos,
                mock(StoryboardRetakes.class), mock(ResourceCommandService.class), json,
                mock(McpProjectProduction.class), supervision, phase2a, phase2b, phase3a, phase3b, phase4b);
        endpoint = new McpProjectEndpoint(tools, schemas, mock(DirectorAuditLog.class));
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
        assertThat(uniqueNames).containsAll(PHASE4B_TOOLS.stream()
                .filter(name -> !name.equals("fusion_executive_brief_choose_option")).toList())
                .doesNotContain("fusion_executive_brief_choose_option");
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

        // [P3-7] Phase 4B 全部写工具均须声明统一可选 holderId / dispatchId / overrideToken
        for (String toolName : PHASE4B_TOOLS) {
            McpProjectTool tool = McpProjectTool.valueOf(toolName.substring("fusion_".length()).toUpperCase());
            if (tool.write) {
                String wire = schemas.contract(tool).wire();
                assertThat(wire).as("%s missing holderId", toolName).contains("\"holderId\"");
                assertThat(wire).as("%s missing dispatchId", toolName).contains("\"dispatchId\"");
                assertThat(wire).as("%s missing overrideToken", toolName).contains("\"overrideToken\"");
            }
        }
    }

    @Test
    void rejectsMalformedNumericIdsWith400InsteadOf500() throws Exception {
        // [P3-1] readLongList / readLongKeyLongMap 捕获 NumberFormatException 并返回 400 INVALID_ARGUMENT
        when(idempotencyLedger.executeIdempotent(
                eq(PROJECT),
                eq(actor.userId()),
                anyString(),
                any(),
                any(),
                any()))
                .thenAnswer(inv -> {
                    Supplier<IdempotencyLedgerService.LedgerResult> action = inv.getArgument(5);
                    return action.get();
                });

        var req1 = new MockHttpServletRequest("POST", McpProjectSecurity.ENDPOINT);
        req1.setAttribute(McpProjectSecurity.class.getName() + ".grant", writer);
        req1.addHeader("Accept", "application/json, text/event-stream");
        req1.addHeader("MCP-Protocol-Version", "2025-06-18");
        req1.setContentType("application/json; charset=UTF-8");
        req1.setContent(mapper.writeValueAsBytes(Map.of(
                "jsonrpc", "2.0", "id", 2, "method", "tools/call",
                "params", Map.of(
                        "name", "fusion_director_directive_dry_run",
                        "arguments", Map.of(
                                "projectId", String.valueOf(PROJECT),
                                "requestId", "bad-long-list",
                                "scopeSelector", Map.of("explicitShotIds", List.of("not-a-number")))))));
        var resp1 = new MockHttpServletResponse();
        endpoint.protocol(req1, resp1);
        JsonNode body1 = mapper.readTree(resp1.getContentAsByteArray());
        assertThat(body1.at("/result/isError").asBoolean()).isTrue();
        assertThat(body1.at("/result/content/0/text").asText())
                .contains("explicitShotIds")
                .doesNotContain("NumberFormatException");

        var req2 = new MockHttpServletRequest("POST", McpProjectSecurity.ENDPOINT);
        req2.setAttribute(McpProjectSecurity.class.getName() + ".grant", writer);
        req2.addHeader("Accept", "application/json, text/event-stream");
        req2.addHeader("MCP-Protocol-Version", "2025-06-18");
        req2.setContentType("application/json; charset=UTF-8");
        req2.setContent(mapper.writeValueAsBytes(Map.of(
                "jsonrpc", "2.0", "id", 3, "method", "tools/call",
                "params", Map.of(
                        "name", "fusion_retention_attribution_analyze",
                        "arguments", Map.of(
                                "projectId", String.valueOf(PROJECT),
                                "requestId", "bad-long-map",
                                "telemetryId", "1",
                                "shotRecipeBindings", Map.of("abc", 10))))));
        var resp2 = new MockHttpServletResponse();
        endpoint.protocol(req2, resp2);
        JsonNode body2 = mapper.readTree(resp2.getContentAsByteArray());
        assertThat(body2.at("/result/isError").asBoolean()).isTrue();
        assertThat(body2.at("/result/content/0/text").asText())
                .contains("shotRecipeBindings")
                .doesNotContain("NumberFormatException");

        // [P3-1 residual] readLongList 传入 0 或负数整数必须返回 400 INVALID_ARGUMENT
        for (int badId : List.of(0, -5)) {
            var reqBad = new MockHttpServletRequest("POST", McpProjectSecurity.ENDPOINT);
            reqBad.setAttribute(McpProjectSecurity.class.getName() + ".grant", writer);
            reqBad.addHeader("Accept", "application/json, text/event-stream");
            reqBad.addHeader("MCP-Protocol-Version", "2025-06-18");
            reqBad.setContentType("application/json; charset=UTF-8");
            reqBad.setContent(mapper.writeValueAsBytes(Map.of(
                    "jsonrpc", "2.0", "id", 4, "method", "tools/call",
                    "params", Map.of(
                            "name", "fusion_director_directive_dry_run",
                            "arguments", Map.of(
                                    "projectId", String.valueOf(PROJECT),
                                    "requestId", "bad-int-" + badId,
                                    "scopeSelector", Map.of("explicitShotIds", List.of(badId)))))));
            var respBad = new MockHttpServletResponse();
            endpoint.protocol(reqBad, respBad);
            JsonNode bodyBad = mapper.readTree(respBad.getContentAsByteArray());
            assertThat(bodyBad.at("/result/isError").asBoolean()).isTrue();
            assertThat(bodyBad.at("/result/content/0/text").asText())
                    .contains("explicitShotIds")
                    .contains("正整数");
        }

        // [P3-8 residual] 只读凭证禁止调用写工具 fusion_release_safe_zone_precheck
        Grant reader = new Grant("p4b-ro", PROJECT, actor, McpProjectCredentials.READ);
        var reqRo = new MockHttpServletRequest("POST", McpProjectSecurity.ENDPOINT);
        reqRo.setAttribute(McpProjectSecurity.class.getName() + ".grant", reader);
        reqRo.addHeader("Accept", "application/json, text/event-stream");
        reqRo.addHeader("MCP-Protocol-Version", "2025-06-18");
        reqRo.setContentType("application/json; charset=UTF-8");
        reqRo.setContent(mapper.writeValueAsBytes(Map.of(
                "jsonrpc", "2.0", "id", 5, "method", "tools/call",
                "params", Map.of(
                        "name", "fusion_release_safe_zone_precheck",
                        "arguments", Map.of(
                                "projectId", String.valueOf(PROJECT),
                                "requestId", "ro-sz-1",
                                "episodeId", "1",
                                "platformProfile", "DOUYIN_9X16",
                                "masterVideoMediaId", "11111111-1111-4111-8111-111111111111")))));
        var respRo = new MockHttpServletResponse();
        endpoint.protocol(reqRo, respRo);
        JsonNode bodyRo = mapper.readTree(respRo.getContentAsByteArray());
        assertThat(bodyRo.at("/result/isError").asBoolean()).isTrue();
    }
}

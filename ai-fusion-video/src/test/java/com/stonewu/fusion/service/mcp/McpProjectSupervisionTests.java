package com.stonewu.fusion.service.mcp;

import com.stonewu.fusion.service.supervision.DirectorAuditLog;
import com.stonewu.fusion.mapper.supervision.ChargeReservationMapper;
import com.stonewu.fusion.entity.supervision.phase3b.ShotTierRoutingPlanEntity;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.service.generation.job.PaidDispatchService;
import com.stonewu.fusion.service.supervision.DispatchGuard;
import org.springframework.test.util.ReflectionTestUtils;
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
import com.stonewu.fusion.service.canvas.model.CanvasValueType;
import com.stonewu.fusion.service.canvas.run.mcp.CanvasMcpSchemas;
import com.stonewu.fusion.service.mcp.McpProjectCredentials.Grant;
import com.stonewu.fusion.service.media.MediaAccessPolicy;
import com.stonewu.fusion.service.media.MediaIntakeService;
import com.stonewu.fusion.service.resource.ResourceCommandService;
import com.stonewu.fusion.service.resource.ResourceQueryService;
import com.stonewu.fusion.service.resource.StoryboardResourceQueryService;
import com.stonewu.fusion.service.resource.model.ResourceHeader;
import com.stonewu.fusion.service.resource.model.ResourceSnapshot;
import com.stonewu.fusion.service.storyboard.VideoEditGuard;
import com.stonewu.fusion.service.storyboard.retake.StoryboardRetakes;
import com.stonewu.fusion.service.supervision.AestheticMemoryService;
import com.stonewu.fusion.service.supervision.BudgetObservabilityService;
import com.stonewu.fusion.service.supervision.DecisionInboxService;
import com.stonewu.fusion.service.supervision.DeterministicGateService;
import com.stonewu.fusion.service.supervision.IdempotencyLedgerService;
import com.stonewu.fusion.service.supervision.ImpactLineageService;
import com.stonewu.fusion.service.supervision.MediaPrecheckService;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetLeaseService;
import com.stonewu.fusion.service.supervision.runtime.LeasePublicSummary;
import com.stonewu.fusion.service.system.SystemConfigService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 验证新增的 16 个 Fusion MCP 监督治理工具的 Schema 注册、只读凭证拦截、参数安全边界与结构化错误码回执。
 */
class McpProjectSupervisionTests {
    private static final long PROJECT = 11L;
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final CanvasJson json = new CanvasJson(mapper);
    private final CanvasActor actor = new CanvasActor(8L, 3L);
    private final Grant writer = new Grant("writer", PROJECT, actor, McpProjectCredentials.READ_WRITE);
    private final Grant reader = new Grant("reader", PROJECT, actor, McpProjectCredentials.READ);

    private final TargetGovernanceService governanceService = mock(TargetGovernanceService.class);
    private final TargetLeaseService leaseService = mock(TargetLeaseService.class);
    private final IdempotencyLedgerService idempotencyLedger = mock(IdempotencyLedgerService.class);
    private final DeterministicGateService gateService = mock(DeterministicGateService.class);
    private final MediaPrecheckService precheckService = mock(MediaPrecheckService.class);
    private final DecisionInboxService decisionService = mock(DecisionInboxService.class);
    private final ImpactLineageService lineageService = mock(ImpactLineageService.class);
    private final AestheticMemoryService aestheticMemoryService = mock(AestheticMemoryService.class);
    private final BudgetObservabilityService budgetService = mock(BudgetObservabilityService.class);
    private final ResourceQueryService resources = mock(ResourceQueryService.class);
    private final AgentScopePipelineRunService pipelines = mock(AgentScopePipelineRunService.class);
    private final AgentRunRepository runs = mock(AgentRunRepository.class);
    private final McpProjectEndpoint endpoint;

    McpProjectSupervisionTests() {
        var schemas = new McpProjectToolSchemas(new CanvasMcpSchemas(), json);
        var credentials = new McpProjectCredentials(mock(McpProjectCredentialMapper.class), mock(CanvasAccessPolicy.class));
        var media = new McpProjectMedia(mock(MediaResourceRepository.class), mock(MediaAccessPolicy.class),
                mock(MediaIntakeService.class), credentials, json, mock(SystemConfigService.class));
        var videos = new McpProjectVideos(resources, mock(StoryboardReadRepository.class), media,
                mock(StoryboardResourceQueryService.class), json, mock(VideoEditGuard.class));
        var generation = new McpProjectGeneration(pipelines, runs, resources, videos, json,
                governanceService, leaseService, idempotencyLedger, budgetService);
        ReflectionTestUtils.setField(generation, "auditRows", mock(ChargeReservationMapper.class));
        ReflectionTestUtils.setField(generation, "dispatchGuard", mock(DispatchGuard.class));
        var paid = mock(PaidDispatchService.class);
        when(paid.assetModel(PROJECT, actor.userId(), 6L)).thenReturn(6L);
        var plan = ShotTierRoutingPlanEntity.builder().planVersion(1L).targetVersion(6)
                .purpose("FORMAL_PRINCIPAL_SHOOT").routingDigest("bound").build();
        when(paid.route(PROJECT, 31L)).thenReturn(new PaidDispatchService.Route(plan, AiModel.builder().id(42L).build()));
        ReflectionTestUtils.setField(generation, "paid", paid);
        var projects = new McpProjectResources(mock(ResourceReadRepository.class), mock(StoryboardReadRepository.class),
                mock(AssetReadRepository.class), resources, schemas, media, json);
        var supervision = new McpProjectSupervision(
                governanceService, leaseService, idempotencyLedger, gateService, precheckService,
                decisionService, lineageService, aestheticMemoryService, budgetService, json);
        var tools = new McpProjectTools(credentials, schemas, projects, media, generation, videos,
                mock(StoryboardRetakes.class), mock(ResourceCommandService.class), json,
                mock(McpProjectProduction.class), supervision);
        when(idempotencyLedger.executeIdempotent(any(), any(), any(), any(), any(), any()))
                .thenAnswer(call -> call.<Supplier<IdempotencyLedgerService.LedgerResult>>getArgument(5).get());
        endpoint = new McpProjectEndpoint(tools, schemas, mock(DirectorAuditLog.class));
    }

    @AfterEach
    void closeEndpoint() {
        endpoint.close();
    }

    @Test
    void registersAll16SupervisionToolsAndEnforcesReadOnlyAndSecurityBoundaries() throws Exception {
        var listed = rpc(writer, "tools/list", Map.of()).path("tools").findValuesAsText("name");
        assertThat(listed).contains(
                "fusion_governance_state_get",
                "fusion_governance_state_transition",
                "fusion_governance_lease_acquire",
                "fusion_governance_lease_renew",
                "fusion_governance_lease_release",
                "fusion_governance_lease_list",
                "fusion_governance_gate_check",
                "fusion_media_precheck_run",
                "fusion_media_precheck_get",
                "fusion_decision_submit",
                "fusion_decision_list",
                "fusion_decision_get",
                "fusion_lineage_sync",
                "fusion_lineage_manifest_get",
                "fusion_aesthetic_context_get",
                "fusion_observability_funnel_get");

        var denied = call(reader, "fusion_governance_lease_acquire", Map.of(
                "projectId", "11",
                "requestId", "lease-ro-1",
                "holderId", "worker-a",
                "targets", List.of(Map.of("targetKind", "shot", "targetId", "42"))));
        assertThat(denied.at("/ok").asBoolean()).isFalse();
        assertThat(denied.at("/error/code").asText()).isEqualTo("ACCESS_DENIED");

        // P1-3: 外部 MCP 工具禁止接收宿主机 localFilePath 参数
        var hostPathAttempt = call(writer, "fusion_media_precheck_run", Map.of(
                "projectId", "11",
                "requestId", "pc-host-1",
                "targetKind", "shot",
                "targetId", "42",
                "localFilePath", "/etc/passwd"));
        assertThat(hostPathAttempt.at("/ok").asBoolean()).isFalse();
        assertThat(hostPathAttempt.at("/error/code").asText()).isEqualTo("INVALID_ARGUMENT");

        // P2-4: 非强制续期与释放租约必须提供 holderId
        var renewNoHolder = call(writer, "fusion_governance_lease_renew", Map.of(
                "projectId", "11",
                "requestId", "renew-no-holder",
                "leaseToken", "lse-1"));
        assertThat(renewNoHolder.at("/error/code").asText()).isEqualTo("INVALID_ARGUMENT");
    }

    @Test
    void returnsStructuredSupervisionErrorCodesAndNeverBurnsBudgetOrTokenOnForeignTarget() throws Exception {
        // 1. LEASE_CONFLICT
        when(leaseService.acquire(eq(PROJECT), any(), eq("worker-b"), isNull(), isNull(), isNull()))
                .thenThrow(SupervisionException.leaseConflict("shot", 42L, "worker-a", "disp-1", "2026-12-22T00:00:00"));
        var leaseConflict = call(writer, "fusion_governance_lease_acquire", Map.of(
                "projectId", "11",
                "requestId", "lease-2",
                "holderId", "worker-b",
                "targets", List.of(Map.of("targetKind", "shot", "targetId", "42"))));
        assertThat(leaseConflict.at("/error/code").asText()).isEqualTo("LEASE_CONFLICT");
        assertThat(leaseConflict.at("/error/details/holderId").asText()).isEqualTo("worker-a");

        // 2. LOCKED_OVERWRITE_FORBIDDEN on generation (caught at non-consuming dry check)
        doThrow(SupervisionException.lockedOverwrite("assetItem", 55L, "LOCKED"))
                .when(governanceService)
                .verifyWritableWithoutConsume(eq(PROJECT), eq("assetItem"), eq(55L), eq(true), eq(true), isNull(), eq(false));
        var lockedGen = call(writer, "fusion_asset_image_generate", Map.of(
                "projectId", "11",
                "requestId", "gen-locked-1",
                "assetItemId", "55",
                "imageModelId", "6",
                "regenerate", true));
        assertThat(lockedGen.at("/error/code").asText()).isEqualTo("LOCKED_OVERWRITE_FORBIDDEN");
        verify(budgetService, never()).consume(anyLong(), anyString(), anyInt(), any(), any(), any(), any(), any(), any());

        // 3. P0-2 用例 B: 跨项目非法目标在参数校验阶段失败，绝不提前扣除预算或消费 SINGLE_USE 令牌
        when(resources.get(CanvasValueType.ASSET_ITEM, 999L, actor)).thenReturn(new ResourceSnapshot(
                new ResourceHeader(CanvasValueType.ASSET_ITEM, 999L, 99L, 1, false),
                json.object(Map.of("id", 999, "assetId", 88))));
        var foreignTarget = call(writer, "fusion_asset_image_generate", Map.of(
                "projectId", "11",
                "requestId", "gen-foreign-1",
                "assetItemId", "999",
                "imageModelId", "6",
                "regenerate", true,
                "overrideToken", "ovr-single-use"));
        assertThat(foreignTarget.at("/ok").asBoolean()).isFalse();
        assertThat(foreignTarget.at("/error/code").asText()).isEqualTo("RESOURCE_NOT_FOUND");
        verify(governanceService, never()).requireWritable(eq(PROJECT), eq("assetItem"), eq(999L), anyBoolean(), anyBoolean(), any(), anyBoolean());
        verify(budgetService, never()).consume(eq(PROJECT), anyString(), anyInt(), any(), eq("gen-foreign-1"), any(), any(), any(), any());

        // 4. BUDGET_EXCEEDED on valid in-project target
        when(resources.get(CanvasValueType.ASSET_ITEM, 56L, actor)).thenReturn(new ResourceSnapshot(
                new ResourceHeader(CanvasValueType.ASSET_ITEM, 56L, PROJECT, 1, false),
                json.object(Map.of("id", 56, "assetId", 10))));
        when(budgetService.consume(eq(PROJECT), eq("ASSET_IMAGE"), eq(1), anyString(), eq("gen-budget-1"), eq(8L), any(), any(), any()))
                .thenThrow(SupervisionException.budgetExceeded(PROJECT, 990, 1000, 50, 77L));
        var budgetBlocked = call(writer, "fusion_asset_image_generate", Map.of(
                "projectId", "11",
                "requestId", "gen-budget-1",
                "assetItemId", "56",
                "imageModelId", "6"));
        assertThat(budgetBlocked.at("/error/code").asText()).isEqualTo("BUDGET_EXCEEDED");
        assertThat(budgetBlocked.at("/error/details/decisionId").asText()).isEqualTo("77");
    }

    @Test
    void supportsGateCheckManifestAndAestheticContextReads() throws Exception {
        when(gateService.evaluate(PROJECT, null, true)).thenReturn(new DeterministicGateService.GateReport(
                PROJECT, true, Instant.now(), Map.of("scriptSceneCoveragePct", 100.0), List.of(), List.of()));
        var gate = call(reader, "fusion_governance_gate_check", Map.of(
                "projectId", "11", "requireMediaReady", true));
        assertThat(gate.at("/ok").asBoolean()).isTrue();
        assertThat(gate.at("/data/passed").asBoolean()).isTrue();

        when(lineageService.getMinimalRerunManifest(PROJECT)).thenReturn(
                new ImpactLineageService.MinimalRerunManifest(PROJECT, 1, Map.of("DIRTY", 1), List.of(
                        new ImpactLineageService.RerunManifestItem(
                                "shot", 90L, "DIRTY", 2, List.of(), null, null,
                                "上游资产已修改", "assetItem", 12L, 0, null))));
        var manifest = call(reader, "fusion_lineage_manifest_get", Map.of("projectId", "11"));
        assertThat(manifest.at("/ok").asBoolean()).isTrue();
        assertThat(manifest.at("/data/totalRerunTargets").asInt()).isEqualTo(1);
        assertThat(manifest.at("/data/items/0/state").asText()).isEqualTo("DIRTY");

        when(aestheticMemoryService.getProjectContext(PROJECT)).thenReturn(
                new AestheticMemoryService.AestheticContext(PROJECT, List.of(), List.of(), List.of(),
                        "【人类导演审美指令】\n- 夜景保持冷蓝青色调"));
        var aesthetic = call(reader, "fusion_aesthetic_context_get", Map.of("projectId", "11"));
        assertThat(aesthetic.at("/ok").asBoolean()).isTrue();
        assertThat(aesthetic.at("/data/promptConstraintBlock").asText()).contains("冷蓝青色调");

        when(leaseService.listActive(PROJECT, "shot", 90L)).thenReturn(List.of(
                new LeasePublicSummary(1L, PROJECT, "SHOT:90", "shot", 90L, "worker-a", "d-1", "sync",
                        LocalDateTime.now(), LocalDateTime.now().plusMinutes(5), true, "ACTIVE", false, false)));
        var leases = call(reader, "fusion_governance_lease_list", Map.of(
                "projectId", "11", "targetKind", "shot", "targetId", "90"));
        assertThat(leases.at("/data/leases/0/holderId").asText()).isEqualTo("worker-a");
        assertThat(leases.at("/data/leases/0/leaseId").asLong()).isEqualTo(1);
        assertThat(leases.findValue("leaseToken")).isNull();
        verify(leaseService).listActive(PROJECT, "shot", 90L);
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

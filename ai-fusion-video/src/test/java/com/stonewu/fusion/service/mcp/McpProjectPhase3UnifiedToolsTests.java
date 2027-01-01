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
import static org.mockito.Mockito.mock;

/**
 * 统一校验合并后的全仓 153 个 MCP 工具（含一轮 16 + 二轮 34 + Phase 3A 15 + Phase 3B 16 = 81 个监督与 AI-Native 工具）
 * 注册完整性、命名唯一性、JSON Schema 合法性以及 16 类事务级 Event Outbox 事件枚举契约。
 */
class McpProjectPhase3UnifiedToolsTests {
    private static final long PROJECT = 303L;

    private static final List<String> ROUND1_TOOLS = List.of(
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

    private static final List<String> PHASE2A_TOOLS = List.of(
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

    private static final List<String> PHASE2B_TOOLS = List.of(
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
    private final CanvasActor actor = new CanvasActor(15L, 3L);
    private final Grant writer = new Grant("writer", PROJECT, actor, McpProjectCredentials.READ_WRITE);
    private final McpProjectToolSchemas schemas;
    private final McpProjectEndpoint endpoint;

    McpProjectPhase3UnifiedToolsTests() {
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
                mock(NarrativeBeatEpistemicService.class), mock(SpatialStageBlockingService.class),
                mock(PerformanceSoundscapeMasteringService.class), idempotencyLedger, json);
        var phase3b = new McpProjectPhase3bSupervision(
                mock(ModelTierCapabilityRouterService.class), mock(AutonomyPolicyAndScreeningService.class),
                mock(SeasonBatchDagAndCircuitBreakerService.class), idempotencyLedger, json);
        var tools = new McpProjectTools(credentials, schemas, projects, media, generation, videos,
                mock(StoryboardRetakes.class), mock(ResourceCommandService.class), json,
                mock(McpProjectProduction.class), supervision, phase2a, phase2b, phase3a, phase3b);
        endpoint = new McpProjectEndpoint(tools, schemas, mock(DirectorAuditLog.class));
    }

    @AfterEach
    void cleanup() {
        endpoint.close();
    }

    @Test
    void registersAll153ToolsIncluding81SupervisionToolsWithValidSchemasAnd16EventTypes() throws Exception {
        assertThat(ROUND1_TOOLS).hasSize(16);
        assertThat(PHASE2A_TOOLS).hasSize(15);
        assertThat(PHASE2B_TOOLS).hasSize(19);
        assertThat(PHASE3A_TOOLS).hasSize(15);
        assertThat(PHASE3B_TOOLS).hasSize(16);

        Set<String> expectedSupervision = new LinkedHashSet<>();
        expectedSupervision.addAll(ROUND1_TOOLS);
        expectedSupervision.addAll(PHASE2A_TOOLS);
        expectedSupervision.addAll(PHASE2B_TOOLS);
        expectedSupervision.addAll(PHASE3A_TOOLS);
        expectedSupervision.addAll(PHASE3B_TOOLS);
        assertThat(expectedSupervision).hasSize(81);

        // 保持 Phase 3 的 81 个工具契约不变，兼容 Phase 4A/4B 新增工具
        assertThat(McpProjectTool.values()).hasSizeGreaterThanOrEqualTo(153);
        Set<String> enumNames = new LinkedHashSet<>();
        for (McpProjectTool tool : McpProjectTool.values()) {
            assertThat(enumNames.add(tool.toolName())).as("工具名必须唯一: %s", tool.toolName()).isTrue();
            var contract = schemas.contract(tool);
            assertThat(contract).isNotNull();
            assertThat(contract.wire()).doesNotContain("localFilePath");
            assertThat(contract.validator()).isNotNull();
        }
        assertThat(enumNames).containsAll(expectedSupervision);

        // 通过 MCP tools/list RPC 核验线上暴露列表完整包含 153 个基线工具及全部新增工具
        MockHttpServletRequest request = new MockHttpServletRequest("POST", McpProjectSecurity.ENDPOINT);
        request.setContentType("application/json; charset=UTF-8");
        request.addHeader("Accept", "application/json, text/event-stream");
        request.addHeader("MCP-Protocol-Version", "2025-06-18");
        request.setAttribute(McpProjectSecurity.class.getName() + ".grant", writer);
        request.setContent(mapper.writeValueAsBytes(Map.of(
                "jsonrpc", "2.0",
                "id", "u-list-1",
                "method", "tools/list",
                "params", Map.of())));
        MockHttpServletResponse response = new MockHttpServletResponse();
        endpoint.protocol(request, response);
        assertThat(response.getStatus()).isEqualTo(200);
        JsonNode toolArray = mapper.readTree(response.getContentAsByteArray()).at("/result/tools");
        assertThat(toolArray.isArray()).isTrue();
        // 保持 Phase 3 工具集完整存在于 tools/list，兼容 Phase 4A/4B 新增工具
        assertThat(toolArray.size()).isGreaterThanOrEqualTo(153);

        Set<String> rpcNames = new LinkedHashSet<>();
        for (JsonNode node : toolArray) {
            rpcNames.add(node.path("name").asText());
        }
        assertThat(rpcNames).containsAll(expectedSupervision);

        // 核验 Event Outbox 全部事件类型（含 16 种基线事件类型）均注册在 PULL / SUBSCRIPTION Schema 中
        assertThat(Phase2bEventTypes.ALL).hasSizeGreaterThanOrEqualTo(16);
        assertThat(Phase2bEventTypes.ALL).contains(
                Phase2bEventTypes.RUN_STAGE_UPDATED,
                Phase2bEventTypes.REVIEW_REQUESTED,
                Phase2bEventTypes.GENERATION_COMPLETED,
                Phase2bEventTypes.CRITIC_SELF_HEAL_REQUIRED,
                Phase2bEventTypes.DECISION_RESOLVED,
                Phase2bEventTypes.TOURNAMENT_RESOLVED,
                Phase2bEventTypes.REPAIR_PRESCRIPTION_ISSUED,
                Phase2bEventTypes.LINEAGE_DIRTY_PROPAGATED,
                Phase2bEventTypes.EPISODE_MASTER_RENDERED,
                Phase2bEventTypes.NARRATIVE_EPISTEMIC_BLOCKED,
                Phase2bEventTypes.STAGE_AXIS_CROSS_BLOCKED,
                Phase2bEventTypes.MODEL_ROUTE_DEGRADED,
                Phase2bEventTypes.AUTONOMY_AUTO_APPROVED,
                Phase2bEventTypes.TASTE_CALIBRATION_UPDATED,
                Phase2bEventTypes.CROSS_EPISODE_CIRCUIT_TRIPPED,
                Phase2bEventTypes.CROSS_EPISODE_CIRCUIT_RECOVERED);
        String pullSchemaWire = schemas.contract(McpProjectTool.EVENT_OUTBOX_PULL).wire();
        String subSchemaWire = schemas.contract(McpProjectTool.EVENT_SUBSCRIPTION_UPSERT).wire();
        for (String eventType : Phase2bEventTypes.ALL) {
            assertThat(pullSchemaWire).contains("\"" + eventType + "\"");
            assertThat(subSchemaWire).contains("\"" + eventType + "\"");
        }
    }
}

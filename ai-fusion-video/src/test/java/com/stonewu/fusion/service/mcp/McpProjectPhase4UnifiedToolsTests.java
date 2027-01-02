package com.stonewu.fusion.service.mcp;

import com.stonewu.fusion.service.supervision.DirectorAuditLog;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.security.McpProjectSecurity;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.canvas.run.mcp.CanvasMcpSchemas;
import com.stonewu.fusion.service.resource.ResourceCommandService;
import com.stonewu.fusion.service.storyboard.retake.StoryboardRetakes;
import com.stonewu.fusion.service.supervision.IdempotencyLedgerService;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
import com.stonewu.fusion.service.supervision.phase4a.SubShotSurgeryAndMangaFxService;
import com.stonewu.fusion.service.supervision.phase4a.TurnaroundAnchorAndRefPackerService;
import com.stonewu.fusion.service.supervision.phase4a.VocalProsodyAndAcousticService;
import com.stonewu.fusion.service.supervision.phase4b.AgentWorkbenchAndWorldContinuityService;
import com.stonewu.fusion.service.supervision.phase4b.ExecutiveBriefAndDirectiveService;
import com.stonewu.fusion.service.supervision.phase4b.ReleasePackagerAndRetentionFlywheelService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * 第四轮阶段二统一契约校验：
 * 1. 全仓唯一注册 MCP 工具数精确为 215；
 * 2. 前四轮监督与 AI-Native MCP 工具精确为 112（81 + 15 + 16）；
 * 3. Schema 与 Handler 100% 一一注册、零重复、零缺失、零宿主机 localFilePath；
 * 4. SKILL.md 与 McpProjectTool.java（112 监督工具）及 Phase2bEventTypes.ALL（32 类事件）100% 精确对齐。
 */
class McpProjectPhase4UnifiedToolsTests {
    private static final List<String> PHASE1_TO_3_SUPERVISION_TOOLS = List.of(
            "fusion_governance_state_get", "fusion_governance_state_transition",
            "fusion_governance_lease_acquire", "fusion_governance_lease_renew",
            "fusion_governance_lease_release", "fusion_governance_lease_list",
            "fusion_governance_gate_check", "fusion_media_precheck_run",
            "fusion_media_precheck_get", "fusion_decision_submit",
            "fusion_decision_list", "fusion_decision_get",
            "fusion_lineage_sync", "fusion_lineage_manifest_get",
            "fusion_aesthetic_context_get", "fusion_observability_funnel_get",
            "fusion_bible_variant_upsert", "fusion_bible_scene_rig_upsert",
            "fusion_context_pack_get", "fusion_shot_plan_validate",
            "fusion_video_prompt_compile", "fusion_video_prompt_completeness_gate",
            "fusion_vlm_critic_evaluate", "fusion_vlm_critic_get",
            "fusion_voice_cast_upsert", "fusion_dialogue_audio_bind",
            "fusion_animatic_render", "fusion_timeline_manifest_upsert",
            "fusion_timeline_hot_swap_shot", "fusion_timeline_render_rough_cut",
            "fusion_timeline_resolve_timecode",
            "fusion_tournament_create", "fusion_tournament_candidate_submit",
            "fusion_tournament_resolve", "fusion_budget_pool_status",
            "fusion_repair_annotate_and_compile", "fusion_repair_prescription_list",
            "fusion_repair_prescription_ack", "fusion_run_create_or_get",
            "fusion_run_stage_advance", "fusion_run_bind_reviewer",
            "fusion_event_subscription_upsert", "fusion_event_outbox_pull",
            "fusion_event_cursor_ack", "fusion_trajectory_record",
            "fusion_trajectory_diff_get", "fusion_shot_recipe_distill",
            "fusion_shot_recipe_recommend", "fusion_shot_recipe_feedback",
            "fusion_flywheel_metrics_get",
            "fusion_narrative_contract_upsert", "fusion_narrative_beat_upsert",
            "fusion_foreshadow_ledger_upsert", "fusion_epistemic_state_upsert",
            "fusion_narrative_gate_evaluate", "fusion_stage_blocking_upsert",
            "fusion_stage_blocking_validate_scene", "fusion_stage_keyframe_pair_compose",
            "fusion_stage_blocking_get", "fusion_performance_dialogue_route",
            "fusion_performance_lipsync_verify", "fusion_soundscape_cue_register",
            "fusion_soundscape_cue_search", "fusion_soundscape_mix_plan_upsert",
            "fusion_episode_master_render",
            "fusion_model_profile_upsert", "fusion_model_profile_list",
            "fusion_shot_tier_classify_and_route", "fusion_shot_route_report_outcome",
            "fusion_shot_b_tier_25d_render", "fusion_autonomy_policy_upsert",
            "fusion_autonomy_gate_evaluate", "fusion_taste_calibration_record",
            "fusion_taste_calibration_pack_get", "fusion_screening_workspace_get",
            "fusion_season_batch_dry_run", "fusion_season_batch_create_and_start",
            "fusion_season_dag_claim_next", "fusion_season_dag_node_complete",
            "fusion_season_circuit_trip", "fusion_season_circuit_recover");

    private static final List<String> PHASE4A_TOOLS = List.of(
            "fusion_anchor_matrix_upsert", "fusion_anchor_matrix_completeness_gate",
            "fusion_scale_lineup_compose", "fusion_view_aware_ref_pack_compile",
            "fusion_view_aware_ref_pack_get", "fusion_subshot_surgery_plan_create",
            "fusion_subshot_surgery_splice_execute", "fusion_manga_fx_spec_upsert",
            "fusion_manga_fx_render", "fusion_manga_fx_spec_get",
            "fusion_vocal_acting_score_upsert", "fusion_scene_acoustic_rig_upsert",
            "fusion_vocal_prosody_emotion_gate", "fusion_table_read_render",
            "fusion_table_read_approve_or_get");

    private static final List<String> PHASE4B_TOOLS = List.of(
            "fusion_workbench_checkout", "fusion_workbench_commit_stage",
            "fusion_world_state_delta_apply", "fusion_world_state_continuity_gate",
            "fusion_golden_drift_evaluate", "fusion_dead_end_memory_record_or_list",
            "fusion_executive_brief_generate_or_get", "fusion_executive_brief_choose_option",
            "fusion_director_directive_dry_run", "fusion_director_directive_execute",
            "fusion_director_directive_list", "fusion_release_safe_zone_precheck",
            "fusion_release_bundle_package", "fusion_retention_telemetry_ingest",
            "fusion_retention_attribution_analyze", "fusion_retention_playbook_recommendations");

    private final ObjectMapper mapper = new ObjectMapper();
    private final CanvasJson json = new CanvasJson(mapper);
    private final McpProjectToolSchemas schemas = new McpProjectToolSchemas(new CanvasMcpSchemas(), json);
    private final McpProjectCredentials.Grant writer = new McpProjectCredentials.Grant(
            "cred-p4-u", 1L, new CanvasActor(1L, null), McpProjectCredentials.READ_WRITE);
    private McpProjectEndpoint endpoint;

    @BeforeEach
    void setUp() {
        var idempotency = mock(IdempotencyLedgerService.class);
        var phase4a = new McpProjectPhase4aSupervision(
                mock(TurnaroundAnchorAndRefPackerService.class),
                mock(SubShotSurgeryAndMangaFxService.class),
                mock(VocalProsodyAndAcousticService.class),
                idempotency, json);
        var phase4b = new McpProjectPhase4bSupervision(
                mock(AgentWorkbenchAndWorldContinuityService.class),
                mock(ExecutiveBriefAndDirectiveService.class),
                mock(ReleasePackagerAndRetentionFlywheelService.class),
                idempotency, json);
        var tools = new McpProjectTools(
                mock(McpProjectCredentials.class), schemas, mock(McpProjectResources.class),
                mock(McpProjectMedia.class), mock(McpProjectGeneration.class), mock(McpProjectVideos.class),
                mock(StoryboardRetakes.class), mock(ResourceCommandService.class), json,
                mock(McpProjectProduction.class), mock(McpProjectSupervision.class),
                mock(McpProjectPhase2aSupervision.class), mock(McpProjectPhase2bSupervision.class),
                mock(McpProjectPhase3aSupervision.class), mock(McpProjectPhase3bSupervision.class),
                phase4a, phase4b, null, null);
        endpoint = new McpProjectEndpoint(tools, schemas, mock(DirectorAuditLog.class));
    }

    @AfterEach
    void tearDown() {
        endpoint.close();
    }

    @Test
    void preservesAll112PhaseFourToolsAndChecksTheFullEventCatalog() throws Exception {
        Set<String> supervisionTools = new LinkedHashSet<>();
        supervisionTools.addAll(PHASE1_TO_3_SUPERVISION_TOOLS);
        supervisionTools.addAll(PHASE4A_TOOLS);
        supervisionTools.addAll(PHASE4B_TOOLS);
        assertThat(PHASE1_TO_3_SUPERVISION_TOOLS).hasSize(81);
        assertThat(PHASE4A_TOOLS).hasSize(15);
        assertThat(PHASE4B_TOOLS).hasSize(16);
        // BEGIN PHASE 5A
        // BEGIN PHASE 5B
        assertThat(supervisionTools).hasSize(112);
        // END PHASE 5B
        // END PHASE 5A

        McpProjectTool[] enumValues = McpProjectTool.values();
        // BEGIN PHASE 5A
        // BEGIN PHASE 5B
        assertThat(enumValues).hasSize(215);
        // END PHASE 5B
        // END PHASE 5A
        Set<String> enumNames = new LinkedHashSet<>();
        for (McpProjectTool tool : enumValues) {
            assertThat(enumNames.add(tool.toolName())).as("重复工具名: %s", tool.toolName()).isTrue();
            var contract = schemas.contract(tool);
            assertThat(contract).as("缺失 Schema: %s", tool.toolName()).isNotNull();
            assertThat(contract.wire()).doesNotContain("localFilePath");
        }

        // 核验 Phase 4A / 4B schema handles 与 McpProjectTools 分发完全一致
        for (String name : PHASE4A_TOOLS) {
            McpProjectTool tool = McpProjectTool.valueOf(name.substring("fusion_".length()).toUpperCase());
            assertThat(McpProjectPhase4aSchemas.handles(tool)).as("4A Schema 遗漏: %s", name).isTrue();
            assertThat(McpProjectPhase4bSchemas.handles(tool)).isFalse();
        }
        for (String name : PHASE4B_TOOLS) {
            McpProjectTool tool = McpProjectTool.valueOf(name.substring("fusion_".length()).toUpperCase());
            assertThat(McpProjectPhase4bSchemas.handles(tool)).as("4B Schema 遗漏: %s", name).isTrue();
            assertThat(McpProjectPhase4aSchemas.handles(tool)).isFalse();
        }

        // 线上 MCP RPC tools/list 必须精确返回 212 个唯一工具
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

        JsonNode toolArray = mapper.readTree(resp.getContentAsByteArray()).at("/result/tools");
        assertThat(toolArray.isArray()).isTrue();
        List<String> rpcList = new ArrayList<>();
        for (JsonNode n : toolArray) {
            rpcList.add(n.path("name").asText());
        }
        Set<String> rpcUnique = new LinkedHashSet<>(rpcList);
        assertThat(rpcUnique).hasSameSizeAs(rpcList);
        // BEGIN PHASE 5A
        // BEGIN PHASE 5B
        assertThat(rpcUnique).hasSize(212);
        // END PHASE 5B
        // END PHASE 5A
        assertThat(rpcUnique).containsAll(supervisionTools.stream()
                .filter(name -> !name.equals("fusion_executive_brief_choose_option")).toList())
                .doesNotContain("fusion_attention_triage_decide", "fusion_executive_brief_choose_option");

        // 29 类 Outbox 事件在 Phase2bEventTypes.ALL 与订阅/拉取 Schema 100% 精确对齐
        // BEGIN PHASE 5A
        // BEGIN PHASE 5B
        assertThat(Phase2bEventTypes.ALL).hasSize(32).contains("RENDER_TERMINAL", "EXTERNAL_DELIVERY_STATUS_CHANGED", "EXTERNAL_DELIVERY_ESCALATED", "MEDIA_GENERATION_TERMINAL", "DISPATCH_PLAN_SETTLED");
        // END PHASE 5B
        // END PHASE 5A
        assertThat(Phase2bEventTypes.ALL).contains(
                Phase2bEventTypes.WORKBENCH_STAGE_COMMITTED,
                Phase2bEventTypes.GOLDEN_DRIFT_CIRCUIT_TRIPPED,
                Phase2bEventTypes.EXECUTIVE_BRIEF_RESOLVED,
                Phase2bEventTypes.DIRECTOR_DIRECTIVE_EXECUTED,
                Phase2bEventTypes.RELEASE_BUNDLE_PACKAGED,
                Phase2bEventTypes.SUBSHOT_SURGERY_SPLICED,
                Phase2bEventTypes.TABLE_READ_APPROVED);
        String subWire = schemas.contract(McpProjectTool.EVENT_SUBSCRIPTION_UPSERT).wire();
        String pullWire = schemas.contract(McpProjectTool.EVENT_OUTBOX_PULL).wire();
        for (String ev : Phase2bEventTypes.ALL) {
            assertThat(subWire).as("EVENT_SUBSCRIPTION_UPSERT 缺失事件 %s", ev).contains("\"" + ev + "\"");
            assertThat(pullWire).as("EVENT_OUTBOX_PULL 缺失事件 %s", ev).contains("\"" + ev + "\"");
        }

        // SKILL.md 100% 覆盖全部 112 个监督工具与全部 32 类事件，且零未知工具名
        Path skillPath = Path.of("..", ".agents", "skills", "fusion-multi-model-orchestration", "SKILL.md");
        String skill = Files.readString(skillPath, StandardCharsets.UTF_8);
        assertThat(skill).contains("139 个监督与 AI-Native 工具").contains("215 个 MCP 工具");
        for (String supTool : supervisionTools) {
            assertThat(skill).as("SKILL.md 缺少监督工具 %s", supTool).contains(supTool);
        }
        // BEGIN PHASE 5A
        // BEGIN PHASE 5B
        for (String ev : Phase2bEventTypes.ALL) {
            assertThat(skill).as("SKILL.md 缺少事件常量 %s", ev).contains(ev);
        }
        // END PHASE 5B
        // END PHASE 5A
        enumNames.addAll(Set.of("fusion_prompt_kickoff", "fusion_prompt_retake_resume", "fusion_prompt_self_heal_review"));
        Matcher m = Pattern.compile("fusion_[a-z0-9_]+").matcher(skill);
        while (m.find()) {
            String token = m.group();
            if (token.endsWith("_")) {
                assertThat(enumNames.stream().anyMatch(n -> n.startsWith(token)))
                        .as("SKILL.md 前缀 %s 不匹配任何工具", token).isTrue();
            } else {
                assertThat(enumNames).as("SKILL.md 引用了未注册工具 %s", token).contains(token);
            }
        }
    }
}

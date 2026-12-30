package com.stonewu.fusion.service.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.dto.supervision.phase5a.Phase5aContracts;
import com.stonewu.fusion.dto.supervision.phase5b.Phase5b;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.run.mcp.CanvasMcpSchemas;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
import com.stonewu.fusion.service.supervision.phase4b.AgentWorkbenchAndWorldContinuityService;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class McpProjectPhase5UnifiedToolsTests {
    @Test
    void rejectsTruncationAndScalarCoercionInStageInputs() {
        var mapper = new ObjectMapper();
        var frames = mapper.createObjectNode().put("frameTimeMs", 1.5);
        assertThatThrownBy(() -> McpSupervisionArguments.decode(frames, Phase5b.Redline.class))
                .isInstanceOf(IllegalArgumentException.class);
        var motion = mapper.createObjectNode().put("slowMoFactor", "0.5");
        assertThatThrownBy(() -> McpSupervisionArguments.decode(motion, Phase5aContracts.TimeRemap.class))
                .isInstanceOf(IllegalArgumentException.class);
    }

    // 防止枚举已注册却无法从工作台发现、误开写权限或文档遗漏事件。
    @Test
    void everyStageIsBoundedAndEverySupervisionContractIsDiscoverable() throws Exception {
        var json = new CanvasJson(new ObjectMapper());
        var schemas = new McpProjectToolSchemas(new CanvasMcpSchemas(), json);
        var tools = Arrays.stream(McpProjectTool.values()).map(McpProjectTool::toolName).toList();
        assertThat(tools).hasSize(215).doesNotHaveDuplicates()
                .contains("fusion_project_create", "fusion_storyboard_frame_generate", "fusion_dialogue_tts_submit");
        var supervision = tools.subList(tools.indexOf("fusion_governance_state_get"), tools.size());
        assertThat(supervision).hasSize(139);
        var phase5 = Arrays.stream(McpProjectTool.values())
                .filter(t -> McpProjectPhase5aSchemas.handles(t) || McpProjectPhase5bSchemas.handles(t)).toList();
        assertThat(phase5).hasSize(16);
        assertThat(phase5.stream().filter(t -> !t.write)).containsExactlyInAnyOrder(
                McpProjectTool.PHASE5A_OVERVIEW_GET, McpProjectTool.PHASE5B_OVERVIEW_GET, McpProjectTool.CRITIQUE_RULE_QUERY);
        var profiles = AgentWorkbenchAndWorldContinuityService.STAGE_CURATED_TOOLS;
        assertThat(profiles).hasSize(7);
        var discoverable = new HashSet<String>();
        profiles.forEach((stage, profile) -> {
            assertThat(profile).as(stage).hasSizeBetween(10, 18).doesNotHaveDuplicates().isSubsetOf(tools);
            discoverable.addAll(profile);
        });
        for (var tool : phase5) {
            if (tool == McpProjectTool.ATTENTION_TRIAGE_DECIDE) {
                assertThat(discoverable).doesNotContain(tool.toolName());
            } else {
                assertThat(discoverable).contains(tool.toolName());
            }
            var wire = schemas.contract(tool).wire();
            if (tool.write) {
                assertThat(wire).contains("requestId", "holderId", "dispatchId");
            } else {
                assertThat(wire).doesNotContain("requestId", "holderId", "dispatchId", "overrideToken", "humanAction");
            }
        }
        assertThat(profiles.get("SCRIPT")).contains("fusion_script_ir_compile_and_gate", "fusion_script_ir_lock_and_derive");
        assertThat(profiles.get("SURGICAL_REPAIR")).contains("fusion_attention_triage_build",
                "fusion_self_heal", "fusion_canvas_redline_to_prescription");
        assertThat(profiles.get("ASSET_ANCHOR")).contains("fusion_studio_ip_vault_fork", "fusion_season_canon_handover");

        String skill = Files.readString(Path.of("../.agents/skills/fusion-multi-model-orchestration/SKILL.md"));
        Set<String> documented = Pattern.compile("`([A-Za-z0-9_]+)`").matcher(skill)
                .results().map(match -> match.group(1)).collect(Collectors.toSet());
        assertThat(documented).containsAll(supervision);
        var events = Phase2bEventTypes.ALL;
        assertThat(events).hasSize(32).contains("RENDER_TERMINAL", "EXTERNAL_DELIVERY_STATUS_CHANGED", "EXTERNAL_DELIVERY_ESCALATED", "MEDIA_GENERATION_TERMINAL", "DISPATCH_PLAN_SETTLED", "SCRIPT_IR_LOCKED_AND_DERIVED",
                "PROVIDER_GATEWAY_FAILOVER_OR_SANITIZED", "ATTENTION_TRIAGE_DECIDED", "SEASON_CANON_HANDOVER_COMPLETED");
        assertThat(documented).containsAll(events);
        for (var tool : Set.of(McpProjectTool.EVENT_SUBSCRIPTION_UPSERT, McpProjectTool.EVENT_OUTBOX_PULL)) {
            var schema = schemas.contract(tool).wire();
            for (String event : events) {
                assertThat(schema).contains("\"" + event + "\"");
            }
        }
    }
}

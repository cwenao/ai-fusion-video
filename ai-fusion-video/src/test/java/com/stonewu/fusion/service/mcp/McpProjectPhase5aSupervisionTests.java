package com.stonewu.fusion.service.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.run.mcp.CanvasMcpSchemas;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class McpProjectPhase5aSupervisionTests {
    private final CanvasJson json = new CanvasJson(new ObjectMapper());
    private final McpProjectToolSchemas schemas = new McpProjectToolSchemas(new CanvasMcpSchemas(), json);

    @Test
    void exposesOnlySevenContractsAndLeavesOverviewReadOnly() {
        var tools = Arrays.stream(McpProjectTool.values()).filter(McpProjectPhase5aSchemas::handles).toList();
        assertThat(tools).extracting(McpProjectTool::toolName).containsExactlyInAnyOrder(
                "fusion_script_ir_compile_and_gate",
                "fusion_script_ir_lock_and_derive",
                "fusion_action_sequence_upsert_and_gate",
                "fusion_action_hitstop_render",
                "fusion_run_delta_review_compile",
                "fusion_provider_gateway_execute_or_record",
                "fusion_phase5a_overview_get");
        for (var tool : tools) {
            assertThat(tool.write).isEqualTo(tool != McpProjectTool.PHASE5A_OVERVIEW_GET);
            assertThat(schemas.contract(tool).wire()).doesNotContain("humanAction", "resetReviewer", "localFilePath");
        }
        assertThat(Phase2bEventTypes.ALL).contains("SCRIPT_IR_LOCKED_AND_DERIVED", "PROVIDER_GATEWAY_FAILOVER_OR_SANITIZED");
    }

    @Test
    void schemaRejectsHumanImpersonationAndWriteArgumentsOnRead() {
        var lock = schemas.contract(McpProjectTool.SCRIPT_IR_LOCK_AND_DERIVE).validator();
        var args = json.object(Map.of("projectId", "123", "requestId", "approve-1", "episodeId", "1", "scriptVersion", 1));
        McpProjectToolSchemas.validate(lock, args, "arguments");
        assertThatThrownBy(() -> McpProjectToolSchemas.validate(lock, args.put("humanAction", true), "arguments"))
                .isInstanceOf(McpProjectFailure.class);
        var read = schemas.contract(McpProjectTool.PHASE5A_OVERVIEW_GET).validator();
        assertThatThrownBy(() -> McpProjectToolSchemas.validate(read, args, "arguments"))
                .isInstanceOf(McpProjectFailure.class);
    }
}

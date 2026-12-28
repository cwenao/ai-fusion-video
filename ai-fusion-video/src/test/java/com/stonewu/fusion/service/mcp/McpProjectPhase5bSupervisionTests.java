package com.stonewu.fusion.service.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.run.mcp.CanvasMcpSchemas;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;

class McpProjectPhase5bSupervisionTests {
    private final CanvasJson json = new CanvasJson(new ObjectMapper());
    private final McpProjectToolSchemas schemas = new McpProjectToolSchemas(new CanvasMcpSchemas(), json);

    @Test
    void exposesNineToolsAndAllowsOnlyQueriesAndOverviewWithoutAWriteRequest() {
        var tools = Arrays.stream(McpProjectTool.values()).filter(McpProjectPhase5bSchemas::handles).toList();
        assertThat(tools).extracting(McpProjectTool::toolName).containsExactlyInAnyOrder(
                "fusion_attention_triage_build", "fusion_attention_triage_decide", "fusion_canvas_redline_to_prescription",
                "fusion_studio_ip_vault_promote", "fusion_studio_ip_vault_fork", "fusion_season_canon_handover",
                "fusion_phase5b_overview_get", "fusion_critique_rule_query", "fusion_critique_rule_draft");
        for (var tool : tools) {
            var contract = schemas.contract(tool);
            boolean query = tool == McpProjectTool.CRITIQUE_RULE_QUERY;
            boolean read = query || tool == McpProjectTool.PHASE5B_OVERVIEW_GET;
            assertThat(tool.write).isEqualTo(!read);
            var args = json.object(Map.of("projectId", "123"));
            if (query) {
                assertThat(contract.validator().validate(args)).isNotEmpty();
                for (var action : List.of("ACTIVATE", "REVOKE")) {
                    assertThat(contract.validator().validate(args.deepCopy().put("action", action))).isNotEmpty();
                }
                args.put("action", "LIST");
            }
            assertThat(contract.validator().validate(args).isEmpty()).isEqualTo(read);
        }
        assertThat(Phase2bEventTypes.ALL).contains("ATTENTION_TRIAGE_DECIDED", "SEASON_CANON_HANDOVER_COMPLETED");
    }

    @Test
    void rejectsHostPathsAndUnboundedCoordinatesAtTheProtocolBoundary() {
        var validator = schemas.contract(McpProjectTool.CANVAS_REDLINE_TO_PRESCRIPTION).validator();
        var args = json.object(Map.of("projectId", "4", "episodeId", "2", "requestId", "phase5b-regression-1",
                "previewId", "5", "box", List.of(.1, .3, .5, .7), "defect", "IDENTITY_BLEED", "frameTimeMs", 125));
        assertThat(validator.validate(args)).isEmpty();
        assertThat(validator.validate(args.deepCopy().put("localFilePath", "/tmp/video"))).isNotEmpty();
        args.withArray("box").set(1, -1);
        assertThat(validator.validate(args)).isNotEmpty();
    }
}

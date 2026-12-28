package com.stonewu.fusion.service.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.canvas.run.mcp.CanvasMcpSchemas;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;
import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static com.stonewu.fusion.service.mcp.McpProjectTool.*;
import static com.stonewu.fusion.service.supervision.phase4b.AgentWorkbenchAndWorldContinuityService.STAGE_CURATED_TOOLS;
import static org.assertj.core.api.Assertions.*;

class McpFacetedProfileAndTokenBudgetTest {
    private final McpProjectCredentials.Grant writer = new McpProjectCredentials.Grant(
            "writer", 9L, new CanvasActor(1L, null), McpProjectCredentials.READ_WRITE);
    private final McpProjectToolSchemas schemas = new McpProjectToolSchemas(new CanvasMcpSchemas(),
            new CanvasJson(new ObjectMapper()));

    @Test
    void roleStageAndPrincipalCanOnlyNarrowTheCatalogAndExecution() {
        var read = new McpProjectCredentials.Grant("read", 9L, writer.actor(), McpProjectCredentials.READ);
        var profile = new McpFacet("", "WRITER", "SCRIPT", List.of());
        for (var tool : values()) {
            if (tool.write) {
                assertThat(profile.allows(read, tool)).isFalse();
                assertThat(schemas.contract(tool).wire()).contains("holderId");
            }
        }
        assertThat(profile.allows(writer, SCRIPT_CREATE)).isTrue();
        assertThat(new McpFacet("", "READER", "SCRIPT", List.of()).allows(writer, SCRIPT_CREATE)).isFalse();
        assertThat(new McpFacet("", "WRITER", "SHOT_PLAN", List.of()).allows(writer, STORYBOARD_CREATE)).isFalse();
        assertThat(new McpFacet("", "", "ASSET_ANCHOR", List.of()).allows(writer, ASSET_CREATE)).isTrue();
        assertThat(new McpFacet("", "", "SHOT_PLAN", List.of()).allows(writer, STORYBOARD_CREATE)).isTrue();
        for (String stage : STAGE_CURATED_TOOLS.keySet()) {
            var active = new McpFacet("", "", "", List.of(stage));
            for (var denied : List.of(ATTENTION_TRIAGE_DECIDE, EXECUTIVE_BRIEF_CHOOSE_OPTION, PROJECT_CREATE,
                    stage.equals("SCRIPT") ? ASSET_CREATE : SCRIPT_CREATE)) {
                assertThatThrownBy(() -> active.require(writer, denied, "")).isInstanceOf(McpProjectFailure.class);
            }
        }
    }

    @Test
    void serializedSdkContractsFitBothTokenBudgets() throws Exception {
        measure("REGISTRY", null, 0);
        measure("PROJECT", new McpFacet("", "", "", List.of()), 0);
        for (String name : List.of("BOOTSTRAP", "ORCHESTRATOR")) {
            measure(name, new McpFacet(name, "", "", List.of()), 4000);
        }
        for (String stage : STAGE_CURATED_TOOLS.keySet()) {
            measure(stage, new McpFacet("", "", stage, List.of()), 12000);
        }
    }

    private void measure(String name, McpFacet facet, int limit) throws Exception {
        var mapper = McpJsonDefaults.getMapper();
        var tools = Arrays.stream(values()).filter(tool -> facet == null || facet.allows(writer, tool))
                .map(tool -> Tool.builder().name(tool.toolName()).description(tool.description)
                        .inputSchema(mapper, schemas.contract(tool).wire())
                        .annotations(new ToolAnnotations(null, !tool.write, tool.canReplaceContent(), true, false, false))
                        .build()).toList();
        var json = mapper.writeValueAsString(Map.of("tools", tools));
        int chars = json.codePointCount(0, json.length());
        int bytes = json.getBytes(StandardCharsets.UTF_8).length;
        System.out.printf("PROFILE %s %d %d %d %.0f %.0f%n", name, tools.size(), chars, bytes,
                Math.ceil(chars / 3.5), Math.ceil(chars / 4.0));
        if (limit > 0) {
            assertThat(Math.ceil(chars / 3.5)).as(name).isLessThanOrEqualTo(limit);
            assertThat(Math.ceil(chars / 4.0)).as(name).isLessThanOrEqualTo(limit);
            assertThat(Math.ceil(bytes / 3.5)).as(name + " UTF-8 字节").isLessThanOrEqualTo(limit);
        }
    }
}

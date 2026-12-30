package com.stonewu.fusion.service.mcp;

import java.nio.file.Files;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class McpSkillRegistrySyncTest {
    @Test
    void generatedBlockHasExactlyOneRowPerRegisteredToolWithCurrentAccessAndDescription() throws Exception {
        assertThat(McpProjectTool.values()).hasSize(215);
        var content = Files.readString(McpSkillRegistry.SKILL);
        assertThat(content).containsOnlyOnce(McpSkillRegistry.START).containsOnlyOnce(McpSkillRegistry.END);
        assertThat(content.substring(content.indexOf(McpSkillRegistry.START),
                content.indexOf(McpSkillRegistry.END) + McpSkillRegistry.END.length())).isEqualTo(McpSkillRegistry.render());
    }
}

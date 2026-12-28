package com.stonewu.fusion.service.mcp;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

final class McpSkillRegistry {
    static final Path SKILL = Path.of("../.agents/skills/fusion-multi-model-orchestration/SKILL.md");
    static final String START = "<!-- BEGIN MCP REGISTRY -->";
    static final String END = "<!-- END MCP REGISTRY -->";

    static String render() {
        var text = new StringBuilder(START).append("\n## 工具注册表（自动生成）\n\n")
                .append("| 工具名 | 权限 | 用途 |\n| --- | --- | --- |\n");
        for (var tool : McpProjectTool.values()) {
            text.append("| `").append(tool.toolName()).append("` | ").append(tool.write ? "写" : "读")
                    .append(" | ").append(tool.description.replace("|", "／")).append(" |\n");
        }
        return text.append(END).toString();
    }

    public static void main(String[] args) throws IOException {
        var skill = Files.readString(SKILL);
        int start = skill.indexOf(START);
        String updated = start < 0 ? skill.stripTrailing() + "\n\n" + render() + "\n"
                : skill.substring(0, start) + render() + skill.substring(skill.indexOf(END, start) + END.length());
        Files.writeString(SKILL, updated);
    }
}

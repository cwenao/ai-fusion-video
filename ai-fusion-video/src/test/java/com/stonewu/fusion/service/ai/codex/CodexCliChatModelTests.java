package com.stonewu.fusion.service.ai.codex;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.common.BusinessException;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ToolSchema;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CodexCliChatModelTests {
    private static final String COMPLETED = """
            {"type":"turn.completed","usage":{"input_tokens":18,"cached_input_tokens":4,"output_tokens":2}}
            """;
    private static final List<Msg> MESSAGES = List.of(Msg.builder().role(MsgRole.USER)
            .content(TextBlock.builder().text("Project summary").build()).build());
    private static final ToolSchema TOOL = ToolSchema.builder().name("read_project")
            .description("Read project details").parameters(Map.of("type", "object")).build();

    private final ObjectMapper json = new ObjectMapper();
    private final CodexCliRuntime runtime = mock(CodexCliRuntime.class);
    private final CodexCliChatModel model = new CodexCliChatModel(runtime, json);

    /** 发送正文与计量之前等待完成事件，避免把过程中断前的评论当成最终答案。 */
    @Test
    void returnsFinalMessageAndUsageOnlyForCompletedTurns() throws Exception {
        var output = item("I will read the summary.") + item("OK") + COMPLETED;
        when(runtime.complete(anyString(), isNull())).thenReturn(output, item("incomplete"));

        var response = model.stream(MESSAGES, List.of(), null).blockLast(Duration.ofSeconds(5));
        assertThat(response.getContent()).singleElement().isInstanceOfSatisfying(TextBlock.class, text ->
                assertThat(text.getText()).isEqualTo("OK"));
        assertThat(response.getFinishReason()).isEqualTo("stop");
        assertThat(response.getUsage().getInputTokens()).isEqualTo(18);
        assertThat(response.getUsage().getCachedTokens()).isEqualTo(4);
        assertThat(response.getUsage().getOutputTokens()).isEqualTo(2);
        assertThatThrownBy(() -> model.stream(MESSAGES, List.of(), null).blockLast(Duration.ofSeconds(5)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("响应不完整");
    }

    /** 只把本轮声明的调用交给工具权限链，拒绝异名工具和无效参数。 */
    @Test
    void acceptsOnlyDeclaredToolsWithObjectArguments() throws Exception {
        when(runtime.complete(anyString(), anyString())).thenReturn(
                toolCall("read_project", "{\"projectId\":42}"),
                toolCall("other_tool", "{}"),
                toolCall("read_project", "[]"));

        var response = model.stream(MESSAGES, List.of(TOOL), null).blockLast(Duration.ofSeconds(5));
        assertThat(response.getFinishReason()).isEqualTo("tool_calls");
        assertThat(response.getContent()).singleElement().isInstanceOfSatisfying(ToolUseBlock.class, tool -> {
            assertThat(tool.getName()).isEqualTo("read_project");
            assertThat(tool.getInput()).containsEntry("projectId", 42);
        });
        for (int call = 0; call < 2; call++) {
            assertThatThrownBy(() -> model.stream(MESSAGES, List.of(TOOL), null).blockLast(Duration.ofSeconds(5)))
                    .isInstanceOf(BusinessException.class).hasMessageContaining("格式无效");
        }
    }

    private String toolCall(String name, String arguments) throws Exception {
        return item(json.writeValueAsString(Map.of("text", "", "toolCalls",
                List.of(Map.of("name", name, "arguments", arguments))))) + COMPLETED;
    }

    private String item(String text) throws Exception {
        return json.writeValueAsString(Map.of("type", "item.completed",
                "item", Map.of("type", "agent_message", "text", text))) + "\n";
    }
}

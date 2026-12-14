package com.stonewu.fusion.service.ai.codex;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.common.BusinessException;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ThinkingBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ChatModelBase;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.ChatUsage;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.ToolChoice;
import io.agentscope.core.model.ToolSchema;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Codex 负责推理；声明的融光工具仍由 AgentScope 按现有权限执行。 */
final class CodexCliChatModel extends ChatModelBase {
    private final CodexCliRuntime runtime;
    private final ObjectMapper json;

    CodexCliChatModel(CodexCliRuntime runtime, ObjectMapper json) {
        this.runtime = runtime;
        this.json = json;
        setNativeStructuredOutput(false);
    }

    @Override
    public String getModelName() {
        return CodexLocalAgent.MODEL_CODE;
    }

    @Override
    protected Flux<ChatResponse> doStream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
        return Flux.defer(() -> {
            if (TransactionSynchronizationManager.isActualTransactionActive()) {
                return Flux.error(new IllegalStateException("Codex CLI cannot run inside a database transaction"));
            }
            return Mono.fromCallable(() -> respond(messages, tools, options))
                    .subscribeOn(Schedulers.boundedElastic()).flux();
        });
    }

    private ChatResponse respond(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options)
            throws JsonProcessingException {
        var transcript = messages.stream().map(this::message).toList();
        ToolChoice choice = options == null ? null : options.getToolChoice();
        List<ToolSchema> allowed = switch (choice) {
            case ToolChoice.None ignored -> List.of();
            case ToolChoice.Specific specific -> tools.stream()
                    .filter(tool -> specific.toolName().equals(tool.getName())).toList();
            case null, default -> tools;
        };
        boolean required = choice instanceof ToolChoice.Required || choice instanceof ToolChoice.Specific;
        if (required && allowed.isEmpty()) {
            throw new BusinessException(400, "指定的融光工具当前不可用");
        }
        var toolNames = allowed.stream().map(ToolSchema::getName).toList();
        var declaredTools = allowed.stream().map(this::toolDeclaration).toList();
        var request = json.writeValueAsString(Map.of("messages", transcript, "tools", declaredTools));
        String instruction = allowed.isEmpty()
                ? "Answer the conversation with text."
                : "Follow the conversation. To call a listed Fusion tool, return its name and a JSON object encoded "
                        + "as the arguments string in toolCalls. Fusion executes the tool and supplies its result. "
                        + (required ? "You must call a listed tool."
                                : "For a direct answer, return it as text and use an empty toolCalls array.");
        var result = parse(runtime.complete(instruction + "\n\n" + request,
                allowed.isEmpty() ? null : responseSchema(toolNames)));
        if (allowed.isEmpty()) {
            return response(List.of(TextBlock.builder().text(result.text()).build()), result.usage(), false);
        }
        return structuredResponse(result, toolNames, required);
    }

    Reply parse(String output) {
        String text = null;
        ChatUsage usage = null;
        var lines = output.lines().iterator();
        while (lines.hasNext()) {
            JsonNode event = read(lines.next());
            switch (event.path("type").asText()) {
                case "item.completed" -> {
                    JsonNode item = event.path("item");
                    if ("agent_message".equals(item.path("type").asText())) {
                        text = item.path("text").asText();
                    }
                }
                case "turn.completed" -> {
                    JsonNode tokens = event.path("usage");
                    if (!tokens.path("input_tokens").canConvertToInt()
                            || !tokens.path("output_tokens").canConvertToInt()) {
                        throw invalidResponse();
                    }
                    usage = ChatUsage.builder().inputTokens(tokens.path("input_tokens").asInt())
                            .cachedTokens(tokens.path("cached_input_tokens").asInt())
                            .outputTokens(tokens.path("output_tokens").asInt()).build();
                }
                case "turn.failed" -> throw new BusinessException(502, "Codex 本次生成失败，请检查后端连接后重试");
                default -> {
                    // 忽略过程事件，正文只采用完成轮次的最后一条消息。
                }
            }
        }
        if (text == null || text.isBlank() || usage == null) {
            throw invalidResponse();
        }
        return new Reply(text, usage);
    }

    private ChatResponse structuredResponse(Reply result, List<String> toolNames, boolean required) {
        JsonNode value = read(result.text());
        var calls = value.path("toolCalls");
        var answer = value.path("text");
        if (!calls.isArray() || !answer.isTextual() || (calls.isEmpty() && (required || answer.asText().isBlank()))) {
            throw invalidResponse();
        }
        var blocks = new ArrayList<ContentBlock>();
        if (!answer.asText().isBlank()) {
            blocks.add(TextBlock.builder().text(answer.asText()).build());
        }
        for (JsonNode call : calls) {
            String name = call.path("name").asText();
            String arguments = call.path("arguments").asText();
            JsonNode object = read(arguments);
            if (!toolNames.contains(name) || !object.isObject()) {
                throw invalidResponse();
            }
            var input = new LinkedHashMap<String, Object>();
            object.fields().forEachRemaining(field ->
                    input.put(field.getKey(), json.convertValue(field.getValue(), Object.class)));
            blocks.add(ToolUseBlock.builder().id(UUID.randomUUID().toString()).name(name)
                    .input(input).content(arguments).build());
        }
        return response(blocks, result.usage(), !calls.isEmpty());
    }

    private ChatResponse response(List<ContentBlock> blocks, ChatUsage usage, boolean callsTools) {
        return ChatResponse.builder().id(UUID.randomUUID().toString()).content(blocks)
                .usage(usage).finishReason(callsTools ? "tool_calls" : "stop").build();
    }

    private String responseSchema(List<String> toolNames) throws JsonProcessingException {
        var call = Map.of("type", "object", "additionalProperties", false, "required", List.of("name", "arguments"),
                "properties", Map.of("name", Map.of("type", "string", "enum", toolNames),
                        "arguments", Map.of("type", "string")));
        return json.writeValueAsString(Map.of(
                "type", "object", "additionalProperties", false, "required", List.of("text", "toolCalls"),
                "properties", Map.of("text", Map.of("type", "string"),
                        "toolCalls", Map.of("type", "array", "items", call))));
    }

    private ObjectNode message(Msg message) {
        var entry = json.createObjectNode().put("role", message.getRole().name());
        var content = entry.putArray("content");
        for (ContentBlock block : message.getContent()) {
            switch (block) {
                case TextBlock text -> content.addObject().put("text", text.getText());
                case ToolUseBlock tool -> content.addObject().put("tool", tool.getName()).put("id", tool.getId())
                        .set("arguments", json.valueToTree(tool.getInput()));
                case ToolResultBlock result -> {
                    var tool = content.addObject().put("toolResult", result.getId()).put("name", result.getName())
                            .put("state", result.getState().name());
                    var output = tool.putArray("output");
                    for (ContentBlock item : result.getOutput()) {
                        if (item instanceof TextBlock text) {
                            output.add(text.getText());
                        }
                    }
                }
                case ThinkingBlock ignored -> {
                    // 隐式推理无需带入下一次独立调用。
                }
                default -> throw new BusinessException(400, "本地 Codex 仅支持文本输入，请移除附件后重试");
            }
        }
        return entry;
    }

    private JsonNode toolDeclaration(ToolSchema tool) {
        return json.createObjectNode().put("name", tool.getName()).put("description", tool.getDescription())
                .set("parameters", json.valueToTree(tool.getParameters()));
    }

    private JsonNode read(String value) {
        try {
            JsonNode parsed = json.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(value);
            if (parsed == null || parsed.isMissingNode()) {
                throw invalidResponse();
            }
            return parsed;
        } catch (JsonProcessingException invalid) {
            throw invalidResponse();
        }
    }

    private BusinessException invalidResponse() {
        return new BusinessException(502, "Codex 响应不完整或格式无效，请重试");
    }

    record Reply(String text, ChatUsage usage) {
    }
}

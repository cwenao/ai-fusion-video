package com.stonewu.fusion.service.ai.codex;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.controller.ai.vo.RemoteModelVO;
import com.stonewu.fusion.service.ai.provider.AiProvider;
import com.stonewu.fusion.service.ai.provider.AiProviderContext;
import io.agentscope.core.model.ChatModelBase;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.stream.Collectors;

@Component
@RequiredArgsConstructor
public class CodexCliAiProvider implements AiProvider {
    private final CodexCliRuntime runtime;
    private final ObjectMapper json;

    @Override
    public boolean supports(String platform) {
        return CodexLocalAgent.PROVIDER_ID.equals(platform);
    }

    @Override
    public ChatModel createChatModel(AiProviderContext context) {
        var model = new CodexCliChatModel(runtime, json);
        return prompt -> {
            String messages = prompt.getInstructions().stream()
                    .map(message -> message.getMessageType().getValue() + ": " + message.getText())
                    .collect(Collectors.joining("\n"));
            String text = model.parse(runtime.complete(messages, null)).text();
            return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
        };
    }

    @Override
    public ChatModelBase createAgentScopeModel(AiProviderContext context) {
        return new CodexCliChatModel(runtime, json);
    }

    @Override
    public List<RemoteModelVO> listRemoteModels(AiProviderContext context) {
        throw new BusinessException(400, "请通过「发现本地 Agent」添加本地 Codex");
    }
}

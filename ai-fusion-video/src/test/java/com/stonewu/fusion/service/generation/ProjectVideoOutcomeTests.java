package com.stonewu.fusion.service.generation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.controller.ai.vo.AiChatReqVO;
import com.stonewu.fusion.entity.ai.AgentRun;
import com.stonewu.fusion.enums.ai.AgentRunStatus;
import com.stonewu.fusion.enums.ai.AgentRuntimeErrorCode;
import com.stonewu.fusion.enums.ai.AgentTerminalOutputType;
import com.stonewu.fusion.mapper.ai.AgentRunMapper;
import com.stonewu.fusion.service.ai.agentscope.kernel.AgentPromptVariables;
import com.stonewu.fusion.service.ai.agentscope.state.StateStoreSlot;
import com.stonewu.fusion.service.ai.run.kernel.AgentKernelSnapshotPayload;
import com.stonewu.fusion.service.ai.run.model.AgentEventEnvelope;
import com.stonewu.fusion.service.ai.run.model.RunTerminalRequest;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 模型可以解释缺少资源后正常结束，但没有交付的镜头必须让调用方看到失败。 */
class ProjectVideoOutcomeTests {
    private final ObjectMapper mapper = new ObjectMapper();
    private final AgentRunMapper runs = mock(AgentRunMapper.class);

    @Test
    void blockedExecutorEmitsErrorWithParentIdentityEvenWhenModelReturnsDone() throws Exception {
        var result = finish("storyboard_video_executor", Map.of(), null, Set.of());
        assertThat(result.terminalStatus()).isEqualTo(AgentRunStatus.FAILED);
        assertThat(result.errorCode()).isEqualTo(AgentRuntimeErrorCode.VIDEO_GENERATION_INCOMPLETE);
        assertThat(result.terminalEnvelope().parentToolCallId()).isEqualTo("call-1");
        assertThat(result.terminalEnvelope().payload().path("outputType").asText()).isEqualTo("ERROR");
        assertThat(result.terminalEnvelope().payload().path("error").asText()).isEqualTo(result.errorMessage());
    }

    @Test
    void partialDeliveryFailsAndListsOnlyTheMissingShots() throws Exception {
        Map<String, Object> context = Map.of("selectedStoryboardItemIds", List.of(31, 32), "promptOnly", false);
        var partial = finish("storyboard_video_gen", context, null, Set.of(31L, 33L));
        assertThat(partial.terminalStatus()).isEqualTo(AgentRunStatus.FAILED);
        assertThat(partial.errorMessage()).contains("#32").doesNotContain("#31", "#33");
        assertThat(finish("storyboard_video_gen", context, null, Set.of(31L, 32L)).terminalStatus())
                .isEqualTo(AgentRunStatus.COMPLETED);
    }

    @Test
    void onlyExplicitPromptTasksAndServerVerifiedSkipsCanFinishWithoutGeneratingVideo() throws Exception {
        var prompts = finish("storyboard_video_gen", Map.of("selectedStoryboardItemIds", List.of(31),
                "promptOnly", true), null, Set.of());
        assertThat(prompts.terminalStatus()).isEqualTo(AgentRunStatus.COMPLETED);
        Map<String, Object> existing = Map.of("selectedStoryboardItemIds", List.of(31),
                "existingStoryboardItemIds", List.of(31));
        var scope = new ProjectGenerationScope(11, ProjectMediaPipeline.VIDEO, 24L, List.of(31L), false, "hash", "web:u:1:t:0");
        assertThat(finish("storyboard_video_gen", existing, scope, Set.of()).terminalStatus())
                .isEqualTo(AgentRunStatus.COMPLETED);
        assertThat(finish("storyboard_video_gen", existing, null, Set.of()).terminalStatus())
                .isEqualTo(AgentRunStatus.FAILED);
    }

    private RunTerminalRequest finish(String type, Map<String, Object> context,
                                      ProjectGenerationScope scope, Set<Long> written) throws Exception {
        var req = new AiChatReqVO().setAgentType(type).setProjectId(11L).setContext(context);
        var variables = new HashMap<>(AgentPromptVariables.fromRequest(req));
        ProjectVideoOutcome.freeze(req, scope, variables, mapper);
        var snapshot = new AgentKernelSnapshotPayload(2, type, "video", "description", "prompt", variables,
                3, "config", 1, "provider", "model", mapper.createObjectNode(), List.of(), "test");
        var run = AgentRun.builder().runId("run").userId(8L).projectId(11L).agentType(type)
                .agentDefinitionSnapshotJson(mapper.writeValueAsString(snapshot))
                .deadlineAt(LocalDateTime.now().plusMinutes(5)).build();
        boolean child = type.equals("storyboard_video_executor");
        var event = new AgentEventEnvelope("event", "DONE", "agent", null, null, null,
                child ? "call-1" : null, child ? "generate_storyboard_video" : null,
                "DONE", mapper.createObjectNode().put("outputType", "DONE"), Instant.now());
        var done = new RunTerminalRequest("run", new StateStoreSlot("8", "session"), Set.of(AgentRunStatus.RUNNING),
                AgentRunStatus.COMPLETED, AgentTerminalOutputType.DONE, null, null, event);
        when(runs.videoWritebacks("run", 11L, 8L)).thenReturn(written);
        return ProjectVideoOutcome.verify(run, done, runs, mapper);
    }
}

package com.stonewu.fusion.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.controller.ai.vo.AiChatReqVO;
import com.stonewu.fusion.entity.ai.AgentRun;
import com.stonewu.fusion.enums.ai.AgentRunStatus;
import com.stonewu.fusion.enums.ai.AgentRuntimeErrorCode;
import com.stonewu.fusion.enums.ai.AgentTerminalOutputType;
import com.stonewu.fusion.mapper.ai.AgentRunMapper;
import com.stonewu.fusion.repository.ai.AgentEventRepository;
import com.stonewu.fusion.repository.ai.MySqlAgentEventRepository;
import com.stonewu.fusion.service.ai.agentscope.state.StateStoreSlot;
import com.stonewu.fusion.service.ai.run.AgentEventEnvelopeSanitizer;
import com.stonewu.fusion.service.ai.run.kernel.AgentKernelSnapshotPayload;
import com.stonewu.fusion.service.ai.run.model.AgentEventEnvelope;
import com.stonewu.fusion.service.ai.run.model.RunTerminalRequest;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasValueType;
import com.stonewu.fusion.service.generation.ProjectVideoOutcome;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.resource.ResourceCommandService;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.service.resource.model.ResourcePatchCommand;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.stonewu.fusion.integration.MediaResourceTestContext.*;
import static org.assertj.core.api.Assertions.assertThat;

/** 真实回填命令必须同时被子任务和所属根运行识别，不能用其他运行写入的旧片报成功。 */
final class VideoCompletionChecks {
    private final AgentRunMapper runs = context.getBean(AgentRunMapper.class);
    private final AgentEventRepository events = context.getBean(AgentEventRepository.class);
    private final CanvasJson json = context.getBean(CanvasJson.class);

    static void verify(long shot, String media) {
        context.register(AgentEventEnvelopeSanitizer.class, MySqlAgentEventRepository.class);
        new VideoCompletionChecks().check(shot, media);
    }

    private void check(long shot, String media) {
        var root = start(shot, null);
        var executor = start(shot, root.getRunId());
        context.getBean(ResourceCommandService.class).patch(new ResourcePatchCommand(
                "storyboard-video:" + id(), CanvasValueType.SHOT, shot, 0,
                json.object(Map.of("generatedVideoUrl", MediaReference.of(media), "videoPrompt", "镜头拉远"))),
                new ResourceCommandContext(OWNER, "system", null, executor.getRunId(), id(), null, null));
        assertThat(finish(executor)).isEqualTo("DONE");
        assertThat(finish(root)).isEqualTo("DONE");
        var blocked = start(shot, null);
        assertThat(finish(blocked)).isEqualTo("ERROR");
        var state = runs.selectByRunId(blocked.getRunId());
        assertThat(state.getStatus()).isEqualTo("FAILED");
        assertThat(state.getErrorCode()).isEqualTo(AgentRuntimeErrorCode.VIDEO_GENERATION_INCOMPLETE.getCode());
        assertThat(state.getErrorMessage()).contains("#" + shot);
    }

    private AgentRun start(long shot, String parent) {
        var now = runs.selectDatabaseNow();
        String runId = id();
        String type = parent == null ? "storyboard_video_gen" : "storyboard_video_executor";
        var input = new AiChatReqVO().setProjectId(71L).setAgentType(type)
                .setContext(Map.of("selectedStoryboardItemIds", List.of(shot)));
        var variables = new HashMap<String, String>();
        ProjectVideoOutcome.freeze(input, null, variables, context.getBean(ObjectMapper.class));
        var snapshot = new AgentKernelSnapshotPayload(2, type, "video", "description", "prompt", variables,
                3, "config", 1, "provider", "model", json.object(Map.of()), List.of(), "test");
        var run = AgentRun.builder().runId(runId).conversationId(runId).userId(OWNER.userId()).projectId(71L)
                .agentType(type).kernelFingerprint("test").agentDefinitionSnapshotJson(json.write(snapshot))
                .agentStateSessionId(runId).status("RUNNING").ownerInstanceId("worker").ownerEpoch(1L)
                .parentRunId(parent).parentToolCallId(parent == null ? null : id())
                .agentName(parent == null ? null : "generate_storyboard_video")
                .leaseUntil(now.plusMinutes(5)).deadlineAt(now.plusMinutes(5)).startedAt(now).build();
        runs.insert(run);
        return run;
    }

    private String finish(AgentRun run) {
        var envelope = new AgentEventEnvelope(id(), "DONE", "agent", null, null, null, run.getParentToolCallId(),
                run.getAgentName(), "DONE", json.object(Map.of("outputType", "DONE")), Instant.now());
        var request = new RunTerminalRequest(run.getRunId(), new StateStoreSlot(run.getUserId().toString(),
                run.getAgentStateSessionId()), Set.of(AgentRunStatus.RUNNING), AgentRunStatus.COMPLETED,
                AgentTerminalOutputType.DONE, null, null, envelope);
        return events.terminateOwnedTx(request, "worker", 1).orElseThrow().outputType();
    }
}

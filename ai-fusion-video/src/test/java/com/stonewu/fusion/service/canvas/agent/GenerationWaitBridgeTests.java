package com.stonewu.fusion.service.canvas.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.config.AgentScopeV2Properties;
import com.stonewu.fusion.entity.ai.AgentRun;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.service.ai.AiModelService;
import com.stonewu.fusion.service.ai.ToolExecutionContext;
import com.stonewu.fusion.service.ai.ToolExecutorRegistry;
import com.stonewu.fusion.service.ai.agentscope.context.AgentScopeRuntimeContextRequest;
import com.stonewu.fusion.service.ai.agentscope.kernel.AgentKernelSpecFactory;
import com.stonewu.fusion.service.ai.agentscope.permission.ToolExecutionMode;
import com.stonewu.fusion.service.ai.run.AgentExecutionRuntimeContextRequests;
import com.stonewu.fusion.service.ai.run.AgentRuntimeInstanceIdentity;
import com.stonewu.fusion.service.ai.run.AgentWaitingStatePort;
import com.stonewu.fusion.service.ai.run.RunExecutionSupervisor;
import com.stonewu.fusion.service.ai.run.kernel.AgentKernelSnapshotBuilder;
import com.stonewu.fusion.service.ai.run.kernel.AgentKernelSnapshotPayload;
import com.stonewu.fusion.service.ai.run.kernel.CanonicalAgentKernelSnapshotBuilder;
import com.stonewu.fusion.service.ai.run.kernel.ToolManifestSnapshot;
import com.stonewu.fusion.service.ai.run.model.PendingExternalExecution;
import com.stonewu.fusion.service.ai.run.model.ResumeAgentExecutionCommand;
import com.stonewu.fusion.service.ai.run.model.ResumeExternalCommand;
import com.stonewu.fusion.service.ai.run.model.ResumedAgentRun;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.generation.ProjectMediaCompletion;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultState;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class GenerationWaitBridgeTests {
    @Test
    @DisplayName("其他任务仍在检查时，已入库的视频结果能够恢复原子任务")
    void deliversSavedVideoResultWhileOtherRunsAreWaiting() throws InterruptedException {
        var mapper = new ObjectMapper();
        var queue = mock(CanvasAgentWaitRepository.class);
        var identity = mock(AgentRuntimeInstanceIdentity.class);
        var runtimeContexts = mock(AgentExecutionRuntimeContextRequests.class);
        var supervisor = mock(RunExecutionSupervisor.class);
        when(identity.value()).thenReturn("waiter");

        var checkStarted = new CountDownLatch(1);
        var releaseChecks = new CountDownLatch(1);
        when(queue.waiting()).thenReturn(List.of("wait-1", "wait-2", "wait-3", "wait-4"));
        when(queue.deferCheck(anyString())).thenAnswer(ignored -> {
            checkStarted.countDown();
            releaseChecks.await();
            return null;
        });

        var snapshots = new CanonicalAgentKernelSnapshotBuilder(mapper);
        var snapshot = snapshots.build(new AgentKernelSnapshotPayload(2, "video", "视频生成", "生成分镜视频",
                "使用原任务结果", Map.of(AgentKernelSpecFactory.TOOL_EXECUTION_MODE_VARIABLE, "FULL_ACCESS"),
                20, "7", 1, "test", "test", mapper.createObjectNode(),
                List.of(new ToolManifestSnapshot("generate_video", "a".repeat(64), true, true, "1")), "test"));
        var now = Instant.now();
        var resumed = new ResumedAgentRun("video-run", "conversation", "session",
                snapshot.fingerprint(), snapshot.snapshotJson(), 3, "waiter", 3,
                now.plusSeconds(30), now.plusSeconds(120));
        when(queue.dispatching("waiter")).thenReturn(List.of(resumed.runId()));
        when(queue.claim(resumed.runId(), "waiter")).thenReturn(new CanvasAgentWaitRepository.Dispatch(resumed, """
                {"results":[{"toolCallId":"video-call","toolName":"generate_video",
                "result":{"status":"success","state":"SUCCEEDED"}}]}
                """, 5));
        when(runtimeContexts.forResume(resumed, "video", ToolExecutionMode.FULL_ACCESS))
                .thenReturn(Mono.just(mock(AgentScopeRuntimeContextRequest.class)));
        when(supervisor.resume(any())).thenReturn(Mono.empty());

        var bridge = new CanvasAgentWaitBridge(mock(CanvasChildAwait.class), queue,
                mock(CanvasAgentScopeService.class), mock(ToolExecutorRegistry.class), mock(AiModelService.class),
                mock(AgentWaitingStatePort.class), runtimeContexts, supervisor, snapshots, identity,
                new AgentScopeV2Properties(), new CanvasJson(mapper), mapper, mock(ProjectMediaCompletion.class));
        try {
            bridge.tick();
            assertThat(checkStarted.await(2, TimeUnit.SECONDS)).isTrue();
            verify(queue, timeout(2000)).clear(resumed.runId(), resumed.newOwnerEpoch(), 5L);
            var resume = ArgumentCaptor.forClass(ResumeAgentExecutionCommand.class);
            verify(supervisor).resume(resume.capture());
            assertThat(resume.getValue().run().runId()).isEqualTo("video-run");
            var receipt = resume.getValue().messages().getFirst().getFirstContentBlock(ToolResultBlock.class);
            assertThat(receipt.getId()).isEqualTo("video-call");
            assertThat(receipt.getState()).isEqualTo(ToolResultState.SUCCESS);
        } finally {
            releaseChecks.countDown();
            bridge.close();
        }
    }

    @Test
    @DisplayName("无画布任务释放 owner 后仍保留原运行身份读取，完成后只恢复原等待调用")
    void resumesOrdinaryGenerationUsingItsPersistedRunScopeWithoutAWriteLease() throws Exception {
        var mapper = new ObjectMapper();
        var json = new CanvasJson(mapper);
        var queue = mock(CanvasAgentWaitRepository.class);
        var tools = mock(ToolExecutorRegistry.class);
        var models = mock(AiModelService.class);
        var waiting = mock(AgentWaitingStatePort.class);
        var identity = mock(AgentRuntimeInstanceIdentity.class);
        when(identity.value()).thenReturn("waiter");
        var tool = mock(CanvasExternalTool.class);
        when(tools.findExecutor("await_generation_task")).thenReturn(tool);
        var model = AiModel.builder().id(7L).build();
        when(models.getById(7L)).thenReturn(model);
        var snapshot = new AgentKernelSnapshotPayload(2, "asset", "asset", "资产生成", "等待原任务", 20,
                "7", 1, "test", "test", mapper.createObjectNode(),
                List.of(new ToolManifestSnapshot("await_generation_task", "a".repeat(64), true, true, "1")), "1.3.1");
        var run = AgentRun.builder().runId("asset-run").userId(7L).actorTeamId(81L).projectId(5L)
                .status("WAITING_EXTERNAL").ownerInstanceId(null).ownerEpoch(1L)
                .deadlineAt(LocalDateTime.now(ZoneOffset.UTC).plusMinutes(2))
                .waitingToolCallId("reply").agentStateSessionId("session")
                .agentDefinitionSnapshotJson(json.write(snapshot)).build();
        when(queue.deferCheck("asset-run")).thenReturn(run);
        when(waiting.getPendingExternalAuthorized("asset-run", 7L, "reply")).thenReturn(Mono.just(
                new PendingExternalExecution("reply", "await_canvas_run",
                        "{\"toolCalls\":[{\"id\":\"wait-call\",\"name\":\"await_generation_task\",\"input\":{\"submissionId\":\"accepted\"}}]}",
                        Instant.now().plusSeconds(120))));
        when(tool.poll(any(), any())).thenReturn(null, Map.of("state", "SUCCEEDED", "outputs", List.of()));
        when(waiting.resumeExternal(any())).thenReturn(Mono.empty());
        var bridge = new CanvasAgentWaitBridge(mock(CanvasChildAwait.class), queue, mock(CanvasAgentScopeService.class),
                tools, models, waiting, mock(AgentExecutionRuntimeContextRequests.class), mock(RunExecutionSupervisor.class),
                mock(AgentKernelSnapshotBuilder.class), identity, new AgentScopeV2Properties(), json, mapper, mock(ProjectMediaCompletion.class));
        try {
            bridge.check("asset-run");
            verify(waiting, never()).resumeExternal(any());
            bridge.check("asset-run");
            var contexts = ArgumentCaptor.forClass(ToolExecutionContext.class);
            verify(tool, times(2)).poll(any(), contexts.capture());
            var context = contexts.getValue();
            assertThat(context.getCanvasScope()).isNull();
            assertThat(context.getAgentSessionId()).isEqualTo("session");
            assertThat(context.requireMutationContext().agentRunId()).isEqualTo("asset-run");
            assertThat(context.requireMutationContext().actor().teamId()).isEqualTo(81L);
            assertThat(context.requireMutationContext().ownerInstanceId()).isNull();
            var resume = ArgumentCaptor.forClass(ResumeExternalCommand.class);
            verify(waiting).resumeExternal(resume.capture());
            assertThat(resume.getValue().runId()).isEqualTo("asset-run");
            assertThat(resume.getValue().toolCallId()).isEqualTo("reply");
            var delivered = mapper.readTree(resume.getValue().resultPayloadJson()).path("results").get(0);
            assertThat(delivered.path("toolCallId").asText()).isEqualTo("wait-call");
            assertThat(delivered.path("result").path("state").asText()).isEqualTo("SUCCEEDED");
        } finally {
            bridge.close();
        }
    }
}

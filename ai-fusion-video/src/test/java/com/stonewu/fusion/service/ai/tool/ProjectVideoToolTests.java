package com.stonewu.fusion.service.ai.tool;

import cn.hutool.json.JSONUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.controller.ai.vo.AiChatReqVO;
import com.stonewu.fusion.entity.ai.AgentRun;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.entity.generation.VideoTask;
import com.stonewu.fusion.mapper.ai.AgentRunMapper;
import com.stonewu.fusion.mapper.project.ProjectMapper;
import com.stonewu.fusion.service.ai.AiModelService;
import com.stonewu.fusion.service.ai.ApiConfigService;
import com.stonewu.fusion.service.ai.ModelPresetService;
import com.stonewu.fusion.service.ai.ToolExecutionContext;
import com.stonewu.fusion.service.ai.agentscope.kernel.AgentPromptVariables;
import com.stonewu.fusion.service.ai.model.AiModelMetadataResolver;
import com.stonewu.fusion.service.ai.run.kernel.AgentKernelSnapshotPayload;
import com.stonewu.fusion.service.ai.tool.generation.GenerateVideoToolExecutor;
import com.stonewu.fusion.service.ai.tool.generation.GetGenerationModelCapabilitiesToolExecutor;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.agent.node.CanvasAgentNodeGeneration;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.canvas.model.CanvasValueType;
import com.stonewu.fusion.service.generation.GenerationKind;
import com.stonewu.fusion.service.generation.GenerationModelCapabilityService;
import com.stonewu.fusion.service.generation.ProjectMediaCompletion;
import com.stonewu.fusion.service.generation.ProjectMediaOptions;
import com.stonewu.fusion.service.generation.StoryboardVideoReferences;
import com.stonewu.fusion.service.generation.job.GenerationSubmissionService;
import com.stonewu.fusion.service.generation.review.GenerationReviewAdmission;
import com.stonewu.fusion.service.project.ProjectArtStyleInfo;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.service.resource.model.ResourceHeader;
import com.stonewu.fusion.service.resource.model.ResourceSnapshot;
import com.stonewu.fusion.service.storyboard.StoryboardAssetReferences;
import io.agentscope.core.tool.ToolSuspendException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ProjectVideoToolTests {
    private final LocalDateTime deadline = LocalDateTime.now().plusMinutes(15);
    private final ObjectMapper mapper = new ObjectMapper();
    private final CanvasJson json = new CanvasJson(mapper);
    private final AiModelService models = mock(AiModelService.class);
    private final AgentRunMapper runs = mock(AgentRunMapper.class);
    private final ProjectMediaOptions options = new ProjectMediaOptions(runs, models, json);
    private final GenerationModelCapabilityService capabilities = new GenerationModelCapabilityService(
            new AiModelMetadataResolver(mock(ApiConfigService.class)), mock(ModelPresetService.class));
    private final CanvasAgentNodeGeneration canvas = mock(CanvasAgentNodeGeneration.class);
    private final GenerationSubmissionService submissions = mock(GenerationSubmissionService.class);
    private final ProjectMediaCompletion completion = mock(ProjectMediaCompletion.class);
    private final StoryboardAssetReferences assets = mock(StoryboardAssetReferences.class);
    private final GetGenerationModelCapabilitiesToolExecutor query =
            new GetGenerationModelCapabilitiesToolExecutor(models, capabilities, canvas, options);
    private final GenerateVideoToolExecutor generate = new GenerateVideoToolExecutor(models,
            submissions, mock(GenerationReviewAdmission.class),
            capabilities, json, canvas, completion, options,
            new StoryboardVideoReferences(assets, mock(ProjectMapper.class), mock(ProjectArtStyleInfo.class)));

    @Test
    void batchUsesTheSelectedModelsFrameSupportAndIdForEveryShotEvenWhenDefaultDiffers() {
        var chosen = AiModel.builder().id(42L).modelType(3).status(1).name("首帧视频")
                .config("{\"supportFirstFrame\":true}").build();
        var other = AiModel.builder().id(99L).modelType(3).status(1).name("文生视频").build();
        when(models.getById(42L)).thenReturn(chosen);
        when(models.getById(99L)).thenReturn(other);
        when(models.getDefaultByType(3)).thenReturn(other);
        start(Map.of("videoModelId", 42, "selectedStoryboardItemIds", List.of(75, 76)));

        for (long shot : List.of(75L, 76L)) {
            var context = child(shot);
            var result = JSONUtil.parseObj(query.execute(shot == 75 ? "{}" : "{\"modelType\":\"video\"}", context));
            var video = result.getJSONObject("video");
            assertThat(video.getLong("modelId")).isEqualTo(42L);
            assertThat(video.getBool("supportsFirstFrame")).isTrue();
            assertThat(JSONUtil.parseObj(query.execute("{\"modelId\":99}", context)).getStr("status"))
                    .isEqualTo("error");

            when(submissions.routedModel(5L, shot, "shot-" + shot)).thenReturn(chosen);
            var task = submit(shot, context);
            assertThat(task.getModelId()).isEqualTo(42L);
            assertThat(task.getFirstFrameImageUrl()).isEqualTo("media://frame-" + shot);
            assertThat(task.getPrompt()).isEqualTo("镜头拉远 " + shot);
        }
    }

    @Test
    void rejectsWrongModelTypeBeforeStartingAndNeverSwitchesAfterDisablingASelection() {
        when(models.getById(11L)).thenReturn(AiModel.builder().id(11L).modelType(1).status(1).build());
        assertThrows(BusinessException.class, () -> start(Map.of("videoModelId", 11)));

        var chosen = AiModel.builder().id(42L).modelType(3).status(1).build();
        when(models.getById(42L)).thenReturn(chosen);
        start(Map.of("videoModelId", 42));
        chosen.setStatus(0);
        when(models.getDefaultByType(3)).thenReturn(AiModel.builder().id(99L).modelType(3).status(1).build());
        var context = child(75L);
        var failure = JSONUtil.parseObj(generate.execute("{\"reviewTargetId\":75,\"expectedVersion\":4}", context));
        assertThat(failure.getStr("message")).contains("视频模型不可用");
        verifyNoInteractions(submissions);
    }

    @Test
    void projectRequestWithoutExplicitModelUsesTheShotRoute() {
        when(models.getDefaultByType(3)).thenReturn(AiModel.builder().id(99L).modelType(3).status(1).build());
        start(Map.of("selectedStoryboardItemIds", List.of(75)));
        when(submissions.routedModel(5L, 75L, "shot-75")).thenReturn(AiModel.builder().id(42L).modelType(3).status(1).build());
        assertThat(submit(75L, child(75L)).getModelId()).isEqualTo(42L);
    }

    private void start(Map<String, Object> parameters) {
        var request = new AiChatReqVO().setProjectId(5L).setAgentType("storyboard_video_gen")
                .setModelId(11L).setContext(parameters);
        ProjectMediaOptions.validateRequest(models, request.getAgentType(), parameters);
        var snapshot = new AgentKernelSnapshotPayload(2, request.getAgentType(), "分镜视频生成", "生成视频",
                "生成视频", AgentPromptVariables.fromRequest(request), 5, "11", 1, "test", "test",
                mapper.createObjectNode(), List.of(), "1.4.4");
        when(runs.selectByRunId("root")).thenReturn(AgentRun.builder().runId("root").projectId(5L)
                .agentType(request.getAgentType()).agentDefinitionSnapshotJson(json.write(snapshot))
                .deadlineAt(deadline).build());
    }

    private ToolExecutionContext child(long shot) {
        String id = "shot-" + shot;
        when(runs.selectByRunId(id)).thenReturn(AgentRun.builder().runId(id).projectId(5L)
                .agentType("storyboard_video_executor").parentRunId("root").deadlineAt(deadline).build());
        var mutation = new ResourceCommandContext(new CanvasActor(19L, null), "agent", null, id,
                "video-call", "worker", 1L);
        String first = "media://frame-" + shot;
        when(assets.mediaSource(first)).thenReturn(first);
        var target = new ResourceSnapshot(new ResourceHeader(CanvasValueType.SHOT, shot, 5L, 4, false),
                mapper.createObjectNode().put("firstFrameImageUrl", first).put("videoPrompt", "镜头拉远 " + shot));
        when(completion.requireTarget(eq(mutation), any(), eq(GenerationKind.VIDEO))).thenReturn(target);
        return ToolExecutionContext.forInvocation(19L, 1, 19L, mutation);
    }

    private VideoTask submit(long shot, ToolExecutionContext context) {
        String input = "{\"reviewTargetId\":" + shot + ",\"expectedVersion\":4}";
        assertThrows(ToolSuspendException.class, () -> generate.execute(input, context));
        var task = ArgumentCaptor.forClass(VideoTask.class);
        verify(submissions).video(task.capture(), any(), eq(context.getMutationContext()), isNull(), isNull());
        return task.getValue();
    }
}

package com.stonewu.fusion.integration;

import com.stonewu.fusion.service.generation.job.PaidDispatchService;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.entity.generation.GenerationSubmissionEntity;
import com.stonewu.fusion.entity.generation.RemoteGenerationJobEntity;
import com.stonewu.fusion.entity.generation.VideoItem;
import com.stonewu.fusion.mapper.generation.GenerationAttemptMapper;
import com.stonewu.fusion.mapper.generation.GenerationSubmissionMapper;
import com.stonewu.fusion.mapper.generation.RemoteGenerationJobMapper;
import com.stonewu.fusion.mapper.generation.VideoItemMapper;
import com.stonewu.fusion.service.ai.model.AiModelMetadataResolver;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasValueType;
import com.stonewu.fusion.service.generation.GenerationKind;
import com.stonewu.fusion.service.generation.GenerationModelCapabilityService;
import com.stonewu.fusion.service.generation.StoryboardVideoReferences;
import com.stonewu.fusion.service.generation.job.GenerationModelSnapshot;
import com.stonewu.fusion.service.generation.job.GenerationSubmission;
import com.stonewu.fusion.service.generation.job.GenerationSubmissionService;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.resource.ResourceQueryService;
import com.stonewu.fusion.service.storyboard.retake.StoryboardRetakes;

import java.util.List;
import java.util.Map;

import static com.stonewu.fusion.integration.MediaResourceTestContext.*;
import static com.stonewu.fusion.service.storyboard.retake.RetakeOperation.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

final class RetakeBatchChecks {
    static void confirmBatch(long shotId, String media) {
        var service = context.getBean(StoryboardRetakes.class);
        var json = context.getBean(CanvasJson.class);
        var shot = context.getBean(ResourceQueryService.class).get(CanvasValueType.SHOT, shotId, OWNER);
        var scope = json.object(Map.of("projectId", "71", "sceneId", shot.data().get("storyboardSceneId").asText(),
                "shotId", String.valueOf(shotId)));
        var inspect = service.execute(INSPECT, scope, OWNER);
        var open = scope.deepCopy().put("baseId", media).put("expectedVersion", shot.header().version())
                .put("baseVersion", inspect.at("/base/version").intValue()).put("requestId", id());
        open.putObject("work").put("start", 0).put("end", 12);
        open.putArray("cuts").add(6);
        var draft = service.execute(OPEN, open, OWNER);
        var key = scope.deepCopy().put("draftId", draft.get("draftId").asText());
        var args = key.deepCopy().put("draftVersion", 1).put("modelId", "7").putNull("workflowVersionId")
                .putNull("resolution").putNull("ratio");
        var segments = args.putArray("segments");
        for (int frame : List.of(7, 1)) {
            var part = segments.addObject().put("mode", "references").put("guides", "both").putNull("seed")
                    .put("prompt", frame == 7 ? "蜷动食指" : "探鼻息");
            part.putArray("references");
            part.putObject("target").put("start", frame).put("end", frame + 2);
        }

        var model = AiModel.builder().id(7L).apiConfigId(4L).modelType(3).code("short-video")
                .generationConfigSnapshot(true)
                .config("""
                        {"minDuration":5,"maxDuration":15,"supportReferenceImages":true,"maxReferenceImages":9}
                        """).build();
        var api = ApiConfig.builder().id(4L).build();
        var models = context.getBean(GenerationModelSnapshot.class);
        when(models.freeze(7L, GenerationKind.VIDEO, null)).thenReturn(model);
        when(models.requireApi(4L)).thenReturn(api);
        when(models.fingerprint(api)).thenReturn("api-hash");
        var capabilities = context.getBean(GenerationModelCapabilityService.class);
        var rules = new GenerationModelCapabilityService(mock(AiModelMetadataResolver.class), null);
        when(capabilities.getMergedModelConfig(model)).thenReturn(rules.getMergedModelConfig(model));
        var capability = rules.resolveVideoCapability(model);
        when(capabilities.resolveVideoCapability(model)).thenReturn(capability);
        var images = context.getBean(StoryboardVideoReferences.class);
        when(images.draft(any(), eq(OWNER))).thenReturn(new StoryboardVideoReferences.Draft(shot.data(), List.of(), List.of()));
        var dispatch = context.getBean(PaidDispatchService.class);
        when(dispatch.route(71L, shotId)).thenReturn(new PaidDispatchService.Route(null, model));
        var submissions = context.getBean(GenerationSubmissionService.class);
        try {
            var quote = service.execute(PLAN, args, OWNER);
            assertThat(quote.path("totalSeconds").asInt()).isEqualTo(10);
            args.put("confirmation", quote.get("confirmation").asText()).put("requestId", id());
            var changed = args.deepCopy();
            changed.withArray("segments").remove(1);
            assertThatThrownBy(() -> service.execute(GENERATE, changed, OWNER)).hasMessageContaining("重新预检");
            verifyNoInteractions(submissions);

            // 第二条拒绝受理时第一条的入队必须回滚，原请求重试才能安全使用相同任务编号。
            when(submissions.videoFrozen(any(), anyString(), eq(USER), isNull(), eq(model), eq("api-hash")))
                    .thenAnswer(call -> register(shotId * 2, media, true))
                    .thenThrow(new BusinessException("第二段入队失败"));
            assertThatThrownBy(() -> service.execute(GENERATE, args, OWNER)).hasMessageContaining("第二段入队失败");
            var unchanged = service.execute(STATUS, key, OWNER);
            assertThat(unchanged.get("draftVersion").intValue()).isEqualTo(1);
            assertThat(unchanged.get("candidates")).isEmpty();
            reset(submissions);

            // 生成服务替身登记真实任务行，验证同一批中准备、实际提交、重试和失败不会混在一起。
            when(submissions.videoFrozen(any(), anyString(), eq(USER), isNull(), eq(model), eq("api-hash")))
                    .thenAnswer(call -> register(shotId * 2, media, true))
                    .thenAnswer(call -> register(shotId * 2 + 1, media, false));
            var result = service.execute(GENERATE, args, OWNER);
            assertThat(result.at("/candidates/0/state").asText()).isEqualTo("READY");
            assertThat(result.at("/candidates/0/source/mediaId").asText()).isEqualTo(media);
            assertThat(result.at("/candidates/1/state").asText()).isEqualTo("FAILED");
            assertThat(result.at("/candidates/1/submittedSeconds").asLong()).isEqualTo(10);
            assertThat(result.path("submittedSeconds").asLong()).isEqualTo(15);
            // 比较客户端收到的完整 JSON，数据库 JSON 与内存中的整数位宽可能不同。
            var expected = json.read(json.write(result.get("candidates")), JsonNode.class);
            for (var receipt : List.of(service.execute(GENERATE, args, OWNER), service.execute(STATUS, key, OWNER))) {
                assertThat(json.read(json.write(receipt.get("candidates")), JsonNode.class)).isEqualTo(expected);
            }
            assertThatThrownBy(() -> service.execute(GENERATE, changed, OWNER)).hasMessageContaining("请求标识");
            verify(submissions, times(2)).videoFrozen(any(), anyString(), eq(USER), isNull(), eq(model), eq("api-hash"));
        } finally {
            reset(submissions, models, capabilities, images);
        }
    }

    private static GenerationSubmission register(long task, String media, boolean success) {
        String submission = id();
        String job = id();
        String publicId = id();
        var items = context.getBean(VideoItemMapper.class);
        var video = VideoItem.builder().taskId(task).videoUrl(success ? MediaReference.of(media) : null)
                .status(success ? 1 : 2).build();
        items.insert(video);
        var submissions = context.getBean(GenerationSubmissionMapper.class);
        submissions.insertQueued(GenerationSubmissionEntity.builder().id(submission).requestId(id()).scopeKey(id())
                .requestHash(id()).kind("VIDEO").publicTaskId(publicId).taskId(task).actorUserId(71L).projectId(71L)
                .contextJson("{}").modelSnapshotJson("{}").apiConfigId(4L).apiConfigHash("api-hash").build());
        var jobs = context.getBean(RemoteGenerationJobMapper.class);
        jobs.insertQueued(RemoteGenerationJobEntity.builder().id(job).submissionId(submission).itemId(video.getId())
                .itemIndex(0).modelId(7L).actorUserId(71L).projectId(71L).inputJson("{}").build());
        var attempts = context.getBean(GenerationAttemptMapper.class);
        attempts.insertPrepared(id(), job, 1);
        for (int number = 2; number <= (success ? 2 : 3); number++) {
            String attempt = id();
            attempts.insertPrepared(attempt, job, number);
            attempts.beginSubmission("{}", null, attempt);
        }
        String state = success ? "SUCCEEDED" : "FAILED";
        jobs.finish(state, null, null, job);
        submissions.aggregate(state, submission);
        var receipt = mock(GenerationSubmission.class);
        when(receipt.id()).thenReturn(submission);
        when(receipt.publicTaskId()).thenReturn(publicId);
        return receipt;
    }
}

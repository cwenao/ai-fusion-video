package com.stonewu.fusion.service.storyboard.retake;

import cn.hutool.json.JSONUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.entity.ai.ApiConfig;
import com.stonewu.fusion.entity.generation.VideoTask;
import com.stonewu.fusion.service.ai.AiModelService;
import com.stonewu.fusion.service.ai.comfyui.ComfyUiExecutionContext;
import com.stonewu.fusion.service.ai.comfyui.ComfyUiGenerationExecutor;
import com.stonewu.fusion.service.ai.comfyui.ComfyUiPreparedSubmission;
import com.stonewu.fusion.service.ai.model.AiModelMetadataResolver;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.canvas.model.CanvasValueType;
import com.stonewu.fusion.service.generation.GenerationKind;
import com.stonewu.fusion.service.generation.GenerationModelCapabilityService;
import com.stonewu.fusion.service.generation.StoryboardVideoReferences;
import com.stonewu.fusion.service.generation.job.GenerationLeaseScope;
import com.stonewu.fusion.service.generation.job.GenerationModelSnapshot;
import com.stonewu.fusion.service.generation.job.GenerationSubmission;
import com.stonewu.fusion.service.generation.job.GenerationSubmissionService;
import com.stonewu.fusion.service.generation.job.RemoteGenerationJob;
import com.stonewu.fusion.service.generation.video.VideoGenerationService;
import com.stonewu.fusion.service.generation.video.strategy.comfyui.ComfyUiVideoStrategy;
import com.stonewu.fusion.service.media.GenerationMediaService;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.resource.model.ResourceHeader;
import com.stonewu.fusion.service.resource.model.ResourceSnapshot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.stonewu.fusion.service.storyboard.retake.RetakeDraft.*;
import static com.stonewu.fusion.service.storyboard.retake.RetakeTimeline.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class RetakeGenerationTests {
    private final CanvasJson json = new CanvasJson(new ObjectMapper());
    private final GenerationModelSnapshot models = mock(GenerationModelSnapshot.class);
    private final GenerationSubmissionService submissions = mock(GenerationSubmissionService.class);
    private final StoryboardVideoReferences references = mock(StoryboardVideoReferences.class);
    private final RetakeMedia media = mock(RetakeMedia.class);
    private final GenerationModelCapabilityService rules = new GenerationModelCapabilityService(
            mock(AiModelMetadataResolver.class), null);
    private final RetakeGeneration generation = new RetakeGeneration(models, rules, references, submissions, media, json);
    private final AiModel model = AiModel.builder().id(7L).apiConfigId(4L).modelType(3).code("short-video")
            .generationConfigSnapshot(true).comfyuiWorkflowId(9L).config("""
                    {"minDuration":5,"maxDuration":15,"supportReferenceImages":true,"supportSeed":true,
                     "comfyuiWorkflowVersionId":39,"comfyuiFields":["duration","prompt","referenceImages","seed"],
                     "maxReferenceImages":9,"defaultFps":24}
                    """).build();
    private final ApiConfig api = ApiConfig.builder().id(4L).build();
    private final Scope scope = new Scope(23, 134, 595, new CanvasActor(1, null));
    private final ResourceSnapshot shot = new ResourceSnapshot(new ResourceHeader(CanvasValueType.SHOT, 595, 23L, 8, false),
            json.object(Map.of("videoPrompt", "全场对白不应发给模型", "cameraMovement", "镜头上摇")));
    private final RetakeDraft draft = new RetakeDraft();
    private final Source scene = new Source(UUID.randomUUID().toString(), 1);
    private final Source character = new Source(UUID.randomUUID().toString(), 1);

    @BeforeEach
    void prepare() {
        when(models.freeze(7L, GenerationKind.VIDEO, 39L)).thenReturn(model);
        when(models.requireApi(4L)).thenReturn(api);
        when(models.fingerprint(api)).thenReturn("api-hash");
        var urls = List.of(scene.url(), character.url());
        when(references.draft(shot, scope.actor())).thenReturn(new StoryboardVideoReferences.Draft(shot.data(), urls, urls));
        when(media.require(scope, scene.mediaId(), MediaKind.IMAGE, false)).thenReturn(scene);
        when(media.require(scope, character.mediaId(), MediaKind.IMAGE, false)).thenReturn(character);
        draft.draftVersion = 1;
        draft.work = new Range(0, 336);
        draft.cuts = List.of(44, 121, 169, 264);
        draft.index = new Index(new Format(1216, 688, "yuv420p", "1:1", null, null, null, null, new Rate(24, 1)),
                345, 12288, null);
    }

    private ObjectNode request(int start, int end) {
        var args = json.object(Map.of("modelId", "7", "prompt", "仅食指蜷动", "references", List.of(1, 0),
                "guides", "both", "mode", "references", "resolution", "1216x688", "ratio", "16:9",
                "seed", 123, "workflowVersionId", "39"));
        args.putObject("target").put("start", start).put("end", end);
        return args;
    }

    @ParameterizedTest
    @CsvSource({"60,66,59,66", "48,101,47,101"})
    void shortTakeReachesComfyWithReviewedOrderSeedAndDuration(int start, int end, int before, int after) {
        var prepared = generation.plan(scope, shot, draft, request(start, end));
        assertThat(prepared.quote().guides()).containsExactly(before, after);
        assertThat(prepared.quote().totalSeconds()).isEqualTo(5);
        assertThat(prepared.quote().noSaving()).isFalse();
        verifyNoInteractions(submissions);
        var a = MediaReference.of(UUID.randomUUID().toString());
        var b = MediaReference.of(UUID.randomUUID().toString());
        var submission = mock(GenerationSubmission.class);
        when(submission.id()).thenReturn("submission");
        when(submission.publicTaskId()).thenReturn("task");
        when(submissions.videoFrozen(any(), anyString(), eq(scope.context()), isNull(), eq(model), eq("api-hash")))
                .thenReturn(submission);
        generation.submit(scope, draft, prepared, Map.of(before, a, after, b), "short-take");
        assertThat(draft.candidates).hasSize(1);
        assertThat(draft.candidates.getFirst().target()).isEqualTo(new Range(start, end));
        var captured = ArgumentCaptor.forClass(VideoTask.class);
        verify(submissions).videoFrozen(captured.capture(), anyString(), eq(scope.context()), isNull(), eq(model),
                eq("api-hash"));
        var task = captured.getValue();
        rules.validateVideoTask(model, task);
        var executor = mock(ComfyUiGenerationExecutor.class);
        var strategy = new ComfyUiVideoStrategy(mock(AiModelService.class), mock(VideoGenerationService.class),
                executor, mock(GenerationMediaService.class));
        var context = new ComfyUiExecutionContext(model, api, null, null);
        var claim = new RemoteGenerationJob.Claim("job", "worker", 1);
        when(executor.resolveContext(model, 39L, api)).thenReturn(context);
        when(executor.prepare(eq(context), eq(claim.id()), anyMap()))
                .thenReturn(new ComfyUiPreparedSubmission(context, "prompt", json.object(Map.of())));
        try (var ignored = GenerationLeaseScope.enter(claim)) {
            strategy.prepare(task, model, api);
        }
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> fields = ArgumentCaptor.forClass(Map.class);
        verify(executor).prepare(eq(context), eq(claim.id()), fields.capture());
        assertThat(fields.getValue()).containsEntry("referenceImages", List.of(character.url(), scene.url(), a, b))
                .containsEntry("duration", 5).containsEntry("count", 1).containsEntry("seed", 123L)
                .containsEntry("width", 1216).containsEntry("height", 688)
                .containsEntry("prompt", "镜头上摇\n仅食指蜷动");
        assertThat(shot.data().get("videoPrompt").asText()).isEqualTo("全场对白不应发给模型");
    }

    @Test
    void splitsAtRealCutsChargesEachPartAndNeverUsesTheOppositeShotAsGuide() {
        var plan = generation.plan(scope, shot, draft, request(43, 122)).quote();
        assertThat(plan.totalSeconds()).isEqualTo(15);
        assertThat(plan.noSaving()).isTrue();
        assertThat(plan.guides()).containsExactly(42, 122);
        assertThat(plan.takes()).extracting(RetakeGeneration.Take::target)
                .containsExactly(new Range(43, 44), new Range(44, 121), new Range(121, 122));
        assertThat(generation.plan(scope, shot, draft, request(43, 122).put("seed", 124)).quote().confirmation())
                .isNotEqualTo(plan.confirmation());
        verifyNoInteractions(submissions);
    }

    private ObjectNode batch(ObjectNode... selections) {
        var input = json.object(Map.of("modelId", "7", "workflowVersionId", "39", "resolution", "1216x688",
                "ratio", "16:9"));
        var segments = input.putArray("segments");
        for (var selection : selections) {
            selection.remove(List.of("modelId", "workflowVersionId", "resolution", "ratio"));
            segments.add(selection);
        }
        return input;
    }

    @Test
    void independentActionsAndImageOrderSurviveSortingAndCutsWithoutChargingForGaps() {
        var hand = request(264, 336).put("guides", "none").put("seed", 456);
        hand.putArray("references").add(0);
        var first = request(48, 101).put("prompt", "贴泥探鼻息");
        var args = batch(hand, first);
        var plan = generation.plan(scope, shot, draft, args);
        assertThat(plan.quote().totalSeconds()).isEqualTo(10);
        assertThat(plan.quote().noSaving()).isFalse();
        assertThat(plan.quote().guides()).containsExactly(47, 101);
        assertThat(plan.quote().takes()).extracting(RetakeGeneration.Take::action)
                .containsExactly("贴泥探鼻息", "仅食指蜷动");
        hand.put("prompt", "收手");
        assertThat(generation.plan(scope, shot, draft, args).quote().confirmation()).isNotEqualTo(plan.quote().confirmation());
        verifyNoInteractions(submissions);

        var frames = Map.of(47, "before", 101, "after");
        when(submissions.videoFrozen(any(), anyString(), eq(scope.context()), isNull(), eq(model), eq("api-hash")))
                .thenReturn(mock(GenerationSubmission.class));
        generation.submit(scope, draft, plan, frames, "multi");
        var captured = ArgumentCaptor.forClass(VideoTask.class);
        var keys = ArgumentCaptor.forClass(String.class);
        verify(submissions, times(2)).videoFrozen(captured.capture(), keys.capture(), eq(scope.context()), isNull(),
                eq(model), eq("api-hash"));
        assertThat(keys.getAllValues()).doesNotHaveDuplicates();
        assertThat(captured.getAllValues()).extracting(VideoTask::getSeed).containsExactly(123L, 456L);
        assertThat(captured.getAllValues()).extracting(VideoTask::getReferenceImageUrls).containsExactly(
                json.write(List.of(character.url(), scene.url(), "before", "after")), json.write(List.of(scene.url())));
        assertThat(draft.candidates).extracting(Candidate::target).containsExactly(new Range(48, 101), new Range(264, 336));
    }

    @Test
    void adjacentRepairsAndHardCutsNeverUseAnotherBadFrameOrGenerateTheGap() {
        var args = batch(request(60, 66).putNull("seed"), request(66, 69).putNull("seed"),
                request(119, 122).putNull("seed"));
        var quote = generation.plan(scope, shot, draft, args).quote();
        assertThat(quote.takes()).extracting(RetakeGeneration.Take::guides)
                .containsExactly(List.of(59), List.of(69), List.of(118), List.of(122));
        assertThat(quote.takes()).extracting(RetakeGeneration.Take::seed).doesNotHaveDuplicates();
        assertThat(quote.totalSeconds()).isEqualTo(20);
        assertThat(quote.noSaving()).isTrue();
        assertThat(generation.plan(scope, shot, draft, args).quote()).isEqualTo(quote);
    }

    @Test
    void rejectsTheEntireBatchOnOverlapOrInvalidInputsEvenInTheLastPart() {
        assertThatThrownBy(() -> generation.plan(scope, shot, draft,
                batch(request(60, 66), request(65, 70)))).hasMessageContaining("重叠");
        assertThatThrownBy(() -> generation.plan(scope, shot, draft,
                batch(request(60, 66), request(300, 337)))).hasMessageContaining("超出");
        var noImages = request(264, 336);
        noImages.putArray("references");
        assertThatThrownBy(() -> generation.plan(scope, shot, draft, batch(request(60, 66), noImages)))
                .hasMessageContaining("[264, 336)").hasMessageContaining("至少需要");
        verifyNoInteractions(submissions);
    }

    @Test
    void h3PlanIsNavigationOnlyAndCameraFollowsMeasuredHardCuts() {
        var shots = shot.data().putObject("customData").putArray("h3Shots");
        shots.addObject().put("seconds", "0–2").put("cameraAngle", "第一镜");
        shots.addObject().put("seconds", "2–5").put("cameraAngle", "低机位").put("cameraMovement", "沿手上摇");
        shots.addObject().put("seconds", "5–7");
        shots.addObject().put("seconds", "7–11");
        shots.addObject().put("seconds", "11–14");
        assertThat(RetakeShots.planned(shot.data(), draft.index)).containsExactly(new Range(0, 48),
                new Range(48, 120), new Range(120, 168), new Range(168, 264), new Range(264, 336));
        // 第 44 帧已进入第二镜，不能依照计划切点 48 继续取第一镜的动作和衔接帧。
        var take = generation.plan(scope, shot, draft, request(44, 101)).quote().takes().getFirst();
        assertThat(take.prompt()).isEqualTo("低机位\n沿手上摇\n仅食指蜷动");
        assertThat(take.guides()).containsExactly(101);
        draft.cuts = List.of();
        assertThat(generation.plan(scope, shot, draft, request(43, 122)).quote().takes()).hasSize(1);
    }

    @Test
    void guideImagesCountTowardsBothWorkflowLimitsBeforeAnySubmission() {
        var config = JSONUtil.parseObj(model.getConfig());
        model.setConfig(config.set("minReferenceImages", 3).toString());
        assertThatThrownBy(() -> generation.plan(scope, shot, draft, request(44, 121)))
                .hasMessageContaining("至少需要 3 张图");
        model.setConfig(config.set("maxImageInputs", 3).toString());
        assertThatThrownBy(() -> generation.plan(scope, shot, draft, request(60, 66)))
                .hasMessageContaining("含衔接画面共 4 张图");
        verifyNoInteractions(submissions);
    }

    @Test
    void usesIntersectionOfResolutionAndModelDurationsWithoutRoundingDown() {
        var config = JSONUtil.parseObj("""
                {"minDuration":3,"maxDuration":12,"supportedDurations":[3,5,8,12],
                 "supportedDurationsByResolution":{"HD":[5,6,8,12]},"maxDurationByResolution":{"HD":8}}
                """);
        assertThat(RetakeGeneration.duration(config, "HD", 6)).isEqualTo(8);
        assertThatThrownBy(() -> RetakeGeneration.duration(config, "HD", 9)).isInstanceOf(BusinessException.class);
    }
}

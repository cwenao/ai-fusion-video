package com.stonewu.fusion.service.production;

import com.stonewu.fusion.mapper.production.DeviceGroupMapper.Place;
import com.stonewu.fusion.mapper.production.DeviceGroupMapper.Turn;

import cn.hutool.json.JSONObject;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.entity.generation.VideoTask;
import com.stonewu.fusion.service.ai.comfyui.ComfyUiInputBinding;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.generation.GenerationModelCapabilityService;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.production.ProductionProtocol.*;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class H3WorkflowTests {
    private final Workflow workflow = new Workflow("7", "8", "12", "a".repeat(64));
    private final Version scene = new Version("1", 0);
    private final CanvasJson json = new CanvasJson(new ObjectMapper());
    private final H3Workflows.Capability cap = new H3Workflows.Capability(workflow, "试片", 9, 2, 2, 10, 5, 15,
            true, List.of(new H3Workflows.VideoCap(1, 81, 24)), List.of(new H3Workflows.RenderOption("720p", "16:9")));

    private PlanRequest request(String text, String... kinds) {
        var slots = new HashMap<String, Integer>();
        var inputs = new ArrayList<Input>();
        for (String kind : kinds) {
            var file = new Source(UUID.randomUUID().toString(), 1, "c".repeat(64));
            inputs.add(new Input(inputs.size() + 1, kind, slots.merge(kind, 1, Integer::sum), file,
                    null, null, null, null, "场景"));
        }
        return new PlanRequest(scene, "2", List.of(new Shot(new Version("3", 1), 0, 9000)), inputs, workflow, text,
                9, "16:9", "720p", "11", "NATIVE", null, null, null);
    }

    @Test
    void signedMultiShotPlanBindsEpochAndRoutesTogether() {
        var source = json.object(request("双镜重拍", "IMAGE"));
        var signed = Map.of(3L, "first", 4L, "second");
        source.put("productionRunId", "9007199254740993").put("runEpoch", 7);
        source.putArray("shots").add(json.object(new Shot(new Version("3", 1), 0, 4000)))
                .add(json.object(new Shot(new Version("4", 8), 4000, 9000)));
        var plan = json.read(source.toString(), PlanRequest.class);
        var frozen = new ProductionPlans.Frozen(null, plan, List.of(), null, List.of(), Map.of(), null, null, signed);
        var task = new VideoTask();
        frozen.bindTargets(task);
        assertThat(task.getProductionRunId()).isEqualTo(9007199254740993L);
        assertThat(task.getRunEpoch()).isEqualTo(7);
        assertThat(task.getProductionShots()).containsExactly(entry(3L, 1), entry(4L, 8));
        assertThat(task.getSignedRoutes()).isEqualTo(signed);
        source.remove("runEpoch");
        assertThatThrownBy(() -> json.read(source.toString(), PlanRequest.class)).isInstanceOf(IllegalStateException.class);
    }

    // A 连发时，等待中的 B 获得下一次机会。刚入队的 C 不能借首次发单抢在 A 的旧任务之前。
    @Test
    void deviceWaitRestartsWhenProjectAlreadySubmitted() {
        var t = LocalDateTime.of(2026, 12, 18, 10, 0);
        var batch = List.of(new Place("A2", 1L, 11, t), new Place("A3", 1L, 11, t.plusSeconds(2)),
                new Place("B", 2L, 12, t.plusSeconds(5)), new Place("C", 3L, 11, t.plusSeconds(9)));
        assertThat(DeviceGroups.fairOrder(batch, List.of(new Turn(1, t.plusSeconds(7)))))
                .extracting(Place::id).containsExactly("B", "A2", "A3", "C");
    }

    // 槽位可以直接映射上传节点，也可以经 H3 输入连线。后者必须沿连线读取真实加载参数。
    @Test
    void loaderAndSubmissionOrder() {
        var graph = json.object(Map.of("5", Map.of("class_type", "VHS_LoadVideo", "inputs",
                Map.of("video", "ref.mp4", "frame_load_cap", 81, "force_rate", 24)),
                "1", Map.of("class_type", "MiniMaxH3ReferenceToVideo", "inputs",
                        Map.of("ref_videos.ref_video_0", List.of("5", 0)))));
        var video = new ComfyUiInputBinding("referenceVideos", "1", "ref_videos.ref_video_0", "uploaded_video", 0);
        assertThat(H3Workflows.videoCap(graph, video)).isEqualTo(new H3Workflows.VideoCap(1, 81, 24));
        var model = AiModel.builder().id(7L).build();
        var limits = mock(GenerationModelCapabilityService.class);
        when(limits.getMergedModelConfig(model)).thenReturn(new JSONObject());
        var h3 = new H3Workflows(null, null, limits, null, null, null, json);
        var active = new H3Workflows.Active(model, "hash", cap, List.of(video,
                new ComfyUiInputBinding("referenceImages", "1", "ref_images.ref_image_1", "uploaded_image", 1),
                new ComfyUiInputBinding("referenceImages", "1", "ref_images.ref_image_0", "uploaded_image", 0),
                new ComfyUiInputBinding("referenceAudios", "1", "ref_audios.ref_audio_0", "uploaded_audio", 0)));
        assertThat(H3Workflows.limit(active.bindings(), "IMAGE", true, null, 9)).isEqualTo(2);
        assertThat(H3Workflows.limit(active.bindings(), "IMAGE", true, 1, 9)).isOne();
        assertThat(H3Workflows.limit(active.bindings().subList(0, 2), "IMAGE", true, null, 9)).isZero();
        var plan = request("<Picture 2> 走向图1", "IMAGE", "VIDEO", "IMAGE", "AUDIO");
        var ports = h3.ports(active, plan, Map.of(1, new H3References.Frames(192, 24, "1/24000", 0, 191000)));
        assertThat(ports).extracting(n -> n.path("inputName").asText()).containsExactly(
                "ref_images.ref_image_0", "ref_videos.ref_video_0", "ref_images.ref_image_1", "ref_audios.ref_audio_0");
        assertThat(ports.get(1).path("effectiveFrames").asInt()).isEqualTo(81);
        assertThat(ports.get(1).path("sourceEndFrame").asInt()).isEqualTo(81);
        // 25 帧素材未经确认不能按 24 帧的容器时长估算成可用参考。
        assertThatThrownBy(() -> h3.ports(active, plan, Map.of(1, new H3References.Frames(200, 25, "1/25", 0, 199))))
                .hasMessageContaining("帧数");
        var task = h3.task(1, active, plan);
        assertThat(task.getCount()).isOne();
        assertThat(task.getWorkflowVersionId()).isEqualTo(12L);
        assertThat(json.read(task.getReferenceImageUrls(), String[].class)).containsExactly(
                MediaReference.of(plan.inputs().getFirst().media().mediaId()),
                MediaReference.of(plan.inputs().get(2).media().mediaId()));
    }

    // 分类上限和总数分别生效。缺少首图或提示词引用不存在的图号不能进入队列。
    @Test
    void limitsAndReferences() {
        var nine = new ArrayList<>(Collections.nCopies(9, "IMAGE"));
        nine.add("AUDIO");
        H3Workflows.validate(request("图9", nine.toArray(String[]::new)), cap);
        nine.removeLast();
        nine.addAll(List.of("VIDEO", "VIDEO"));
        assertThatThrownBy(() -> H3Workflows.validate(request("图9", nine.toArray(String[]::new)), cap))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> H3Workflows.validate(request("走动", "VIDEO"), cap)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> H3Workflows.validate(request("<Picture 2>", "IMAGE"), cap))
                .isInstanceOf(BusinessException.class);
    }
}

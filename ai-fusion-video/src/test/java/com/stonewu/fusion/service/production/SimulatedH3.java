package com.stonewu.fusion.service.production;

import cn.hutool.json.JSONObject;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.entity.generation.VideoTask;
import com.stonewu.fusion.service.ai.comfyui.ComfyUiInputBinding;
import com.stonewu.fusion.service.editor.EditorProtocol.Scope;
import com.stonewu.fusion.service.generation.GenerationModelCapabilityService;
import com.stonewu.fusion.service.generation.GenerationKind;
import com.stonewu.fusion.service.generation.review.GenerationContentReview;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.service.generation.job.GenerationSubmission;
import com.stonewu.fusion.service.generation.job.GenerationSubmissionService;
import com.stonewu.fusion.service.generation.review.GenerationReviewAdmission;
import com.stonewu.fusion.service.production.ProductionProtocol.*;

import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.*;

/** 只隔离外部工作流配置和生成接收端。使用真实端口编译、项目锁、权限、媒体版本和事务回执。 */
public final class SimulatedH3 {
    private final Workflow workflow = new Workflow("7", "8", "12", "a".repeat(64));
    private final GenerationSubmissionService receiver = mock(GenerationSubmissionService.class);
    private final ProductionPlans plans;
    private int submissions;
    private String requestId;

    public String requestId() {
        return requestId;
    }

    private boolean failNext;
    private GenerationContentReview.Criteria criteria;

    public GenerationContentReview.Criteria criteria() {
        return criteria;
    }

    public void rejectNext() {
        failNext = true;
    }

    public SimulatedH3(ProductionStore store, ProductionScenes scenes, ProductionInbox inbox, ProductionStages stages,
                       GenerationReviewAdmission reviews, TakeRepairs repairs, StudioAgents agents) {
        var limits = mock(GenerationModelCapabilityService.class);
        var model = AiModel.builder().id(7L).build();
        when(limits.getMergedModelConfig(model)).thenReturn(new JSONObject());
        var workflows = spy(new H3Workflows(null, null, limits, null, null, null, store.json));
        var cap = new H3Workflows.Capability(workflow, "试片", 1, 0, 0, 1, 5, 15, true, List.of(),
                List.of(new H3Workflows.RenderOption("720p", "16:9")));
        var binding = new ComfyUiInputBinding("referenceImages", "1", "ref_images.ref_image_0", "uploaded_image", 0);
        doReturn(new H3Workflows.Active(model, "api", cap, List.of(binding))).when(workflows).resolve(7);
        plans = new ProductionPlans(store, scenes, inbox, stages, workflows, receiver, reviews, null, null, null, repairs, agents, null);
        when(receiver.videoFrozen(any(), anyString(), any(), isNull(), same(model), eq("api"), any()))
                .thenAnswer(call -> {
                    submissions++;
                    if (failNext) {
                        failNext = false;
                        throw new IllegalStateException("模拟受理失败");
                    }
                    ResourceCommandContext context = call.getArgument(2);
                    VideoTask task = call.getArgument(0);
                    criteria = reviews.freeze(call.getArgument(6), GenerationKind.VIDEO,
                            task.getPrompt(),
                            true, task.getProjectId(), context.actor());
                    var accepted = mock(GenerationSubmission.class);
                    when(accepted.contentReview()).thenReturn(criteria);
                    requestId = call.getArgument(1, String.class);
                    when(accepted.id()).thenReturn(UUID.randomUUID().toString());
                    when(accepted.publicTaskId()).thenReturn("public-task");
                    return accepted;
                });
    }

    public ProductionPlans plans() {
        return plans;
    }

    public static Workflow videoWorkflow(H3Workflows workflows) {
        var descriptor = new Workflow("7", "8", "12", "c".repeat(64));
        var caps = new H3Workflows.Capability(descriptor, "按槽位截取", 9, 1, 0, 10, 5, 15, true,
                List.of(new H3Workflows.VideoCap(1, 56, 24)), List.of(new H3Workflows.RenderOption("720p", "16:9")));
        doReturn(new H3Workflows.Active(AiModel.builder().id(7L).build(), "api", caps, List.of())).when(workflows).resolve(7);
        return descriptor;
    }

    public int submissions() {
        return submissions;
    }

    public Object plan(Scope s, ProductionScenes.Scene scene, Source file) {
        return plans.plan(s, request(scene, file, null));
    }

    public PlanRequest request(ProductionScenes.Scene scene, Source file, Segment segment) {
        var image = new Input(1, "IMAGE", 1, file, null, null, null, null, "场景");
        return new PlanRequest(scene.scene(), scene.scriptRevisionId(), scene.shots(), List.of(image),
                workflow, "<Picture 1> 镜头从左到右", 9, "16:9", "720p", "111", "NATIVE", null, null, segment);
    }
}

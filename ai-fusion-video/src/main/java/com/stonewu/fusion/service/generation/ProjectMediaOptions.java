package com.stonewu.fusion.service.generation;

import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.enums.ai.AiModelTypeEnum;
import com.stonewu.fusion.mapper.ai.AgentRunMapper;
import com.stonewu.fusion.service.ai.AiModelService;
import com.stonewu.fusion.service.ai.ToolExecutionContext;
import com.stonewu.fusion.service.ai.run.kernel.AgentKernelSnapshotPayload;
import com.stonewu.fusion.service.canvas.CanvasJson;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Map;

/** 从项目父流水线的持久化快照读取用户选择，子任务不能通过工具参数改选模型。 */
@Component
@RequiredArgsConstructor
public class ProjectMediaOptions {
    private static final String VIDEO_MODEL = "videoModelId";
    private static final ImageFields FRAME = new ImageFields("frameImageModelId", "frameImageAspectRatio", "frameImageResolution");
    private static final ImageFields ASSET = new ImageFields("assetImageModelId", "assetImageAspectRatio", "assetImageResolution");

    private final AgentRunMapper runs;
    private final AiModelService models;
    private final CanvasJson json;

    /** 能力工具同时查询图片和视频时，requestedKind 为空。 */
    public Selection selected(ToolExecutionContext context, GenerationKind requestedKind) {
        var mutation = context.getMutationContext();
        if (mutation == null || context.getCanvasScope() != null) {
            return null;
        }
        var child = runs.selectByRunId(mutation.agentRunId());
        if (child == null || child.getProjectId() == null || child.getParentRunId() == null) {
            return null;
        }
        var pipeline = ProjectMediaPipeline.forExecutor(child.getAgentType());
        if (pipeline == null || (requestedKind != null && pipeline.kind() != requestedKind)) {
            return null;
        }
        var parent = runs.selectByRunId(child.getParentRunId());
        if (parent == null || !pipeline.root().equals(parent.getAgentType())
                || !child.getProjectId().equals(parent.getProjectId())) {
            throw new BusinessException(409, "无法确认本次生成的项目和模型，请重新提交");
        }
        var variables = json.read(parent.getAgentDefinitionSnapshotJson(), AgentKernelSnapshotPayload.class)
                .promptVariables();
        if (pipeline == ProjectMediaPipeline.VIDEO) {
            if (!variables.containsKey(VIDEO_MODEL)) {
                return null;
            }
            var model = requireModel(models, variables.get(VIDEO_MODEL), AiModelTypeEnum.VIDEO);
            return new Selection(model, null, null, pipeline);
        }
        var fields = imageFields(pipeline.root());
        if (!variables.containsKey(fields.model())) {
            // 兼容未携带生图选择的既有调用及持久化任务。
            return null;
        }
        return new Selection(requireModel(models, variables.get(fields.model()), AiModelTypeEnum.IMAGE),
                variables.get(fields.ratio()), variables.get(fields.resolution()), pipeline);
    }

    public static void validateRequest(AiModelService models, String agentType, Map<String, Object> context) {
        if (context == null) {
            return;
        }
        if (ProjectMediaPipeline.VIDEO.root().equals(agentType)) {
            if (context.containsKey(VIDEO_MODEL)) {
                requireModel(models, context.get(VIDEO_MODEL), AiModelTypeEnum.VIDEO);
            }
            return;
        }
        var fields = imageFields(agentType);
        if (fields == null) {
            return;
        }
        if (context.containsKey(fields.model()) || context.containsKey(fields.ratio())
                || context.containsKey(fields.resolution())) {
            requireModel(models, context.get(fields.model()), AiModelTypeEnum.IMAGE);
            validateParameter(context, fields.ratio());
            validateParameter(context, fields.resolution());
        }
    }

    private static ImageFields imageFields(String agentType) {
        if (ProjectMediaPipeline.FRAME.root().equals(agentType)) {
            return FRAME;
        }
        if (ProjectMediaPipeline.ASSET.root().equals(agentType)) {
            return ASSET;
        }
        return null;
    }

    private static AiModel requireModel(AiModelService models, Object value, AiModelTypeEnum type) {
        Long id;
        try {
            id = Long.valueOf(String.valueOf(value));
        } catch (NumberFormatException invalid) {
            throw new BusinessException(400, "请选择有效的" + type.getName());
        }
        var model = models.getById(id);
        if (model == null || !Integer.valueOf(1).equals(model.getStatus())
                || !type.getType().equals(model.getModelType())) {
            throw new BusinessException(400, "所选" + type.getName() + "不可用，请重新选择");
        }
        return model;
    }

    private static void validateParameter(Map<String, Object> context, String key) {
        if (context.containsKey(key) && (!(context.get(key) instanceof String value)
                || value.isBlank() || value.length() > 64)) {
            throw new BusinessException(400, "画面比例或分辨率参数无效");
        }
    }

    private record ImageFields(String model, String ratio, String resolution) {
    }

    public record Selection(AiModel model, String aspectRatio, String resolution, ProjectMediaPipeline pipeline) {
    }
}

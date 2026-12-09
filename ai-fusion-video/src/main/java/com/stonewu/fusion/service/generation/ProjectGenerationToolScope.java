package com.stonewu.fusion.service.generation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.service.ai.ToolExecutionContext;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.canvas.model.CanvasValueType;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.media.MediaResourceQueries;
import com.stonewu.fusion.service.resource.ResourceQueryService;
import com.stonewu.fusion.service.resource.StoryboardFields;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static com.stonewu.fusion.service.canvas.model.CanvasValueType.*;

@Component
@RequiredArgsConstructor
public class ProjectGenerationToolScope {
    private static final Set<String> TOOLS = Set.of("get_project", "list_project_assets", "query_asset_items",
            "get_asset", "get_asset_item", "get_storyboard", "get_storyboard_item", "get_storyboard_scene_items",
            "get_generation_model_capabilities", "generate_asset_image", "generate_storyboard_video",
            "generate_image", "generate_video");

    private final ResourceQueryService resources;
    private final MediaResourceQueries media;
    private final CanvasJson json;

    public static boolean permitted(String toolName) {
        return TOOLS.contains(toolName);
    }

    public void check(ProjectGenerationScope scope, String tool, Map<String, Object> input, ToolExecutionContext context) {
        var args = json.object(input);
        var actor = context.requireMutationContext().actor();
        switch (tool) {
            case "get_project", "list_project_assets" -> requireProjectId(scope, args);
            case "get_asset" -> requireResource(scope, ASSET, args.get("assetId"), actor);
            case "get_asset_item" -> requireResource(scope, ASSET_ITEM, args.get("assetItemId"), actor);
            case "query_asset_items" -> {
                if (args.has("assetName")) {
                    requireProjectId(scope, args);
                }
                if (args.has("assetId")) {
                    requireResource(scope, ASSET, args.get("assetId"), actor);
                }
                for (var assetId : args.path("assetIds")) {
                    requireResource(scope, ASSET, assetId, actor);
                }
            }
            case "get_storyboard" -> {
                requireResource(scope, STORYBOARD, args.get("storyboardId"), actor);
                if (args.has("storyboardEpisodeId")) {
                    requireResource(scope, STORYBOARD_EPISODE, args.get("storyboardEpisodeId"), actor);
                }
            }
            case "get_storyboard_item" -> requireResource(scope, SHOT, args.get("storyboardItemId"), actor);
            case "get_storyboard_scene_items" -> {
                if (args.has("storyboardSceneId")) {
                    requireResource(scope, STORYBOARD_SCENE, args.get("storyboardSceneId"), actor);
                }
                if (args.has("storyboardItemId")) {
                    requireResource(scope, SHOT, args.get("storyboardItemId"), actor);
                }
            }
            case "generate_image", "generate_video" -> requireGenerationTarget(scope, tool, args, actor);
            // 能力查询和同一运行的长结果读取，由工具自身校验。
            case "get_generation_model_capabilities", "read_tool_result" -> {
            }
            default -> throw new BusinessException(403, "当前生成任务无权调用此工具");
        }
    }

    private void requireGenerationTarget(ProjectGenerationScope scope, String tool, ObjectNode args, CanvasActor actor) {
        long id = StoryboardFields.id(args.get("reviewTargetId"), "生成对象 ID");
        if (!scope.pipeline().generationTool(tool) || !scope.targetIds().contains(id)) {
            throw new BusinessException(403, "生成对象超出本次请求的范围");
        }
        boolean asset = scope.pipeline() == ProjectMediaPipeline.ASSET;
        var target = resources.get(asset ? ASSET_ITEM : SHOT, id, actor);
        requireProject(scope, target.header().projectId());
        var data = target.data();
        if (!asset && !Objects.equals(data.path("storyboardSceneId").longValue(), scope.sceneId())) {
            throw new BusinessException(409, "镜头已移出本次请求的场次，请重新选择");
        }
        if (!scope.regenerate() && (asset ? hasMedia(data, "imageUrl")
                : hasMedia(data, "generatedVideoUrl") || hasMedia(data, "videoUrl"))) {
            throw new BusinessException(409, "目标已有成品，重新生成需要明确允许替换");
        }
        for (String field : asset ? Set.of("imageUrls") : Set.of("referenceVideoUrls", "referenceAudioUrls")) {
            for (var value : args.path(field)) {
                String reference = value.textValue();
                if (MediaReference.managed(reference)) {
                    var source = media.get(MediaReference.id(reference), actor);
                    if (source.projectId() != null) {
                        requireProject(scope, source.projectId());
                    }
                }
            }
        }
    }

    private static boolean hasMedia(ObjectNode data, String field) {
        return !data.path(field).asText("").isBlank();
    }

    private void requireResource(ProjectGenerationScope scope, CanvasValueType type, JsonNode value, CanvasActor actor) {
        long id = StoryboardFields.id(value, "资源 ID");
        requireProject(scope, resources.authorizedHeader(type, id, actor).projectId());
    }

    private static void requireProjectId(ProjectGenerationScope scope, ObjectNode args) {
        requireProject(scope, StoryboardFields.id(args.get("projectId"), "项目 ID"));
    }

    private static void requireProject(ProjectGenerationScope scope, Long projectId) {
        if (!Objects.equals(projectId, scope.projectId())) {
            throw new BusinessException(403, "工具不能跨越本次生成的项目范围");
        }
    }
}

package com.stonewu.fusion.service.mcp;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.controller.ai.vo.AiChatReqVO;
import com.stonewu.fusion.entity.ai.AgentRun;
import com.stonewu.fusion.enums.ai.AgentRunStatus;
import com.stonewu.fusion.repository.ai.AgentRunRepository;
import com.stonewu.fusion.service.ai.agentscope.AgentScopePipelineRunService;
import com.stonewu.fusion.service.ai.agentscope.permission.ToolExecutionMode;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.generation.ProjectGenerationScope;
import com.stonewu.fusion.service.generation.ProjectMediaPipeline;
import com.stonewu.fusion.service.mcp.McpProjectCredentials.ProjectGrant;
import com.stonewu.fusion.service.resource.ResourceQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeoutException;

import static com.stonewu.fusion.service.canvas.model.CanvasValueType.ASSET_ITEM;
import static com.stonewu.fusion.service.mcp.McpProjectValues.id;
import static com.stonewu.fusion.service.mcp.McpProjectValues.ids;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.project-mcp.enabled", havingValue = "true")
class McpProjectGeneration {
    private static final Duration ADMISSION_TIMEOUT = Duration.ofSeconds(25);

    private final AgentScopePipelineRunService pipelines;
    private final AgentRunRepository runs;
    private final ResourceQueryService resources;
    private final McpProjectVideos videos;
    private final CanvasJson json;

    ObjectNode start(ProjectGrant grant, McpProjectTool tool, ObjectNode args, String key) {
        String runId = ProjectGenerationScope.RUN_ID_PREFIX + json.hash(List.of(grant.actor(), key)).substring(0, 60);
        String requestHash = json.hash(args);
        var existing = runs.findRun(runId);
        if (existing != null) {
            var scope = scope(grant, existing);
            scope.requireSameRequest(requestHash);
            return describe(existing, scope);
        }

        var scope = switch (tool) {
            case ASSET_IMAGE_GENERATE, ASSET_IMAGE_BATCH_GENERATE -> new ProjectGenerationScope(grant.projectId(),
                    ProjectMediaPipeline.ASSET, null, tool == McpProjectTool.ASSET_IMAGE_GENERATE
                    ? List.of(id(args, "assetItemId")) : ids(args, "assetItemIds"), args.path("regenerate").asBoolean(),
                    requestHash);
            case STORYBOARD_VIDEO_GENERATE, STORYBOARD_VIDEO_BATCH_GENERATE -> new ProjectGenerationScope(grant.projectId(),
                    ProjectMediaPipeline.VIDEO, id(args, "sceneId"), tool == McpProjectTool.STORYBOARD_VIDEO_GENERATE
                    ? List.of(id(args, "shotId")) : ids(args, "shotIds"), args.path("regenerate").asBoolean(), requestHash);
            default -> throw new IllegalStateException("MCP 工具未登记生成流程");
        };
        var request = request(grant, scope, args);
        // MCP 只等待后台运行受理。请求超时后，已启动的受理流程仍会完成。
        pipelines.startProjectGeneration(request, grant.actor(), runId, scope).cache().timeout(ADMISSION_TIMEOUT)
                .onErrorMap(TimeoutException.class, failure -> new McpProjectFailure(503, "GENERATION_ADMISSION_TIMEOUT",
                        "暂未收到生成任务回执，请使用原 requestId 重试", Map.of()))
                .block();
        return status(grant, runId);
    }

    ObjectNode status(ProjectGrant grant, String runId) {
        var run = runs.findRun(runId);
        if (run == null) {
            throw McpProjectFailure.missing();
        }
        return describe(run, scope(grant, run));
    }

    private AiChatReqVO request(ProjectGrant grant, ProjectGenerationScope scope, ObjectNode args) {
        boolean asset = scope.pipeline() == ProjectMediaPipeline.ASSET;
        Map<String, Object> context = asset ? assetContext(grant, scope.targetIds(), args)
                : videoContext(grant, scope.sceneId(), scope.targetIds());
        String title = asset ? "生成资产图片" : "生成分镜视频";
        String message = asset ? "请按已保存的生图提示词为选中的子资产生成图片。"
                : "请为指定场次中选中的镜头生成视频。";
        message += scope.regenerate() ? "允许重新生成这些目标的成品。"
                : "已存在成品的目标请跳过。";
        return new AiChatReqVO().setAgentType(scope.pipeline().root()).setProjectId(grant.projectId())
                .setCategory("pipeline").setTitle(title).setMessage(message).setContext(context)
                .setModelId(args.has("orchestrationModelId") ? id(args, "orchestrationModelId") : null)
                .setGenerationReviewModelId(args.has("reviewModelId") ? id(args, "reviewModelId") : null)
                .setToolExecutionMode(ToolExecutionMode.FULL_ACCESS.name()).setInheritAgentSkills(false);
    }

    private Map<String, Object> assetContext(ProjectGrant grant, List<Long> targetIds, ObjectNode args) {
        var parents = new LinkedHashSet<Long>();
        for (long target : targetIds) {
            var item = resources.get(ASSET_ITEM, target, grant.actor());
            if (!Objects.equals(item.header().projectId(), grant.projectId())) {
                throw McpProjectFailure.missing();
            }
            parents.add(item.data().path("assetId").longValue());
        }
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("selectedAssetIds", List.copyOf(parents));
        context.put("selectedAssetItemIds", targetIds);
        context.put("assetImageModelId", id(args, "imageModelId"));
        if (args.has("aspectRatio")) {
            context.put("assetImageAspectRatio", args.get("aspectRatio").textValue());
        }
        if (args.has("resolution")) {
            context.put("assetImageResolution", args.get("resolution").textValue());
        }
        return context;
    }

    private Map<String, Object> videoContext(ProjectGrant grant, long sceneId, List<Long> targetIds) {
        long storyboardId = videos.generationStoryboard(grant, sceneId, targetIds);
        return Map.of("selectedStoryboardItemIds", targetIds, "storyboardId", storyboardId, "storyboardSceneId", sceneId,
                "promptOnly", false);
    }

    private ProjectGenerationScope scope(ProjectGrant grant, AgentRun run) {
        if (!Objects.equals(run.getProjectId(), grant.projectId())
                || !Objects.equals(run.getUserId(), grant.actor().userId())
                || !Objects.equals(run.getActorTeamId(), grant.actor().teamId())
                || run.getParentRunId() != null) {
            throw McpProjectFailure.missing();
        }
        return ProjectGenerationScope.fromRun(run, json);
    }

    private ObjectNode describe(AgentRun run, ProjectGenerationScope scope) {
        var status = AgentRunStatus.valueOf(run.getStatus());
        var output = json.object(Map.of("runId", run.getRunId(), "status", status.name(), "terminal", status.isTerminal(),
                "targetKind", scope.pipeline() == ProjectMediaPipeline.ASSET ? "assetItem" : "shot",
                "targetIds", scope.targetIds().stream().map(String::valueOf).toList()));
        if (scope.sceneId() != null) {
            output.put("sceneId", scope.sceneId().toString());
        }
        return output;
    }
}

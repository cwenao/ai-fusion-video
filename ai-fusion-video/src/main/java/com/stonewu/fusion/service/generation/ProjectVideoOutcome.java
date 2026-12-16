package com.stonewu.fusion.service.generation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.controller.ai.vo.AiChatReqVO;
import com.stonewu.fusion.entity.ai.AgentRun;
import com.stonewu.fusion.enums.ai.AgentRunStatus;
import com.stonewu.fusion.enums.ai.AgentRuntimeErrorCode;
import com.stonewu.fusion.mapper.ai.AgentRunMapper;
import com.stonewu.fusion.service.ai.run.kernel.AgentKernelSnapshotPayload;
import com.stonewu.fusion.service.ai.run.model.AgentEventEnvelope;
import com.stonewu.fusion.service.ai.run.model.RunTerminalRequest;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.resource.StoryboardFields;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 生成完成以本次运行实际提交的回填命令为准，不能从模型回复或旧视频推断。 */
public final class ProjectVideoOutcome {
    private static final String REQUIRED = "requiredVideoShotIds";

    private ProjectVideoOutcome() {
    }

    public static void freeze(AiChatReqVO request, ProjectGenerationScope scope,
                              Map<String, String> variables, ObjectMapper mapper) {
        variables.remove(REQUIRED);
        if (!ProjectMediaPipeline.VIDEO.root().equals(request.getAgentType()) || request.getProjectId() == null
                || request.getCanvasContext() != null || request.getContext() == null) {
            return;
        }
        JsonNode context = mapper.valueToTree(request.getContext());
        if (context.has("promptOnly") && !context.get("promptOnly").isBoolean()) {
            throw new BusinessException(400, "请选择生成视频或只生成提示词");
        }
        var selected = context.get("selectedStoryboardItemIds");
        if (selected == null) {
            return;
        }
        if (!selected.isArray() || selected.isEmpty()) {
            throw new BusinessException(400, "请至少选择一个镜头");
        }
        var required = new LinkedHashSet<Long>();
        selected.forEach(id -> required.add(StoryboardFields.id(id, "镜头编号")));
        // 仅 MCP 服务端预检过的已有视频可跳过，网页重新生成仍需本次回填。
        if (scope != null && !scope.regenerate()) {
            context.path("existingStoryboardItemIds").forEach(id -> required.remove(id.longValue()));
        }
        variables.put(REQUIRED, mapper.valueToTree(required).toString());
    }

    public static RunTerminalRequest verify(AgentRun run, RunTerminalRequest request, AgentRunMapper runs,
                                            ObjectMapper mapper) {
        boolean root = ProjectMediaPipeline.VIDEO.root().equals(run.getAgentType());
        if (request.terminalStatus() != AgentRunStatus.COMPLETED || run.getProjectId() == null
                || run.getCanvasScopeJson() != null
                || (!root && ProjectMediaPipeline.forExecutor(run.getAgentType()) != ProjectMediaPipeline.VIDEO)) {
            return request;
        }
        var json = new CanvasJson(mapper);
        var variables = json.read(run.getAgentDefinitionSnapshotJson(), AgentKernelSnapshotPayload.class).promptVariables();
        if ("true".equals(variables.get("promptOnly"))) {
            return request;
        }
        Set<Long> written = runs.videoWritebacks(run.getRunId(), run.getProjectId(), run.getUserId());
        if (root && variables.containsKey(REQUIRED)) {
            var missing = new LinkedHashSet<>(List.of(json.read(variables.get(REQUIRED), Long[].class)));
            missing.removeAll(written);
            if (missing.isEmpty()) {
                return request;
            }
            String ids = String.join("、", missing.stream().limit(5).map(id -> "#" + id).toList());
            return failed(request, "镜头 " + ids + (missing.size() > 5 ? " 等 " + missing.size() + " 个镜头" : "")
                    + " 未保存新视频，请查看任务详情，补齐所需资源后重试");
        }
        if (written.isEmpty()) {
            return failed(request, "本次未保存分镜视频，请查看任务详情，补齐所需资源后重试");
        }
        return request;
    }

    private static RunTerminalRequest failed(RunTerminalRequest request, String message) {
        var code = AgentRuntimeErrorCode.VIDEO_GENERATION_INCOMPLETE;
        var original = request.terminalEnvelope();
        var payload = JsonNodeFactory.instance.objectNode().put("outputType", "ERROR")
                .put("errorCode", code.getCode()).put("error", message).put("finished", true);
        var error = new AgentEventEnvelope(original.rawEventId(), code.getCode(), original.source(),
                original.replyId(), original.blockId(), original.toolCallId(), original.parentToolCallId(),
                original.agentName(), "ERROR", payload, original.createdAt());
        return request.asFailure(code, message, error);
    }
}

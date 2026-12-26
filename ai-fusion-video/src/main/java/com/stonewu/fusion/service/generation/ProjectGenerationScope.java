package com.stonewu.fusion.service.generation;

import com.stonewu.fusion.entity.ai.AgentRun;
import com.stonewu.fusion.service.ai.run.kernel.AgentKernelSnapshotPayload;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.generation.job.GenerationJobException;

import java.util.List;
import java.util.Map;

/** 服务端固定的项目生成范围，随内核快照持久化并传给子任务。 */
public record ProjectGenerationScope(long projectId, ProjectMediaPipeline pipeline, Long sceneId,
                                     List<Long> targetIds, boolean regenerate, String requestHash, String principalKey,
                                     Map<Long, String> routeDigests, Long productionRunId, Long runEpoch) {
    public ProjectGenerationScope(long projectId, ProjectMediaPipeline pipeline, Long sceneId,
            List<Long> targetIds, boolean regenerate, String requestHash, String principalKey, Map<Long, String> routeDigests) {
        this(projectId, pipeline, sceneId, targetIds, regenerate, requestHash, principalKey, routeDigests, null, null);
    }

    public ProjectGenerationScope(long projectId, ProjectMediaPipeline pipeline, Long sceneId,
                                  List<Long> targetIds, boolean regenerate, String requestHash, String principalKey) {
        this(projectId, pipeline, sceneId, targetIds, regenerate, requestHash, principalKey, Map.of());
    }

    public static final String VARIABLE = "projectGenerationScope";
    public static final String RUN_ID_PREFIX = "mcp-";
    public static final String RUN_ID_PATTERN = "^" + RUN_ID_PREFIX + "[0-9a-f]{60}$";

    public ProjectGenerationScope {
        targetIds = List.copyOf(targetIds);
    }

    public static ProjectGenerationScope read(Map<String, String> variables, CanvasJson json) {
        String value = variables.get(VARIABLE);
        return value == null ? null : json.read(value, ProjectGenerationScope.class);
    }

    public static ProjectGenerationScope fromRun(AgentRun run, CanvasJson json) {
        return read(json.read(run.getAgentDefinitionSnapshotJson(), AgentKernelSnapshotPayload.class).promptVariables(), json);
    }

    public void requireSameRequest(String expectedHash) {
        if (!requestHash.equals(expectedHash)) {
            throw new GenerationJobException(409, "REQUEST_CONFLICT", "此 requestId 已用于不同的生成请求");
        }
    }
}

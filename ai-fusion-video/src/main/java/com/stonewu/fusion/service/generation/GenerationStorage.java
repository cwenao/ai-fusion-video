package com.stonewu.fusion.service.generation;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.stonewu.fusion.entity.ai.AgentRun;
import com.stonewu.fusion.mapper.ai.AgentRunMapper;
import com.stonewu.fusion.service.media.ManagedStorageConfiguration;
import com.stonewu.fusion.service.media.model.MediaException;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 从持久化的执行身份判定生成用途，受理、付费前检查与最终接收使用相同的存储规则。 */
@Component
@RequiredArgsConstructor
public class GenerationStorage {
    private final AgentRunMapper agentRuns;
    private final ManagedStorageConfiguration storage;

    public void require(GenerationKind kind, ResourceCommandContext context) {
        if (isAssetImage(kind, context)) {
            storage.requireAssetStorage();
        } else {
            storage.requireDefault();
        }
    }

    public boolean isAssetImage(GenerationKind kind, ResourceCommandContext context) {
        String runId = context.agentRunId();
        if (kind != GenerationKind.IMAGE || runId == null) {
            return false;
        }
        var run = agentRuns.selectOne(new LambdaQueryWrapper<AgentRun>()
                .select(AgentRun::getAgentType).eq(AgentRun::getRunId, runId)
                .eq(AgentRun::getUserId, context.actor().userId()));
        if (run == null) {
            throw new MediaException(409, "GENERATION_FENCED", "无法确认生成任务的来源，请重新提交");
        }
        return ProjectMediaPipeline.forExecutor(run.getAgentType()) == ProjectMediaPipeline.ASSET;
    }
}

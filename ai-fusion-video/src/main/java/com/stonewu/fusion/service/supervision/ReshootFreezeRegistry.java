package com.stonewu.fusion.service.supervision;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.supervision.director.DirectorPolicy;
import com.stonewu.fusion.entity.supervision.director.ReshootFreeze;
import com.stonewu.fusion.mapper.supervision.director.DirectorPolicyMapper;
import com.stonewu.fusion.mapper.supervision.director.ReshootFreezeMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@RequiredArgsConstructor
public class ReshootFreezeRegistry {
    private final ReshootFreezeMapper freezes;
    private final DirectorPolicyMapper policies;
    private final CanvasJson json;

    public int limit(long project) {
        var policy = policies.selectOne(Wrappers.<DirectorPolicy>lambdaQuery().eq(DirectorPolicy::getProjectId, project));
        return policy == null ? 3 : policy.getMaxDirectBulkReshootShots();
    }

    // 冻结按变更来源跨批次保存。小请求不能缩小已有冻结，也不能用其他来源的批准放行。
    public void register(long project, String kind, long source, List<Long> shots) {
        var ids = shots.stream().distinct().sorted().toList();
        if (ids.size() > limit(project)) {
            freezes.freeze(project, kind, source, json.write(ids));
        }
    }

    public List<ReshootFreeze> intersecting(long project, List<Long> shots) {
        return freezes.intersecting(project, json.write(shots));
    }

    public void completeDirective(long project, long id) {
        freezes.delete(Wrappers.<ReshootFreeze>lambdaQuery().eq(ReshootFreeze::getProjectId, project)
                .eq(ReshootFreeze::getSourceKind, "directive").eq(ReshootFreeze::getSourceId, id));
    }
}

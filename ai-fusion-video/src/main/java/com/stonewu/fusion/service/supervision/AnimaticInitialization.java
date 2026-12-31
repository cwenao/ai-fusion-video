package com.stonewu.fusion.service.supervision;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.supervision.DecisionInboxEntity;
import com.stonewu.fusion.mapper.storyboard.StoryboardEpisodeMapper;
import com.stonewu.fusion.mapper.supervision.DecisionInboxMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

/** 仅验证当前分集预演锁和租约。调用者须在同一事务内锁定并确认待增补的数据尚不存在。 */
@Component
@RequiredArgsConstructor
public class AnimaticInitialization {
    private final TargetGovernanceService governance;
    private final TargetLeaseService leases;
    private final StoryboardEpisodeMapper episodes;
    private final DecisionInboxMapper decisions;
    private final ApprovalDependencyDigestService dependencies;

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lock(long project, long episode, int number, String holder) {
        var row = governance.lockRowForUpdate(project, TargetKinds.STORYBOARD_EPISODE, episode);
        if (!"LOCKED".equals(row.getState()) || row.getLockedAt() == null || row.getLockedBy() == null
                || !Objects.equals(episodes.selectById(episode).getEpisodeNumber(), number)) {
            return false;
        }
        var decision = decisions.selectOne(Wrappers.<DecisionInboxEntity>lambdaQuery()
                .eq(DecisionInboxEntity::getProjectId, project)
                .eq(DecisionInboxEntity::getTargetKind, TargetKinds.STORYBOARD_EPISODE)
                .eq(DecisionInboxEntity::getTargetId, episode)
                .eq(DecisionInboxEntity::getStatus, "APPROVED_LOCKED")
                .eq(DecisionInboxEntity::getDecidedBy, row.getLockedBy())
                .ge(DecisionInboxEntity::getDecidedAt, row.getLockedAt())
                .orderByDesc(DecisionInboxEntity::getId).last("LIMIT 1"));
        if (decision == null || decision.getReviewRunId() == null || !"ANIMATIC_PRE_VIZ".equals(decision.getCategory())
                || !dependencies.current(decision, List.of(episode))) {
            return false;
        }
        leases.requireWriteAllowed(project, TargetKinds.STORYBOARD_EPISODE, episode, holder);
        return true;
    }
}

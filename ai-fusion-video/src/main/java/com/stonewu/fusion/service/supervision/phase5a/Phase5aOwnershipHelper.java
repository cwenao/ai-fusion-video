package com.stonewu.fusion.service.supervision.phase5a;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.OverrideAuthorizationEntity;
import com.stonewu.fusion.mapper.project.ProjectMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardMapper;
import com.stonewu.fusion.mapper.supervision.OverrideAuthorizationMapper;
import com.stonewu.fusion.mapper.supervision.TargetGovernanceMapper;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.SupervisionRequestContext;
import com.stonewu.fusion.service.supervision.TargetGovernanceService.TargetKey;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetLeaseService;
import com.stonewu.fusion.service.supervision.TargetGovernanceState;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bOwnershipValidator;
import com.stonewu.fusion.service.supervision.phase4a.Phase4aOwnershipHelper;
import com.stonewu.fusion.service.supervision.phase4b.Phase4bOwnershipHelper;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import static com.stonewu.fusion.service.supervision.TargetKinds.SHOT;
import static com.stonewu.fusion.service.supervision.TargetKinds.STORYBOARD_EPISODE;
import static com.stonewu.fusion.service.supervision.TargetKinds.STORYBOARD_SCENE;

@Component
@RequiredArgsConstructor
public class Phase5aOwnershipHelper {
    private final Phase2bOwnershipValidator ownership;
    private final Phase4aOwnershipHelper craft;
    private final Phase4bOwnershipHelper workbench;
    private final ProjectMapper projects;
    private final StoryboardMapper boards;
    private final TargetGovernanceMapper rows;
    private final TargetGovernanceService governance;
    private final TargetLeaseService leases;
    private final OverrideAuthorizationMapper grants;
    private final PlatformTransactionManager transactions;

    static void check(boolean valid, String message) {
        if (!valid) {
            throw new SupervisionException(400, "BAD_REQUEST", message, Map.of());
        }
    }

    static void text(String value, int max, String label) {
        check(value != null && !value.isBlank() && value.length() <= max && value.equals(value.strip()),
                label + "不能为空、超长或包含首尾空格");
    }

    static SupervisionException conflict(String code, String message) {
        return new SupervisionException(409, code, message, Map.of());
    }

    StoryboardEpisode episode(Long project, Long id) {
        check(id != null && id > 0, "分集编号须为正整数");
        var episode = workbench.requireOwnedStoryboardEpisode(project, id);
        var board = boards.selectById(episode.getStoryboardId());
        ownership.requireProjectMatch(project, board == null ? null : board.getProjectId(), "分镜", id);
        return episode;
    }

    StoryboardItem shot(Long project, Long id) {
        check(id != null && id > 0, "镜头编号须为正整数");
        var shot = craft.requireOwnedShot(project, id);
        var episode = episode(project, shot.getStoryboardEpisodeId());
        var scene = ownership.findOwnedStoryboardScene(project, shot.getStoryboardSceneId());
        check(scene != null && episode.getId().equals(scene.getEpisodeId())
                && episode.getStoryboardId().equals(scene.getStoryboardId())
                && episode.getStoryboardId().equals(shot.getStoryboardId()), "镜头与分集、场次关联不一致");
        return shot;
    }

    Asset asset(Long project, Long id) {
        check(id != null && id > 0, "资产编号须为正整数");
        return craft.requireOwnedAsset(project, id, "资产");
    }

    static List<TargetKey> parentsAndShot(StoryboardItem shot) {
        return List.of(new TargetKey(STORYBOARD_EPISODE, shot.getStoryboardEpisodeId()),
                new TargetKey(STORYBOARD_SCENE, shot.getStoryboardSceneId()), new TargetKey(SHOT, shot.getId()));
    }

    // 冷启动先独立提交所有缺行。事务取得第一把排他锁后不再挂起以补行。
    void lock(Long project, Collection<TargetKey> targets) {
        var ordered = targets.stream().distinct()
                .sorted(Comparator.comparing(TargetKey::targetKind).thenComparing(TargetKey::targetId)).toList();
        var missing = ordered.stream().filter(k ->
                governance.getSnapshot(project, k.targetKind(), k.targetId()).id() == null).toList();
        if (!missing.isEmpty()) {
            TransactionTemplate seed = new TransactionTemplate(transactions);
            seed.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            seed.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
            // 同一项目多行 INSERT IGNORE 会互持重复键共享锁。仅冷启动时串行补行，
            // 独立提交并释放项目锁后，业务事务才按键升序锁定治理行。
            seed.executeWithoutResult(status -> {
                projects.lock(project);
                for (var key : missing) {
                    if (governance.getSnapshot(project, key.targetKind(), key.targetId()).id() == null) {
                        rows.insertIgnoreIfAbsent(project, key.targetKind(), key.targetId());
                    }
                }
            });
        }
        for (var key : ordered) {
            if (rows.selectForUpdate(project, key.targetKind(), key.targetId()) == null) {
                throw conflict("TARGET_CHANGED", "目标状态已变化，请刷新重试");
            }
            leases.requireWriteAllowed(project, key.targetKind(), key.targetId(),
                    SupervisionRequestContext.current().holderId());
        }
    }

    void writable(Long project, Collection<TargetKey> targets, boolean human, boolean consume) {
        lock(project, targets);
        for (var key : targets.stream().distinct().toList()) {
            checkWritable(project, key, human, consume);
        }
    }

    void checkWritable(Long project, TargetKey key, boolean human, boolean consume) {
        var state = governance.getSnapshot(project, key.targetKind(), key.targetId()).state();
        if (TargetGovernanceState.parse(state).isProtected()) {
            requireApproval(project, key, human, consume);
        }
    }

    // 初次锁稿时治理行可能仍为 DRAFT，仍须一次性人类授权。
    void requireApproval(Long project, Long episode, boolean human) {
        requireApproval(project, new TargetKey(STORYBOARD_EPISODE, episode), human, true);
    }

    private void requireApproval(Long project, TargetKey key, boolean human, boolean consume) {
        if (human) {
            return;
        }
        String token = SupervisionRequestContext.current().overrideToken();
        if (token == null || !token.matches("ovr-[0-9a-f]{32}")) {
            throw approvalRequired();
        }
        var now = LocalDateTime.now();
        var auth = grants.selectOne(Wrappers.<OverrideAuthorizationEntity>lambdaQuery()
                .eq(OverrideAuthorizationEntity::getProjectId, project)
                .eq(OverrideAuthorizationEntity::getTargetKind, key.targetKind())
                .eq(OverrideAuthorizationEntity::getTargetId, key.targetId())
                .eq(OverrideAuthorizationEntity::getAuthToken, token)
                .eq(OverrideAuthorizationEntity::getGrantMode, "SINGLE_USE")
                .isNotNull(OverrideAuthorizationEntity::getGrantedBy)
                .gt(OverrideAuthorizationEntity::getExpiresAt, now)
                .eq(OverrideAuthorizationEntity::getRemainingUses, 1));
        if (auth == null) {
            throw approvalRequired();
        }
        // 序列写入不解锁源视频。渲染预检只验票，回填与消耗在同一事务完成。
        if (consume && grants.update(null, Wrappers.<OverrideAuthorizationEntity>lambdaUpdate()
                .eq(OverrideAuthorizationEntity::getId, auth.getId())
                .eq(OverrideAuthorizationEntity::getRemainingUses, 1)
                .set(OverrideAuthorizationEntity::getRemainingUses, 0)
                .set(OverrideAuthorizationEntity::getConsumedAt, now)) != 1) {
            throw approvalRequired();
        }
    }

    private SupervisionException approvalRequired() {
        return new SupervisionException(403, "HUMAN_APPROVAL_REQUIRED", "请先由项目管理员批准本次操作", Map.of());
    }
}

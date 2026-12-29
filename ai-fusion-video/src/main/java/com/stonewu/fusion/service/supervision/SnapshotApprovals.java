package com.stonewu.fusion.service.supervision;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.supervision.DecisionInboxEntity;
import com.stonewu.fusion.entity.supervision.DeliverySnapshot;
import com.stonewu.fusion.mapper.supervision.DecisionInboxMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import java.time.LocalDateTime;
import java.util.Map;

// 快照与审批待办共用同一派单事务，审批待办不代替实际签名。
@Component
@RequiredArgsConstructor
public class SnapshotApprovals {
    private final DecisionInboxMapper decisions;
    private final CanvasJson json;

    void request(DeliverySnapshot snapshot) {
        create(snapshot, "DELIVERY_SNAPSHOT", "签署交付快照");
        if (snapshot.getComplianceRulePackSha() != null) {
            create(snapshot, "COMPLIANCE_REVIEW", "合规复核");
        }
    }

    private void create(DeliverySnapshot snapshot, String category, String title) {
        var now = LocalDateTime.now();
        var row = DecisionInboxEntity.builder().projectId(snapshot.getProjectId()).decisionType("SNAPSHOT_SIGNOFF")
                .category(category).title(title).status("PENDING").targetKind("deliverySnapshot").targetId(snapshot.getId())
                .targetVersion(snapshot.getSnapshotVersion()).dependencyDigest(snapshot.getSnapshotDigest())
                .summary("分集 #" + snapshot.getEpisodeId() + " · 快照 v" + snapshot.getSnapshotVersion())
                .evidenceJson(json.write(Map.of("episodeId", snapshot.getEpisodeId(), "evidenceGrade", "REAL",
                        "recommendedTab", "delivery"))).version(0).createTime(now).updateTime(now).build();
        decisions.insert(row);
    }

    void close(DeliverySnapshot snapshot, String category, String action, Long actor) {
        decisions.update(null, Wrappers.<DecisionInboxEntity>lambdaUpdate()
                .eq(DecisionInboxEntity::getProjectId, snapshot.getProjectId())
                .eq(DecisionInboxEntity::getDecisionType, "SNAPSHOT_SIGNOFF")
                .eq(DecisionInboxEntity::getTargetId, snapshot.getId())
                .eq(DecisionInboxEntity::getStatus, "PENDING")
                .eq(category != null, DecisionInboxEntity::getCategory, category)
                .set(DecisionInboxEntity::getStatus, action).set(DecisionInboxEntity::getDecisionAction, action)
                .set(DecisionInboxEntity::getDecidedBy, actor).set(DecisionInboxEntity::getDecidedAt, LocalDateTime.now())
                .setIncrBy(DecisionInboxEntity::getVersion, 1));
    }
}

package com.stonewu.fusion.entity.supervision.phase3b;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@TableName("afv_autonomy_decision_audit")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AutonomyDecisionAuditEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Integer targetVersion;
    private String approvalScope;
    private String dependencyDigest;
    private String evidenceSnapshotJson;
    private Long projectId;
    private Long episodeId;
    private String targetKind;
    private Long targetId;
    private String shotTier;
    private Integer rawVlmScore;
    private Integer calibratedVlmScore;
    private Integer deterministicGatePassed;
    private Integer continuityWarningsCount;
    private Integer policyVersion;
    private String verdict;
    private String reasonDetail;
    private Long decisionInboxId;
    private LocalDateTime createdAt;
}

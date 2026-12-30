package com.stonewu.fusion.entity.supervision;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@TableName("afv_decision_inbox")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DecisionInboxEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long reviewRunId;
    private Integer targetVersion;
    private String approvalScope;
    private String dependencyDigest;
    private String evidenceSnapshotJson;
    private Long projectId;
    private String decisionType;
    private String category;
    private String title;
    private String summary;
    private String status;
    private String targetKind;
    private Long targetId;
    private String targetIdsJson;
    private String evidenceJson;
    private Long requestedBy;
    private String requesterRole;
    private Integer requestedBudgetUnits;
    private String decisionAction;
    private String decisionNote;
    private Long decidedBy;
    private LocalDateTime decidedAt;
    @TableField(exist = false)
    private String overrideGrantId;
    private Integer version;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}

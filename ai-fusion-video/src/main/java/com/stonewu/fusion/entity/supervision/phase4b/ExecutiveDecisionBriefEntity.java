package com.stonewu.fusion.entity.supervision.phase4b;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@TableName("afv_executive_decision_brief")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ExecutiveDecisionBriefEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long decisionId;
    private String targetKey;
    private String headlineConflict;
    private String attemptsRootCause;
    private String visualEvidenceJson;
    private String optionCardsJson;
    private String recommendedOptionCode;
    private String selectedOptionCode;
    private Long resolvedBy;
    private LocalDateTime resolvedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

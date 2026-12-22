package com.stonewu.fusion.entity.supervision.phase3b;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@TableName("afv_autonomy_governance_policy")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AutonomyGovernancePolicyEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String profileMode;
    private Integer bTierAutoApproveMinVlm;
    private Integer aTierAutoApproveMinVlm;
    private Integer sTierRequireHuman;
    private String mandatoryHumanGatesJson;
    private Integer maxCriticRuleDivergence;
    private Integer maxBudgetOverrunPct;
    private Integer enabled;
    private Integer policyVersion;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}

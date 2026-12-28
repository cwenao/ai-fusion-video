package com.stonewu.fusion.entity.supervision;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

@Data
@TableName("afv_compliance_decision")
public class ComplianceDecision {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long deliverySnapshotId;
    private String snapshotDigest;
    private String complianceRulePackSha;
    private String artifactDigest;
    private Long actorId;
    private String roleCode;
    private String domainCode;
    private String decision;
}

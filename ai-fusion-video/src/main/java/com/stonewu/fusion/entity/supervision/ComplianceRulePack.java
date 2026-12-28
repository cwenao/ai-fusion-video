package com.stonewu.fusion.entity.supervision;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.time.LocalDate;

@Data
@TableName("afv_compliance_rule_pack")
public class ComplianceRulePack {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String packCode;
    private String domainCode;
    private String roleCode;
    private String ruleGitCommitSha;
    private LocalDate effectiveDate;
    private String licenseCategory;
    private Boolean commercialAd;
    private String pageContextJson;
    private String approvalMaterialDigest;
    private String rulesJson;
    private String policyTagsJson;
    private Integer version;
    private String status;
}

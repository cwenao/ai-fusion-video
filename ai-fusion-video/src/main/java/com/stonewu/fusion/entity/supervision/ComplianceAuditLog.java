package com.stonewu.fusion.entity.supervision;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

@Data
@TableName("afv_compliance_audit_log")
public class ComplianceAuditLog {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String packCode;
    private String ruleGitCommitSha;
    private Integer packVersion;
    private String checkpoint;
    private String targetKind;
    private Long targetId;
    private Integer lineIdx;
    private String verbatimText;
    private String matchedRuleCode;
    private String matchedTerm;
    private Boolean blocked;
}

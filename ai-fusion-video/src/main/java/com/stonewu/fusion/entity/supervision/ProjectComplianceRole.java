package com.stonewu.fusion.entity.supervision;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

@Data
@TableName("afv_project_compliance_role")
public class ProjectComplianceRole {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long userId;
    private String roleCode;
    private String domainCode;
}

package com.stonewu.fusion.entity.supervision.director;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("afv_external_approver_binding")
public class ExternalApproverBinding {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String externalId;
    private Long userId;
    private Boolean enabled;
    private String roleCode;
    private LocalDateTime updatedAt;
}

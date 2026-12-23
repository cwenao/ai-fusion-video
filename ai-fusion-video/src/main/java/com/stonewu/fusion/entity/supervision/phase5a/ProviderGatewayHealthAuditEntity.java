package com.stonewu.fusion.entity.supervision.phase5a;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("afv_provider_gateway_health_audit")
public class ProviderGatewayHealthAuditEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String modality;
    private String primaryProviderCode;
    private String primaryModelCode;
    private String targetKind;
    private Long targetId;
    private Integer attemptNo;
    private String outcomeType;
    private Long latencyMs;
    private String originalPromptSha256;
    private String sanitizedPromptCopy;
    private String effectiveProviderCode;
    private String effectiveModelCode;
    private String whitelistPolicyRef;
    private Double rollingSuccessRate;
    @TableField("rolling_p95_ms")
    private Long rollingP95Ms;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

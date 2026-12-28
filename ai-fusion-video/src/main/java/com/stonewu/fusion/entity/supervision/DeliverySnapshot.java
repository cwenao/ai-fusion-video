package com.stonewu.fusion.entity.supervision;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("afv_delivery_snapshot")
public class DeliverySnapshot {
    @TableId(type = IdType.AUTO)
    private Long id;
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private Long projectId;
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private Long episodeId;
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private Long productionRunId;
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private Long runEpoch;
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private Integer snapshotVersion;
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private String snapshotDigest;
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private String productionProfile;
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private String shotTargetsJson;
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private String inputMediaDigestsJson;
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private String dialogueVerbatimJson;
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private String refPackDigestsJson;
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private String voiceBindingsJson;
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private String complianceRulePackSha;
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private String publishPageContextJson;
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private String requiredChecksJson;
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private String requiredSignoffsJson;
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private String manifestDigest;
    private String status;
    private String invalidationReason;
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime createdAt;

    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    public String legalDisclaimer() {
        return "内部双签不替代法定广告审查";
    }

    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    public boolean autoPublishEnabled() {
        return false;
    }
}

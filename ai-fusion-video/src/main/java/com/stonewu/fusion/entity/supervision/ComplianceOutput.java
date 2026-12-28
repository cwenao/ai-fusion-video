package com.stonewu.fusion.entity.supervision;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

@Data
@TableName("afv_compliance_output")
public class ComplianceOutput {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long deliverySnapshotId;
    private String snapshotDigest;
    private String contentHash;
    private String metadataJson;
}

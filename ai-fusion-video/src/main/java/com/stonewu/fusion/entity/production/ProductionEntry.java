package com.stonewu.fusion.entity.production;

import com.baomidou.mybatisplus.annotation.*;
import lombok.*;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("afv_prod_entry")
public class ProductionEntry {
    @TableId(type = IdType.INPUT)
    private String id;
    private Long projectId;
    private Long actorId;
    private Long teamId;
    private Integer projectEpoch;
    private String kindCode;
    private String subjectId;
    private Integer sequenceNo;
    private String stateCode;
    private Integer stateVer;
    private String bodyJson;
    private String digest;
    private Long deliverySnapshotId;
    private String snapshotDigest;
    private String grantId;
    private LocalDateTime expiresAt;
    private String submissionId;
    private String resultJson;
    private Integer leaseEpoch;
    private LocalDateTime leaseUntil;
    private LocalDateTime createdAt;
}

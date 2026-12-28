package com.stonewu.fusion.entity.supervision;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("afv_delivery_signoff")
public class DeliverySignoff {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long deliverySnapshotId;
    private String snapshotDigest;
    private String roleCode;
    private Long actorId;
    private LocalDateTime createdAt;
}

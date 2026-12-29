package com.stonewu.fusion.entity.supervision.director;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("afv_external_delivery")
public class ExternalDelivery {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long decisionId;
    private Integer decisionVersion;
    private String channelKey;
    private String status;
    private LocalDateTime createdAt;
    private Integer attemptCount;
    private Integer maxAttempts;
    private LocalDateTime nextRetryAt;
    private LocalDateTime sendingStartedAt;
    private String lastError;
    private LocalDateTime escalatedAt;
}

package com.stonewu.fusion.entity.supervision;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Data;

@Data
@TableName("afv_dispatch_plan")
public class DispatchPlan {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String jobId;
    private String kind;
    private Long projectId;
    private Long actorId;
    private Long teamId;
    private String payloadJson;
    private String status;
    private LocalDateTime nextRetryAt;
    private String claimToken;
    private String resultId;
    private String businessDigest;
    private Integer attemptCount;
    private Integer maxAttempts;
    private Long productionRunId;
    private Long runEpoch;
}

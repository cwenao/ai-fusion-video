package com.stonewu.fusion.entity.supervision;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Data;

@Data
@TableName("afv_run_snapshot")
public class RunSnapshot {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long runId;
    private Long runEpoch;
    private Integer runVersion;
    private Long parentSnapshotId;
    private Integer parentVersion;
    private Long seed;
    private String promptDigest;
    private String refPackDigest;
    private Long routingPlanVersion;
    private String routingDigest;
    private String decisionDigest;
    private String stageCode;
    private String status;
    private String stagesJson;
    private String inputsJson;
    private LocalDateTime createdAt;
}

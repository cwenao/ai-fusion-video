package com.stonewu.fusion.entity.supervision.phase2b;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@TableName("afv_production_run")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ProductionRunEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String runCode;
    private String episodeRange;
    private String directorAgentId;
    private String reviewerSessionId;
    private LocalDateTime reviewerBoundAt;
    private String currentStageCode;
    private String status;
    private Integer version;
    private Long createdBy;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
    private Long runEpoch;
    private Long budgetPoolId;
    private Long snapshotId;
    private Long holdDecisionId;
    private String scheduleJson;
}

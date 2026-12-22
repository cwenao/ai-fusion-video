package com.stonewu.fusion.entity.supervision.phase2b;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@TableName("afv_production_stage_state")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ProductionStageStateEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long runId;
    private Long projectId;
    private Integer stageOrder;
    private String stageCode;
    private String stageName;
    private String status;
    private Integer revisionRound;
    private Integer maxRevisionRounds;
    private String lastReviewerSessionId;
    private Long lastDecisionId;
    private String lastNote;
    private LocalDateTime startedAt;
    private LocalDateTime completedAt;
    private Integer version;
    private LocalDateTime updateTime;
}

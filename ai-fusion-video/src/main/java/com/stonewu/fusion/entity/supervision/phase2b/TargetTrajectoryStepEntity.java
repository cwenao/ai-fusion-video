package com.stonewu.fusion.entity.supervision.phase2b;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@TableName("afv_target_trajectory_step")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TargetTrajectoryStepEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Integer episodeNumber;
    private String targetKind;
    private Long targetId;
    private Integer versionNo;
    private BigDecimal durationSec;
    private Integer actionBeatCount;
    private String promptDimensionsJson;
    private String promptText;
    private String promptDiffSummary;
    private String refMediaIdsJson;
    private String modelCode;
    private String modelParamsJson;
    private BigDecimal precheckScore;
    private BigDecimal gateScore;
    private String repairLevel;
    private Integer computeUnitsCost;
    private String verdictStatus;
    private Long recipeId;
    private Long actorId;
    private LocalDateTime createTime;
}

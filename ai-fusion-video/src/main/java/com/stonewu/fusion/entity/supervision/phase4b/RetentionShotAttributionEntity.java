package com.stonewu.fusion.entity.supervision.phase4b;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@TableName("afv_retention_shot_attribution")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RetentionShotAttributionEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long telemetryId;
    private Long episodeId;
    private Long shotId;
    private Long startMs;
    private Long endMs;
    private BigDecimal retentionDeltaPct;
    private String attributionClass;
    private String linkedBeatType;
    private Long linkedRecipeId;
    private BigDecimal recipeWeightDelta;
    private String playbookRecommendation;
    private LocalDateTime createdAt;
}

package com.stonewu.fusion.entity.supervision.phase5b;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@TableName("afv_red_shot_zero_cost_preview")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RedShotZeroCostPreviewEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long episodeId;
    private Long shotId;
    private Long defectWindowStartMs;
    private Long defectWindowEndMs;
    private String defectCategory;
    private String zeroCostStrategy;
    private String previewMediaId;
    private BigDecimal paidCreditCost;
    private Long linkedAnnotationId;
    private Long compiledL15PlanId;
    private Long compiledMangaFxId;
    private String humanDecision;
    private Long decidedBy;
    private LocalDateTime decidedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

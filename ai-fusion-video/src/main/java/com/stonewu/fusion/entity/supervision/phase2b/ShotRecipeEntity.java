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

@TableName("afv_shot_recipe")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ShotRecipeEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String scope;
    private String title;
    private String genreStyleTag;
    private String sceneCategory;
    private String framingScale;
    private String cameraMotion;
    private BigDecimal optimalDurationMinSec;
    private BigDecimal optimalDurationMaxSec;
    private String continuityLinkMode;
    private String promptSlotSkeletonJson;
    private String refBindingPatternJson;
    private String negativeGuardTermsJson;
    private String modelParamsJson;
    private String sourceTargetKind;
    private Long sourceTargetId;
    private Long sourceStepId;
    private Integer reuseCount;
    private Integer approvedCount;
    private Integer rejectedCount;
    private BigDecimal winRateScore;
    private Integer active;
    private Long createdBy;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}

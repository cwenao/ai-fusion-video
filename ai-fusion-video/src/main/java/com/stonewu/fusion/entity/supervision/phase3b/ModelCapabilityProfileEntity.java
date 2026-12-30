package com.stonewu.fusion.entity.supervision.phase3b;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@TableName("afv_model_capability_profile")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ModelCapabilityProfileEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String supportedSecondsJson;

    private String modelCode;
    private String generationMode;
    private String dialectFamily;
    private String displayName;
    private BigDecimal minDurationSec;
    private BigDecimal maxDurationSec;
    private BigDecimal costUnitsPerSec;
    private Integer priorAlpha;
    private Integer priorBeta;
    private Integer attemptCount;
    private Integer firstPassCount;
    private BigDecimal smoothedWinRate;
    private String fallbackModelCode;
    private Integer enabled;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}

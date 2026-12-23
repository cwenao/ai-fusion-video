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

@TableName("afv_golden_drift_audit")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class GoldenDriftAuditEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Integer episodeNo;
    private Integer baselineEpisodeNo;
    private BigDecimal paletteHistogramDrift;
    private BigDecimal identityFeatureDrift;
    private BigDecimal personaSpeechDrift;
    private BigDecimal compositeDriftScore;
    private String alertLevel;
    private Integer autopilotHalted;
    private String diagnosisJson;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

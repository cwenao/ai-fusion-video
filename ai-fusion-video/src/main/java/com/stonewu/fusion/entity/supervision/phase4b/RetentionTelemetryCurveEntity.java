package com.stonewu.fusion.entity.supervision.phase4b;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@TableName("afv_retention_telemetry_curve")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RetentionTelemetryCurveEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long episodeId;
    private String platformProfile;
    private Long sampleViews;
    @TableField("hook_3s_retention_rate")
    private BigDecimal hook3sRetentionRate;
    private BigDecimal completionRate;
    private BigDecimal paywallConversionRate;
    private String timecodeBucketsJson;
    private LocalDateTime ingestedAt;
    private LocalDateTime updatedAt;
}

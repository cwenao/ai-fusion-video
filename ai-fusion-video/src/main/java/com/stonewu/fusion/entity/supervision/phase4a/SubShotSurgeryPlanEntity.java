package com.stonewu.fusion.entity.supervision.phase4a;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("afv_subshot_surgery_plan")
public class SubShotSurgeryPlanEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long shotId;
    private String sourceVideoMediaId;
    private String keepRangesJson;
    private String defectRangesJson;
    private String surgeryStrategy;
    private String extractedBridgeAnchorMediaId;
    private String bridgeClipMediaId;
    private String splicedOutputMediaId;
    private BigDecimal savedComputePct;
    private String status;
    private String diagnosisNote;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

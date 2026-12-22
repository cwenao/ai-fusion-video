package com.stonewu.fusion.entity.supervision.phase2b;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@TableName("afv_repair_prescription")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RepairPrescriptionEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long annotationId;
    private String targetKind;
    private Long targetId;
    private String repairLevel;
    private String status;
    private String intentSummary;
    private String timelinePatchJson;
    private String lockContractJson;
    private String lineageImpactJson;
    private Integer estimatedComputeUnits;
    private Long acknowledgedBy;
    private LocalDateTime acknowledgedAt;
    private String ackNote;
    private Long createdBy;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}

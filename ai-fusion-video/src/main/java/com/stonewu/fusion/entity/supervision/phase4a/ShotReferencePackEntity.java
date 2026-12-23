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
@TableName("afv_shot_reference_pack")
public class ShotReferencePackEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long shotId;
    private BigDecimal cameraAzimuthDeg;
    private String shotScaleCode;
    private Integer maxSlotBudget;
    private String selectedSlotBindingsJson;
    private String photobashedHeadPlateMediaId;
    private String photobashedTailPlateMediaId;
    private String antiBleedLayoutJson;
    private Integer readinessPassed;
    private String diagnosisText;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

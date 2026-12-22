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

@TableName("afv_repair_pinpoint_annotation")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RepairPinpointAnnotationEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String targetKind;
    private Long targetId;
    private Long frameTimestampMs;
    private BigDecimal regionX;
    private BigDecimal regionY;
    private BigDecimal regionWidth;
    private BigDecimal regionHeight;
    private String directorComment;
    private String defectTagsJson;
    private String mediaResourceId;
    private Long createdBy;
    private LocalDateTime createTime;
}

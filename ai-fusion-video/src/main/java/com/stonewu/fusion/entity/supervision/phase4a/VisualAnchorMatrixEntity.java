package com.stonewu.fusion.entity.supervision.phase4a;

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

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("afv_visual_anchor_matrix")
public class VisualAnchorMatrixEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String targetKind;
    private Long targetId;
    private String frontMediaId;
    @TableField("side_3q_media_id")
    private String side3qMediaId;
    private String backMediaId;
    private String expressionGridMediaId;
    private String propDetailMediaId;
    private BigDecimal heightCm;
    private String bodyRatioTag;
    private Integer completenessScore;
    private Integer gatePassed;
    private Integer lockedVersion;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

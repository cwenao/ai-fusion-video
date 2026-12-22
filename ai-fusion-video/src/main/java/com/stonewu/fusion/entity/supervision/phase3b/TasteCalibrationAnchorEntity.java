package com.stonewu.fusion.entity.supervision.phase3b;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@TableName("afv_taste_calibration_anchor")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TasteCalibrationAnchorEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String targetKind;
    private Long targetId;
    private String mediaId;
    private Integer vlmScoreAtOverride;
    private String vlmVerdictAtOverride;
    private String humanOverrideType;
    private String tasteDimension;
    private String tasteTag;
    private String directorNote;
    private Integer scorePenaltyOrBoost;
    private Integer active;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}

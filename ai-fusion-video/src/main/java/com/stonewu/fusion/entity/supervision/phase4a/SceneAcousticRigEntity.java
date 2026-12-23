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
@TableName("afv_scene_acoustic_rig")
public class SceneAcousticRigEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long sceneId;
    private String spacePreset;
    private BigDecimal reverbWetRatio;
    private Integer highpassHz;
    private Integer lowpassHz;
    private BigDecimal distanceAttenuationDb;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

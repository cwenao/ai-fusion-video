package com.stonewu.fusion.entity.supervision.phase4a;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("afv_manga_fx_layer_spec")
public class MangaFxLayerSpecEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long shotId;
    private String panelLayout;
    private String speedlineStyle;
    private String impactFlashFramesJson;
    private String cameraShakeCurveJson;
    private String onomatopoeiaItemsJson;
    private String moodLutPreset;
    private String partnerMediaIdsJson;
    private String renderedFxMediaId;
    private Integer appliedToTimeline;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

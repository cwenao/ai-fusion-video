package com.stonewu.fusion.entity.supervision.phase2a;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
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
@TableName("afv_bible_scene_rig")
public class BibleSceneRigEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Integer episodeNumber;
    private Long sceneId;
    private String sceneCode;
    private String establishingMasterMediaId;
    private String lightingDirection;
    private String colorTempTag;
    @TableField("axis_180_rule")
    private String axis180Rule;
    private String timeWeatherTag;
    private String characterVariantMapJson;
    private String presentPropAssetIdsJson;
    private String spatialNotes;
    private Integer version;
    private Long createdBy;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}

package com.stonewu.fusion.entity.supervision.phase3a;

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
@TableName("afv_narrative_beat_node")
public class NarrativeBeatNodeEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Integer episodeNumber;
    private Long sceneId;
    private Integer beatOrder;
    private String beatType;
    private BigDecimal startEstSec;
    private BigDecimal durationEstSec;
    private Integer dialogueChars;
    private Integer actionDensityScore;
    private Integer tensionScore;
    private String summary;
    private String referencedFactCodesJson;
    private String linkedShotIdsJson;
    private String actorAssetIdsJson;
    private Integer version;
    private Long updatedBy;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}

package com.stonewu.fusion.entity.supervision.phase2a;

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
@TableName("afv_timeline_manifest")
public class TimelineManifestEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long episodeId;
    private Long sceneId;
    private String scopeKey;
    private String title;
    private Integer fps;
    private Integer width;
    private Integer height;
    private String videoClipsJson;
    private String dialogueClipsJson;
    private String bgmSfxClipsJson;
    private String subtitleCuesJson;
    private String animaticMediaId;
    private Long animaticDecisionId;
    private Integer animaticApproved;
    private String roughCutMediaId;
    private Integer roughCutStale;
    private BigDecimal totalDurationSec;
    private String timecodeMapJson;
    private Integer version;
    private Long updatedBy;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}

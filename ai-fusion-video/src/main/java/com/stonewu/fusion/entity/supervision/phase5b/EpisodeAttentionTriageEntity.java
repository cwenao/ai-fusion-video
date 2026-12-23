package com.stonewu.fusion.entity.supervision.phase5b;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@TableName("afv_episode_attention_triage")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EpisodeAttentionTriageEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long episodeId;
    private Integer totalShotCount;
    private String greenShotIdsJson;
    private String amberShotIdsJson;
    private String redShotIdsJson;
    private String greenContactStripMediaId;
    private String amberHighlightReelMediaId;
    private Integer amberReelDurationMs;
    private Integer greenBatchSignedOff;
    private String triageSummaryJson;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

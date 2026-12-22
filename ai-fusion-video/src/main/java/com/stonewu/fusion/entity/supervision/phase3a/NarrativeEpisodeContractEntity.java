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
@TableName("afv_narrative_episode_contract")
public class NarrativeEpisodeContractEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Integer episodeNumber;
    private Long episodeId;
    private String openingHookType;
    private BigDecimal openingHookDeadlineSec;
    private BigDecimal targetDurationSec;
    private BigDecimal maxBeatGapSec;
    private BigDecimal maxPureDialogueRunSec;
    private String cliffhangerType;
    private Integer cliffhangerPayoffEpisode;
    private Integer isFinale;
    private String emotionalArcJson;
    private Integer retentionReadinessScore;
    private Integer gatePassed;
    private String lastGateIssuesJson;
    private Integer version;
    private Long updatedBy;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}

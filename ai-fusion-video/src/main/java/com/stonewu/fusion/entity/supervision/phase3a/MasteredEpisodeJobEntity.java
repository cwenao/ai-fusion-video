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
@TableName("afv_mastered_episode_job")
public class MasteredEpisodeJobEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long episodeId;
    private Long mixPlanId;
    private String masteredVideoMediaId;
    private Integer durationMs;
    private BigDecimal measuredLufs;
    private BigDecimal measuredTruePeakDb;
    private Integer duckingWindowsCount;
    private Integer sfxMixedCount;
    private Integer lipsyncCheckedShots;
    private Integer qcPassed;
    private String qcDetailJson;
    private String status;
    private String errorMessage;
    private String requestJson;
    private LocalDateTime leaseUntil;
    private String renderAttemptId;
    private Long actorId;
    private LocalDateTime createdAt;
}

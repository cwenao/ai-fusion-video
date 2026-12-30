package com.stonewu.fusion.entity.supervision.phase3b;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@TableName("afv_season_episode_dag_node")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SeasonEpisodeDagNodeEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long batchId;
    private Long projectId;
    private Integer episodeNumber;
    private Long episodeId;
    private String stageCode;
    private String roleQueue;
    private Long leaseEpoch;
    private LocalDateTime heartbeatAt;
    private String dependsOnNodeIdsJson;
    private String sharedAssetIdsJson;
    private String claimedByWorker;
    private Long linkedRunId;
    private String status;
    private Integer estimatedUnits;
    private Integer actualUnits;
    private String freezeReason;
    private LocalDateTime updatedAt;
    private String claimedPrincipalKey;
    private Long claimAttempt;
    private String claimedLeaseToken;
    private Long claimedRunEpoch;
    private LocalDateTime claimExpiresAt;
    private Long fencingToken;
    private LocalDateTime leaseExpiresAt;
    private LocalDateTime retryAfter;
    private Integer failureCount;
    private String progressJson;
    private Long decisionId;
}

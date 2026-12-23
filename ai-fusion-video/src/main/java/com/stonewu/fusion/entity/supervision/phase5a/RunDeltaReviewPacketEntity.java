package com.stonewu.fusion.entity.supervision.phase5a;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("afv_run_delta_review_packet")
public class RunDeltaReviewPacketEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long runId;
    private Long workbenchSessionId;
    private String stageCode;
    private Integer roundNo;
    private String pinnedReviewerSessionId;
    private String baselineSnapshotSha256;
    private String currentSnapshotSha256;
    private String unresolvedBlockersJson;
    private String changedTargetsDiffJson;
    private String impactedLineageGateReceiptsJson;
    private String unchangedPassedDigestsJson;
    private Integer fullPayloadTokenEstimate;
    private Integer deltaPayloadTokenEstimate;
    private Double noiseReductionRatio;
    private String reviewVerdict;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

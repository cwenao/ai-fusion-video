package com.stonewu.fusion.entity.supervision.kernel;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("afv_generation_snapshot_projection")
public class GenerationSnapshotProjection {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String source;
    private String submissionKey;
    private String jobId;
    private String agentRunId;
    private String subTaskKey;
    private Long productionRunId;
    private Long runEpoch;
    private String modality;
    private String targetKind;
    private Long targetId;
    private String stage;
    private String status;
    private Long revision;
    private String artifactMediaIdsJson;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String errorCode;
    private Long lastEventId;
    private LocalDateTime updatedAt;
}

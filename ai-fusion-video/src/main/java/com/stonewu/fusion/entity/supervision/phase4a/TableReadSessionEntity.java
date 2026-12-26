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
@TableName("afv_table_read_session")
public class TableReadSessionEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Integer targetVersion;
    private String approvalScope;
    private String dependencyDigest;
    private String evidenceSnapshotJson;
    private Long projectId;
    private Long episodeId;
    private String renderedAudioMediaId;
    private String renderedVideoMediaId;
    private Integer totalDurationMs;
    private Integer lineCount;
    private Integer overlapInterruptCount;
    private Integer emotionMismatchCount;
    private Integer gatePassed;
    private Integer humanApproved;
    private Long approvedBy;
    private String approvedNote;
    private LocalDateTime approvedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

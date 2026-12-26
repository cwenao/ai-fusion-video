package com.stonewu.fusion.entity.supervision;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@TableName("afv_target_review_event")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TargetReviewEventEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Integer targetVersion;
    private String approvalScope;
    private String dependencyDigest;
    private String evidenceSnapshotJson;
    private Long projectId;
    private String targetKind;
    private Long targetId;
    private Integer revisionNo;
    private String decision;
    private String defectTagsJson;
    private String timecode;
    private String note;
    private String promptSnapshot;
    private String mediaUrl;
    private Long precheckId;
    private Long actorId;
    private LocalDateTime createTime;
}

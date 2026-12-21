package com.stonewu.fusion.entity.supervision;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@TableName("afv_target_governance")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TargetGovernanceEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String targetKind;
    private Long targetId;
    private String state;
    private Integer version;
    private Long lockedBy;
    private LocalDateTime lockedAt;
    private String lockReason;
    private String dirtyReason;
    private String dirtySourceKind;
    private Long dirtySourceId;
    private Integer revisionCount;
    private Integer consecutiveReworks;
    private String lastDefectTagsJson;
    private String lastReviewNote;
    private String lastReviewTimecode;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}

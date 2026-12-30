package com.stonewu.fusion.entity.supervision.phase3a;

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
@TableName("afv_stage_keyframe_anchor_pair")
public class StageKeyframeAnchorPairEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String firstFrameMediaId;
    private String lastFrameMediaId;

    private Long shotId;
    private Long blockingPlanId;
    private String stageGuideMediaId;
    private String firstKeyframeMediaId;
    private String lastKeyframeMediaId;
    private String compiledFramingAxisClause;
    private String compiledInitialStateClause;
    private String compiledEndStateClause;
    private String handednessGuardClause;
    private Integer syncToPromptSpec;
    private Integer version;
    private Long updatedBy;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}

package com.stonewu.fusion.entity.supervision.phase2a;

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
@TableName("afv_shot_plan_continuity_link")
public class ShotPlanContinuityLinkEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long sceneId;
    private String chainGroupId;
    private Integer sequenceOrder;
    private Long fromShotId;
    private Long toShotId;
    private String transitionLinkMode;
    private String tailFrameMediaId;
    private String eyelineDirection;
    private Integer audioLeadLagMs;
    private String handoffPoseNote;
    private Integer version;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}

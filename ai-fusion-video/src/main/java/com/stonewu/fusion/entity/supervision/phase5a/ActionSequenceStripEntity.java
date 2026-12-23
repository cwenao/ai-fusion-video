package com.stonewu.fusion.entity.supervision.phase5a;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("afv_action_sequence_strip")
public class ActionSequenceStripEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long episodeId;
    private String sequenceCode;
    private String title;
    private String orderedShotIdsJson;
    private String beatPhasesJson;
    private String compiledMotionSlotsJson;
    private String momentumGateStatus;
    private String violationDetailsJson;
    private String timeRemapSpecJson;
    private String renderedSequenceMediaId;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

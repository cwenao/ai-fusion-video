package com.stonewu.fusion.entity.supervision.phase2a;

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
@TableName("afv_timeline_render_job")
public class TimelineRenderJobEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long manifestId;
    private String renderKind;
    private String status;
    private String outputMediaId;
    private BigDecimal totalDurationSec;
    private Integer clipCount;
    private String timecodeMapJson;
    private String errorMessage;
    private String requestJson;
    private String requestDigest;
    private LocalDateTime leaseUntil;
    private String renderAttemptId;
    private Long actorId;
    private LocalDateTime createTime;
}

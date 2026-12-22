package com.stonewu.fusion.entity.supervision.phase2b;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@TableName("afv_event_delivery_log")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EventDeliveryLogEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long eventId;
    private Long subscriptionId;
    private Long projectId;
    private String deliveryId;
    private String targetUrl;
    private Integer attemptNo;
    private String status;
    private Integer httpStatus;
    private String responseSnippet;
    private String errorMessage;
    private Integer durationMs;
    private LocalDateTime createTime;
}

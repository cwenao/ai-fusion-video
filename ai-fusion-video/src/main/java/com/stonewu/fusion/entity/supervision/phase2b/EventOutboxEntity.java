package com.stonewu.fusion.entity.supervision.phase2b;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@TableName("afv_event_outbox")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EventOutboxEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long runId;
    private String eventType;
    private String aggregateKind;
    private Long aggregateId;
    private String payloadJson;
    private String status;
    private Integer attemptCount;
    private Integer maxAttempts;
    private LocalDateTime nextAttemptAt;
    private String lockedBy;
    private LocalDateTime lockedAt;
    private String lastError;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}

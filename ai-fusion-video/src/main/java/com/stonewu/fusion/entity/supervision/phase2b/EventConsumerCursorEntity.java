package com.stonewu.fusion.entity.supervision.phase2b;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@TableName("afv_event_consumer_cursor")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EventConsumerCursorEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String consumerId;
    private Long lastEventId;
    private LocalDateTime updateTime;

    @JsonProperty
    public Long ackedCursorId() {
        return lastEventId;
    }
}

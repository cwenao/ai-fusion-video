package com.stonewu.fusion.entity.supervision.phase2b;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.ToString;

import java.time.LocalDateTime;

@TableName("afv_event_subscription")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EventSubscriptionEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String subscriberName;
    private String targetUrl;
    @ToString.Exclude
    @JsonIgnore
    private String secretKey;
    private String eventTypesJson;
    private Integer active;
    private Integer timeoutMs;
    private Integer maxRetries;
    private Long createdBy;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}

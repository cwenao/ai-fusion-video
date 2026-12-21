package com.stonewu.fusion.entity.supervision;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@TableName("afv_idempotency_ledger")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class IdempotencyLedgerEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long actorId;
    private String operationCode;
    private String requestId;
    private String requestFingerprint;
    private String runId;
    private String receiptJson;
    private String status;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}

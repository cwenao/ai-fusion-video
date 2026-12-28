package com.stonewu.fusion.entity.supervision;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Data;

@Data
@TableName("afv_business_intent_ledger")
public class BusinessIntent {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String businessIntentKey;
    private String principalKey;
    private String paramDigest;
    private String requestDigest;
    private String status;
    private String receiptJson;
    private LocalDateTime updatedAt;
    private LocalDateTime createdAt;
}

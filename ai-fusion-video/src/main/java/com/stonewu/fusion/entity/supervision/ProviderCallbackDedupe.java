package com.stonewu.fusion.entity.supervision;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("afv_provider_callback_dedupe")
public class ProviderCallbackDedupe {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String providerCode;
    private String callbackId;
    private String submissionKey;
    private String payloadDigest;
    private LocalDateTime receivedAt;
}

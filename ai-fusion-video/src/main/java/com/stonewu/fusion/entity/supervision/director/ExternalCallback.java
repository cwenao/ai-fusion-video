package com.stonewu.fusion.entity.supervision.director;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("afv_external_callback")
public class ExternalCallback {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String callbackId;
    private Long decisionId;
    private String bodyDigest;
    private Long userId;
    private LocalDateTime createdAt;
}

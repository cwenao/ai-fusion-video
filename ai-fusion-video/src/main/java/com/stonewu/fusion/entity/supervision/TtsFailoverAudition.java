package com.stonewu.fusion.entity.supervision;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("afv_tts_failover_audition")
public class TtsFailoverAudition {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long shotId;
    private Long modelId;
    private Long authorizedBy;
    private String primaryProvider;
    private String backupProvider;
    private String voiceDigest;
    private String auditionMediaId;
    private String status;
    private LocalDateTime expiresAt;
}

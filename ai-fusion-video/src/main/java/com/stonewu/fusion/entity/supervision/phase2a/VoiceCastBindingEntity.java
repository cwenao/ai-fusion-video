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
@TableName("afv_voice_cast_binding")
public class VoiceCastBindingEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long characterAssetId;
    private String voiceCode;
    private String voiceName;
    private BigDecimal speechRate;
    private String defaultEmotion;
    private String sampleMediaId;
    private String notes;
    private Integer version;
    private Long updatedBy;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}

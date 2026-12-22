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
@TableName("afv_voice_dialogue_audio")
public class VoiceDialogueAudioEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long episodeId;
    private Long sceneId;
    private Long shotId;
    private Long characterAssetId;
    private String voiceCode;
    private String dialogueText;
    private String audioMediaId;
    private Integer isGuideTrack;
    private BigDecimal measuredDurationSec;
    private Integer sampleRate;
    private Integer channels;
    private Integer leadLagMs;
    private Integer version;
    private Long updatedBy;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}

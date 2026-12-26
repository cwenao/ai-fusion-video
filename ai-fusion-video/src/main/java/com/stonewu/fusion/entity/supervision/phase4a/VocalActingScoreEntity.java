package com.stonewu.fusion.entity.supervision.phase4a;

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
@TableName("afv_vocal_acting_score")
public class VocalActingScoreEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String evidenceGrade;
    private String missingMandatoryChecksJson;

    private Long projectId;
    private Long episodeId;
    private Long shotId;
    private Integer lineIndex;
    private Long speakerCharacterId;
    private String dialogueText;
    private String emotionTag;
    private BigDecimal arousalLevel;
    private BigDecimal paceMultiplier;
    private String beatPausesJson;
    private String emphasisTokensJson;
    private String nonVerbalCue;
    private String turnTakingMode;
    private Integer transitionOffsetMs;
    private String sourceAudioMediaId;
    private String processedAudioMediaId;
    private BigDecimal measuredRmsDb;
    private BigDecimal measuredDynamicRangeDb;
    private Integer prosodyGatePassed;
    private String mismatchDiagnosis;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

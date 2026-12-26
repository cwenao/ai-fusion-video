package com.stonewu.fusion.entity.supervision.phase3a;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("afv_performance_dialogue_track")
public class PerformanceDialogueTrackEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String evidenceGrade;
    private String missingMandatoryChecksJson;

    private Long projectId;
    private Long shotId;
    private Long characterAssetId;
    private String deliveryMode;
    private String dialogueText;
    private String emotionStyle;
    private String prosodyMarkersJson;
    private Integer speechStartMs;
    private Integer speechEndMs;
    private String envelopeBinsJson;
    private String dialogueAudioMediaId;
    private String lipsyncVideoMediaId;
    private Integer lipsyncAlignmentScore;
    private String mouthGuardPromptClause;
    private Integer gatePassed;
    private String lastIssuesJson;
    private Integer version;
    private Long updatedBy;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}

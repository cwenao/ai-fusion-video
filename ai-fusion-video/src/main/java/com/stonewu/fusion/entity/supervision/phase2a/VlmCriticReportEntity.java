package com.stonewu.fusion.entity.supervision.phase2a;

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
@TableName("afv_vlm_critic_report")
public class VlmCriticReportEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String evidenceGrade;
    private String missingMandatoryChecksJson;
    private String strataJson;
    private String evalVersion;
    private String assetFamilyKey;

    private Long projectId;
    private String targetKind;
    private Long targetId;
    private String mediaResourceId;
    private String contactSheetMediaId;
    private String tailFrameMediaId;
    private String providerMode;
    private Integer attemptNo;
    private Integer consecutiveFailures;
    private Integer maxSelfHealAttempts;
    private Integer overallScore;
    private Integer characterConsistencyScore;
    private Integer sceneLightingScore;
    private Integer framingCameraScore;
    private Integer actionCompletionScore;
    private Integer motionAnatomyScore;
    private String verdict;
    private String defectFramesJson;
    private String violatedDimensionsJson;
    private String slotRepairSuggestionsJson;
    private String signalMetricsJson;
    private Long decisionId;
    private String summary;
    private Long actorId;
    private LocalDateTime createTime;
}

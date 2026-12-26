package com.stonewu.fusion.entity.supervision;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@TableName("afv_media_precheck")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MediaPrecheckEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String evidenceGrade;
    private String missingMandatoryChecksJson;

    private Long projectId;
    private String targetKind;
    private Long targetId;
    private String mediaResourceId;
    private String mediaUrl;
    private Integer passed;
    private String status;
    private Long durationMs;
    private Integer width;
    private Integer height;
    private BigDecimal fps;
    private Integer hasVideo;
    private Integer hasAudio;
    private String blackSegmentsJson;
    private String silenceSegmentsJson;
    private String keyframesJson;
    private String subtitleAlignmentJson;
    private String defectCodesJson;
    private String summaryJson;
    private LocalDateTime createTime;
}

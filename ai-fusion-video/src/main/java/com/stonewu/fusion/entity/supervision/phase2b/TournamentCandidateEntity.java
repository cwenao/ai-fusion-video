package com.stonewu.fusion.entity.supervision.phase2b;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@TableName("afv_tournament_candidate")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TournamentCandidateEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long sessionId;
    private Long projectId;
    private String branchLabel;
    private String strategyTagsJson;
    private String compositionFraming;
    private String cameraMotion;
    private String durationBeatPlanJson;
    private String promptText;
    private String seedValue;
    private String paramsJson;
    private String mediaResourceId;
    private String mediaUrl;
    private Integer computeUnitsCost;
    private BigDecimal qualityScore;
    private String status;
    private Long createdBy;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}

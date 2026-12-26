package com.stonewu.fusion.entity.supervision;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonRawValue;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("afv_self_heal_candidate")
public class SelfHealCandidate {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long episodeId;
    private Long shotId;
    private Integer shotVersion;
    private Long runId;
    private Long runEpoch;
    private String requestId;
    private String requestDigest;
    private String faultCode;
    private Long timecodeStartMs;
    private Long timecodeEndMs;
    private String regionJson;
    private String dependenciesJson;
    private String allowedJson;
    private String evidenceGrade;
    private Integer attempt;
    private String status;
    private String mediaId;
    private Long decisionId;
    @JsonProperty("beforeAfterComparison")
    @JsonRawValue
    private String comparisonJson;
    private LocalDateTime createdAt;
}

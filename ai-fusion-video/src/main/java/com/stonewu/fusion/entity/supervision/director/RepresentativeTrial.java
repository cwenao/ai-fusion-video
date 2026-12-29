package com.stonewu.fusion.entity.supervision.director;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("afv_representative_trial")
public class RepresentativeTrial {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String requestId;
    private String requestDigest;
    private Long runId;
    private Long runEpoch;
    private Long sessionId;
    private Long shotId;
    private Integer targetVersion;
    private String dependencyDigest;
    private Long decisionId;
    private String scopeDigest;
    private String sourceKind;
    private Long sourceId;
    private String status;
    private String trialMode;
    private Long approvedBy;
    private LocalDateTime createdAt;
}

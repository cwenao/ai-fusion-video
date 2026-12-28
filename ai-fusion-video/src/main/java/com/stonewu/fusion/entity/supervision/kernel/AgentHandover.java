package com.stonewu.fusion.entity.supervision.kernel;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("afv_agent_handover")
public class AgentHandover {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String handoverCode;
    private Long projectId;
    private String fromPrincipalKey;
    private String fromRole;
    private String toPrincipalKey;
    private String toRole;
    private String taskRef;
    private Long dagNodeId;
    private Long leaseEpoch;
    private Long productionRunId;
    private Long runEpoch;
    private Long evidenceVersion;
    private String summary;
    private String summaryDigest;
    private Long remainingBudgetUnits;
    private LocalDateTime expiresAt;
    private String status;
    private String acceptedByPrincipalKey;
    private LocalDateTime acceptedAt;
    private String receiptDigest;
}

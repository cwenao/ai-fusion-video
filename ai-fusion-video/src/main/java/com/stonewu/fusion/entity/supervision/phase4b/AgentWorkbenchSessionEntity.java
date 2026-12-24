package com.stonewu.fusion.entity.supervision.phase4b;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@TableName("afv_agent_workbench_session")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AgentWorkbenchSessionEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String principalKey;
    private String leaseIdsJson;
    private Long projectId;
    private Long runId;
    private String stageCode;
    private String scopeTargetKey;
    private String holderId;
    private String leaseTokensJson;
    private String curatedToolNamesJson;
    private String gateChecklistJson;
    private Integer tokenBudget;
    private String compressedContextJson;
    private String sessionStatus;
    private LocalDateTime checkedOutAt;
    private LocalDateTime committedAt;
    private LocalDateTime updatedAt;
}

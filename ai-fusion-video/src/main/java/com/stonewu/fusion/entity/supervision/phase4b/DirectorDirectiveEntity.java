package com.stonewu.fusion.entity.supervision.phase4b;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@TableName("afv_director_directive")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DirectorDirectiveEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String directiveCode;
    private String rawDirectiveText;
    private String scopeSelectorJson;
    private String patchActionsJson;
    private String matchedTargetsJson;
    private Integer lockedTargetBreakCount;
    private Integer estimatedCreditsCost;
    private Integer estimatedDurationDeltaMs;
    private String status;
    private String batchOverrideToken;
    private Long executedBy;
    private LocalDateTime executedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

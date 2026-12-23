package com.stonewu.fusion.entity.supervision.phase4b;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@TableName("afv_dead_end_memory")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DeadEndMemoryEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String scopeTargetKey;
    private String stageCode;
    private String signatureHash;
    private String failedMutationSummary;
    private String rejectionCode;
    private String avoidanceDirective;
    private Integer hitCount;
    private Integer active;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

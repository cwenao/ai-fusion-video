package com.stonewu.fusion.entity.supervision.phase2b;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@TableName("afv_budget_pool_allocation")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class BudgetPoolAllocationEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Integer explorationQuota;
    private Integer explorationConsumed;
    private Integer productionQuota;
    private Integer productionConsumed;
    private Integer hardStopEnabled;
    private Integer version;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}

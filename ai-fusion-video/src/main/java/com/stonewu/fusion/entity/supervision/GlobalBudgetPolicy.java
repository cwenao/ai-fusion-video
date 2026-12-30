package com.stonewu.fusion.entity.supervision;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("afv_global_budget_policy")
public class GlobalBudgetPolicy {
    @TableId(type = IdType.INPUT)
    private Long id;
    private Long maxUnits;
    private Long committedUnits;
    private Long updatedBy;
    private LocalDateTime updatedAt;
}

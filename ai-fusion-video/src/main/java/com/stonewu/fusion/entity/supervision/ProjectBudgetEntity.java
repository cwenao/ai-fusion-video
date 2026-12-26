package com.stonewu.fusion.entity.supervision;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@TableName("afv_project_budget")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ProjectBudgetEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Integer maxComputeUnits;
    private Integer warningThresholdPct;
    private Integer consumedUnits;
    private Integer imageUnitCost;
    private Integer videoUnitCost;
    private Integer imageRuns;
    private Integer videoRuns;
    private Integer hardStopEnabled;
    private Integer version;
    private LocalDateTime updateTime;
    private Integer audioQuoteUpperBound;
}

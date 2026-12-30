package com.stonewu.fusion.entity.supervision.phase3b;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@TableName("afv_season_batch_run")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SeasonBatchRunEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String batchCode;
    private String title;
    private String episodeNumbersJson;
    private Integer maxParallelEpisodes;
    private Integer budgetCapUnits;
    private Integer consumedUnits;
    private String autonomyProfileMode;
    private String status;
    private Integer activeCircuitBreaks;
    private Integer version;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
    private Long productionRunId;
    private String planHash;
    private String intentHash;
    private String intentJson;
    private Long deadlineEpoch;
}

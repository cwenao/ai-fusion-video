package com.stonewu.fusion.entity.supervision.phase3b;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@TableName("afv_season_dry_run_report")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SeasonDryRunReportEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String episodeNumbersJson;
    private Integer totalEpisodes;
    private Integer totalShots;
    private Integer sTierShots;
    private Integer aTierShots;
    private Integer bTierShots;
    private Integer estimatedUnitsMin;
    private Integer estimatedUnitsExpected;
    private Integer estimatedUnitsMax;
    private Integer availableBudgetUnits;
    private Integer budgetSufficient;
    private String humanStopPointsJson;
    private String readinessWarningsJson;
    private LocalDateTime createdAt;
}

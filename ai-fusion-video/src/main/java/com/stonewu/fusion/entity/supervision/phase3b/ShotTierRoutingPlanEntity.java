package com.stonewu.fusion.entity.supervision.phase3b;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@TableName("afv_shot_tier_routing_plan")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ShotTierRoutingPlanEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Integer targetFrames;
    private Integer targetFps;
    private Integer purchasedSeconds;

    private Long episodeId;
    private Long shotId;
    private String shotTier;
    private String shotArchetype;
    private String selectedModelCode;
    private String selectedGenerationMode;
    private String dialectFamily;
    private Integer tournamentBranchCount;
    private String budgetPoolTarget;
    private BigDecimal estimatedComputeUnits;
    private String compiledDialectPrompt;
    private String referenceBindingsJson;
    private String fallbackChainJson;
    private Integer attemptIndex;
    private String lastFailureCode;
    private String renderedMediaId;
    private String status;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
    private Long planVersion;
    private String purpose;
    private Integer targetVersion;
    private String frozenQuoteJson;
    private String routingDigest;
}

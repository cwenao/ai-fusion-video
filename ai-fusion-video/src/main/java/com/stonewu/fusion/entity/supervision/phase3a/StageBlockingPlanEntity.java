package com.stonewu.fusion.entity.supervision.phase3a;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("afv_stage_blocking_plan")
public class StageBlockingPlanEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long sceneId;
    private Long shotId;
    private BigDecimal stageWidthM;
    private BigDecimal stageDepthM;
    @TableField("primary_axis_a_asset_id")
    private Long primaryAxisAAssetId;
    @TableField("primary_axis_b_asset_id")
    private Long primaryAxisBAssetId;
    private Integer intentionalAxisCross;
    private String actorsJson;
    private String cameraJson;
    private String derivedProjectionJson;
    private Integer geometricPassed;
    private String lastIssuesJson;
    private Integer version;
    private Long updatedBy;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}

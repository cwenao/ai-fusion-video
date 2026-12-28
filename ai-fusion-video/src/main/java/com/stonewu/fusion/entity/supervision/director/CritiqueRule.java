package com.stonewu.fusion.entity.supervision.director;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("afv_critique_rule")
public class CritiqueRule {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String sourceKind;
    private Long sourceId;
    private String constraintText;
    private String positiveExamplesJson;
    private String negativeExamplesJson;
    private String characterIdsJson;
    private String sceneIdsJson;
    private Integer effectiveFromEpisode;
    private Integer effectiveToEpisode;
    private String priorityTier;
    private Integer priorityWeight;
    private String conflictGroupKey;
    private Long inheritedFromRuleId;
    private String status;
    private Integer version;
    private LocalDateTime createdAt;
}

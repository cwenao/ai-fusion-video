package com.stonewu.fusion.entity.supervision.director;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("afv_critique_rule_observation")
public class CritiqueRuleObservation {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long ruleId;
    private Long episodeId;
    private Long characterId;
    private Long shotId;
    private String targetKind;
    private String compileDigest;
    private String verdict;
    private String violationDetail;
    private LocalDateTime createdAt;
}

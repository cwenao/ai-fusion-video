package com.stonewu.fusion.entity.supervision.phase2a;

import com.baomidou.mybatisplus.annotation.IdType;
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
@TableName("afv_prompt_shot_spec")
public class PromptShotSpecEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long episodeId;
    private Long sceneId;
    private Long shotId;
    private String modelProfile;
    private BigDecimal targetDurationSec;
    private String subjectVariantAnchors;
    private String sceneLightingAnchor;
    private String framingAndAxis;
    private String cameraMovement;
    private String initialFrameState;
    private String atomicActionArc;
    private String endFrameHandoffState;
    private String styleAndNegativeGuards;
    private String referenceMediaIdsJson;
    private String compiledPrompt;
    private Integer compiledVersion;
    private String slotSnapshotHash;
    private Integer completenessScore;
    private Integer gatePassed;
    private String gateIssuesJson;
    private Integer version;
    private Long updatedBy;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
    private Integer targetVersion;
}

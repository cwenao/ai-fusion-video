package com.stonewu.fusion.entity.supervision.phase5a;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("afv_episode_script_ir")
public class EpisodeScriptIrEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long episodeId;
    private Integer scriptVersion;
    private Double targetDurationSec;
    private Integer newCharacterBudgetMax;
    private Integer newSceneBudgetMax;
    private Integer newPropBudgetMax;
    private Integer actualNewCharacterCount;
    private Integer actualNewSceneCount;
    private Integer actualNewPropCount;
    private Integer totalDialogueChars;
    private Double estimatedSpeechSec;
    @TableField("opening_3s_has_visual_or_conflict")
    private Boolean opening3sHasVisualOrConflict;
    private Integer maxConsecutiveStaticDialogueBlocks;
    private Integer unshootableProseBlockCount;
    private String retentionRiskWarningsJson;
    private String gateStatus;
    private Integer derivedBeatCount;
    private Long lockedBy;
    private LocalDateTime lockedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

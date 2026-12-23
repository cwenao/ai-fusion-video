package com.stonewu.fusion.entity.supervision.phase5a;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("afv_episode_script_block")
public class EpisodeScriptBlockEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long scriptIrId;
    private Long episodeId;
    private String sceneCode;
    private Integer blockOrder;
    private String blockType;
    private Long speakerCharacterId;
    private Long referencedSceneRigId;
    private String newAssetDeclarationsJson;
    private String visualActionText;
    private String dialogueText;
    private Integer estimatedDurationMs;
    private String cliffhangerRefCode;
    private Integer cliffhangerPayoffEpisodeNo;
    private String shootabilityViolationCode;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

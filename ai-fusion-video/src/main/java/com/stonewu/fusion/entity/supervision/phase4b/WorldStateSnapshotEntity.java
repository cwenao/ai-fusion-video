package com.stonewu.fusion.entity.supervision.phase4b;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@TableName("afv_world_state_snapshot")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WorldStateSnapshotEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Integer episodeNo;
    private String boundaryType;
    private String entityKey;
    private String locationSceneCode;
    private Long activeVariantId;
    private String injuryStateTag;
    private String propInventoryJson;
    private String relationshipTensionJson;
    private String timelineMarker;
    private String stateHash;
    private Integer locked;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

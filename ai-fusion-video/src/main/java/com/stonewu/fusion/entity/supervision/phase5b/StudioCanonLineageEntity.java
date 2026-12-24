package com.stonewu.fusion.entity.supervision.phase5b;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@TableName("afv_studio_canon_lineage")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class StudioCanonLineageEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Integer ownerType;
    private Long ownerUserId;
    private String lineageKind;
    private Long sourceProjectId;
    private Long sourceEpisodeId;
    private Long vaultItemId;
    private Long targetProjectId;
    private Long targetEntryEpisodeId;
    private String inheritedManifestJson;
    private Long executedBy;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

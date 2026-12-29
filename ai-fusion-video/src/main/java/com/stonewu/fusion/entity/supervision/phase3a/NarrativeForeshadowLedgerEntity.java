package com.stonewu.fusion.entity.supervision.phase3a;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("afv_narrative_foreshadow_ledger")
public class NarrativeForeshadowLedgerEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long inheritedFromThreadId;
    private String threadCode;
    private String title;
    private String description;
    private Integer plantedEpisode;
    private Long plantedBeatId;
    private Integer expectedPayoffEpisode;
    private Integer actualPayoffEpisode;
    private Long actualPayoffBeatId;
    private Long clueAssetId;
    private String status;
    private Integer version;
    private Long updatedBy;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}

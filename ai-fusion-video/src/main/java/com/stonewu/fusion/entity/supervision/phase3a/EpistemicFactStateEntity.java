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
@TableName("afv_epistemic_fact_state")
public class EpistemicFactStateEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String factCode;
    private String factStatement;
    private String leakKeywordsJson;
    private Long characterAssetId;
    private Integer knownFromEpisode;
    private Integer knownFromBeatOrder;
    private String knowledgeMode;
    private String notes;
    private Integer version;
    private Long updatedBy;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}

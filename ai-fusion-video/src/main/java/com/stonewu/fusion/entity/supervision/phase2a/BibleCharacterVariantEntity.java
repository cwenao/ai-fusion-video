package com.stonewu.fusion.entity.supervision.phase2a;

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
@TableName("afv_bible_character_variant")
public class BibleCharacterVariantEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long characterAssetId;
    private String variantCode;
    private String variantName;
    private Integer fromEpisode;
    private Integer fromScene;
    private Integer toEpisode;
    private Integer toScene;
    private String appearanceTraits;
    private String costumeDamageTraits;
    private String referenceMediaIdsJson;
    private String propAssetIdsJson;
    private String notes;
    private Integer version;
    private Integer active;
    private Long createdBy;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}

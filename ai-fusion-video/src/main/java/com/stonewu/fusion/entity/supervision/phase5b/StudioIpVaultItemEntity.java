package com.stonewu.fusion.entity.supervision.phase5b;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@TableName("afv_studio_ip_vault_item")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class StudioIpVaultItemEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Integer ownerType;
    private Long ownerUserId;
    private Long sourceProjectId;
    private String vaultCode;
    private String assetCategory;
    private String title;
    private String genreTagsJson;
    private String canonicalPayloadJson;
    private BigDecimal provenRetentionScore;
    private Integer forkCount;
    private String status;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

package com.stonewu.fusion.entity.supervision.phase4b;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@TableName("afv_release_package_bundle")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ReleasePackageBundleEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long episodeId;
    private String platformProfile;
    private String masterVideoMediaId;
    private Integer aspectRatioMatched;
    private Integer safeZonePassed;
    private BigDecimal subtitleOcclusionRisk;
    private BigDecimal subjectRoiOcclusionRisk;
    private String safeZonePreviewMediaId;
    private String coverCandidatesJson;
    private String hookTeaserMediaId;
    private String complianceManifestJson;
    private String bundleStatus;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

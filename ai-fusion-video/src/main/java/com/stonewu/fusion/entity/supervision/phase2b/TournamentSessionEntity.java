package com.stonewu.fusion.entity.supervision.phase2b;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@TableName("afv_tournament_session")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TournamentSessionEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String targetKind;
    private Long targetId;
    private String anchorType;
    private String title;
    private String brief;
    private Integer maxCandidates;
    private String status;
    private Long winnerCandidateId;
    private String absorbedTraitsJson;
    private String mergedConstraintSummary;
    private Long aestheticMemoryId;
    private Long createdBy;
    private Long resolvedBy;
    private LocalDateTime resolvedAt;
    private Integer version;
    private LocalDateTime createTime;
    private LocalDateTime updateTime;
}

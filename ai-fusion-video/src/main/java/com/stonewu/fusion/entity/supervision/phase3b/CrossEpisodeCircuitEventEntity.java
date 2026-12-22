package com.stonewu.fusion.entity.supervision.phase3b;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@TableName("afv_cross_episode_circuit_event")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CrossEpisodeCircuitEventEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long batchId;
    private Integer sourceEpisodeNumber;
    private String dirtyTargetKind;
    private Long dirtyTargetId;
    private String affectedEpisodeNumbersJson;
    private String frozenNodeIdsJson;
    private Integer preventedWasteUnits;
    private String status;
    private String reason;
    private LocalDateTime trippedAt;
    private LocalDateTime recoveredAt;
}

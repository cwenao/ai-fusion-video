package com.stonewu.fusion.entity.supervision;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Data;

@Data
@TableName("afv_orphan_artifact")
public class OrphanArtifact {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long deliverySnapshotId;
    private Long runId;
    private Long runEpoch;
    private String submissionKey;
    private Long reservationId;
    private String mediaJson;
    private LocalDateTime createdAt;
}

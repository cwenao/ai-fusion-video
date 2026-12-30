package com.stonewu.fusion.entity.supervision;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@TableName("afv_compute_ledger")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ComputeLedgerEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long bucketId;
    private String runId;
    private String requestId;
    private String operationType;
    private Integer targetCount;
    private Integer unitsDelta;
    private String note;
    private Long actorId;
    private LocalDateTime createTime;
    private Integer unallocatedUnits;
}

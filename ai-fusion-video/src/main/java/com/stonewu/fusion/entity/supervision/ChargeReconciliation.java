package com.stonewu.fusion.entity.supervision;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Data;

@Data
@TableName("afv_charge_reconciliation")
public class ChargeReconciliation {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long reservationId;
    private Long actorId;
    private String auditJson;
    private LocalDateTime createdAt;
}

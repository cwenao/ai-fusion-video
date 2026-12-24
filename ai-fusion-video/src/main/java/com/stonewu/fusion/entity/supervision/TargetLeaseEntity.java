package com.stonewu.fusion.entity.supervision;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@TableName("afv_target_lease")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TargetLeaseEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String principalKey;
    private Long projectId;
    private String targetKind;
    private Long targetId;
    private String leaseToken;
    private String holderId;
    private String dispatchId;
    private String purpose;
    private LocalDateTime acquiredAt;
    private LocalDateTime expiresAt;
    private LocalDateTime releasedAt;
    private Integer activeFlag;
}

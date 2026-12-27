package com.stonewu.fusion.entity.supervision;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@TableName("afv_override_authorization")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class OverrideAuthorizationEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String authToken;
    private Long projectId;
    private Long decisionId;
    private String targetKind;
    private Long targetId;
    private Long approverPrincipal;
    private String allowedAction;
    private Integer targetVersion;
    private Integer lockVersion;
    private String grantMode;
    private Long grantedBy;
    private String reason;
    private Integer remainingUses;
    private LocalDateTime expiresAt;
    private LocalDateTime consumedAt;
    private LocalDateTime createTime;
}

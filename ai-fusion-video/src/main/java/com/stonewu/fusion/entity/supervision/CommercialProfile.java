package com.stonewu.fusion.entity.supervision;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

@Data
@TableName("afv_commercial_profile")
public class CommercialProfile {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String productionProfile;
    private String packCode;
    private String domainCode;
    private Boolean platformPack;
    private Boolean badgeEnabled;
}

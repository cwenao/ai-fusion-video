package com.stonewu.fusion.entity.supervision.director;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

@Data
@TableName("afv_reshoot_freeze")
public class ReshootFreeze {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String sourceKind;
    private Long sourceId;
    private String shotIdsJson;
}

package com.stonewu.fusion.entity.supervision;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.IdType;
import lombok.Data;

@Data
@TableName("afv_model_default_policy")
public class ModelDefaultPolicy {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String layer;
    private String subjectKey;
    private String modality;
    private Long modelId;
    private Long apiConfigId;
}

package com.stonewu.fusion.entity.supervision;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("afv_shot_execution_compile")
public class ShotExecutionCompile {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long shotId;
    private String purpose;
    private String compiledDigest;
    private String refPackDigest;
    private String voiceBindingDigest;
    private String tabooConstraintDigest;
    private String effectiveConstraintsJson;
    private LocalDateTime createdAt;
}

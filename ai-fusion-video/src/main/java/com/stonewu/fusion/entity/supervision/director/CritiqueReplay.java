package com.stonewu.fusion.entity.supervision.director;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("afv_critique_replay")
public class CritiqueReplay {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long ruleId;
    private String impactsJson;
    private String replayDigest;
    private LocalDateTime createdAt;
}

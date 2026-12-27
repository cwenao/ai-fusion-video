package com.stonewu.fusion.entity.supervision.director;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("afv_director_audit")
public class DirectorAudit {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long subjectId;
    private String operation;
    private Long actorId;
    private Integer version;
    private LocalDateTime createdAt;
}

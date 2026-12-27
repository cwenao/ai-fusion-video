package com.stonewu.fusion.entity.supervision.director;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("afv_orca_channel")
public class OrcaChannel {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String targetUrl;
    private String secretKey;
    private Boolean enabled;
    private LocalDateTime updatedAt;
}

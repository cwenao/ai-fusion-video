package com.stonewu.fusion.entity.supervision;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("afv_physical_taboo")
public class PhysicalTaboo {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long shotId;
    private String code;
    private String label;
    private LocalDateTime createdAt;
}

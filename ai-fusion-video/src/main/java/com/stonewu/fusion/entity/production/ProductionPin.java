package com.stonewu.fusion.entity.production;

import com.baomidou.mybatisplus.annotation.*;
import lombok.*;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@TableName("afv_prod_pin")
public class ProductionPin {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private String entryId;
    private Integer slotNo;
    private String mediaId;
    private Integer mediaVersion;
    private String sha256;
}

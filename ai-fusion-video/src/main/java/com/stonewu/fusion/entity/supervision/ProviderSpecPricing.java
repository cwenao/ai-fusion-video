package com.stonewu.fusion.entity.supervision;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import java.time.LocalDateTime;
import java.math.BigDecimal;

@Data
@TableName("afv_provider_spec_pricing")
public class ProviderSpecPricing {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String providerCode;
    private String modality;
    private String specKey;
    private BigDecimal baseUnitPrice;
    private BigDecimal calibratedUnitPrice;
    private BigDecimal effectiveUnitPrice;
    private Long sampleCount;
    private Long version;
    private LocalDateTime lastReconciledAt;
}

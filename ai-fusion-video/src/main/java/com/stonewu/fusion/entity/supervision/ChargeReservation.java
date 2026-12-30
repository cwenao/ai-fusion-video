package com.stonewu.fusion.entity.supervision;

import java.math.BigDecimal;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Data;

@Data
@TableName("afv_charge_reservation")
public class ChargeReservation {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long projectId;
    private Long bucketId;
    private String providerRequestId;
    private String rawUsageJson;
    private String currency;
    private String rateCardVersion;
    private String rateCardSnapshotJson;
    private String billingEvidenceHash;
    private Integer accruedUnits;

    private Long budgetPoolId;
    private Long runId;
    private Long runEpoch;
    private String submissionKey;
    private String targetKey;
    private String coveredTargetsJson;
    private String modality;
    private String providerCode;
    private String specKey;
    private BigDecimal pricingQuantity;
    private BigDecimal baseUnitPrice;
    private Integer quoteUpperBound;
    private Integer actualUnits;
    private Boolean amountUpperBoundProven;
    private Boolean lateChargeExceeded;
    private String prepaidRun;
    private Integer prepaidUnits;
    private String status;
    private String externalBillingId;
    private String evidence;
    private String terminalState;
    private String auditNote;
    private Long reviewedBy;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}

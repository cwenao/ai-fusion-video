package com.stonewu.fusion.service.supervision.kernel;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.entity.supervision.ChargeReservation;
import com.stonewu.fusion.entity.supervision.ProviderSpecPricing;
import com.stonewu.fusion.mapper.supervision.ProviderSpecPricingMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class AuthoritativePricingService {
    public static final int IMAGE = 10;
    public static final int VIDEO = 50;
    public static final BigDecimal VIDEO_SECOND = BigDecimal.valueOf(6);
    private final ProviderSpecPricingMapper prices;

    public record Quote(String provider, String spec, BigDecimal base, BigDecimal quantity, BigDecimal effective) {
        public Integer upperBound() {
            BigDecimal amount = effective.multiply(quantity).setScale(0, RoundingMode.CEILING);
            return amount.signum() > 0 && amount.compareTo(BigDecimal.valueOf(Integer.MAX_VALUE)) <= 0
                    ? amount.intValueExact() : null;
        }
    }

    public static String provider(long api) {
        return "api-" + api;
    }

    public Quote quote(AiModel model, String modality, String measure, BigDecimal base, BigDecimal quantity) {
        String channel = provider(model.getApiConfigId());
        String spec = model.getCode() + "/" + measure;
        var price = find(channel, modality, spec);
        if (price != null && base.signum() <= 0) {
            base = price.getBaseUnitPrice();
        }
        BigDecimal effective = price == null ? base : price.getEffectiveUnitPrice().max(base);
        return new Quote(channel, spec, base, quantity, effective);
    }

    public ProviderSpecPricing find(String channel, String modality, String spec) {
        return prices.selectOne(Wrappers.<ProviderSpecPricing>lambdaQuery()
                .eq(ProviderSpecPricing::getProviderCode, channel)
                .eq(ProviderSpecPricing::getModality, modality)
                .eq(ProviderSpecPricing::getSpecKey, spec));
    }

    // 仅由持派发锁的首次结算调用。零扣费、历史无规格账单及代表试算均不提供样本。
    void observe(ChargeReservation row) {
        if (row.getProviderCode() == null || row.getActualUnits() == 0) {
            return;
        }
        var price = find(row.getProviderCode(), row.getModality(), row.getSpecKey());
        if (price == null) {
            price = new ProviderSpecPricing();
            price.setProviderCode(row.getProviderCode());
            price.setModality(row.getModality());
            price.setSpecKey(row.getSpecKey());
            price.setBaseUnitPrice(row.getBaseUnitPrice());
            price.setSampleCount(0L);
            price.setVersion(0L);
        }
        var base = price.getBaseUnitPrice();
        var sample = BigDecimal.valueOf(row.getActualUnits()).divide(row.getPricingQuantity(), 6, RoundingMode.HALF_UP)
                .min(base.multiply(BigDecimal.valueOf(4))).max(base.multiply(new BigDecimal("0.25")));
        var mean = price.getCalibratedUnitPrice() == null ? sample
                : price.getCalibratedUnitPrice().multiply(BigDecimal.valueOf(3)).add(sample)
                        .divide(BigDecimal.valueOf(4), 6, RoundingMode.HALF_UP);
        price.setCalibratedUnitPrice(mean);
        price.setEffectiveUnitPrice(base.max(mean).setScale(6, RoundingMode.CEILING));
        price.setSampleCount(price.getSampleCount() + 1);
        price.setLastReconciledAt(LocalDateTime.now());
        price.setVersion(price.getVersion() + 1);
        if (price.getId() == null) {
            prices.insert(price);
        } else {
            prices.updateById(price);
        }
    }
}

package com.stonewu.fusion.integration;

import com.stonewu.fusion.entity.ai.AiModel;
import com.stonewu.fusion.service.supervision.BudgetObservabilityService;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

class Wave8BillingIT extends Wave71aSupport {
    @Autowired ChargeLedgerService charges;
    @Autowired BudgetObservabilityService budgets;

    @Test
    void nativeUsageKeepsPrepaymentUntilWindowBalances() throws Exception {
        String key = UUID.randomUUID().toString();
        String trace = UUID.randomUUID().toString();
        var model = AiModel.builder().apiConfigId(f.project()).code("speech-02-hd").build();
        var from = LocalDateTime.now().minusMinutes(1);
        charges.startAudio(f.project(), key, "dialogue:1", owner.getId(), null, null, model);
        var usage = Map.of("usage_characters", 8, "audio_length", 3200);
        charges.observe(key, trace, usage, BigDecimal.ONE);
        charges.observe(key, trace, usage, BigDecimal.ONE);
        var row = charges.find(key);
        assertThat(row.getStatus()).isEqualTo("ACCRUED_PENDING_RECONCILE").isNotEqualTo("SETTLED");
        assertThat(row.getActualUnits()).isNull();
        assertThat(row.getAccruedUnits()).isEqualTo(20);
        assertThat(row.getRateCardVersion()).startsWith("v1-");
        assertThat(row.getBillingEvidenceHash()).hasSize(64);
        assertThat(row.getProviderRequestId()).isEqualTo(trace);
        assertThatThrownBy(() -> charges.observe(key, trace, Map.of("usage_characters", 9), BigDecimal.ONE))
                .isInstanceOf(SupervisionException.class);
        var url = "/api/projects/" + f.project() + "/supervision/phase2b/charges/reconcile-window";
        var lines = List.of(new Line(trace, new Bill("receipt-" + key, 16, "CHARGED")));
        var auth = admin();
        var to = LocalDateTime.now();
        var invalid = new Statement(row.getProviderCode(), from, to, row.getCurrency(), "独占分账", 17, lines);
        assertThat(rawPost(auth, url, invalid).statusCode()).isEqualTo(400);
        assertThat(charges.find(key).getActualUnits()).isNull();
        var bill = new Statement(row.getProviderCode(), from, to, row.getCurrency(), "独占分账", 16, lines);
        for (int i = 0; i < 2; i++) {
            assertThat(restPost(auth, url, bill).at("/data/delta").asLong()).isEqualTo(-4);
            assertThat(budgets.snapshot(f.project()).consumedUnits()).isEqualTo(16);
            assertThat(charges.find(key).getStatus()).isEqualTo("SETTLED");
        }
    }

    @Test
    void defaultSupportsEpisodeButBothLimitsStillBlock() {
        long project = f.project();
        assertThat(budgets.getBudgetStatus(project).maxComputeUnits()).isEqualTo(20000);
        assertThat(budgets.getBudgetStatus(project).audioQuoteUpperBound()).isEqualTo(20);
        for (int i = 0; i < 25; i++) {
            charges.reserve(new Intent(project, null, null, "episode-" + project + "-" + i,
                    "shot:" + i, "VIDEO", 50, owner.getId()), null);
        }
        assertThat(budgets.getBudgetStatus(project).consumedUnits()).isEqualTo(1250);
        assertThatThrownBy(() -> charges.reserve(new Intent(project, null, null, "excess-" + project,
                "shot:26", "VIDEO", 18751, owner.getId()), null)).isInstanceOf(SupervisionException.class)
                .extracting("errorCode").isEqualTo("BUDGET_EXCEEDED");
        assertThatThrownBy(() -> charges.reserve(new Intent(project, null, null, "audio-" + project,
                "dialogue:1", "AUDIO", 21, owner.getId()), null)).isInstanceOf(SupervisionException.class)
                .extracting("errorCode").isEqualTo("AUDIO_QUOTE_EXCEEDED");
    }
}

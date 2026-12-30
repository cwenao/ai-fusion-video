package com.stonewu.fusion.integration;

import com.stonewu.fusion.entity.storyboard.*;
import com.stonewu.fusion.entity.supervision.*;
import com.stonewu.fusion.mapper.supervision.*;
import com.stonewu.fusion.service.supervision.*;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService.*;
import com.stonewu.fusion.service.supervision.kernel.EpisodeBudgets;
import com.stonewu.fusion.service.supervision.phase2b.ProductionRunRuntimeService;
import com.stonewu.fusion.service.supervision.phase2b.ProductionRunRuntimeService.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.*;

class Wave8BucketIT extends Wave71aSupport {
    @Autowired EpisodeBudgets wallets;
    @Autowired ChargeLedgerService charges;
    @Autowired BudgetObservabilityService budget;
    @Autowired GlobalBudgetPolicyMapper limits;

    @Test
    void globalLimitIncludesIdleAllocationsWhileEpisodeDebitsConsumeOnlyTheirOwnShare() throws Exception {
        long initial = limits.committed();
        assertThat(rawRequest(admin(), "PUT", "/api/supervision/fleet/budget",
                Map.of("maxUnits", initial + 100)).statusCode()).isEqualTo(200);
        try {
            wallets.allocate(f.project(), Map.of(1, 70, 2, 30));
            assertThatThrownBy(() -> wallets.allocate(f.project(), Map.of(2, 31)))
                    .isInstanceOf(SupervisionException.class).extracting("errorCode").isEqualTo("GLOBAL_BUDGET_EXCEEDED");
            charges.reserve(intent(70), null);
            assertThat(wallets.spent(f.project())).isEqualTo(70);
            assertThat(limits.committed()).isEqualTo(initial + 100);
            wallets.allocate(f.project(), Map.of(2, 0));
            assertThat(limits.committed()).isEqualTo(initial + 70);
        } finally {
            limits.deleteById(1L);
        }
    }

    @Test
    void reservationsFreezeAndReturnToTheirOriginalWallet() {
        long project = f.project();
        wallets.allocate(project, Map.of(1, 10, 2, 100));
        wallets.allocate(project, Map.of(1, 10, 2, 100));
        assertThat(wallets.allocated(project)).isEqualTo(110);
        assertThatThrownBy(() -> wallets.allocate(project, Map.of(3, 19900)))
                .isInstanceOf(SupervisionException.class).extracting("errorCode").isEqualTo("BUDGET_EXCEEDED");
        var first = intent(10);
        charges.reserve(first, null);
        charges.releaseUnsent(first.submissionKey());
        charges.releaseUnsent(first.submissionKey());
        assertThat(wallets.spent(project)).isZero();
        wallets.allocate(project, Map.of(1, 20, 2, 90));
        var pending = intent(20);
        charges.reserveAndBegin(pending, null);
        charges.freezeUnknown(pending.submissionKey());
        assertThat(charges.find(pending.submissionKey()).getStatus()).isEqualTo(ChargeLedgerService.UNKNOWN);
        assertThatThrownBy(() -> wallets.allocate(project, Map.of(1, 19)))
                .isInstanceOf(SupervisionException.class).extracting("errorCode").isEqualTo("BUDGET_EXCEEDED");
        assertThatThrownBy(() -> charges.reserve(pending, null))
                .isInstanceOf(SupervisionException.class).extracting("errorCode").isEqualTo(ChargeLedgerService.UNKNOWN);
        assertThatThrownBy(() -> charges.reserve(intent(1), null))
                .isInstanceOf(SupervisionException.class).extracting("errorCode").isEqualTo("BUDGET_EXCEEDED");
        assertThat(budget.snapshot(project).consumedUnits()).isEqualTo(20);
        assertThat(wallets.allocated(project)).isEqualTo(110);
    }

    private Intent intent(int amount) {
        var key = UUID.randomUUID().toString();
        return new Intent(f.project(), run, 1L, key, "shot:" + key, "VIDEO", amount, owner.getId());
    }
}

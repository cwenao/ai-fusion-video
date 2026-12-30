package com.stonewu.fusion.integration;

import java.time.LocalDateTime;
import com.stonewu.fusion.service.supervision.kernel.ProviderCallbacks;
import com.stonewu.fusion.service.supervision.kernel.AuthoritativePricingService.Quote;
import java.math.BigDecimal;
import org.springframework.transaction.support.TransactionTemplate;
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

    @Autowired ProviderCallbacks callbacks;
    @Autowired TransactionTemplate tx;

    @Test
    void exhaustedEpisodeBlocksRepairDespiteUnusedProjectBudget() {
        var shot = emptyShot(f);
        wallets.allocate(f.project(), Map.of(1, 10, 2, 50));
        var order = intent(10);
        charges.reserve(order, null);
        blocked(() -> tx.executeWithoutResult(status -> charges.requireRepairBudget(f.project(), shot.getId())));
        charges.releaseUnsent(order.submissionKey());
        tx.executeWithoutResult(status -> charges.requireRepairBudget(f.project(), shot.getId()));
    }

    // 账单晚到时，即使项目、全局和分集同时越界也必须核销；补足差额不能重复占用全局额度。
    @Test
    void callbackPostsOverdraftOnceAndStopsNewAndQueuedOrders() throws Exception {
        long project = f.project();
        budget.updateBudgetConfig(project, 100, null, null, null, true);
        long prior = limits.committed();
        assertThat(rawRequest(admin(), "PUT", "/api/supervision/fleet/budget",
                Map.of("maxUnits", prior + 100)).statusCode()).isEqualTo(200);
        try {
            wallets.allocate(project, Map.of(1, 60, 2, 40));
            var queued = intent(5);
            charges.reserve(queued, null);
            var key = UUID.randomUUID().toString();
            var quote = new Quote("api-73", "sandbox/second", BigDecimal.TEN, BigDecimal.ONE, BigDecimal.TEN);
            charges.reserveAndBegin(new Intent(project, run, 1L, key, "shot:1", "VIDEO", 10, owner.getId(), quote), null);
            charges.accepted(key);
            var receipt = new ProviderCallbacks.Notice(key, key, new Bill("invoice-" + key, 110, "CHARGED"));
            assertThat(callbacks.accept("api-73", receipt)).isTrue();
            assertThat(callbacks.accept("api-73", receipt)).isFalse();
            assertThat(charges.find(key).getLateChargeExceeded()).isTrue();
            assertThat(charges.find(key).getActualUnits()).isEqualTo(110);
            assertThat(charges.find(key).getStatus()).isEqualTo("SETTLED");
            assertThat(wallets.spent(project)).isEqualTo(115);
            assertThat(limits.selectById(1L).getCommittedUnits()).isEqualTo(prior + 155);
            blocked(() -> charges.begin(queued.submissionKey()));
            blocked(() -> charges.reserve(intent(1), null));
            charges.releaseUnsent(queued.submissionKey());
            assertThat(limits.selectById(1L).getCommittedUnits()).isEqualTo(prior + 150);
            assertThat(limits.committed()).isEqualTo(prior + 150);
            budget.updateBudgetConfig(project, 200, null, null, null, true);
            wallets.allocate(project, Map.of(1, 110));
            assertThat(limits.selectById(1L).getCommittedUnits()).isEqualTo(prior + 150);
        } finally {
            limits.deleteById(1L);
        }
    }

    @Test
    void unknownProjectChargeCanBeReconciledAboveRemainingUnallocatedLimit() throws Exception {
        long project = f.project();
        budget.updateBudgetConfig(project, 100, null, null, null, true);
        wallets.allocate(project, Map.of(1, 80));
        String key = UUID.randomUUID().toString();
        charges.reserveAndBegin(new Intent(project, null, null, key, "asset:1", "IMAGE", 20, owner.getId()), null);
        charges.freezeUnknown(key);
        var receipt = new Reconciliation(new Bill("bill-" + key, 30, "CHARGED"), "原始回执", "确认实际金额");
        var path = "/api/projects/" + project + "/supervision/phase2b/charges/" + key + "/reconcile";
        String auth = admin();
        restPost(auth, path, receipt);
        restPost(auth, path, receipt);
        assertThat(charges.find(key).getLateChargeExceeded()).isTrue();
        assertThat(charges.find(key).getStatus()).isEqualTo("SETTLED");
        assertThat(budget.snapshot(project).consumedUnits()).isEqualTo(30);
        blocked(() -> charges.reserve(intent(1), null));
        wallets.allocate(project, Map.of(1, 70));
        assertThat(charges.reserve(intent(1), null).getStatus()).isEqualTo("RESERVED");
    }

    private void blocked(Runnable attempt) {
        assertThatThrownBy(attempt::run).isInstanceOfSatisfying(SupervisionException.class, error -> {
            assertThat(error.getCode()).isEqualTo(409);
            assertThat(error.getErrorCode()).isEqualTo("BUDGET_EXCEEDED");
        });
    }

    @Test
    void windowPostsActualEvenWhenOnlyGlobalLimitIsExceeded() throws Exception {
        long project = f.project();
        long initial = limits.committed();
        String auth = admin();
        assertThat(rawRequest(auth, "PUT", "/api/supervision/fleet/budget",
                Map.of("maxUnits", initial + 10)).statusCode()).isEqualTo(200);
        try {
            var key = UUID.randomUUID().toString();
            var quote = new Quote("api-window", "sandbox/second", BigDecimal.TEN, BigDecimal.ONE, BigDecimal.TEN);
            charges.reserveAndBegin(new Intent(project, null, null, key, "asset:1", "VIDEO", 10,
                    owner.getId(), quote), null);
            charges.observe(key, key, Map.of("seconds", 1), BigDecimal.ONE);
            var order = charges.find(key);
            var statement = new Statement(quote.provider(), order.getCreatedAt().minusSeconds(1), LocalDateTime.now(),
                    order.getCurrency(), "独占分账", 15, List.of(new Line(key, new Bill("window-" + key, 15, "CHARGED"))));
            var url = "/api/projects/" + project + "/supervision/phase2b/charges/reconcile-window";
            restPost(auth, url, statement);
            restPost(auth, url, statement);
            assertThat(limits.selectById(1L).getCommittedUnits()).isEqualTo(initial + 15);
            assertThat(charges.find(key).getLateChargeExceeded()).isTrue();
            assertThat(charges.find(key).getActualUnits()).isEqualTo(15);
            blocked(() -> charges.reserve(intent(1), null));
        } finally {
            limits.deleteById(1L);
        }
    }
}

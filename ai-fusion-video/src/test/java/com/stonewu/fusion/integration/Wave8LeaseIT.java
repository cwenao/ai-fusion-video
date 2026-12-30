package com.stonewu.fusion.integration;

import com.stonewu.fusion.mapper.supervision.phase4b.AgentWorkbenchSessionMapper;
import com.stonewu.fusion.mapper.project.McpProjectCredentialMapper;
import com.stonewu.fusion.service.supervision.runtime.ExecutionPrincipal;
import com.stonewu.fusion.service.supervision.phase4b.AgentWorkbenchAndWorldContinuityService.*;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.storyboard.*;
import com.stonewu.fusion.entity.supervision.*;
import com.stonewu.fusion.mapper.supervision.*;
import com.stonewu.fusion.service.supervision.*;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService.*;
import com.stonewu.fusion.service.supervision.phase2b.ProductionRunRuntimeService;
import com.stonewu.fusion.service.supervision.phase2b.ProductionRunRuntimeService.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.*;

class Wave8LeaseIT extends Wave71aSupport {
    @Autowired TargetLeaseMapper leases;
    @Autowired McpProjectCredentialMapper credentials;
    @Autowired AgentWorkbenchSessionMapper sessions;

    @Test
    void databaseExpiryRestoresScopeAndOldAbortCannotReleaseReplacement() {
        String key = "STORYBOARD_EPISODE:" + f.episode();
        var actor = new ExecutionPrincipal(owner.getId(), null, null);
        var request = new CheckoutRequest(run, "SCRIPT", key, "writer", null, 1, 1200, 300);
        var receipt = SupervisionTestActor.as(owner.getId(), () ->
                workbenchService.checkoutWorkbench(f.project(), request, owner.getId()));
        assertThat(credentials.activeStages(f.project(), actor.key())).containsExactly("SCRIPT");
        var session = receipt.session();
        leases.update(null, Wrappers.<TargetLeaseEntity>lambdaUpdate()
                .eq(TargetLeaseEntity::getId, session.leaseIds().getFirst())
                .set(TargetLeaseEntity::getExpiresAt, leases.databaseTime().minusSeconds(1)));
        assertThat(credentials.activeStages(f.project(), actor.key())).isEmpty();
        assertThat(sessions.handoverIds(f.project(), actor.key())).isEmpty();
        var next = SupervisionTestActor.as(owner.getId(), () -> workbenchService.checkoutWorkbench(f.project(),
                new CheckoutRequest(run, "ASSET_ANCHOR", key, "artist", null, 1, 1200, 300), owner.getId()));
        var abort = new CommitRequest(session.id(), "writer", List.of(), true, null, receipt.leaseTokens());
        for (int i = 0; i < 2; i++) {
            assertThat(SupervisionTestActor.as(owner.getId(), () ->
                    workbenchService.commitWorkbenchStage(f.project(), abort, owner.getId())).sessionStatus())
                    .isEqualTo("ABORTED");
        }
        assertThat(credentials.activeStages(f.project(), actor.key())).containsExactly("ASSET_ANCHOR");
        var commit = new CommitRequest(next.session().id(), "artist", next.session().gateChecklist(), false, null,
                next.leaseTokens());
        assertThat(SupervisionTestActor.as(owner.getId(), () ->
                workbenchService.commitWorkbenchStage(f.project(), commit, owner.getId())).sessionStatus()).isEqualTo("COMMITTED");
        assertThat(credentials.activeStages(f.project(), actor.key())).isEmpty();
    }
}

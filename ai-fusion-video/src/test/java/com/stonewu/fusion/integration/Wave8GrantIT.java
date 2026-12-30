package com.stonewu.fusion.integration;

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

class Wave8GrantIT extends Wave71aSupport {
    @Autowired OverrideAuthorizationMapper grants;

    @Test
    void referenceCannotAuthorizeAnotherTargetAndIsConsumedExactlyOnce() throws Exception {
        var target = emptyShot(f).getId();
        var other = emptyShot(f).getId();
        lock(f, "shot", target, owner);
        String path = "/api/supervision/projects/" + f.project() + "/decisions";
        String auth = jwt(owner);
        var decision = restPost(auth, path, Map.of("decisionType", "EXCEPTION_ESCALATION",
                "category", "LOCKED_OVERRIDE", "title", "改镜", "targetKind", "shot", "targetId", target)).required("data");
        var reply = restPost(auth, path + "/" + decision.required("id").asLong() + "/decide",
                Map.of("action", "GRANT_OVERRIDE", "allowedAction", "TARGET_WRITE")).required("data");
        String grant = reply.required("overrideGrantId").asText();
        assertThat(reply.toString()).doesNotContain("overrideToken", "ovr-");
        assertThat(consume(other, grant)).isEqualTo(403);
        var gate = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Integer> write = () -> {
                gate.await(10, TimeUnit.SECONDS);
                return consume(target, grant);
            };
            var left = pool.submit(write);
            var right = pool.submit(write);
            assertThat(List.of(left.get(), right.get())).containsExactlyInAnyOrder(200, 409);
        }
        assertThat(consume(target, grant)).isEqualTo(409);
        var row = grants.selectOne(Wrappers.<OverrideAuthorizationEntity>query().eq("decision_id", decision.get("id").asLong()));
        assertThat(row.getAuthToken()).hasSize(64).isNotEqualTo(grant);
        assertThat(row.getConsumedAt()).isNotNull();
        var expired = SupervisionTestActor.as(owner.getId(), () -> governanceService.issueOverrideAuthorization(
                f.project(), null, "shot", target, "SINGLE_USE", owner.getId(), "过期复测", 1));
        grants.update(null, Wrappers.<OverrideAuthorizationEntity>lambdaUpdate()
                .eq(OverrideAuthorizationEntity::getId, expired.getId())
                .set(OverrideAuthorizationEntity::getExpiresAt, grants.databaseTime().minusMinutes(1)));
        assertThat(consume(target, expired.getAuthToken())).isEqualTo(409);
        assertThat(grants.selectById(expired.getId()).getConsumedAt()).isNull();
    }

    private int consume(long id, String grant) {
        try {
            return SupervisionTestActor.as(owner.getId(), () -> {
                governanceService.consumeOverrideAuthorization(f.project(), "shot", id, "LOCKED", grant);
                return 200;
            });
        } catch (SupervisionException denied) {
            return denied.getCode();
        }
    }
}

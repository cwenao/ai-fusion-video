package com.stonewu.fusion.integration;

import com.stonewu.fusion.entity.project.ProjectMember;
import com.stonewu.fusion.mapper.supervision.TargetLeaseMapper;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.SupervisionRequestContext;
import com.stonewu.fusion.service.supervision.TargetLeaseService;
import com.stonewu.fusion.service.supervision.TargetLeaseService.LeaseTarget;
import com.stonewu.fusion.service.supervision.runtime.LeaseGrantReceipt;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TargetLeaseDualWriteGuardIT extends SupervisionPhase5IntegrationSupport {
    @Autowired TargetLeaseService leases;
    @Autowired TargetLeaseMapper rows;

    private long project;
    private long shot;
    private long owner;
    private long editor;

    @BeforeEach
    void prepare() {
        var user = user();
        owner = user.getId();
        editor = user().getId();
        var f = fixture(user, 1);
        project = f.project();
        shot = emptyShot(f).getId();
        projectMemberMapper.insert(ProjectMember.builder().projectId(project).userId(editor).role(3).build());
    }

    private LeaseGrantReceipt acquire() {
        return SupervisionTestActor.as(owner, () -> leases.acquire(project, List.of(new LeaseTarget("shot", shot)),
                "holder", "dispatch", 300, "写入守卫测试").getFirst());
    }

    private void expire(LeaseGrantReceipt grant) {
        var row = rows.selectById(grant.lease().leaseId());
        row.setExpiresAt(LocalDateTime.now().minusMinutes(1));
        assertThat(rows.updateById(row)).isOne();
    }

    private void check(long user, String holder, String token, Runnable guard) {
        var scope = new SupervisionRequestContext.Scope(holder, null, null, false, List.of(token), false);
        SupervisionTestActor.as(user, () -> {
            SupervisionRequestContext.runWith(scope, guard);
            return null;
        });
    }

    private void conflict(long user, String holder, String token, Runnable guard) {
        assertThatThrownBy(() -> check(user, holder, token, guard))
                .isInstanceOfSatisfying(SupervisionException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo("LEASE_CONFLICT"));
    }

    // 异主仍具备编辑权，避免把项目权限拒绝误判为租约冲突。
    private void checkActive(String token, Runnable guard) {
        check(owner, "holder", token, guard);
        conflict(editor, "holder", token, guard);
        conflict(owner, "other", token, guard);
        conflict(owner, "holder", "wrong", guard);
    }

    @Test
    void activeOwnerRequiresAnUnexpiredGrantEvenWithoutCompetition() {
        Runnable guard = () -> leases.requireActiveOwner(project, "shot", shot);
        conflict(owner, "holder", "missing", guard);
        var grant = acquire();
        checkActive(grant.leaseToken(), guard);
        expire(grant);
        conflict(owner, "holder", grant.leaseToken(), guard);
    }

    @Test
    void writeAllowedOnlyBlocksConflictsWithAnActiveGrant() {
        Runnable guard = () -> leases.requireWriteAllowed(project, "shot", shot,
                SupervisionRequestContext.current().holderId());
        check(editor, "other", "missing", guard);
        var grant = acquire();
        checkActive(grant.leaseToken(), guard);
        expire(grant);
        check(editor, "other", "missing", guard);
    }
}

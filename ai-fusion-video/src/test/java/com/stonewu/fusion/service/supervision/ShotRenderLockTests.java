package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.service.supervision.TargetGovernanceService.RenderLock;
import org.junit.jupiter.api.Test;

import static com.stonewu.fusion.service.supervision.TargetGovernanceState.APPROVED;
import static com.stonewu.fusion.service.supervision.TargetGovernanceState.DRAFT;
import static com.stonewu.fusion.service.supervision.TargetGovernanceState.LOCKED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ShotRenderLockTests {
    @Test
    void eitherLockRequiresEditorGrantButManagerCanOverrideKnownLock() {
        for (var lock : new RenderLock[]{new RenderLock(true, DRAFT, 0), new RenderLock(false, APPROVED, 1),
                new RenderLock(true, LOCKED, 2)}) {
            assertThat(lock.needsGrant(false)).isTrue();
            assertThat(lock.needsGrant(true)).isFalse();
            lock.checkCurrent(1L, lock);
        }
        assertThat(new RenderLock(false, DRAFT, 0).needsGrant(false)).isFalse();
    }

    @Test
    void interveningRelockOrNewApprovalRejectsEvenAnInitiallyAuthorizedWrite() {
        var initial = new RenderLock(true, LOCKED, 1);
        assertThatThrownBy(() -> initial.checkCurrent(1L, new RenderLock(true, LOCKED, 3)))
                .isInstanceOfSatisfying(SupervisionException.class, ex -> assertThat(ex.getCode()).isEqualTo(409));
        var draft = new RenderLock(false, DRAFT, 0);
        assertThatThrownBy(() -> draft.checkCurrent(1L, new RenderLock(false, APPROVED, 1)))
                .isInstanceOfSatisfying(SupervisionException.class, ex -> assertThat(ex.getCode()).isEqualTo(409));
    }
}

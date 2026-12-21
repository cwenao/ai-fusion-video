package com.stonewu.fusion.service.supervision;

import java.util.Set;

/**
 * 创作目标治理状态机
 */
public enum TargetGovernanceState {
    DRAFT,
    IN_REVIEW,
    PRECHECK_FAILED,
    APPROVED,
    LOCKED,
    REJECTED,
    DIRTY;

    public boolean isProtected() {
        return this == APPROVED || this == LOCKED;
    }

    public boolean requiresRerun() {
        return this == REJECTED || this == DIRTY || this == PRECHECK_FAILED;
    }

    public boolean canTransitionTo(TargetGovernanceState next) {
        if (next == null) {
            return false;
        }
        if (this == next) {
            return true;
        }
        return switch (this) {
            case DRAFT -> Set.of(IN_REVIEW, PRECHECK_FAILED, APPROVED, LOCKED, REJECTED, DIRTY).contains(next);
            case IN_REVIEW -> Set.of(DRAFT, PRECHECK_FAILED, APPROVED, LOCKED, REJECTED, DIRTY).contains(next);
            case PRECHECK_FAILED -> Set.of(DRAFT, IN_REVIEW, REJECTED, DIRTY).contains(next);
            case APPROVED -> Set.of(LOCKED, REJECTED, DIRTY, DRAFT, IN_REVIEW).contains(next);
            case LOCKED -> Set.of(DIRTY, REJECTED, DRAFT, IN_REVIEW, APPROVED).contains(next);
            case REJECTED -> Set.of(DRAFT, IN_REVIEW, PRECHECK_FAILED, APPROVED, LOCKED, DIRTY).contains(next);
            case DIRTY -> Set.of(DRAFT, IN_REVIEW, PRECHECK_FAILED, APPROVED, LOCKED, REJECTED).contains(next);
        };
    }

    public static TargetGovernanceState parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw SupervisionException.invalid("治理状态不能为空");
        }
        try {
            return TargetGovernanceState.valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException invalid) {
            throw SupervisionException.invalid("不支持的治理状态: " + raw);
        }
    }
}

package com.stonewu.fusion.service.supervision.phase2b;

import com.stonewu.fusion.service.supervision.SupervisionException;

import java.util.Set;

/**
 * Phase 2B 事务级 Event Outbox 标准事件类型常量
 */
public final class Phase2bEventTypes {
    public static final String RUN_STAGE_UPDATED = "RUN_STAGE_UPDATED";
    public static final String REVIEW_REQUESTED = "REVIEW_REQUESTED";
    public static final String GENERATION_COMPLETED = "GENERATION_COMPLETED";
    public static final String CRITIC_SELF_HEAL_REQUIRED = "CRITIC_SELF_HEAL_REQUIRED";
    public static final String DECISION_RESOLVED = "DECISION_RESOLVED";
    public static final String TOURNAMENT_RESOLVED = "TOURNAMENT_RESOLVED";
    public static final String REPAIR_PRESCRIPTION_ISSUED = "REPAIR_PRESCRIPTION_ISSUED";
    public static final String LINEAGE_DIRTY_PROPAGATED = "LINEAGE_DIRTY_PROPAGATED";
    // === BEGIN PHASE 3B ===
    public static final String AUTONOMY_AUTO_APPROVED = "AUTONOMY_AUTO_APPROVED";
    public static final String CROSS_EPISODE_CIRCUIT_TRIPPED = "CROSS_EPISODE_CIRCUIT_TRIPPED";
    public static final String CROSS_EPISODE_CIRCUIT_RECOVERED = "CROSS_EPISODE_CIRCUIT_RECOVERED";
    // === END PHASE 3B ===

    public static final Set<String> ALL = Set.of(
            RUN_STAGE_UPDATED,
            REVIEW_REQUESTED,
            GENERATION_COMPLETED,
            CRITIC_SELF_HEAL_REQUIRED,
            DECISION_RESOLVED,
            TOURNAMENT_RESOLVED,
            REPAIR_PRESCRIPTION_ISSUED,
            LINEAGE_DIRTY_PROPAGATED,
            // === BEGIN PHASE 3B ===
            AUTONOMY_AUTO_APPROVED,
            CROSS_EPISODE_CIRCUIT_TRIPPED,
            CROSS_EPISODE_CIRCUIT_RECOVERED);
            // === END PHASE 3B ===

    private Phase2bEventTypes() {
    }

    public static String normalize(String raw) {
        if (raw == null || raw.isBlank()) {
            throw SupervisionException.invalid("事件类型不能为空");
        }
        String upper = raw.trim().toUpperCase();
        if (!ALL.contains(upper)) {
            throw SupervisionException.invalid("不支持的 Outbox 事件类型: " + raw);
        }
        return upper;
    }
}

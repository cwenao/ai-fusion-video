package com.stonewu.fusion.service.supervision.phase2b;

import com.stonewu.fusion.service.supervision.SupervisionException;

import java.util.Set;

/**
 * Phase 2B 事务级 Event Outbox 标准事件类型常量
 */
public final class Phase2bEventTypes {
    public static final String EXTERNAL_DELIVERY_STATUS_CHANGED = "EXTERNAL_DELIVERY_STATUS_CHANGED";
    public static final String EXTERNAL_DELIVERY_ESCALATED = "EXTERNAL_DELIVERY_ESCALATED";
    public static final String RUN_STAGE_UPDATED = "RUN_STAGE_UPDATED";
    public static final String REVIEW_REQUESTED = "REVIEW_REQUESTED";
    public static final String GENERATION_COMPLETED = "GENERATION_COMPLETED";
    public static final String CRITIC_SELF_HEAL_REQUIRED = "CRITIC_SELF_HEAL_REQUIRED";
    public static final String DECISION_RESOLVED = "DECISION_RESOLVED";
    public static final String TOURNAMENT_RESOLVED = "TOURNAMENT_RESOLVED";
    public static final String REPAIR_PRESCRIPTION_ISSUED = "REPAIR_PRESCRIPTION_ISSUED";
    public static final String LINEAGE_DIRTY_PROPAGATED = "LINEAGE_DIRTY_PROPAGATED";
    // === BEGIN PHASE 3A ===
    public static final String RENDER_TERMINAL = "RENDER_TERMINAL";
    public static final String EPISODE_MASTER_RENDERED = "EPISODE_MASTER_RENDERED";
    public static final String NARRATIVE_EPISTEMIC_BLOCKED = "NARRATIVE_EPISTEMIC_BLOCKED";
    public static final String STAGE_AXIS_CROSS_BLOCKED = "STAGE_AXIS_CROSS_BLOCKED";
    // === END PHASE 3A ===
    // === BEGIN PHASE 3B ===
    public static final String MODEL_ROUTE_DEGRADED = "MODEL_ROUTE_DEGRADED";
    public static final String AUTONOMY_AUTO_APPROVED = "AUTONOMY_AUTO_APPROVED";
    public static final String TASTE_CALIBRATION_UPDATED = "TASTE_CALIBRATION_UPDATED";
    public static final String BURN_RATE_BREAKER_TRIPPED = "BURN_RATE_BREAKER_TRIPPED";
    public static final String CROSS_EPISODE_CIRCUIT_TRIPPED = "CROSS_EPISODE_CIRCUIT_TRIPPED";
    public static final String CROSS_EPISODE_CIRCUIT_RECOVERED = "CROSS_EPISODE_CIRCUIT_RECOVERED";
    // === END PHASE 3B ===
    // === BEGIN PHASE 4B ===
    public static final String WORKBENCH_STAGE_COMMITTED = "WORKBENCH_STAGE_COMMITTED";
    public static final String GOLDEN_DRIFT_CIRCUIT_TRIPPED = "GOLDEN_DRIFT_CIRCUIT_TRIPPED";
    public static final String EXECUTIVE_BRIEF_RESOLVED = "EXECUTIVE_BRIEF_RESOLVED";
    public static final String DIRECTOR_DIRECTIVE_EXECUTED = "DIRECTOR_DIRECTIVE_EXECUTED";
    public static final String RELEASE_BUNDLE_PACKAGED = "RELEASE_BUNDLE_PACKAGED";
    // === END PHASE 4B ===
    // === BEGIN PHASE 4 UNIFIED ===
    public static final String SUBSHOT_SURGERY_SPLICED = "SUBSHOT_SURGERY_SPLICED";
    public static final String TABLE_READ_APPROVED = "TABLE_READ_APPROVED";
    // === END PHASE 4 UNIFIED ===

    // BEGIN PHASE 5A
    public static final String SCRIPT_IR_LOCKED_AND_DERIVED = "SCRIPT_IR_LOCKED_AND_DERIVED";
    public static final String PROVIDER_GATEWAY_FAILOVER_OR_SANITIZED = "PROVIDER_GATEWAY_FAILOVER_OR_SANITIZED";
    // END PHASE 5A
    // BEGIN PHASE 5B
    public static final String ATTENTION_TRIAGE_DECIDED = "ATTENTION_TRIAGE_DECIDED";
    public static final String SEASON_CANON_HANDOVER_COMPLETED = "SEASON_CANON_HANDOVER_COMPLETED";
    // END PHASE 5B

    public static final String MEDIA_GENERATION_TERMINAL = "MEDIA_GENERATION_TERMINAL";
    public static final String DISPATCH_PLAN_SETTLED = "DISPATCH_PLAN_SETTLED";
    public static final Set<String> ALL = Set.of(
            DISPATCH_PLAN_SETTLED, MEDIA_GENERATION_TERMINAL,
            RUN_STAGE_UPDATED,
            EXTERNAL_DELIVERY_STATUS_CHANGED,
            EXTERNAL_DELIVERY_ESCALATED,
            REVIEW_REQUESTED,
            GENERATION_COMPLETED,
            CRITIC_SELF_HEAL_REQUIRED,
            DECISION_RESOLVED,
            TOURNAMENT_RESOLVED,
            REPAIR_PRESCRIPTION_ISSUED,
            LINEAGE_DIRTY_PROPAGATED,
            // === BEGIN PHASE 3A ===
            RENDER_TERMINAL, EPISODE_MASTER_RENDERED,
            NARRATIVE_EPISTEMIC_BLOCKED,
            STAGE_AXIS_CROSS_BLOCKED,
            // === END PHASE 3A ===
            // === BEGIN PHASE 3B ===
            MODEL_ROUTE_DEGRADED,
            AUTONOMY_AUTO_APPROVED,
            TASTE_CALIBRATION_UPDATED,
            BURN_RATE_BREAKER_TRIPPED, CROSS_EPISODE_CIRCUIT_TRIPPED,
            CROSS_EPISODE_CIRCUIT_RECOVERED,
            // === END PHASE 3B ===
            // === BEGIN PHASE 4B ===
            WORKBENCH_STAGE_COMMITTED,
            GOLDEN_DRIFT_CIRCUIT_TRIPPED,
            EXECUTIVE_BRIEF_RESOLVED,
            DIRECTOR_DIRECTIVE_EXECUTED,
            RELEASE_BUNDLE_PACKAGED,
            // === END PHASE 4B ===
            // === BEGIN PHASE 4 UNIFIED ===
            SUBSHOT_SURGERY_SPLICED,
            TABLE_READ_APPROVED,
            // === END PHASE 4 UNIFIED ===
            // BEGIN PHASE 5A
            SCRIPT_IR_LOCKED_AND_DERIVED,
            PROVIDER_GATEWAY_FAILOVER_OR_SANITIZED,
            // END PHASE 5A
            // BEGIN PHASE 5B
            ATTENTION_TRIAGE_DECIDED, SEASON_CANON_HANDOVER_COMPLETED);
            // END PHASE 5B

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

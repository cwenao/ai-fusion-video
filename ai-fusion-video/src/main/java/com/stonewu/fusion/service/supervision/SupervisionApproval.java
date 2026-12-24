package com.stonewu.fusion.service.supervision;

import java.util.Map;

public final class SupervisionApproval {
    private SupervisionApproval() {
    }

    public static void requireManager(boolean canManageProject) {
        if (!canManageProject) {
            throw new SupervisionException(403, "HUMAN_APPROVAL_REQUIRED", "请由项目管理员确认此操作", Map.of());
        }
    }
}

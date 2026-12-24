package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.common.BusinessException;
import lombok.Getter;

import java.util.Map;

@Getter
public class SupervisionException extends BusinessException {
    private final String errorCode;
    private final Map<String, Object> details;

    public SupervisionException(int httpStatus, String errorCode, String message, Map<String, Object> details) {
        super(httpStatus, message);
        this.errorCode = errorCode;
        this.details = details == null ? Map.of() : Map.copyOf(details);
    }

    public static SupervisionException invalid(String message) {
        return new SupervisionException(400, "INVALID_ARGUMENT", message, Map.of());
    }

    public static SupervisionException notFound(String message) {
        return new SupervisionException(404, "RESOURCE_NOT_FOUND", message, Map.of());
    }

    public static SupervisionException versionConflict(String targetKind, Long targetId, Integer expected, Integer actual) {
        return new SupervisionException(409, "VERSION_CONFLICT",
                "目标版本冲突，请刷新后重试",
                Map.of(
                        "targetKind", targetKind,
                        "targetId", String.valueOf(targetId),
                        "expectedVersion", expected == null ? -1 : expected,
                        "actualVersion", actual == null ? -1 : actual));
    }

    public static SupervisionException leaseConflict(String targetKind, Long targetId, String holderId,
                                                     String dispatchId, String expiresAt) {
        return new SupervisionException(409, "LEASE_CONFLICT",
                "目标正由其他执行者持有写入租约",
                Map.of(
                        "targetKind", targetKind,
                        "targetId", String.valueOf(targetId),
                        "holderId", holderId == null ? "" : holderId,
                        "dispatchId", dispatchId == null ? "" : dispatchId,
                        "expiresAt", expiresAt == null ? "" : expiresAt));
    }

    public static SupervisionException lockedOverwrite(String targetKind, Long targetId, String state) {
        return new SupervisionException(409, "LOCKED_OVERWRITE_FORBIDDEN",
                "目标已处于定稿/锁定状态，须经人类决策台批准覆写或先解锁",
                Map.of(
                        "targetKind", targetKind,
                        "targetId", String.valueOf(targetId),
                        "state", state));
    }

    public static SupervisionException requestConflict(String requestId, String operationCode) {
        return new SupervisionException(409, "IDEMPOTENCY_CONFLICT",
                "同一 requestId 已用于不同的请求参数",
                Map.of("requestId", requestId, "operationCode", operationCode));
    }

    public static SupervisionException budgetExceeded(Long projectId, int consumed, int maxUnits, int required,
                                                      Long decisionId) {
        return new SupervisionException(409, "BUDGET_EXCEEDED",
                "本次生成将突破项目算力预算上限，已自动提交监督决策台审批",
                Map.of(
                        "projectId", String.valueOf(projectId),
                        "consumedUnits", consumed,
                        "maxComputeUnits", maxUnits,
                        "requiredUnits", required,
                        "decisionId", decisionId == null ? "" : String.valueOf(decisionId)));
    }
}

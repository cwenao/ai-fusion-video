package com.stonewu.fusion.service.supervision.runtime;

import java.time.LocalDateTime;

public record LeasePublicSummary(Long leaseId, Long projectId, String targetKey, String targetKind, Long targetId,
                                 String holderId, String dispatchId, String purpose, LocalDateTime acquiredAt,
                                 LocalDateTime expiresAt, boolean active, String status,
                                 boolean ownedByCurrentPrincipal, boolean canForceRelease) {
}

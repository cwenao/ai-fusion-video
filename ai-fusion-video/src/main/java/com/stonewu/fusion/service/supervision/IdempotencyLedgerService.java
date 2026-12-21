package com.stonewu.fusion.service.supervision;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.entity.supervision.IdempotencyLedgerEntity;
import com.stonewu.fusion.mapper.supervision.IdempotencyLedgerMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * 能力一：幂等请求账本（requestId -> runId / 受理回执持久化与参数指纹防冲突）
 */
@Service
@RequiredArgsConstructor
public class IdempotencyLedgerService {
    private final IdempotencyLedgerMapper ledgerMapper;
    private final CanvasJson json;

    public record LedgerResult(String runId, ObjectNode receipt, boolean replayed) {
    }

    public Optional<LedgerResult> lookup(Long projectId, String operationCode, String requestId, Object fingerprintPayload) {
        if (requestId == null || requestId.isBlank()) {
            return Optional.empty();
        }
        String fingerprint = json.hash(fingerprintPayload);
        IdempotencyLedgerEntity existing = find(projectId, operationCode, requestId.trim());
        if (existing == null) {
            return Optional.empty();
        }
        if (!fingerprint.equals(existing.getRequestFingerprint())) {
            throw SupervisionException.requestConflict(requestId, operationCode);
        }
        ObjectNode receipt = existing.getReceiptJson() == null || existing.getReceiptJson().isBlank()
                ? json.object(Map.of())
                : json.read(existing.getReceiptJson(), ObjectNode.class);
        return Optional.of(new LedgerResult(existing.getRunId(), receipt, true));
    }

    public LedgerResult record(Long projectId, Long actorId, String operationCode, String requestId,
                               Object fingerprintPayload, String runId, ObjectNode receipt) {
        if (requestId == null || requestId.isBlank()) {
            return new LedgerResult(runId, receipt, false);
        }
        String trimmed = requestId.trim();
        String fingerprint = json.hash(fingerprintPayload);
        LocalDateTime now = LocalDateTime.now();
        IdempotencyLedgerEntity entity = IdempotencyLedgerEntity.builder()
                .projectId(projectId)
                .actorId(actorId == null ? 0L : actorId)
                .operationCode(operationCode)
                .requestId(trimmed)
                .requestFingerprint(fingerprint)
                .runId(runId)
                .receiptJson(receipt == null ? null : json.write(receipt))
                .status("ACCEPTED")
                .createTime(now)
                .updateTime(now)
                .build();
        try {
            ledgerMapper.insert(entity);
            return new LedgerResult(runId, receipt, false);
        } catch (DuplicateKeyException duplicate) {
            return lookup(projectId, operationCode, trimmed, fingerprintPayload)
                    .orElseThrow(() -> duplicate);
        }
    }

    public LedgerResult executeIdempotent(Long projectId, Long actorId, String operationCode, String requestId,
                                          Object fingerprintPayload, Supplier<LedgerResult> action) {
        Optional<LedgerResult> existing = lookup(projectId, operationCode, requestId, fingerprintPayload);
        if (existing.isPresent()) {
            return existing.get();
        }
        LedgerResult fresh = action.get();
        return record(projectId, actorId, operationCode, requestId, fingerprintPayload, fresh.runId(), fresh.receipt());
    }

    private IdempotencyLedgerEntity find(Long projectId, String operationCode, String requestId) {
        return ledgerMapper.selectOne(Wrappers.<IdempotencyLedgerEntity>lambdaQuery()
                .eq(IdempotencyLedgerEntity::getProjectId, projectId)
                .eq(IdempotencyLedgerEntity::getOperationCode, operationCode)
                .eq(IdempotencyLedgerEntity::getRequestId, requestId));
    }
}

package com.stonewu.fusion.service.supervision;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.entity.supervision.IdempotencyLedgerEntity;
import com.stonewu.fusion.mapper.supervision.IdempotencyLedgerMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.supervision.runtime.PrincipalScope;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.function.Supplier;

import static com.stonewu.fusion.service.supervision.runtime.IdempotencyExecutionStatus.ACCEPTED;
import static com.stonewu.fusion.service.supervision.runtime.IdempotencyExecutionStatus.FAILED;
import static com.stonewu.fusion.service.supervision.runtime.IdempotencyExecutionStatus.IN_PROGRESS;

/**
 * 能力一：幂等请求账本（requestId -> runId / 受理回执持久化与参数指纹防冲突）
 */
@Service
@RequiredArgsConstructor
public class IdempotencyLedgerService {
    private final IdempotencyLedgerMapper ledgerMapper;
    private final BusinessIntentLedger intents;
    private final CanvasJson json;
    private final SupervisionPrincipalResolver principals;
    private final PlatformTransactionManager transactions;
    private static final int LOCK_MINUTES = 60;

    private record Reservation(long id, long attempt, LedgerResult replay) {
    }

    public record LedgerResult(String runId, ObjectNode receipt, boolean replayed) {
    }

    public LedgerResult executeIdempotent(Long projectId, Long actorId, String operationCode, String requestId,
                                          Object fingerprintPayload, Supplier<LedgerResult> action) {
        MediaIoBoundary.requireOutsideTransaction();
        if (requestId == null || requestId.isBlank()) {
            throw SupervisionException.invalid("请提供请求编号");
        }
        var principal = principals.require(projectId, true);
        if (principal.userId() != actorId) {
            throw new SupervisionException(403, "ACTOR_MISMATCH", "当前身份无权操作此请求", Map.of());
        }
        if (BusinessIntentLedger.paid(operationCode)) {
            var receipt = intents.execute(projectId, principal.key(), operationCode, requestId, json.object(fingerprintPayload),
                    () -> {
                        var accepted = executeRequest(projectId, actorId, operationCode, requestId,
                                fingerprintPayload, action, principal.key());
                        return json.object(Map.of("receipt", accepted.receipt()))
                                .put("runId", accepted.runId()).put("replayed", accepted.replayed());
                    });
            return new LedgerResult(receipt.path("runId").asText(null), (ObjectNode) receipt.get("receipt"),
                    receipt.path("replayed").asBoolean());
        }
        return executeRequest(projectId, actorId, operationCode, requestId, fingerprintPayload, action, principal.key());
    }

    private LedgerResult executeRequest(Long projectId, Long actorId, String operationCode, String requestId,
                                        Object fingerprintPayload, Supplier<LedgerResult> action, String principalKey) {
        var tx = new TransactionTemplate(transactions);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        String fingerprint = json.hash(fingerprintPayload);
        var binding = PrincipalScope.current();
        String holder = binding == null ? null : binding.receiptHolder();
        Reservation reservation = tx.execute(status -> reserve(projectId, principalKey, actorId,
                operationCode, requestId.trim(), fingerprint, holder));
        if (reservation.replay() != null) {
            return reservation.replay();
        }

        LedgerResult result;
        try {
            result = action.get();
        } catch (RuntimeException | Error failure) {
            String code = failure instanceof SupervisionException ex ? ex.getErrorCode() : "EXECUTION_FAILED";
            try {
                tx.executeWithoutResult(status -> finish(reservation, null, code));
            } catch (RuntimeException updateFailure) {
                failure.addSuppressed(updateFailure);
            }
            throw failure;
        }
        tx.executeWithoutResult(status -> finish(reservation, result, null));
        return result;
    }

    /** 在扣款前封存目标。先前失败或超时也不允许把同一请求迁移至新修订。 */
    public ObjectNode directivePreview(long project, String code) {
        var principal = principals.require(project, true);
        String receipt = ledgerMapper.directivePreview(project, principal.key(), code);
        return receipt == null ? null : json.read(receipt, ObjectNode.class);
    }

    public void bindGeneration(long project, String action, String request, String run, Object targets) {
        var key = principals.require(project, true).key();
        var scope = Wrappers.<IdempotencyLedgerEntity>lambdaQuery()
                .eq(IdempotencyLedgerEntity::getProjectId, project)
                .eq(IdempotencyLedgerEntity::getPrincipalKey, key)
                .eq(IdempotencyLedgerEntity::getOperationCode, action)
                .eq(IdempotencyLedgerEntity::getRequestId, request.trim());
        var row = ledgerMapper.selectOne(scope);
        var binding = json.object(Map.of("targets", targets, "runId", run));
        if (ledgerMapper.update(null, Wrappers.<IdempotencyLedgerEntity>lambdaUpdate()
                .eq(IdempotencyLedgerEntity::getId, row.getId())
                .eq(IdempotencyLedgerEntity::getAttempt, row.getAttempt())
                .eq(IdempotencyLedgerEntity::getStatus, IN_PROGRESS.name())
                .isNull(IdempotencyLedgerEntity::getFirstBindingJson)
                .set(IdempotencyLedgerEntity::getFirstBindingJson, json.write(binding))) == 0) {
            var saved = ledgerMapper.selectOne(scope);
            if (saved.getFirstBindingJson() == null
                    || !json.hash(json.read(saved.getFirstBindingJson(), ObjectNode.class)).equals(json.hash(binding))) {
                throw drift();
            }
        }
    }

    private SupervisionException drift() {
        return new SupervisionException(409, "IDEMPOTENCY_PARAM_DRIFT", "请求目标或参数已变化，请确认后使用新请求编号", Map.of());
    }

    private Reservation reserve(long project, String principal, long actor, String operation,
                                String request, String hash, String holder) {
        var now = LocalDateTime.now();
        var row = IdempotencyLedgerEntity.builder()
                .projectId(project).principalKey(principal).actorId(actor).holderId(holder)
                .operationCode(operation).requestId(request).requestFingerprint(hash)
                .status(IN_PROGRESS.name()).lockedUntil(now.plusMinutes(LOCK_MINUTES)).attempt(1L)
                .createTime(now).updateTime(now).updatedAt(now).build();
        try {
            ledgerMapper.insert(row);
            return new Reservation(row.getId(), 1, null);
        } catch (DuplicateKeyException duplicate) {
            var existing = ledgerMapper.selectOne(Wrappers.<IdempotencyLedgerEntity>lambdaQuery()
                    .eq(IdempotencyLedgerEntity::getProjectId, project)
                    .eq(IdempotencyLedgerEntity::getPrincipalKey, principal)
                    .eq(IdempotencyLedgerEntity::getOperationCode, operation)
                    .eq(IdempotencyLedgerEntity::getRequestId, request));
            if (existing == null) {
                throw duplicate;
            }
            if (!hash.equals(existing.getRequestFingerprint())) {
                if (operation.endsWith("_generate") || operation.startsWith("fusion_production_")) {
                    throw drift();
                }
                throw SupervisionException.requestConflict(request, operation);
            }
            if (existing.getHolderId() != null && !existing.getHolderId().equals(holder)) {
                throw new SupervisionException(409, "HOLDER_MISMATCH", "请使用原执行者重试", Map.of());
            }
            if (ACCEPTED.name().equals(existing.getStatus())) {
                return new Reservation(existing.getId(), existing.getAttempt(), new LedgerResult(
                        existing.getRunId(), json.read(existing.getReceiptJson(), ObjectNode.class), true));
            }
            if (FAILED.name().equals(existing.getStatus())
                    || (IN_PROGRESS.name().equals(existing.getStatus()) && !existing.getLockedUntil().isAfter(now))) {
                long next = existing.getAttempt() + 1;
                int changed = ledgerMapper.update(null, Wrappers.<IdempotencyLedgerEntity>lambdaUpdate()
                        .eq(IdempotencyLedgerEntity::getId, existing.getId())
                        .eq(IdempotencyLedgerEntity::getAttempt, existing.getAttempt())
                        .eq(IdempotencyLedgerEntity::getStatus, existing.getStatus())
                        .le(IN_PROGRESS.name().equals(existing.getStatus()), IdempotencyLedgerEntity::getLockedUntil, now)
                        .set(IdempotencyLedgerEntity::getAttempt, next)
                        .set(IdempotencyLedgerEntity::getStatus, IN_PROGRESS.name())
                        .set(IdempotencyLedgerEntity::getLockedUntil, row.getLockedUntil())
                        .set(IdempotencyLedgerEntity::getErrorCode, null)
                        .set(IdempotencyLedgerEntity::getUpdatedAt, now));
                if (changed == 1) {
                    return new Reservation(existing.getId(), next, null);
                }
            }
            throw new SupervisionException(409, "REQUEST_IN_PROGRESS", "请求处理中，请稍后重试", Map.of());
        }
    }

    private void finish(Reservation reservation, LedgerResult result, String error) {
        int changed = ledgerMapper.update(null, Wrappers.<IdempotencyLedgerEntity>lambdaUpdate()
                .eq(IdempotencyLedgerEntity::getId, reservation.id())
                .eq(IdempotencyLedgerEntity::getAttempt, reservation.attempt())
                .eq(IdempotencyLedgerEntity::getStatus, IN_PROGRESS.name())
                .set(IdempotencyLedgerEntity::getStatus, result == null ? FAILED.name() : ACCEPTED.name())
                .set(IdempotencyLedgerEntity::getRunId, result == null ? null : result.runId())
                .set(IdempotencyLedgerEntity::getReceiptJson, result == null ? null : json.write(result.receipt()))
                .set(IdempotencyLedgerEntity::getErrorCode, error)
                .set(IdempotencyLedgerEntity::getLockedUntil, null)
                .set(IdempotencyLedgerEntity::getUpdatedAt, LocalDateTime.now()));
        if (changed != 1) {
            throw new SupervisionException(409, "EXECUTION_SUPERSEDED", "请求已由其他执行者接管", Map.of());
        }
    }
}

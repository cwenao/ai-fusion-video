package com.stonewu.fusion.service.supervision.phase2b;

import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.CountDownLatch;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.context.annotation.Lazy;
import org.springframework.transaction.annotation.Isolation;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.type.TypeReference;
import com.stonewu.fusion.common.security.crypto.CredentialCipher;
import com.stonewu.fusion.entity.supervision.phase2b.EventConsumerCursorEntity;
import com.stonewu.fusion.entity.supervision.phase2b.EventDeliveryLogEntity;
import com.stonewu.fusion.entity.supervision.phase2b.EventOutboxEntity;
import com.stonewu.fusion.entity.supervision.phase2b.EventSubscriptionEntity;
import com.stonewu.fusion.mapper.supervision.phase2b.EventConsumerCursorMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.EventDeliveryLogMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.EventOutboxMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.EventSubscriptionMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.system.ConfigSecrets;
import com.stonewu.fusion.service.supervision.OverrideRedaction;
import lombok.extern.slf4j.Slf4j;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * 模块 2B-2（事件总线部分）：事务级 Event Outbox 与双通道零轮询消费服务
 * - 写入与业务事务原子提交；
 * - 通道一：Webhook 主动推送器（SELECT ... FOR UPDATE SKIP LOCKED 抢占，事务外 HTTP 投递，HMAC-SHA256 签名，指数退避重试，死信与重放）；
 * - 通道二：SSE 实时推送流 + MCP 增量游标拉取与位点确认。
 */
@Slf4j
@Service
public class ReactiveEventOutboxService {
    public static final String HEADER_EVENT = "X-Fusion-Event";
    public static final String HEADER_DELIVERY_ID = "X-Fusion-Delivery-Id";
    public static final String HEADER_SIGNATURE = "X-Fusion-Signature";

    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };
    private static final int DEFAULT_MAX_ATTEMPTS = 5;
    private static final long PROCESSING_RECOVERY_TIMEOUT_SECONDS = 300L;

    private final EventOutboxMapper outboxMapper;
    private final EventSubscriptionMapper subscriptionMapper;
    private final EventDeliveryLogMapper deliveryLogMapper;
    private final EventConsumerCursorMapper cursorMapper;
    private final WebhookUrlValidator urlValidator;
    private final Phase2bOwnershipValidator ownershipValidator;
    private final PlatformTransactionManager transactionManager;
    private final CanvasJson json;
    private final OkHttpClient httpClient;
    private final CredentialCipher cipher;
    @Autowired
    @Lazy
    private ProjectReadModel readModel;
    private final Map<CountDownLatch, Long> waiting = new ConcurrentHashMap<>();
    private final Map<SseEmitter, Stream> streams = new ConcurrentHashMap<>();

    @Autowired
    public ReactiveEventOutboxService(
            EventOutboxMapper outboxMapper,
            EventSubscriptionMapper subscriptionMapper,
            EventDeliveryLogMapper deliveryLogMapper,
            EventConsumerCursorMapper cursorMapper,
            WebhookUrlValidator urlValidator,
            Phase2bOwnershipValidator ownershipValidator,
            PlatformTransactionManager transactionManager,
            CanvasJson json,
            CredentialCipher cipher) {
        this.cipher = cipher;
        this.outboxMapper = outboxMapper;
        this.subscriptionMapper = subscriptionMapper;
        this.deliveryLogMapper = deliveryLogMapper;
        this.cursorMapper = cursorMapper;
        this.urlValidator = urlValidator;
        this.ownershipValidator = ownershipValidator;
        this.transactionManager = transactionManager;
        this.json = json;
        this.httpClient = urlValidator.client();
    }

    public record UpsertSubscriptionRequest(
            String subscriberName,
            String targetUrl,
            @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String secretKey,
            List<String> eventTypes,
            Boolean active,
            Integer timeoutMs,
            Integer maxRetries) {
        @Override
        public String toString() {
            return "UpsertSubscriptionRequest[subscriberName=" + subscriberName + "]";
        }
    }

    public record SubscriptionView(
            Long id,
            Long projectId,
            String subscriberName,
            String targetUrl,
            String secretKey,
            boolean hasSecretKey,
            List<String> eventTypes,
            boolean active,
            int timeoutMs,
            int maxRetries,
            LocalDateTime createTime,
            LocalDateTime updateTime) {
    }

    public record OutboxEventView(
            Long id,
            Long projectId,
            Long runId,
            String eventType,
            String aggregateKind,
            Long aggregateId,
            Map<String, Object> payload,
            String status,
            int attemptCount,
            int maxAttempts,
            LocalDateTime nextAttemptAt,
            String lastError,
            LocalDateTime createTime) {
    }

    public record PullEventsResult(
            Long projectId,
            String consumerId,
            long acknowledgedCursor,
            long nextCursor,
            boolean hasMore,
            List<OutboxEventView> events,
            String status,
            Long retentionMinEventId,
            Map<String, Object> snapshot) {
        @JsonProperty
        public long ackedCursorId() {
            return acknowledgedCursor;
        }

    }

    public record DispatchSummary(
            int claimedCount,
            int deliveredCount,
            int retriedCount,
            int deadLetterCount) {
    }

    /**
     * 在当前业务事务内写入事务级 Outbox 事件；事务提交后由各实例按游标读取。
     */
    @Transactional(rollbackFor = Exception.class)
    public OutboxEventView publishEvent(Long projectId, Long runId, String eventType,
                                        String aggregateKind, Long aggregateId, Map<String, Object> payload) {
        String normalizedType = Phase2bEventTypes.normalize(eventType);
        if (aggregateKind == null || aggregateKind.isBlank()) {
            throw SupervisionException.invalid("事件聚合类型不能为空");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        if (payload != null) {
            body.putAll(payload);
        }
        LocalDateTime now = LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS);
        EventOutboxEntity entity = EventOutboxEntity.builder()
                .projectId(projectId)
                .runId(runId)
                .eventType(normalizedType)
                .aggregateKind(aggregateKind.trim())
                .aggregateId(aggregateId)
                .payloadJson(OverrideRedaction.clean(json.write(body)))
                .status("PENDING")
                .attemptCount(0)
                .maxAttempts(DEFAULT_MAX_ATTEMPTS)
                .nextAttemptAt(now)
                .createTime(now)
                .updateTime(now)
                .build();
        cursorMapper.fence(projectId);
        outboxMapper.insert(entity);
        cursorMapper.published(projectId, entity.getId());
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    waiting.forEach((signal, project) -> {
                        if (project.equals(projectId)) {
                            signal.countDown();
                        }
                    });
                }
            });
        }
        return toEventView(entity);
    }

    public SubscriptionView upsertSubscription(Long projectId, UpsertSubscriptionRequest req, Long actorId) {
        if (req == null || req.subscriberName() == null || req.subscriberName().isBlank()) {
            throw SupervisionException.invalid("订阅方名称不能为空");
        }
        MediaIoBoundary.requireOutsideTransaction();
        String secret = ConfigSecrets.validate(req.secretKey(), "Webhook 签名密钥", 255);
        URI validated = urlValidator.validateAndNormalize(req.targetUrl());
        List<String> normalizedTypes = new ArrayList<>();
        if (req.eventTypes() != null) {
            for (String type : req.eventTypes()) {
                if (type != null && !type.isBlank()) {
                    normalizedTypes.add(Phase2bEventTypes.normalize(type));
                }
            }
        }
        int timeoutMs = req.timeoutMs() == null ? 5000 : Math.min(Math.max(req.timeoutMs(), 500), 30000);
        int maxRetries = req.maxRetries() == null ? DEFAULT_MAX_ATTEMPTS : Math.min(Math.max(req.maxRetries(), 1), 10);
        boolean active = req.active() == null || req.active();
        String name = req.subscriberName().trim();

        EventSubscriptionEntity existing = subscriptionMapper.selectOne(
                Wrappers.<EventSubscriptionEntity>lambdaQuery()
                        .eq(EventSubscriptionEntity::getProjectId, projectId)
                        .eq(EventSubscriptionEntity::getSubscriberName, name));
        LocalDateTime now = LocalDateTime.now();
        if (existing != null) {
            existing.setTargetUrl(validated.toString());
            String previous = existing.getSecretKey();
            existing.setSecretKey(secret == null ? ConfigSecrets.retain(cipher, previous, "Webhook 签名密钥", 255)
                    : cipher.write(secret));
            existing.setEventTypesJson(json.write(normalizedTypes));
            existing.setActive(active ? 1 : 0);
            existing.setTimeoutMs(timeoutMs);
            existing.setMaxRetries(maxRetries);
            existing.setUpdateTime(now);
            int changed = subscriptionMapper.update(existing, Wrappers.<EventSubscriptionEntity>lambdaUpdate()
                    .eq(EventSubscriptionEntity::getId, existing.getId())
                    .eq(EventSubscriptionEntity::getSecretKey, previous));
            if (changed != 1) {
                throw new SupervisionException(409, "VERSION_CONFLICT", "订阅密钥已更新，请刷新后重试", Map.of());
            }
            return toSubscriptionView(existing);
        }
        if (secret == null) {
            throw SupervisionException.invalid("请填写 Webhook 签名密钥");
        }
        EventSubscriptionEntity created = EventSubscriptionEntity.builder()
                .projectId(projectId)
                .subscriberName(name)
                .targetUrl(validated.toString())
                .secretKey(cipher.write(secret))
                .eventTypesJson(json.write(normalizedTypes))
                .active(active ? 1 : 0)
                .timeoutMs(timeoutMs)
                .maxRetries(maxRetries)
                .createdBy(actorId)
                .createTime(now)
                .updateTime(now)
                .build();
        subscriptionMapper.insert(created);
        return toSubscriptionView(created);
    }

    public List<SubscriptionView> listSubscriptions(Long projectId) {
        return subscriptionMapper.selectList(Wrappers.<EventSubscriptionEntity>lambdaQuery()
                        .eq(EventSubscriptionEntity::getProjectId, projectId)
                        .orderByDesc(EventSubscriptionEntity::getUpdateTime))
                .stream()
                .map(this::toSubscriptionView)
                .toList();
    }

    public List<EventDeliveryLogEntity> listDeliveryLogs(Long projectId, Long eventId, int limit) {
        var query = Wrappers.<EventDeliveryLogEntity>lambdaQuery()
                .eq(EventDeliveryLogEntity::getProjectId, projectId);
        if (eventId != null) {
            query.eq(EventDeliveryLogEntity::getEventId, eventId);
        }
        query.orderByDesc(EventDeliveryLogEntity::getId)
                .last("LIMIT " + Math.min(Math.max(limit, 1), 100));
        return deliveryLogMapper.selectList(query);
    }

    // 先登记再读，覆盖查询与进入等待之间的提交。其他实例的提交由定期重读补齐。
    public PullEventsResult awaitEvents(Long project, Long after, List<String> types, Long run,
                                        String consumer, Integer limit, int waitMs) {
        MediaIoBoundary.requireOutsideTransaction();
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(waitMs);
        var tx = new TransactionTemplate(transactionManager);
        tx.setReadOnly(true);
        tx.setIsolationLevel(Isolation.REPEATABLE_READ.value());
        while (true) {
            var signal = new CountDownLatch(1);
            waiting.put(signal, project);
            try {
                var page = tx.execute(ignored -> pullEvents(project, after, types, run, consumer, limit));
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0 || page.snapshot() != null || !page.events().isEmpty()) {
                    return page;
                }
                signal.await(Math.min(remaining, TimeUnit.SECONDS.toNanos(2)), TimeUnit.NANOSECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new SupervisionException(503, "WAIT_INTERRUPTED", "订阅中断，请从原游标续读", Map.of());
            } finally {
                waiting.remove(signal);
            }
        }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PullEventsResult pullEvents(Long projectId, Long afterEventId, List<String> eventTypes,
                                       Long runId, String consumerId, Integer limit) {
        int safeLimit = limit == null ? 50 : Math.min(Math.max(limit, 1), 200);
        long ackCursor = 0L;
        if (consumerId != null && (consumerId.isBlank() || consumerId.trim().length() > 128)) {
            throw SupervisionException.invalid("消费者标识无效");
        }
        if (consumerId != null) {
            EventConsumerCursorEntity cursorRow = cursorMapper.selectOne(
                    Wrappers.<EventConsumerCursorEntity>lambdaQuery()
                            .eq(EventConsumerCursorEntity::getProjectId, projectId)
                            .eq(EventConsumerCursorEntity::getConsumerId, consumerId.trim()));
            if (cursorRow != null && cursorRow.getLastEventId() != null) {
                ackCursor = cursorRow.getLastEventId();
            }
        }
        long effectiveAfter = afterEventId == null ? ackCursor : Math.max(ackCursor, afterEventId);
        Long oldest = cursorMapper.oldest(projectId);
        long high = cursorMapper.latest(projectId);
        if (afterEventId != null && afterEventId < 0 || effectiveAfter > high) {
            throw SupervisionException.invalid("事件位点超出项目范围");
        }
        boolean prunedBeginning = effectiveAfter == 0 && high > 0
                && (oldest == null || cursorMapper.pruned(projectId, oldest));
        if (prunedBeginning || effectiveAfter > 0 && effectiveAfter < (oldest == null ? high : oldest)) {
            var snapshot = readModel.rebuild(projectId);
            return new PullEventsResult(projectId, consumerId, ackCursor,
                    ((Number) snapshot.get("rebuiltCursorId")).longValue(), false, List.of(),
                    "SNAPSHOT_REBUILD_REQUIRED", oldest, snapshot);
        }

        var query = Wrappers.<EventOutboxEntity>lambdaQuery()
                .eq(EventOutboxEntity::getProjectId, projectId)
                .gt(EventOutboxEntity::getId, effectiveAfter);
        if (runId != null) {
            query.eq(EventOutboxEntity::getRunId, runId);
        }
        if (eventTypes != null && !eventTypes.isEmpty()) {
            List<String> normalized = eventTypes.stream()
                    .filter(t -> t != null && !t.isBlank())
                    .map(Phase2bEventTypes::normalize)
                    .distinct()
                    .toList();
            if (!normalized.isEmpty()) {
                query.in(EventOutboxEntity::getEventType, normalized);
            }
        }
        query.orderByAsc(EventOutboxEntity::getId).last("LIMIT " + (safeLimit + 1));
        List<EventOutboxEntity> rows = outboxMapper.selectList(query);
        boolean hasMore = rows.size() > safeLimit;
        List<EventOutboxEntity> page = hasMore ? rows.subList(0, safeLimit) : rows;
        List<OutboxEventView> views = page.stream().map(this::toEventView).toList();
        long nextCursor = views.isEmpty() ? effectiveAfter : views.getLast().id();
        return new PullEventsResult(projectId, consumerId, ackCursor, nextCursor, hasMore, views, "OK", oldest, null);
    }

    @Transactional(rollbackFor = Exception.class)
    public EventConsumerCursorEntity acknowledgeCursor(Long projectId, String consumerId, long lastEventId) {
        if (consumerId == null || consumerId.isBlank()) {
            throw SupervisionException.invalid("consumerId 不能为空");
        }
        if (lastEventId < 0) {
            throw SupervisionException.invalid("lastEventId 不能为负数");
        }
        String trimmed = consumerId.trim();
        if (trimmed.length() > 128 || lastEventId > 0 && lastEventId != cursorMapper.latest(projectId)
                && !outboxMapper.exists(Wrappers.<EventOutboxEntity>lambdaQuery()
                .eq(EventOutboxEntity::getProjectId, projectId).eq(EventOutboxEntity::getId, lastEventId))) {
            throw SupervisionException.invalid("消费者或事件位点无效");
        }
        cursorMapper.upsertMonotonicCursor(projectId, trimmed, 0);
        var previous = cursorMapper.selectOne(Wrappers.<EventConsumerCursorEntity>lambdaQuery()
                .eq(EventConsumerCursorEntity::getProjectId, projectId)
                .eq(EventConsumerCursorEntity::getConsumerId, trimmed).last("FOR UPDATE"));
        if (lastEventId > previous.getLastEventId()) {
            cursorMapper.remember(projectId, trimmed, previous.getLastEventId(), lastEventId);
            cursorMapper.upsertMonotonicCursor(projectId, trimmed, lastEventId);
        }
        return cursorMapper.selectOne(Wrappers.<EventConsumerCursorEntity>lambdaQuery()
                .eq(EventConsumerCursorEntity::getProjectId, projectId)
                .eq(EventConsumerCursorEntity::getConsumerId, trimmed));
    }

    @Transactional(rollbackFor = Exception.class)
    public OutboxEventView replayEvent(Long projectId, Long eventId) {
        EventOutboxEntity locked = outboxMapper.selectByIdForUpdate(eventId);
        if (locked == null) {
            throw SupervisionException.notFound("Outbox 事件不存在");
        }
        ownershipValidator.requireProjectMatch(projectId, locked.getProjectId(), "Outbox 事件", eventId);
        LocalDateTime now = LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS);
        locked.setStatus("PENDING");
        locked.setAttemptCount(0);
        locked.setNextAttemptAt(now);
        locked.setLockedBy(null);
        locked.setLockedAt(null);
        locked.setLastError(null);
        locked.setUpdateTime(now);
        outboxMapper.updateById(locked);
        return toEventView(locked);
    }

    /**
     * 打开项目 SSE 实时事件流，补发 afterEventId 之后的积压事件并订阅后续实时事件。
     */
    public SseEmitter openEventStream(Long projectId, Long afterEventId) {
        return openEventStream(projectId, afterEventId, null);
    }

    public SseEmitter openEventStream(Long projectId, Long after, String consumer) {
        var stream = new Stream(projectId, after, consumer);
        var emitter = stream.emitter;
        emitter.onCompletion(() -> streams.remove(emitter));
        emitter.onTimeout(emitter::complete);
        emitter.onError(error -> streams.remove(emitter));
        try {
            emitter.send(SseEmitter.event().name("CONNECTED").data(Map.of("projectId", projectId)));
            streams.put(emitter, stream);
            stream.drain();
        } catch (IOException | RuntimeException error) {
            streams.remove(emitter);
            emitter.completeWithError(error);
        }
        return emitter;
    }

    @EventListener(ContextClosedEvent.class)
    public void closeStreams() {
        streams.keySet().forEach(SseEmitter::complete);
        streams.clear();
    }

    @Scheduled(fixedDelayString = "${app.supervision.events.catchup-ms:500}")
    public void catchUpStreams() {
        streams.forEach((emitter, stream) -> {
            if (stream.busy.compareAndSet(false, true)) {
                Thread.startVirtualThread(() -> {
                    try {
                        stream.drain();
                    } catch (IOException | IllegalStateException closed) {
                        streams.remove(emitter);
                        log.debug("事件流连接已关闭 project={}", stream.project);
                    } catch (RuntimeException error) {
                        streams.remove(emitter);
                        emitter.completeWithError(error);
                    } finally {
                        stream.busy.set(false);
                    }
                });
            }
        });
    }

    // 一个连接只有一条数据库读取路径。提交与订阅之间的空窗也由同一游标补齐。
    private final class Stream {
        private final SseEmitter emitter = new SseEmitter(0L);
        private final AtomicBoolean busy = new AtomicBoolean();
        private long heartbeat = System.nanoTime();
        private final long project;
        private final String consumer;
        private Long after;

        Stream(long project, Long after, String consumer) {
            this.project = project;
            this.consumer = consumer;
            this.after = after;
        }

        synchronized void drain() throws IOException {
            if (System.nanoTime() - heartbeat >= TimeUnit.SECONDS.toNanos(15)) {
                emitter.send(SseEmitter.event().comment("keep-alive"));
                heartbeat = System.nanoTime();
            }
            PullEventsResult page;
            do {
                page = runInTransaction(() -> pullEvents(project, after, null, null, consumer, 200));
                if (page.snapshot() != null) {
                    emitter.send(SseEmitter.event().name(page.status()).id(Long.toString(page.nextCursor()))
                            .data(page.snapshot()));
                }
                for (var event : page.events()) {
                    emitter.send(SseEmitter.event().id(event.id().toString()).name(event.eventType()).data(event));
                }
                after = page.nextCursor();
            } while (page.hasMore() && streams.containsKey(emitter));
        }
    }

    @Scheduled(fixedDelayString = "${app.supervision.phase2b.outbox.poll-ms:3000}")
    public void scheduledDispatch() {
        try {
            dispatchPendingBatch("scheduler-" + Thread.currentThread().threadId(), 20);
        } catch (RuntimeException ex) {
            log.warn("Event Outbox 定时投递轮次异常: {}", ex.getClass().getSimpleName());
        }
    }

    /**
     * 抢占并投递待发送 Outbox 事件（全局调度入口，兼容跨项目批量分发）。
     */
    public DispatchSummary dispatchPendingBatch(String workerId, int batchSize) {
        return dispatchPendingBatch(null, workerId, batchSize);
    }

    /**
     * 抢占并投递待发送 Outbox 事件（严格在数据库事务外发起 HTTP 出站请求，使用 FOR UPDATE SKIP LOCKED 防多 worker 重复投递；
     * 传入 projectId 时仅抢占并统计该项目事件，同时自动回收超过 5 分钟未完成的滞留 PROCESSING 事件）。
     */
    public DispatchSummary dispatchPendingBatch(Long projectId, String workerId, int batchSize) {
        MediaIoBoundary.requireOutsideTransaction();
        String effectiveWorker = (workerId == null || workerId.isBlank())
                ? "worker-" + UUID.randomUUID().toString().substring(0, 8)
                : workerId.trim();
        int safeBatch = Math.min(Math.max(batchSize, 1), 100);
        List<EventOutboxEntity> claimed = claimBatchInShortTransaction(projectId, effectiveWorker, safeBatch);
        if (claimed.isEmpty()) {
            return new DispatchSummary(0, 0, 0, 0);
        }

        int delivered = 0;
        int retried = 0;
        int deadLetters = 0;
        for (EventOutboxEntity event : claimed) {
            Outcome outcome = deliverSingleEventOutsideTransaction(event);
            finalizeDeliveryInShortTransaction(event.getId(), outcome);
            if ("DELIVERED".equals(outcome.finalStatus())) {
                delivered++;
            } else if ("DEAD_LETTER".equals(outcome.finalStatus())) {
                deadLetters++;
            } else {
                retried++;
            }
        }
        return new DispatchSummary(claimed.size(), delivered, retried, deadLetters);
    }

    private List<EventOutboxEntity> claimBatchInShortTransaction(Long projectId, String workerId, int batchSize) {
        return runInTransaction(() -> {
            LocalDateTime now = LocalDateTime.now();
            LocalDateTime staleBefore = now.minusSeconds(PROCESSING_RECOVERY_TIMEOUT_SECONDS);
            List<EventOutboxEntity> batch = outboxMapper.selectPendingBatchForUpdateSkipLocked(
                    projectId, batchSize, staleBefore);
            if (batch == null || batch.isEmpty()) {
                return List.<EventOutboxEntity>of();
            }
            for (EventOutboxEntity event : batch) {
                event.setStatus("PROCESSING");
                event.setLockedBy(workerId);
                event.setLockedAt(now);
                event.setUpdateTime(now);
                outboxMapper.updateById(event);
            }
            return batch;
        });
    }

    private record DeliveryAttemptRecord(
            Long subscriptionId,
            String deliveryId,
            String targetUrl,
            int attemptNo,
            String status,
            Integer httpStatus,
            String responseSnippet,
            String errorMessage,
            int durationMs) {
    }

    private record Outcome(
            String finalStatus,
            int newAttemptCount,
            LocalDateTime nextAttemptAt,
            String lastError,
            List<DeliveryAttemptRecord> logs) {
    }

    private Outcome deliverSingleEventOutsideTransaction(EventOutboxEntity event) {
        List<EventSubscriptionEntity> subscriptions = subscriptionMapper.selectList(
                Wrappers.<EventSubscriptionEntity>lambdaQuery()
                        .eq(EventSubscriptionEntity::getProjectId, event.getProjectId())
                        .eq(EventSubscriptionEntity::getActive, 1));
        List<EventSubscriptionEntity> matched = subscriptions.stream()
                .filter(sub -> matchesEventType(sub, event.getEventType()))
                .toList();
        int nextAttemptNo = (event.getAttemptCount() == null ? 0 : event.getAttemptCount()) + 1;
        if (matched.isEmpty()) {
            return new Outcome("DELIVERED", nextAttemptNo, LocalDateTime.now(), null, List.of());
        }

        String envelopeJson = OverrideRedaction.clean(buildWebhookEnvelope(event));
        List<DeliveryAttemptRecord> attemptLogs = new ArrayList<>();
        boolean allSucceeded = true;
        String lastErr = null;
        int effectiveMaxAttempts = event.getMaxAttempts() == null ? DEFAULT_MAX_ATTEMPTS : event.getMaxAttempts();

        for (EventSubscriptionEntity sub : matched) {
            if (sub.getMaxRetries() != null && sub.getMaxRetries() > 0) {
                effectiveMaxAttempts = Math.min(effectiveMaxAttempts, sub.getMaxRetries());
            }
            String deliveryId = "dlv-" + UUID.randomUUID();
            long startNanos = System.nanoTime();
            try {
                URI targetUri = urlValidator.validateAndNormalize(sub.getTargetUrl());
                String signature = WebhookUrlValidator.signHmacSha256(cipher.read(sub.getSecretKey()), envelopeJson);
                int timeoutMs = sub.getTimeoutMs() == null ? 5000 : sub.getTimeoutMs();
                Request request = new Request.Builder().url(targetUri.toString())
                        .header(HEADER_EVENT, event.getEventType())
                        .header(HEADER_DELIVERY_ID, deliveryId)
                        .header(HEADER_SIGNATURE, signature)
                        .post(RequestBody.create(envelopeJson, MediaType.get("application/json; charset=utf-8")))
                        .build();
                var call = httpClient.newCall(request);
                call.timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS);
                // 审计只记录状态，避免接收端回显敏感内容。
                int code;
                try (var response = call.execute()) {
                    code = response.code();
                }
                int durationMs = (int) Duration.ofNanos(System.nanoTime() - startNanos).toMillis();
                if (code >= 200 && code < 300) {
                    attemptLogs.add(new DeliveryAttemptRecord(
                            sub.getId(), deliveryId, sub.getTargetUrl(), nextAttemptNo,
                            "SUCCESS", code, null, null, durationMs));
                } else {
                    allSucceeded = false;
                    lastErr = "HTTP " + code;
                    String logStatus = nextAttemptNo >= effectiveMaxAttempts ? "DEAD_LETTER" : "FAILED";
                    attemptLogs.add(new DeliveryAttemptRecord(
                            sub.getId(), deliveryId, sub.getTargetUrl(), nextAttemptNo,
                            logStatus, code, null, lastErr, durationMs));
                }
            } catch (Exception ex) {
                allSucceeded = false;
                int durationMs = (int) Duration.ofNanos(System.nanoTime() - startNanos).toMillis();
                lastErr = "Webhook 投递失败，请检查接收地址和签名配置";
                String logStatus = nextAttemptNo >= effectiveMaxAttempts ? "DEAD_LETTER" : "FAILED";
                attemptLogs.add(new DeliveryAttemptRecord(
                        sub.getId(), deliveryId, sub.getTargetUrl(), nextAttemptNo,
                        logStatus, null, null, truncate(lastErr, 450), durationMs));
            }
        }

        if (allSucceeded) {
            return new Outcome("DELIVERED", nextAttemptNo, LocalDateTime.now(), null, attemptLogs);
        }
        if (nextAttemptNo >= effectiveMaxAttempts) {
            return new Outcome("DEAD_LETTER", nextAttemptNo, LocalDateTime.now(), lastErr, attemptLogs);
        }
        long backoffSeconds = Math.min(300L, (long) Math.pow(2, Math.min(nextAttemptNo, 8)) * 2L);
        return new Outcome("PENDING", nextAttemptNo,
                LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS).plusSeconds(backoffSeconds),
                lastErr, attemptLogs);
    }

    private void finalizeDeliveryInShortTransaction(Long eventId, Outcome outcome) {
        runInTransaction(() -> {
            EventOutboxEntity row = outboxMapper.selectByIdForUpdate(eventId);
            if (row == null) {
                return null;
            }
            LocalDateTime now = LocalDateTime.now();
            row.setStatus(outcome.finalStatus());
            row.setAttemptCount(outcome.newAttemptCount());
            row.setNextAttemptAt(outcome.nextAttemptAt());
            row.setLastError(truncate(outcome.lastError(), 1000));
            row.setLockedBy(null);
            row.setLockedAt(null);
            row.setUpdateTime(now);
            outboxMapper.updateById(row);

            for (DeliveryAttemptRecord record : outcome.logs()) {
                deliveryLogMapper.insert(EventDeliveryLogEntity.builder()
                        .eventId(eventId)
                        .subscriptionId(record.subscriptionId())
                        .projectId(row.getProjectId())
                        .deliveryId(record.deliveryId())
                        .targetUrl(record.targetUrl())
                        .attemptNo(record.attemptNo())
                        .status(record.status())
                        .httpStatus(record.httpStatus())
                        .responseSnippet(record.responseSnippet())
                        .errorMessage(record.errorMessage())
                        .durationMs(record.durationMs())
                        .createTime(now)
                        .build());
            }
            return null;
        });
    }

    private boolean matchesEventType(EventSubscriptionEntity sub, String eventType) {
        if (sub.getEventTypesJson() == null || sub.getEventTypesJson().isBlank()) {
            return true;
        }
        List<String> subscribed = json.read(sub.getEventTypesJson(), STRING_LIST);
        if (subscribed == null || subscribed.isEmpty()) {
            return true;
        }
        return subscribed.contains(eventType);
    }

    private String buildWebhookEnvelope(EventOutboxEntity event) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("eventId", event.getId());
        envelope.put("projectId", event.getProjectId());
        envelope.put("runId", event.getRunId());
        envelope.put("eventType", event.getEventType());
        envelope.put("aggregateKind", event.getAggregateKind());
        envelope.put("aggregateId", event.getAggregateId());
        envelope.put("payload", parsePayload(event.getPayloadJson()));
        envelope.put("createdAt", event.getCreateTime() == null ? null : event.getCreateTime().toString());
        return json.write(envelope);
    }

    private <T> T runInTransaction(Supplier<T> action) {
        if (transactionManager == null) {
            return action.get();
        }
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        return template.execute(status -> action.get());
    }

    private Map<String, Object> parsePayload(String raw) {
        if (raw == null || raw.isBlank()) {
            return Map.of();
        }
        return json.read(raw, MAP_TYPE);
    }

    private OutboxEventView toEventView(EventOutboxEntity entity) {
        return new OutboxEventView(
                entity.getId(),
                entity.getProjectId(),
                entity.getRunId(),
                entity.getEventType(),
                entity.getAggregateKind(),
                entity.getAggregateId(),
                parsePayload(entity.getPayloadJson()),
                entity.getStatus(),
                entity.getAttemptCount() == null ? 0 : entity.getAttemptCount(),
                entity.getMaxAttempts() == null ? DEFAULT_MAX_ATTEMPTS : entity.getMaxAttempts(),
                entity.getNextAttemptAt(),
                entity.getLastError(),
                entity.getCreateTime());
    }

    private SubscriptionView toSubscriptionView(EventSubscriptionEntity entity) {
        List<String> types = (entity.getEventTypesJson() == null || entity.getEventTypesJson().isBlank())
                ? List.of()
                : json.read(entity.getEventTypesJson(), STRING_LIST);
        String masked = ConfigSecrets.mask(entity.getSecretKey());
        return new SubscriptionView(
                entity.getId(),
                entity.getProjectId(),
                entity.getSubscriberName(),
                entity.getTargetUrl(),
                masked,
                masked != null,
                types == null ? List.of() : types,
                entity.getActive() != null && entity.getActive() == 1,
                entity.getTimeoutMs() == null ? 5000 : entity.getTimeoutMs(),
                entity.getMaxRetries() == null ? DEFAULT_MAX_ATTEMPTS : entity.getMaxRetries(),
                entity.getCreateTime(),
                entity.getUpdateTime());
    }

    private String truncate(String text, int maxLen) {
        if (text == null) {
            return null;
        }
        return text.length() <= maxLen ? text : text.substring(0, maxLen);
    }
}

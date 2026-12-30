package com.stonewu.fusion.service.supervision;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.common.security.crypto.CredentialCipher;
import com.stonewu.fusion.entity.supervision.DecisionInboxEntity;
import com.stonewu.fusion.entity.supervision.DeliverySnapshot;
import com.stonewu.fusion.mapper.supervision.DeliverySnapshotMapper;
import com.stonewu.fusion.entity.supervision.SelfHealCandidate;
import com.stonewu.fusion.mapper.supervision.SelfHealCandidateMapper;
import com.stonewu.fusion.entity.supervision.director.*;
import com.stonewu.fusion.mapper.supervision.DecisionInboxMapper;
import com.stonewu.fusion.mapper.supervision.director.*;
import com.stonewu.fusion.service.canvas.CanvasAccessPolicy;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.canvas.model.CanvasException;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService;
import com.stonewu.fusion.service.supervision.phase2b.WebhookUrlValidator;
import com.stonewu.fusion.service.system.ConfigSecrets;
import com.stonewu.fusion.service.system.UserService;
import com.stonewu.fusion.substrate.v1.DeliveryEvidenceV1;
import com.stonewu.fusion.substrate.v1.SignOffV1.MachineSigning;
import org.springframework.beans.factory.ObjectProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService.*;

@Service
@RequiredArgsConstructor
@Slf4j
public class OrcaApprovalBridge {
    private final ChargeLedgerService charges;
    private final OrcaContactSheet sheets;
    private final ComplianceSignOffGate compliance;
    private final DeliverySnapshotService snapshots;
    private final DeliverySnapshotMapper snapshotRows;

    private DeliverySnapshot snapshotsForSignature(long project, DecisionInboxEntity row) {
        var snapshot = snapshotRows.selectById(row.getTargetId());
        if (snapshot == null || snapshot.getProjectId() != project
                || !snapshot.getSnapshotDigest().equals(row.getDependencyDigest())
                || !snapshot.getSnapshotVersion().equals(row.getTargetVersion())) {
            throw ApprovalDependencyDigestService.stale();
        }
        return snapshot;
    }
    private final FleetAuthority authority;
    private final ReactiveEventOutboxService events;
    private final OrcaChannelMapper channels;
    private final ExternalApproverBindingMapper bindings;
    private final ExternalDeliveryMapper deliveries;
    private final ExternalCallbackMapper callbacks;
    private final DecisionInboxMapper pending;
    private final SelfHealCandidateMapper candidates;
    private final DecisionInboxService inbox;
    private final WebhookUrlValidator urls;
    private final CredentialCipher cipher;
    private final CanvasAccessPolicy access;
    private final ObjectProvider<UserService> users;
    private final ObjectMapper mapper;
    private final CanvasJson json;
    private final DirectorAuditLog audit;
    private final DirectorAuditMapper auditRows;
    private final DeliveryEvidenceExporter exporter;
    private final PlatformTransactionManager transactions;

    public record Channel(String targetUrl, @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String secretKey,
                          boolean enabled) {
        @Override
        public String toString() {
            return "Channel[enabled=" + enabled + "]";
        }
    }

    public record Binding(String externalId, Long userId, boolean enabled, String roleCode) {
        public Binding {
            if (roleCode == null) {
                roleCode = "MANAGER";
            }
        }
    }

    public record Callback(String callbackId, long timestamp, String externalId, Long decisionId,
                           Integer decisionVersion, Integer targetVersion, String dependencyDigest,
                           String action, Long winnerCandidateId) {
    }

    public record Receipt(String outcome, Long decisionId, String status, Integer version, String deepLink) {
    }

    private OrcaChannel channel(long project) {
        return channels.selectOne(Wrappers.<OrcaChannel>lambdaQuery().eq(OrcaChannel::getProjectId, project));
    }

    public record Configuration(String targetUrl, boolean enabled, boolean secretConfigured, List<Binding> bindings) {
    }

    public Configuration configuration(long project) {
        authority.requireAdmin();
        var row = channel(project);
        var list = bindings.selectList(Wrappers.<ExternalApproverBinding>lambdaQuery()
                .eq(ExternalApproverBinding::getProjectId, project)).stream()
                .map(b -> new Binding(b.getExternalId(), b.getUserId(), b.getEnabled(), b.getRoleCode())).toList();
        return new Configuration(row == null ? null : row.getTargetUrl(), row != null && row.getEnabled(),
                row != null && row.getSecretKey().startsWith("enc:v1:"), list);
    }

    private TransactionTemplate tx() {
        var tx = new TransactionTemplate(transactions);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return tx;
    }

    @Transactional
    public void clear(long project) {
        charges.lockDispatch();
        authority.requireAdmin();
        channels.delete(Wrappers.<OrcaChannel>lambdaQuery().eq(OrcaChannel::getProjectId, project));
    }

    public void configure(long project, Channel input) {
        MediaIoBoundary.requireOutsideTransaction();
        authority.requireAdmin();
        var uri = urls.validateAndNormalize(input.targetUrl());
        if (uri.getUserInfo() != null || uri.getFragment() != null || uri.getQuery() != null
                || !uri.toString().equals(OverrideRedaction.clean(uri.toString()))) {
            throw SupervisionException.invalid("请使用不含凭据的通知地址");
        }
        var key = ConfigSecrets.validate(input.secretKey(), "审批签名密钥", 320);
        if (key != null && key.length() < 32) {
            throw SupervisionException.invalid("审批签名密钥至少需要 32 个字符");
        }
        var encrypted = key == null ? null : cipher.write(key);
        tx().executeWithoutResult(status -> {
            charges.lockDispatch();
            var row = channel(project);
            if (row == null) {
                row = new OrcaChannel();
                row.setProjectId(project);
            }
            if (encrypted != null) {
                row.setSecretKey(encrypted);
            }
            if (row.getSecretKey() == null || !row.getSecretKey().startsWith("enc:v1:") || row.getSecretKey().length() > 512) {
                throw SupervisionException.invalid("请启用配置加密并设置有效的审批签名密钥");
            }
            row.setTargetUrl(uri.toString());
            row.setEnabled(input.enabled());
            row.setUpdatedAt(LocalDateTime.now());
            channels.insertOrUpdate(row);
        });
    }

    public boolean probe(long project) {
        MediaIoBoundary.requireOutsideTransaction();
        authority.requireAdmin();
        var channel = channel(project);
        if (channel == null) {
            throw SupervisionException.invalid("请先保存审批渠道");
        }
        return send(channel, "CONNECTION_TEST", "test-" + UUID.randomUUID(), json.write(Map.of("test", true)));
    }

    private ExternalApproverBinding binding(long project, String external) {
        return bindings.selectOne(Wrappers.<ExternalApproverBinding>lambdaQuery()
                .eq(ExternalApproverBinding::getProjectId, project)
                .eq(ExternalApproverBinding::getExternalId, external).last("FOR UPDATE"));
    }

    private boolean validId(String id) {
        return id != null && id.matches("[A-Za-z0-9_:@.-]{1,128}");
    }

    @Transactional
    public void bind(long project, Binding input, long actor) {
        charges.lockDispatch();
        authority.requireAdmin();
        if (!validId(input.externalId()) || input.userId() == null || input.userId() <= 0) {
            throw SupervisionException.invalid("请检查外部身份和审批人");
        }
        if (!Set.of("MANAGER", "COMPLIANCE").contains(input.roleCode())) {
            throw SupervisionException.invalid("请选择审批范围");
        }
        if (input.enabled()) {
            var approver = new CanvasActor(input.userId(), null);
            if ("COMPLIANCE".equals(input.roleCode())) {
                access.requireProject(project, approver);
            } else {
                access.requireProjectManager(project, approver);
            }
        }
        var row = binding(project, input.externalId());
        if (row == null) {
            row = new ExternalApproverBinding();
            row.setProjectId(project);
            row.setExternalId(input.externalId());
        }
        row.setRoleCode(input.roleCode());
        row.setUserId(input.userId());
        row.setEnabled(input.enabled());
        row.setUpdatedAt(LocalDateTime.now());
        bindings.insertOrUpdate(row);
        audit.append(project, row.getId(), input.enabled() ? "BIND" : "DISABLE", actor, 0);
    }

    private String link(long project, Long id) {
        return "/projects/" + project + "/supervision?task=decide" + (id == null ? "" : "&decisionId=" + id);
    }

    Map<Long, String> deliveryStates(long project, List<DecisionInboxEntity> rows) {
        var states = new HashMap<Long, String>();
        var channel = channel(project);
        var versions = new HashMap<Long, Integer>();
        var escalations = rows.stream().filter(row -> "REWORK_LIMIT".equals(row.getCategory()))
                .map(DecisionInboxEntity::getId).toList();
        var eligible = new HashSet<Long>();
        if (!escalations.isEmpty()) {
            candidates.selectList(Wrappers.<SelfHealCandidate>lambdaQuery().select(SelfHealCandidate::getDecisionId)
                    .eq(SelfHealCandidate::getProjectId, project).in(SelfHealCandidate::getDecisionId, escalations))
                    .forEach(row -> eligible.add(row.getDecisionId()));
        }
        for (var row : rows) {
            if (row.getDependencyDigest() != null && row.getTargetVersion() != null && level(row) != null
                    && (!"REWORK_LIMIT".equals(row.getCategory()) || eligible.contains(row.getId()))) {
                states.put(row.getId(), channel == null ? "UNCONFIGURED"
                        : Boolean.TRUE.equals(channel.getEnabled()) ? "PENDING" : "DISABLED");
                versions.put(row.getId(), row.getVersion());
            }
        }
        if (!versions.isEmpty()) {
            for (var receipt : deliveries.selectList(Wrappers.<ExternalDelivery>lambdaQuery()
                    .eq(ExternalDelivery::getProjectId, project).eq(ExternalDelivery::getChannelKey, "ORCA")
                    .in(ExternalDelivery::getDecisionId, versions.keySet()))) {
                if (Objects.equals(versions.get(receipt.getDecisionId()), receipt.getDecisionVersion())) {
                    if ("ESCALATED".equals(receipt.getStatus())) {
                        states.put(receipt.getDecisionId(), receipt.getStatus());
                    } else {
                        states.replace(receipt.getDecisionId(), "PENDING", receipt.getStatus());
                    }
                }
            }
        }
        return states;
    }

    private String level(DecisionInboxEntity row) {
        if (row.getOverrideGrantId() != null || "LOCKED_OVERRIDE".equals(row.getCategory())
                || "UNLOCK".equals(row.getDecisionAction()) || "GRANT_OVERRIDE".equals(row.getDecisionAction())
                || "LOCKED_OVERRIDE".equals(row.getDecisionType()) || row.getEvidenceJson() != null
                && row.getEvidenceJson().matches("(?is).*(override[_-]?(token|grant)|locked_override|grant_override|forceunlock|CANVAS_REDLINE).*")) {
            return null;
        }
        return switch (row.getCategory()) {
            case "FORMAL_ADMISSION", "AESTHETIC_REVIEW", "COMPLIANCE_REVIEW", "CSO_REVIEW",
                 "DELIVERY_SNAPSHOT", "STOP_LOSS" -> row.getCategory();
            case "BUDGET_EXCEEDED", "SCHEDULE_DEADLINE_BREACH" -> "BUDGET_OR_SCHEDULE_EXPANSION";
            case "TOURNAMENT_SELECTION" -> "TOURNAMENT_SELECTION";
            case "ANIMATIC_PRE_VIZ", "TABLE_READ" -> "FORMAL_ADMISSION";
            case "ASSET_LOOKDEV" -> "AESTHETIC_REVIEW";
            case "LOCKED_OVERRIDE" -> null;
            case "REWORK_LIMIT" -> "SELF_HEAL_ESCALATION";
            default -> "MILESTONE_LOCK".equals(row.getDecisionType()) ? "MILESTONE_GATE" : null;
        };
    }

    private List<String> options(DecisionInboxEntity row) {
        return switch (row.getCategory()) {
            case "COMPLIANCE_REVIEW", "CSO_REVIEW" -> List.of("APPROVE_COMPLIANCE", "VETO");
            case "DELIVERY_SNAPSHOT" -> List.of("SIGN_DELIVERY");
            case "SEASON_REVIEW" -> List.of("APPROVE_AND_LOCK", "REJECT_WITH_INSTRUCTIONS", "PAUSE", "RESUME");
            case "FREEZE_DELIVERY" -> List.of("freezeDelivery");
            case "STOP_LOSS" -> List.of("RETURN_TO_SITE");
            case "BUDGET_EXCEEDED" -> row.getRequestedBudgetUnits() == null
                    ? List.of("RETURN_TO_SITE") : List.of("APPROVE_BUDGET_TOPUP", "REJECT_WITH_INSTRUCTIONS");
            case "SCHEDULE_DEADLINE_BREACH" -> List.of("APPROVE_SCHEDULE");
            case "TOURNAMENT_SELECTION" -> List.of("SELECT_WINNER");
            default -> List.of("APPROVE_AND_LOCK", "REJECT_WITH_INSTRUCTIONS");
        };
    }

    // 仅用服务端固定词表及数值构卡。标题、批注、提示词和原始证据均不复制到外部。
    private String payload(DecisionInboxEntity row, String kind) {
        var card = new LinkedHashMap<String, Object>();
        card.put("format", "::orca-visual");
        card.put("level", "L3");
        card.put("kind", kind);
        card.put("title", switch (kind) {
            case "FORMAL_ADMISSION" -> "开拍准入待确认";
            case "CSO_REVIEW", "COMPLIANCE_REVIEW" -> "合规复核待确认";
            case "DELIVERY_SNAPSHOT" -> "交付快照待签署";
            case "STOP_LOSS" -> "停止新订单";
            case "AESTHETIC_REVIEW" -> "美学审阅待确认";
            case "MILESTONE_GATE" -> "里程碑待确认";
            case "TOURNAMENT_SELECTION" -> "代表镜待选优";
            case "SELF_HEAL_ESCALATION" -> "镜头修复已暂停";
            default -> "预算或交期需要调整";
        });
        card.put("risk", switch (kind) {
            case "COMPLIANCE_REVIEW", "CSO_REVIEW" -> "合规签署前无法交付";
            case "DELIVERY_SNAPSHOT" -> "快照签署与发布分开确认";
            case "STOP_LOSS" -> "资金风险待复核";
            case "FORMAL_ADMISSION", "AESTHETIC_REVIEW", "MILESTONE_GATE" -> "批准后锁稿";
            case "TOURNAMENT_SELECTION" -> "选优后仍需站内确认放量";
            case "SELF_HEAL_ESCALATION" -> "自动修复已停止";
            default -> "SCHEDULE_DEADLINE_BREACH".equals(row.getCategory()) ? "交付预计超期" : "可用预算不足";
        });
        card.put("projectId", row.getProjectId().toString());
        card.put("decisionId", row.getId().toString());
        card.put("decisionVersion", row.getVersion());
        card.put("targetVersion", row.getTargetVersion());
        card.put("dependencyDigest", row.getDependencyDigest());
        card.put("budgetUnits", row.getRequestedBudgetUnits());
        var comparison = new ArrayList<String>();
        if ("TOURNAMENT_SELECTION".equals(kind)) {
            for (var id : json.read(row.getEvidenceJson(), JsonNode.class).path("candidateIds")) {
                comparison.add(Long.toString(id.asLong()));
            }
        } else if (row.getTargetId() != null) {
            comparison.add(row.getTargetId().toString());
        }
        card.put("comparison", comparison);
        card.put("options", options(row));
        var data = row.getEvidenceJson() == null ? mapper.createObjectNode() : json.read(row.getEvidenceJson(), JsonNode.class);
        var risk = DecisionRisk.of(row, data, 1, null, null);
        card.put("riskLevel", risk.tier() < 4 || "STOP_LOSS".equals(kind) || kind.contains("REVIEW") ? "HIGH" : "REVIEW");
        card.put("evidenceGrade", DecisionRisk.grade(data).startsWith("REAL") ? "REAL" : "DEGRADED");
        card.put("costImpact", risk.costImpact());
        card.put("summary", card.get("risk"));
        card.put("selfHealAttemptCount", !TargetKinds.SHOT.equals(row.getTargetKind()) || row.getTargetId() == null
                ? 0 : candidates.selectCount(
                Wrappers.<SelfHealCandidate>lambdaQuery().eq(SelfHealCandidate::getProjectId, row.getProjectId())
                        .eq(SelfHealCandidate::getShotId, row.getTargetId()).isNotNull(SelfHealCandidate::getAttempt)));
        var image = sheets.thumbnail(row);
        image.ifPresent(value -> card.put("thumbnail", value));
        card.put("thumbnailOmitted", image.isEmpty());
        card.put("deepLink", link(row.getProjectId(), row.getId()) + "&compareTarget="
                + data.path("sessionId").asLong(Objects.requireNonNullElse(row.getTargetId(), row.getId())));
        return OverrideRedaction.clean(json.write(card));
    }

    @Scheduled(fixedDelayString = "${app.supervision.orca.poll-ms:15000}")
    public void dispatch() {
        MediaIoBoundary.requireOutsideTransaction();
        for (var id : deliveries.due()) {
            attempt(id, null);
        }
        for (var row : pending.pendingExternal()) {
            attempt(null, row);
        }
    }

    private void attempt(Long id, DecisionInboxEntity row) {
        try {
            deliver(id, row);
        } catch (RuntimeException failure) {
            log.warn("外部裁决投递中止 deliveryId={} type={}", id, failure.getClass().getSimpleName());
        }
    }

    public void retry(long deliveryId) {
        MediaIoBoundary.requireOutsideTransaction();
        deliver(deliveryId, null);
    }

    private record Claim(ExternalDelivery delivery, OrcaChannel channel, DecisionInboxEntity decision, String kind) {
    }

    private void event(ExternalDelivery delivery) {
        events.publishEvent(delivery.getProjectId(), null, "ESCALATED".equals(delivery.getStatus())
                        ? "EXTERNAL_DELIVERY_ESCALATED" : "EXTERNAL_DELIVERY_STATUS_CHANGED",
                "externalDelivery", delivery.getId(), Map.of("decisionId", delivery.getDecisionId(),
                        "status", delivery.getStatus(), "attempt", delivery.getAttemptCount()));
    }

    private Claim claim(Long deliveryId, DecisionInboxEntity scanned) {
        charges.lockDispatch();
        var now = LocalDateTime.now();
        var delivery = deliveryId == null ? new ExternalDelivery() : deliveries.selectOne(
                Wrappers.<ExternalDelivery>lambdaQuery().eq(ExternalDelivery::getId, deliveryId).last("FOR UPDATE"));
        if (delivery == null) {
            return null;
        }
        var row = deliveryId == null ? pending.selectOne(Wrappers.<DecisionInboxEntity>lambdaQuery()
                .eq(DecisionInboxEntity::getId, scanned.getId()).last("FOR UPDATE"))
                : pending.selectById(delivery.getDecisionId());
        if (row == null || !"PENDING".equals(row.getStatus()) || level(row) == null || row.getTargetVersion() == null
                || row.getDependencyDigest() == null || !row.getVersion().equals(deliveryId == null
                ? scanned.getVersion() : delivery.getDecisionVersion())) {
            return null;
        }
        var channel = channel(row.getProjectId());
        if (channel == null || !channel.getEnabled()) {
            return null;
        }
        if (deliveryId == null) {
            if (deliveries.exists(Wrappers.<ExternalDelivery>lambdaQuery().eq(ExternalDelivery::getDecisionId, row.getId())
                    .eq(ExternalDelivery::getDecisionVersion, row.getVersion()).eq(ExternalDelivery::getChannelKey, "ORCA"))) {
                return null;
            }
            delivery.setProjectId(row.getProjectId());
            delivery.setDecisionId(row.getId());
            delivery.setDecisionVersion(row.getVersion());
            delivery.setChannelKey("ORCA");
            delivery.setCreatedAt(now);
            delivery.setAttemptCount(0);
        } else {
            var started = Objects.requireNonNullElse(delivery.getSendingStartedAt(), delivery.getCreatedAt());
            boolean due = "FAILED".equals(delivery.getStatus()) && (delivery.getNextRetryAt() == null
                    || !delivery.getNextRetryAt().isAfter(now));
            boolean abandoned = "SENDING".equals(delivery.getStatus()) && !started.isAfter(now.minusMinutes(5));
            if (!due && !abandoned || !row.getProjectId().equals(delivery.getProjectId())
                    || !"ORCA".equals(delivery.getChannelKey())) {
                return null;
            }
            delivery.setAttemptCount(Objects.requireNonNullElse(delivery.getAttemptCount(), 1));
        }
        delivery.setMaxAttempts(Objects.requireNonNullElse(delivery.getMaxAttempts(), 5));
        if (delivery.getAttemptCount() >= delivery.getMaxAttempts()) {
            delivery.setStatus("ESCALATED");
            delivery.setEscalatedAt(now);
            deliveries.updateById(delivery);
            event(delivery);
            return null;
        }
        delivery.setStatus("SENDING");
        delivery.setSendingStartedAt(now);
        delivery.setAttemptCount(delivery.getAttemptCount() + 1);
        deliveries.insertOrUpdate(delivery);
        event(delivery);
        return new Claim(delivery, channel, row, level(row));
    }

    private void deliver(Long id, DecisionInboxEntity scanned) {
        var claim = tx().execute(status -> claim(id, scanned));
        if (claim == null) {
            return;
        }
        var delivery = claim.delivery();
        boolean delivered = false;
        try {
            String body = payload(claim.decision(), claim.kind());
            var active = channel(delivery.getProjectId());
            if (active != null && active.getEnabled() && active.getSecretKey().equals(claim.channel().getSecretKey())
                    && active.getTargetUrl().equals(claim.channel().getTargetUrl())) {
                delivered = send(active, claim.kind(), delivery.getId().toString(), body);
            }
        } finally {
            boolean result = delivered;
            tx().executeWithoutResult(status -> finish(delivery, result));
        }
    }

    private boolean send(OrcaChannel channel, String kind, String key, String body) {
        MediaIoBoundary.requireOutsideTransaction();
        var request = new Request.Builder().url(urls.validateAndNormalize(channel.getTargetUrl()).toString())
                .header(HEADER_EVENT, kind).header(HEADER_DELIVERY_ID, key).header("Idempotency-Key", key)
                .header(HEADER_SIGNATURE, WebhookUrlValidator.signHmacSha256(cipher.read(channel.getSecretKey()), body))
                .post(RequestBody.create(body, MediaType.get("application/json; charset=utf-8"))).build();
        var call = urls.client().newBuilder().followRedirects(false).build().newCall(request);
        call.timeout().timeout(5, TimeUnit.SECONDS);
        try (var response = call.execute()) {
            return response.isSuccessful();
        } catch (IOException failure) {
            return false;
        }
    }

    private void finish(ExternalDelivery delivery, boolean success) {
        charges.lockDispatch();
        var now = LocalDateTime.now();
        int attempt = delivery.getAttemptCount();
        boolean exhausted = !success && attempt >= delivery.getMaxAttempts();
        String state = success ? "DELIVERED" : exhausted ? "ESCALATED" : "FAILED";
        var next = success || exhausted ? null : now.plusSeconds(15L << Math.min(8, attempt - 1));
        int changed = deliveries.update(null, Wrappers.<ExternalDelivery>lambdaUpdate()
                .eq(ExternalDelivery::getId, delivery.getId()).eq(ExternalDelivery::getStatus, "SENDING")
                .eq(ExternalDelivery::getAttemptCount, attempt).set(ExternalDelivery::getStatus, state)
                .set(ExternalDelivery::getNextRetryAt, next).set(ExternalDelivery::getSendingStartedAt, null)
                .set(ExternalDelivery::getLastError, success ? null : "DELIVERY_FAILED")
                .set(ExternalDelivery::getEscalatedAt, exhausted ? now : null));
        if (changed == 1) {
            delivery.setStatus(state);
            event(delivery);
        }
    }

    private SupervisionException denied(long project, Long id) {
        return new SupervisionException(403, "RETURN_TO_SITE", "请回站确认审批身份",
                Map.of("deepLink", link(project, id)));
    }

    /** 按已验签并提交的原文取证。重查正文摘要，不重放回调或延长其五分钟接收窗口。 */
    public DeliveryEvidenceV1.Export exportEvidenceV1(long project, String raw, DeliverySnapshotService.Ticket expected,
                                                     MachineSigning signing) {
        if (raw == null || expected == null) {
            throw denied(project, null);
        }
        Callback input;
        try {
            input = mapper.readerFor(Callback.class).with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).readValue(raw);
        } catch (JsonProcessingException invalid) {
            throw denied(project, null);
        }
        if (input == null || !validId(input.callbackId()) || input.decisionId() == null || input.decisionVersion() == null) {
            throw denied(project, null);
        }
        String bodyDigest = json.hash(raw);
        return exporter.export(project, signing, () -> {
            var decision = committedSignoff(project, input, bodyDigest);
            var snapshot = snapshotsForSignature(project, decision);
            if (snapshot.getId() != expected.deliverySnapshotId()) {
                throw new DeliverySnapshotService.Stale();
            }
            return snapshots.committedEvidence(project, snapshot.getEpisodeId(), expected);
        });
    }

    private DecisionInboxEntity committedSignoff(long project, Callback input, String bodyDigest) {
        var id = input.decisionId();
        // apply 在派单锁内串行执行。只有首条回执且同版存在 ORCA_DECIDED 才可能是 APPLIED。
        var receipt = callbacks.selectOne(Wrappers.<ExternalCallback>lambdaQuery()
                .eq(ExternalCallback::getProjectId, project).eq(ExternalCallback::getDecisionId, id)
                .orderByAsc(ExternalCallback::getId).last("LIMIT 1"));
        if (receipt == null || !input.callbackId().equals(receipt.getCallbackId())
                || !bodyDigest.equals(receipt.getBodyDigest())) {
            throw denied(project, id);
        }
        var row = pending.selectById(id);
        if (row == null || row.getProjectId() != project || !"SNAPSHOT_SIGNOFF".equals(row.getDecisionType())
                || !"deliverySnapshot".equals(row.getTargetKind()) || !receipt.getUserId().equals(row.getDecidedBy())
                || row.getDecidedAt() == null || !row.getStatus().equals(row.getDecisionAction())
                || row.getVersion() != input.decisionVersion() + 1 || !row.getTargetVersion().equals(input.targetVersion())
                || !row.getDependencyDigest().equals(input.dependencyDigest()) || level(row) == null) {
            throw denied(project, id);
        }
        boolean director = "DELIVERY_SNAPSHOT".equals(row.getCategory()) && "SIGNED".equals(row.getStatus())
                && "SIGN_DELIVERY".equals(input.action());
        boolean officer = "COMPLIANCE_REVIEW".equals(row.getCategory()) && "APPROVE".equals(row.getStatus())
                && "APPROVE_COMPLIANCE".equals(input.action());
        if ((!director && !officer) || !auditRows.exists(Wrappers.<DirectorAudit>lambdaQuery()
                .eq(DirectorAudit::getProjectId, project).eq(DirectorAudit::getSubjectId, id)
                .eq(DirectorAudit::getOperation, "ORCA_DECIDED").eq(DirectorAudit::getActorId, receipt.getUserId())
                .eq(DirectorAudit::getVersion, row.getVersion()))
                || !deliveries.exists(Wrappers.<ExternalDelivery>lambdaQuery()
                .eq(ExternalDelivery::getProjectId, project).eq(ExternalDelivery::getDecisionId, id)
                .eq(ExternalDelivery::getDecisionVersion, input.decisionVersion()).eq(ExternalDelivery::getChannelKey, "ORCA")
                .eq(ExternalDelivery::getStatus, "DELIVERED"))) {
            throw denied(project, id);
        }
        var identity = binding(project, input.externalId());
        if (identity == null || !Boolean.TRUE.equals(identity.getEnabled()) || !receipt.getUserId().equals(identity.getUserId())
                || officer != "COMPLIANCE".equals(identity.getRoleCode())) {
            throw denied(project, id);
        }
        if (director) {
            access.requireProjectManager(project, new CanvasActor(receipt.getUserId(), null));
        }
        return row;
    }

    public Receipt callback(long project, String signature, String raw) {
        MediaIoBoundary.requireOutsideTransaction();
        var channel = channel(project);
        if (signature == null || channel == null || !Boolean.TRUE.equals(channel.getEnabled())
                || SupervisionRequestContext.current().overrideToken() != null
                || !MessageDigest.isEqual(signature.getBytes(StandardCharsets.UTF_8),
                WebhookUrlValidator.signHmacSha256(cipher.read(channel.getSecretKey()), project + "." + raw)
                        .getBytes(StandardCharsets.UTF_8))) {
            throw denied(project, null);
        }
        Callback input;
        try {
            if (raw.matches("(?is).*(override[_-]?token|LOCKED_OVERRIDE|GRANT_OVERRIDE|forceunlock|CANVAS_REDLINE).*")) {
                throw denied(project, null);
            }
            input = mapper.readerFor(Callback.class).with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).readValue(raw);
        } catch (JsonProcessingException invalid) {
            throw denied(project, null);
        }
        long now = Instant.now().getEpochSecond();
        if (input == null || input.timestamp() < now - 300 || input.timestamp() > now + 300
                || input.decisionId() == null || !validId(input.externalId()) || !validId(input.callbackId())) {
            throw denied(project, null);
        }
        String bodyDigest = json.hash(raw);
        var tx = new TransactionTemplate(transactions);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        // 换稿导致的失效标记必须先提交，再向外部返回冲突。失效请求不占用回调号。
        Supplier<Receipt> result = tx.execute(status -> {
            try {
                var receipt = apply(project, channel, input, bodyDigest);
                return () -> receipt;
            } catch (DeliverySnapshotService.Stale stale) {
                return () -> {
                    throw stale;
                };
            }
        });
        return result.get();
    }

    private Receipt apply(long project, OrcaChannel verified, Callback input, String bodyDigest) {
        charges.lockDispatch();
        var id = input.decisionId();
        var active = channels.selectOne(Wrappers.<OrcaChannel>lambdaQuery()
                .eq(OrcaChannel::getProjectId, project).last("FOR SHARE"));
        if (active == null || !Boolean.TRUE.equals(active.getEnabled()) || !active.getSecretKey().equals(verified.getSecretKey())) {
            throw denied(project, id);
        }
        var identity = binding(project, input.externalId());
        if (identity == null || !identity.getEnabled()) {
            throw denied(project, id);
        }
        var decision = inbox.lockDecision(project, id);
        boolean officer = Set.of("COMPLIANCE_REVIEW", "CSO_REVIEW").contains(decision.getCategory());
        if (officer != "COMPLIANCE".equals(identity.getRoleCode())) {
            throw denied(project, id);
        }
        try {
            var actor = new CanvasActor(identity.getUserId(), null);
            if (officer) {
                access.requireProject(project, actor);
            } else {
                access.requireProjectManager(project, actor);
            }
        } catch (CanvasException forbidden) {
            throw denied(project, id);
        }
        // 绑定后可能被撤权，重放回执前也必须按当前身份校验。
        if (decision.getReviewRunId() != null && !users.getObject().isAdmin(identity.getUserId())) {
            throw denied(project, id);
        }
        if (input.decisionVersion() == null || level(decision) == null || input.action() == null || !options(decision).contains(input.action())
                || "RETURN_TO_SITE".equals(input.action()) || !deliveries.exists(Wrappers.<ExternalDelivery>lambdaQuery()
                .eq(ExternalDelivery::getProjectId, project).eq(ExternalDelivery::getDecisionId, id)
                .eq(ExternalDelivery::getDecisionVersion, input.decisionVersion()).eq(ExternalDelivery::getChannelKey, "ORCA")
                .eq(ExternalDelivery::getStatus, "DELIVERED"))) {
            throw denied(project, id);
        }
        if ("CANCELLED".equals(decision.getStatus()) || input.targetVersion() == null
                || !input.targetVersion().equals(decision.getTargetVersion())
                || input.dependencyDigest() == null || !input.dependencyDigest().equals(decision.getDependencyDigest())) {
            throw ApprovalDependencyDigestService.stale();
        }
        var record = new ExternalCallback();
        record.setProjectId(project);
        record.setCallbackId(input.callbackId());
        record.setDecisionId(id);
        record.setUserId(identity.getUserId());
        record.setBodyDigest(bodyDigest);
        record.setCreatedAt(LocalDateTime.now());
        // 同一待办行上的回签在事务内串行，相同回调号只能绑定一份正文。
        var old = callbacks.selectOne(Wrappers.<ExternalCallback>lambdaQuery()
                .eq(ExternalCallback::getProjectId, project).eq(ExternalCallback::getCallbackId, input.callbackId()));
        if (old != null && (!old.getBodyDigest().equals(record.getBodyDigest()) || !old.getUserId().equals(identity.getUserId()))) {
            throw denied(project, id);
        }
        if ("SNAPSHOT_SIGNOFF".equals(decision.getDecisionType()) && !"PENDING".equals(decision.getStatus())
                && !"VETO".equals(input.action())) {
            snapshots.validateApproval(snapshotsForSignature(project, decision));
        }
        if (old != null) {
            return new Receipt("REPLAY", id, decision.getStatus(), decision.getVersion(), link(project, id));
        }
        if (!"PENDING".equals(decision.getStatus())) {
            // 浏览器抢先完成时也要消费本次回调号，后续同号仍返回 REPLAY。
            callbacks.insert(record);
            return new Receipt("ALREADY_DECIDED", id, decision.getStatus(), decision.getVersion(), link(project, id));
        }
        if ("SNAPSHOT_SIGNOFF".equals(decision.getDecisionType())) {
            if (!decision.getVersion().equals(input.decisionVersion())) {
                throw ApprovalDependencyDigestService.stale();
            }
            var snapshot = snapshotsForSignature(project, decision);
            if (officer) {
                compliance.signExternal(project, snapshot.getId(), input.dependencyDigest(), "VETO".equals(input.action())
                        ? ComplianceSignOffGate.Decision.VETO : ComplianceSignOffGate.Decision.APPROVE, identity.getUserId());
            } else {
                snapshots.sign(project, snapshot.getEpisodeId(),
                        new DeliverySnapshotService.Ticket(snapshot.getId(), input.dependencyDigest()),
                        snapshot.getManifestDigest(), identity.getUserId());
            }
            callbacks.insert(record);
            var updated = pending.selectById(id);
            audit.append(project, id, "ORCA_DECIDED", identity.getUserId(), updated.getVersion());
            return new Receipt("APPLIED", id, updated.getStatus(), updated.getVersion(), link(project, id));
        }
        var request = new DecisionInboxService.DecideRequest(input.action(), "外部审批确认", List.of(),
                null, null, decision.getRequestedBudgetUnits(), input.decisionVersion(), null, input.winnerCandidateId(),
                input.targetVersion(), input.dependencyDigest());
        var result = inbox.decideFromOrca(project, id, request, identity.getUserId());
        callbacks.insert(record);
        audit.append(project, id, "ORCA_DECIDED", identity.getUserId(), result.version());
        return new Receipt("APPLIED", id, result.status(), result.version(), link(project, id));
    }
}

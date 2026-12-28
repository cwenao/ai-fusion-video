package com.stonewu.fusion.service.supervision;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.common.security.crypto.CredentialCipher;
import com.stonewu.fusion.entity.supervision.DecisionInboxEntity;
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
import com.stonewu.fusion.service.supervision.phase2b.WebhookUrlValidator;
import com.stonewu.fusion.service.system.ConfigSecrets;
import com.stonewu.fusion.service.system.UserService;
import org.springframework.beans.factory.ObjectProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.RequestBody;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.TimeUnit;

import static com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService.*;

@Service
@RequiredArgsConstructor
@Slf4j
public class OrcaApprovalBridge {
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
    private final PlatformTransactionManager transactions;

    public record Channel(String targetUrl, @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String secretKey,
                          boolean enabled) {
        @Override
        public String toString() {
            return "Channel[enabled=" + enabled + "]";
        }
    }

    public record Binding(String externalId, Long userId, boolean enabled) {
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

    public void configure(long project, Channel input) {
        MediaIoBoundary.requireOutsideTransaction();
        var row = channel(project);
        if (row == null) {
            row = new OrcaChannel();
            row.setProjectId(project);
        }
        var key = ConfigSecrets.validate(input.secretKey(), "审批签名密钥", 512);
        if (key != null) {
            if (key.length() < 32) {
                throw SupervisionException.invalid("审批签名密钥至少需要 32 个字符");
            }
            row.setSecretKey(cipher.write(key));
        }
        if (row.getSecretKey() == null || !row.getSecretKey().startsWith("enc:v1:")) {
            throw SupervisionException.invalid("请启用配置加密并设置审批签名密钥");
        }
        var uri = urls.validateAndNormalize(input.targetUrl());
        if (uri.getUserInfo() != null || uri.getFragment() != null || uri.getQuery() != null
                || !uri.toString().equals(OverrideRedaction.clean(uri.toString()))) {
            throw SupervisionException.invalid("请使用不含凭据的通知地址");
        }
        row.setTargetUrl(uri.toString());
        row.setEnabled(input.enabled());
        row.setUpdatedAt(LocalDateTime.now());
        channels.insertOrUpdate(row);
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
        if (!validId(input.externalId()) || input.userId() == null || input.userId() <= 0) {
            throw SupervisionException.invalid("请检查外部身份和审批人");
        }
        if (input.enabled()) {
            access.requireProjectManager(project, new CanvasActor(input.userId(), null));
            // 项目经理不能把自己控制的外部身份绑定到系统管理员。
            if (input.userId() != actor && users.getObject().isAdmin(input.userId())
                    && !users.getObject().isAdmin(actor)) {
                throw denied(project, null);
            }
        }
        var row = binding(project, input.externalId());
        if (row == null) {
            row = new ExternalApproverBinding();
            row.setProjectId(project);
            row.setExternalId(input.externalId());
        }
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
                    states.replace(receipt.getDecisionId(), "PENDING", receipt.getStatus());
                }
            }
        }
        return states;
    }

    private String level(DecisionInboxEntity row) {
        return switch (row.getCategory()) {
            case "BUDGET_EXCEEDED", "SCHEDULE_DEADLINE_BREACH" -> "BUDGET_OR_SCHEDULE_EXPANSION";
            case "TOURNAMENT_SELECTION" -> "TOURNAMENT_SELECTION";
            case "LOCKED_OVERRIDE" -> null;
            case "REWORK_LIMIT" -> "SELF_HEAL_ESCALATION";
            default -> "MILESTONE_LOCK".equals(row.getDecisionType()) ? "MILESTONE_GATE" : null;
        };
    }

    private List<String> options(DecisionInboxEntity row) {
        return switch (row.getCategory()) {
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
            case "MILESTONE_GATE" -> "里程碑待确认";
            case "TOURNAMENT_SELECTION" -> "代表镜待选优";
            case "SELF_HEAL_ESCALATION" -> "镜头修复已暂停";
            default -> "预算或交期需要调整";
        });
        card.put("risk", switch (kind) {
            case "MILESTONE_GATE" -> "批准后锁稿";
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
        card.put("deepLink", link(row.getProjectId(), row.getId()));
        return OverrideRedaction.clean(json.write(card));
    }

    @Scheduled(fixedDelayString = "${app.supervision.orca.poll-ms:15000}")
    public void dispatch() {
        MediaIoBoundary.requireOutsideTransaction();
        for (var row : pending.pendingExternal()) {
            try {
                deliver(row);
            } catch (DuplicateKeyException alreadyClaimed) {
                // 另一实例已认领该版本。
            } catch (RuntimeException failure) {
                log.warn("外部裁决投递中止 decisionId={} type={}", row.getId(), failure.getClass().getSimpleName());
            }
        }
    }

    private void deliver(DecisionInboxEntity row) {
        var channel = channel(row.getProjectId());
        if (channel == null || !Boolean.TRUE.equals(channel.getEnabled())) {
            return;
        }
        String kind = level(row);
        if (kind == null) {
            return;
        }
        var delivery = new ExternalDelivery();
        delivery.setProjectId(row.getProjectId());
        delivery.setDecisionId(row.getId());
        delivery.setDecisionVersion(row.getVersion());
        delivery.setChannelKey("ORCA");
        delivery.setCreatedAt(LocalDateTime.now());
        delivery.setStatus("SENDING");
        deliveries.insert(delivery);
        try {
            var body = payload(row, kind);
            var request = new Request.Builder().url(urls.validateAndNormalize(channel.getTargetUrl()).toString())
                    .header(HEADER_EVENT, kind).header(HEADER_DELIVERY_ID, delivery.getId().toString())
                    .header(HEADER_SIGNATURE, WebhookUrlValidator.signHmacSha256(cipher.read(channel.getSecretKey()), body))
                    .post(RequestBody.create(body, MediaType.get("application/json; charset=utf-8"))).build();
            var call = urls.client().newBuilder().followRedirects(false).build().newCall(request);
            call.timeout().timeout(5, TimeUnit.SECONDS);
            try (var response = call.execute()) {
                delivery.setStatus(response.isSuccessful() ? "DELIVERED" : "FAILED");
            }
        } catch (Exception failure) {
            delivery.setStatus("FAILED");
        }
        deliveries.updateById(delivery);
        if ("FAILED".equals(delivery.getStatus())) {
            log.warn("外部通知失败，请回站处理 decisionId={}", row.getId());
        }
    }

    private SupervisionException denied(long project, Long id) {
        return new SupervisionException(403, "RETURN_TO_SITE", "请回站确认审批身份",
                Map.of("deepLink", link(project, id)));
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
            input = mapper.readValue(raw, Callback.class);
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
        return tx.execute(status -> apply(project, channel, input, bodyDigest));
    }

    private Receipt apply(long project, OrcaChannel verified, Callback input, String bodyDigest) {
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
        try {
            access.requireProjectManager(project, new CanvasActor(identity.getUserId(), null));
        } catch (CanvasException forbidden) {
            throw denied(project, id);
        }
        var decision = inbox.lockDecision(project, id);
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
        if (input.targetVersion() == null || !input.targetVersion().equals(decision.getTargetVersion())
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
        try {
            callbacks.insert(record);
        } catch (DuplicateKeyException replay) {
            var old = callbacks.selectOne(Wrappers.<ExternalCallback>lambdaQuery()
                    .eq(ExternalCallback::getProjectId, project).eq(ExternalCallback::getCallbackId, input.callbackId()));
            if (!old.getBodyDigest().equals(record.getBodyDigest()) || !old.getUserId().equals(identity.getUserId())) {
                throw denied(project, id);
            }
            return new Receipt("REPLAY", id, decision.getStatus(), decision.getVersion(), link(project, id));
        }
        if (!"PENDING".equals(decision.getStatus())) {
            return new Receipt("ALREADY_DECIDED", id, decision.getStatus(), decision.getVersion(), link(project, id));
        }
        var request = new DecisionInboxService.DecideRequest(input.action(), "外部审批确认", List.of(),
                null, null, decision.getRequestedBudgetUnits(), input.decisionVersion(), null, input.winnerCandidateId(),
                input.targetVersion(), input.dependencyDigest());
        var result = inbox.decideFromOrca(project, id, request, identity.getUserId());
        audit.append(project, id, "ORCA_DECIDED", identity.getUserId(), result.version());
        return new Receipt("APPLIED", id, result.status(), result.version(), link(project, id));
    }
}

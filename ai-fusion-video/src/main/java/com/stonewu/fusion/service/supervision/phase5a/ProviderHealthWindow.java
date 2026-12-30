package com.stonewu.fusion.service.supervision.phase5a;

import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.stonewu.fusion.dto.supervision.phase5a.Phase5aContracts.Gateway;
import com.stonewu.fusion.dto.supervision.phase5a.Phase5aContracts.Health;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.phase5a.ProviderGatewayHealthAuditEntity;
import com.stonewu.fusion.mapper.project.ProjectMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.ShotTierRoutingPlanMapper;
import com.stonewu.fusion.mapper.supervision.phase5a.ProviderGatewayHealthAuditMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.DecisionInboxService;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.TargetGovernanceService.TargetKey;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
import com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService;
import com.stonewu.fusion.service.supervision.phase3b.ModelTierCapabilityRouterService;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.stonewu.fusion.service.supervision.phase5a.Phase5aOwnershipHelper.*;

@Component
@RequiredArgsConstructor
public class ProviderHealthWindow {
    @Value(ProviderTraffic.RETRY_LIMIT)
    private int maxRetryAfter = ProviderTraffic.DEFAULT_MAX_SECONDS;

    @Value("${afv.generation.rpm:600}")
    private int rpm;
    @Value("${afv.generation.tpm:1000000}")
    private int tpm;
    private final Map<Long, ProviderTraffic> traffic = new ConcurrentHashMap<>();

    private ProviderTraffic channel(long api) {
        return traffic.computeIfAbsent(api, ignored -> new ProviderTraffic(maxRetryAfter));
    }

    public void checkChannel(long api) {
        channel(api).check(Instant.now());
    }

    public boolean available(long api) {
        try {
            checkChannel(api);
            return true;
        } catch (ProviderTraffic.Deferred deferred) {
            return false;
        }
    }

    public long routingCost(long project, String model, Set<Long> recentEpisodes, long episode) {
        if (recentEpisodes.contains(episode)) {
            return -1;
        }
        return 5000L * recentEpisodes.size() + penalty(project, model);
    }

    private long penalty(long project, String model) {
        var sample = audits.selectOne(Wrappers.<ProviderGatewayHealthAuditEntity>lambdaQuery()
                .eq(ProviderGatewayHealthAuditEntity::getProjectId, project)
                .eq(ProviderGatewayHealthAuditEntity::getModality, "VIDEO")
                .eq(ProviderGatewayHealthAuditEntity::getEffectiveModelCode, model)
                .gt(ProviderGatewayHealthAuditEntity::getCreatedAt, LocalDateTime.now().minusMinutes(5))
                .orderByDesc(ProviderGatewayHealthAuditEntity::getId).last("LIMIT 1"));
        return sample == null ? 0 : Math.round(sample.getRollingP95Ms()
                + 30000 * (1 - sample.getRollingSuccessRate().doubleValue()));
    }

    public void acquire(long api, String text) {
        int tokens = Math.max(1, text.codePointCount(0, text.length()));
        channel(api).acquire(Instant.now(), tokens, rpm, tpm);
    }

    public void outcome(long api, Throwable failure) {
        channel(api).outcome(Instant.now(), failure);
    }

    static final String SANITIZED = "SAFETY_FALSE_POSITIVE_SANITIZED";
    static final String SWITCH = "SAME_MODEL_ENDPOINT_SWITCH";
    static final String FAILOVER = "AUTHORIZED_TIER_FAILOVER";
    static final String BLOCKED = "ESCALATED_BLOCKED";
    private static final Set<String> OUTCOMES = Set.of("SUCCESS", "RATE_LIMITED_429", "TIMEOUT", SANITIZED, SWITCH, FAILOVER, BLOCKED);
    private final ProviderGatewayHealthAuditMapper audits;
    private final Phase5aOwnershipHelper guard;
    private final ProjectMapper projects;
    private final ShotTierRoutingPlanMapper plans;
    private final DecisionInboxService decisions;
    private final ReactiveEventOutboxService events;
    private final CanvasJson json;

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Health record(Long project, Gateway req, Long actor) {
        check(req.modality() != null && Set.of("VIDEO", "IMAGE", "TTS").contains(req.modality()), "请选择生成类型");
        text(req.primaryProviderCode(), 96, "首选供应商");
        text(req.primaryModelCode(), 128, "首选模型");
        text(req.effectiveProviderCode(), 96, "实际供应商");
        text(req.effectiveModelCode(), 128, "实际模型");
        check(req.outcomeType() != null && OUTCOMES.contains(req.outcomeType()), "通道结果无效");
        check(req.attemptNo() != null && req.attemptNo() > 0 && req.latencyMs() != null && req.latencyMs() >= 0,
                "请核对尝试次数与耗时");
        check(req.targetId() != null && req.targetId() > 0, "目标编号须为正整数");
        String kind = TargetKinds.normalize(req.targetKind());
        var retryTargets = req.retryModelId() == null ? List.<TargetKey>of()
                : TargetKinds.SHOT.equals(kind) ? parentsAndShot(guard.shot(project, req.targetId()))
                : List.of(new TargetKey(kind, req.targetId()));
        String original = prompt(project, kind, req.targetId(), req.modality());
        if (!retryTargets.isEmpty()) {
            guard.lock(project, retryTargets);
        }
        // 用既有项目行串行化同一滑窗的追加与升级去重，不锁定或修改原始提示词。
        projects.lock(project);
        check(req.retryModelId() == null || req.retryModelId() > 0, "重试模型编号无效");
        var row = new ProviderGatewayHealthAuditEntity();
        row.setProjectId(project);
        row.setTargetKind(kind);
        row.setTargetId(req.targetId());
        row.setModality(req.modality());
        row.setPrimaryProviderCode(req.primaryProviderCode());
        row.setPrimaryModelCode(req.primaryModelCode());
        row.setEffectiveProviderCode(req.effectiveProviderCode());
        row.setEffectiveModelCode(req.effectiveModelCode());
        row.setLatencyMs(req.latencyMs());
        row.setOriginalPromptSha256(sha256(original));
        row.setAttemptNo(req.attemptNo());
        row.setCreatedAt(LocalDateTime.now());
        row.setUpdatedAt(row.getCreatedAt());
        boolean crossModel = !req.primaryModelCode().equals(req.effectiveModelCode());
        boolean switched = !req.primaryProviderCode().equals(req.effectiveProviderCode());
        if (crossModel || req.retryModelId() != null && TargetKinds.SHOT.equals(kind) && "VIDEO".equals(req.modality())) {
            row.setWhitelistPolicyRef(authorize(project, kind, req, crossModel));
        }
        check(!FAILOVER.equals(req.outcomeType()) || crossModel, "跨模型切换需要指定不同的授权模型");
        check(!SWITCH.equals(req.outcomeType()) || switched && !crossModel, "备用端点须使用同一模型");
        var window = window(row);
        String outcome = req.outcomeType();
        if (SANITIZED.equals(outcome)) {
            String copy = sanitize(original);
            check(!copy.equals(original), "原稿没有可转写的动作词");
            row.setSanitizedPromptCopy(copy);
        }
        boolean failed = !"SUCCESS".equals(outcome);
        if (failed && !SANITIZED.equals(outcome) && !BLOCKED.equals(outcome)) {
            if (crossModel) {
                outcome = FAILOVER;
            } else if (switched) {
                outcome = SWITCH;
            }
        }
        boolean open = window.size() >= 5 && window.subList(0, 5).stream()
                .noneMatch(item -> "SUCCESS".equals(item.getOutcomeType()))
                && window.getFirst().getCreatedAt().isAfter(LocalDateTime.now().minusSeconds(60));
        if (failed && (req.attemptNo() >= 3 || open && !switched && !crossModel)) {
            outcome = BLOCKED;
        }
        if (failed && !BLOCKED.equals(outcome)) {
            for (var key : retryTargets) {
                guard.checkWritable(project, key, false, false);
            }
        }
        row.setOutcomeType(outcome);
        window.addFirst(row);
        if (window.size() > 50) {
            window.removeLast();
        }
        row.setRollingSuccessRate(ratio(window, "SUCCESS"));
        row.setRollingP95Ms(window.stream().map(ProviderGatewayHealthAuditEntity::getLatencyMs)
                .sorted().toList().get((int) Math.ceil(.95 * window.size()) - 1));
        audits.insert(row);
        if (crossModel || switched || row.getSanitizedPromptCopy() != null) {
            events.publishEvent(project, null, Phase2bEventTypes.PROVIDER_GATEWAY_FAILOVER_OR_SANITIZED,
                    kind, req.targetId(), Map.of("auditId", row.getId(), "outcome", outcome,
                            "effectiveModel", req.effectiveModelCode(), "promptSha256", row.getOriginalPromptSha256()));
        }
        if (BLOCKED.equals(outcome)) {
            escalate(row, actor);
        }
        long delay = failed && !BLOCKED.equals(outcome) ? 500L << (req.attemptNo() - 1) : 0;
        return health(row, window, delay);
    }

    // 退避期间不持有连接。重新锁定并核对本次提交所依据的原稿、镜头和路由后，才消费授权。
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void approveRetry(ProviderGatewayHealthAuditEntity row, Gateway request, StoryboardItem video) {
        Long project = row.getProjectId();
        String kind = row.getTargetKind();
        Long target = row.getTargetId();
        var targets = TargetKinds.SHOT.equals(kind) ? parentsAndShot(guard.shot(project, target))
                : List.of(new TargetKey(kind, target));
        guard.lock(project, targets);
        requireOriginal(row);
        if (video != null) {
            if (!video.equals(guard.shot(project, target))) {
                throw conflict("SHOT_CHANGED", "重试镜头已变化，请重新提交");
            }
            authorize(project, kind, request, !request.primaryModelCode().equals(request.effectiveModelCode()));
        }
        for (var key : targets) {
            guard.checkWritable(project, key, false, true);
        }
    }

    String requireOriginal(ProviderGatewayHealthAuditEntity row) {
        String original = prompt(row.getProjectId(), row.getTargetKind(), row.getTargetId(), row.getModality());
        if (!row.getOriginalPromptSha256().equals(sha256(original))) {
            throw conflict("PROMPT_CHANGED", "原稿已变化，请重新提交");
        }
        return original;
    }

    private String authorize(Long project, String kind, Gateway req, boolean crossModel) {
        if (TargetKinds.SHOT.equals(kind) && "TTS".equals(req.modality()) && req.retryModelId() != null) {
            // 真正下单前按原单、模型版本和声线校验试听授权。
            return "tts-audition:" + req.retryModelId();
        }
        if (TargetKinds.SHOT.equals(kind) && "VIDEO".equals(req.modality())) {
            var plan = plans.selectByProjectAndShotForUpdate(project, req.targetId());
            // 已有镜头路由时，不能把非授权模型同时填写为首选和实际模型来绕过白名单。
            if (!crossModel && (plan == null ? "H3".equals(req.primaryModelCode())
                    : req.primaryModelCode().equals(plan.getSelectedModelCode()))) {
                return null;
            }
            if (plan != null && ModelTierCapabilityRouterService.VALID_TIERS.contains(plan.getShotTier())
                    && req.primaryModelCode().equals(plan.getSelectedModelCode()) && plan.getFallbackChainJson() != null) {
                var whitelist = json.read(plan.getFallbackChainJson(), new TypeReference<List<String>>() {});
                if (whitelist.contains(req.effectiveModelCode())) {
                    return "shot-tier:" + plan.getId() + ":" + plan.getShotTier();
                }
            }
        }
        throw new SupervisionException(403, "UNAUTHORIZED_MODEL_FAILOVER",
                "未授权该模型，请先配置镜头分级路由", Map.of());
    }

    String prompt(Long project, String kind, Long target, String modality) {
        String source;
        if (TargetKinds.ASSET.equals(kind)) {
            source = guard.asset(project, target).getAiPrompt();
            check("IMAGE".equals(modality), "资产仅支持图像通道");
        } else {
            check(TargetKinds.SHOT.equals(kind), "通道目标仅支持资产或镜头");
            var shot = guard.shot(project, target);
            source = switch (modality) {
                case "VIDEO" -> shot.getVideoPrompt();
                case "TTS" -> shot.getDialogue();
                default -> shot.getFirstFramePrompt();
            };
        }
        check(source != null && !source.isBlank(), "请先填写目标原稿");
        return source;
    }

    private void escalate(ProviderGatewayHealthAuditEntity row, Long actor) {
        String title = "生成通道重试已暂停";
        var pending = decisions.list(row.getProjectId(), "PENDING", "EXCEPTION_ESCALATION");
        if (pending.stream().noneMatch(d -> title.equals(d.title()) && row.getTargetKind().equals(d.targetKind())
                && row.getTargetId().equals(d.targetId()) && row.getModality().equals(d.evidence().get("modality")))) {
            decisions.submit(row.getProjectId(), new DecisionInboxService.SubmitDecisionRequest(
                    "EXCEPTION_ESCALATION", "REWORK_LIMIT", title, "请核对生成通道与提示词",
                    row.getTargetKind(), row.getTargetId(), null, Map.of("auditId", row.getId(),
                    "modality", row.getModality()), "AGENT", null, false), actor);
        }
    }

    List<Health> latest(Long project) {
        var channels = new LinkedHashMap<String, ProviderGatewayHealthAuditEntity>();
        for (var row : audits.selectList(Wrappers.<ProviderGatewayHealthAuditEntity>lambdaQuery()
                .eq(ProviderGatewayHealthAuditEntity::getProjectId, project)
                .orderByDesc(ProviderGatewayHealthAuditEntity::getId).last("LIMIT 200"))) {
            channels.putIfAbsent(row.getModality() + ":" + row.getPrimaryProviderCode(), row);
        }
        return channels.values().stream().map(row -> health(row, window(row), 0)).toList();
    }

    private List<ProviderGatewayHealthAuditEntity> window(ProviderGatewayHealthAuditEntity row) {
        return new ArrayList<>(audits.selectList(Wrappers.<ProviderGatewayHealthAuditEntity>lambdaQuery()
                .eq(ProviderGatewayHealthAuditEntity::getProjectId, row.getProjectId())
                .eq(ProviderGatewayHealthAuditEntity::getModality, row.getModality())
                .eq(ProviderGatewayHealthAuditEntity::getPrimaryProviderCode, row.getPrimaryProviderCode())
                .orderByDesc(ProviderGatewayHealthAuditEntity::getId).last("LIMIT 50")));
    }

    private Health health(ProviderGatewayHealthAuditEntity row, List<ProviderGatewayHealthAuditEntity> window, long delay) {
        return new Health(row, ratio(window, "RATE_LIMITED_429"), ratio(window, SANITIZED), delay, null);
    }

    private static double ratio(List<ProviderGatewayHealthAuditEntity> window, String outcome) {
        return (double) window.stream().filter(r -> outcome.equals(r.getOutcomeType())).count() / window.size();
    }

    static String sanitize(String original) {
        return original.replace("挥剑斩击", "剑气光弧迸射").replace("吐血", "朱红剑意激荡").replace("刺杀", "寒芒突进");
    }

    static String sha256(String original) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(original.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}

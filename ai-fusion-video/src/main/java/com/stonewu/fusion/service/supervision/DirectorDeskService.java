package com.stonewu.fusion.service.supervision;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.MissingNode;
import com.stonewu.fusion.service.supervision.kernel.EpisodeScheduleCircuitBreakerService.Forecast;
import com.stonewu.fusion.entity.supervision.DecisionInboxEntity;
import com.stonewu.fusion.entity.supervision.OverrideAuthorizationEntity;
import com.stonewu.fusion.entity.supervision.director.RepresentativeTrial;
import com.stonewu.fusion.entity.supervision.phase2b.ProductionRunEntity;
import com.stonewu.fusion.entity.supervision.phase5b.EpisodeAttentionTriageEntity;
import com.stonewu.fusion.mapper.supervision.DecisionInboxMapper;
import com.stonewu.fusion.mapper.supervision.OverrideAuthorizationMapper;
import com.stonewu.fusion.mapper.supervision.director.RepresentativeTrialMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.EventConsumerCursorMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.ProductionRunMapper;
import com.stonewu.fusion.mapper.supervision.phase5b.EpisodeAttentionTriageMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.kernel.RunEpochService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class DirectorDeskService {
    private final ProductionRunMapper runs;
    private final RunEpochService epochs;
    private final ReshootPlanService reshoots;
    private final EventConsumerCursorMapper cursors;
    private final DecisionInboxMapper decisions;
    private final RepresentativeTrialMapper trials;
    private final CritiqueRulePromotionService rules;
    private final GroupedSignOffService groups;
    private final EpisodeAttentionTriageMapper triages;
    private final OverrideAuthorizationMapper grants;
    private final CanvasJson json;
    private final OrcaApprovalBridge bridge;

    public record Progress(Long runId, Long runEpoch, String status, ReshootPlanService.Money budget,
                           LocalDateTime projectedCompletionAt, Map<String, LocalDateTime> latestStartAt,
                           Boolean deadlineBreach, String latestEventCursor) {
    }

    // 老记录的附加证据可能缺失或格式损坏。只在展示层视为未知，不向审批链补造证据。
    private JsonNode historical(String raw) {
        if (raw == null || raw.isBlank()) {
            return MissingNode.getInstance();
        }
        try {
            return json.read(raw, JsonNode.class);
        } catch (IllegalStateException | IllegalArgumentException malformed) {
            return MissingNode.getInstance();
        }
    }

    private Forecast forecast(long project, ProductionRunEntity run) {
        if (run == null || !historical(run.getScheduleJson()).isObject()) {
            return null;
        }
        try {
            return epochs.forecast(project, run.getId());
        } catch (IllegalStateException | IllegalArgumentException malformed) {
            return null;
        } catch (SupervisionException invalid) {
            if (!"INVALID_ARGUMENT".equals(invalid.getErrorCode())) {
                throw invalid;
            }
            return null;
        }
    }

    public Progress progress(long project, Long runId) {
        var run = runs.selectOne(Wrappers.<ProductionRunEntity>lambdaQuery()
                .eq(ProductionRunEntity::getProjectId, project).eq(runId != null, ProductionRunEntity::getId, runId)
                .orderByDesc(ProductionRunEntity::getId).last("LIMIT 1"));
        if (runId != null && run == null) {
            throw SupervisionException.notFound("运行不存在");
        }
        var forecast = forecast(project, run);
        return new Progress(run == null ? null : run.getId(), run == null ? null : RunEpochService.epoch(run),
                run == null ? null : run.getStatus(), reshoots.totals(project),
                forecast == null ? null : forecast.completion(), forecast == null ? Map.of() : forecast.latestStartAt(),
                forecast == null ? null : forecast.breach(), Long.toString(cursors.latest(project)));
    }

    public record Link(Long decisionId, Integer decisionVersion, String title, String targetKind, Long targetId,
                       Integer targetVersion, String dependencyDigest, String recommendedTab, Long sessionId,
                       String orcaStatus, Integer requestedBudgetUnits) {
    }

    public record Card(String causeGroupKey, List<Link> items) {
    }

    public List<Card> decisions(long project) {
        var cards = new LinkedHashMap<String, List<Link>>();
        var pending = decisions.selectList(Wrappers.<DecisionInboxEntity>lambdaQuery()
                .eq(DecisionInboxEntity::getProjectId, project).eq(DecisionInboxEntity::getStatus, "PENDING")
                .orderByAsc(DecisionInboxEntity::getId));
        var states = bridge.deliveryStates(project, pending);
        for (var row : pending) {
            var data = historical(row.getEvidenceJson());
            var category = row.getCategory();
            String key = data.path("runId").asText(data.path("faultCode").asText(
                    data.path("upstreamDigest").asText(row.getDependencyDigest())));
            String cause = category + ":" + (key == null || key.isBlank() ? "decision-" + row.getId() : key);
            long sessionId = data.path("sessionId").asLong();
            Long session = "TOURNAMENT_SELECTION".equals(category) && sessionId > 0 ? sessionId : null;
            cards.computeIfAbsent(cause, k -> new ArrayList<>()).add(new Link(row.getId(), row.getVersion(),
                    OverrideRedaction.clean(row.getTitle()), row.getTargetKind() == null ? "project" : row.getTargetKind(),
                    row.getTargetId() == null ? project : row.getTargetId(), row.getTargetVersion(),
                    row.getDependencyDigest(), session == null ? "decisions" : "review", session,
                    states.get(row.getId()), row.getRequestedBudgetUnits()));
        }
        for (var rule : rules.list(project, "DRAFT_REPLAYED")) {
            var key = "RULE:" + rule.getSourceKind() + ":" + rule.getSourceId();
            cards.computeIfAbsent(key, k -> new ArrayList<>()).add(new Link(null, null, "审阅规则回放",
                    "rule", rule.getId(), rule.getVersion(), rules.replayDigest(project, rule.getId()),
                    "decisions", null, null, null));
        }
        for (var trial : trials.selectList(Wrappers.<RepresentativeTrial>lambdaQuery()
                .eq(RepresentativeTrial::getProjectId, project).eq(RepresentativeTrial::getStatus, "SELECTED"))) {
            cards.computeIfAbsent("TRIAL:" + trial.getScopeDigest(), k -> new ArrayList<>()).add(
                    new Link(null, null, "确认代表镜", "shot", trial.getShotId(), trial.getTargetVersion(),
                            trial.getDependencyDigest(), "review", trial.getSessionId(), null, null));
        }
        return cards.entrySet().stream().map(e -> new Card(e.getKey(), e.getValue())).toList();
    }

    public record Grant(String targetKind, Long targetId, Integer targetVersion, String allowedAction,
                        LocalDateTime expiresAt, String status) {
    }

    public record Colors(int green, int amber, int red, boolean greenSigned) {
    }

    public record Review(List<GroupedSignOffService.Group> groups, Colors triage, List<Long> sessionIds,
                         List<Grant> overrides) {
    }

    private String grantStatus(OverrideAuthorizationEntity grant) {
        if (grant.getConsumedAt() != null || Integer.valueOf(0).equals(grant.getRemainingUses())) {
            return "CONSUMED";
        }
        if (grant.getApproverPrincipal() == null || grant.getApproverPrincipal() <= 0
                || !grant.getApproverPrincipal().equals(grant.getGrantedBy())
                || grant.getAllowedAction() == null || !TargetGovernanceService.OVERRIDE_ACTIONS.contains(grant.getAllowedAction())
                || grant.getTargetKind() == null || !TargetKinds.ALL.contains(grant.getTargetKind()) || grant.getTargetId() == null || grant.getTargetId() <= 0
                || grant.getTargetVersion() == null || grant.getTargetVersion() < 0
                || grant.getLockVersion() == null || grant.getLockVersion() < 0
                || !Integer.valueOf(1).equals(grant.getRemainingUses())
                || grant.getExpiresAt() == null || !grant.getExpiresAt().isAfter(LocalDateTime.now())) {
            return "EXPIRED";
        }
        return "AVAILABLE";
    }

    private Colors colors(EpisodeAttentionTriageEntity row) {
        var green = historical(row.getGreenShotIdsJson());
        var amber = historical(row.getAmberShotIdsJson());
        var red = historical(row.getRedShotIdsJson());
        if (!green.isArray() || !amber.isArray() || !red.isArray() || row.getGreenBatchSignedOff() == null) {
            return null;
        }
        return new Colors(green.size(), amber.size(), red.size(), row.getGreenBatchSignedOff() == 1);
    }

    public Review review(long project, long episode) {
        var preview = groups.preview(project, episode);
        var row = triages.selectOne(Wrappers.<EpisodeAttentionTriageEntity>lambdaQuery()
                .eq(EpisodeAttentionTriageEntity::getProjectId, project)
                .eq(EpisodeAttentionTriageEntity::getEpisodeId, episode));
        var colors = row == null ? null : colors(row);
        var sessions = trials.selectList(Wrappers.<RepresentativeTrial>lambdaQuery()
                .eq(RepresentativeTrial::getProjectId, project).orderByDesc(RepresentativeTrial::getId))
                .stream().map(RepresentativeTrial::getSessionId).toList();
        var overrides = grants.selectList(Wrappers.<OverrideAuthorizationEntity>lambdaQuery()
                .select(OverrideAuthorizationEntity.class, field -> !Set.of("authToken", "reason").contains(field.getProperty()))
                .eq(OverrideAuthorizationEntity::getProjectId, project).eq(OverrideAuthorizationEntity::getGrantMode, "SINGLE_USE")
                .orderByDesc(OverrideAuthorizationEntity::getId).last("LIMIT 100")).stream()
                .map(g -> new Grant(g.getTargetKind(), g.getTargetId(), g.getTargetVersion(), g.getAllowedAction(),
                        g.getExpiresAt(), grantStatus(g))).toList();
        return new Review(preview, colors, sessions, overrides);
    }
}

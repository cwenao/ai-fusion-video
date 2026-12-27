package com.stonewu.fusion.service.supervision;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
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

    public record Progress(Long runId, Long runEpoch, String status, ReshootPlanService.Money budget,
                           LocalDateTime projectedCompletionAt, Map<String, LocalDateTime> latestStartAt,
                           Boolean deadlineBreach, String latestEventCursor) {
    }

    public Progress progress(long project, Long runId) {
        var run = runs.selectOne(Wrappers.<ProductionRunEntity>lambdaQuery()
                .eq(ProductionRunEntity::getProjectId, project).eq(runId != null, ProductionRunEntity::getId, runId)
                .orderByDesc(ProductionRunEntity::getId).last("LIMIT 1"));
        if (runId != null && run == null) {
            throw SupervisionException.notFound("运行不存在");
        }
        var forecast = run == null || run.getScheduleJson() == null ? null : epochs.forecast(project, run.getId());
        return new Progress(run == null ? null : run.getId(), run == null ? null : RunEpochService.epoch(run),
                run == null ? null : run.getStatus(), reshoots.totals(project),
                forecast == null ? null : forecast.completion(), forecast == null ? Map.of() : forecast.latestStartAt(),
                forecast == null ? null : forecast.breach(), Long.toString(cursors.latest(project)));
    }

    public record Link(Long decisionId, Integer decisionVersion, String title, String targetKind, Long targetId,
                       Integer targetVersion, String dependencyDigest, String recommendedTab, Long sessionId) {
    }

    public record Card(String causeGroupKey, List<Link> items) {
    }

    public List<Card> decisions(long project) {
        var cards = new LinkedHashMap<String, List<Link>>();
        for (var row : decisions.selectList(Wrappers.<DecisionInboxEntity>lambdaQuery()
                .eq(DecisionInboxEntity::getProjectId, project).eq(DecisionInboxEntity::getStatus, "PENDING")
                .orderByAsc(DecisionInboxEntity::getId))) {
            var data = json.read(row.getEvidenceJson(), JsonNode.class);
            var category = row.getCategory();
            var cause = category + ":" + data.path("runId").asText(data.path("faultCode").asText(
                    data.path("upstreamDigest").asText(row.getDependencyDigest())));
            Long session = "TOURNAMENT_SELECTION".equals(category) ? data.path("sessionId").asLong() : null;
            cards.computeIfAbsent(cause, k -> new ArrayList<>()).add(new Link(row.getId(), row.getVersion(),
                    OverrideRedaction.clean(row.getTitle()), row.getTargetKind() == null ? "project" : row.getTargetKind(),
                    row.getTargetId() == null ? project : row.getTargetId(), row.getTargetVersion(),
                    row.getDependencyDigest(), session == null ? "decisions" : "review", session));
        }
        for (var rule : rules.list(project, "DRAFT_REPLAYED")) {
            var key = "RULE:" + rule.getSourceKind() + ":" + rule.getSourceId();
            cards.computeIfAbsent(key, k -> new ArrayList<>()).add(new Link(null, null, "审阅规则回放",
                    "rule", rule.getId(), rule.getVersion(), rules.get(project, rule.getId()).replayDigest(),
                    "decisions", null));
        }
        for (var trial : trials.selectList(Wrappers.<RepresentativeTrial>lambdaQuery()
                .eq(RepresentativeTrial::getProjectId, project).eq(RepresentativeTrial::getStatus, "SELECTED"))) {
            cards.computeIfAbsent("TRIAL:" + trial.getScopeDigest(), k -> new ArrayList<>()).add(
                    new Link(null, null, "确认代表镜", "shot", trial.getShotId(), trial.getTargetVersion(),
                            trial.getDependencyDigest(), "review", trial.getSessionId()));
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

    public Review review(long project, long episode) {
        var preview = groups.preview(project, episode);
        var row = triages.selectOne(Wrappers.<EpisodeAttentionTriageEntity>lambdaQuery()
                .eq(EpisodeAttentionTriageEntity::getProjectId, project)
                .eq(EpisodeAttentionTriageEntity::getEpisodeId, episode));
        var colors = row == null ? null : new Colors(json.read(row.getGreenShotIdsJson(), JsonNode.class).size(),
                json.read(row.getAmberShotIdsJson(), JsonNode.class).size(),
                json.read(row.getRedShotIdsJson(), JsonNode.class).size(), row.getGreenBatchSignedOff() == 1);
        var sessions = trials.selectList(Wrappers.<RepresentativeTrial>lambdaQuery()
                .eq(RepresentativeTrial::getProjectId, project).orderByDesc(RepresentativeTrial::getId))
                .stream().map(RepresentativeTrial::getSessionId).toList();
        var overrides = grants.selectList(Wrappers.<OverrideAuthorizationEntity>lambdaQuery()
                .select(OverrideAuthorizationEntity.class, field -> !Set.of("authToken", "reason").contains(field.getProperty()))
                .eq(OverrideAuthorizationEntity::getProjectId, project).eq(OverrideAuthorizationEntity::getGrantMode, "SINGLE_USE")
                .orderByDesc(OverrideAuthorizationEntity::getId).last("LIMIT 100")).stream()
                .map(g -> new Grant(g.getTargetKind(), g.getTargetId(), g.getTargetVersion(), g.getAllowedAction(),
                        g.getExpiresAt(), g.getRemainingUses() == 0 ? "CONSUMED"
                        : g.getExpiresAt().isAfter(LocalDateTime.now()) ? "AVAILABLE" : "EXPIRED")).toList();
        return new Review(preview, colors, sessions, overrides);
    }
}

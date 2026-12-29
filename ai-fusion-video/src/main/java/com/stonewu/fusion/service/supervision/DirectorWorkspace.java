package com.stonewu.fusion.service.supervision;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.dto.supervision.phase5b.Phase5b.Overview;
import com.stonewu.fusion.entity.supervision.SelfHealCandidate;
import com.stonewu.fusion.mapper.supervision.SelfHealCandidateMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.supervision.phase5b.StudioIpVaultAndCanonHandoverService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import java.util.*;

@Service
@RequiredArgsConstructor
public class DirectorWorkspace {
    private final DirectorDeskService desk;
    private final CritiqueRulePromotionService rules;
    private final StudioIpVaultAndCanonHandoverService studio;
    private final SelfHealCandidateMapper candidates;
    private final CanvasJson json;

    public record Bootstrap(DirectorDeskService.Progress progress, List<DirectorDeskService.Card> cards,
                            Overview overview, Long episode, DirectorDeskService.Review review, List<?> rules) {
    }

    public Bootstrap load(long project, Long selected, Long run, String group, Long target, String kind,
                          boolean auto, CanvasActor actor) {
        var overview = studio.overview(project, selected, actor);
        var progress = desk.progress(project, run);
        var cards = desk.decisions(project, progress.slackSeconds());
        var allRules = rules.list(project, null);
        Long first = selected;
        if (first == null && !overview.episodes().isEmpty()) {
            first = overview.episodes().getFirst().id();
        }
        if (first == null) {
            return new Bootstrap(progress, cards, overview, null, null, allRules);
        }
        var initial = desk.review(project, first);
        boolean locate = group != null || target != null;
        if (selected == null && (locate || auto && cards.isEmpty())) {
            for (var ep : overview.episodes()) {
                var review = ep.id() == first ? initial : desk.review(project, ep.id());
                var colors = review.triage();
                var pending = !review.groups().isEmpty() || colors != null && (colors.red() > 0
                        || colors.amber() > 0 || colors.green() > 0 && !colors.greenSigned());
                if (locate ? review.groups().stream().anyMatch(g -> (group == null || g.groupKey().equals(group))
                        && (target == null || g.shots().stream().anyMatch(s -> target.equals(s.targetId())))) : pending) {
                    first = ep.id();
                    initial = review;
                    break;
                }
                if (target != null && colors != null && colors.red() > 0) {
                    var detail = studio.overview(project, ep.id(), actor);
                    if (detail.redlineProtection().targetsByShot().values().stream().flatMap(List::stream)
                            .anyMatch(t -> t.targetKind().equals(kind) && t.targetId() == target)) {
                        return new Bootstrap(progress, cards, detail, ep.id(), review, allRules);
                    }
                }
            }
        }
        return new Bootstrap(progress, cards, selected == null ? studio.overview(project, first, actor) : overview,
                first, initial, allRules);
    }

    public record Round(Long id, Integer attempt, Integer shotVersion, String faultCode, JsonNode strategy,
                        JsonNode comparison, String evidenceGrade, String status, int costUnits, int cumulativeUnits,
                        long timecodeStartMs, long timecodeEndMs, JsonNode region, Long decisionId) {
    }

    public List<Round> history(long project, String key) {
        if (!key.matches("(shot:)?[1-9][0-9]{0,17}")) {
            throw SupervisionException.invalid("请提供镜头编号");
        }
        long shot = Long.parseLong(key.substring(key.indexOf(':') + 1));
        // 当前自愈渲染仅使用本地滤镜，没有商单预占。复验结果保留前后帧与左右邻镜检查。
        return candidates.selectList(Wrappers.<SelfHealCandidate>lambdaQuery()
                .eq(SelfHealCandidate::getProjectId, project).eq(SelfHealCandidate::getShotId, shot)
                .orderByAsc(SelfHealCandidate::getId)).stream()
                .map(row -> new Round(row.getId(), row.getAttempt(), row.getShotVersion(), row.getFaultCode(),
                        json.read(row.getAllowedJson(), JsonNode.class), json.read(row.getComparisonJson(), JsonNode.class),
                        row.getEvidenceGrade(), row.getStatus(), 0, 0, row.getTimecodeStartMs(), row.getTimecodeEndMs(),
                        json.read(row.getRegionJson(), JsonNode.class), row.getDecisionId())).toList();
    }
}

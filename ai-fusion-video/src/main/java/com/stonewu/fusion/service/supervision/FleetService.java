package com.stonewu.fusion.service.supervision;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.project.Project;
import com.stonewu.fusion.entity.supervision.GlobalBudgetPolicy;
import com.stonewu.fusion.mapper.project.ProjectMapper;
import com.stonewu.fusion.mapper.supervision.GlobalBudgetPolicyMapper;
import com.stonewu.fusion.service.canvas.CanvasAccessPolicy;
import com.stonewu.fusion.service.canvas.CanvasActorResolver;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
import java.util.*;

@Service
@RequiredArgsConstructor
public class FleetService {
    private final FleetAuthority authority;
    private final CanvasActorResolver actors;
    private final CanvasAccessPolicy access;
    private final ProjectMapper projects;
    private final GlobalBudgetPolicyMapper policy;
    private final BudgetObservabilityService budgets;
    private final ChargeLedgerService charges;
    private final DirectorDeskService desk;

    public record Limit(long maxUnits) {
    }

    public record Pool(Long maxUnits, long consumedUnits, boolean stopped) {
    }

    public record Production(long projectId, String name, Pool budget, Long slackSeconds, String status) {
    }

    public record ExceptionItem(long projectId, String projectName, DirectorDeskService.Link decision, String deepLink) {
    }

    public record Group(String causeGroupKey, int count, DecisionRisk risk, List<ExceptionItem> items) {
    }

    public record Overview(Pool globalBudget, List<Production> projects, List<Group> groups) {
    }

    @Transactional
    public void configure(Limit request) {
        long actor = authority.requireAdmin();
        policy.beginConfiguration();
        if (request.maxUnits() < 0) {
            throw SupervisionException.invalid("请输入非负点数");
        }
        var row = new GlobalBudgetPolicy();
        row.setId(1L);
        row.setMaxUnits(request.maxUnits());
        row.setCommittedUnits(policy.committed());
        if (row.getCommittedUnits() > request.maxUnits()) {
            throw SupervisionException.invalid("请先回收未用划拨额度或提高全局上限");
        }
        row.setUpdatedAt(LocalDateTime.now());
        row.setUpdatedBy(actor);
        policy.insertOrUpdate(row);
    }

    private Pool global() {
        if (!authority.administrator()) {
            return null;
        }
        var row = policy.selectById(1L);
        long used = policy.consumed();
        return new Pool(row == null ? null : row.getMaxUnits(), used, row != null && used >= row.getMaxUnits());
    }

    @Transactional(readOnly = true)
    public Overview overview() {
        var allowed = access.readableProjects(actors.current());
        var active = allowed.isEmpty() ? List.<Project>of() : projects.selectList(Wrappers.<Project>lambdaQuery()
                .in(Project::getId, allowed).in(Project::getStatus, 0, 1).orderByAsc(Project::getName));
        var productions = new ArrayList<Production>();
        var groups = new LinkedHashMap<String, List<ExceptionItem>>();
        for (var project : active) {
            long id = project.getId();
            var progress = desk.progress(id, null);
            var budget = budgets.snapshot(id);
            productions.add(new Production(id, project.getName(), new Pool((long) budget.maxComputeUnits(),
                    budget.consumedUnits(), budget.remainingUnits() <= 0 || progress.budget().frozenCount() > 0),
                    progress.slackSeconds(), progress.status()));
            for (var card : desk.decisions(id, progress.slackSeconds())) {
                for (var item : card.items()) {
                    var link = "/projects/" + id + "/supervision?task=" + ("review".equals(item.recommendedTab())
                            ? "review" : "decide") + "&targetKind=" + item.targetKind() + "&targetId=" + item.targetId();
                    if (item.decisionId() != null) {
                        link += "&decisionId=" + item.decisionId();
                    }
                    if (item.sessionId() != null) {
                        link += "&sessionId=" + item.sessionId();
                    }
                    groups.computeIfAbsent(card.causeGroupKey(), k -> new ArrayList<>())
                            .add(new ExceptionItem(id, project.getName(), item, link));
                }
            }
        }
        var sorted = groups.entrySet().stream().map(entry -> {
            var items = entry.getValue();
            items.sort(Comparator.comparing(i -> i.decision().risk(), DecisionRisk.ORDER));
            var risks = items.stream().map(i -> i.decision().risk()).toList();
            return new Group(entry.getKey(), items.size(), new DecisionRisk(risks.getFirst().tier(),
                    risks.stream().mapToLong(DecisionRisk::costImpact).sum(),
                    risks.stream().mapToInt(DecisionRisk::affectedCount).sum(),
                    risks.stream().map(DecisionRisk::slackSeconds).filter(Objects::nonNull).min(Long::compare).orElse(null)), items);
        }).sorted(Comparator.comparing(Group::risk, DecisionRisk.ORDER)).toList();
        return new Overview(global(), productions, sorted);
    }
}

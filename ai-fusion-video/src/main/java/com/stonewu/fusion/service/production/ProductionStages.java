package com.stonewu.fusion.service.production;

import com.stonewu.fusion.mapper.production.ProductionEntryMapper.TaskQuery;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.entity.production.ProductionEntry;
import com.stonewu.fusion.mapper.resource.ResourceReadMapper;
import com.stonewu.fusion.service.canvas.CanvasAccessPolicy;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.editor.EditorProtocol.Scope;
import com.stonewu.fusion.service.production.ProductionProtocol.Assignment;
import com.stonewu.fusion.service.production.ProductionProtocol.Version;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.ZoneOffset;
import java.util.*;

import static com.stonewu.fusion.service.canvas.model.CanvasValueType.*;
import static com.stonewu.fusion.service.editor.EditorProtocol.*;
import static com.stonewu.fusion.service.production.ProductionProtocol.positiveId;
import static com.stonewu.fusion.service.production.ProductionStore.sequence;
import static com.stonewu.fusion.service.production.StageBaselines.ORDER;
import static com.stonewu.fusion.service.production.StageBaselines.SOURCES;

/** 首次指派全剧剧本开启逐级评审。审核快照与历史只追加，工序批准没有任何授权或提交副作用。 */
@Component
@RequiredArgsConstructor
public class ProductionStages {
    static final String KIND = "WORK_STAGE";
    private static final String SUBJECT = "SCRIPT|ART|BOARD|(?:PLAN|EDIT|DELIVERY)_[1-9][0-9]{0,18}";
    private final StageBaselines baselines;
    private final ProductionStore db;
    private final ResourceReadMapper resources;
    private final CanvasAccessPolicy access;

    public record Action(@NotNull @Pattern(regexp = SUBJECT) String subject, @NotNull @PositiveOrZero Integer expected,
                         @NotNull @Pattern(regexp = "ASSIGN|SUBMIT|RETURN|APPROVE|RELEASE|WITHDRAW") String action,
                         @Valid Assignment assignment, @Pattern(regexp = SHA) String digest,
                         @Pattern(regexp = "[0-9a-f-]{36}") String planId, @NotBlank @Size(max = 2000) String reason) {
    }

    record Target(String upstream, Map<String, List<Version>> refs, String entryId, String digest) {
    }

    record Step(Assignment assignment, int cycle, int returns, String action, String reason, Target target) {
    }

    private ProductionEntry head(Scope s, String subject) {
        return baselines.head(s.project(), subject);
    }

    private Step step(ProductionEntry row) {
        return db.read(row, Step.class);
    }

    String board(Scope s) {
        return baselines.require(s.project(), "BOARD");
    }

    private Target entry(ProductionEntry row, String upstream) {
        return new Target(upstream, Map.of(), row.getId(), row.getDigest());
    }

    private void subject(Scope s, String value) {
        if (!value.matches(SUBJECT)) {
            throw invalid("请选择制作工序");
        }
        if (!SOURCES.containsKey(value)) {
            var type = value.startsWith("PLAN_") ? STORYBOARD_SCENE : STORYBOARD_EPISODE;
            var header = resources.header(type, positiveId(value.substring(value.indexOf('_') + 1)), false, false, false);
            if (header == null || !Objects.equals(header.projectId(), s.project())) {
                throw denied();
            }
        }
    }

    private ObjectNode view(Scope s, ProductionEntry row) {
        var item = step(row);
        var data = db.json.object(item);
        String user = Long.toString(s.user());
        return data.put("version", row.getSequenceNo()).put("state", row.getStateCode())
                .put("actorId", row.getActorId().toString()).put("at", row.getCreatedAt().toInstant(ZoneOffset.UTC).toString())
                .put("assignedToMe", user.equals(item.assignment().assigneeId()))
                .put("reviewByMe", user.equals(item.assignment().reviewerId()));
    }

    private ObjectNode card(Scope s, String key, ProductionEntry row, boolean blocked) {
        var data = db.json.object(Map.of("subject", key, "blocked", blocked));
        if (row != null) {
            data.set("step", view(s, row));
        }
        return data;
    }

    public Object desk(Scope s, String scene, String episode) {
        db.access.project(s, false);
        boolean enabled = head(s, "SCRIPT") != null;
        var cards = new ArrayList<Object>();
        String upstream = null;
        boolean blocked = false;
        for (String key : ORDER) {
            var row = head(s, key);
            var card = card(s, key, row, blocked);
            var current = baselines.snapshot(s.project(), key, upstream);
            card.set("current", db.json.object(current));
            boolean stale = row != null && step(row).target() != null && !current.equals(step(row).target());
            cards.add(card.put("stale", stale).put("ready", baselines.ready(key, current)));
            blocked |= stale || row == null || !row.getStateCode().equals("APPROVED");
            upstream = blocked ? null : row.getId();
        }
        if (enabled && scene != null) {
            String key = "PLAN_" + scene;
            subject(s, key);
            var row = head(s, key);
            var card = card(s, key, row, blocked);
            if (row != null && step(row).target() != null) {
                var target = step(row).target();
                var plan = db.get(s, "PLAN", target.entryId());
                var body = db.read(plan, ProductionPlans.Frozen.class);
                card.set("plan", db.json.object(body));
                card.put("stale", !Objects.equals(target.upstream(), upstream)
                        || !plan.getStateCode().equals("PREVIEW") || !plan.getExpiresAt().isAfter(now()));
            }
            cards.add(card);
        }
        if (enabled && episode != null) {
            for (String phase : List.of("EDIT_", "DELIVERY_")) {
                String key = phase + episode;
                subject(s, key);
                cards.add(card(s, key, head(s, key), blocked));
            }
        }
        return Map.of("enabled", enabled, "items", cards);
    }

    public Object tasks(Scope s, TaskQuery query, String after) {
        boolean team = "TEAM".equals(query.mode());
        boolean review = "REVIEW".equals(query.mode());
        if (!Set.of("OWNER", "REVIEW", "PAUSED", "TEAM").contains(query.mode())
                || query.across() && (team || query.mode().equals("PAUSED"))
                || !query.phase().matches("SCRIPT|ART|BOARD|PLAN|SHOT|EDIT|DELIVERY|")
                || !query.block().matches("FROZEN|RETURNED|PAUSED|MISSING|UPSTREAM|")
                || query.episode() != null && query.episode() < 1 || query.scene().length() > 32
                || !after.isEmpty() && !after.matches((query.across() ? "[1-9][0-9]{0,18}:" : "")
                        + "(?:SCRIPT|ART|BOARD|(?:PLAN|SHOT|EDIT|DELIVERY)_[1-9][0-9]{0,18})")) {
            throw invalid("请核对待办范围和分页位置");
        }
        if (team) {
            access.requireProjectManager(s.project(), s.actor());
        }
        var projects = db.access.taskProjects(s, query.across(), team || review);
        int separator = after.indexOf(':');
        long from = separator < 0 ? 0 : positiveId(after.substring(0, separator));
        var rows = db.entries.tasks(projects, Long.toString(s.user()), query, from, after.substring(separator + 1));
        return Map.of("items", rows.stream().limit(20).toList(), "hasMore", rows.size() > 20);
    }

    public Object history(Scope s, String key, int before) {
        db.access.project(s, false);
        if (before < 1 || !key.matches(SUBJECT)) {
            throw invalid("请核对工序及版本");
        }
        var rows = db.entries.stageHistory(s.project(), key, before);
        return Map.of("items", rows.stream().limit(10).map(row -> view(s, row)).toList(), "hasMore", rows.size() > 10);
    }

    private Object append(Scope s, String key, String state, Step step) {
        var row = db.insert(db.draft(s, KIND, key, state, step));
        return Map.of("id", row.getId(), "revision", row.getSequenceNo(), "state", state);
    }

    private Target target(Scope s, Action input, Step previous) {
        String key = input.subject();
        Target target;
        if (SOURCES.containsKey(key)) {
            int index = ORDER.indexOf(key);
            target = baselines.snapshot(s.project(), key, index == 0 ? null : baselines.approved(s.project(), ORDER.get(index - 1)));
            if (!baselines.ready(key, target)) {
                throw invalid("请先补齐本工序的制作内容");
            }
        } else {
            String upstream = baselines.approved(s.project(), "BOARD");
            String id = input.action().equals("SUBMIT") ? input.planId() : previous.target().entryId();
            if (id == null) {
                throw invalid("请选择本场预检计划");
            }
            var plan = db.get(s, "PLAN", id);
            if (!key.equals("PLAN_" + plan.getSubjectId()) || !plan.getStateCode().equals("PREVIEW")
                    || !plan.getActorId().toString().equals(previous.assignment().assigneeId())
                    || !Objects.equals(plan.getTeamId(), s.actor().teamId())
                    || !plan.getExpiresAt().isAfter(now()) || !plan.getProjectEpoch().equals(db.access.project(s, true).getEpoch())
                    || !upstream.equals(db.read(plan, ProductionPlans.Frozen.class).boardApproval())) {
                throw conflict("请由负责人重新预检本场计划");
            }
            target = entry(plan, upstream);
        }
        if (!target.digest().equals(input.digest())) {
            throw conflict("送审版本已变化，请刷新核对");
        }
        return target;
    }

    public Object execute(Scope s, Action input) {
        boolean byOwner = Set.of("SUBMIT", "WITHDRAW").contains(input.action());
        return db.commands.write(s, "stage.change", input, () -> {
            if (byOwner) {
                db.access.project(s, true);
            } else {
                db.access.manager(s);
            }
        }, () -> {
            String key = input.subject();
            subject(s, key);
            var row = head(s, key);
            if (sequence(row) != input.expected()) {
                throw conflict("工序进度已变化，请重新核对");
            }
            String action = input.action();
            boolean assign = action.equals("ASSIGN");
            boolean plan = key.startsWith("PLAN_");
            boolean send = action.equals("SUBMIT");
            boolean decide = Set.of("RETURN", "APPROVE").contains(action);
            if (assign != (input.assignment() != null) || (send && plan) != (input.planId() != null)
                    || (send || decide) != (input.digest() != null)
                    || !key.equals("SCRIPT") && head(s, "SCRIPT") == null) {
                throw invalid("请先分派剧本，再核对本次工序和目标");
            }
            String state = row == null ? "NEW" : row.getStateCode();
            Step old = row == null ? null : step(row);
            if (assign) {
                var team = input.assignment();
                access.requireProjectEditor(s.project(), new CanvasActor(positiveId(team.assigneeId()), s.actor().teamId()));
                access.requireProjectManager(s.project(), new CanvasActor(positiveId(team.reviewerId()), s.actor().teamId()));
                if (key.startsWith("DELIVERY_")) {
                    access.requireProjectManager(s.project(), new CanvasActor(positiveId(team.assigneeId()), s.actor().teamId()));
                }
                boolean open = old == null || state.equals("APPROVED");
                return append(s, key, open ? "ASSIGNED" : state, new Step(team,
                        old == null ? 1 : old.cycle() + (open ? 1 : 0), open ? 0 : old.returns(),
                        action, input.reason(), open ? null : old.target()));
            }
            if (old == null) {
                throw conflict("请先分派工序");
            }
            var team = old.assignment();
            if (action.equals("RELEASE") && state.equals("PAUSED")) {
                return append(s, key, "RETURNED", new Step(team, old.cycle() + 1, 0, action, input.reason(), old.target()));
            }
            if (!(plan || SOURCES.containsKey(key)) || state.equals("PAUSED") || action.equals("RELEASE")) {
                throw conflict("请核对工序状态和可用操作");
            }
            if (!String.valueOf(s.user()).equals(byOwner ? team.assigneeId() : team.reviewerId())) {
                throw denied();
            }
            if (send && !state.equals("PENDING")) {
                var candidate = target(s, input, old);
                return append(s, key, "PENDING", new Step(team, old.cycle() + (state.equals("APPROVED") ? 1 : 0),
                        old.returns(), "SUBMIT", input.reason(), candidate));
            }
            if (!state.equals("PENDING")) {
                throw conflict("当前没有待审版本");
            }
            if (action.equals("WITHDRAW")) {
                return append(s, key, "ASSIGNED", new Step(team, old.cycle(), old.returns(), action, input.reason(), old.target()));
            }
            if (!decide || !old.target().digest().equals(input.digest())) {
                throw conflict("请核对送审版本");
            }
            if (action.equals("APPROVE") && !old.target().equals(target(s, input, old))) {
                throw conflict("上游或目标已更新，请重新送审");
            }
            return decision(s, key, old, action, input.reason());
        });
    }

    private Object decision(Scope s, String key, Step old, String action, String reason) {
        int count = action.equals("RETURN") ? old.returns() + 1 : 0;
        String state = count == 0 ? "APPROVED" : count == 5 ? "PAUSED" : "RETURNED";
        return append(s, key, state, new Step(old.assignment(), old.cycle(), count, action, reason, old.target()));
    }

    // 预检有效期和一次性授权仍由计划命令核验。新一轮评审不能继承上轮的授权。
    String planApproval(Scope s, ProductionEntry plan, ProductionPlans.Frozen frozen) {
        var approved = board(s);
        if (!Objects.equals(approved, frozen.boardApproval())) {
            throw conflict("上游审核已变化，请重新预检");
        }
        if (approved == null) {
            return null;
        }
        var row = head(s, "PLAN_" + plan.getSubjectId());
        if (row == null || !row.getStateCode().equals("APPROVED") || !entry(plan, approved).equals(step(row).target())) {
            throw conflict("请先完成本场计划审核");
        }
        return row.getId();
    }

    String signed(Scope s, ProductionEntry timeline) {
        if (head(s, "SCRIPT") == null) {
            return null;
        }
        var row = head(s, "EDIT_" + timeline.getSubjectId());
        if (row == null || !row.getStateCode().equals("APPROVED") || !step(row).target().entryId().equals(timeline.getId())) {
            throw conflict("请先完成本集时间线签署");
        }
        return row.getId();
    }

    void verifyExport(Scope s, ProductionEntry job, String approved) {
        var row = head(s, "DELIVERY_" + job.getSubjectId());
        if (row == null || !entry(job, approved).equals(step(row).target())) {
            throw conflict("母版送审版本已变化，请核对最新导出");
        }
    }

    void submitEdition(Scope s, ProductionEntry item, String phase, String upstream) {
        if (upstream == null) {
            return;
        }
        String key = phase + "_" + item.getSubjectId();
        var row = head(s, key);
        if (row == null || row.getStateCode().equals("PAUSED")) {
            throw conflict("请先分派或放行本集工序");
        }
        var old = step(row);
        if (!old.assignment().assigneeId().equals(Long.toString(s.user()))) {
            throw denied();
        }
        int cycle = old.cycle() + (row.getStateCode().equals("APPROVED") ? 1 : 0);
        append(s, key, "PENDING", new Step(old.assignment(), cycle, old.returns(), "SUBMIT",
                phase.equals("EDIT") ? "已提交时间线" : "已提交母版导出", entry(item, upstream)));
    }

    void reviewEdition(Scope s, ProductionEntry item, String phase, String action, String reason) {
        if (head(s, "SCRIPT") == null) {
            return;
        }
        String key = phase + "_" + item.getSubjectId();
        var row = head(s, key);
        if (row == null || !row.getStateCode().equals("PENDING") || !step(row).target().entryId().equals(item.getId())) {
            throw conflict("请核对本集最新送审版本");
        }
        var old = step(row);
        if (!old.assignment().reviewerId().equals(Long.toString(s.user()))) {
            throw denied();
        }
        decision(s, key, old, action, reason);
    }
}

package com.stonewu.fusion.service.production;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.production.ProductionEntry;
import com.stonewu.fusion.service.canvas.CanvasAccessPolicy;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.editor.EditorProtocol.Scope;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.ZoneOffset;
import java.util.Collection;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

import static com.stonewu.fusion.service.editor.EditorProtocol.*;
import static com.stonewu.fusion.service.production.ProductionProtocol.*;
import static com.stonewu.fusion.service.production.ProductionStore.*;

/** 以项目和镜头为范围，在选片命令持有的项目锁内追加裁定。原意见保留在退回版。 */
@Component
@RequiredArgsConstructor
public class SelectionStages {
    private static final String KIND = "SHOT_REVIEW";
    private final ProductionStore db;
    private final CanvasAccessPolicy access;

    record Step(int cycle, int returns, String releaseId, String issueId, String assigneeId, String reviewerId,
                Version selection, int edition, String reason) {
    }

    private Step previous(Scope s, String shot, int expected) {
        var row = db.latest(s, KIND, shot);
        if (sequence(row) != expected) {
            throw conflict("审定进度有更新，请刷新后核对");
        }
        return row == null ? new Step(1, 0, null, null, null, null, null, 0, null) : db.read(row, Step.class);
    }

    private Object append(Scope s, ProductionEntry selected, String action, Step step) {
        return receipt(db.insert(db.draft(s, KIND, selected.getSubjectId(), action, step)));
    }

    String decide(Scope s, ProductionEntry row, Review input) {
        var old = previous(s, row.getSubjectId(), input.stageVersion());
        if (old.returns() >= 5) {
            throw conflict("该镜头已连续退回五次，请联系项目管理员放行");
        }
        boolean submit = input.action().equals("SUBMIT");
        String user = String.valueOf(s.user());
        if (old.assigneeId() != null && !user.equals(submit ? old.assigneeId() : old.reviewerId())) {
            throw denied();
        }
        int cycle = old.cycle();
        int count = old.returns();
        String owner = old.assigneeId();
        String reviewer = old.reviewerId();
        String issue = old.issueId();
        String action = input.action();
        if (submit && issue != null) {
            action = "REPLY";
        } else if (action.equals("RETURN")) {
            issue = row.getId();
            owner = owner == null ? row.getActorId().toString() : owner;
            reviewer = user;
            count++;
        } else if (action.equals("APPROVE")) {
            // 只有最新送审版的复核通过才能结清本轮意见。
            count = 0;
            cycle++;
            owner = null;
            reviewer = null;
            issue = null;
        }
        append(s, row, action, new Step(cycle, count, old.releaseId(), issue, owner, reviewer,
                new Version(row.getId(), row.getStateVer() + 1), row.getSequenceNo(), input.reason()));
        return owner;
    }

    public Object manage(Scope s, StageAction input) {
        return db.commands.write(s, "selection.stage", input, () -> db.access.manager(s), () -> {
            var row = db.current(s, "SELECTION", input.selection());
            String shot = row.getSubjectId();
            if (!row.getId().equals(db.latest(s, "SELECTION", shot).getId())) {
                throw conflict("选片已有新版，请刷新");
            }
            var old = previous(s, shot, input.stageVersion());
            Step next;
            if (input.action().equals("RELEASE")) {
                if (old.returns() != 5 || input.assignment() != null) {
                    throw conflict("只能单独放行已暂停的镜头");
                }
                next = new Step(old.cycle() + 1, 0, id(), old.issueId(), old.assigneeId(), old.reviewerId(),
                        ref(row), row.getSequenceNo(), input.reason());
            } else {
                var team = input.assignment();
                if (team == null || !(row.getStateCode().equals("DRAFT") || row.getStateCode().equals("RETURNED")
                        || row.getStateCode().equals("PENDING"))) {
                    throw invalid("请选择待处理的选片、负责人及复核人");
                }
                access.requireProjectEditor(s.project(), new CanvasActor(positiveId(team.assigneeId()), s.actor().teamId()));
                access.requireProjectManager(s.project(), new CanvasActor(positiveId(team.reviewerId()), s.actor().teamId()));
                next = new Step(old.cycle(), old.returns(), old.releaseId(), old.issueId(),
                        team.assigneeId(), team.reviewerId(), ref(row), row.getSequenceNo(), input.reason());
            }
            return append(s, row, input.action(), next);
        });
    }

    private Object view(Scope s, ProductionEntry row) {
        var step = db.read(row, Step.class);
        var data = db.json.object(step);
        data.remove("releaseId");
        var actor = String.valueOf(s.user());
        return data.put("stageVersion", row.getSequenceNo()).put("actorId", row.getActorId().toString())
                .put("at", row.getCreatedAt().toInstant(ZoneOffset.UTC).toString()).put("action", row.getStateCode())
                .put("assignedToMe", actor.equals(step.assigneeId())).put("reviewByMe", actor.equals(step.reviewerId()));
    }

    public Object history(Scope s, String selection, int before) {
        db.access.project(s, false);
        var row = db.get(s, "SELECTION", selection);
        if (before < 1) {
            throw invalid("请选择有效的审定版本");
        }
        var records = db.entries.selectList(Wrappers.<ProductionEntry>lambdaQuery()
                .eq(ProductionEntry::getProjectId, s.project()).eq(ProductionEntry::getKindCode, KIND)
                .eq(ProductionEntry::getSubjectId, row.getSubjectId()).lt(ProductionEntry::getSequenceNo, before)
                .orderByDesc(ProductionEntry::getSequenceNo).last("LIMIT 21"));
        return Map.of("items", records.stream().limit(20).map(item -> view(s, item)).toList(),
                "hasMore", records.size() > 20);
    }

    Map<String, Object> desk(Scope s, Collection<String> shots) {
        return db.entries.selectionStages(s.project(), shots).stream()
                .collect(Collectors.toMap(ProductionEntry::getSubjectId, item -> view(s, item)));
    }

    // 暂停前的预检与授权在放行后也不得自动恢复。补拍只查实际覆盖的镜头。
    static Map<String, String> gate(ProductionStore db, Scope s, Collection<String> shots, boolean delivery) {
        var releases = new TreeMap<String, String>();
        for (var row : db.entries.selectionStages(s.project(), shots)) {
            var step = db.read(row, Step.class);
            if (step.returns() >= 5) {
                throw conflict("范围内有暂停的镜头，请先在逐镜审定中处理");
            }
            if (delivery && step.issueId() != null) {
                throw conflict("请先复核本集尚未结清的选片意见");
            }
            if (step.releaseId() != null) {
                releases.put(row.getSubjectId(), step.releaseId());
            }
        }
        return releases;
    }
}

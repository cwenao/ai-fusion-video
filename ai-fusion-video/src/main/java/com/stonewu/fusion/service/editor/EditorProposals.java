package com.stonewu.fusion.service.editor;

import com.stonewu.fusion.service.storyboard.VideoEditGuard;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.service.resource.model.ResourceCommand;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.entity.editor.EditorProposal;
import com.stonewu.fusion.entity.editor.EditorReview;
import com.stonewu.fusion.mapper.editor.EditorProposalMapper;
import com.stonewu.fusion.mapper.editor.EditorReviewMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.resource.ResourceCommandService;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.service.resource.model.StoryboardBatchPatchCommand;
import com.stonewu.fusion.service.storyboard.ShotVideoState;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.*;

import static com.stonewu.fusion.service.canvas.model.CanvasValueType.SHOT;
import static com.stonewu.fusion.service.editor.EditorProtocol.*;

@Component
@RequiredArgsConstructor
public class EditorProposals {
    private final EditorAccess access;
    private final EditorCommands commands;
    private final EditorDocuments documents;
    private final EditorProposalMapper proposals;
    private final EditorReviewMapper reviews;
    private final ArtifactStore store;
    private final EditorPayloads payloads;
    private final CanvasJson json;
    private final ResourceCommandService business;

    private final WritingRevisions writing;
    private final VideoEditGuard guard;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Edit(Ref shot, String before, String after, Integer beforeMs, Integer afterMs) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Diff(List<Ref> targets, List<Edit> edits, String documentDigest, WritingRevisions.Changes script,
                       @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean freeTiming) {
        String stage() {
            return script == null ? "PREVIS" : "WRITING";
        }
    }

    private Diff diff(EditorProposal row) {
        return json.read(row.getDiffJson(), Diff.class);
    }

    private String signature(EditorProposal row) {
        return json.hash(List.of(row.getProjectId(), row.getId(), row.getDocId(), row.getRev(), 1,
                row.getChangeId(), row.getDigest(), diff(row)));
    }

    private EditorProposal require(Scope s, String id) {
        access.project(s, false);
        var row = proposals.selectById(id);
        if (row == null || row.getProjectId() != s.project()) {
            throw denied();
        }
        access.document(s, row.getDocId(), false);
        return row;
    }

    public Object list(Scope s, String docId, String after) {
        access.project(s, false);
        var rows = proposals.selectList(Wrappers.<EditorProposal>lambdaQuery()
                .eq(EditorProposal::getProjectId, s.project()).eq(docId != null, EditorProposal::getDocId, docId)
                .gt(after != null, EditorProposal::getId, after).orderByAsc(EditorProposal::getId).last("LIMIT 101"));
        return EditorDocuments.page(rows, EditorProposal::getId, this::view);
    }

    public Object inspect(Scope s, String id, boolean preview) {
        var row = require(s, id);
        return preview ? diff(row) : view(row);
    }

    private ObjectNode view(EditorProposal row) {
        var diff = diff(row);
        var view = json.object(Map.of("proposalId", row.getId(), "stateVersion", row.getStateVer(),
                "documentId", row.getDocId(), "revision", row.getRev(), "kind", diff.script() == null ? "previs.change" : "writing.change",
                "changeDigest", row.getDigest(), "targets", diff.targets(), "status", row.getStateCode(),
                "diffObjectId", row.getId(), "authorId", row.getAuthorId().toString()));
        view.put("timing", diff.freeTiming() ? "free" : "locked");
        if (row.getReason() != null) {
            view.put("reason", row.getReason());
        }
        if (row.getCommandId() != null) {
            view.put("appliedCommandId", row.getCommandId());
        }
        return view;
    }

    public Object create(Scope s, Proposal input) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        var doc = access.bound(s, input.documentId(), true);
        var base = documents.snapshot(s, doc.getId(), input.revision());
        boolean script = doc.getEditorId().equals("fusion.writing");
        if (doc.getPrivateDraft() || !script && !doc.getEditorId().equals("fusion.previs")
                || !input.kind().equals(script ? "writing.change" : "previs.change")
                || !input.expectedTargets().equals(base.baseRefs())) {
            throw invalid("请核对送审范围和工程版本");
        }
        store.sealed(s, input.changeObjectId(), "change", input.changeDigest());
        var change = payloads.parse(store.read(s.project(), input.changeDigest()));
        var draft = payloads.parse(store.read(s.project(), base.contentDigest()));
        if (!base.payloadId().equals(change.path(script ? "writingObjectId" : "previsObjectId").textValue())) {
            throw invalid("提案内容与送审工程不符");
        }
        return commands.write(s, "proposal", input, () -> access.action(s, doc.getId(), "proposal.create"), () -> {
            store.sealed(s, input.changeObjectId(), "change", input.changeDigest());
            if (review(s, base.subject().number(), script ? "WRITING" : "PREVIS").getConsecutive() >= 5) {
                throw conflict("当前工序已暂停，请先处理连续退回");
            }
            var seed = payloads.seed(s, base.subject());
            if (!seed.refs().equals(base.baseRefs())) {
                throw conflict("场次已更新，请重新比较");
            }
            // 0.1–0.3 的分支原件没有对白窗。按原字段比较，不能将当前对白补写进历史工程。
            if (!draft.has("sourceWindows")) {
                seed.content().remove("sourceWindows");
            }
            payloads.validate(draft, seed.content(), base, doc.getTimingMode());
            var scriptChanges = script ? writing.compare(s, draft, access.subject(s, base.subject())) : null;
            List<Edit> edits = new ArrayList<>();
            for (int i = 1; i < base.baseRefs().size(); i++) {
                var from = seed.content().path("shots").get(i - 1);
                var to = draft.path("shots").get(i - 1);
                String before = from.get("action").textValue();
                String after = to.get("action").textValue();
                boolean retimed = duration(from) != duration(to);
                if (after.isBlank()) {
                    throw invalid("请先填写镜头动作");
                }
                if (!before.equals(after) || retimed) {
                    var shot = base.baseRefs().get(i);
                    ShotVideoState.requireEditable(access.subject(s, shot));
                    edits.add(new Edit(shot, before, after, retimed ? duration(from) : null, retimed ? duration(to) : null));
                }
            }
            if (!script && edits.isEmpty()) {
                throw invalid("尚未修改镜头动作或时长");
            }
            if (!script) {
                guard.requireUnlockedSelections(edits.stream().map(edit -> edit.shot().number()).toList());
            }
            if (proposals.exists(Wrappers.<EditorProposal>lambdaQuery().eq(EditorProposal::getDocId, doc.getId())
                    .eq(EditorProposal::getRev, input.revision()))) {
                throw conflict("该版本已送审，请查看原提案");
            }
            var row = EditorProposal.builder().id(id()).projectId(s.project()).docId(doc.getId()).rev(input.revision())
                    .changeId(input.changeObjectId()).digest(input.changeDigest()).authorId(s.user())
                    .stateCode("SUBMITTED").stateVer(1)
                    .diffJson(json.write(new Diff(base.baseRefs(), edits, base.contentDigest(),
                            scriptChanges, doc.getTimingMode().equals("free")))).build();
            proposals.insert(row);
            commands.emit(s.project(), "review.changed", row.getId(), 1);
            return view(row);
        });
    }

    private int duration(JsonNode shot) {
        return shot.get("endMs").intValue() - shot.get("startMs").intValue();
    }

    private void check(EditorProposal row, int version, String sha, String state) {
        if (!row.getStateCode().equals(state) || row.getStateVer() != version || !row.getDigest().equals(sha)) {
            throw conflict("提案已更新，请重新核对送审内容");
        }
    }

    private void advance(EditorProposal row, String state) {
        row.setStateCode(state);
        row.setStateVer(row.getStateVer() + 1);
        proposals.updateById(row);
        commands.emit(row.getProjectId(), "review.changed", row.getId(), row.getStateVer());
    }

    private EditorReview review(Scope s, long scene, String stage) {
        var row = reviews.selectOne(Wrappers.<EditorReview>lambdaQuery().eq(EditorReview::getProjectId, s.project())
                .eq(EditorReview::getSubjectId, scene).eq(EditorReview::getStageCode, stage));
        return row != null ? row : EditorReview.builder().projectId(s.project()).subjectId(scene)
                .stageCode(stage).stateVer(0).consecutive(0).build();
    }

    private void update(EditorReview row, int count) {
        row.setConsecutive(count);
        row.setStateVer(row.getStateVer() + 1);
        if (row.getId() == null) {
            reviews.insert(row);
        } else {
            reviews.updateById(row);
        }
    }

    public Object stage(Scope s, long scene, String stage) {
        access.project(s, false);
        var row = review(s, scene, stage);
        return Map.of("stateVersion", row.getStateVer(), "returns", row.getConsecutive(),
                "paused", row.getConsecutive() >= 5);
    }

    public Object release(Scope s, long scene, String stage, Release input) {
        return commands.write(s, "release/" + stage + "/" + scene, input, () -> access.manager(s), () -> {
            var row = review(s, scene, stage);
            if (row.getConsecutive() < 5 || !row.getStateVer().equals(input.stateVersion())) {
                throw conflict("工序状态已变化，请刷新后重试");
            }
            update(row, 0);
            return stage(s, scene, stage);
        });
    }

    public Object decide(Scope s, String id, Decision input) {
        boolean withdraw = input.decision().equals("WITHDRAW");
        return commands.write(s, "decide/" + id, input, () -> {
            if (withdraw) {
                access.project(s, true);
                if (require(s, id).getAuthorId() != s.user()) {
                    throw denied();
                }
            } else {
                access.manager(s);
            }
        }, () -> {
            var row = require(s, id);
            check(row, input.stateVersion(), input.expectedDigest(), "SUBMITTED");
            row.setReason(input.reason());
            if (withdraw) {
                advance(row, "WITHDRAWN");
            } else {
                var diff = diff(row);
                var stage = review(s, diff.targets().getFirst().number(), diff.stage());
                boolean approve = input.decision().equals("APPROVE");
                if (stage.getConsecutive() >= 5) {
                    throw conflict("当前工序已暂停，请先处理连续退回");
                }
                if (approve) {
                    current(s, diff);
                    row.setSignedDigest(signature(row));
                }
                update(stage, approve ? 0 : stage.getConsecutive() + 1);
                advance(row, approve ? "APPROVED" : "RETURNED");
            }
            return view(row);
        });
    }

    private ObjectNode current(Scope s, Diff diff) {
        var scene = access.subject(s, diff.targets().getFirst());
        if (diff.script() != null) {
            writing.verify(s, diff.script(), scene);
        } else {
            guard.requireUnlockedSelections(diff.edits().stream().map(edit -> edit.shot().number()).toList());
            var edited = new HashSet<Ref>();
            diff.edits().forEach(edit -> edited.add(edit.shot()));
            diff.targets().stream().skip(1).forEach(ref -> {
                var shot = access.subject(s, ref);
                if (edited.contains(ref)) {
                    ShotVideoState.requireEditable(shot);
                }
            });
        }
        return scene;
    }

    private ResourceCommand command(String id, Diff diff, ObjectNode scene) {
        if (diff.script() != null) {
            return writing.command(id, diff.targets().getFirst(), diff.script(), scene);
        }
        var changes = diff.edits().stream().map(edit -> {
            ObjectNode fields = json.object(Map.of());
            if (!edit.before().equals(edit.after())) {
                fields.put("content", edit.after());
            }
            if (edit.afterMs() != null) {
                fields.put("duration", BigDecimal.valueOf(edit.afterMs(), 3).stripTrailingZeros());
            }
            return new StoryboardBatchPatchCommand.Entry(SHOT, edit.shot().number(), edit.shot().version(), fields);
        }).toList();
        return new StoryboardBatchPatchCommand("previs:" + id, scene.required("storyboardId").longValue(), changes);
    }

    public Object apply(Scope s, String id, Apply input) {
        var result = commands.write(s, "apply/" + id, input, () -> access.manager(s), () -> {
            var row = require(s, id);
            check(row, input.stateVersion(), input.expectedDigest(), "APPROVED");
            var diff = diff(row);
            if (!diff.targets().equals(input.expectedTargets()) || !signature(row).equals(row.getSignedDigest())) {
                throw conflict("批准范围或差异已变化，请重新送审");
            }
            if (review(s, diff.targets().getFirst().number(), diff.stage()).getConsecutive() >= 5) {
                throw conflict("当前工序已暂停");
            }
            ObjectNode scene;
            try {
                scene = current(s, diff);
            } catch (BusinessException error) {
                if (error.getCode() != 409 && error.getCode() != 404) {
                    throw error;
                }
                advance(row, "STALE");
                return Map.of("id", id, "revision", row.getStateVer(), "state", "STALE");
            }
            var receipt = business.execute(command(id, diff, scene), ResourceCommandContext.user(s.actor(), null));
            row.setCommandId(receipt.commandId());
            advance(row, "APPLIED");
            return Map.of("id", receipt.commandId(), "revision", row.getStateVer(), "state", "APPLIED");
        });
        if (result.path("state").asText().equals("STALE")) {
            throw conflict("场次已更新，原批准已失效，请重新比较");
        }
        return result;
    }
}

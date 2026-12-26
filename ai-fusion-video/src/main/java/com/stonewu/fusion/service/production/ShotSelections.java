package com.stonewu.fusion.service.production;

import org.springframework.beans.factory.annotation.Autowired;
import com.stonewu.fusion.service.supervision.ArtifactProvenance;
import com.stonewu.fusion.entity.production.ProductionEntry;
import com.stonewu.fusion.service.editor.EditorProtocol.Scope;
import com.stonewu.fusion.service.storyboard.ShotVideoState;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.*;

import static com.stonewu.fusion.service.canvas.model.CanvasValueType.SHOT;
import static com.stonewu.fusion.service.editor.EditorProtocol.*;
import static com.stonewu.fusion.service.production.ProductionProtocol.*;
import static com.stonewu.fusion.service.production.ProductionStore.*;

@Component
@RequiredArgsConstructor
public class ShotSelections {
    @Autowired
    private ArtifactProvenance provenance;

    private final ProductionStore db;
    private final SelectionStages stages;
    private final ProductionStages workflow;
    private final ProductionInbox inbox;
    private final ProductionScenes scenes;
    private final PrevisHistory history;

    record Mapping(Cuts cuts, List<String> regionIds) {
    }

    record Range(int start, int end) {
    }

    static void validate(Cuts cuts, Set<String> shots) {
        var all = new ArrayList<Range>();
        int last = 0;
        for (var region : cuts.regions()) {
            if (region.order() != all.size() + 1 || region.inFrame() < last
                    || !shots.containsAll(region.shotIds()) || region.shotIds().size() != Set.copyOf(region.shotIds()).size()) {
                throw invalid("请核对片段顺序和关联镜头");
            }
            all.add(new Range(region.inFrame(), region.outFrame()));
            last = region.outFrame();
        }
        cuts.excluded().forEach(r -> all.add(new Range(r.inFrame(), r.outFrame())));
        all.sort(Comparator.comparingInt(Range::start));
        int cursor = 0;
        for (var item : all) {
            if (item.start() != cursor || item.end() <= item.start()) {
                throw invalid("片段不可重叠或留空，请标明未采用区间");
            }
            cursor = item.end();
        }
        if (cursor != cuts.sourceFrames()) {
            throw invalid("请核对末帧，标明未采用区间");
        }
    }

    public Object cuts(Scope s, String id, Cuts cuts) {
        return db.commands.write(s, "take.map", List.of(id, cuts), () -> db.access.project(s, true), () -> {
            var take = db.current(s, "TAKE", new Version(id, cuts.takeRevision()));
            var facts = inbox.measured(take);
            if (!facts.source().equals(cuts.source()) || cuts.sourceFrames() != facts.sourceFrames()
                    || cuts.fpsNum() != facts.fpsNum() || cuts.fpsDen() != facts.fpsDen()) {
                throw conflict("请使用实测原片帧率、总帧数和媒体版本");
            }
            db.verify(s, cuts.source(), "VIDEO");
            var scene = db.read(take, ProductionPlans.Take.class).scene();
            validate(cuts, scene.digests().keySet());
            var ids = cuts.regions().stream().map(r -> id()).toList();
            var row = db.insert(db.draft(s, "CUT", id, "CONFIRMED", new Mapping(cuts, ids)));
            return Map.of("cutMap", ref(row), "takeId", id, "source", cuts.source(), "regionIds", ids,
                    "mapping", inbox.summary(row));
        });
    }

    record Resolved(Region region, ProductionInbox.Measured measured, Version episode) {
    }

    Resolved part(Scope s, Version shot, Part part) {
        var map = db.current(s, "CUT", part.cutMap());
        var data = db.read(map, Mapping.class);
        int index = data.regionIds().indexOf(part.regionId());
        if (index < 0 || !data.cuts().regions().get(index).shotIds().contains(shot.id())) {
            throw invalid("所选片段不属于此镜头");
        }
        var take = db.get(s, "TAKE", map.getSubjectId());
        var scene = db.read(take, ProductionPlans.Take.class).scene();
        if (!scenes.content(scenes.require(s, SHOT, shot)).equals(scene.digests().get(shot.id()))) {
            throw conflict("镜头内容已更改，请重新核对原片");
        }
        var facts = inbox.measured(take);
        db.verify(s, facts.source(), "VIDEO");
        provenance.requireFinal(facts.source().mediaId());
        return new Resolved(data.cuts().regions().get(index), facts, scene.episode());
    }

    List<ProductionProtocol.Source> images(Scope s, Choice change) {
        scenes.require(s, SHOT, change.shot());
        var still = change.still();
        if (still.move() != null && still.frames() < 2) {
            throw invalid("静帧运镜至少需要两帧");
        }
        if (still.overlay() == null && still.opacity() != 100) {
            throw invalid("请先选择前景图，再调整不透明度");
        }
        var sources = still.overlay() == null ? List.of(still.background())
                : List.of(still.background(), still.overlay());
        for (var source : sources) {
            var image = db.verify(s, source, "IMAGE").content();
            provenance.requireFinal(source.mediaId());
            if (!Set.of("image/png", "image/jpeg").contains(image.mimeType())
                    || image.width() > 4096 || image.height() > 4096) {
                throw invalid("静帧需使用长宽不超过 4096 像素的 PNG 或 JPEG 图片");
            }
        }
        return sources;
    }

    private List<ProductionProtocol.Source> editable(Scope s, Choice change) {
        var shot = scenes.require(s, SHOT, change.shot());
        if (shot.path(ShotVideoState.LOCKED).asBoolean()
                || db.latest(s, "SELECTION", change.shot().id(), "LOCKED") != null) {
            throw conflict("请先单独解锁当前镜头");
        }
        if (change.still() != null) {
            return images(s, change);
        }
        var sources = new LinkedHashSet<ProductionProtocol.Source>();
        var used = new HashSet<String>();
        for (var p : change.parts()) {
            if (p.partOrder() != used.size() + 1 || !used.add(p.regionId())) {
                throw invalid("请按顺序选择不同的片段");
            }
            sources.add(part(s, change.shot(), p).measured().source());
        }
        return List.copyOf(sources);
    }

    public Object select(Scope s, Selection input) {
        var choices = input.changes().stream()
                .map(c -> new Choice(c.shot(), c.baseSelectionVersion(), c.parts(), c.audioPolicy(), null)).toList();
        return save(s, choices);
    }

    public Object still(Scope s, StillSelection input) {
        return save(s, List.of(new Choice(input.shot(), input.baseSelectionVersion(), List.of(),
                "SEPARATE_TRACK", input.still())));
    }

    private Object save(Scope s, List<Choice> choices) {
        return db.commands.write(s, "selection.draft", choices, () -> db.access.project(s, true), () -> {
            var refs = new ArrayList<Version>();
            var unique = new HashSet<String>();
            for (var change : choices) {
                String shot = change.shot().id();
                var latest = db.latest(s, "SELECTION", shot);
                if (!unique.add(shot) || sequence(latest) != change.baseSelectionVersion()) {
                    throw conflict("选片版本已更改，请刷新");
                }
                var sources = editable(s, change);
                var draft = db.insert(db.draft(s, "SELECTION", shot, "DRAFT", change));
                refs.add(ref(draft));
                int slot = 0;
                for (var source : sources) {
                    db.pin(draft, source, ++slot);
                }
            }
            return Map.of("selections", refs, "eventCursor", db.commands.lastCursor(s.project()));
        });
    }

    static String transition(String before, String action) {
        return switch (before + "/" + action) {
            case "DRAFT/SUBMIT" -> "PENDING";
            case "PENDING/APPROVE", "LOCKED/UNLOCK" -> "APPROVED";
            case "PENDING/RETURN" -> "RETURNED";
            case "APPROVED/LOCK" -> "LOCKED";
            case "APPROVED/REOPEN" -> "REOPENED";
            default -> throw conflict("当前选片状态不允许此操作");
        };
    }

    private record Playback(String takeId, Region region, ProductionInbox.Measured media) {
    }

    // 按原选片的不可变引用回看，不把已更新的分镜或当前分页当作原片。
    private Playback playback(Scope s, ProductionEntry selection, int order) {
        var choice = db.read(selection, Choice.class);
        if (order < 1 || order > choice.parts().size()) {
            throw invalid("请在所选镜头的片段内标记问题帧");
        }
        var part = choice.parts().get(order - 1);
        var entry = db.current(s, "CUT", part.cutMap());
        var map = db.read(entry, Mapping.class);
        var region = map.cuts().regions().get(map.regionIds().indexOf(part.regionId()));
        var media = inbox.measured(db.get(s, "TAKE", entry.getSubjectId()));
        var file = db.media.get(media.source().mediaId(), s.actor());
        if (!"READY".equals(file.state()) || !Objects.equals(file.projectId(), s.project())
                || !ProductionProtocol.Source.from(file).equals(media.source())) {
            throw conflict("原片已变更，请核对选片来源");
        }
        return new Playback(entry.getSubjectId(), region, media);
    }

    public Object preview(Scope s, String id, int order) {
        db.access.project(s, false);
        return playback(s, db.get(s, "SELECTION", id), order);
    }

    public Object previs(Scope s, String id, int order, int frame) {
        db.access.project(s, false);
        var row = db.get(s, "SELECTION", id);
        var view = playback(s, row, order);
        var region = view.region();
        if (frame < region.inFrame() || frame >= region.outFrame()) {
            throw invalid("请在选片区间内查看预演");
        }
        return history.trace(s, row.getSubjectId(), view.takeId(), frame);
    }

    private void feedback(Scope s, ProductionEntry row, Review input, String owner) {
        var anchor = input.anchor();
        if (!input.action().equals("RETURN")) {
            if (anchor != null) {
                throw invalid("仅退回时可标记问题帧");
            }
            return;
        }
        var note = db.json.object(Map.of("reason", input.reason(), "reviewerId", Long.toString(s.user()),
                "assigneeId", owner, "subject", input.subject()));
        if (anchor != null) {
            var view = playback(s, row, anchor.partOrder());
            if (anchor.frame() < view.region().inFrame() || anchor.frame() >= view.region().outFrame()) {
                throw invalid("问题帧超出所选片段，请重新定位");
            }
            var index = view.media().index();
            note.set("anchor", db.json.object(anchor));
            note.put("takeId", view.takeId()).put("timeBase", index.timeBase()).put("pts", index.pts().get(anchor.frame()));
        }
        row.setResultJson(db.json.write(note));
    }

    public Object review(Scope s, Review input) {
        return db.commands.write(s, "selection.review", input, () -> {
            if (input.action().equals("SUBMIT")) {
                db.access.project(s, true);
            } else {
                db.access.manager(s);
            }
        }, () -> {
            var row = db.current(s, "SELECTION", input.subject());
            String next = transition(row.getStateCode(), input.action());
            if (Set.of("SUBMIT", "APPROVE", "LOCK").contains(input.action())) {
                workflow.board(s);
            }
            if (Set.of("DRAFT", "PENDING").contains(row.getStateCode())) {
                if (!row.getId().equals(db.latest(s, "SELECTION", row.getSubjectId()).getId())) {
                    throw conflict("已有更新的选片，请重新核对");
                }
                if (!next.equals("RETURNED")) {
                    editable(s, db.read(row, Choice.class));
                }
            }
            if (input.action().equals("APPROVE")) {
                var previous = db.latest(s, "SELECTION", row.getSubjectId(), "APPROVED");
                if (previous != null) {
                    db.move(previous, "SUPERSEDED");
                }
            }
            if (input.action().equals("LOCK")) {
                editable(s, db.read(row, Choice.class));
            }
            String owner = null;
            if (Set.of("SUBMIT", "RETURN", "APPROVE").contains(input.action())) {
                owner = stages.decide(s, row, input);
            }
            feedback(s, row, input, owner);
            db.move(row, next);
            return receipt(row);
        });
    }
}

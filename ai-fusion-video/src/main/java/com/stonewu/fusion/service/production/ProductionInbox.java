package com.stonewu.fusion.service.production;

import com.stonewu.fusion.mapper.production.ProductionEntryMapper.Appearance;
import com.stonewu.fusion.service.media.MediaReference;

import com.stonewu.fusion.service.generation.job.GenerationJobRepository;
import com.stonewu.fusion.service.generation.job.GenerationJobCommands;
import com.stonewu.fusion.service.generation.job.GenerationJobCommands.Recovery;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.entity.production.ProductionEntry;
import com.stonewu.fusion.service.editor.EditorProtocol.Scope;
import com.stonewu.fusion.service.editor.MediaIndex;
import com.stonewu.fusion.service.production.ProductionPlans.Take;
import com.stonewu.fusion.service.production.ProductionProtocol.Source;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;
import java.util.stream.Collectors;

import static com.stonewu.fusion.service.canvas.model.CanvasValueType.STORYBOARD_EPISODE;
import static com.stonewu.fusion.service.canvas.model.CanvasValueType.ASSET_ITEM;
import static com.stonewu.fusion.service.editor.EditorProtocol.conflict;
import static com.stonewu.fusion.service.editor.EditorProtocol.invalid;
import static com.stonewu.fusion.service.production.ProductionProtocol.*;
import static com.stonewu.fusion.service.production.ProductionStore.*;

@Component
@RequiredArgsConstructor
public class ProductionInbox {
    private final ProductionStore db;
    private final GenerationJobRepository generation;
    private final GenerationJobCommands jobs;
    private final SelectionStages stages;
    private final ProductionRecords records;
    private final ProductionScenes scenes;

    private int offset(int page) {
        if (page < 1 || page > 10000) {
            throw invalid("请选择有效页码");
        }
        return (page - 1) * 20;
    }

    public Object usage(Scope s, Version item, int page) {
        db.access.project(s, false);
        scenes.require(s, ASSET_ITEM, item);
        var rows = db.entries.usage(s.project(), item.number(), offset(page));
        return Map.of("items", rows.stream().limit(20).toList(), "hasMore", rows.size() > 20);
    }

    public Object runs(Scope s, String actor, String scene, String state, Instant start, Instant end, int page) {
        db.access.project(s, false);
        if (start != null && end != null && !end.isAfter(start) || scene != null && scene.length() > 32
                || state != null && !state.matches("[A-Z_]{1,32}")) {
            throw invalid("请核对时间范围、场次和任务状态");
        }
        var rows = db.entries.runs(s.project(), actor == null ? null : positiveId(actor), scene,
                start == null ? null : LocalDateTime.ofInstant(start, ZoneOffset.UTC),
                end == null ? null : LocalDateTime.ofInstant(end, ZoneOffset.UTC), state, offset(page));
        return Map.of("items", rows.stream().limit(20).map(row ->
                db.json.object(row).put("created", row.created().toInstant(ZoneOffset.UTC).toString())).toList(),
                "hasMore", rows.size() > 20);
    }

    public Object media(Scope s, int page) {
        db.access.project(s, false);
        var data = db.media.list(s.project(), page, 100, s.actor());
        var ready = data.items().stream().filter(f -> f.state().equals("READY")).toList();
        var images = ready.stream().filter(f -> f.content().kind().name().equals("IMAGE")).map(f -> f.id()).toList();
        var options = appearances(s, images);
        return Map.of("items", ready.stream()
                .map(f -> db.json.object(Map.of("name", f.name(), "source", Source.from(f), "kind", f.content().kind(),
                        "appearances", options.getOrDefault(f.id(), List.of()), "bytes", f.content().byteSize()))
                        .put("durationMs", f.content().durationMs())).toList(),
                "page", page, "hasMore", data.hasMore());
    }

    Map<String, List<Appearance>> appearances(Scope s, List<String> images) {
        if (images.isEmpty()) {
            return Map.of();
        }
        return db.entries.appearances(s.project(), images.stream().map(MediaReference::of).toList())
                .stream().collect(Collectors.groupingBy(Appearance::mediaId));
    }

    public Object detail(Scope s, String id) {
        db.access.project(s, false);
        return run(s, db.candidate(s, id));
    }

    public Object mapping(Scope s, String takeId, String id) {
        db.access.project(s, false);
        var map = db.get(s, "CUT", id);
        if (!map.getSubjectId().equals(takeId)) {
            throw invalid("此分段不属于所选原片");
        }
        return summary(map);
    }

    public Object segments(Scope s, String takeId, int page) {
        db.access.project(s, false);
        db.get(s, "TAKE", takeId);
        if (page < 1 || page > 10000) {
            throw invalid("请选择有效页码");
        }
        var items = db.list(s, "SEGMENT", takeId, (page - 1) * 10, 11);
        return Map.of("items", items.stream().limit(10).map(row -> run(s, row)).toList(),
                "hasMore", items.size() > 10);
    }

    public record Measured(Source source, int sourceFrames, int fpsNum, int fpsDen, MediaIndex.Index index) {
        static Measured from(Source source, MediaIndex.Index index) {
            if (!index.averageFrameRate().matches("[1-9][0-9]*/[1-9][0-9]*")) {
                throw invalid("原片帧率无效");
            }
            var ratio = index.averageFrameRate().split("/");
            return new Measured(source, index.pts().size(), Integer.parseInt(ratio[0]), Integer.parseInt(ratio[1]), index);
        }
    }

    Measured measured(ProductionEntry row) {
        if (!row.getStateCode().equals("READY")) {
            throw conflict("请等待原片分析完成");
        }
        return db.json.read(row.getResultJson(), Measured.class);
    }

    ObjectNode run(Scope s, ProductionEntry row) {
        var take = db.read(row, Take.class);
        var data = db.json.object(Map.of("takeId", row.getId(), "revision", row.getStateVer(), "state", row.getStateCode(),
                "plan", take.plan(), "stale", scenes.stale(s, take.scene())));
        if (take.previs() != null) {
            data.set("previs", db.json.object(take.previs()));
        }
        if (take.segment() != null) {
            data.set("segment", db.json.object(take.segment()));
        }
        boolean owner = row.getActorId() == s.user() && Objects.equals(row.getTeamId(), s.actor().teamId());
        if (row.getSubmissionId() != null) {
            describeReceipt(row, data, owner);
            var plan = db.read(db.get(s, "PLAN", take.plan().id()), ProductionPlans.Frozen.class);
            data.put("reviewExpected", plan.request().reviewModelId() != null);
            data.put("submissionId", row.getSubmissionId()).put("publicTaskId", take.publicTaskId());
        }
        if (row.getStateCode().equals("READY")) {
            var result = db.json.object(measured(row));
            result.remove("index");
            data.setAll(result);
        } else if (row.getStateCode().equals("ANALYSIS_FAILED")) {
            data.put("canRetryAnalysis", owner);
            data.put("reason", owner ? "原片分析失败，请核对文件后重试" : "原片分析失败，请联系发起人重试");
        } else if (row.getStateCode().equals("FAILED")) {
            data.put("reason", "请核对生成结果和原片格式");
        }
        return data;
    }

    private void describeReceipt(ProductionEntry row, ObjectNode data, boolean owner) {
        String state = row.getStateCode();
        if (!Set.of("INGEST_FAILED", "UNKNOWN_SUBMISSION", "LATE_RESULT").contains(state)) {
            return;
        }
        var job = generation.jobs(row.getSubmissionId()).getFirst();
        String reason;
        Recovery action;
        switch (state) {
            case "UNKNOWN_SUBMISSION" -> {
                boolean known = jobs.canRecheck(job);
                reason = known ? "可按原任务核对回片" : "暂无可查询的回执，请联系管理员核对原任务";
                action = known ? Recovery.RECHECK : null;
            }
            case "LATE_RESULT" -> {
                reason = "取消后收到回片，尚未转存";
                action = Recovery.RECEIVE_LATE;
            }
            default -> {
                reason = "生成已完成，回片转存失败";
                action = job.state().equals("FAILED") ? Recovery.RETRY_INGEST : null;
                if (action == null) {
                    reason = "回片状态已变化，请刷新";
                }
            }
        }
        if (action != null && owner) {
            data.set("recovery", db.json.object(Map.of("action", action, "jobRevision", Long.toString(job.revision()))));
        } else if (action != null) {
            reason += "，请联系发起人处理";
        }
        data.put("reason", reason);
    }

    ObjectNode summary(ProductionEntry row) {
        var result = db.json.object(receipt(row)).put("sequence", row.getSequenceNo()).put("digest", row.getDigest());
        result.set("body", db.read(row, ObjectNode.class));
        if (row.getResultJson() != null && row.getKindCode().equals("SELECTION")) {
            result.set("feedback", db.json.read(row.getResultJson(), ObjectNode.class));
        }
        if (row.getResultJson() != null && row.getKindCode().equals("EXPORT")) {
            result.set("output", db.json.read(row.getResultJson(), ObjectNode.class));
        }
        return result;
    }

    private ObjectNode planSummary(Scope s, ProductionEntry row) {
        return summary(row).put("state", ProductionPlans.status(row))
                .put("mine", row.getActorId() == s.user() && Objects.equals(row.getTeamId(), s.actor().teamId()));
    }

    private List<ObjectNode> deliveryRows(Scope s, List<ProductionEntry> rows) {
        var decisions = records.decisions(s, rows);
        return rows.stream().map(row -> {
            var data = summary(row);
            var decision = decisions.get(row.getId());
            if (decision != null) {
                data.set("decision", db.json.object(decision));
            }
            return data;
        }).toList();
    }

    public Object history(Scope s, Version episode, String kind, int before) {
        db.access.project(s, false);
        if (!Set.of("TIMELINE", "EXPORT").contains(kind) || before < 1) {
            throw invalid("请核对历史交付类型和版本");
        }
        scenes.require(s, STORYBOARD_EPISODE, episode);
        var rows = db.entries.selectList(Wrappers.<ProductionEntry>lambdaQuery()
                .eq(ProductionEntry::getProjectId, s.project()).eq(ProductionEntry::getKindCode, kind)
                .eq(ProductionEntry::getSubjectId, episode.id()).lt(ProductionEntry::getSequenceNo, before)
                .orderByDesc(ProductionEntry::getSequenceNo).last("LIMIT 11"));
        return Map.of("items", deliveryRows(s, rows.stream().limit(10).toList()), "hasMore", rows.size() > 10);
    }

    private Object sequencePreview(Scope s, Version episode) {
        var shots = scenes.episodeShots(s, episode);
        int missing = 0;
        var clips = new ArrayList<Clip>();
        var labels = new LinkedHashMap<String, List<String>>();
        var adjustable = new LinkedHashSet<String>();
        for (String shot : shots) {
            var selected = db.latest(s, "SELECTION", shot, "APPROVED", "LOCKED");
            if (selected == null) {
                missing++;
                continue;
            }
            var choice = db.read(selected, Choice.class);
            if (choice.still() != null) {
                clips.add(new Clip(clips.size() + 1, ref(selected), 1, selected.getId()));
                labels.put(selected.getId(), List.of(shot));
            }
            for (var p : choice.parts()) {
                if (!labels.containsKey(p.regionId()) && choice.audioPolicy().equals("SEPARATE_TRACK")) {
                    adjustable.add(p.regionId());
                } else if (!choice.audioPolicy().equals("SEPARATE_TRACK")) {
                    adjustable.remove(p.regionId());
                }
                labels.computeIfAbsent(p.regionId(), ignored -> new ArrayList<>()).add(shot);
                if (clips.isEmpty() || !clips.getLast().regionId().equals(p.regionId())) {
                    clips.add(new Clip(clips.size() + 1, ref(selected), p.partOrder(), p.regionId()));
                }
            }
        }
        return Map.of("total", shots.size(), "missing", missing, "clips", clips, "shots", labels, "adjustable", adjustable);
    }

    public Object list(Scope s, Version scene, int page, int planPage) {
        db.access.project(s, false);
        if (page < 1 || page > 10000 || planPage < 1 || planPage > 10000) {
            throw invalid("请选择有效页码");
        }
        var current = scenes.snapshot(s, scene);
        var takes = db.list(s, "TAKE", scene.id(), (page - 1) * 10, 11);
        var plans = db.list(s, "PLAN", scene.id(), (planPage - 1) * 10, 11);
        var selections = new ArrayList<Object>();
        for (var shot : current.shots()) {
            var latest = db.latest(s, "SELECTION", shot.shot().id());
            var approved = db.latest(s, "SELECTION", shot.shot().id(), "APPROVED", "LOCKED");
            if (latest == null) {
                continue;
            }
            selections.add(summary(latest));
            if (approved != null && !approved.getId().equals(latest.getId())) {
                selections.add(summary(approved));
            }
            if (!latest.getStateCode().equals("RETURNED")) {
                var returned = db.latest(s, "SELECTION", shot.shot().id(), "RETURNED");
                if (returned != null) {
                    selections.add(summary(returned));
                }
            }
        }
        String episode = current.episode().id();
        return Map.of("scene", current, "stages", stages.desk(s, current.digests().keySet()),
                "sequence", sequencePreview(s, current.episode()), "takes", takes.stream().limit(10).map(row -> {
            var result = run(s, row);
            var repair = db.read(row, Take.class).repair();
            if (repair != null) {
                var comparison = db.json.object(repair.request());
                comparison.set("original", db.json.object(repair.original()));
                result.set("repair", comparison);
            }
            if (row.getStateCode().equals("READY")) {
                result.set("index", db.json.object(measured(row).index()));
                var maps = db.list(s, "CUT", row.getId(), 0, 20);
                result.set("maps", db.json.object(Map.of("items", maps.stream().map(this::summary).toList())).get("items"));
            }
            return result;
        }).toList(), "selections", selections, "hasMore", takes.size() > 10,
                "planHasMore", plans.size() > 10, "plans", plans.stream().limit(10).map(row -> planSummary(s, row)).toList(),
                "timelines", deliveryRows(s, db.list(s, "TIMELINE", episode, 0, 10)),
                "exports", deliveryRows(s, db.list(s, "EXPORT", episode, 0, 20)));
    }
}

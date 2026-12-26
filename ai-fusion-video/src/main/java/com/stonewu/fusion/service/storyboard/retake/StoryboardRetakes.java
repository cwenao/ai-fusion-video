package com.stonewu.fusion.service.storyboard.retake;

import org.springframework.beans.factory.annotation.Autowired;
import com.stonewu.fusion.service.generation.job.PaidDispatchService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.Schema;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.service.ai.AiModelService;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.canvas.run.mcp.CanvasMcpSchemas;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.resource.model.ResourceSnapshot;
import com.stonewu.fusion.service.storyboard.retake.RetakeStore.Request;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static com.stonewu.fusion.service.storyboard.retake.RetakeDraft.*;
import static com.stonewu.fusion.service.storyboard.retake.RetakeGeneration.range;
import static com.stonewu.fusion.service.storyboard.retake.RetakeOperation.*;
import static com.stonewu.fusion.service.storyboard.retake.RetakeTimeline.*;

@Component
public class StoryboardRetakes {
    @Autowired
    private PaidDispatchService dispatch;

    private final RetakeStore store;
    private final RetakeTasks tasks;
    private final RetakeMedia media;
    private final RetakeGeneration generation;
    private final AiModelService models;
    private final CanvasJson json;
    private final Map<RetakeOperation, Schema> schemas = new EnumMap<>(RetakeOperation.class);

    StoryboardRetakes(RetakeStore store, RetakeTasks tasks, RetakeMedia media, RetakeGeneration generation,
                      AiModelService models, CanvasJson json, CanvasMcpSchemas compiler) {
        this.store = store;
        this.tasks = tasks;
        this.media = media;
        this.generation = generation;
        this.models = models;
        this.json = json;
        for (var operation : values()) {
            schemas.put(operation, compiler.compile(json.object(operation.schema())));
        }
    }

    public ObjectNode execute(RetakeOperation operation, ObjectNode args, CanvasActor actor) {
        MediaIoBoundary.requireOutsideTransaction();
        if (!schemas.get(operation).validate(args).isEmpty()) {
            throw new BusinessException("请检查分镜、素材版本、帧区间及操作参数");
        }
        var scope = new Scope(id(args, "projectId"), id(args, "sceneId"), id(args, "shotId"), actor);
        var request = new Request(scope, operation, args, args.path("requestId").asText(),
                json.hash(List.of(operation, args, actor)));
        if (operation.write) {
            var previous = store.replay(request);
            if (previous != null) {
                return tasks.view(scope, previous);
            }
        }
        var shot = store.shot(scope, operation.write);
        if (operation == INSPECT) {
            return inspect(scope, shot);
        }
        if (operation == STATUS) {
            var draft = store.load(scope, args);
            return tasks.view(scope, draft).put("conflict", draft.expectedVersion != shot.header().version()
                    || media.available(scope, draft.base.mediaId(), MediaKind.VIDEO).filter(draft.base::equals).isEmpty());
        }
        RetakeDraft draft;
        if (operation == OPEN || operation == RESTORE) {
            draft = new RetakeDraft();
            draft.base = new Source(args.get("baseId").textValue(), args.get("baseVersion").intValue());
            draft.current = draft.base;
            draft.expectedVersion = args.get("expectedVersion").intValue();
        } else {
            draft = store.load(scope, args);
        }
        if (operation != CANCEL) {
            store.requireCurrent(scope, shot, draft, false);
        }
        if (operation == OPTIONS) {
            return generation.options(scope, shot, id(args, "modelId"));
        }
        if (operation == PLAN) {
            return json.object(confirmedPlan(scope, shot, draft, args).quote());
        }
        var mutation = prepare(request, draft, shot);
        return tasks.view(scope, store.save(request, draft, mutation));
    }

    private RetakeGeneration.Prepared confirmedPlan(Scope scope, ResourceSnapshot shot, RetakeDraft draft,
                                                     ObjectNode args) {
        var prepared = generation.plan(scope, shot, draft, args);
        var routes = dispatch.routeDigests(scope.projectId(), List.of(scope.shotId()));
        var quote = prepared.quote();
        String confirmation = json.hash(List.of(quote.confirmation(), routes));
        return new RetakeGeneration.Prepared(new RetakeGeneration.Quote(quote.takes(), quote.totalSeconds(),
                quote.noSaving(), confirmation), prepared.model(), prepared.apiHash(), routes);
    }

    private long id(ObjectNode args, String field) {
        try {
            return Long.parseLong(args.get(field).textValue());
        } catch (NumberFormatException invalid) {
            throw new BusinessException("对象编号超出范围");
        }
    }

    private ObjectNode inspect(Scope scope, ResourceSnapshot shot) {
        Source base = store.current(scope, shot, false);
        var info = media.inspect(scope, base);
        var result = json.object(Map.of("base", base, "index", info, "expectedVersion", shot.header().version(),
                "draftIds", store.drafts(scope)));
        result.set("videoReviewStatus", shot.data().get("videoReviewStatus"));
        result.set("videoLocked", shot.data().get("videoLocked"));
        var planned = result.putArray("planned");
        RetakeShots.planned(shot.data(), info).forEach(span -> planned.add(json.object(span)));
        var history = result.putArray("history");
        for (var row : store.history(scope)) {
            var entry = history.addObject().put("version", row.version());
            media.available(scope, MediaReference.id(row.video()), MediaKind.VIDEO)
                    .ifPresent(source -> entry.set("source", json.object(source)));
        }
        var options = result.putArray("models");
        for (var model : models.getListByType(3)) {
            options.addObject().put("id", model.getId().toString()).put("name", model.getName())
                    .put("defaultModel", Boolean.TRUE.equals(model.getDefaultModel()));
        }
        return result;
    }

    private Consumer<RetakeDraft> prepare(Request request, RetakeDraft draft, ResourceSnapshot shot) {
        var scope = request.scope();
        var args = request.input();
        return switch (request.operation()) {
            case OPEN -> {
                var work = range(args.path("work"));
                var points = cuts(work, numbers(args.path("cuts")));
                var index = media.inspect(scope, draft.base);
                index.validateWork(work);
                yield saved -> {
                    saved.work = work;
                    saved.index = index;
                    saved.cuts = points;
                };
            }
            case MARK -> saved -> {
                saved.cuts = cuts(saved.work, numbers(args.path("cuts")));
                saved.previewId = null;
            };
            case BIND -> {
                var source = new Source(args.path("mediaId").asText(), args.path("mediaVersion").intValue());
                media.check(scope, source, MediaKind.VIDEO, false);
                media.requireEditableCandidates(scope, List.of(source));
                var index = media.inspect(scope, source);
                draft.index.compatible(index);
                var selected = range(args.path("target"));
                int inFrame = args.path("inFrame").intValue();
                var parts = split(draft.work, draft.cuts, selected);
                if (inFrame > index.frames() - selected.length()) {
                    throw new BusinessException("候选剩余帧数不足，请前移素材入点或更换候选");
                }
                yield saved -> {
                    media.check(scope, source, MediaKind.VIDEO, true);
                    media.requireEditableCandidates(scope, List.of(source));
                    for (var target : parts) {
                        saved.candidates.add(new Candidate(UUID.randomUUID().toString(), target,
                                inFrame + (target.start() - selected.start()), source, index, null, null, null));
                    }
                };
            }
            case MEASURE -> {
                var item = draft.candidate(args.get("candidateId").textValue());
                var candidates = tasks.prepare(scope, draft, List.of(item.id()));
                yield saved -> {
                    saved.candidates = candidates;
                    media.check(scope, saved.candidate(item.id()).source(), MediaKind.VIDEO, true);
                };
            }
            case GENERATE -> {
                var prepared = confirmedPlan(scope, shot, draft, args);
                String token = args.path("confirmation").textValue();
                if (!token.equals(prepared.quote().confirmation())) {
                    throw new BusinessException(409, "补拍方案已变化，请重新预检并确认生成量");
                }
                var route = dispatch.route(scope.projectId(), scope.shotId());
                if (!route.model().getId().equals(prepared.model().getId())) {
                    throw new BusinessException(409, "请使用当前路由模型重新确认补拍");
                }
                var guides = media.guides(scope, draft.base, prepared.quote().guides(), request.hash());
                yield saved -> generation.submit(scope, saved, prepared, guides, request.hash());
            }
            case PREVIEW, UNDO -> {
                List<Edit> edits;
                if (request.operation() == UNDO) {
                    Range target = range(args.path("target"));
                    edits = draft.edits.stream().filter(edit -> !edit.target().equals(target)).toList();
                    if (edits.size() == draft.edits.size()) {
                        throw new BusinessException("请指定已选用的修订区间");
                    }
                } else {
                    edits = new ArrayList<>();
                    for (var edit : args.get("edits")) {
                        edits.add(new Edit(edit.get("candidateId").asText(), range(edit.get("target")),
                                edit.get("inFrame").intValue()));
                    }
                }
                var candidates = tasks.prepare(scope, draft, edits.stream().map(Edit::candidateId).distinct().toList());
                yield saved -> tasks.preview(scope, saved, candidates, edits, request.hash());
            }
            case CANCEL -> saved -> tasks.cancel(scope, saved, args.get("taskId").textValue());
            case APPLY -> saved -> {
                if (args.get("expectedVersion").intValue() != saved.expectedVersion
                        || !saved.base.equals(new Source(args.get("baseId").textValue(), args.get("baseVersion").intValue()))) {
                    throw new BusinessException(409, "分镜或底片版本不符，请核对后再应用");
                }
                store.apply(request, saved, tasks.verified(scope, saved, args.get("previewId").textValue()));
            };
            case RESTORE -> saved -> store.restore(request, saved);
            default -> throw new IllegalStateException("读取操作不可写入草稿");
        };
    }

    private List<Integer> numbers(JsonNode values) {
        var numbers = new ArrayList<Integer>();
        values.forEach(value -> numbers.add(value.intValue()));
        return numbers;
    }
}

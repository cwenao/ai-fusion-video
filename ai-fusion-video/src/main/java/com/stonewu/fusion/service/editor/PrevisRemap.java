package com.stonewu.fusion.service.editor;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.entity.editor.EditorDocument;
import com.stonewu.fusion.repository.resource.ResourceReadRepository;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static com.stonewu.fusion.service.canvas.model.CanvasValueType.STORYBOARD_SCENE;
import static com.stonewu.fusion.service.editor.EditorProtocol.*;

/** 以业务模块当前的镜头和时码为准。只按人工确认的逐段对应另存个人锁时工程。 */
@Component
@RequiredArgsConstructor
public class PrevisRemap {
    private final EditorAccess access;
    private final EditorCommands commands;
    private final EditorDocuments documents;
    private final EditorPayloads payloads;
    private final ArtifactStore store;
    private final ArtifactFiles files;
    private final ResourceReadRepository resources;
    private final CanvasJson json;

    public record Confirm(@NotNull @PositiveOrZero Integer revision, @NotNull @Pattern(regexp = SHA) String sourceDigest,
                          @NotNull @Pattern(regexp = SHA) String mappingDigest) {
    }

    public record Entry(String sourceId, Ref shot, int startMs, int endMs, String action, String dialogue) {
    }

    public record Preview(Ref scene, boolean candidates, List<Entry> entries, Confirm confirmation) {
    }

    private record Prepared(Preview preview, EditorPayloads.Seed target, ObjectNode content) {
    }

    private EditorDocument authorize(Scope s, String docId) {
        var doc = access.bound(s, docId, true);
        if (!doc.getEditorId().equals("fusion.previs")) {
            throw denied();
        }
        return doc;
    }

    public Preview compare(Scope s, String docId, int revision) throws IOException {
        return prepare(s, docId, revision).preview();
    }

    private Prepared prepare(Scope s, String docId, int revision) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        var doc = authorize(s, docId);
        var base = documents.snapshot(s, docId, revision);
        var header = resources.require(STORYBOARD_SCENE, doc.getSubjectId(), false);
        var scene = new Ref("storyboardScene", doc.getSubjectId().toString(), header.version());
        var target = payloads.seed(s, scene);
        if (target.refs().equals(base.baseRefs())) {
            throw conflict("正式分镜尚未变更。如需拆并，请先在分镜页完成调整");
        }
        var original = payloads.parse(store.read(s.project(), base.contentDigest()));
        var result = target.content().deepCopy();
        var shots = result.required("shots");
        var coverage = original.path("coverage");
        boolean candidates = "free".equals(coverage.path("mode").textValue());
        var sources = candidates ? coverage.required("cuts") : original.required("shots");
        if (sources.size() != shots.size()) {
            throw conflict("镜头数量不一致，请先在分镜页核对拆并结果");
        }
        var entries = new ArrayList<Entry>();
        for (int i = 0; i < shots.size(); i++) {
            var source = sources.get(i);
            var shot = shots.get(i);
            var ref = target.refs().get(i + 1);
            String id = candidates ? source.required("id").textValue() : source.at("/shot/id").textValue();
            if (!candidates && !ref.id().equals(id)) {
                throw conflict("第 " + (i + 1) + " 镜身份或顺序已变更，请重新排镜");
            }
            if (!source.required("startMs").equals(shot.required("startMs"))
                    || !source.required("endMs").equals(shot.required("endMs"))) {
                throw conflict("第 " + (i + 1) + " 镜的起止时间与正式分镜不一致，请核对时长");
            }
            entries.add(new Entry(id, ref, shot.get("startMs").intValue(), shot.get("endMs").intValue(),
                    shot.get("action").textValue(), result.get("sourceWindows").get(i).get("dialogue").textValue()));
        }
        // 拆并后只转移对白机位。原站位和场景片段属于旧分镜，不能按数组下标分给新镜。
        if (!candidates) {
            result.set("positions", original.required("positions"));
            if (original.has("truman")) {
                result.set("truman", original.get("truman"));
            }
        }
        if (original.has("coverage")) {
            var locked = result.putObject("coverage").put("mode", "locked");
            locked.set("names", coverage.required("names"));
            var windows = locked.putArray("windows");
            var cuts = locked.putArray("cuts");
            for (var entry : entries) {
                var view = coverage.required("cuts").get(cuts.size()).required("camera");
                windows.add(entry.dialogue());
                cuts.addObject().put("id", entry.shot().id()).put("kind", "window")
                        .put("startMs", entry.startMs()).put("endMs", entry.endMs()).set("camera", view);
            }
        }
        payloads.validatePrevis(result, target.content(), target.refs(), "locked");
        var digest = json.hash(List.of(docId, revision, base.contentDigest(), scene, entries, result));
        var preview = new Preview(scene, candidates, entries, new Confirm(revision, base.contentDigest(), digest));
        access.bound(s, docId, true);
        return new Prepared(preview, target, result);
    }

    public Object create(Scope s, String docId, Confirm input) throws IOException {
        var prepared = prepare(s, docId, input.revision());
        var preview = prepared.preview();
        if (!input.equals(preview.confirmation())) {
            throw conflict("镜头对应已变化，请重新核对分镜");
        }
        var bytes = json.write(prepared.content()).getBytes(StandardCharsets.UTF_8);
        if (bytes.length > 2 * PART) {
            throw invalid("重建后的预演超过 8 MiB，请精简场次");
        }
        return files.publish(s.project(), bytes, sha -> commands.write(s, "previs.remap/" + docId, input,
                () -> authorize(s, docId), () -> {
                    var doc = access.document(s, docId, true);
                    if (doc.getHeadRev() != input.revision() || !payloads.seed(s, preview.scene()).equals(prepared.target())) {
                        throw conflict("预演或正式分镜已更新，请重新核对");
                    }
                    var branch = EditorDocument.builder().projectId(s.project()).id(id()).authorId(s.user())
                            .editorId(doc.getEditorId()).editorVersion(doc.getEditorVersion()).headRev(0).updatedAt(now())
                            .privateDraft(true).timingMode("locked").originDoc(docId).originRev(input.revision())
                            .subjectKind(preview.scene().kind()).subjectId(doc.getSubjectId())
                            .subjectVersion(preview.scene().version()).build();
                    return documents.initialize(s, branch, prepared.target().refs(), List.of(), sha, bytes.length);
                }));
    }
}

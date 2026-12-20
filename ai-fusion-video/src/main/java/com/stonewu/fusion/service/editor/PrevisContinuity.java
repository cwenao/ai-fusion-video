package com.stonewu.fusion.service.editor;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.entity.editor.EditorDocument;
import com.stonewu.fusion.mapper.editor.EditorDocumentMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.editor.EditorProtocol.Ref;
import com.stonewu.fusion.service.editor.EditorProtocol.Scope;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.resource.StoryboardResourceQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Map;

import static com.stonewu.fusion.service.canvas.model.CanvasValueType.*;
import static com.stonewu.fusion.service.editor.EditorProtocol.*;

@Component
@RequiredArgsConstructor
public class PrevisContinuity {
    private final EditorAccess access;
    private final EditorDocuments documents;
    private final EditorDocumentMapper mapper;
    private final StoryboardResourceQueryService boards;
    private final EditorPayloads payloads;
    private final ArtifactStore store;
    private final CanvasJson json;

    // 只比较同集相邻场次的主工程。个人分支和已分享的备选方案都不能改变接镜基准。
    public Object inspect(Scope s, String docId, int revision) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        var doc = access.bound(s, docId, false);
        if (!doc.getEditorId().equals("fusion.previs") || !doc.getHeadRev().equals(revision)) {
            throw conflict("请先打开最新预演版本");
        }
        var current = documents.snapshot(s, docId, revision);
        var subject = access.subject(s, current.subject());
        var episode = subject.required("episodeId").longValue();
        var scenes = boards.children(STORYBOARD_SCENE, STORYBOARD_EPISODE, episode, s.actor());
        int i = scenes.stream().map(row -> row.required("id").asText()).toList().indexOf(current.subject().id());
        if (i < 0) {
            throw conflict("场次顺序已变化，请重新打开");
        }
        var items = new ArrayList<ObjectNode>();
        if (i > 0) {
            items.add(edge(s, doc.getEditorVersion(), scenes.get(i - 1), true));
        }
        if (i + 1 < scenes.size()) {
            items.add(edge(s, doc.getEditorVersion(), scenes.get(i + 1), false));
        }
        access.bound(s, docId, false);
        return Map.of("items", items);
    }

    private ObjectNode edge(Scope s, String version, ObjectNode scene, boolean previous) throws IOException {
        long id = scene.required("id").longValue();
        var result = json.object(Map.of("previous", previous, "sceneId", Long.toString(id)));
        var shots = boards.children(SHOT, STORYBOARD_SCENE, id, s.actor());
        if (shots.isEmpty()) {
            return result.put("state", "EMPTY");
        }
        var shot = previous ? shots.getLast() : shots.getFirst();
        var ref = new Ref("shot", shot.required("id").asText(), shot.required("version").intValue());
        result.put("shotId", ref.id()).put("formalAction", shot.path("content").asText(""));
        var doc = mapper.selectOne(Wrappers.<EditorDocument>lambdaQuery()
                .eq(EditorDocument::getProjectId, s.project()).eq(EditorDocument::getEditorId, "fusion.previs")
                .eq(EditorDocument::getEditorVersion, version).eq(EditorDocument::getSubjectKind, "storyboardScene")
                .eq(EditorDocument::getSubjectId, id).eq(EditorDocument::getSubjectVersion, scene.required("version").intValue())
                .eq(EditorDocument::getPrivateDraft, false).isNull(EditorDocument::getOriginDoc));
        if (doc == null) {
            return result.put("state", "MISSING");
        }
        var snapshot = documents.snapshot(s, doc.getId(), doc.getHeadRev());
        var boundary = previous ? snapshot.baseRefs().getLast() : snapshot.baseRefs().get(1);
        if (!ref.equals(boundary)) {
            return result.put("state", "STALE");
        }
        var draft = payloads.parse(store.read(s.project(), snapshot.contentDigest()));
        var position = draft.required("positions").required(ref.id());
        var actions = draft.required("shots");
        var action = actions.required(previous ? actions.size() - 1 : 0);
        result.put("revision", doc.getHeadRev()).put("action", action.required("action").textValue());
        result.set("point", position);
        return result.put("state", "READY");
    }
}

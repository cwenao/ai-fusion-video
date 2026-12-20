package com.stonewu.fusion.service.production;

import com.stonewu.fusion.entity.editor.EditorRevision;
import com.stonewu.fusion.mapper.editor.EditorRevisionMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.editor.EditorAccess;
import com.stonewu.fusion.service.editor.EditorProtocol.Ref;
import com.stonewu.fusion.service.editor.EditorProtocol.Scope;
import com.stonewu.fusion.service.editor.EditorProtocol.Snapshot;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.stonewu.fusion.service.editor.EditorProtocol.conflict;
import static com.stonewu.fusion.service.editor.EditorProtocol.denied;
import static com.stonewu.fusion.service.production.ProductionProtocol.positiveId;

/** 关联只用于回看。按分镜身份和顺序核对基线，不能用同名机位或时间比例推断回片。 */
@Component
@RequiredArgsConstructor
class PrevisReferences {
    private final EditorRevisionMapper revisions;
    private final EditorAccess access;
    private final CanvasJson json;

    record Link(String revisionId, String documentId, int revision, Ref subject, String contentDigest) {
    }

    private List<Ref> targets(ProductionScenes.Scene scene) {
        var result = new ArrayList<Ref>();
        result.add(new Ref("storyboardScene", scene.scene().id(), scene.scene().version()));
        for (var shot : scene.shots()) {
            result.add(new Ref("shot", shot.shot().id(), shot.shot().version()));
        }
        return result;
    }

    Object options(Scope s, ProductionScenes.Scene scene, String before) {
        var rows = revisions.sharedPrevis(s.project(), scene.scene().number(), scene.scene().version(),
                json.write(targets(scene)), before == null ? null : positiveId(before));
        var items = rows.stream().limit(10).map(row -> {
            access.document(s, row.getDocId(), false);
            return link(row, json.read(row.getSnapshotJson(), Snapshot.class));
        }).toList();
        return Map.of("items", items, "hasMore", rows.size() > 10);
    }

    Link freeze(Scope s, ProductionScenes.Scene scene, String id) {
        return id == null ? null : resolve(s, scene, id, true);
    }

    void verify(Scope s, ProductionScenes.Scene scene, Link saved) {
        if (!saved.equals(resolve(s, scene, saved.revisionId(), false))) {
            throw conflict("关联的预演修订与记录不符，请核对原工程");
        }
    }

    private Link resolve(Scope s, ProductionScenes.Scene scene, String id, boolean current) {
        var row = revisions.selectById(positiveId(id));
        if (row == null || row.getProjectId() != s.project()) {
            throw denied();
        }
        var doc = access.document(s, row.getDocId(), false);
        var snapshot = json.read(row.getSnapshotJson(), Snapshot.class);
        if (doc.getPrivateDraft() || !"fusion.previs".equals(doc.getEditorId())
                || !"storyboardScene".equals(doc.getSubjectKind()) || doc.getSubjectId() != scene.scene().number()
                || !doc.getSubjectVersion().equals(scene.scene().version()) || !"locked".equals(doc.getTimingMode())
                || current && !doc.getHeadRev().equals(row.getRev())
                || !snapshot.baseRefs().equals(targets(scene))) {
            throw conflict("请重新选择与本场分镜一致的共享锁时预演");
        }
        return link(row, snapshot);
    }

    private Link link(EditorRevision row, Snapshot snapshot) {
        if (!row.getDocId().equals(snapshot.documentId()) || row.getRev() != snapshot.revision()
                || !snapshot.subject().equals(snapshot.baseRefs().getFirst())
                || !row.getProjectId().toString().equals(snapshot.projectId())) {
            throw conflict("预演修订记录不完整，请核对工程");
        }
        return new Link(row.getId().toString(), row.getDocId(), row.getRev(), snapshot.subject(), snapshot.contentDigest());
    }
}

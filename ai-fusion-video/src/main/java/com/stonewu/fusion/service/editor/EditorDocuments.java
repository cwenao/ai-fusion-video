package com.stonewu.fusion.service.editor;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.entity.editor.*;
import com.stonewu.fusion.mapper.editor.*;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.production.PrevisShares;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.ZoneOffset;
import java.util.*;
import java.util.function.Function;

import static com.stonewu.fusion.service.editor.EditorProtocol.*;

@Component
@RequiredArgsConstructor
public class EditorDocuments {
    private final EditorAccess access;
    private final EditorCommands commands;
    private final EditorDocumentMapper documents;
    private final EditorSessionMapper sessions;
    private final EditorRevisionMapper revisions;
    private final EditorArtifactMapper artifacts;
    private final EditorPinMapper pins;
    private final EditorPayloads payloads;
    private final ArtifactStore store;
    private final ArtifactFiles files;
    private final ArtifactCapacity capacity;
    private final PrevisShares shares;
    private final TrumanWorkspace truman;
    private final ArtLayers layers;
    private final CanvasJson json;

    public static <T> Object page(List<T> rows, Function<T, ?> key, Function<T, ?> view) {
        var items = rows.stream().limit(100).toList();
        return Map.of("items", items.stream().map(view).toList(), "hasMore", rows.size() > 100,
                "cursor", items.isEmpty() ? "0" : key.apply(items.getLast()).toString());
    }

    public Object list(Scope s, String kind, Long subject, String after) {
        return list(s, kind, subject, after, true);
    }

    public Object shared(Scope s, String kind, Long subject, String after) {
        return list(s, kind, subject, after, false);
    }

    private Object list(Scope s, String kind, Long subject, String after, boolean includeOwnDrafts) {
        access.project(s, false);
        var rows = documents.selectList(Wrappers.<EditorDocument>lambdaQuery()
                .eq(EditorDocument::getProjectId, s.project())
                .and(q -> q.eq(EditorDocument::getPrivateDraft, false)
                        .or(includeOwnDrafts).eq(includeOwnDrafts, EditorDocument::getAuthorId, s.user()))
                .eq(kind != null, EditorDocument::getSubjectKind, kind)
                .eq(subject != null, EditorDocument::getSubjectId, subject)
                .gt(after != null, EditorDocument::getId, after).orderByAsc(EditorDocument::getId).last("LIMIT 101"));
        return page(rows, EditorDocument::getId, doc -> {
            var view = json.object(Map.of("documentId", doc.getId(), "editorId", doc.getEditorId(),
                    "subject", subject(doc), "headRevision", doc.getHeadRev(), "title",
                    switch (doc.getSubjectKind()) {
                        case "shot" -> "拉片标记";
                        case "scriptScene" -> "剧本修订";
                        case "assetItem" -> "图片编辑";
                        case "storyboardScene" -> "场次预演";
                        default -> throw invalid("工程类型无效");
                    },
                    "updatedAt", doc.getUpdatedAt().toInstant(ZoneOffset.UTC).toString()));
            view.put("editorVersion", doc.getEditorVersion());
            view.put("branch", doc.getOriginDoc() != null).put("privateDraft", doc.getPrivateDraft())
                    .put("timing", doc.getTimingMode()).put("authorId", doc.getAuthorId().toString());
            return view;
        });
    }

    // 项目凭证只允许读取共享修订的摘要。即使由作者签发，也不包含个人分支、会话或文件句柄。
    public Object summary(Scope s, String id, int revision) {
        var doc = access.document(s, id, false);
        if (doc.getPrivateDraft()) {
            throw denied();
        }
        var row = revision(s, id, revision);
        var value = json.read(row.getSnapshotJson(), Snapshot.class);
        var result = json.object(Map.of("documentId", id, "revision", revision, "headRevision", doc.getHeadRev(),
                "editorId", doc.getEditorId(), "editorVersion", doc.getEditorVersion(), "timing", doc.getTimingMode(),
                "subject", value.subject(), "contentDigest", value.contentDigest(), "mediaCount", value.media().size(),
                "targetCount", value.baseRefs().size()));
        if (doc.getEditorId().equals("fusion.previs") && doc.getTimingMode().equals("locked")
                && doc.getHeadRev() == revision) {
            result.put("previsRevisionId", row.getId().toString());
        }
        return result;
    }

    private Ref subject(EditorDocument doc) {
        return new Ref(doc.getSubjectKind(), doc.getSubjectId().toString(), doc.getSubjectVersion());
    }

    public Object history(Scope s, String docId, int after) {
        var doc = access.document(s, docId, false);
        var rows = revisions.selectList(Wrappers.<EditorRevision>lambdaQuery()
                .eq(EditorRevision::getDocId, docId).gt(EditorRevision::getRev, after)
                .orderByAsc(EditorRevision::getRev).last("LIMIT 101"));
        return page(rows, EditorRevision::getRev, row -> Map.of("revision", row.getRev(), "authorId",
                row.getAuthorId().toString(), "editorVersion", doc.getEditorVersion(), "schemaVersion", 1,
                "contentDigest", json.read(row.getSnapshotJson(), Snapshot.class).contentDigest(),
                "createdAt", row.getCreatedAt().toInstant(ZoneOffset.UTC).toString()));
    }

    private EditorRevision revision(Scope s, String docId, int rev) {
        var row = revisions.selectOne(Wrappers.<EditorRevision>lambdaQuery().eq(EditorRevision::getProjectId, s.project())
                .eq(EditorRevision::getDocId, docId).eq(EditorRevision::getRev, rev));
        if (row == null) {
            throw new BusinessException(404, "未找到指定工程版本");
        }
        return row;
    }

    public Snapshot snapshot(Scope s, String docId, int rev) {
        return json.read(revision(s, docId, rev).getSnapshotJson(), Snapshot.class);
    }

    public Snapshot read(Scope s, String docId, int rev) {
        access.bound(s, docId, false);
        return snapshot(s, docId, rev);
    }

    public byte[] sceneFile(Scope s, String docId, int revision, int slot) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        access.sceneSource(s, docId);
        var bytes = truman.file(snapshot(s, docId, revision), slot);
        access.sceneSource(s, docId);
        return bytes;
    }

    public byte[] sceneArchive(Scope s, String docId, int revision, boolean original) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        access.sceneSource(s, docId);
        var archive = truman.download(s, snapshot(s, docId, revision), original);
        access.sceneSource(s, docId);
        return archive;
    }

    private ObjectNode authorizeOpen(Scope s, Open input) {
        var project = access.project(s, input.mode().equals("edit"));
        var descriptor = access.descriptor(project, input.editorId(), input.editorVersion());
        if (descriptor.required("subjects").valueStream().noneMatch(node -> node.asText().equals(input.subject().kind()))
                || descriptor.required("entries").valueStream().noneMatch(node -> node.asText().equals(input.entry()))) {
            throw invalid("此编辑器不支持当前对象或入口");
        }
        if ((input.documentId() != null && input.branchFrom() != null)
                || (input.mode().equals("read") && input.documentId() == null)) {
            throw invalid("请选择已有工程，或使用编辑权限创建分支");
        }
        String source = input.branchFrom() == null ? input.documentId() : input.branchFrom().documentId();
        if (input.timing().equals("free") && (source == null || !input.editorId().equals("fusion.previs"))) {
            throw invalid("自由试排需要从已有预演工程另存分支");
        }
        if (source != null) {
            var doc = access.document(s, source, input.branchFrom() == null && input.mode().equals("edit"));
            if (!doc.getEditorId().equals(input.editorId()) || !subject(doc).equals(input.subject())) {
                throw denied();
            }
            var branch = input.branchFrom();
            boolean share = branch != null && branch.shareDigest() != null;
            if (branch != null && branch.frameIds() != null && (!share || !doc.getEditorId().equals("fusion.previs"))) {
                throw invalid("只能在分享个人预演时选择附件");
            }
            if (branch != null && branch.layerDigests() != null && !share) {
                throw invalid("请先选择要分享的修订");
            }
            if (share && !doc.getPrivateDraft()) {
                throw invalid("请从个人分支选择要分享的版本");
            }
            if (!doc.getTimingMode().equals(input.timing())
                    && (branch == null || share || !input.timing().equals("free"))) {
                throw invalid("工程的时码模式不能直接更改");
            }
        }
        return descriptor;
    }

    public Object open(Scope s, Open input) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        var descriptor = authorizeOpen(s, input);
        var branch = input.branchFrom();
        if (branch != null && branch.shareDigest() != null) {
            var source = snapshot(s, branch.documentId(), branch.revision());
            truman.sharing(source, branch.trumanDigest());
            var confirmed = source.layerFiles().stream().map(LayerFile::sha256).toList();
            if (!Objects.equals(confirmed.isEmpty() ? null : confirmed, branch.layerDigests())) {
                throw conflict("请确认分享本版的全部图层原件");
            }
        }
        var seed = input.documentId() == null && input.branchFrom() == null ? payloads.seed(s, input.subject()) : null;
        if (seed == null) {
            return register(s, input, descriptor, null, null, 0);
        }
        var bytes = json.write(seed.content()).getBytes(StandardCharsets.UTF_8);
        return files.publish(s.project(), bytes, sha -> register(s, input, descriptor, seed, sha, bytes.length));
    }

    private Object register(Scope s, Open input, ObjectNode descriptor, EditorPayloads.Seed seed, String sha, int size) {
        return commands.write(s, "open", input, () -> authorizeOpen(s, input), () -> {
            var project = access.project(s, false);
            String docId = input.documentId();
            if (seed != null) {
                // 同场或同一镜头两人同时首次打开时，在项目锁内复查主工程，避免产生互不可见的双份草稿。
                var shared = documents.selectOne(Wrappers.<EditorDocument>lambdaQuery()
                        .eq(EditorDocument::getProjectId, s.project()).isNull(EditorDocument::getOriginDoc)
                        .eq(EditorDocument::getEditorId, input.editorId()).eq(EditorDocument::getEditorVersion, input.editorVersion())
                        .eq(EditorDocument::getSubjectKind, input.subject().kind()).eq(EditorDocument::getSubjectId, input.subject().number())
                        .eq(EditorDocument::getSubjectVersion, input.subject().version())
                        .orderByDesc(EditorDocument::getUpdatedAt).last("LIMIT 1"));
                if (shared != null) {
                    docId = shared.getId();
                }
            }
            if (docId == null) {
                docId = id();
                var doc = EditorDocument.builder().projectId(s.project()).authorId(s.user()).id(docId)
                        .editorId(input.editorId()).editorVersion(input.editorVersion()).headRev(0).updatedAt(now())
                        .timingMode(input.timing()).privateDraft(input.branchFrom() != null && input.branchFrom().shareDigest() == null)
                        .subjectKind(input.subject().kind()).subjectId(input.subject().number())
                        .subjectVersion(input.subject().version()).build();
                if (seed != null) {
                    if (!seed.equals(payloads.seed(s, input.subject()))) {
                        throw conflict("场次已更新，请重新打开");
                    }
                    initialize(s, doc, seed.refs(), seed.sources(), sha, size);
                } else {
                    var origin = input.branchFrom();
                    var base = snapshot(s, origin.documentId(), origin.revision());
                    if (origin.shareDigest() != null && !base.contentDigest().equals(origin.shareDigest())) {
                        throw conflict("分享摘要与所选修订不符");
                    }
                    doc.setOriginDoc(origin.documentId());
                    doc.setOriginRev(origin.revision());
                    documents.insert(doc);
                    append(s, new Snapshot(base.projectId(), docId, 0, 1, base.subject(), base.baseRefs(),
                            base.media(), base.contentDigest(), base.payloadId(), base.layerFiles()));
                    if (origin.frameIds() != null) {
                        shares.copy(s, base, docId, origin.frameIds());
                    }
                }
            }
            var doc = access.document(s, docId, false);
            var head = snapshot(s, docId, doc.getHeadRev());
            if (input.focus() != null && input.focus().shotId() != null && head.baseRefs().stream()
                    .noneMatch(r -> r.kind().equals("shot") && r.id().equals(input.focus().shotId()))) {
                throw invalid("选中的镜头不在此工程内");
            }
            var session = EditorSession.builder().id(id()).projectId(s.project()).docId(docId).actorId(s.user())
                    .teamId(s.actor().teamId()).modeCode(input.mode()).epoch(project.getEpoch())
                    .expiresAt(now().plusMinutes(15)).closed(false).build();
            sessions.insert(session);
            return Map.of("descriptor", descriptor, "sessionId", session.getId(), "epoch", session.getEpoch(),
                    "snapshot", head, "mode", input.mode(), "focus", input.focus() == null ? Map.of() : input.focus(),
                    "privateDraft", doc.getPrivateDraft(), "timing", doc.getTimingMode(), "expiresAt", session.getExpiresAt().toInstant(ZoneOffset.UTC).toString(),
                    "grants", access.grants(s, doc, input.mode().equals("edit")));
        });
    }

    Snapshot initialize(Scope s, EditorDocument doc, List<Ref> refs, List<Source> sources, String sha, int size) {
        String docId = doc.getId();
        capacity.reserve(s.project(), size, false);
        documents.insert(doc);
        String objectId = id();
        artifacts.insert(EditorArtifact.builder().id(objectId).projectId(s.project()).docId(docId)
                .authorId(s.user()).purpose("document").mime("application/json").digest(sha)
                .byteCount(size).partCount(1).ready(true).createdAt(now()).build());
        return append(s, new Snapshot(Long.toString(s.project()), docId, 0, 1, subject(doc), refs,
                sources, sha, objectId, List.of()));
    }

    public Object change(Scope s, SessionOp op) {
        return commands.write(s, "session/" + s.session(), op, () -> access.session(s, false), () -> {
            var row = access.session(s, false);
            if (op.action().equals("RENEW")) {
                row.setExpiresAt(now().plusMinutes(15));
            } else {
                row.setClosed(true);
            }
            sessions.updateById(row);
            return Map.of("id", row.getId(), "revision", row.getEpoch(), "state", row.getClosed() ? "CLOSED" : "ACTIVE");
        });
    }

    private Snapshot append(Scope s, Snapshot value) {
        revisions.insert(EditorRevision.builder().projectId(s.project()).docId(value.documentId()).rev(value.revision())
                .snapshotJson(json.write(value)).payloadId(value.payloadId()).authorId(s.user()).createdAt(now()).build());
        int slot = 0;
        for (var source : value.media()) {
            payloads.checkSource(s, source);
            pins.insert(EditorPin.builder().projectId(s.project()).docId(value.documentId()).rev(value.revision())
                    .slotNo(slot++).mediaId(source.mediaId()).mediaVersion(source.version()).digest(source.sha256()).build());
        }
        commands.documentEvent(value.documentId(), "document.changed", value.documentId(), value.revision());
        return value;
    }

    public Object commit(Scope s, String docId, Commit input) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        access.bound(s, docId, true);
        if (!input.operationId().equals(s.key())) {
            throw invalid("保存操作编号与请求不一致");
        }
        var base = snapshot(s, docId, input.expectedRevision());
        if (!base.baseRefs().equals(input.baseObjectVersions())) {
            throw conflict("工程基线不匹配，请重新比较");
        }
        store.sealed(s, input.draftObjectId(), "document", input.contentDigest());
        var bytes = store.read(s.project(), input.contentDigest());
        if (base.subject().kind().equals("storyboardScene")) {
            truman.validate(s, base, bytes);
        }
        var files = base.subject().kind().equals("assetItem") ? layers.prepare(s, base, payloads.parse(bytes))
                : List.<LayerFile>of();
        return commands.write(s, "commit/" + docId, input, () -> access.action(s, docId, "draft.save"), () -> {
            store.sealed(s, input.draftObjectId(), "document", input.contentDigest());
            layers.bind(s, base, files);
            return advance(s, base, base.baseRefs(), input.contentDigest(), input.draftObjectId(), files);
        });
    }

    public record ArtParent(Ref parent, String name) {
    }

    public ArtParent artParent(Scope s, String docId) {
        var doc = access.bound(s, docId, true);
        var parent = currentParent(s, snapshot(s, docId, doc.getHeadRev()));
        return new ArtParent(parent, access.subject(s, parent).required("name").asText());
    }

    // 只能更新同一个父资产的版本。子项或原图变化后必须从新的造型入口创建工程。
    private Ref currentParent(Scope s, Snapshot base) {
        if (!base.subject().kind().equals("assetItem")) {
            throw denied();
        }
        var current = payloads.seed(s, base.subject());
        var parent = current.refs().getLast();
        if (!parent.id().equals(base.baseRefs().getLast().id()) || !current.sources().equals(base.media())) {
            throw conflict("造型或原图已变更，请从资产页重新打开");
        }
        return parent;
    }

    public Object updateArtParent(Scope s, String docId, ArtParentUpdate input) {
        return commands.write(s, "art.parent/" + docId, input, () -> access.bound(s, docId, true), () -> {
            var base = snapshot(s, docId, input.revision());
            if (!base.contentDigest().equals(input.digest())) {
                throw conflict("图片工程已更新，请重新核对");
            }
            var parent = currentParent(s, base);
            if (!parent.equals(input.parent()) || parent.equals(base.baseRefs().getLast())) {
                throw conflict("父资产版本不匹配，请重新核对");
            }
            return advance(s, base, List.of(base.subject(), parent), base.contentDigest(), base.payloadId(), base.layerFiles());
        });
    }

    private Snapshot advance(Scope s, Snapshot base, List<Ref> refs, String digest, String payloadId,
                             List<LayerFile> files) {
        int next = base.revision() + 1;
        int updated = documents.update(Wrappers.<EditorDocument>lambdaUpdate()
                .eq(EditorDocument::getProjectId, s.project()).eq(EditorDocument::getId, base.documentId())
                .eq(EditorDocument::getHeadRev, base.revision()).set(EditorDocument::getHeadRev, next)
                .set(EditorDocument::getUpdatedAt, now()));
        if (updated != 1) {
            throw conflict("已有新版本，请比较修改或另存分支");
        }
        return append(s, new Snapshot(base.projectId(), base.documentId(), next, base.schemaVersion(),
                base.subject(), refs, base.media(), digest, payloadId, files));
    }
}

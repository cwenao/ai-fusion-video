package com.stonewu.fusion.service.editor;

import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.entity.editor.EditorArtifact;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static com.stonewu.fusion.service.editor.EditorProtocol.*;

@Component
@RequiredArgsConstructor
class TrumanWorkspace {
    // Toonflow 2112d7cd 的 characterAnimationData.json，Quaternius UAL 1、2 及转换记录。
    static final String LIBRARY_MIME = "application/vnd.fusion.poses+json";
    static final String LIBRARY_SHA = "8c8bc71de507f232784f58e0c3cc652f4d2cf2c452229986771455ad58181f3d";
    private final EditorAccess access;
    private final ArtifactStore store;
    private final EditorPayloads payloads;

    private JsonNode world(Snapshot snapshot) throws IOException {
        if (!snapshot.subject().kind().equals("storyboardScene")) {
            throw denied();
        }
        return payloads.parse(store.read(Long.parseLong(snapshot.projectId()), snapshot.contentDigest())).path("truman");
    }

    void sharing(Snapshot snapshot, String expected) throws IOException {
        if (snapshot.subject().kind().equals("storyboardScene")) {
            var value = world(snapshot);
            if (!Objects.equals(expected, value.at("/scene/sha256").textValue())) {
                throw conflict("请确认随本版分享 Toonflow 场景及全部原件");
            }
        } else if (expected != null) {
            throw invalid("该工程不含 Toonflow 场景");
        }
    }

    // 首次登记时校验文件归属；后续修订和分支只允许沿用同一组不可变引用。
    void validate(Scope s, Snapshot base, byte[] bytes) throws IOException {
        var draft = payloads.parse(bytes);
        var next = draft.path("truman");
        var previous = world(base);
        if (next.isMissingNode() && previous.isMissingNode()) {
            return;
        }
        var models = next.path("models");
        if (next.size() != 3 + (next.has("library") ? 1 : 0) + (next.has("links") ? 1 : 0) + (next.has("motion") ? 1 : 0)
                || !next.path("scene").isObject() || !models.isArray() || models.size() > 16) {
            throw invalid("请保留已导入的场景和完整模型清单");
        }
        JsonNode scene;
        if (previous.isMissingNode()) {
            if (!access.bound(s, base.documentId(), true).getPrivateDraft() || !next.path("edits").isEmpty()
                    || !next.path("links").isEmpty() || next.has("motion")) {
                throw invalid("请先在个人分支导入未经修改的场景");
            }
            scene = bind(s, next);
        } else if (!next.get("scene").equals(previous.get("scene")) || !models.equals(previous.get("models"))
                || !next.path("library").equals(previous.path("library"))) {
            throw conflict("导入原件不能替换，请从导入前的版本另存分支");
        } else {
            scene = TrumanScene.parse(store.read(s.project(), next.at("/scene/sha256").asText()));
        }
        var changes = TrumanScene.changes(scene, next.path("edits"));
        TrumanMotion.apply(scene, next.path("motion"), changes, new HashMap<>());
        TrumanScene.links(scene, next.path("links"), draft.path("shots"));
    }

    private EditorArtifact sealed(Scope s, JsonNode file, String mime) {
        boolean model = mime.equals("model/gltf-binary");
        if (file.size() != (model ? 3 : 2) || !file.path("objectId").asText().matches("[0-9a-f-]{36}")
                || !file.path("sha256").asText().matches(SHA)) {
            throw invalid("请核对场景附件和摘要");
        }
        var artifact = store.sealed(s, file.get("objectId").textValue(), "truman", file.get("sha256").asText());
        if (!artifact.getMime().equals(mime)) {
            throw invalid("请核对模型和场景的文件类型");
        }
        return artifact;
    }

    private JsonNode bind(Scope s, JsonNode pack) throws IOException {
        var file = sealed(s, pack.get("scene"), "application/json");
        var scene = TrumanScene.parse(store.read(s.project(), file.getDigest()));
        int bytes = file.getByteCount();
        if (pack.has("library")) {
            var library = sealed(s, pack.get("library"), LIBRARY_MIME);
            bytes += library.getByteCount();
            store.read(s.project(), library.getDigest());
        }
        var models = new HashMap<String, EditorArtifact>();
        for (var model : pack.get("models")) {
            var row = sealed(s, model, "model/gltf-binary");
            if (!model.path("path").isTextual() || models.put(model.get("path").textValue(), row) != null) {
                throw invalid("请核对重复的模型路径");
            }
            bytes += row.getByteCount();
            if (bytes > 8 * PART) {
                throw invalid("场景、模型和动作库合计不能超过 32 MiB");
            }
            store.read(s.project(), row.getDigest());
        }
        var used = new HashSet<String>();
        for (var item : scene.get("objects")) {
            var asset = item.get("asset");
            if (asset.has("path")) {
                String path = asset.get("path").asText();
                var model = models.get(path);
                if (model == null || asset.has("sha256") && !asset.get("sha256").asText().equals(model.getDigest())
                        || asset.has("bytes") && !asset.get("bytes").equals(scene.numberNode(model.getByteCount()))) {
                    throw invalid("模型缺失或与场景登记的文件不一致，请核对原件");
                }
                used.add(path);
            }
        }
        if (used.size() != models.size()) {
            throw invalid("请移除场景未使用的模型");
        }
        return scene;
    }

    private JsonNode committed(Snapshot snapshot) throws IOException {
        var pack = world(snapshot);
        if (pack.isMissingNode()) {
            throw invalid("此版本没有导入场景");
        }
        return pack;
    }

    byte[] file(Snapshot snapshot, int slot) throws IOException {
        var value = committed(snapshot);
        var file = switch (slot) {
            case 0 -> value.get("scene");
            case 17 -> value.get("library");
            default -> value.get("models").get(slot - 1);
        };
        if (slot < 0 || file == null) {
            throw invalid("此版本没有该附件");
        }
        return store.read(Long.parseLong(snapshot.projectId()), file.get("sha256").textValue());
    }

    byte[] download(Scope s, Snapshot snapshot, boolean original) throws IOException {
        var pack = committed(snapshot);
        var bytes = store.read(s.project(), pack.at("/scene/sha256").asText());
        var buffer = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(buffer)) {
            zip.putNextEntry(new ZipEntry("scene.json"));
            zip.write(original ? bytes : TrumanScene.export(bytes, pack));
            zip.closeEntry();
            if (pack.has("library")) {
                access.bound(s, snapshot.documentId(), false);
                zip.putNextEntry(new ZipEntry("characterAnimationData.json"));
                zip.write(store.read(s.project(), pack.at("/library/sha256").asText()));
                zip.closeEntry();
            }
            for (var model : pack.get("models")) {
                access.bound(s, snapshot.documentId(), false);
                zip.putNextEntry(new ZipEntry(model.get("path").textValue()));
                zip.write(store.read(s.project(), model.get("sha256").textValue()));
                zip.closeEntry();
            }
        }
        return buffer.toByteArray();
    }
}

package com.stonewu.fusion.service.editor;

import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.media.MediaResourceQueries;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.mapper.editor.EditorDocumentMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.editor.EditorProtocol.Ref;
import com.stonewu.fusion.service.editor.EditorProtocol.Scope;
import com.stonewu.fusion.service.resource.ScriptFields;
import com.stonewu.fusion.service.resource.model.ResourcePatchCommand;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Map;

import static com.stonewu.fusion.service.canvas.model.CanvasValueType.SCRIPT_SCENE;
import static com.stonewu.fusion.service.editor.EditorProtocol.*;

/** 仅修订描述和原有对白文字。角色、资产、类型、顺序和其他字段从正式场次原样取回。 */
@Component
@RequiredArgsConstructor
public class WritingRevisions {
    private final CanvasJson json;
    private final EditorDocumentMapper mapper;
    private final ScriptFields fields;
    private final EditorAccess access;
    private final MediaResourceQueries media;

    public record Window(String episodeId, int episodeVersion, String sceneId, String shotId, int version,
                         int startMs, int endMs) {
    }

    public record ShotWindow(String episodeId, int episodeVersion, int episodeNumber, String sceneId, String shotId,
                             int version, int startMs, int endMs, String excerpt) {
        Window ref() {
            return new Window(episodeId, episodeVersion, sceneId, shotId, version, startMs, endMs);
        }
    }

    private ObjectNode context(Scope s, long sceneId, int version, int page, String capability) {
        if (sceneId < 1 || version < 0 || page < 0 || page > Integer.MAX_VALUE / 20) {
            throw invalid("请核对剧本场次、版本和页码");
        }
        var session = access.session(s, false);
        var document = access.document(s, session.getDocId(), false);
        if (!document.getEditorId().equals("fusion.writing") || document.getSubjectId() != sceneId
                || document.getSubjectVersion() != version || !access.grants(s, document, false).contains(capability)) {
            throw denied();
        }
        return access.subject(s, new Ref("scriptScene", Long.toString(sceneId), version));
    }

    public record Material(String assetName, String itemId, String itemName, int version, String imageUrl) {
    }

    public Object materials(Scope s, long sceneId, int version, int page) {
        var scene = context(s, sceneId, version, page, "media.preview");
        var ids = new LinkedHashSet<Long>();
        for (var key : List.of("characterAssetIds", "propAssetIds")) {
            for (var entry : scene.path(key)) {
                ids.add(ScriptFields.positiveId(entry, key));
            }
        }
        if (scene.hasNonNull("sceneAssetId")) {
            ids.add(ScriptFields.positiveId(scene.get("sceneAssetId"), "sceneAssetId"));
        }
        for (var dialogue : scene.path("dialogues")) {
            if (dialogue.hasNonNull("character_asset_id")) {
                ids.add(ScriptFields.positiveId(dialogue.get("character_asset_id"), "character_asset_id"));
            }
        }
        if (ids.isEmpty()) {
            return Map.of("items", List.of(), "hasMore", false);
        }
        var rows = mapper.materials(s.project(), List.copyOf(ids), page * 20);
        var items = rows.stream().limit(20).map(row -> {
            var view = json.object(row);
            view.remove("imageUrl");
            if (MediaReference.managed(row.imageUrl())) {
                var file = media.get(MediaReference.id(row.imageUrl()), s.actor());
                if (!Objects.equals(file.projectId(), s.project())) {
                    throw denied();
                }
                if (!file.state().equals("READY")) {
                    return view.put("status", "UNAVAILABLE");
                }
                if (!file.content().kind().name().equals("IMAGE")) {
                    throw invalid("造型图片类型不符，请重新绑定图片");
                }
                return view.put("status", "READY").put("mediaId", file.id()).put("mediaVersion", file.version());
            }
            return view.put("status", row.imageUrl() == null || row.imageUrl().isBlank() ? "EMPTY" : "UNMANAGED");
        }).toList();
        return Map.of("items", items, "hasMore", rows.size() > 20);
    }

    public Object windows(Scope s, long sceneId, int version, int page) {
        var scene = context(s, sceneId, version, page, "document.read");
        var rows = mapper.windows(s.project(), scene.required("episodeId").longValue(), page * 20, null);
        return Map.of("items", rows.stream().limit(20).map(row -> Map.of("window", row.ref(),
                "episodeNumber", row.episodeNumber(), "excerpt", Objects.toString(row.excerpt(), ""))).toList(),
                "hasMore", rows.size() > 20);
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Edit(int line, String label, String before, String after, String comment, Window window) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Impact(String episodeId, int episodeNumber, long shots, Integer version) {
    }

    public record Changes(String reason, List<Edit> edits, List<Impact> impacts) {
    }

    ObjectNode seed(ObjectNode scene) {
        var original = json.object(Map.of("description", scene.path("sceneDescription").asText("")));
        var body = json.object(Map.of("schema", 1, "description", original.path("description"), "reason", ""));
        var lines = body.putArray("lines");
        var source = original.putArray("lines");
        if (scene.hasNonNull("dialogues")) {
            var list = scene.get("dialogues");
            fields.values(SCRIPT_SCENE, json.object(Map.of("dialogues", list)));
            for (var item : list) {
                String label = switch (item.get("type").intValue()) {
                    case 1 -> item.path("character_name").asText("对白");
                    case 2 -> "动作";
                    case 3 -> "旁白";
                    case 4 -> "镜头指令";
                    case 5 -> "环境描写";
                    default -> throw invalid("请核对原剧本的对白类型");
                };
                source.addObject().put("label", label).put("text", item.get("content").textValue());
                lines.add(item.get("content").textValue());
            }
        }
        body.set("original", original);
        return body;
    }

    void validate(ObjectNode draft, ObjectNode base) {
        var lines = draft.path("lines");
        int expected = 5 + (draft.has("notes") ? 1 : 0) + (draft.has("windows") ? 1 : 0);
        if (draft.size() != expected || !base.required("original").equals(draft.get("original"))
                || !lines.isArray() || lines.size() != base.path("lines").size()
                || !EditorPayloads.text(draft.path("reason"), 2000)
                || !EditorPayloads.text(draft.path("description"), 65535)) {
            throw invalid("请核对原文、场景描述和修订理由");
        }
        if (draft.has("windows")) {
            var windows = draft.path("windows");
            if (!windows.isObject() || windows.isEmpty() || windows.size() > Math.min(500, lines.size())) {
                throw invalid("每场最多引用 500 处对白时段");
            }
            for (var entry : windows.properties()) {
                var value = entry.getValue();
                if (!entry.getKey().matches("[1-9][0-9]{0,8}") || Integer.parseInt(entry.getKey()) > lines.size()
                        || !value.isObject() || value.size() != 7
                        || List.of("episodeId", "sceneId", "shotId").stream().anyMatch(field ->
                            !value.path(field).isTextual() || !value.path(field).asText().matches("[1-9][0-9]{0,18}"))
                        || List.of("version", "episodeVersion", "startMs", "endMs").stream().anyMatch(field ->
                            !value.path(field).isInt() || value.path(field).intValue() < 0)
                        || value.path("endMs").intValue() <= value.path("startMs").intValue()) {
                    throw invalid("请重新选择对白时段");
                }
            }
        }
        if (draft.has("notes")) {
            var notes = draft.path("notes");
            if (!notes.isObject() || notes.isEmpty() || notes.size() > lines.size() + 1) {
                throw invalid("请核对剧本批注的行号");
            }
            for (var entry : notes.properties()) {
                String id = entry.getKey();
                var note = entry.getValue();
                if (!id.matches("0|[1-9][0-9]{0,8}") || Integer.parseInt(id) > lines.size()
                        || !note.isObject() || note.isEmpty()
                        || note.size() != (note.has("comment") ? 1 : 0) + (note.has("alternative") ? 1 : 0)
                        || note.has("comment") && !EditorPayloads.text(note.path("comment"), 2000)
                        || note.has("alternative") && !EditorPayloads.text(note.path("alternative"), 65535)) {
                    throw invalid("请核对批注和备选文本，移除链接");
                }
            }
        }
        for (var line : lines) {
            if (!EditorPayloads.text(line, 65535)) {
                throw invalid("请核对对白长度并移除链接");
            }
        }
    }

    Changes compare(Scope s, ObjectNode draft, ObjectNode scene) {
        var original = draft.required("original");
        var edits = new ArrayList<Edit>();
        String description = draft.get("description").textValue();
        if (!original.get("description").textValue().equals(description)) {
            edits.add(new Edit(-1, "场景描述", original.get("description").textValue(), description,
                    draft.at("/notes/0/comment").textValue(), null));
        }
        for (int i = 0; i < draft.get("lines").size(); i++) {
            JsonNode old = original.get("lines").get(i);
            String after = draft.get("lines").get(i).textValue();
            if (!old.get("text").textValue().equals(after)) {
                if (after.isBlank()) {
                    throw invalid("请填写修改后的对白");
                }
                var key = Integer.toString(i + 1);
                var window = draft.path("windows").path(key);
                edits.add(new Edit(i, old.get("label").textValue(), old.get("text").textValue(), after,
                        draft.path("notes").path(key).path("comment").textValue(),
                        window.isMissingNode() ? null : json.read(window.toString(), Window.class)));
            }
        }
        String reason = draft.get("reason").textValue().strip();
        if (edits.isEmpty() || reason.isEmpty()) {
            throw invalid("请先修改原文并填写修订理由");
        }
        var changes = new Changes(reason, edits, impacts(s, scene));
        verifyWindows(s, changes, scene);
        fields.values(SCRIPT_SCENE, patch(changes, scene));
        return changes;
    }

    private List<Impact> impacts(Scope s, ObjectNode scene) {
        return mapper.impacts(s.project(), scene.required("episodeId").longValue());
    }

    private void verifyWindows(Scope s, Changes changes, ObjectNode scene) {
        var requested = changes.edits().stream().map(Edit::window).filter(Objects::nonNull).distinct().toList();
        if (requested.isEmpty()) {
            return;
        }
        var actual = new HashMap<String, Window>();
        var shots = requested.stream().map(Window::shotId).toList();
        for (var row : mapper.windows(s.project(), scene.required("episodeId").longValue(), 0, shots)) {
            actual.put(row.shotId(), row.ref());
        }
        if (requested.stream().anyMatch(window -> !window.equals(actual.get(window.shotId())))) {
            throw conflict("对白关联镜头或时段已变化，请重新选择并送审");
        }
    }

    void verify(Scope s, Changes changes, ObjectNode current) {
        if (!changes.impacts().equals(impacts(s, current))) {
            // 早期提案只带镜头总数，不能据此断言同数量的分镜仍为已核对版本。
            throw conflict("关联分集版本不符，请核对当前分镜并重新送审");
        }
        verifyWindows(s, changes, current);
    }

    ResourcePatchCommand command(String id, Ref ref, Changes changes, ObjectNode current) {
        return new ResourcePatchCommand("script-review:" + id, SCRIPT_SCENE, ref.number(), ref.version(),
                patch(changes, current));
    }

    private ObjectNode patch(Changes changes, ObjectNode scene) {
        var patch = json.object(Map.of());
        ArrayNode lines = null;
        for (var edit : changes.edits()) {
            if (edit.line() == -1) {
                patch.put("sceneDescription", edit.after());
            } else {
                if (lines == null) {
                    lines = (ArrayNode) scene.required("dialogues").deepCopy();
                    patch.set("dialogues", lines);
                }
                ((ObjectNode) lines.get(edit.line())).put("content", edit.after());
            }
        }
        return patch;
    }
}

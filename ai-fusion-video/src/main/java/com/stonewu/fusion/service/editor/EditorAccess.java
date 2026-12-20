package com.stonewu.fusion.service.editor;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.entity.editor.*;
import com.stonewu.fusion.mapper.editor.*;
import com.stonewu.fusion.repository.resource.ResourceReadRepository;
import com.stonewu.fusion.service.canvas.CanvasAccessPolicy;
import com.stonewu.fusion.service.canvas.CanvasJson;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

import static com.stonewu.fusion.service.canvas.model.CanvasValueType.*;
import static com.stonewu.fusion.service.editor.EditorProtocol.*;

@Component
public class EditorAccess {
    private final CanvasAccessPolicy access;
    private final ResourceReadRepository resources;
    private final EditorProjectMapper projects;
    private final EditorDocumentMapper documents;
    private final EditorSessionMapper sessions;
    private final EditorCommands commands;
    private final CanvasJson json;
    private final Set<Long> pilots;
    private final Set<String> revoked;
    private final Map<String, ObjectNode> registry = new LinkedHashMap<>();

    public EditorAccess(CanvasAccessPolicy access, ResourceReadRepository resources, EditorProjectMapper projects,
                        EditorDocumentMapper documents, EditorSessionMapper sessions, EditorCommands commands,
                        CanvasJson json, @Value("${app.editor.pilot-projects:}") Set<Long> pilots,
                        @Value("${app.editor.revoked-bundles:}") Set<String> revoked) throws IOException {
        this.access = access;
        this.resources = resources;
        this.projects = projects;
        this.documents = documents;
        this.sessions = sessions;
        this.commands = commands;
        this.json = json;
        this.pilots = pilots;
        if (revoked.stream().anyMatch(digest -> !digest.matches(SHA))) {
            throw new IllegalArgumentException("撤销清单必须填写完整的编辑器摘要");
        }
        this.revoked = Set.copyOf(revoked);
        String manifest = new ClassPathResource("editor-catalog.json").getContentAsString(StandardCharsets.UTF_8);
        for (var descriptor : json.read(manifest, ObjectNode[].class)) {
            registry.put(descriptor.required("editorId").asText(), descriptor);
        }
    }

    // 入口项目只用于鉴权。个人待办按当前身份重新计算可见的试点交集，不接收客户端项目列表。
    public List<Long> taskProjects(Scope s, boolean all, boolean review) {
        project(s, false);
        List<Long> visible = all ? access.readableProjects(s.actor()) : List.of(s.project());
        return visible.stream().filter(pilots::contains)
                .filter(id -> !review || access.canManageProject(id, s.actor())).toList();
    }

    public Object catalog(Scope s) {
        access.requireProject(s.project(), s.actor());
        var row = projects.selectById(s.project());
        if (row == null || !pilots.contains(s.project())) {
            return Map.of("catalogRevision", 0, "projectEpoch", 0, "editors", List.of());
        }
        return Map.of("catalogRevision", row.getEpoch(), "projectEpoch", row.getEpoch(), "editors",
                releases(row).properties().stream().map(e -> resolve(row, e.getKey())).toList());
    }

    public Object permissions(Scope s) {
        boolean manager = access.canManageProject(s.project(), s.actor());
        var row = projects.selectById(s.project());
        boolean eligible = pilots.contains(s.project());
        return Map.of("mode", row == null || !eligible ? "LEGACY" : row.getModeCode(),
                "canEdit", eligible && row != null && row.getModeCode().equals("STUDIO")
                        && access.canEditProject(s.project(), s.actor()),
                "canManage", manager && eligible, "epoch", row == null ? 0 : row.getEpoch(),
                "releases", row == null ? Map.of() : releases(row));
    }

    private boolean readable(ObjectNode descriptor, String version) {
        if (descriptor.required("editorVersion").asText().equals(version)) {
            return true;
        }
        for (var source : descriptor.required("readOnlyVersions")) {
            if (source.asText().equals(version)) {
                return true;
            }
        }
        return false;
    }

    private String status(long project, ObjectNode descriptor) {
        if (revoked.contains(descriptor.required("bundleSha256").textValue())) {
            return "REVOKED";
        }
        String editor = descriptor.required("editorId").textValue();
        return documents.versions(project, editor).stream().allMatch(version -> readable(descriptor, version))
                ? "READY" : "INCOMPATIBLE";
    }

    // 管理员只看到安装可行性，不列出其他成员个人分支和工程数量。
    public Object compatibility(Scope s) {
        access.requireProjectManager(s.project(), s.actor());
        if (!pilots.contains(s.project())) {
            throw denied();
        }
        var items = registry.values().stream().map(item -> Map.of(
                "descriptor", item, "status", status(s.project(), item))).toList();
        return Map.of("items", items);
    }

    public Object install(Scope s, Install input) {
        return commands.write(s, "install", input, () -> {
            access.requireProjectManager(s.project(), s.actor());
            if (!pilots.contains(s.project())) {
                throw denied();
            }
        }, () -> {
            var current = projects.selectById(s.project());
            if ((current == null ? 0 : current.getEpoch()) != input.expectedEpoch()) {
                throw conflict("启用范围已更新，请刷新后再操作");
            }
            // 比对模式继续允许旧入口写入，不能用它绕过已有的审批、锁定和交付保护。
            if (input.mode().equals("SHADOW_READ") && projects.hasStudioWork(s.project())) {
                throw conflict("项目已有制作或审核记录，请保留编辑器或暂停写入");
            }
            var row = EditorProject.builder().projectId(s.project()).modeCode(input.mode())
                    .actorId(s.user()).epoch(input.expectedEpoch() + 1).releases(json.write(input.releases())).build();
            // 先原样冻结。之后可在冻结状态替换已核准的兼容读者，单独核对历史再恢复写入。
            boolean freeze = input.mode().equals("FROZEN");
            boolean frozen = current != null && current.getModeCode().equals("FROZEN");
            boolean changed = current == null || !releases(current).equals(releases(row));
            if (freeze && changed && !frozen) {
                throw conflict("请先暂停当前版本的写入，再切换只读版本");
            }
            if (frozen && changed && !freeze) {
                throw conflict("请先在暂停期间核准只读版本，再恢复写入");
            }
            if (!freeze || changed) {
                for (var editor : input.releases().keySet()) {
                    var descriptor = resolve(row, editor);
                    if (!status(s.project(), descriptor).equals("READY")) {
                        throw conflict("存在无法读取的历史工程，请核对版本");
                    }
                }
            }
            if (current == null) {
                projects.insert(row);
            } else {
                projects.updateById(row);
            }
            commands.emit(s.project(), "capability.revoked", Long.toString(s.project()), row.getEpoch());
            return permissions(s);
        });
    }

    private ObjectNode releases(EditorProject row) {
        return json.read(row.getReleases(), ObjectNode.class);
    }

    private ObjectNode resolve(EditorProject row, String editor) {
        var descriptor = registry.get(editor);
        if (descriptor == null || descriptor.path("protocol").asInt() != 1
                || !descriptor.required("bundleSha256").asText().equals(releases(row).path(editor).textValue())) {
            throw conflict("编辑器未安装或制品不匹配，请核对版本");
        }
        if (revoked.contains(descriptor.required("bundleSha256").textValue())) {
            throw conflict("编辑器制品已撤销，请联系项目负责人更换版本");
        }
        return descriptor;
    }

    public EditorProject project(Scope s, boolean edit) {
        access.requireProject(s.project(), s.actor());
        var row = projects.selectById(s.project());
        if (row == null || !pilots.contains(s.project()) || edit && !row.getModeCode().equals("STUDIO")) {
            throw denied();
        }
        if (edit) {
            access.requireProjectEditor(s.project(), s.actor());
        }
        return row;
    }

    // 编排和混音共用分集清单，批准与交付仍按签署清单验权，停用编辑器不删除历史。
    public void installed(EditorProject project, String editor, String action) {
        var descriptor = resolve(project, editor);
        if (descriptor.required("capabilities").valueStream().noneMatch(item -> item.asText().equals(action))) {
            throw denied();
        }
    }

    public ObjectNode descriptor(EditorProject row, String editor, String version) {
        var descriptor = resolve(row, editor);
        if (!descriptor.path("editorVersion").asText().equals(version)) {
            throw conflict("工程版本不匹配，请核对安装版本");
        }
        return descriptor;
    }

    public EditorDocument document(Scope s, String id, boolean edit) {
        var row = project(s, edit);
        var doc = documents.selectById(id);
        if (doc == null || doc.getProjectId() != s.project()
                || doc.getPrivateDraft() && doc.getAuthorId() != s.user()) {
            throw denied();
        }
        var active = resolve(row, doc.getEditorId());
        // 旧工程只能由目录声明的兼容读者打开，写入须另存当前版本。
        String source = doc.getEditorVersion();
        if (edit ? !active.required("editorVersion").asText().equals(source) : !readable(active, source)) {
            throw conflict("此工程版本不可编辑，请核对读者并另存分支");
        }
        return doc;
    }

    public ObjectNode subject(Scope s, Ref ref) {
        var type = switch (ref.kind()) {
            case "assetItem" -> ASSET_ITEM;
            case "asset" -> ASSET;
            case "shot" -> SHOT;
            case "scriptScene" -> SCRIPT_SCENE;
            case "storyboardScene" -> STORYBOARD_SCENE;
            default -> throw invalid("此对象不支持编辑");
        };
        var header = resources.require(type, ref.number(), false);
        if (!Objects.equals(header.projectId(), s.project())) {
            throw denied();
        }
        if (ref.version() != header.version()) {
            throw conflict("对象已更新，请重新比较版本");
        }
        return resources.data(header);
    }

    public EditorSession session(Scope s, boolean edit) {
        var row = project(s, edit);
        if (s.session() == null || !row.getEpoch().equals(s.epoch())) {
            throw denied();
        }
        var session = sessions.selectById(s.session());
        if (!active(s, session, s.epoch(), edit)) {
            throw denied();
        }
        document(s, session.getDocId(), session.getModeCode().equals("edit"));
        return session;
    }

    private boolean active(Scope s, EditorSession session, int epoch, boolean edit) {
        return session != null && session.getProjectId() == s.project() && session.getActorId() == s.user()
                && Objects.equals(session.getTeamId(), s.actor().teamId()) && !session.getClosed()
                && session.getEpoch() == epoch && session.getExpiresAt().isAfter(now())
                && (!edit || session.getModeCode().equals("edit"));
    }

    public boolean live(Scope s, String id, int epoch, String docId) {
        var session = sessions.selectById(id);
        return active(s, session, epoch, true) && session.getDocId().equals(docId);
    }

    List<String> grants(Scope s, EditorDocument doc, boolean edit) {
        return registry.get(doc.getEditorId()).required("capabilities").valueStream().map(node -> node.asText())
                .filter(capability -> switch (capability) {
                    case "document.read", "object.read", "media.preview" -> true;
                    case "scene.source" -> doc.getEditorId().equals("fusion.previs")
                            && access.canEditProject(s.project(), s.actor());
                    case "artifact.stage", "draft.save" -> edit;
                    case "analysis.request" -> edit && (!doc.getEditorId().equals("fusion.art") || !doc.getPrivateDraft());
                    case "proposal.create", "ai.suggest" -> edit && !doc.getPrivateDraft();
                    default -> false;
                }).toList();
    }

    // 项目编辑者可以在只读修订核对原件。会话建立后的角色降级同样立即生效。
    public void sceneSource(Scope s, String docId) {
        var doc = bound(s, docId, false);
        if (!grants(s, doc, false).contains("scene.source")) {
            throw denied();
        }
    }

    public EditorDocument action(Scope s, String docId, String capability) {
        var doc = bound(s, docId, true);
        if (!grants(s, doc, true).contains(capability)) {
            throw denied();
        }
        return doc;
    }

    public EditorDocument bound(Scope s, String docId, boolean edit) {
        if (!session(s, edit).getDocId().equals(docId)) {
            throw denied();
        }
        return document(s, docId, edit);
    }

    public void manager(Scope s) {
        project(s, true);
        access.requireProjectManager(s.project(), s.actor());
    }
}

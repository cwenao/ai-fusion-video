package com.stonewu.fusion.service.editor;

import org.springframework.beans.factory.annotation.Autowired;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.entity.editor.EditorEvent;
import com.stonewu.fusion.entity.editor.EditorReceipt;
import com.stonewu.fusion.mapper.editor.EditorEventMapper;
import com.stonewu.fusion.mapper.editor.EditorDocumentMapper;
import com.stonewu.fusion.mapper.editor.EditorReceiptMapper;
import com.stonewu.fusion.repository.resource.ResourceReadRepository;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.DeliverySnapshotService;
import org.springframework.beans.factory.ObjectProvider;
import com.stonewu.fusion.service.canvas.CanvasAccessPolicy;
import com.stonewu.fusion.service.canvas.CanvasJson;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

import static com.stonewu.fusion.service.canvas.model.CanvasValueType.PROJECT;
import static com.stonewu.fusion.service.editor.EditorProtocol.*;

@Component
@RequiredArgsConstructor
public class EditorCommands {
    @Autowired
    private ObjectProvider<ChargeLedgerService> dispatch;

    private final ResourceReadRepository resources;
    private final CanvasAccessPolicy access;
    private final EditorReceiptMapper receipts;
    private final EditorEventMapper events;
    private final EditorDocumentMapper documents;
    private final CanvasJson json;

    // 采用分镜命令同一项目行锁。授权在回执前执行，状态前置条件只对首次提交判断。
    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = DeliverySnapshotService.Stale.class)
    public ObjectNode write(Scope scope, String action, Object input, Runnable authorize, Supplier<?> mutation) {
        if (action.startsWith("timeline.") || action.equals("delivery.accept")) {
            dispatch.getObject().lockDispatch();
        }
        requireKey(scope);
        access.requireProject(scope.project(), scope.actor());
        resources.require(PROJECT, scope.project(), true);
        access.requireProject(scope.project(), scope.actor());
        authorize.run();
        String hash = json.hash(Map.of("action", action, "input", input));
        var previous = find(scope, scope.key());
        if (previous != null) {
            return replayed(previous, hash);
        }
        ObjectNode result = json.object(mutation.get());
        receipts.insert(EditorReceipt.builder().projectId(scope.project()).actorId(scope.user())
                .teamId(scope.actor().teamId()).requestKey(scope.key()).actionName(action).requestHash(hash)
                .requestJson(json.write(input)).resultJson(json.write(result)).createdAt(now()).build());
        return result;
    }

    // 字幕预处理在事务外读取文件。成功命令的重试只取原回执，首次写入仍在项目锁内完整核验。
    public Optional<ObjectNode> replay(Scope scope, String action, Object input) {
        requireKey(scope);
        var previous = find(scope, scope.key());
        if (previous == null) {
            return Optional.empty();
        }
        return Optional.of(replayed(previous, json.hash(Map.of("action", action, "input", input))));
    }

    private void requireKey(Scope scope) {
        if (scope.key() == null || !scope.key().matches(KEY)) {
            throw invalid("请提供有效的请求编号");
        }
    }

    private ObjectNode replayed(EditorReceipt previous, String hash) {
        if (!previous.getRequestHash().equals(hash)) {
            throw conflict("请求编号已用于其他操作");
        }
        return json.read(previous.getResultJson(), ObjectNode.class);
    }

    private EditorReceipt find(Scope scope, String key) {
        var receipt = receipts.selectOne(Wrappers.<EditorReceipt>lambdaQuery()
                .eq(EditorReceipt::getProjectId, scope.project()).eq(EditorReceipt::getActorId, scope.user())
                .eq(EditorReceipt::getRequestKey, key));
        if (receipt != null && !Objects.equals(receipt.getTeamId(), scope.actor().teamId())) {
            throw denied();
        }
        return receipt;
    }

    public ObjectNode lookup(Scope scope, String key) {
        access.requireProject(scope.project(), scope.actor());
        var row = find(scope, key);
        if (row == null) {
            throw new BusinessException(404, "未找到本次操作");
        }
        var result = json.read(row.getResultJson(), ObjectNode.class);
        if (result.has("payloadId")) {
            return json.object(Map.of("id", result.get("documentId"), "revision", result.get("revision"),
                    "state", "SAVED", "editorSnapshot", result));
        }
        if (result.has("proposalId")) {
            return json.object(Map.of("id", result.get("proposalId"), "revision", result.get("stateVersion"),
                    "state", result.get("status")));
        }
        if (result.has("id") && result.has("revision") && result.has("state")) {
            return result;
        }
        return json.object(Map.of("id", key, "revision", 0, "state", "COMMITTED"));
    }

    public void emit(long project, String kind, String subject, int version) {
        emit(project, kind, subject, version, null);
    }

    public void documentEvent(String docId, String kind, String subject, int version) {
        var doc = documents.selectById(docId);
        emit(doc.getProjectId(), kind, subject, version, doc.getPrivateDraft() ? doc.getAuthorId() : null);
    }

    private void emit(long project, String kind, String subject, int version, Long author) {
        events.insert(EditorEvent.builder().projectId(project).eventKind(kind).subjectId(subject).privateActor(author)
                .stateVer(version).createdAt(now()).build());
    }

    public String lastCursor(long project) {
        return events.selectOne(Wrappers.<EditorEvent>lambdaQuery().eq(EditorEvent::getProjectId, project).isNull(EditorEvent::getPrivateActor)
                .orderByDesc(EditorEvent::getId).last("LIMIT 1")).getId().toString();
    }

    public Object feed(Scope scope, long after) {
        access.requireProject(scope.project(), scope.actor());
        boolean reset = after != 0 && !events.exists(Wrappers.<EditorEvent>lambdaQuery()
                .eq(EditorEvent::getProjectId, scope.project())
                .and(q -> q.isNull(EditorEvent::getPrivateActor).or().eq(EditorEvent::getPrivateActor, scope.user()))
                .eq(EditorEvent::getId, after));
        var rows = events.selectList(Wrappers.<EditorEvent>lambdaQuery()
                .eq(EditorEvent::getProjectId, scope.project())
                .and(q -> q.isNull(EditorEvent::getPrivateActor).or().eq(EditorEvent::getPrivateActor, scope.user()))
                .gt(EditorEvent::getId, reset ? 0 : after)
                .orderByAsc(EditorEvent::getId).last("LIMIT 101"));
        var page = rows.stream().limit(100).toList();
        return Map.of("events", page.stream().map(row -> Map.of("eventId", row.getId().toString(),
                        "kind", row.getEventKind(), "subjectId", row.getSubjectId(), "version", row.getStateVer())).toList(),
                "reset", reset, "cursor", String.valueOf(page.isEmpty() ? (reset ? 0 : after) : page.getLast().getId()),
                "hasMore", rows.size() > 100);
    }
}

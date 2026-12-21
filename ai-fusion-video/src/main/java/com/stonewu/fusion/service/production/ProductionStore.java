package com.stonewu.fusion.service.production;

import com.stonewu.fusion.service.editor.EditorEditPolicy;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.production.*;
import com.stonewu.fusion.mapper.production.*;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.editor.EditorAccess;
import com.stonewu.fusion.service.editor.EditorCommands;
import com.stonewu.fusion.service.editor.EditorProtocol.Scope;
import com.stonewu.fusion.service.media.MediaResourceQueries;
import com.stonewu.fusion.service.media.model.MediaResource;
import com.stonewu.fusion.service.production.ProductionProtocol.Source;
import com.stonewu.fusion.service.production.ProductionProtocol.Version;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.*;

import static com.stonewu.fusion.service.editor.EditorProtocol.*;

@Component
@RequiredArgsConstructor
public class ProductionStore {
    final ProductionEntryMapper entries;
    private final ProductionPinMapper pins;
    final EditorAccess access;
    final PrevisReferences previs;
    final EditorEditPolicy editPolicy;
    final EditorCommands commands;
    final CanvasJson json;
    final MediaResourceQueries media;

    ProductionEntry get(Scope s, String kind, String id) {
        return require(s, id, Set.of(kind));
    }

    ProductionEntry candidate(Scope s, String id) {
        return require(s, id, Set.of("TAKE", "SEGMENT"));
    }

    ProductionEntry require(Scope s, String id, Set<String> kinds) {
        var row = entries.selectById(id);
        if (row == null || row.getProjectId() != s.project() || !kinds.contains(row.getKindCode())) {
            throw denied();
        }
        return row;
    }

    ProductionEntry current(Scope s, String kind, Version version) {
        return checkVersion(get(s, kind, version.id()), version);
    }

    ProductionEntry checkVersion(ProductionEntry row, Version version) {
        if (!row.getStateVer().equals(version.version())) {
            throw conflict("状态已变化，请刷新后再操作");
        }
        return row;
    }

    List<ProductionEntry> list(Scope s, String kind, String subject, int offset, int limit, String... states) {
        return entries.selectList(Wrappers.<ProductionEntry>lambdaQuery()
                .eq(ProductionEntry::getProjectId, s.project()).eq(ProductionEntry::getKindCode, kind)
                .eq(ProductionEntry::getSubjectId, subject).in(states.length > 0, ProductionEntry::getStateCode, (Object[]) states)
                .orderByDesc(ProductionEntry::getSequenceNo).last("LIMIT " + limit + " OFFSET " + offset));
    }

    ProductionEntry latest(Scope s, String kind, String subject, String... states) {
        var rows = list(s, kind, subject, 0, 1, states);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    static int sequence(ProductionEntry row) {
        return row == null ? 0 : row.getSequenceNo();
    }

    // 仅在 EditorCommands 的项目行锁内分配序号。正文和媒体版本不随审定状态改变。
    ProductionEntry draft(Scope s, String kind, String subject, String state, Object body) {
        return ProductionEntry.builder().id(id()).projectId(s.project()).actorId(s.user()).teamId(s.actor().teamId())
                .kindCode(kind).subjectId(subject).sequenceNo(1 + sequence(latest(s, kind, subject)))
                .stateCode(state).stateVer(1).projectEpoch(access.project(s, true).getEpoch())
                .digest(json.hash(body)).bodyJson(json.write(body)).leaseEpoch(0).createdAt(now()).build();
    }

    ProductionEntry insert(ProductionEntry row) {
        entries.insert(row);
        emit(row);
        return row;
    }

    void emit(ProductionEntry row) {
        if (row.getKindCode().equals("CAMERA")) {
            commands.documentEvent(row.getSubjectId(), "camera.changed", row.getId(), row.getStateVer());
            return;
        }
        if (row.getKindCode().equals("FRAME")) {
            commands.documentEvent(row.getSubjectId().split("/", 2)[0], "frame.changed", row.getId(), row.getStateVer());
            return;
        }
        commands.emit(row.getProjectId(), row.getKindCode().toLowerCase(Locale.ROOT) + ".changed",
                row.getId(), row.getStateVer());
    }

    void move(ProductionEntry row, String state) {
        int before = row.getStateVer();
        row.setStateVer(before + 1);
        row.setStateCode(state);
        if (entries.update(row, Wrappers.<ProductionEntry>lambdaUpdate()
                .eq(ProductionEntry::getId, row.getId()).eq(ProductionEntry::getStateVer, before)
                .eq(ProductionEntry::getLeaseEpoch, row.getLeaseEpoch())) != 1) {
            throw conflict("制作状态已变化，请刷新");
        }
        emit(row);
    }

    <T> T read(ProductionEntry row, Class<T> type) {
        return json.read(row.getBodyJson(), type);
    }

    static Version ref(ProductionEntry row) {
        return new Version(row.getId(), row.getStateVer());
    }

    static Object receipt(ProductionEntry row) {
        return Map.of("id", row.getId(), "revision", row.getStateVer(), "state", row.getStateCode());
    }

    void pin(ProductionEntry row, Source source, int slot) {
        pins.insert(ProductionPin.builder().projectId(row.getProjectId()).entryId(row.getId()).slotNo(slot)
                .mediaId(source.mediaId()).mediaVersion(source.mediaVersion()).sha256(source.sha256()).build());
    }

    MediaResource verify(Scope s, Source source, String kind) {
        return requireSource(s, source, kind, media.forUpdate(source.mediaId(), s.actor()));
    }

    MediaResource inspect(Scope s, Source source, String kind) {
        return requireSource(s, source, kind, media.get(source.mediaId(), s.actor()));
    }

    private MediaResource requireSource(Scope s, Source source, String kind, MediaResource file) {
        if (!Objects.equals(file.projectId(), s.project())) {
            throw denied();
        }
        if (!Source.from(file).equals(source) || !file.content().kind().name().equals(kind)) {
            throw conflict("素材类型或版本已变更，请重新选择");
        }
        return file;
    }
}

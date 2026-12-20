package com.stonewu.fusion.service.production;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.production.ProductionEntry;
import com.stonewu.fusion.service.editor.EditorProtocol.Scope;
import com.stonewu.fusion.service.editor.EditorProtocol.Snapshot;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.*;

import static com.stonewu.fusion.service.editor.EditorProtocol.*;

@Component
@RequiredArgsConstructor
public class PrevisShares {
    private final ProductionStore db;

    Map<String, PrevisFrames.Request> available(Scope s, String document, int revision) {
        var rows = db.entries.selectList(Wrappers.<ProductionEntry>lambdaQuery()
                .eq(ProductionEntry::getProjectId, s.project()).eq(ProductionEntry::getKindCode, "FRAME")
                .likeRight(ProductionEntry::getSubjectId, document + "/" + revision + "/")
                .eq(ProductionEntry::getStateCode, "READY").orderByAsc(ProductionEntry::getCreatedAt));
        var frames = new LinkedHashMap<String, PrevisFrames.Request>();
        for (var row : rows) {
            var frame = db.read(row, PrevisFrames.Request.class);
            if (!row.getSubjectId().equals(document + "/" + revision + "/" + frame.shotId())
                    || frame.revision() != revision) {
                throw conflict("附件与预演版本不符，请核对");
            }
            frames.put(row.getId(), frame);
        }
        return frames;
    }

    public Object options(Scope s, String document, int revision) {
        var doc = db.access.bound(s, document, false);
        if (!doc.getPrivateDraft() || !doc.getEditorId().equals("fusion.previs")
                || revision < 0 || revision > doc.getHeadRev()) {
            throw denied();
        }
        return Map.of("items", available(s, document, revision).entrySet().stream().map(entry ->
                Map.of("id", entry.getKey(), "shotId", entry.getValue().shotId(), "purpose", entry.getValue().purpose()))
                .toList());
    }

    // 仅在创建项目副本的事务中调用，源分支归属和分享摘要已经过复核。
    public void copy(Scope s, Snapshot source, String target, List<String> frameIds) {
        if (Set.copyOf(frameIds).size() != frameIds.size()) {
            throw invalid("请勿重复选择附件");
        }
        var choices = available(s, source.documentId(), source.revision());
        for (var id : frameIds) {
            var frame = choices.get(id);
            if (frame == null || !frame.digest().equals(source.contentDigest())) {
                throw conflict("请选择本次分享版本的附件");
            }
            var copy = new PrevisFrames.Request(0, frame.digest(), frame.shotId(), frame.purpose(),
                    frame.objectId(), frame.sha256());
            db.insert(db.draft(s, "FRAME", target + "/0/" + copy.shotId(), "READY", copy));
        }
    }
}

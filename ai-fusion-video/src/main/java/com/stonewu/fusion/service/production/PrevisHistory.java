package com.stonewu.fusion.service.production;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.stonewu.fusion.service.editor.EditorProtocol.Scope;
import com.stonewu.fusion.service.production.ProductionPlans.Take;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.HashSet;

import static com.stonewu.fusion.service.editor.EditorProtocol.conflict;

@Component
@RequiredArgsConstructor
class PrevisHistory {
    private final ProductionStore db;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Origin(String kind, String shotId, int sourceFrame, PrevisReferences.Link previs) {
    }

    // 试剪等长。未替换和去闪烁区间保留父片来源，补拍段按实际取用入点换算帧号。
    Origin trace(Scope s, String shotId, String takeId, int frame) {
        var visited = new HashSet<String>();
        while (visited.add(takeId)) {
            var take = db.read(db.get(s, "TAKE", takeId), Take.class);
            if (take.repair() == null) {
                return origin(s, take, shotId, frame, take.original() == null ? "PLAN" : "IMPORT");
            }
            var request = take.repair().request();
            var cut = db.current(s, "CUT", request.cutMap());
            for (var edit : request.edits()) {
                if (frame < edit.start() || frame >= edit.end() || edit.deflickerFrames() != null || edit.pixel() != null) {
                    continue;
                }
                int sourceFrame = frame - edit.start() + edit.sourceStart();
                if (edit.candidate() == null) {
                    return new Origin("MEDIA", shotId, sourceFrame, null);
                }
                var candidate = db.read(db.current(s, "SEGMENT", edit.candidate()), Take.class);
                var map = db.read(cut, ShotSelections.Mapping.class);
                int index = map.regionIds().indexOf(edit.regionId());
                if (index < 0 || !candidate.segment().matches(cut.getSubjectId(), request.cutMap(),
                        edit.regionId(), edit.start(), edit.end())) {
                    throw conflict("补拍来源与试剪区间不符，请核对原片");
                }
                if (!map.cuts().regions().get(index).shotIds().contains(shotId)) {
                    return new Origin("REMAPPED", shotId, sourceFrame, null);
                }
                return origin(s, candidate, shotId, sourceFrame, "SEGMENT");
            }
            takeId = cut.getSubjectId();
        }
        throw conflict("试剪来源存在循环，请核对原片");
    }

    private Origin origin(Scope s, Take take, String shotId, int frame, String kind) {
        if (take.previs() != null) {
            db.previs.verify(s, take.scene(), take.previs());
        }
        return new Origin(kind, shotId, frame, take.previs());
    }
}

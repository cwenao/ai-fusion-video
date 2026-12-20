package com.stonewu.fusion.service.production;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.production.ProductionEntry;
import com.stonewu.fusion.mapper.production.ProductionEntryMapper;
import com.stonewu.fusion.mapper.resource.ResourceReadMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasValueType;
import com.stonewu.fusion.service.production.ProductionProtocol.Version;
import com.stonewu.fusion.service.production.ProductionStages.Step;
import com.stonewu.fusion.service.production.ProductionStages.Target;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static com.stonewu.fusion.service.canvas.model.CanvasValueType.*;
import static com.stonewu.fusion.service.editor.EditorProtocol.conflict;

@Component
@RequiredArgsConstructor
public class StageBaselines {
    private final ResourceReadMapper resources;
    private final ProductionEntryMapper entries;
    private final CanvasJson json;
    static final Map<String, List<CanvasValueType>> SOURCES = Map.of(
            "SCRIPT", List.of(SCRIPT, SCRIPT_EPISODE, SCRIPT_SCENE),
            "ART", List.of(ASSET, ASSET_ITEM),
            "BOARD", List.of(STORYBOARD, STORYBOARD_EPISODE, STORYBOARD_SCENE, SHOT));
    static final List<String> ORDER = List.of("SCRIPT", "ART", "BOARD");

    ProductionEntry head(long project, String key) {
        return entries.selectOne(Wrappers.<ProductionEntry>lambdaQuery()
                .eq(ProductionEntry::getProjectId, project).eq(ProductionEntry::getKindCode, ProductionStages.KIND)
                .eq(ProductionEntry::getSubjectId, key).orderByDesc(ProductionEntry::getSequenceNo).last("LIMIT 1"));
    }

    Target snapshot(long project, String key, String upstream) {
        var refs = new LinkedHashMap<String, List<Version>>();
        for (var type : SOURCES.get(key)) {
            refs.put(type.code(), resources.stageResources(type, project).stream()
                    .map(row -> new Version(Long.toString(row.id()), row.version())).toList());
        }
        return new Target(upstream, refs, null, json.hash(List.of(key, refs, Objects.toString(upstream, ""))));
    }

    boolean ready(String key, Target target) {
        return !target.refs().get(SOURCES.get(key).getLast().code()).isEmpty();
    }

    // 每份送审记录指向具体的上游批准记录。同一版重新发起一轮审核也会使原下游版本失效。
    String approved(long project, String through) {
        String upstream = null;
        for (String key : ORDER) {
            var row = head(project, key);
            if (row == null || !row.getStateCode().equals("APPROVED")
                    || !snapshot(project, key, upstream).equals(json.read(row.getBodyJson(), Step.class).target())) {
                throw conflict("请先在制剧工作台完成上游工序复核");
            }
            upstream = row.getId();
            if (key.equals(through)) {
                return upstream;
            }
        }
        throw new IllegalArgumentException(through);
    }

    public String require(long project, String through) {
        if (head(project, "SCRIPT") == null) {
            return null;
        }
        return approved(project, through);
    }
}

package com.stonewu.fusion.service.production;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.entity.production.ProductionEntry;
import com.stonewu.fusion.entity.production.ProductionPin;
import com.stonewu.fusion.mapper.editor.EditorReceiptMapper;
import com.stonewu.fusion.mapper.production.ProductionPinMapper;
import com.stonewu.fusion.service.canvas.CanvasAccessPolicy;
import com.stonewu.fusion.service.editor.EditorProtocol.Scope;
import com.stonewu.fusion.service.production.ProductionProtocol.Source;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.ZoneOffset;
import java.util.*;
import java.util.stream.Collectors;

import static com.stonewu.fusion.service.editor.EditorProtocol.*;

@Component
@RequiredArgsConstructor
public class ProductionRecords {
    private final ProductionStore db;
    private final ProductionPinMapper pins;
    private final EditorReceiptMapper receipts;
    private final CanvasAccessPolicy access;

    // 制作核对只包含项目级记录。个人附件和美术输出随授权工程核对，不包含临时页面邀请。
    private static final Set<String> KINDS = Set.of("PLAN", "IMPORT", "TAKE", "TAKE_RECOVERY", "SEGMENT", "CUT",
            "REPAIR", "H3_REFERENCE", "TRACK", "LOCAL_MODEL", "ART_MODEL", "PREVIS_MEDIA", "SELECTION", "SHOT_REVIEW", "WORK_STAGE", "TIMELINE", "EXPORT", "ART", "ART_PATCH", "ART_TEXTURE", "ART_ORIGIN");

    record Decision(String actorId, String at, String decision, String reason) {
    }

    Map<String, Decision> decisions(Scope s, List<ProductionEntry> rows) {
        var ids = rows.stream().filter(row -> Set.of("EXPORT", "TIMELINE").contains(row.getKindCode()))
                .map(ProductionEntry::getId).toList();
        var result = new HashMap<String, Decision>();
        if (!ids.isEmpty()) {
            for (var receipt : receipts.deliveryDecisions(s.project(), ids)) {
                var id = db.json.read(receipt.getResultJson(), ObjectNode.class).required("id").asText();
                var input = db.json.read(receipt.getRequestJson(), JsonNode.class);
                var decision = receipt.getActionName().equals("delivery.accept") ? input.required(1) : input;
                result.put(id, new Decision(receipt.getActorId().toString(),
                        receipt.getCreatedAt().toInstant(ZoneOffset.UTC).toString(),
                        decision.required("decision").asText(), decision.required("reason").asText()));
            }
        }
        return result;
    }

    // 冻结期间已受理任务仍可结算。摘要包括业务状态和回执，不把工作器续租当作内容变更。
    public Object reconcile(Scope s, String after) {
        var project = db.access.project(s, false);
        access.requireProjectManager(s.project(), s.actor());
        if (!project.getModeCode().equals("FROZEN")) {
            throw conflict("请先暂停项目写入，再核对制作记录");
        }
        if (after != null && !after.matches("[a-f0-9-]{36}")) {
            throw invalid("请核对制作记录游标");
        }
        var page = db.entries.selectList(Wrappers.<ProductionEntry>lambdaQuery()
                .eq(ProductionEntry::getProjectId, s.project()).in(ProductionEntry::getKindCode, KINDS)
                .gt(after != null, ProductionEntry::getId, after).orderByAsc(ProductionEntry::getId).last("LIMIT 21"));
        if (page.isEmpty()) {
            return Map.of("items", List.of(), "hasMore", false);
        }
        var rows = page.stream().limit(20).toList();
        var links = pins.selectList(Wrappers.<ProductionPin>lambdaQuery().eq(ProductionPin::getProjectId, s.project())
                .in(ProductionPin::getEntryId, rows.stream().map(ProductionEntry::getId).toList())
                .orderByAsc(ProductionPin::getSlotNo)).stream().collect(Collectors.groupingBy(ProductionPin::getEntryId));
        var decisions = decisions(s, rows);
        var checked = new HashSet<Source>();
        var items = new ArrayList<Object>();
        for (var row : rows) {
            if (!db.json.hash(db.read(row, ObjectNode.class)).equals(row.getDigest())) {
                throw conflict("制作记录摘要不符，请核对备份");
            }
            if (row.getKindCode().equals("PLAN")) {
                var plan = db.read(row, ProductionPlans.Frozen.class);
                if (plan.previs() != null) {
                    db.previs.verify(s, plan.scene(), plan.previs());
                }
            } else if (Set.of("TAKE", "SEGMENT").contains(row.getKindCode())) {
                var take = db.read(row, ProductionPlans.Take.class);
                if (take.previs() != null) {
                    db.previs.verify(s, take.scene(), take.previs());
                }
            }
            var references = links.getOrDefault(row.getId(), List.of());
            var media = new ArrayList<Source>();
            for (var pin : references) {
                var source = new Source(pin.getMediaId(), pin.getMediaVersion(), pin.getSha256());
                media.add(source);
                if (checked.add(source)) {
                    var file = db.media.get(source.mediaId(), s.actor());
                    if (!Objects.equals(file.projectId(), s.project()) || !file.state().equals("READY")
                            || !source.equals(Source.from(file))) {
                        throw conflict("制作素材版本不符，请核对备份");
                    }
                }
            }
            var data = db.json.object(row);
            data.remove(List.of("leaseEpoch", "leaseUntil"));
            data.set("pins", db.json.object(Map.of("items", references)).required("items"));
            if (decisions.containsKey(row.getId())) {
                data.set("decision", db.json.object(decisions.get(row.getId())));
            }
            items.add(Map.of("id", row.getId(), "kind", row.getKindCode(), "state", row.getStateCode(),
                    "sha256", db.json.hash(data), "media", media, "inFlight", row.getLeaseUntil() != null));
        }
        return Map.of("items", items, "cursor", rows.getLast().getId(), "hasMore", page.size() > rows.size());
    }
}

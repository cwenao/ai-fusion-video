package com.stonewu.fusion.service.production;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.production.ProductionEntry;
import com.stonewu.fusion.mapper.production.ProductionEntryMapper.FirstReview;
import com.stonewu.fusion.service.canvas.CanvasAccessPolicy;
import com.stonewu.fusion.service.editor.EditorProtocol.Scope;
import com.stonewu.fusion.service.production.ProductionProtocol.Source;
import com.stonewu.fusion.service.production.ProductionProtocol.Version;
import com.stonewu.fusion.service.production.ProductionTimelines.Delivery;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import static com.stonewu.fusion.service.editor.EditorProtocol.conflict;

/** 只导出可回查的业务记录。参与制作的人工和设备时长另由试点记录提供。 */
@Component
@RequiredArgsConstructor
public class ProductionTrial {
    private final ProductionStore db;
    private final ProductionScenes scenes;
    private final ProductionRecords records;
    private final CanvasAccessPolicy access;

    record Delivered(String exportId, String manifestDigest, String outputDigest, Long durationMs, String acceptedAt) {
    }

    record Report(int format, String project, Version episode, List<String> shots, List<FirstReview> firstReviews,
                  long firstPassed, long pending, Delivered delivered) {
    }

    public Object report(Scope s, Version episode) {
        db.access.project(s, false);
        access.requireProjectManager(s.project(), s.actor());
        var current = scenes.episodeShots(s, episode);
        var master = db.latest(s, "EXPORT", episode.id(), "ACCEPTED");
        Delivered output = null;
        var shots = current;
        if (master != null) {
            var delivery = db.read(master, Delivery.class);
            var decision = records.decisions(s, List.of(master)).get(master.getId());
            var source = db.json.read(master.getResultJson(), Source.class);
            var file = db.media.get(source.mediaId(), s.actor());
            if (decision == null || !"ACCEPT".equals(decision.decision()) || !Objects.equals(file.projectId(), s.project())
                    || !file.state().equals("READY") || !Source.from(file).equals(source)
                    || !"MASTER".equals(delivery.request().format())
                    || !db.json.hash(delivery.manifest()).equals(delivery.request().manifestDigest())) {
                throw conflict("请核对签收记录、清单和母版原件");
            }
            episode = delivery.manifest().input().storyboardEpisode();
            // 按签收清单还原本批镜头范围，后续新增、拆并或删除不改变原样本。
            var approvals = delivery.manifest().approvals().stream().map(Version::id).toList();
            var chosen = db.entries.selectList(Wrappers.<ProductionEntry>lambdaQuery()
                    .select(ProductionEntry::getId, ProductionEntry::getSubjectId)
                    .eq(ProductionEntry::getProjectId, s.project()).eq(ProductionEntry::getKindCode, "SELECTION")
                    .in(ProductionEntry::getId, approvals)).stream()
                    .collect(Collectors.toMap(ProductionEntry::getId, ProductionEntry::getSubjectId));
            if (chosen.size() != approvals.size()) {
                throw conflict("请核对签收版选片记录");
            }
            shots = approvals.stream().map(chosen::get).toList();
            output = new Delivered(master.getId(), delivery.request().manifestDigest(), source.sha256(),
                    file.content().durationMs(), decision.at());
        }
        List<FirstReview> reviews = shots.isEmpty() ? List.of() : db.entries.firstReviews(s.project(), shots);
        long approved = reviews.stream().filter(item -> "APPROVE".equals(item.decision())).count();
        long pending = reviews.stream().filter(item -> item.decision() == null).count();
        var report = new Report(1, Long.toString(s.project()), episode, shots, reviews, approved, pending, output);
        access.requireProjectManager(s.project(), s.actor());
        return Map.of("report", report, "sha256", db.json.hash(report));
    }
}

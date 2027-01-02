package com.stonewu.fusion.service.supervision;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.asset.AssetItem;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.MediaPrecheckEntity;
import com.stonewu.fusion.entity.supervision.phase2a.VlmCriticReportEntity;
import com.stonewu.fusion.entity.supervision.phase4a.VisualAnchorMatrixEntity;
import com.stonewu.fusion.entity.supervision.phase5b.RedShotZeroCostPreviewEntity;
import com.stonewu.fusion.mapper.asset.AssetItemMapper;
import com.stonewu.fusion.mapper.asset.AssetMapper;
import com.stonewu.fusion.mapper.supervision.MediaPrecheckMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.VlmCriticReportMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.VisualAnchorMatrixMapper;
import com.stonewu.fusion.service.supervision.phase5b.AttentionTriageAndCanvasRedlineService;
import com.stonewu.fusion.service.canvas.CanvasActorResolver;
import com.stonewu.fusion.dto.supervision.phase5b.Phase5b;
import com.stonewu.fusion.service.canvas.CanvasJson;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

import static com.stonewu.fusion.service.supervision.DeliveryQuality.*;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class CockpitExceptions {
    private final SeasonCockpit cockpit;
    private final HealthReviewBoundary health;
    private final MediaPrecheckMapper prechecks;
    private final VlmCriticReportMapper critics;
    private final AttentionTriageAndCanvasRedlineService triage;
    private final CanvasActorResolver actors;
    private final AssetItemMapper items;
    private final AssetMapper assets;
    private final VisualAnchorMatrixMapper anchors;
    private final CanvasJson json;

    public record Finding(long episodeId, Long shotId, Integer version, String severity, DeliveryQuality category,
                          String status, String mediaId, Long previewId, Long startMs, Long endMs) {
    }

    public record Sample(long episodeId, long shotId, int version, String firstFrame, String lastFrame,
                         String renderedMediaId, String contactSheet, String renderedFrame,
                         Integer consistencyScore, List<DeliveryQuality> warnings, Long previewId) {
    }

    public record Cast(long assetId, String name, long itemId, String reference, String front,
                       String side, String back, List<Sample> samples) {
    }

    private record Source(long shot, String media) {
    }

    private record Evidence(StoryboardItem shot, String media, VlmCriticReportEntity report,
                            RedShotZeroCostPreviewEntity preview, Set<DeliveryQuality> grades) {
    }

    private void collect(Set<DeliveryQuality> grades, String codes) {
        if (codes != null) {
            json.read(codes, JsonNode.class).forEach(code -> grades.add(classify(code.asText())));
        }
    }

    private List<Evidence> inspect(long project, SeasonCockpit.Season season) {
        var checks = new HashMap<Source, MediaPrecheckEntity>();
        prechecks.selectList(Wrappers.<MediaPrecheckEntity>query().eq("project_id", project)
                .eq("target_kind", TargetKinds.SHOT).orderByAsc("id"))
                .forEach(c -> checks.put(new Source(c.getTargetId(), c.getMediaResourceId()), c));
        var reports = new HashMap<Source, VlmCriticReportEntity>();
        critics.selectList(Wrappers.<VlmCriticReportEntity>query().eq("project_id", project)
                .eq("target_kind", TargetKinds.SHOT).orderByAsc("id"))
                .forEach(r -> reports.put(new Source(r.getTargetId(), r.getMediaResourceId()), r));
        var pending = new HashMap<Long, RedShotZeroCostPreviewEntity>();
        var inspected = new HashMap<Long, Phase5b.Shot>();
        var actor = actors.current();
        for (var ep : season.episodes()) {
            var current = triage.latest(project, ep.getId(), actor);
            if (current != null) {
                current.shots().forEach(r -> inspected.put(r.shotId(), r));
                current.previews().forEach(r -> pending.put(r.getShotId(), r));
            }
        }
        return season.shots().stream().map(shot -> {
            var source = new Source(shot.getId(), SeasonCockpit.source(shot));
            var check = checks.get(source);
            var report = reports.get(source);
            var grades = EnumSet.noneOf(DeliveryQuality.class);
            if (source.media() == null || !season.media().containsKey(source.media())) {
                grades.add(HARD_RED_MISSING_SHOT);
            }
            if (check != null) {
                collect(grades, check.getDefectCodesJson());
            }
            if (report != null) {
                collect(grades, report.getViolatedDimensionsJson());
                if (report.getSignalMetricsJson() != null) {
                    grades.add(classify(json.read(report.getSignalMetricsJson(), JsonNode.class)
                            .path("deliveryQuality").asText()));
                }
            }
            grades.removeIf(q -> !q.hard() && q != SOFT_YELLOW_AESTHETIC);
            var last = inspected.get(shot.getId());
            boolean current = last != null && last.version() == shot.getVersion() && last.mediaId().equals(source.media());
            var preview = current ? pending.get(shot.getId()) : null;
            if (current && "AMBER".equals(last.color())) {
                grades.add(SOFT_YELLOW_AESTHETIC);
            }
            if (preview != null) {
                switch (preview.getDefectCategory()) {
                    case "BLACK_SEGMENT" -> grades.add(HARD_RED_BLACK_OR_SILENT);
                    case "TRAILING_LIP_FLAP", "IDENTITY_BLEED" -> grades.add(HARD_RED_IDENTITY_OR_VOICE_MISMATCH);
                }
            }
            return new Evidence(shot, source.media(), report, preview, grades);
        }).toList();
    }

    public List<Finding> list(long project, Long episode, String severity, DeliveryQuality category, String status) {
        var season = cockpit.load(project);
        var found = new ArrayList<Finding>();
        var seen = new HashSet<Long>();
        for (var item : inspect(project, season)) {
            var shot = item.shot();
            var red = item.preview();
            seen.add(shot.getStoryboardEpisodeId());
            for (var grade : item.grades()) {
                found.add(new Finding(shot.getStoryboardEpisodeId(), shot.getId(), shot.getVersion(),
                        grade.hard() ? "HARD_RED" : "SOFT_YELLOW", grade,
                        red == null || "PENDING".equals(red.getHumanDecision()) ? "OPEN" : red.getHumanDecision(),
                        item.media(), red == null ? null : red.getId(), red == null ? null : red.getDefectWindowStartMs(),
                        red == null ? null : red.getDefectWindowEndMs()));
            }
        }
        var review = health.readOnly(project);
        for (var ep : season.episodes()) {
            if (!seen.contains(ep.getId())) {
                found.add(new Finding(ep.getId(), null, ep.getVersion(), "HARD_RED", HARD_RED_MISSING_SHOT,
                        "OPEN", null, null, null, null));
            }
            if (review.rulePackMissing()) {
                found.add(new Finding(ep.getId(), null, ep.getVersion(), "HARD_RED", HARD_RED_COMPLIANCE_VIOLATION,
                        "COMPLIANCE_RULE_PACK_REQUIRED", null, null, null, null));
            }
            if (review.officerPending()) {
                found.add(new Finding(ep.getId(), null, ep.getVersion(), "HARD_RED", HARD_RED_COMPLIANCE_VIOLATION,
                        review.csoStatus(), null, null, null, null));
            }
        }
        return found.stream().filter(f -> episode == null || f.episodeId() == episode)
                .filter(f -> severity == null || severity.equals(f.severity()))
                .filter(f -> category == null || category == f.category())
                .filter(f -> status == null || status.equals(f.status())).toList();
    }

    public List<Cast> wall(long project) {
        var evidence = inspect(project, cockpit.load(project));
        var grouped = new TreeMap<Long, List<Sample>>();
        for (var item : evidence) {
            var shot = item.shot();
            var report = item.report();
            var sample = new Sample(shot.getStoryboardEpisodeId(), shot.getId(), shot.getVersion(),
                    shot.getFirstFrameImageUrl(), shot.getLastFrameImageUrl(), item.media(),
                    report == null ? null : report.getContactSheetMediaId(), report == null ? null : report.getTailFrameMediaId(),
                    report == null ? null : report.getCharacterConsistencyScore(), List.copyOf(item.grades()),
                    item.preview() == null ? null : item.preview().getId());
            var ids = ShotExecutionCompiler.assetIds(shot.getCharacterIds());
            ids.addAll(ShotExecutionCompiler.assetIds(shot.getPropIds()));
            if (shot.getSceneAssetItemId() != null) {
                ids.add(shot.getSceneAssetItemId());
            }
            ids.forEach(id -> grouped.computeIfAbsent(id, key -> new ArrayList<>()).add(sample));
        }
        if (grouped.isEmpty()) {
            return List.of();
        }
        var owned = new HashMap<Long, Asset>();
        assets.selectList(Wrappers.<Asset>query().eq("project_id", project)).forEach(a -> owned.put(a.getId(), a));
        var matrices = new HashMap<Long, VisualAnchorMatrixEntity>();
        anchors.selectList(Wrappers.<VisualAnchorMatrixEntity>query().eq("project_id", project)
                .eq("target_kind", TargetKinds.ASSET_ITEM)).forEach(a -> matrices.put(a.getTargetId(), a));
        var result = new ArrayList<Cast>();
        for (AssetItem item : items.selectByIds(grouped.keySet())) {
            var asset = owned.get(item.getAssetId());
            if (asset != null) {
                var matrix = matrices.get(item.getId());
                result.add(new Cast(asset.getId(), asset.getName(), item.getId(), item.getImageUrl(),
                        matrix == null ? null : matrix.getFrontMediaId(), matrix == null ? null : matrix.getSide3qMediaId(),
                        matrix == null ? null : matrix.getBackMediaId(), grouped.get(item.getId())));
            }
        }
        return result;
    }
}

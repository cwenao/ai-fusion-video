package com.stonewu.fusion.service.supervision.phase5b;

import com.stonewu.fusion.service.supervision.BlindLabelCalibrationService;
import com.stonewu.fusion.service.supervision.ApprovalDependencyDigestService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.MediaPrecheckEntity;
import com.stonewu.fusion.entity.supervision.phase2a.VlmCriticReportEntity;
import com.stonewu.fusion.entity.supervision.phase4a.*;
import com.stonewu.fusion.mapper.supervision.MediaPrecheckMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.VlmCriticReportMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.*;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.ApprovalScope;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import com.stonewu.fusion.service.supervision.phase3b.ModelTierCapabilityRouterService;
import com.stonewu.fusion.service.supervision.phase4a.Phase4aOwnershipHelper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import static com.stonewu.fusion.dto.supervision.phase5b.Phase5b.*;

@Component
@RequiredArgsConstructor
class TriageEvidence {
    private final ApprovalDependencyDigestService dependencies;
    private final MediaPrecheckMapper prechecks;
    private final VlmCriticReportMapper critics;
    private final ShotReferencePackMapper packs;
    private final VisualAnchorMatrixMapper anchors;
    private final VocalActingScoreMapper voices;
    private final Phase4aOwnershipHelper craft;
    private final Phase2aManagedMediaHelper media;
    private final CanvasJson json;
    private final BlindLabelCalibrationService calibration;

    record Finding(long shotId, String mediaId, int version, String color, List<String> reasons,
                   boolean hero, String evidence, Long start, Long end, String category,
                   String videoUrlDigest, String generatedVideoUrlDigest, String dependencyDigest) {
        Shot measured(long duration) {
            return new Shot(shotId, mediaId, version, duration, color, reasons, hero, evidence,
                    videoUrlDigest, generatedVideoUrlDigest, dependencyDigest);
        }
    }

    String source(long project, StoryboardItem shot) {
        String ref = Phase2aManagedMediaHelper.shotVideoReference(shot);
        if (ref == null || ref.isBlank()) {
            throw conflict("请先为镜头 " + shot.getId() + " 绑定视频");
        }
        return media.normalizeAndVerifyProjectMedia(project, ref);
    }

    Finding inspect(long project, StoryboardItem shot, List<String> motionRisks) {
        long id = shot.getId();
        String video = source(project, shot);
        var check = prechecks.selectOne(Wrappers.<MediaPrecheckEntity>lambdaQuery()
                .eq(MediaPrecheckEntity::getProjectId, project).eq(MediaPrecheckEntity::getTargetKind, TargetKinds.SHOT)
                .eq(MediaPrecheckEntity::getTargetId, id).eq(MediaPrecheckEntity::getMediaResourceId, video)
                .orderByDesc(MediaPrecheckEntity::getId).last("LIMIT 1"));
        var report = critics.selectOne(Wrappers.<VlmCriticReportEntity>lambdaQuery()
                .eq(VlmCriticReportEntity::getProjectId, project).eq(VlmCriticReportEntity::getTargetKind, TargetKinds.SHOT)
                .eq(VlmCriticReportEntity::getTargetId, id).eq(VlmCriticReportEntity::getMediaResourceId, video)
                .orderByDesc(VlmCriticReportEntity::getId).last("LIMIT 1"));
        var pack = packs.selectOne(Wrappers.<ShotReferencePackEntity>lambdaQuery()
                .eq(ShotReferencePackEntity::getProjectId, project).eq(ShotReferencePackEntity::getShotId, id));
        var performance = craft.findPerformanceDialogueReadOnly(project, id);
        var lines = voices.selectList(Wrappers.<VocalActingScoreEntity>lambdaQuery()
                .eq(VocalActingScoreEntity::getProjectId, project).eq(VocalActingScoreEntity::getShotId, id)
                .orderByAsc(VocalActingScoreEntity::getLineIndex));
        var route = craft.findShotRoutingReadOnly(project, id);
        boolean hero = route != null && ModelTierCapabilityRouterService.TIER_S.equals(route.getShotTier());
        List<Object> evidence = new ArrayList<>(Arrays.asList(check, report, pack, performance, lines, hero));
        var visual = dependencies.visual(project, shot, ApprovalScope.TRIAGE);
        var sources = json.read(visual.snapshot(), JsonNode.class).path("dependencies");
        evidence.add(visual.dependencyDigest());
        List<String> reasons = new ArrayList<>(motionRisks);
        boolean failed = !motionRisks.isEmpty();
        if (check == null) {
            reasons.add("待技术预检");
        } else if (check.getPassed() != 1) {
            reasons.add("技术预检未通过");
            failed = true;
        }
        if (report == null) {
            reasons.add("待连续性预审");
        } else if (!"PASS".equals(report.getVerdict()) || report.getOverallScore() < 70) {
            reasons.add("连续性未通过");
            failed = true;
        } else if (report.getSignalMetricsJson() != null && "SOFT_YELLOW_AESTHETIC".equals(
                json.read(report.getSignalMetricsJson(), JsonNode.class).path("deliveryQuality").asText())) {
            reasons.add("构图、光影或节奏建议");
        } else if (report.getOverallScore() < 90) {
            reasons.add("连续性需复核");
        }
        if (pack == null) {
            reasons.add("待装配参考图");
        } else if (pack.getReadinessPassed() != 1 || !matchesAnchors(project, pack, evidence)) {
            reasons.add("定妆或参考图需复核");
        }
        boolean alignedToCurrent = performance != null && performance.getLipsyncAlignmentScore() != null
                && video.equals(performance.getLipsyncVideoMediaId());
        boolean failedPerformance = alignedToCurrent && performance.getGatePassed() != 1;
        boolean failedVoice = lines.stream().anyMatch(line -> line.getProsodyGatePassed() != 1
                && line.getMismatchDiagnosis() != null);
        if (failedPerformance || failedVoice) {
            reasons.add("口型或表演未对齐");
            failed = true;
        } else if ((shot.getDialogue() != null && !shot.getDialogue().isBlank() || performance != null || !lines.isEmpty())
                && (!alignedToCurrent || lines.isEmpty()
                || lines.stream().anyMatch(line -> line.getProsodyGatePassed() != 1))) {
            reasons.add("待对白核验");
        }
        if (!calibration.trusted(project, id, null)) {
            reasons.add("实测证据或分层校准不足");
        }
        if (hero) {
            reasons.add("S 级主戏");
        }
        Long start = null;
        Long end = null;
        String category = motionRisks.isEmpty() ? "TECHNICAL" : "MOMENTUM_REVERSE";
        if (failed) {
            JsonNode frame = first(report == null ? null : report.getDefectFramesJson());
            JsonNode black = first(check == null ? null : check.getBlackSegmentsJson());
            if (frame != null && frame.path("timestampSec").isNumber()) {
                long time = Math.round(frame.get("timestampSec").asDouble() * 1000);
                start = Math.max(0, time - 160);
                end = time + 200;
                category = frame.path("code").asText("CONTINUITY");
            } else if (black != null) {
                start = Math.round(black.path("startSec").asDouble() * 1000);
                end = Math.round(black.path("endSec").asDouble() * 1000);
                category = "BLACK_SEGMENT";
            } else if ((failedPerformance || failedVoice) && alignedToCurrent
                    && performance.getSpeechEndMs() > performance.getSpeechStartMs()) {
                start = performance.getSpeechStartMs().longValue();
                end = performance.getSpeechEndMs().longValue();
                category = "TRAILING_LIP_FLAP";
            }
        }
        return new Finding(id, video, shot.getVersion(), failed ? "RED" : reasons.isEmpty() ? "GREEN" : "AMBER",
                reasons, hero, json.hash(evidence), start, end, category, json.hash(sources.required("videoUrl")),
                json.hash(sources.required("generatedVideoUrl")), visual.dependencyDigest());
    }

    private JsonNode first(String raw) {
        return raw == null ? null : json.read(raw, JsonNode.class).get(0);
    }

    private boolean matchesAnchors(long project, ShotReferencePackEntity pack, List<Object> evidence) {
        var slots = json.read(pack.getSelectedSlotBindingsJson(), JsonNode.class);
        for (var slot : slots) {
            var matrix = anchors.selectOne(Wrappers.<VisualAnchorMatrixEntity>lambdaQuery()
                    .eq(VisualAnchorMatrixEntity::getProjectId, project)
                    .eq(VisualAnchorMatrixEntity::getTargetKind, slot.path("targetKind").asText())
                    .eq(VisualAnchorMatrixEntity::getTargetId, slot.path("targetId").asLong()));
            evidence.add(matrix);
            if (matrix == null || matrix.getGatePassed() != 1 || matrix.getCompletenessScore() < 80) {
                return false;
            }
            String expected = switch (slot.path("slotKind").asText()) {
                case "FRONT" -> matrix.getFrontMediaId();
                case "SIDE_3Q" -> matrix.getSide3qMediaId();
                case "BACK" -> matrix.getBackMediaId();
                case "EXPRESSION_GRID" -> matrix.getExpressionGridMediaId();
                case "PROP_DETAIL" -> matrix.getPropDetailMediaId();
                default -> null;
            };
            if (expected == null || !Objects.equals(expected, slot.path("mediaId").asText())) {
                return false;
            }
        }
        return slots.isArray() && !slots.isEmpty();
    }
}

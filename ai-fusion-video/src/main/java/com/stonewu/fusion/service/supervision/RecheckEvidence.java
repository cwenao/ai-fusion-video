package com.stonewu.fusion.service.supervision;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.supervision.*;
import com.stonewu.fusion.entity.supervision.phase2a.VlmCriticReportEntity;
import com.stonewu.fusion.entity.supervision.phase4a.VocalActingScoreEntity;
import com.stonewu.fusion.entity.supervision.phase3a.PerformanceDialogueTrackEntity;
import com.stonewu.fusion.mapper.media.MediaResourceMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.supervision.*;
import com.stonewu.fusion.mapper.supervision.phase3a.PerformanceDialogueTrackMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.VocalActingScoreMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.phase2a.OpenAiCompatibleVisionProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.*;
import com.fasterxml.jackson.databind.JsonNode;

@Component
@RequiredArgsConstructor
public class RecheckEvidence {
    private final MultimodalRecheckHistoryMapper history;
    private final MediaResourceMapper media;
    private final MediaPrecheckMapper prechecks;
    private final PerformanceDialogueTrackMapper tracks;
    private final VocalActingScoreMapper scores;
    private final StoryboardItemMapper shots;
    private final CanvasJson json;
    private final OpenAiCompatibleVisionProvider provider;

    public String dialogue(long project, String kind, long id) {
        if (!TargetKinds.SHOT.equals(kind)) {
            return null;
        }
        var shot = shots.selectById(id);
        if (shot.getDialogue() != null && !shot.getDialogue().isBlank()) {
            return shot.getDialogue();
        }
        var track = tracks.selectOne(Wrappers.<PerformanceDialogueTrackEntity>query()
                .eq("project_id", project).eq("shot_id", id));
        if (track != null && track.getDialogueText() != null && !track.getDialogueText().isBlank()) {
            return track.getDialogueText();
        }
        // 未用于成片的试读谱不声明镜头有对白。表演谱一旦存在仍独立校验其证据等级。
        return null;
    }

    public record Grade(List<String> missing, boolean deterministic) {
        public String name() {
            return missing.isEmpty() ? deterministic ? "DETERMINISTIC_VERIFIED" : "REAL_VLM_AUDIO"
                    : "HEURISTIC_DEGRADED";
        }
    }

    public void append(long project, String kind, long target, String resource, int line, String item, String modality,
                       String stage, String reason, Grade grade, boolean pass, Object payload) {
        var row = new MultimodalRecheckHistory();
        row.setProjectId(project);
        row.setTargetKind(kind);
        row.setTargetId(target);
        var source = resource == null ? null : media.selectById(resource);
        if (source != null && !Objects.equals(source.getProjectId(), project)) {
            throw SupervisionException.invalid("复检素材不属于当前项目");
        }
        row.setMediaDigest(source == null ? json.hash(List.of("NO_MEDIA", project, target, line)) : source.getContentHash());
        row.setLineIdx(line);
        row.setCheckItem(item);
        row.setModality(modality);
        row.setFunnelStage(stage);
        row.setEvalVersion(provider.evaluationVersion());
        row.setApplicability(reason == null ? "REQUIRED" : "NOT_APPLICABLE");
        row.setEvidenceGrade(grade.name());
        row.setVerdict(!grade.missing().isEmpty() ? "DEGRADED_BLOCKED" : pass ? "PASS" : "FAIL");
        row.setMissingChecksJson(json.write(grade.missing()));
        row.setEvidencePayloadJson(json.write(Map.of("reason", reason == null ? "REQUIRED" : reason, "data", payload)));
        history.insert(row);
    }

    public List<MultimodalRecheckHistory> list(long project, long shot, long cursor, int limit) {
        if (cursor < 0 || limit < 1 || limit > 100) {
            throw SupervisionException.invalid("请检查复检记录分页范围");
        }
        return history.selectList(Wrappers.<MultimodalRecheckHistory>query().eq("project_id", project)
                .eq("target_kind", TargetKinds.SHOT).eq("target_id", shot).gt("id", cursor)
                .orderByAsc("id").last("LIMIT " + limit));
    }

    public boolean current(VlmCriticReportEntity report) {
        var file = media.selectById(report.getMediaResourceId());
        if (file == null || !Objects.equals(file.getProjectId(), report.getProjectId()) || !"READY".equals(file.getState())) {
            return false;
        }
        var latest = history.selectOne(Wrappers.<MultimodalRecheckHistory>query()
                .eq("project_id", report.getProjectId()).eq("target_kind", report.getTargetKind())
                .eq("target_id", report.getTargetId()).eq("media_digest", file.getContentHash())
                .eq("line_idx", -1).eq("check_item", "VISUAL").eq("eval_version", report.getEvalVersion())
                .orderByDesc("id").last("LIMIT 1"));
        return latest != null && "PASS".equals(latest.getVerdict()) && "REAL_VLM_AUDIO".equals(latest.getEvidenceGrade());
    }

    public void project(VlmCriticReportEntity report, ModalityCheckPlan plan, List<String> missing, boolean passed) {
        long project = report.getProjectId();
        long shot = report.getTargetId();
        String kind = report.getTargetKind();
        String id = report.getMediaResourceId();
        Grade grade = new Grade(missing, false);
        var evidence = Map.of("attempt", report.getAttemptNo(), "metrics", report.getSignalMetricsJson(),
                "violations", report.getViolatedDimensionsJson());
        var metrics = json.read(report.getSignalMetricsJson(), JsonNode.class);
        var hard = metrics.required("deterministicDefects");
        append(project, kind, shot, id, -1, "STREAM", "VIDEO_AUDIO", "L1_DETERMINISTIC", null,
                new Grade(List.of(), true), hard.isEmpty(), hard);
        append(project, kind, shot, id, -1, "CONTACT_SHEET", "VIDEO", "L2_CONTACT_SHEET", null,
                grade, passed, report.getContactSheetMediaId());
        for (var item : plan.items()) {
            append(project, kind, shot, id, -1, item.code(), item.modality(), "L3_DEEP_WINDOWED", item.reason(),
                    item.required() ? grade : new Grade(List.of(), true), !item.required() || passed, evidence);
        }
        if (!TargetKinds.SHOT.equals(kind) || !passed || !missing.isEmpty()) {
            return;
        }
        var check = prechecks.selectOne(Wrappers.<MediaPrecheckEntity>query().eq("project_id", project)
                .eq("target_kind", kind).eq("target_id", shot).eq("media_resource_id", id)
                .orderByDesc("id").last("LIMIT 1 FOR UPDATE"));
        if (check != null && Integer.valueOf(1).equals(check.getPassed()) && check.getMissingMandatoryChecksJson() != null) {
            var remaining = new ArrayList<String>();
            for (var item : json.read(check.getMissingMandatoryChecksJson(), JsonNode.class)) {
                boolean verified = switch (item.asText()) {
                    case "SUBTITLE_OCR" -> plan.required().containsAll(List.of("SUBTITLE", "TRANSCRIPTION"));
                    case "TRANSCRIPTION" -> plan.required().contains("TRANSCRIPTION");
                    default -> false;
                };
                if (!verified) {
                    remaining.add(item.asText());
                }
            }
            var projection = new Grade(remaining, false);
            check.setEvidenceGrade(projection.name());
            check.setMissingMandatoryChecksJson(json.write(remaining));
            prechecks.updateById(check);
        }
        var track = tracks.selectForUpdate(project, shot);
        if (track == null || !id.equals(track.getLipsyncVideoMediaId()) || track.getLipsyncAlignmentScore() == null
                || !Objects.equals(plan.dialogue(), track.getDialogueText())) {
            return;
        }
        track.setEvidenceGrade(grade.name());
        track.setMissingMandatoryChecksJson("[]");
        tracks.updateById(track);
        for (var line : scores.selectList(Wrappers.<VocalActingScoreEntity>query().eq("project_id", project)
                .eq("shot_id", shot).orderByAsc("line_index").last("FOR UPDATE"))) {
            if (line.getSourceAudioMediaId() != null && line.getMeasuredRmsDb() != null) {
                line.setEvidenceGrade(grade.name());
                line.setMissingMandatoryChecksJson("[]");
                scores.updateById(line);
                append(project, kind, shot, id, line.getLineIndex(), "VOCAL_DYNAMICS", "AUDIO",
                        "L3_DEEP_WINDOWED", null, grade, passed && line.getProsodyGatePassed() == 1, evidence);
            }
        }
    }
}

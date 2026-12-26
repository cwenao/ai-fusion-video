package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.entity.supervision.MediaPrecheckEntity;
import com.stonewu.fusion.entity.supervision.phase3a.PerformanceDialogueTrackEntity;
import com.stonewu.fusion.entity.supervision.phase4a.VocalActingScoreEntity;
import com.stonewu.fusion.mapper.supervision.MediaPrecheckMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.PerformanceDialogueTrackMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.VocalActingScoreMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.stonewu.fusion.entity.supervision.phase2a.VlmCriticReportEntity;
import com.stonewu.fusion.mapper.supervision.BlindLabelMapper;
import com.stonewu.fusion.mapper.supervision.BlindLabelMapper.Counts;
import com.stonewu.fusion.mapper.supervision.phase2a.VlmCriticReportMapper;
import com.stonewu.fusion.service.canvas.CanvasAccessPolicy;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import com.stonewu.fusion.service.supervision.runtime.PrincipalScope;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

@Service
@RequiredArgsConstructor
public class BlindLabelCalibrationService {
    private static final String OPEN = "CALIBRATED_UNLOCKED";
    private static final String LOCKED = "UNTRUSTED_LOCKED";
    private static final String DRIFT = "DRIFT_REVERTED";
    private static final Set<String> DIMENSIONS = Set.of("dialect", "occlusion", "multi_character_frame", "art_style");
    private final MediaPrecheckMapper prechecks;
    private final PerformanceDialogueTrackMapper performance;
    private final VocalActingScoreMapper voices;
    private final BlindLabelMapper labels;
    private final VlmCriticReportMapper reports;
    private final CanvasAccessPolicy access;
    private final CanvasJson json;
    private final FormalAdmissionService admission;
    private final ApprovalDependencyDigestService dependencies;

    public record Label(long reportId, Boolean truth, Map<String, String> strata) {
    }

    public record Result(String stratum, int sampleCount, Double falsePassRate, Double falseRejectRate, String state) {
    }

    private void manager(long project, CanvasActor actor) {
        var binding = PrincipalScope.current();
        SupervisionApproval.requireManager((binding == null || binding.principal().credentialId() == null)
                && access.canManageProject(project, actor));
    }

    public List<BlindLabelMapper.Pending> pending(long project, long cursor, int limit, CanvasActor actor) {
        manager(project, actor);
        if (cursor < 0 || limit < 1 || limit > 100) {
            throw SupervisionException.invalid("请检查盲标分页范围");
        }
        return labels.pending(project, cursor, limit);
    }

    public List<Result> list(long project, CanvasActor actor) {
        manager(project, actor);
        return labels.list(project).stream().map(this::measure).toList();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public List<Result> record(long project, Label label, CanvasActor actor) {
        manager(project, actor);
        var report = reports.selectById(label.reportId());
        if (report == null || report.getProjectId() != project || !TargetKinds.SHOT.equals(report.getTargetKind())) {
            throw SupervisionException.notFound("盲标报告不存在");
        }
        admission.owned(project, report.getTargetId());
        if (label.truth() == null || label.strata() == null || !"REMOTE_VISION".equals(report.getProviderMode())
                || !complete(report.getEvidenceGrade(), report.getMissingMandatoryChecksJson())
                || !label.strata().equals(strata(report))) {
            throw SupervisionException.invalid("请核对实测报告分层并填写人工结论");
        }
        var keys = keys(label.strata());
        boolean predicted = "PASS".equals(report.getVerdict());
        try {
            labels.sample(project, label.reportId(), json.write(label.strata()), predicted, label.truth(), actor.userId());
        } catch (DuplicateKeyException duplicate) {
            throw new SupervisionException(409, "ALREADY_LABELED", "该报告已标注", Map.of());
        }
        List<Result> results = new ArrayList<>();
        for (String key : keys) {
            labels.accumulate(project, key, label.truth(), predicted);
            var result = measure(labels.lock(project, key));
            labels.state(project, key, result.state());
            results.add(result);
        }
        return results;
    }

    private Result measure(Counts c) {
        int negatives = c.samples() - c.positives();
        Double fp = negatives == 0 ? null : (double) c.falsePass() / negatives;
        Double fn = c.positives() == 0 ? null : (double) c.falseReject() / c.positives();
        boolean qualified = c.samples() >= 20 && c.positives() >= 5 && negatives >= 5 && fp <= 0.05 && fn <= 0.10;
        return new Result(c.stratum(), c.samples(), fp, fn, qualified ? OPEN : LOCKED.equals(c.state()) ? LOCKED : DRIFT);
    }

    public boolean trusted(long project, long shot, Integer score) {
        var report = reports.selectOne(Wrappers.<VlmCriticReportEntity>lambdaQuery()
                .eq(VlmCriticReportEntity::getProjectId, project).eq(VlmCriticReportEntity::getTargetKind, TargetKinds.SHOT)
                .eq(VlmCriticReportEntity::getTargetId, shot).orderByDesc(VlmCriticReportEntity::getId).last("LIMIT 1"));
        if (report == null || !"PASS".equals(report.getVerdict()) || !"REMOTE_VISION".equals(report.getProviderMode())
                || !complete(report.getEvidenceGrade(), report.getMissingMandatoryChecksJson())
                || score != null && score > report.getOverallScore()) {
            return false;
        }
        if (report.getSignalMetricsJson() == null) {
            return false;
        }
        JsonNode measured = json.read(report.getSignalMetricsJson(), JsonNode.class);
        var current = dependencies.evaluationInput(project, TargetKinds.SHOT, shot);
        if (!current.matches(measured.path("evaluatedVersion").asInt(-1),
                measured.path("evaluatedInputDigest").asText())) {
            return false;
        }
        String source = Phase2aManagedMediaHelper.shotVideoReference(admission.owned(project, shot));
        if (source == null || !report.getMediaResourceId().equals(MediaReference.managed(source) ? MediaReference.id(source) : source)) {
            return false;
        }
        return completeSupportingChecks(project, shot, report.getMediaResourceId()) && qualified(strata(report), project);
    }

    // 独立预检和表演证据一旦产生，不能仅凭另一份高分报告将其缺项清零。
    private boolean completeSupportingChecks(long project, long shot, String media) {
        var check = prechecks.selectOne(Wrappers.<MediaPrecheckEntity>lambdaQuery()
                .eq(MediaPrecheckEntity::getProjectId, project).eq(MediaPrecheckEntity::getTargetKind, TargetKinds.SHOT)
                .eq(MediaPrecheckEntity::getTargetId, shot).eq(MediaPrecheckEntity::getMediaResourceId, media)
                .orderByDesc(MediaPrecheckEntity::getId).last("LIMIT 1"));
        if (check != null && (!Integer.valueOf(1).equals(check.getPassed())
                || !complete(check.getEvidenceGrade(), check.getMissingMandatoryChecksJson()))) {
            return false;
        }
        var track = performance.selectOne(Wrappers.<PerformanceDialogueTrackEntity>lambdaQuery()
                .eq(PerformanceDialogueTrackEntity::getProjectId, project).eq(PerformanceDialogueTrackEntity::getShotId, shot));
        if (track != null && (!media.equals(track.getLipsyncVideoMediaId()) || !Integer.valueOf(1).equals(track.getGatePassed())
                || !complete(track.getEvidenceGrade(), track.getMissingMandatoryChecksJson()))) {
            return false;
        }
        return voices.selectList(Wrappers.<VocalActingScoreEntity>lambdaQuery()
                .eq(VocalActingScoreEntity::getProjectId, project).eq(VocalActingScoreEntity::getShotId, shot)).stream()
                .allMatch(line -> Integer.valueOf(1).equals(line.getProsodyGatePassed())
                        && complete(line.getEvidenceGrade(), line.getMissingMandatoryChecksJson()));
    }

    private boolean complete(String grade, String missing) {
        return "REAL_VLM_AUDIO".equals(grade) && "[]".equals(missing);
    }

    public boolean qualified(Map<String, String> strata, long project) {
        if (!strata.keySet().equals(DIMENSIONS)) {
            return false;
        }
        for (String key : keys(strata)) {
            var current = labels.lock(project, key);
            if (current == null || !OPEN.equals(current.state()) || !OPEN.equals(measure(current).state())) {
                return false;
            }
        }
        return true;
    }

    private Map<String, String> strata(VlmCriticReportEntity report) {
        return report.getStrataJson() == null ? Map.of() : json.read(report.getStrataJson(), new TypeReference<>() {
        });
    }

    private List<String> keys(Map<String, String> strata) {
        if (strata.isEmpty() || !DIMENSIONS.containsAll(strata.keySet()) || strata.values().stream()
                .anyMatch(v -> v == null || v.isBlank() || v.length() > 48 || v.contains("|") || v.contains("="))) {
            throw SupervisionException.invalid("盲标分层无效");
        }
        // 四维最多十五组。按统一键序加锁，避免两个组合以不同顺序更新共享类别。
        var keys = new ArrayList<String>();
        new TreeMap<>(strata).forEach((key, value) -> {
            String axis = key + "=" + value;
            int prior = keys.size();
            for (int i = 0; i < prior; i++) {
                keys.add(keys.get(i) + "|" + axis);
            }
            keys.add(axis);
        });
        return keys.stream().sorted().toList();
    }
}

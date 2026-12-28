package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.mapper.supervision.BlindLabelMapper.Families;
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
import com.stonewu.fusion.service.supervision.phase2a.OpenAiCompatibleVisionProvider;
import java.util.ArrayList;
import java.util.Comparator;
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
    private final OpenAiCompatibleVisionProvider provider;
    private final RecheckEvidence evidence;
    private final ShotExecutionCompiler compiler;
    private final BlindLabelMapper labels;
    private final VlmCriticReportMapper reports;
    private final CanvasAccessPolicy access;
    private final CanvasJson json;
    private final FormalAdmissionService admission;
    private final ApprovalDependencyDigestService dependencies;

    public record Label(long reportId, Boolean truth, Map<String, String> strata) {
    }

    public record Result(String stratum, int sampleCount, Double falsePassRate, Double falseRejectRate, String state,
                         int positives, int negatives, Double fpUpper95, Double fnUpper95, int holdoutCount,
                         double holdoutCoverage, Double holdoutFp, Double holdoutFn, Double holdoutFpUpper95,
                         Double holdoutFnUpper95, String evalVersion, String reviewMode, Families families) {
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
        return labels.pending(project, cursor, limit, provider.evaluationVersion());
    }

    public List<Result> list(long project, CanvasActor actor) {
        manager(project, actor);
        String version = provider.evaluationVersion();
        return labels.list(project, version).stream().map(c -> measure(project, c, version)).toList();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public List<Result> record(long project, Label label, CanvasActor actor) {
        manager(project, actor);
        var report = reports.selectById(label.reportId());
        if (report == null || report.getProjectId() != project || !TargetKinds.SHOT.equals(report.getTargetKind())) {
            throw SupervisionException.notFound("盲标报告不存在");
        }
        admission.owned(project, report.getTargetId());
        String version = provider.evaluationVersion();
        if (!version.equals(report.getEvalVersion()) || report.getAssetFamilyKey() == null) {
            throw SupervisionException.invalid("评测版本已变化，请重新评审");
        }
        boolean held = holdout(report.getAssetFamilyKey());
        if (label.truth() == null || label.strata() == null || !"REMOTE_VISION".equals(report.getProviderMode())
                || !complete(report.getEvidenceGrade(), report.getMissingMandatoryChecksJson())
                || !label.strata().equals(strata(report))) {
            throw SupervisionException.invalid("请核对实测报告分层并填写人工结论");
        }
        var keys = keys(label.strata());
        boolean predicted = "PASS".equals(report.getVerdict());
        try {
            labels.sample(project, label.reportId(), json.write(label.strata()), predicted, label.truth(), actor.userId(),
                    version, report.getAssetFamilyKey(), held);
        } catch (DuplicateKeyException duplicate) {
            throw new SupervisionException(409, "ALREADY_LABELED", "该报告已标注", Map.of());
        }
        List<Result> results = new ArrayList<>();
        for (String key : keys) {
            labels.accumulate(project, key, label.truth(), predicted, version, held);
            var result = measure(project, labels.lock(project, key, version), version);
            labels.state(project, key, result.state());
            results.add(result);
        }
        return results;
    }

    // 素材族摘要稳定分桶。切分不依赖标签、报告序号或模型版本。
    public static boolean holdout(String family) {
        return Long.parseLong(family.substring(0, 8), 16) % 5 == 0;
    }

    // 反解 P(X <= k | n, p) = 0.05，在对数域递推避免大样本下的概率下溢。
    static Double upper95(int k, int n) {
        if (n == 0) {
            return null;
        }
        if (k == n) {
            return 1.0;
        }
        double low = 0, high = 1;
        for (int i = 0; i < 60; i++) {
            double mid = (low + high) / 2;
            double term = n * Math.log1p(-mid);
            double sum = term;
            for (int j = 1; j <= k; j++) {
                term += Math.log((double) (n - j + 1) / j) + Math.log(mid) - Math.log1p(-mid);
                sum = Math.max(sum, term) + Math.log1p(Math.exp(-Math.abs(sum - term)));
            }
            if (sum > Math.log(0.05)) {
                low = mid;
            } else {
                high = mid;
            }
        }
        return high;
    }

    private Result measure(long project, Counts c, String version) {
        var subset = new TreeMap<String, String>();
        for (String axis : c.stratum().split("\\|")) {
            int separator = axis.indexOf('=');
            subset.put(axis.substring(0, separator), axis.substring(separator + 1));
        }
        return measure(c, version, labels.families(project, version, json.write(subset)));
    }

    static Result measure(Counts c, String version, Families families) {
        int negatives = c.samples() - c.positives();
        Double fp = negatives == 0 ? null : (double) c.falsePass() / negatives;
        Double fn = c.positives() == 0 ? null : (double) c.falseReject() / c.positives();
        boolean qualified = c.samples() >= 20 && c.positives() >= 5 && negatives >= 5 && fp <= 0.05 && fn <= 0.10;
        int hn = c.heldSamples() - c.heldPositives();
        Double hfp = hn == 0 ? null : (double) c.heldFp() / hn;
        Double hfn = c.heldPositives() == 0 ? null : (double) c.heldFn() / c.heldPositives();
        double coverage = c.samples() == 0 ? 0.0 : (double) c.heldSamples() / c.samples();
        Double fpUpper = upper95(c.falsePass(), negatives);
        Double fnUpper = upper95(c.falseReject(), c.positives());
        Double heldFpUpper = upper95(c.heldFp(), hn);
        Double heldFnUpper = upper95(c.heldFn(), c.heldPositives());
        qualified = qualified && hn >= 5 && c.heldPositives() >= 5 && coverage >= 0.2
                && negatives > hn && c.positives() > c.heldPositives() && hfp <= 0.05 && hfn <= 0.10
                && fpUpper <= 0.30 && fnUpper <= 0.35 && heldFpUpper <= 0.30 && heldFnUpper <= 0.35
                && families.training() >= 2 && families.held() >= 2;
        return new Result(c.stratum(), c.samples(), fp, fn, qualified ? OPEN : LOCKED.equals(c.state()) ? LOCKED : DRIFT,
                c.positives(), negatives, fpUpper, fnUpper,
                c.heldSamples(), coverage, hfp, hfn, heldFpUpper, heldFnUpper,
                version, qualified ? "AUTO_ELIGIBLE" : "HUMAN_REQUIRED", families);
    }

    public boolean trusted(long project, long shot, Integer score) {
        var report = reports.selectOne(Wrappers.<VlmCriticReportEntity>lambdaQuery()
                .eq(VlmCriticReportEntity::getProjectId, project).eq(VlmCriticReportEntity::getTargetKind, TargetKinds.SHOT)
                .eq(VlmCriticReportEntity::getTargetId, shot).orderByDesc(VlmCriticReportEntity::getId).last("LIMIT 1"));
        if (report == null || !provider.evaluationVersion().equals(report.getEvalVersion()) || !"PASS".equals(report.getVerdict()) || !"REMOTE_VISION".equals(report.getProviderMode())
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
        if (!compiler.compile(project, shot, false).compiledDigest().equals(measured.path("compiledDigest").textValue())) {
            return false;
        }
        return evidence.current(report) && completeSupportingChecks(project, shot, report.getMediaResourceId())
                && qualified(strata(report), project);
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
        var lines = voices.selectList(Wrappers.<VocalActingScoreEntity>lambdaQuery()
                .eq(VocalActingScoreEntity::getProjectId, project).eq(VocalActingScoreEntity::getShotId, shot));
        String dialogue = evidence.dialogue(project, TargetKinds.SHOT, shot);
        if (dialogue != null && !dialogue.isBlank() && (track == null || lines.isEmpty()
                || track.getLipsyncAlignmentScore() == null || lines.stream().anyMatch(line -> line.getSourceAudioMediaId() == null)
                || !dialogue.equals(track.getDialogueText())
                || !dialogue.equals(String.join("", lines.stream().sorted(Comparator.comparing(
                        VocalActingScoreEntity::getLineIndex)).map(VocalActingScoreEntity::getDialogueText).toList())))) {
            return false;
        }
        return lines.stream().allMatch(line -> Integer.valueOf(1).equals(line.getProsodyGatePassed())
                        && complete(line.getEvidenceGrade(), line.getMissingMandatoryChecksJson()));
    }

    private boolean complete(String grade, String missing) {
        return ("REAL_VLM_AUDIO".equals(grade) || "DETERMINISTIC_VERIFIED".equals(grade)) && "[]".equals(missing);
    }

    public boolean qualified(Map<String, String> strata, long project) {
        if (!strata.keySet().equals(DIMENSIONS)) {
            return false;
        }
        var version = provider.evaluationVersion();
        for (String key : keys(strata)) {
            var current = labels.lock(project, key, version);
            if (current == null || !OPEN.equals(current.state()) || !OPEN.equals(measure(project, current, version).state())) {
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

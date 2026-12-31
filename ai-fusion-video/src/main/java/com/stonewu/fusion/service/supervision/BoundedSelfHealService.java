package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.entity.supervision.DeliverySnapshot;
import com.stonewu.fusion.mapper.supervision.DeliverySnapshotMapper;
import com.stonewu.fusion.service.supervision.kernel.BurnRateBreaker;
import org.springframework.beans.factory.annotation.Autowired;
import com.stonewu.fusion.service.supervision.runtime.PrincipalScope;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDateTime;
import com.stonewu.fusion.entity.media.MediaResourceEntity;
import com.stonewu.fusion.mapper.media.MediaResourceMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.SelfHealCandidate;
import com.stonewu.fusion.entity.supervision.phase4a.TableReadSessionEntity;
import com.stonewu.fusion.entity.supervision.phase4a.VocalActingScoreEntity;
import com.stonewu.fusion.mapper.storyboard.StoryboardEpisodeMapper;
import com.stonewu.fusion.mapper.supervision.SelfHealCandidateMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.TableReadSessionMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.VocalActingScoreMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.kernel.RunEpochService;
import com.stonewu.fusion.service.supervision.phase2a.MultimodalVisionProvider.VisionEvaluation;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import com.stonewu.fusion.service.supervision.phase2a.VlmContinuityCriticService;
import com.stonewu.fusion.service.supervision.phase2b.SurgicalRepairRouterService;
import com.stonewu.fusion.service.supervision.phase3b.ModelTierCapabilityRouterService;
import com.stonewu.fusion.service.supervision.phase4a.Phase4aOwnershipHelper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import java.util.function.Supplier;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class BoundedSelfHealService {
    @Autowired
    private ShotExecutionCompiler executionCompiler;

    public static final int MAX_ATTEMPTS = 2;
    private final DeliverySnapshotMapper snapshots;
    private final RenderAuthorization authorization;
    private final SupervisionPrincipalResolver principals;
    private final BurnRateBreaker breaker;
    private final SelfHealCandidateMapper candidates;
    private final StoryboardEpisodeMapper episodes;
    private final Phase4aOwnershipHelper ownership;
    private final FormalAdmissionService admission;
    private final RunEpochService epochs;
    private final ChargeLedgerService charges;
    private final SurgicalRepairRouterService surgery;
    private final ModelTierCapabilityRouterService routing;
    private final VlmContinuityCriticService critic;
    private final DecisionInboxService decisions;
    private final TargetLeaseService leases;
    private final TargetGovernanceService governance;
    private final StoryboardMutationGateway gateway;
    private final ApprovalDependencyDigestService evidence;
    private final TableReadSessionMapper reads;
    private final VocalActingScoreMapper scores;
    private final BlindLabelCalibrationService calibration;
    private final LocalCandidateRenderer renderer;
    private final ObjectProvider<SubtitleOcrVerifier> ocr;
    private final Phase2aManagedMediaHelper media;
    private final MediaResourceMapper resources;
    private final ArtifactProvenance provenance;
    private final DispatchGuard guard;
    private final CanvasJson json;
    private final PlatformTransactionManager transactions;

    public record Region(double x, double y, double w, double h) {
        boolean valid() {
            return x >= 0 && y >= 0 && w > 0 && h > 0 && x + w <= 1 && y + h <= 1;
        }
    }

    public record Request(String requestId, long runId, long runEpoch, long shotId, int expectedVersion,
                          String faultCode, long timecodeStartMs, long timecodeEndMs, Region region,
                          int audioShiftMs, List<String> modelTiers) {
    }

    private record Work(SelfHealCandidate row, List<StoryboardItem> window, String source, String locked) {
    }

    private record Review(String candidate, VisionEvaluation before, VisionEvaluation after, boolean ocrPassed) {
    }

    private <T> T transaction(Supplier<T> action) {
        var tx = new TransactionTemplate(transactions);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return EpochTransaction.commit(tx, () -> {
            charges.lockDispatch();
            return action.get();
        });
    }

    public SelfHealCandidate repair(long project, Request request, CanvasActor actor) {
        if (request.requestId() != null && request.requestId().startsWith("canvas:")) {
            throw SupervisionException.invalid("请通过画框审片授权返修");
        }
        return repair(project, request, actor, null);
    }

    SelfHealCandidate repair(long project, Request request, CanvasActor actor, RenderAuthorization.Permit permit) {
        MediaIoBoundary.requireOutsideTransaction();
        if (request.requestId() == null || !request.requestId().matches("[A-Za-z0-9._:-]{1,128}")
                || request.faultCode() == null || request.region() == null || !request.region().valid()
                || request.timecodeStartMs() < 0 || request.timecodeEndMs() <= request.timecodeStartMs()
                || request.timecodeEndMs() - request.timecodeStartMs() > 90000) {
            throw SupervisionException.invalid("请核对请求编号、缺陷区域和时间码");
        }
        var work = transaction(() -> prepare(project, request, actor, permit));
        if (work.window() == null) {
            return work.row();
        }
        try {
            var review = execute(work, request, actor);
            return transaction(() -> finish(work, request, review, actor, permit));
        } catch (RunEpochService.Held held) {
            throw held;
        } catch (IOException | RuntimeException failure) {
            log.warn("候选复验中止 id={} type={}", work.row().getId(), failure.getClass().getSimpleName());
            return transaction(() -> {
                lockEpisode(work.row().getEpisodeId());
                var row = candidates.selectById(work.row().getId());
                return "REVIEWING".equals(row.getStatus()) ? escalate(row, "REVIEW_INCOMPLETE", actor) : row;
            });
        }
    }

    private Work prepare(long project, Request req, CanvasActor actor, RenderAuthorization.Permit permit) {
        var shot = admission.owned(project, req.shotId());
        long episode = admission.episode(project, shot).getId();
        charges.requireRepairBudget(project, req.shotId());
        var run = epochs.lock(project, req.runId(), req.runEpoch());
        lockEpisode(episode);
        var history = candidates.selectList(Wrappers.<SelfHealCandidate>lambdaQuery()
                .eq(SelfHealCandidate::getProjectId, project).eq(SelfHealCandidate::getShotId, req.shotId())
                .orderByDesc(SelfHealCandidate::getId));
        String digest = json.hash(req);
        for (var prior : history) {
            if ("REVIEWING".equals(prior.getStatus()) && prior.getCreatedAt().isBefore(LocalDateTime.now().minusMinutes(15))) {
                return new Work(escalate(prior, "REVIEW_TIMEOUT", actor), null, null, null);
            }
            if (prior.getRequestId().equals(req.requestId())) {
                if (!digest.equals(prior.getRequestDigest())) {
                    throw SupervisionException.requestConflict(req.requestId(), "SELF_HEAL");
                }
                return new Work(prior, null, null, null);
            }
        }
        guard.requireOpen();
        epochs.requireOpen(run);
        if (req.expectedVersion() != shot.getVersion()) {
            throw ApprovalDependencyDigestService.stale();
        }
        if (permit == null) {
            requireLease(project, req.shotId());
        } else {
            // 预检额度，实际计费仍逐单通过账本预占。复验收尾不再次检查小时上限。
            breaker.admit(project, 1, null);
            principals.require(project, true);
        }
        if (history.stream().anyMatch(item -> "REVIEWING".equals(item.getStatus()))) {
            throw new SupervisionException(409, "REQUEST_IN_PROGRESS", "镜头正在复验", Map.of());
        }
        var sequence = ownership.findShotsByEpisode(project, episode);
        var window = window(sequence, req.shotId());
        var allowed = permit == null ? surgery.localPrescriptions(req.faultCode()) : List.of("REGION_RECOMPOSE");
        var row = new SelfHealCandidate();
        row.setProjectId(project);
        row.setEpisodeId(episode);
        row.setShotId(req.shotId());
        row.setShotVersion(shot.getVersion());
        row.setRunId(req.runId());
        row.setRunEpoch(req.runEpoch());
        row.setRequestId(req.requestId());
        row.setRequestDigest(digest);
        row.setFaultCode(req.faultCode());
        row.setTimecodeStartMs(req.timecodeStartMs());
        row.setTimecodeEndMs(req.timecodeEndMs());
        row.setRegionJson(json.write(req.region()));
        row.setDependenciesJson(dependencies(project, window));
        row.setAllowedJson(json.write(allowed));
        row.setEvidenceGrade("HEURISTIC_DEGRADED");
        row.setStatus("REVIEWING");
        int count = (int) history.stream().filter(c -> c.getAttempt() != null).count();
        String source = Phase2aManagedMediaHelper.shotVideoReference(shot);
        String locked = "SUBTITLE_TYPO".equals(req.faultCode()) ? lockedLine(project, episode, shot.getId()) : "";
        row.setComparisonJson(json.write(Map.of("before", String.valueOf(source), "after", "PENDING")));
        candidates.insert(row);
        String stop = null;
        if (circuit(row, sequence)) {
            stop = "COMMON_CAUSE";
        } else if (count >= MAX_ATTEMPTS || history.stream().anyMatch(c -> c.getDecisionId() != null)) {
            stop = "HALTED";
        } else if (!routing.permitsLocalRepair(project, shot.getId(), req.modelTiers())) {
            stop = "TIER_BLOCKED";
        } else if (allowed.isEmpty() || locked == null || source == null) {
            stop = "HUMAN_REVIEW";
        }
        if (stop != null) {
            return new Work(escalate(row, stop, actor), null, null, null);
        }
        provenance.requireFinal(source);
        row.setAttempt(count + 1);
        candidates.updateById(row);
        return new Work(row, window, source, locked);
    }

    private void requireLease(long project, long shot) {
        if (PrincipalScope.current() != null) {
            leases.requireActiveOwner(project, TargetKinds.SHOT, shot);
        } else {
            leases.requireWriteAllowed(project, TargetKinds.SHOT, shot, SupervisionRequestContext.current().holderId());
        }
    }

    private void lockEpisode(long episode) {
        episodes.selectOne(Wrappers.<StoryboardEpisode>lambdaQuery()
                .eq(StoryboardEpisode::getId, episode).last("FOR UPDATE"));
    }

    private boolean circuit(SelfHealCandidate row, List<StoryboardItem> sequence) {
        var faults = candidates.selectList(Wrappers.<SelfHealCandidate>lambdaQuery()
                .eq(SelfHealCandidate::getProjectId, row.getProjectId()).eq(SelfHealCandidate::getEpisodeId, row.getEpisodeId())
                .eq(SelfHealCandidate::getFaultCode, row.getFaultCode()));
        var ids = faults.stream().map(SelfHealCandidate::getShotId).collect(Collectors.toSet());
        int streak = 0;
        for (var item : sequence) {
            streak = ids.contains(item.getId()) ? streak + 1 : 0;
            if (streak >= 3) {
                return true;
            }
        }
        return faults.stream().anyMatch(f -> "COMMON_CAUSE".equals(f.getStatus()));
    }

    private List<StoryboardItem> window(List<StoryboardItem> sequence, long shot) {
        for (int i = 0; i < sequence.size(); i++) {
            if (sequence.get(i).getId() == shot) {
                return sequence.subList(Math.max(0, i - 1), Math.min(sequence.size(), i + 2));
            }
        }
        throw ApprovalDependencyDigestService.stale();
    }

    private String dependencies(long project, List<StoryboardItem> window) {
        return json.write(window.stream().map(item -> Map.of("shotId", item.getId(), "version", item.getVersion(),
                "compiledDigest", executionCompiler.compile(project, item.getId(), false).compiledDigest(),
                "digest", evidence.evaluationInput(project, TargetKinds.SHOT, item.getId()).dependencyDigest())).toList());
    }

    private String lockedLine(long project, long episode, long shot) {
        var session = reads.selectOne(Wrappers.<TableReadSessionEntity>lambdaQuery()
                .eq(TableReadSessionEntity::getProjectId, project).eq(TableReadSessionEntity::getEpisodeId, episode));
        if (session == null || session.getApprovedBy() == null || !evidence.approved(session)) {
            return null;
        }
        var lines = scores.selectList(Wrappers.<VocalActingScoreEntity>lambdaQuery()
                .eq(VocalActingScoreEntity::getProjectId, project).eq(VocalActingScoreEntity::getShotId, shot));
        return lines.size() == 1 ? lines.getFirst().getDialogueText() : null;
    }

    private Review execute(Work work, Request req, CanvasActor actor) throws IOException {
        long project = work.row().getProjectId();
        var files = new ArrayList<Path>();
        try {
            Path previous = null;
            Path next = null;
            Path source = null;
            for (var item : work.window()) {
                var file = media.copyManagedMediaToTemp(project, Phase2aManagedMediaHelper.shotVideoReference(item),
                        actor, "heal-", ".mp4");
                files.add(file);
                if (item.getId() == req.shotId()) {
                    source = file;
                } else if (source == null) {
                    previous = file;
                } else {
                    next = file;
                }
            }
            var output = Files.createTempFile("candidate-", ".mp4");
            files.add(output);
            var compiled = executionCompiler.compile(project, req.shotId(), false);
            executionCompiler.record(compiled, "SELF_HEAL", List.of(req, work.source()));
            renderer.render(source, output, req, work.locked());
            var candidate = media.ingestGuide(project, output, "candidate.mp4", "video/mp4", "candidate", actor,
                    ArtifactPurpose.SELF_HEAL_CANDIDATE, MediaKind.VIDEO);
            transaction(() -> {
                lockEpisode(work.row().getEpisodeId());
                var row = candidates.selectById(work.row().getId());
                if (!"REVIEWING".equals(row.getStatus())) {
                    throw ApprovalDependencyDigestService.stale();
                }
                row.setMediaId(candidate.id());
                row.setComparisonJson(json.write(Map.of("before", work.source(), "after", candidate.id())));
                return candidates.updateById(row);
            });
            guard.requireOpen();
            var before = critic.inspectCandidate(project, req.shotId(), source, previous, next, req.faultCode(),
                    req.timecodeStartMs(), req.timecodeEndMs(), work.row().getRegionJson(), actor);
            guard.requireOpen();
            var after = critic.inspectCandidate(project, req.shotId(), output, previous, next, req.faultCode(),
                    req.timecodeStartMs(), req.timecodeEndMs(), work.row().getRegionJson(), actor);
            boolean matched = true;
            if ("SUBTITLE_TYPO".equals(req.faultCode())) {
                var verdict = ocr.getObject().verifyBurned(output, (req.timecodeStartMs() + req.timecodeEndMs()) / 2,
                        req.region(), work.locked());
                matched = verdict == SubtitleOcrVerifier.Verdict.PASS
                        && after.signalMetrics().get("ocrConfidence") instanceof Number confidence
                        && confidence.doubleValue() >= 0.98 && confidence.doubleValue() <= 1
                        && work.locked().equals(after.signalMetrics().get("ocr"));
            }
            return new Review(candidate.id(), before, after, matched);
        } finally {
            files.forEach(media::deleteQuietly);
        }
    }

    private SelfHealCandidate finish(Work work, Request req, Review review, CanvasActor actor,
                                     RenderAuthorization.Permit permit) {
        long project = work.row().getProjectId();
        charges.requireRepairBudget(project, req.shotId());
        var run = epochs.lock(project, req.runId(), req.runEpoch());
        lockEpisode(work.row().getEpisodeId());
        var row = candidates.selectById(work.row().getId());
        if (!"REVIEWING".equals(row.getStatus())) {
            return row;
        }
        epochs.requireOpen(run);
        var sequence = ownership.findShotsByEpisode(project, row.getEpisodeId());
        var after = review.after();
        var metrics = after.signalMetrics();
        boolean real = "REMOTE_VISION".equals(after.providerMode()) && List.of().equals(metrics.get("missing"))
                && "REMOTE_VISION".equals(review.before().providerMode())
                && List.of().equals(review.before().signalMetrics().get("missing"))
                && "FAIL".equals(review.before().signalMetrics().get("originalCheck"))
                && review.ocrPassed();
        row.setMediaId(review.candidate());
        row.setEvidenceGrade(real ? "REAL_VLM_AUDIO" : "HEURISTIC_DEGRADED");
        row.setComparisonJson(json.write(Map.of("before", work.source(), "after", review.candidate(),
                "beforeScore", review.before().overallScore(), "afterScore", after.overallScore(),
                "checks", metrics, "ocrMatched", review.ocrPassed(),
                "beforeChecks", review.before().signalMetrics())));
        if (circuit(row, sequence)) {
            return escalate(row, "COMMON_CAUSE", actor);
        }
        boolean previous = work.window().getFirst().getId() != req.shotId();
        boolean next = work.window().getLast().getId() != req.shotId();
        if (previous && !"PASS".equals(metrics.get("previous")) || next && !"PASS".equals(metrics.get("next"))) {
            return escalate(row, "NEIGHBOR_REGRESSION", actor);
        }
        boolean passed = real && "PASS".equals(metrics.get("originalCheck")) && after.overallScore() >= 80
                && after.violatedDimensions().isEmpty() && after.defectFrames().isEmpty();
        if (!passed) {
            if (row.getAttempt() >= MAX_ATTEMPTS || !real || after.overallScore() < review.before().overallScore() + 5) {
                return escalate(row, row.getAttempt() >= MAX_ATTEMPTS ? "LIMIT_REACHED" : "NO_IMPROVEMENT", actor);
            }
            row.setStatus("RETRY_ALLOWED");
            candidates.updateById(row);
            return row;
        }
        gateway.lockContent(project, req.shotId());
        var current = window(ownership.findShotsByEpisode(project, row.getEpisodeId()), req.shotId());
        for (long id : current.stream().map(StoryboardItem::getId).sorted().toList()) {
            governance.lockShotForUpdate(project, id);
        }
        var strata = new TreeMap<String, String>();
        if (metrics.get("strata") instanceof Map<?, ?> values) {
            values.forEach((key, value) -> strata.put(key.toString(), value.toString()));
        }
        // MySQL JSON 会调整空白和对象键顺序，按结构比较依赖，数组顺序仍须一致。
        var recorded = json.read(row.getDependenciesJson(), JsonNode.class);
        if (!recorded.equals(json.read(dependencies(project, current), JsonNode.class))
                || !routing.permitsLocalRepair(project, req.shotId(), req.modelTiers())
                || !calibration.qualified(strata, project)
                || !work.locked().isEmpty() && !work.locked().equals(lockedLine(project, row.getEpisodeId(), req.shotId()))) {
            return escalate(row, "HUMAN_REVIEW", actor);
        }
        if (permit == null) {
            requireLease(project, req.shotId());
        } else {
            if (snapshots.exists(Wrappers.<DeliverySnapshot>lambdaQuery().eq(DeliverySnapshot::getProjectId, project)
                    .eq(DeliverySnapshot::getEpisodeId, row.getEpisodeId()).in(DeliverySnapshot::getStatus, "FROZEN", "DELIVERED"))) {
                throw ApprovalDependencyDigestService.stale();
            }
            var principal = principals.require(project, true);
            SupervisionApproval.requireManager(principals.canForceRelease(project, principal));
            authorization.confirm(project, TargetKinds.SHOT, req.shotId(), principal, permit);
        }
        governance.requireWritable(project, TargetKinds.SHOT, req.shotId(), true, true, null,
                permit != null && permit.humanAction());
        int promoted = resources.update(null, Wrappers.<MediaResourceEntity>lambdaUpdate()
                .eq(MediaResourceEntity::getProjectId, project).eq(MediaResourceEntity::getId, review.candidate())
                .eq(MediaResourceEntity::getPurpose, ArtifactPurpose.SELF_HEAL_CANDIDATE.name())
                .eq(MediaResourceEntity::getState, "READY")
                .set(MediaResourceEntity::getPurpose, ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT.name()));
        if (promoted != 1) {
            throw ApprovalDependencyDigestService.stale();
        }
        String ref = MediaReference.of(review.candidate());
        gateway.revise(project, req.shotId(), req.expectedVersion(), Map.of("generated_video_url", ref,
                "video_url", ref, "video_review_status", "PENDING"), actor.userId());
        row.setStatus("PROMOTED");
        candidates.updateById(row);
        return row;
    }

    private SelfHealCandidate escalate(SelfHealCandidate row, String reason, CanvasActor actor) {
        row.setStatus(reason);
        var request = new DecisionInboxService.SubmitDecisionRequest("EXCEPTION_ESCALATION", "REWORK_LIMIT",
                "镜头修复待裁决", reason + " " + row.getFaultCode(), TargetKinds.SHOT, row.getShotId(), List.of(),
                Map.of("candidateId", row.getId(), "faultCode", row.getFaultCode(),
                        "evidenceGrade", row.getEvidenceGrade(), "beforeAfterComparison", json.read(row.getComparisonJson(), Map.class)),
                "SYSTEM", null, false);
        row.setDecisionId(decisions.submit(row.getProjectId(), request, actor.userId()).id());
        candidates.updateById(row);
        return row;
    }
}

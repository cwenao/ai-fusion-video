package com.stonewu.fusion.service.supervision;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.supervision.director.RepresentativeTrial;
import com.stonewu.fusion.entity.supervision.phase2a.VlmCriticReportEntity;
import com.stonewu.fusion.mapper.supervision.phase2a.VlmCriticReportMapper;
import com.stonewu.fusion.mapper.supervision.director.RepresentativeTrialMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.kernel.RunEpochService;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bOwnershipValidator;
import com.stonewu.fusion.service.supervision.phase2b.VariantTournamentService;
import com.stonewu.fusion.service.supervision.phase2b.VariantTournamentService.SubmitCandidateRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;

@Service
@RequiredArgsConstructor
public class RepresentativeTrialService {
    private final RepresentativeTrialMapper trials;
    private final VlmCriticReportMapper reports;
    private final VariantTournamentService tournaments;
    private final DecisionInboxService decisions;
    private final ReshootPlanService plans;
    private final Phase2aManagedMediaHelper media;
    private final Phase2bOwnershipValidator ownership;
    private final ApprovalDependencyDigestService evidence;
    private final CritiqueRulePromotionService rules;
    private final ChargeLedgerService ledger;
    private final RunEpochService epochs;
    private final DispatchGuard guard;
    private final ArtifactProvenance provenance;
    private final CanvasJson json;
    private final PlatformTransactionManager transactions;
    private final Semaphore slots = new Semaphore(4, true);

    // 仅接受服务端预置变体，客户端不能传入滤镜、文件路径或计价。
    public enum Variant {
        WARM("暖调", "colorbalance=rs=0.10:bs=-0.08", null),
        COOL("冷调", "colorbalance=rs=-0.08:bs=0.10", null),
        LOW("低声线", "null", "aresample=48000,asetrate=43200,aresample=48000,atempo=1.111111"),
        HIGH("高声线", "null", "aresample=48000,asetrate=52800,aresample=48000,atempo=0.909091");

        final String title;
        final String video;
        final String audio;

        Variant(String title, String video, String audio) {
            this.title = title;
            this.video = video;
            this.audio = audio;
        }
    }

    public enum Mode {
        LOCAL_PREVIEW, REAL_TRIAL
    }

    public record Sample(String videoUrl, String audioUrl) {
    }

    public record Request(String requestId, ReshootPlanService.Source source, long representativeShotId,
                          Integer targetVersion, String dependencyDigest, List<Variant> variants,
                          Mode trialMode, List<Sample> samples) {
        public Request {
            if (trialMode == null) {
                trialMode = Mode.LOCAL_PREVIEW;
            }
        }

        public Request(String requestId, ReshootPlanService.Source source, long representativeShotId,
                       Integer targetVersion, String dependencyDigest, List<Variant> variants) {
            this(requestId, source, representativeShotId, targetVersion, dependencyDigest, variants, Mode.LOCAL_PREVIEW, null);
        }
    }

    public record Candidate(Long candidateId, String branchLabel, String videoUrl, String audioUrl,
                            long durationMs, int actualUnits, int quoteUpperBound, String model, String dialect,
                            String evidenceGrade, int width, int height, boolean hasAudio, String promptDiff,
                            BigDecimal qualityScore, Integer characterConsistencyScore, Integer motionAnatomyScore) {
    }

    public record Comparison(Long sessionId, Long decisionId, Long representativeShotId, int targetVersion,
                             String dependencyDigest, String scopeDigest, String status, Long winnerCandidateId,
                             List<Candidate> candidates, String trialMode) {
    }

    public Comparison compare(long project, long session) {
        var snapshot = new TransactionTemplate(transactions);
        snapshot.setReadOnly(true);
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        return snapshot.execute(status -> readComparison(project, session));
    }

    private Comparison readComparison(long project, long session) {
        var trial = trials.selectOne(Wrappers.<RepresentativeTrial>lambdaQuery()
                .eq(RepresentativeTrial::getProjectId, project).eq(RepresentativeTrial::getSessionId, session));
        if (trial == null) {
            throw SupervisionException.notFound("试制记录不存在");
        }
        if ("RENDERING".equals(trial.getStatus()) || "FAILED".equals(trial.getStatus())) {
            return new Comparison(session, null, trial.getShotId(), trial.getTargetVersion(),
                    trial.getDependencyDigest(), trial.getScopeDigest(), trial.getStatus(), null, List.of(), trial.getTrialMode());
        }
        var view = tournaments.getSession(project, session);
        var candidates = view.candidates().stream().map(row -> {
            var data = json.object(row.params());
            // 同一镜头可能有多版候选。只展示该候选媒体的最新报告，不把原片评分挪给变体。
            var report = reports.selectOne(Wrappers.<VlmCriticReportEntity>lambdaQuery()
                    .eq(VlmCriticReportEntity::getProjectId, project)
                    .eq(VlmCriticReportEntity::getTargetKind, TargetKinds.SHOT)
                    .eq(VlmCriticReportEntity::getTargetId, trial.getShotId())
                    .eq(VlmCriticReportEntity::getMediaResourceId, row.mediaResourceId())
                    .orderByDesc(VlmCriticReportEntity::getId).last("LIMIT 1"));
            return new Candidate(row.id(), row.branchLabel(), row.mediaUrl(), data.path("audioUrl").textValue(),
                    data.path("durationMs").asLong(), row.computeUnitsCost(), data.path("quoteUpperBound").asInt(),
                    data.path("model").asText(), trial.getTrialMode(), report == null ? "LOCAL_PROBE" : report.getEvidenceGrade(),
                    data.path("width").asInt(), data.path("height").asInt(),
                    data.path("hasAudio").asBoolean(), row.promptText(),
                    report == null ? row.qualityScore() : score(report),
                    report == null ? null : report.getCharacterConsistencyScore(),
                    report == null ? null : report.getMotionAnatomyScore());
        }).toList();
        return new Comparison(trial.getSessionId(), trial.getDecisionId(), trial.getShotId(), trial.getTargetVersion(),
                trial.getDependencyDigest(), trial.getScopeDigest(), trial.getStatus(), view.winnerCandidateId(), candidates, trial.getTrialMode());
    }

    private BigDecimal score(VlmCriticReportEntity report) {
        return report.getOverallScore() == null ? null : BigDecimal.valueOf(report.getOverallScore());
    }

    private TransactionTemplate tx() {
        var tx = new TransactionTemplate(transactions);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return tx;
    }

    private RepresentativeTrial existing(long project, String requestId) {
        return trials.selectOne(Wrappers.<RepresentativeTrial>lambdaQuery()
                .eq(RepresentativeTrial::getProjectId, project).eq(RepresentativeTrial::getRequestId, requestId));
    }

    public Comparison create(long project, Request input, CanvasActor actor) {
        MediaIoBoundary.requireOutsideTransaction();
        var variants = input.variants() == null ? List.of(Variant.WARM, Variant.COOL) : input.variants();
        if (input.source() == null || input.requestId() == null || !input.requestId().matches("[a-zA-Z0-9_.:-]{1,96}")
                || variants.size() < 2 || variants.size() > 4 || variants.stream().anyMatch(Objects::isNull)
                || variants.stream().distinct().count() != variants.size()) {
            throw SupervisionException.invalid("请填写请求编号，并选择 2 至 4 种不同的代表镜方案");
        }
        boolean real = input.trialMode() == Mode.REAL_TRIAL;
        if (real && (input.variants() != null || input.samples() == null || input.samples().size() < 2
                || input.samples().size() > 4 || input.samples().stream().anyMatch(Objects::isNull))
                || !real && input.samples() != null) {
            throw SupervisionException.invalid("真实小样需选择 2 至 4 组不同的视频和独立音轨");
        }
        var hash = json.hash(List.of(actor.userId(), input));
        var existing = existing(project, input.requestId());
        if (existing != null) {
            if (!hash.equals(existing.getRequestDigest())) {
                throw SupervisionException.requestConflict(input.requestId(), "TRIAL");
            }
            return compare(project, existing.getSessionId());
        }
        guard.requireOpen();
        var impact = plans.preview(project, input.source());
        long id = input.representativeShotId();
        if (impact.affectedShots().stream().noneMatch(s -> s.shotId() == id) || !evidence.hasVerifiedSources(project, id)) {
            throw SupervisionException.invalid("请选择影响范围内有可用片源的镜头");
        }
        var shot = ownership.findOwnedShot(project, id);
        evidence.target(project, TargetKinds.SHOT, id).require(input.targetVersion(), input.dependencyDigest());
        RepresentativeTrial trial;
        try {
            trial = register(project, input, actor, real ? input.samples().size() : variants.size(), id, hash, impact);
        } catch (DuplicateKeyException duplicate) {
            var raced = existing(project, input.requestId());
            if (raced == null || !hash.equals(raced.getRequestDigest())) {
                throw SupervisionException.requestConflict(input.requestId(), "TRIAL");
            }
            return compare(project, raced.getSessionId());
        }
        Path source = null;
        try {
            if (real) {
                importSamples(trial, input.samples(), actor);
            } else {
                source = media.copyManagedMediaToTemp(project, Phase2aManagedMediaHelper.shotVideoReference(shot),
                        actor, "trial-source-", ".mp4");
                var probe = media.probeFile(source);
                if (!probe.hasVideo() || probe.durationSec() <= 0 || probe.durationSec() > 90
                        || !probe.hasAudio() && variants.stream().anyMatch(v -> v.audio != null)) {
                    throw SupervisionException.invalid("请选择 90 秒以内的视频，声线试制还需要音轨");
                }
                var path = source;
                var constraints = rules.instructions(project, id);
                try (var pool = Executors.newFixedThreadPool(variants.size())) {
                    var tasks = new ArrayList<CompletableFuture<Void>>();
                    for (int i = 0; i < variants.size(); i++) {
                        int index = i;
                        tasks.add(CompletableFuture.runAsync(() -> render(trial, path, actor,
                                variants.get(index), index, constraints), pool));
                    }
                    awaitRenders(tasks);
                }
            }
            EpochTransaction.commit(tx(), () -> {
                ledger.lockDispatch();
                epochs.requireOpen(epochs.lock(project, trial.getRunId(), trial.getRunEpoch()));
                evidence.target(project, TargetKinds.SHOT, id).require(input.targetVersion(), input.dependencyDigest());
                tournaments.finishTrial(project, trial.getSessionId(), true);
                trial.setDecisionId(decisions.requestSelection(project, tournaments.getSession(project,
                        trial.getSessionId()), actor.userId()));
                trial.setStatus("READY");
                trials.updateById(trial);
                return null;
            });
        } catch (IOException | RuntimeException failure) {
            Throwable cause = failure instanceof CompletionException ? failure.getCause() : failure;
            if (cause instanceof RunEpochService.Held held) {
                throw held;
            }
            tx().executeWithoutResult(status -> {
                ledger.lockDispatch();
                tournaments.finishTrial(project, trial.getSessionId(), false);
                trial.setStatus("FAILED");
                trial.setDecisionId(null);
                trials.updateById(trial);
            });
            if (cause instanceof SupervisionException error) {
                throw error;
            }
            throw new SupervisionException(409, "TRIAL_FAILED", "代表镜试制失败，请检查片源后重试", Map.of());
        } finally {
            media.deleteQuietly(source);
        }
        return compare(project, trial.getSessionId());
    }

    private void awaitRenders(List<CompletableFuture<Void>> tasks) {
        try {
            CompletableFuture.allOf(tasks.toArray(CompletableFuture[]::new)).join();
        } catch (CompletionException failure) {
            // 首个提交停机的分支会切换代次。其余分支随后可能因代次过期退出，
            // allOf 报告的异常取决于列表次序，必须优先向调用方返回已提交的停机。
            for (var task : tasks) {
                if (task.isCompletedExceptionally() && task.exceptionNow() instanceof RunEpochService.Held held) {
                    throw held;
                }
            }
            throw failure;
        }
    }

    private RepresentativeTrial register(long project, Request input, CanvasActor actor, int count,
                                         long id, String hash, ReshootPlanService.Impact impact) {
        return EpochTransaction.commit(tx(), () -> {
            ledger.lockDispatch();
            epochs.requireOpen(epochs.lock(project, input.source().runId(), input.source().runEpoch()));
            var row = new RepresentativeTrial();
            row.setProjectId(project);
            row.setSessionId(tournaments.createTrial(project, id, count, actor.userId()).id());
            row.setShotId(id);
            row.setRunId(input.source().runId());
            row.setRunEpoch(input.source().runEpoch());
            row.setSourceKind(input.source().sourceKind());
            row.setSourceId(input.source().sourceId());
            row.setScopeDigest(impact.scopeDigest());
            row.setTargetVersion(input.targetVersion());
            row.setDependencyDigest(input.dependencyDigest());
            row.setRequestId(input.requestId());
            row.setRequestDigest(hash);
            row.setTrialMode(input.trialMode().name());
            row.setStatus("RENDERING");
            row.setCreatedAt(LocalDateTime.now());
            trials.insert(row);
            return row;
        });
    }

    private void render(RepresentativeTrial trial, Path source, CanvasActor actor, Variant variant,
                        int branch, List<String> constraints) {
        slots.acquireUninterruptibly();
        long project = trial.getProjectId();
        Path output = null;
        Path sound = null;
        try {
            guard.requireOpen();
            output = Files.createTempFile("trial-", ".mp4");
            var args = new ArrayList<>(List.of("-i", source.toString(), "-vf", variant.video, "-c:v", "libx264",
                    "-threads", "2", "-pix_fmt", "yuv420p", "-c:a", "aac"));
            if (variant.audio != null) {
                args.addAll(List.of("-af", variant.audio));
            }
            args.add(output.toString());
            media.runFfmpeg(args, 90);
            var result = media.probeFile(output);
            if (!result.hasVideo() || result.durationSec() <= 0) {
                throw SupervisionException.invalid("候选视频无法播放");
            }
            var video = media.ingestGuide(project, output, "trial.mp4", "video/mp4", "trial", actor,
                    ArtifactPurpose.PRE_PRODUCTION_GUIDE, MediaKind.VIDEO);
            var metrics = new LinkedHashMap<String, Object>();
            if (result.hasAudio()) {
                sound = Files.createTempFile("trial-", ".m4a");
                media.runFfmpeg(List.of("-i", output.toString(), "-vn", "-c:a", "copy", sound.toString()), 30);
                var audio = media.ingestGuide(project, sound, "trial.m4a", "audio/mp4", "trial-audio", actor,
                        ArtifactPurpose.PRE_PRODUCTION_GUIDE, MediaKind.AUDIO);
                metrics.put("audioUrl", "/api/media-content/" + audio.id());
            }
            metrics.put("durationMs", Math.round(result.durationSec() * 1000));
            metrics.put("width", result.width());
            metrics.put("height", result.height());
            metrics.put("hasAudio", result.hasAudio());
            metrics.put("quoteUpperBound", 0);
            metrics.put("model", "FFmpeg");
            submit(trial, actor, new SubmitCandidateRequest(String.valueOf((char) ('A' + branch)), List.of(variant.name()),
                    null, null, Map.of(), variant.title + " " + String.join(" ", constraints), null, metrics,
                    video.id(), "/api/media-content/" + video.id(), 0, null));
        } catch (IOException failure) {
            throw new CompletionException(failure);
        } finally {
            slots.release();
            media.deleteQuietly(output);
            media.deleteQuietly(sound);
        }
    }

    private void submit(RepresentativeTrial trial, CanvasActor actor, SubmitCandidateRequest request) {
        EpochTransaction.commit(tx(), () -> {
            ledger.lockDispatch();
            epochs.requireOpen(epochs.lock(trial.getProjectId(), trial.getRunId(), trial.getRunEpoch()));
            return tournaments.submitTrial(trial.getProjectId(), trial.getSessionId(), request, actor.userId());
        });
    }

    private void importSamples(RepresentativeTrial trial, List<Sample> samples, CanvasActor actor) throws IOException {
        long project = trial.getProjectId();
        var seen = new HashSet<String>();
        for (var sample : samples) {
            var video = media.normalizeAndVerifyProjectMedia(project, sample.videoUrl());
            var audio = media.normalizeAndVerifyProjectMedia(project, sample.audioUrl());
            provenance.requireFinal(video);
            provenance.requireFinal(audio);
            if (!seen.add(video) || video.equals(audio)) {
                throw SupervisionException.invalid("请选择不同的视频和独立音轨");
            }
            Path picture = null;
            Path sound = null;
            try {
                picture = media.copyManagedMediaToTemp(project, video, actor, "sample-", ".mp4");
                sound = media.copyManagedMediaToTemp(project, audio, actor, "sound-", ".m4a");
                var probe = media.probeFile(picture);
                var track = media.probeFile(sound);
                if (!probe.hasVideo() || !track.hasAudio() || track.hasVideo() || probe.durationSec() <= 0
                        || probe.durationSec() > 90 || Math.abs(probe.durationSec() - track.durationSec()) > 0.25) {
                    throw SupervisionException.invalid("请核对小样视频和独立音轨的格式与时长");
                }
                Map<String, Object> metrics = Map.of("durationMs", Math.round(probe.durationSec() * 1000),
                        "audioUrl", "/api/media-content/" + audio, "width", probe.width(), "height", probe.height(),
                        "hasAudio", true, "quoteUpperBound", 0, "model", "已生成素材");
                submit(trial, actor, new SubmitCandidateRequest(String.valueOf((char) ('A' + seen.size() - 1)),
                        List.of("REAL_TRIAL"), null, null, Map.of(), "复用已有成片", null, metrics, video,
                        "/api/media-content/" + video, 0, null));
            } finally {
                media.deleteQuietly(picture);
                media.deleteQuietly(sound);
            }
        }
    }
}

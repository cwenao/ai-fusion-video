package com.stonewu.fusion.service.supervision.phase4a;

import com.stonewu.fusion.entity.supervision.phase2a.TimelineRenderJobEntity;
import com.stonewu.fusion.mapper.supervision.phase2a.TimelineRenderJobMapper;
import com.stonewu.fusion.service.supervision.LocalRenderJobs;
import com.stonewu.fusion.service.supervision.RenderAuthorization;
import com.stonewu.fusion.service.supervision.HealthReviewBoundary;
import com.stonewu.fusion.service.supervision.ComplianceLexicon;
import com.stonewu.fusion.service.supervision.RecheckEvidence;
import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.supervision.ArtifactPurpose;
import com.stonewu.fusion.service.supervision.ApprovalDependencyDigestService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.phase3a.PerformanceDialogueTrackEntity;
import com.stonewu.fusion.entity.supervision.phase4a.SceneAcousticRigEntity;
import com.stonewu.fusion.entity.supervision.phase4a.TableReadSessionEntity;
import com.stonewu.fusion.entity.supervision.phase4a.VocalActingScoreEntity;
import com.stonewu.fusion.mapper.supervision.phase4a.SceneAcousticRigMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.TableReadSessionMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.VocalActingScoreMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
import com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService;
import lombok.extern.slf4j.Slf4j;
import com.stonewu.fusion.service.supervision.TargetGovernanceService.TargetKey;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * 能力 3：可执行对白表演谱（Vocal Acting Score）、情绪抢白接力与声学空间一致性引擎。
 */
@Slf4j
@Service
public class VocalProsodyAndAcousticService {
    @Autowired
    private ComplianceLexicon lexicon;

    @Autowired
    private HealthReviewBoundary health;

    @Autowired
    private RecheckEvidence history;

    @Autowired
    private ApprovalDependencyDigestService dependencies;

    @Autowired
    private LocalRenderJobs renders;

    @Autowired
    private RenderAuthorization authorization;

    @Autowired
    private TimelineRenderJobMapper jobs;

    private static final Set<String> VALID_NON_VERBAL = Set.of(
            "NONE", "COLD_LAUGH", "GASP", "HIT_GRUNT", "SIGH");
    private static final Set<String> VALID_TURN_MODES = Set.of(
            "SEQUENTIAL", "OVERLAP_INTERRUPT", "TENSION_SILENCE");
    private static final Set<String> VALID_SPACE_PRESETS = Set.of(
            "DRY_STUDIO", "SMALL_ROOM", "GRAND_HALL", "CAVE_ECHO",
            "INNER_OS_ETHEREAL", "TELEPATHY_BANDPASS", "OUTDOOR_OPEN");
    private static final Set<String> HIGH_AROUSAL_EMOTIONS = Set.of(
            "RAGE", "SHOUT", "FURY", "CLIMAX", "PANIC", "ECSTATIC", "ANGRY", "SCREAM", "ROAR");
    private static final Set<String> LOW_AROUSAL_EMOTIONS = Set.of(
            "WHISPER", "SORROW", "CALM", "DEADPAN", "MURMUR", "TIRED", "SERENE");

    private static final TypeReference<List<Integer>> INT_LIST = new TypeReference<>() {
    };
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };

    private final VocalActingScoreMapper scoreMapper;
    private final SceneAcousticRigMapper acousticMapper;
    private final TableReadSessionMapper sessionMapper;
    private final ReactiveEventOutboxService eventOutboxService;
    private final Phase4aOwnershipHelper ownership;
    private final Phase2aManagedMediaHelper mediaHelper;
    private final Phase4aMediaCompositorHelper compositor;
    private final PlatformTransactionManager transactionManager;
    private final CanvasJson json;

    @Autowired
    public VocalProsodyAndAcousticService(
            VocalActingScoreMapper scoreMapper,
            SceneAcousticRigMapper acousticMapper,
            TableReadSessionMapper sessionMapper,
            ObjectProvider<ReactiveEventOutboxService> eventOutboxServiceProvider,
            Phase4aOwnershipHelper ownership,
            Phase2aManagedMediaHelper mediaHelper,
            Phase4aMediaCompositorHelper compositor,
            PlatformTransactionManager transactionManager,
            CanvasJson json) {
        this.scoreMapper = scoreMapper;
        this.acousticMapper = acousticMapper;
        this.sessionMapper = sessionMapper;
        this.eventOutboxService = eventOutboxServiceProvider == null
                ? null : eventOutboxServiceProvider.getIfAvailable();
        this.ownership = ownership;
        this.mediaHelper = mediaHelper;
        this.compositor = compositor;
        this.transactionManager = transactionManager;
        this.json = json;
    }

    public VocalProsodyAndAcousticService(
            VocalActingScoreMapper scoreMapper,
            SceneAcousticRigMapper acousticMapper,
            TableReadSessionMapper sessionMapper,
            Phase4aOwnershipHelper ownership,
            Phase2aManagedMediaHelper mediaHelper,
            Phase4aMediaCompositorHelper compositor,
            PlatformTransactionManager transactionManager,
            CanvasJson json) {
        this.scoreMapper = scoreMapper;
        this.acousticMapper = acousticMapper;
        this.sessionMapper = sessionMapper;
        this.eventOutboxService = null;
        this.ownership = ownership;
        this.mediaHelper = mediaHelper;
        this.compositor = compositor;
        this.transactionManager = transactionManager;
        this.json = json;
    }

    public record VocalActingScoreUpsertRequest(
            Long episodeId,
            Long shotId,
            Integer lineIndex,
            Long speakerCharacterId,
            String dialogueText,
            String emotionTag,
            Double arousalLevel,
            Double paceMultiplier,
            List<Integer> beatPausesMs,
            List<String> emphasisTokens,
            String nonVerbalCue,
            String turnTakingMode,
            Integer transitionOffsetMs,
            String sourceAudioMediaId,
            String holderId,
            String overrideToken) {
    }

    public record VocalActingScoreView(
            String evidenceGrade,
            String missingMandatoryChecksJson,
            Long id,
            Long projectId,
            Long episodeId,
            Long shotId,
            int lineIndex,
            Long speakerCharacterId,
            String dialogueText,
            String emotionTag,
            double arousalLevel,
            double paceMultiplier,
            List<Integer> beatPausesMs,
            List<String> emphasisTokens,
            String nonVerbalCue,
            String turnTakingMode,
            int transitionOffsetMs,
            String sourceAudioMediaId,
            String processedAudioMediaId,
            Double measuredRmsDb,
            Double measuredDynamicRangeDb,
            boolean prosodyGatePassed,
            String mismatchDiagnosis,
            LocalDateTime updatedAt) {
    }

    public record SceneAcousticRigUpsertRequest(
            Long sceneId,
            String spacePreset,
            Double reverbWetRatio,
            Integer highpassHz,
            Integer lowpassHz,
            Double distanceAttenuationDb,
            String holderId,
            String overrideToken) {
    }

    public record SceneAcousticRigView(
            Long id,
            Long projectId,
            Long sceneId,
            String spacePreset,
            double reverbWetRatio,
            int highpassHz,
            int lowpassHz,
            double distanceAttenuationDb,
            LocalDateTime updatedAt) {
    }

    public record ProsodyGateRequest(
            Long episodeId,
            Long shotId,
            Integer lineIndex) {
    }

    public record ProsodyGateLineResult(
            Long scoreId,
            Long shotId,
            int lineIndex,
            String emotionTag,
            double arousalLevel,
            Double measuredRmsDb,
            Double measuredDynamicRangeDb,
            Double silenceRatio,
            boolean passed,
            String diagnosis) {
    }

    public record ProsodyGateReport(
            String evidenceGrade, List<String> missingMandatoryChecks,
            Long projectId,
            Long episodeId,
            int checkedCount,
            int mismatchCount,
            boolean gatePassed,
            List<ProsodyGateLineResult> lines) {
    }

    public record TableReadRenderRequest(
            Long episodeId,
            Boolean includePreviewVideo,
            Integer width,
            Integer height,
            String holderId,
            String overrideToken) {
    }

    public record TableReadActionRequest(
            Long episodeId,
            String action,
            String note,
            String holderId,
            String overrideToken) {
    }

    public record TableReadSessionView(
            Long id,
            Long projectId,
            Long episodeId,
            String renderedAudioMediaId,
            String renderedVideoMediaId,
            int totalDurationMs,
            int lineCount,
            int overlapInterruptCount,
            int emotionMismatchCount,
            boolean gatePassed,
            boolean humanApproved,
            Long approvedBy,
            String approvedNote,
            LocalDateTime approvedAt,
            LocalDateTime updatedAt, Integer targetVersion, String dependencyDigest) {
    }

    public List<VocalActingScoreView> listVocalScores(Long projectId, Long episodeId, Long shotId) {
        ownership.requireProjectId(projectId);
        if (episodeId != null) {
            ownership.requireOwnedEpisodeAndResolveTargetKind(projectId, episodeId);
        }
        if (shotId != null) {
            ownership.requireOwnedShot(projectId, shotId);
        }
        var query = Wrappers.<VocalActingScoreEntity>lambdaQuery()
                .eq(VocalActingScoreEntity::getProjectId, projectId);
        if (episodeId != null) {
            query.eq(VocalActingScoreEntity::getEpisodeId, episodeId);
        }
        if (shotId != null) {
            query.eq(VocalActingScoreEntity::getShotId, shotId);
        }
        query.orderByAsc(VocalActingScoreEntity::getShotId).orderByAsc(VocalActingScoreEntity::getLineIndex);
        return scoreMapper.selectList(query).stream().map(this::toScoreView).toList();
    }

    public VocalActingScoreView upsertVocalActingScore(Long projectId, VocalActingScoreUpsertRequest req,
                                                       Long actorId, boolean humanAction) {
        ownership.requireProjectId(projectId);
        if (req == null || req.episodeId() == null || req.shotId() == null) {
            throw SupervisionException.invalid("episodeId 与 shotId 不能为空");
        }
        String epKind = ownership.requireOwnedEpisodeAndResolveTargetKind(projectId, req.episodeId());
        StoryboardItem ownedShot = ownership.requireOwnedShot(projectId, req.shotId());
        if (ownedShot != null && ownedShot.getStoryboardEpisodeId() != null
                && !Objects.equals(ownedShot.getStoryboardEpisodeId(), req.episodeId())) {
            throw SupervisionException.invalid("shotId 不属于指定的 episodeId");
        }
        ownership.verifyOptionalAssetOwnership(projectId, req.speakerCharacterId(), "speakerCharacter");
        String srcAudioId = ownership.verifyOptionalManagedMedia(projectId, req.sourceAudioMediaId());

        if (!hasText(req.dialogueText()) || !hasText(req.emotionTag())) {
            throw SupervisionException.invalid("dialogueText 与 emotionTag 不能为空");
        }
        lexicon.require(projectId, "VOCAL_SCORE", "SHOT", req.shotId(), req.dialogueText());
        int lineIndex = req.lineIndex() == null ? 0 : req.lineIndex();
        if (lineIndex < 0 || lineIndex > 1000) {
            throw SupervisionException.invalid("lineIndex 必须在 [0, 1000] 范围内");
        }
        double arousal = boundedDouble(req.arousalLevel() == null ? 0.5 : req.arousalLevel(), 0.0, 1.0, "arousalLevel");
        double pace = boundedDouble(req.paceMultiplier() == null ? 1.0 : req.paceMultiplier(), 0.75, 1.35, "paceMultiplier");
        String nonVerbal = normalizeEnum(req.nonVerbalCue(), VALID_NON_VERBAL, "NONE", "nonVerbalCue");
        String turnMode = normalizeEnum(req.turnTakingMode(), VALID_TURN_MODES, "SEQUENTIAL", "turnTakingMode");
        int offsetMs = req.transitionOffsetMs() == null ? 0 : req.transitionOffsetMs();
        if (offsetMs < -3000 || offsetMs > 10000) {
            throw SupervisionException.invalid("transitionOffsetMs 必须在 [-3000, 10000] 范围内");
        }
        List<Integer> pauses = sanitizePauses(req.beatPausesMs());
        List<String> emph = req.emphasisTokens() == null ? List.of() : req.emphasisTokens().stream()
                .filter(this::hasText).map(String::trim).limit(30).toList();
        String emotion = req.emotionTag().trim().toUpperCase(Locale.ROOT);

        ownership.verifyControlledWriteAllowedWithoutConsume(
                projectId, TargetKinds.SHOT, req.shotId(), false, false,
                req.holderId(), req.overrideToken(), humanAction);
        ownership.verifyControlledWriteAllowedWithoutConsume(
                projectId, epKind, req.episodeId(), false, false,
                req.holderId(), req.overrideToken(), humanAction);

        String pausesJson = json.write(pauses);
        String trimmedDialogue = req.dialogueText().trim();
        return inTx(() -> {
            // 按规范 (targetKind ASC, targetId ASC) 顺序同时复核 SHOT 与 epKind 的治理/租约写保护
            var targets = List.of(new TargetKey(TargetKinds.SHOT, req.shotId()), new TargetKey(epKind, req.episodeId()));
            for (var key : targets.stream().sorted(TargetKey.ORDER).toList()) {
                ownership.requireControlledWriteAllowed(projectId, key.targetKind(), key.targetId(),
                        false, false, req.holderId(), req.overrideToken(), humanAction);
            }
            health.observe(projectId, "DIALOGUE", List.of(trimmedDialogue, emph));
            scoreMapper.insertIgnoreIfAbsent(projectId, req.episodeId(), req.shotId(), lineIndex, trimmedDialogue, emotion);
            VocalActingScoreEntity locked = scoreMapper.selectForUpdate(projectId, req.shotId(), lineIndex);
            if (locked == null) {
                throw SupervisionException.notFound("对白表演谱初始化失败");
            }
            Long previousEpisodeId = locked.getEpisodeId();
            boolean gateInvalidatingChange =
                    !Objects.equals(locked.getSpeakerCharacterId(), req.speakerCharacterId())
                            || !Objects.equals(locked.getDialogueText(), trimmedDialogue)
                            || !Objects.equals(locked.getEmotionTag(), emotion)
                            || locked.getArousalLevel() == null
                            || Math.abs(locked.getArousalLevel().doubleValue() - arousal) > 0.001
                            || locked.getPaceMultiplier() == null
                            || Math.abs(locked.getPaceMultiplier().doubleValue() - pace) > 0.001
                            || !Objects.equals(locked.getNonVerbalCue(), nonVerbal)
                            || !Objects.equals(locked.getBeatPausesJson(), pausesJson)
                            || !Objects.equals(locked.getTransitionOffsetMs(), offsetMs)
                            || (req.sourceAudioMediaId() != null && !Objects.equals(locked.getSourceAudioMediaId(), srcAudioId))
                            || !Objects.equals(locked.getTurnTakingMode(), turnMode)
                            || !Objects.equals(previousEpisodeId, req.episodeId());

            locked.setEpisodeId(req.episodeId());
            locked.setSpeakerCharacterId(req.speakerCharacterId());
            locked.setDialogueText(trimmedDialogue);
            locked.setEmotionTag(emotion);
            locked.setArousalLevel(dec(arousal, 3));
            locked.setPaceMultiplier(dec(pace, 3));
            locked.setBeatPausesJson(pausesJson);
            locked.setEmphasisTokensJson(json.write(emph));
            locked.setNonVerbalCue(nonVerbal);
            locked.setTurnTakingMode(turnMode);
            locked.setTransitionOffsetMs(offsetMs);
            if (req.sourceAudioMediaId() != null) {
                locked.setSourceAudioMediaId(srcAudioId);
            }
            if (gateInvalidatingChange) {
                var pending = new RecheckEvidence.Grade(List.of("VOCAL_DYNAMICS"), false);
                locked.setEvidenceGrade(pending.name());
                locked.setMissingMandatoryChecksJson(json.write(pending.missing()));
                locked.setProsodyGatePassed(0);
                locked.setProcessedAudioMediaId(null);
                locked.setMismatchDiagnosis(null);
                if (previousEpisodeId != null && !previousEpisodeId.equals(req.episodeId())) {
                    long firstEp = Math.min(previousEpisodeId, req.episodeId());
                    long secondEp = Math.max(previousEpisodeId, req.episodeId());
                    invalidateTableReadSession(projectId, firstEp);
                    invalidateTableReadSession(projectId, secondEp);
                } else {
                    invalidateTableReadSession(projectId, req.episodeId());
                }
            }
            locked.setUpdatedAt(LocalDateTime.now());
            scoreMapper.updateById(locked);
            if (gateInvalidatingChange) {
                // MyBatis-Plus 默认 FieldStrategy.NOT_NULL 会跳过 null 字段，显式 SQL SET NULL 清除旧音频与诊断
                scoreMapper.update(null, Wrappers.<VocalActingScoreEntity>lambdaUpdate()
                        .eq(VocalActingScoreEntity::getId, locked.getId())
                        .set(VocalActingScoreEntity::getProcessedAudioMediaId, null)
                        .set(VocalActingScoreEntity::getMismatchDiagnosis, null));
            }
            return toScoreView(locked);
        });
    }

    public List<SceneAcousticRigView> listSceneAcousticRigs(Long projectId, Long sceneId) {
        ownership.requireProjectId(projectId);
        if (sceneId != null) {
            ownership.requireOwnedSceneAndResolveTargetKind(projectId, sceneId);
        }
        var query = Wrappers.<SceneAcousticRigEntity>lambdaQuery()
                .eq(SceneAcousticRigEntity::getProjectId, projectId);
        if (sceneId != null) {
            query.eq(SceneAcousticRigEntity::getSceneId, sceneId);
        }
        query.orderByAsc(SceneAcousticRigEntity::getSceneId);
        return acousticMapper.selectList(query).stream().map(this::toAcousticView).toList();
    }

    public SceneAcousticRigView upsertSceneAcousticRig(Long projectId, SceneAcousticRigUpsertRequest req,
                                                       Long actorId, boolean humanAction) {
        ownership.requireProjectId(projectId);
        if (req == null || req.sceneId() == null || req.sceneId() <= 0) {
            throw SupervisionException.invalid("sceneId 必须为正整数");
        }
        String sceneKind = ownership.requireOwnedSceneAndResolveTargetKind(projectId, req.sceneId());
        String preset = normalizeEnum(req.spacePreset(), VALID_SPACE_PRESETS, "DRY_STUDIO", "spacePreset");
        double wet = boundedDouble(req.reverbWetRatio() == null ? defaultWetForPreset(preset) : req.reverbWetRatio(),
                0.0, 1.0, "reverbWetRatio");
        int hp = req.highpassHz() == null ? 80 : req.highpassHz();
        int lp = req.lowpassHz() == null ? 16000 : req.lowpassHz();
        if (hp < 20 || hp > 4000 || lp <= hp + 200 || lp > 20000) {
            throw SupervisionException.invalid("滤波频率须满足 20 <= highpassHz <= 4000 且 highpassHz + 200 < lowpassHz <= 20000");
        }
        double distDb = boundedDouble(req.distanceAttenuationDb() == null ? 0.0 : req.distanceAttenuationDb(),
                -30.0, 12.0, "distanceAttenuationDb");

        ownership.verifyControlledWriteAllowedWithoutConsume(
                projectId, sceneKind, req.sceneId(), false, false,
                req.holderId(), req.overrideToken(), humanAction);

        ensureAcousticRowExists(projectId, req.sceneId());
        return inTx(() -> {
            ownership.requireControlledWriteAllowed(
                    projectId, sceneKind, req.sceneId(), false, false,
                    req.holderId(), req.overrideToken(), humanAction);
            SceneAcousticRigEntity locked = acousticMapper.selectForUpdate(projectId, req.sceneId());
            if (locked == null) {
                throw SupervisionException.notFound("场次声学配置初始化失败");
            }
            boolean acousticChanged = !Objects.equals(locked.getSpacePreset(), preset)
                    || locked.getReverbWetRatio() == null
                    || Math.abs(locked.getReverbWetRatio().doubleValue() - wet) > 0.0005
                    || !Objects.equals(locked.getHighpassHz(), hp)
                    || !Objects.equals(locked.getLowpassHz(), lp)
                    || locked.getDistanceAttenuationDb() == null
                    || Math.abs(locked.getDistanceAttenuationDb().doubleValue() - distDb) > 0.005;
            locked.setSpacePreset(preset);
            locked.setReverbWetRatio(dec(wet, 3));
            locked.setHighpassHz(hp);
            locked.setLowpassHz(lp);
            locked.setDistanceAttenuationDb(dec(distDb, 2));
            locked.setUpdatedAt(LocalDateTime.now());
            acousticMapper.updateById(locked);
            if (acousticChanged) {
                invalidateAcousticDependents(projectId, req.sceneId());
            }
            return toAcousticView(locked);
        });
    }

    public ProsodyGateReport evaluateProsodyEmotionGate(Long projectId, ProsodyGateRequest req, CanvasActor actor) {
        MediaIoBoundary.requireOutsideTransaction();
        ownership.requireProjectId(projectId);
        if (req == null || (req.episodeId() == null && req.shotId() == null)) {
            throw SupervisionException.invalid("episodeId 或 shotId 至少须提供一个");
        }
        if (req.episodeId() != null) {
            ownership.requireOwnedEpisodeAndResolveTargetKind(projectId, req.episodeId());
        }
        if (req.shotId() != null) {
            ownership.requireOwnedShot(projectId, req.shotId());
        }

        var query = Wrappers.<VocalActingScoreEntity>lambdaQuery()
                .eq(VocalActingScoreEntity::getProjectId, projectId);
        if (req.episodeId() != null) {
            query.eq(VocalActingScoreEntity::getEpisodeId, req.episodeId());
        }
        if (req.shotId() != null) {
            query.eq(VocalActingScoreEntity::getShotId, req.shotId());
        }
        if (req.lineIndex() != null) {
            query.eq(VocalActingScoreEntity::getLineIndex, req.lineIndex());
        }
        query.orderByAsc(VocalActingScoreEntity::getShotId).orderByAsc(VocalActingScoreEntity::getLineIndex);
        List<VocalActingScoreEntity> scores = scoreMapper.selectList(query);
        if (scores.isEmpty()) {
            throw SupervisionException.notFound("未找到符合条件的对白表演谱");
        }

        List<ProsodyGateLineResult> results = new ArrayList<>();
        int mismatches = 0;
        for (VocalActingScoreEntity score : scores) {
            if (!hasText(score.getSourceAudioMediaId())) {
                mismatches++;
                results.add(new ProsodyGateLineResult(
                        score.getId(), score.getShotId(), score.getLineIndex(),
                        score.getEmotionTag(),
                        score.getArousalLevel() == null ? 0.5 : score.getArousalLevel().doubleValue(),
                        null, null, null, false,
                        "缺少 sourceAudioMediaId，无法进行真实声学能量校验"));
                continue;
            }
            Path audioFile = null;
            try {
                audioFile = mediaHelper.copyManagedMediaToTemp(
                        projectId, score.getSourceAudioMediaId(), actor, "afv-p4a-pg-", ".audio");
                Phase4aMediaCompositorHelper.VocalAudioMetrics metrics = compositor.analyzeVocalAudioMetrics(audioFile);
                double arousal = score.getArousalLevel() == null ? 0.5 : score.getArousalLevel().doubleValue();
                String diagnosis = diagnoseEmotionAlignment(score.getEmotionTag(), arousal, metrics);
                boolean passed = diagnosis == null;
                if (!passed) {
                    mismatches++;
                }
                results.add(new ProsodyGateLineResult(
                        score.getId(), score.getShotId(), score.getLineIndex(),
                        score.getEmotionTag(), arousal,
                        metrics.rmsDb(), metrics.dynamicRangeDb(), metrics.silenceRatio(),
                        passed, passed ? "情绪能量对齐通过" : diagnosis));
            } catch (IOException ex) {
                throw SupervisionException.invalid("对白音频解码失败: " + ex.getMessage());
            } finally {
                mediaHelper.deleteQuietly(audioFile);
            }
        }

        int finalMismatches = mismatches;
        Long episodeId = req.episodeId() != null ? req.episodeId() : scores.getFirst().getEpisodeId();
        inTx(() -> {
            for (ProsodyGateLineResult r : results) {
                VocalActingScoreEntity locked = scoreMapper.selectForUpdate(projectId, r.shotId(), r.lineIndex());
                if (locked != null) {
                    var original = scores.stream().filter(s -> s.getId().equals(locked.getId())).findFirst().orElseThrow();
                    if (!original.equals(locked)) {
                        throw SupervisionException.invalid("表演谱已变更，请重新核验");
                    }
                    locked.setMeasuredRmsDb(r.measuredRmsDb() == null ? null : dec(r.measuredRmsDb(), 2));
                    locked.setMeasuredDynamicRangeDb(r.measuredDynamicRangeDb() == null ? null : dec(r.measuredDynamicRangeDb(), 2));
                    var grade = new RecheckEvidence.Grade(r.measuredRmsDb() == null ? List.of("VOCAL_DYNAMICS")
                            : List.of(), true);
                    locked.setEvidenceGrade(grade.name());
                    locked.setMissingMandatoryChecksJson(json.write(grade.missing()));
                    history.append(projectId, "shot", r.shotId(), locked.getSourceAudioMediaId(), r.lineIndex(),
                            "VOCAL_DYNAMICS", "AUDIO", "L1_DETERMINISTIC", null, grade, r.passed(), r);
                    locked.setProsodyGatePassed(r.passed() ? 1 : 0);
                    locked.setMismatchDiagnosis(r.diagnosis());
                    locked.setUpdatedAt(LocalDateTime.now());
                    scoreMapper.updateById(locked);
                }
            }
            if (episodeId != null) {
                TableReadSessionEntity existing = sessionMapper.selectOne(
                        Wrappers.<TableReadSessionEntity>lambdaQuery()
                                .eq(TableReadSessionEntity::getProjectId, projectId)
                                .eq(TableReadSessionEntity::getEpisodeId, episodeId));
                if (existing != null) {
                    TableReadSessionEntity session = sessionMapper.selectForUpdate(projectId, episodeId);
                    if (session != null) {
                        session.setEmotionMismatchCount(finalMismatches);
                        if (finalMismatches > 0) {
                            session.setGatePassed(0);
                            session.setHumanApproved(0);
                        }
                        session.setUpdatedAt(LocalDateTime.now());
                        sessionMapper.updateById(session);
                    }
                }
            }
            return null;
        });

        var grade = new RecheckEvidence.Grade(results.stream().anyMatch(r -> r.measuredRmsDb() == null)
                ? List.of("VOCAL_DYNAMICS") : List.of(), true);
        return new ProsodyGateReport(grade.name(), grade.missing(), projectId, episodeId, results.size(), mismatches, mismatches == 0, results);
    }

    public LocalRenderJobs.Status renderTableRead(Long projectId, TableReadRenderRequest req,
                                                CanvasActor actor, boolean humanAction) {
        MediaIoBoundary.requireOutsideTransaction();
        ownership.requireProjectId(projectId);
        if (req == null || req.episodeId() == null || req.episodeId() <= 0) {
            throw SupervisionException.invalid("episodeId 必须为正整数");
        }
        String epKind = ownership.requireOwnedEpisodeAndResolveTargetKind(projectId, req.episodeId());
        ownership.verifyControlledWriteAllowedWithoutConsume(
                projectId, epKind, req.episodeId(), false, false,
                req.holderId(), req.overrideToken(), humanAction);

        int width = req.width() == null ? 640 : req.width();
        int height = req.height() == null ? 360 : req.height();
        if (width < 320 || width > 1920 || height < 180 || height > 1080) {
            throw SupervisionException.invalid("请使用 320–1920 像素宽、180–1080 像素高的预览尺寸");
        }
        var principal = renders.submittingPrincipal(projectId, actor);
        var job = inTx(() -> {
            var permit = authorization.prepare(projectId, epKind, req.episodeId(), principal,
                    req.holderId(), req.overrideToken(), humanAction);
            var lines = tableLines(projectId, req.episodeId());
            if (lines.stream().noneMatch(line -> hasText(line.getSourceAudioMediaId()))) {
                throw SupervisionException.invalid("请先为对白添加音频");
            }
            var digest = dependencies.audio(projectId, req.episodeId(), null, 0).dependencyDigest();
            var reading = new LocalRenderJobs.Reading(req.episodeId(), !Boolean.FALSE.equals(req.includePreviewVideo()),
                    width, height, digest);
            var input = new LocalRenderJobs.Input(actor, null, null, null, false, false, principal, permit, reading);
            String key = json.hash(input);
            var existing = jobs.selectOne(Wrappers.<TimelineRenderJobEntity>lambdaQuery()
                    .eq(TimelineRenderJobEntity::getProjectId, projectId)
                    .eq(TimelineRenderJobEntity::getRenderKind, "TABLE_READ")
                    .eq(TimelineRenderJobEntity::getRequestDigest, key));
            if (existing != null) {
                if (Set.of("QUEUED", "RUNNING").contains(existing.getStatus())) {
                    return existing;
                }
                if ("COMPLETED".equals(existing.getStatus())) {
                    var current = sessionMapper.selectForUpdate(projectId, req.episodeId());
                    if (current != null && existing.getOutputMediaId().equals(current.getRenderedAudioMediaId())) {
                        return existing;
                    }
                }
                // 已持有本集治理锁。保留历史结果，只在本次入队事务内让出唯一摘要。
                jobs.update(null, Wrappers.<TimelineRenderJobEntity>lambdaUpdate()
                        .eq(TimelineRenderJobEntity::getId, existing.getId())
                        .eq(TimelineRenderJobEntity::getRequestDigest, key)
                        .set(TimelineRenderJobEntity::getRequestDigest, null));
            }
            var created = TimelineRenderJobEntity.builder().projectId(projectId).renderKind("TABLE_READ")
                    .status("QUEUED").actorId(actor.userId()).requestJson(json.write(input)).requestDigest(key)
                    .clipCount(lines.size()).createTime(LocalDateTime.now()).build();
            jobs.insert(created);
            return created;
        });
        if ("QUEUED".equals(job.getStatus())) {
            renders.submit(projectId, "TABLE_READ", job.getId());
        }
        return new LocalRenderJobs.Status(job.getId(), "TABLE_READ", job.getStatus(), job.getOutputMediaId(),
                job.getErrorMessage(), null);
    }

    private List<VocalActingScoreEntity> tableLines(long projectId, long episode) {
        return scoreMapper.selectList(Wrappers.<VocalActingScoreEntity>lambdaQuery()
                .eq(VocalActingScoreEntity::getProjectId, projectId)
                .eq(VocalActingScoreEntity::getEpisodeId, episode)
                .orderByAsc(VocalActingScoreEntity::getShotId)
                .orderByAsc(VocalActingScoreEntity::getLineIndex));
    }

    public void runTableRead(LocalRenderJobs.Claim claim, LocalRenderJobs.Input input) {
        MediaIoBoundary.requireOutsideTransaction();
        long projectId = claim.project();
        var actor = input.actor();
        var reading = input.reading();
        var req = new TableReadRenderRequest(reading.episode(), reading.video(), reading.width(), reading.height(), null, null);
        String epKind = ownership.requireOwnedEpisodeAndResolveTargetKind(projectId, reading.episode());
        dependencies.audio(projectId, reading.episode(), null, 0).require(0, reading.digest());
        var scores = tableLines(projectId, reading.episode());
        // 建立镜头顺序映射（按分镜场次与 sortOrder）
        List<StoryboardItem> epShots = ownership.findShotsByEpisode(projectId, req.episodeId());
        Map<Long, StoryboardItem> shotMap = new HashMap<>();
        Map<Long, Integer> shotOrderMap = new HashMap<>();
        for (int i = 0; i < epShots.size(); i++) {
            shotMap.put(epShots.get(i).getId(), epShots.get(i));
            shotOrderMap.put(epShots.get(i).getId(), i);
        }
        scores.sort((a, b) -> {
            int oa = shotOrderMap.getOrDefault(a.getShotId(), Integer.MAX_VALUE);
            int ob = shotOrderMap.getOrDefault(b.getShotId(), Integer.MAX_VALUE);
            int c = Integer.compare(oa, ob);
            if (c != 0) {
                return c;
            }
            c = Long.compare(a.getShotId(), b.getShotId());
            if (c != 0) {
                return c;
            }
            return Integer.compare(a.getLineIndex(), b.getLineIndex());
        });

        List<Path> tempFiles = new ArrayList<>();
        Map<Long, String> processedMediaIds = new HashMap<>();
        int overlapCount = 0;
        int mismatchCount = 0;
        String renderedAudioId;
        String renderedVideoId = null;
        int totalDurationMs;
        try {
            List<Phase4aMediaCompositorHelper.TableReadClip> clips = new ArrayList<>();
            long cursorMs = 0L;
            long prevEndMs = 0L;
            Path previewFrame = null;

            for (VocalActingScoreEntity score : scores) {
                if (!Integer.valueOf(1).equals(score.getProsodyGatePassed())) {
                    mismatchCount++;
                }
                if (!hasText(score.getSourceAudioMediaId())) {
                    continue;
                }
                StoryboardItem shot = shotMap.get(score.getShotId());
                if (reading.video() && previewFrame == null && shot != null) {
                    String candidateImg = hasText(shot.getFirstFrameImageUrl())
                            ? shot.getFirstFrameImageUrl() : shot.getImageUrl();
                    if (hasText(candidateImg)) {
                        try {
                            String imgId = ownership.verifyOptionalManagedMedia(projectId, candidateImg);
                            if (imgId != null) {
                                previewFrame = mediaHelper.copyManagedMediaToTemp(projectId, imgId, actor, "afv-p4a-trf-", ".img");
                                tempFiles.add(previewFrame);
                            }
                        } catch (Exception ex) {
                            log.warn("Table Read 预览帧读取失败，跳过视频预览图 [projectId={}, shotId={}, mediaRef={}]",
                                    projectId, score.getShotId(), candidateImg, ex);
                            previewFrame = null;
                        }
                    }
                }

                SceneAcousticRigEntity rig = shot != null && shot.getStoryboardSceneId() != null
                        ? acousticMapper.selectOne(Wrappers.<SceneAcousticRigEntity>lambdaQuery()
                        .eq(SceneAcousticRigEntity::getProjectId, projectId)
                        .eq(SceneAcousticRigEntity::getSceneId, shot.getStoryboardSceneId()))
                        : null;
                PerformanceDialogueTrackEntity perf = ownership.findPerformanceDialogueReadOnly(projectId, score.getShotId());
                boolean isInnerOs = perf != null && "INNER_MONOLOGUE_OS".equalsIgnoreCase(perf.getDeliveryMode());

                String preset = rig == null ? "DRY_STUDIO" : rig.getSpacePreset();
                double wet = rig == null || rig.getReverbWetRatio() == null ? defaultWetForPreset(preset) : rig.getReverbWetRatio().doubleValue();
                int hp = rig == null || rig.getHighpassHz() == null ? 80 : rig.getHighpassHz();
                int lp = rig == null || rig.getLowpassHz() == null ? 16000 : rig.getLowpassHz();
                double attDb = rig == null || rig.getDistanceAttenuationDb() == null ? 0.0 : rig.getDistanceAttenuationDb().doubleValue();
                double pace = score.getPaceMultiplier() == null ? 1.0 : score.getPaceMultiplier().doubleValue();

                Path srcWav = mediaHelper.copyManagedMediaToTemp(
                        projectId, score.getSourceAudioMediaId(), actor, "afv-p4a-tr-src-", ".audio");
                tempFiles.add(srcWav);
                Path procWav = Files.createTempFile("afv-p4a-tr-proc-", ".wav");
                tempFiles.add(procWav);

                compositor.processVocalLineAudio(
                        new Phase4aMediaCompositorHelper.VocalProcessSpec(
                                preset, wet, hp, lp, attDb, pace, isInnerOs),
                        srcWav, procWav);

                Phase2aManagedMediaHelper.ProbeSummary clipProbe = mediaHelper.probeFile(procWav);
                long clipDurMs = Math.max(100L, Math.round(clipProbe.durationSec() * 1000.0));

                String procId = mediaHelper.ingestGuide(
                        projectId, procWav,
                        "vocal-shot" + score.getShotId() + "-l" + score.getLineIndex() + ".wav",
                        "audio/wav", "p4a-vocal", actor,
                        ArtifactPurpose.TABLE_READ_VOICE_SAMPLE, MediaKind.AUDIO).id();
                processedMediaIds.put(score.getId(), procId);

                String mode = score.getTurnTakingMode() == null ? "SEQUENTIAL" : score.getTurnTakingMode();
                int offset = score.getTransitionOffsetMs() == null ? 0 : score.getTransitionOffsetMs();
                long startMs;
                if (clips.isEmpty()) {
                    startMs = Math.max(0L, offset);
                } else if ("OVERLAP_INTERRUPT".equals(mode)) {
                    int effOffset = offset < 0 ? offset : -250;
                    startMs = Math.max(0L, prevEndMs + effOffset);
                    overlapCount++;
                } else if ("TENSION_SILENCE".equals(mode)) {
                    int gap = offset > 0 ? offset : 600;
                    startMs = cursorMs + gap;
                } else {
                    startMs = cursorMs + Math.max(0L, offset);
                }

                clips.add(new Phase4aMediaCompositorHelper.TableReadClip(
                        score.getLineIndex(), procWav, startMs, clipDurMs, previewFrame));
                prevEndMs = startMs + clipDurMs;
                cursorMs = Math.max(cursorMs, prevEndMs);
            }

            if (clips.isEmpty()) {
                throw SupervisionException.invalid("所有对白表演谱均缺少 sourceAudioMediaId，无法渲染 Table Read");
            }

            Path outAudio = Files.createTempFile("afv-p4a-tableread-", ".m4a");
            tempFiles.add(outAudio);
            boolean makeVideo = !Boolean.FALSE.equals(req.includePreviewVideo()) && previewFrame != null;
            Path outVideo = makeVideo ? Files.createTempFile("afv-p4a-tableread-", ".mp4") : null;
            if (outVideo != null) {
                tempFiles.add(outVideo);
            }
            compositor.renderTableReadMix(clips, outAudio, outVideo, reading.width(), reading.height());

            Phase2aManagedMediaHelper.ProbeSummary mixProbe = mediaHelper.probeFile(outAudio);
            totalDurationMs = Math.max((int) cursorMs, (int) Math.round(mixProbe.durationSec() * 1000.0));
            renderedAudioId = mediaHelper.ingestGuide(
                    projectId, outAudio, "table-read-ep-" + req.episodeId() + ".m4a", "audio/mp4",
                    "p4a-tableread-aud", actor, ArtifactPurpose.TABLE_READ_VOICE_SAMPLE, MediaKind.AUDIO).id();
            if (outVideo != null && Files.exists(outVideo) && Files.size(outVideo) > 0L) {
                renderedVideoId = mediaHelper.ingestGuide(
                        projectId, outVideo, "table-read-ep-" + req.episodeId() + ".mp4", "video/mp4",
                        "p4a-tableread-vid", actor, ArtifactPurpose.TABLE_READ_VOICE_SAMPLE, MediaKind.VIDEO).id();
            }
        } catch (IOException ex) {
            throw SupervisionException.invalid("Table Read 渲染失败: " + ex.getMessage());
        } finally {
            for (Path p : tempFiles) {
                mediaHelper.deleteQuietly(p);
            }
        }

        ensureTableReadRowExists(projectId, req.episodeId());
        int finalOverlap = overlapCount;
        int finalMismatch = mismatchCount;
        int finalDur = totalDurationMs;
        String finalAudio = renderedAudioId;
        String finalVideo = renderedVideoId;
        inTx(() -> {
            authorization.confirm(projectId, epKind, reading.episode(), input.principal(), input.permit());
            // 严格按 (shotId ASC, lineIndex ASC) 加行锁，杜绝并发 renderTableRead AB-BA 死锁
            List<VocalActingScoreEntity> lockOrdered = new ArrayList<>(scores);
            lockOrdered.sort(Comparator.comparing(VocalActingScoreEntity::getShotId)
                    .thenComparing(VocalActingScoreEntity::getLineIndex));
            var lockedLines = lockOrdered.stream().map(line ->
                    scoreMapper.selectForUpdate(projectId, line.getShotId(), line.getLineIndex())).toList();
            dependencies.audio(projectId, reading.episode(), null, 0).require(0, reading.digest());
            for (var line : lockedLines) {
                String procId = processedMediaIds.get(line.getId());
                if (procId != null) {
                    line.setProcessedAudioMediaId(procId);
                    line.setUpdatedAt(LocalDateTime.now());
                    scoreMapper.updateById(line);
                }
            }
            TableReadSessionEntity locked = sessionMapper.selectForUpdate(projectId, req.episodeId());
            if (locked == null) {
                throw SupervisionException.notFound("Table Read 会话初始化失败");
            }
            int revision = locked.getTargetVersion() == null ? 1 : locked.getTargetVersion() + 1;
            var evidence = dependencies.audio(projectId, req.episodeId(), finalAudio, revision);
            locked.setApprovalScope(evidence.scope().name());
            locked.setTargetVersion(evidence.targetVersion());
            locked.setDependencyDigest(evidence.dependencyDigest());
            locked.setEvidenceSnapshotJson(evidence.snapshot());
            locked.setRenderedAudioMediaId(finalAudio);
            locked.setRenderedVideoMediaId(finalVideo);
            locked.setTotalDurationMs(finalDur);
            locked.setLineCount(scores.size());
            locked.setOverlapInterruptCount(finalOverlap);
            locked.setEmotionMismatchCount(finalMismatch);
            locked.setGatePassed(finalMismatch == 0 ? 1 : 0);
            locked.setHumanApproved(0);
            locked.setApprovedBy(null);
            locked.setApprovedNote(null);
            locked.setApprovedAt(null);
            locked.setUpdatedAt(LocalDateTime.now());
            sessionMapper.updateById(locked);
            renders.completed(claim, jobs.update(null, claim.<TimelineRenderJobEntity>fence()
                    .set("status", "COMPLETED").set("output_media_id", finalAudio)));
            return null;
        });
    }

    public TableReadSessionView approveOrGetTableRead(Long projectId, TableReadActionRequest req,
                                                      Long actorId, boolean humanAction) {
        ownership.requireProjectId(projectId);
        if (req == null || req.episodeId() == null || req.episodeId() <= 0) {
            throw SupervisionException.invalid("episodeId 必须为正整数");
        }
        String epKind = ownership.requireOwnedEpisodeAndResolveTargetKind(projectId, req.episodeId());
        String action = req.action() == null ? "GET" : req.action().trim().toUpperCase(Locale.ROOT);
        if ("GET".equals(action)) {
            return getTableRead(projectId, req.episodeId());
        }
        if (!"APPROVE".equals(action)) {
            throw SupervisionException.invalid("不支持的 action: " + req.action() + "（仅支持 GET/APPROVE）");
        }
        if (!humanAction) {
            throw new SupervisionException(403, "HUMAN_APPROVAL_REQUIRED",
                    "Table Read 锁定节奏须由人类总导演审批确认",
                    Map.of("episodeId", String.valueOf(req.episodeId())));
        }
        return inTx(() -> {
            ownership.requireControlledWriteAllowed(
                    projectId, epKind, req.episodeId(), false, false,
                    req.holderId(), req.overrideToken(), true);
            // 非锁定存在性检查先行，杜绝未渲染集数触发 InnoDB 间隙锁
            TableReadSessionEntity existing = sessionMapper.selectOne(
                    Wrappers.<TableReadSessionEntity>lambdaQuery()
                            .eq(TableReadSessionEntity::getProjectId, projectId)
                            .eq(TableReadSessionEntity::getEpisodeId, req.episodeId()));
            if (existing == null || !hasText(existing.getRenderedAudioMediaId())) {
                throw SupervisionException.notFound("尚未渲染 Table Read 音轨，请先渲染后再审批");
            }
            TableReadSessionEntity locked = sessionMapper.selectForUpdate(projectId, req.episodeId());
            if (locked == null || !hasText(locked.getRenderedAudioMediaId())) {
                throw SupervisionException.notFound("尚未渲染 Table Read 音轨，请先渲染后再审批");
            }
            if (!Integer.valueOf(1).equals(locked.getGatePassed())
                    || (locked.getEmotionMismatchCount() != null && locked.getEmotionMismatchCount() > 0)) {
                throw new SupervisionException(409, "PROSODY_GATE_FAILED",
                        "存在未通过情绪能量对齐门禁的台词，请先修复并通过门禁后再锁定",
                        Map.of("emotionMismatchCount", locked.getEmotionMismatchCount() == null ? 0 : locked.getEmotionMismatchCount()));
            }
            if (locked.getTargetVersion() == null || locked.getEvidenceSnapshotJson() == null
                    || !"AUDIO_TABLE_READ".equals(locked.getApprovalScope())) {
                throw ApprovalDependencyDigestService.stale();
            }
            var live = dependencies.audio(projectId, req.episodeId(), locked.getRenderedAudioMediaId(), locked.getTargetVersion());
            live.require(locked.getTargetVersion(), locked.getDependencyDigest());
            locked.setHumanApproved(1);
            locked.setApprovedBy(actorId);
            locked.setApprovedNote(req.note() == null ? "总导演确认节奏锁稿" : req.note().trim());
            locked.setApprovedAt(LocalDateTime.now());
            locked.setUpdatedAt(LocalDateTime.now());
            sessionMapper.updateById(locked);
            if (eventOutboxService != null) {
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("sessionId", locked.getId());
                payload.put("episodeId", locked.getEpisodeId());
                payload.put("renderedAudioMediaId", locked.getRenderedAudioMediaId());
                payload.put("totalDurationMs", locked.getTotalDurationMs());
                payload.put("lineCount", locked.getLineCount());
                payload.put("approvedBy", actorId);
                payload.put("approvedNote", locked.getApprovedNote());
                eventOutboxService.publishEvent(
                        projectId, null, Phase2bEventTypes.TABLE_READ_APPROVED,
                        "tableReadSession", locked.getId(), payload);
            }
            return toSessionView(locked);
        });
    }

    public TableReadSessionView getTableRead(Long projectId, Long episodeId) {
        ownership.requireProjectId(projectId);
        ownership.requireOwnedEpisodeAndResolveTargetKind(projectId, episodeId);
        TableReadSessionEntity entity = sessionMapper.selectOne(Wrappers.<TableReadSessionEntity>lambdaQuery()
                .eq(TableReadSessionEntity::getProjectId, projectId)
                .eq(TableReadSessionEntity::getEpisodeId, episodeId));
        return entity == null ? null : toSessionView(entity);
    }

    public String diagnoseEmotionAlignment(String emotionTag, double arousalLevel,
                                           Phase4aMediaCompositorHelper.VocalAudioMetrics metrics) {
        String em = emotionTag == null ? "" : emotionTag.trim().toUpperCase(Locale.ROOT);
        boolean highExpect = arousalLevel >= 0.75 || HIGH_AROUSAL_EMOTIONS.contains(em);
        boolean lowExpect = arousalLevel <= 0.25 || LOW_AROUSAL_EMOTIONS.contains(em);

        if (highExpect) {
            if (metrics.rmsDb() < -22.0 || metrics.dynamicRangeDb() < 3.5) {
                return String.format(Locale.ROOT,
                        "情绪能量错位：高唤醒 %s (arousal=%.2f) 实测偏平淡 (RMS=%.2fdBFS, 动态范围=%.2fdB)；处方：提高演播力度使 RMS >= -22dBFS 且动态范围 >= 3.5dB，或下调 arousal_level",
                        em, arousalLevel, metrics.rmsDb(), metrics.dynamicRangeDb());
            }
            return null;
        }
        if (lowExpect) {
            if (metrics.rmsDb() > -10.0) {
                return String.format(Locale.ROOT,
                        "情绪能量错位：低唤醒 %s (arousal=%.2f) 实测音量过强 (RMS=%.2fdBFS)；处方：降低演播声压或增加距离衰减至 RMS <= -10dBFS",
                        em, arousalLevel, metrics.rmsDb());
            }
            return null;
        }
        if (metrics.rmsDb() < -38.0 || metrics.silenceRatio() > 0.85) {
            return String.format(Locale.ROOT,
                    "情绪能量异常：音频接近静音 (RMS=%.2fdBFS, 静音占比=%.0f%%)；处方：重新生成或替换有效配音音频",
                    metrics.rmsDb(), metrics.silenceRatio() * 100.0);
        }
        return null;
    }

    /**
     * 闭环 K：在开启加锁事务前预初始化场次声学行，避免事务内嵌套 REQUIRES_NEW 双连接占用。
     */
    public void ensureAcousticRowPreTx(Long projectId, Long sceneId) {
        ownership.requireProjectId(projectId);
        ownership.requireOwnedSceneAndResolveTargetKind(projectId, sceneId);
        acousticMapper.insertIgnoreIfAbsent(projectId, sceneId);
    }

    /**
     * 闭环 K：供全局导演手令在当前事务内直接更新已预初始化的场次声学预设（零嵌套 REQUIRES_NEW）。
     */
    public SceneAcousticRigView upsertSceneAcousticPresetInCurrentTx(Long projectId, Long sceneId, String spacePreset) {
        ownership.requireProjectId(projectId);
        ownership.requireOwnedSceneAndResolveTargetKind(projectId, sceneId);
        String preset = normalizeEnum(spacePreset, VALID_SPACE_PRESETS, "DRY_STUDIO", "spacePreset");
        SceneAcousticRigEntity locked = acousticMapper.selectForUpdate(projectId, sceneId);
        if (locked == null) {
            throw SupervisionException.notFound("场次声学配置尚未预初始化: sceneId=" + sceneId);
        }
        double wet = defaultWetForPreset(preset);
        boolean changed = !Objects.equals(locked.getSpacePreset(), preset)
                || locked.getReverbWetRatio() == null
                || Math.abs(locked.getReverbWetRatio().doubleValue() - wet) > 0.0005;
        locked.setSpacePreset(preset);
        locked.setReverbWetRatio(dec(wet, 3));
        locked.setUpdatedAt(LocalDateTime.now());
        acousticMapper.updateById(locked);
        if (changed) {
            invalidateAcousticDependents(projectId, sceneId);
        }
        return toAcousticView(locked);
    }

    /**
     * 闭环 K（事务外入口）：先独立预初始化行再更新场次声学空间预设。
     */
    public SceneAcousticRigView upsertSceneAcousticPresetFromDirective(Long projectId, Long sceneId, String spacePreset) {
        ensureAcousticRowPreTx(projectId, sceneId);
        return inTx(() -> upsertSceneAcousticPresetInCurrentTx(projectId, sceneId, spacePreset));
    }

    private void invalidateAcousticDependents(Long projectId, Long sceneId) {
        List<StoryboardItem> sceneShots = ownership.findShotsByScene(projectId, sceneId);
        if (sceneShots == null || sceneShots.isEmpty()) {
            return;
        }
        List<Long> shotIds = sceneShots.stream().map(StoryboardItem::getId).sorted().toList();
        List<VocalActingScoreEntity> scores = scoreMapper.selectList(Wrappers.<VocalActingScoreEntity>lambdaQuery()
                .eq(VocalActingScoreEntity::getProjectId, projectId)
                .in(VocalActingScoreEntity::getShotId, shotIds)
                .orderByAsc(VocalActingScoreEntity::getShotId)
                .orderByAsc(VocalActingScoreEntity::getLineIndex));
        if (scores == null || scores.isEmpty()) {
            return;
        }
        TreeSet<Long> affectedEpisodes = new TreeSet<>();
        LocalDateTime now = LocalDateTime.now();
        for (VocalActingScoreEntity s : scores) {
            VocalActingScoreEntity lockedScore = scoreMapper.selectForUpdate(projectId, s.getShotId(), s.getLineIndex());
            if (lockedScore != null) {
                lockedScore.setProcessedAudioMediaId(null);
                lockedScore.setUpdatedAt(now);
                scoreMapper.updateById(lockedScore);
                scoreMapper.update(null, Wrappers.<VocalActingScoreEntity>lambdaUpdate()
                        .eq(VocalActingScoreEntity::getId, lockedScore.getId())
                        .set(VocalActingScoreEntity::getProcessedAudioMediaId, null));
                if (lockedScore.getEpisodeId() != null) {
                    affectedEpisodes.add(lockedScore.getEpisodeId());
                }
            }
        }
        for (Long epId : affectedEpisodes) {
            invalidateTableReadSession(projectId, epId);
        }
    }

    public static boolean isValidSpacePreset(String raw) {
        return raw != null && VALID_SPACE_PRESETS.contains(raw.trim().toUpperCase(Locale.ROOT));
    }

    private void invalidateTableReadSession(Long projectId, Long episodeId) {
        TableReadSessionEntity existing = sessionMapper.selectOne(
                Wrappers.<TableReadSessionEntity>lambdaQuery()
                        .eq(TableReadSessionEntity::getProjectId, projectId)
                        .eq(TableReadSessionEntity::getEpisodeId, episodeId));
        if (existing == null) {
            return;
        }
        TableReadSessionEntity session = sessionMapper.selectForUpdate(projectId, episodeId);
        if (session != null) {
            session.setGatePassed(0);
            session.setHumanApproved(0);
            session.setUpdatedAt(LocalDateTime.now());
            sessionMapper.updateById(session);
        }
    }

    private void ensureAcousticRowExists(Long projectId, Long sceneId) {
        TransactionTemplate tt = new TransactionTemplate(transactionManager);
        tt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        tt.executeWithoutResult(status -> acousticMapper.insertIgnoreIfAbsent(projectId, sceneId));
    }

    private void ensureTableReadRowExists(Long projectId, Long episodeId) {
        TransactionTemplate tt = new TransactionTemplate(transactionManager);
        tt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        tt.executeWithoutResult(status -> sessionMapper.insertIgnoreIfAbsent(projectId, episodeId));
    }

    private <T> T inTx(java.util.function.Supplier<T> supplier) {
        TransactionTemplate tt = new TransactionTemplate(transactionManager);
        tt.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return tt.execute(status -> supplier.get());
    }

    private VocalActingScoreView toScoreView(VocalActingScoreEntity e) {
        return new VocalActingScoreView(
                e.getEvidenceGrade(), e.getMissingMandatoryChecksJson(),
                e.getId(), e.getProjectId(), e.getEpisodeId(), e.getShotId(),
                e.getLineIndex() == null ? 0 : e.getLineIndex(),
                e.getSpeakerCharacterId(), e.getDialogueText(), e.getEmotionTag(),
                e.getArousalLevel() == null ? 0.5 : e.getArousalLevel().doubleValue(),
                e.getPaceMultiplier() == null ? 1.0 : e.getPaceMultiplier().doubleValue(),
                hasText(e.getBeatPausesJson()) ? json.read(e.getBeatPausesJson(), INT_LIST) : List.of(),
                hasText(e.getEmphasisTokensJson()) ? json.read(e.getEmphasisTokensJson(), STRING_LIST) : List.of(),
                e.getNonVerbalCue(), e.getTurnTakingMode(),
                e.getTransitionOffsetMs() == null ? 0 : e.getTransitionOffsetMs(),
                e.getSourceAudioMediaId(), e.getProcessedAudioMediaId(),
                e.getMeasuredRmsDb() == null ? null : e.getMeasuredRmsDb().doubleValue(),
                e.getMeasuredDynamicRangeDb() == null ? null : e.getMeasuredDynamicRangeDb().doubleValue(),
                Integer.valueOf(1).equals(e.getProsodyGatePassed()),
                e.getMismatchDiagnosis(),
                e.getUpdatedAt());
    }

    private SceneAcousticRigView toAcousticView(SceneAcousticRigEntity e) {
        return new SceneAcousticRigView(
                e.getId(), e.getProjectId(), e.getSceneId(), e.getSpacePreset(),
                e.getReverbWetRatio() == null ? 0.0 : e.getReverbWetRatio().doubleValue(),
                e.getHighpassHz() == null ? 80 : e.getHighpassHz(),
                e.getLowpassHz() == null ? 16000 : e.getLowpassHz(),
                e.getDistanceAttenuationDb() == null ? 0.0 : e.getDistanceAttenuationDb().doubleValue(),
                e.getUpdatedAt());
    }

    private TableReadSessionView toSessionView(TableReadSessionEntity e) {
        return new TableReadSessionView(
                e.getId(), e.getProjectId(), e.getEpisodeId(),
                e.getRenderedAudioMediaId(), e.getRenderedVideoMediaId(),
                e.getTotalDurationMs() == null ? 0 : e.getTotalDurationMs(),
                e.getLineCount() == null ? 0 : e.getLineCount(),
                e.getOverlapInterruptCount() == null ? 0 : e.getOverlapInterruptCount(),
                e.getEmotionMismatchCount() == null ? 0 : e.getEmotionMismatchCount(),
                Integer.valueOf(1).equals(e.getGatePassed()),
                dependencies.approved(e),
                e.getApprovedBy(), e.getApprovedNote(), e.getApprovedAt(),
                e.getUpdatedAt(), e.getTargetVersion(), e.getDependencyDigest());
    }

    private double defaultWetForPreset(String preset) {
        return switch (preset) {
            case "SMALL_ROOM" -> 0.25;
            case "GRAND_HALL" -> 0.55;
            case "CAVE_ECHO" -> 0.70;
            case "INNER_OS_ETHEREAL" -> 0.65;
            case "TELEPATHY_BANDPASS" -> 0.30;
            default -> 0.0;
        };
    }

    private List<Integer> sanitizePauses(List<Integer> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<Integer> res = new ArrayList<>();
        for (Integer ms : raw) {
            if (ms == null || ms < 0 || ms > 5000) {
                throw SupervisionException.invalid("beatPausesMs 停顿毫秒须在 [0, 5000] 范围内");
            }
            res.add(ms);
        }
        return res;
    }

    private String normalizeEnum(String raw, Set<String> allowed, String defaultVal, String field) {
        if (!hasText(raw)) {
            return defaultVal;
        }
        String norm = raw.trim().toUpperCase(Locale.ROOT);
        if (!allowed.contains(norm)) {
            throw SupervisionException.invalid(field + " 不支持值: " + raw);
        }
        return norm;
    }

    private double boundedDouble(Double val, double min, double max, String label) {
        if (val == null || !Double.isFinite(val) || val < min || val > max) {
            throw SupervisionException.invalid(label + " 必须在 [" + min + ", " + max + "] 范围内");
        }
        return val;
    }

    private BigDecimal dec(double v, int scale) {
        return BigDecimal.valueOf(v).setScale(scale, RoundingMode.HALF_UP);
    }

    private boolean hasText(String s) {
        return s != null && !s.isBlank();
    }
}

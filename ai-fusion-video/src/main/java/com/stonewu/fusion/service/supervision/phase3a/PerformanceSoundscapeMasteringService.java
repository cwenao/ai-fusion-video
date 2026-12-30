package com.stonewu.fusion.service.supervision.phase3a;

import com.stonewu.fusion.service.supervision.SubtitleOcrVerifier;
import com.stonewu.fusion.service.supervision.BoundedSelfHealService;
import com.stonewu.fusion.service.supervision.AsrTranscriptVerifier;
import com.stonewu.fusion.service.supervision.DeliveryQuality;
import com.stonewu.fusion.service.supervision.HealthReviewBoundary;
import com.stonewu.fusion.service.supervision.RenderAuthorization;
import com.stonewu.fusion.service.supervision.RenderSubtitles;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import com.stonewu.fusion.service.supervision.ShotFrames;
import com.stonewu.fusion.service.supervision.HonestDeliveryHardGate;
import com.stonewu.fusion.mapper.project.ProjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.service.supervision.LocalRenderJobs;
import com.stonewu.fusion.service.supervision.ComplianceLexicon;
import com.stonewu.fusion.service.supervision.ComplianceVideo;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.stonewu.fusion.service.supervision.CompliancePolicyService;
import com.stonewu.fusion.service.supervision.DeliverySnapshotService;
import com.stonewu.fusion.service.supervision.RecheckEvidence;
import com.stonewu.fusion.service.supervision.ModalityCheckPlan;
import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.supervision.ArtifactPurpose;
import com.stonewu.fusion.service.supervision.ArtifactProvenance;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.phase2a.PromptShotSpecEntity;
import com.stonewu.fusion.entity.supervision.phase2a.TimelineManifestEntity;
import com.stonewu.fusion.entity.supervision.phase3a.MasteredEpisodeJobEntity;
import com.stonewu.fusion.entity.supervision.phase3a.PerformanceDialogueTrackEntity;
import com.stonewu.fusion.entity.supervision.phase3a.SoundscapeCueAssetEntity;
import com.stonewu.fusion.entity.supervision.phase3a.SoundscapeEpisodeMixPlanEntity;
import com.stonewu.fusion.mapper.supervision.phase2a.PromptShotSpecMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.TimelineManifestMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.MasteredEpisodeJobMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.PerformanceDialogueTrackMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.SoundscapeCueAssetMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.SoundscapeEpisodeMixPlanMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.supervision.phase4b.AgentWorkbenchAndWorldContinuityService;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.media.model.MediaResource;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
import com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 模块 3A-3：对白表演/口型同步路由、真实 PCM/ROI 口型能量对齐预检与多轨声景母带成片渲染管线。
 * 所有 FFmpeg/FFprobe/PCM 分析与 Java2D 漫剧字幕叠层渲染严格置于数据库事务外执行。
 */
@Service
public class PerformanceSoundscapeMasteringService {
    @Autowired
    private ComplianceLexicon lexicon;

    @Autowired
    private HealthReviewBoundary health;

    @Autowired
    private LocalRenderJobs renders;

    @Autowired
    private RenderAuthorization renderAuthorization;

    @Autowired
    private RenderSegmentCache cache;

    @Autowired
    private RenderSubtitles subtitles;

    @Autowired
    private AsrTranscriptVerifier asr;
    @Autowired
    private SubtitleOcrVerifier ocr;

    private DeliveryQuality verifyDialogue(Path master, List<ShotRenderSegment> segments) {
        var result = DeliveryQuality.PASS;
        for (var segment : segments) {
            if (!segment.spoken()) {
                continue;
            }
            if (segment.captions().lines().isEmpty()) {
                return DeliveryQuality.HARD_RED_SUBTITLE_DEFECT;
            }
            for (var line : segment.captions().lines()) {
                long start = segment.captions().offset() + line.start();
                long duration = line.end() - line.start();
                var speech = asr.transcribe(master, start, duration);
                var reading = ocr.read(master, start + duration / 2, new BoundedSelfHealService.Region(.05, .65, .9, .3));
                var quality = DeliveryQuality.dialogue(line.text(), speech, reading);
                if (quality.hard()) {
                    return quality;
                }
                if (quality != DeliveryQuality.PASS) {
                    result = quality;
                }
            }
        }
        return result;
    }

    @Autowired
    private ProjectMapper projects;

    @Autowired
    private ComplianceVideo complianceVideo;

    @Autowired
    private DeliverySnapshotService delivery;

    @Autowired
    private RecheckEvidence history;

    @Autowired
    private AgentWorkbenchAndWorldContinuityService continuity;

    @Autowired
    private ChargeLedgerService charges;

    @Autowired
    private ArtifactProvenance provenance;

    private static final Set<String> VALID_DELIVERY_MODES = Set.of(
            "ON_SCREEN_LIPSYNC", "INNER_MONOLOGUE_OS", "OFF_SCREEN_VO", "NON_VERBAL_BREATH");
    private static final Set<String> VALID_CUE_CATEGORIES = Set.of(
            "BGM", "SFX_IMPACT", "SFX_WHOOSH", "SFX_AMBIENCE");
    private static final Set<String> VALID_SUBTITLE_THEMES = Set.of(
            "COMIC_CHARACTER_BADGE", "CINEMATIC_CLEAN", "VERTICAL_DRAMA_HIGHLIGHT");
    private static final TypeReference<List<Double>> DOUBLE_LIST = new TypeReference<>() {
    };
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };
    private static final TypeReference<List<PerformanceIssue>> ISSUE_LIST = new TypeReference<>() {
    };
    private static final TypeReference<List<BgmSegment>> BGM_SEGMENT_LIST = new TypeReference<>() {
    };
    private static final TypeReference<List<SfxEvent>> SFX_EVENT_LIST = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final PerformanceDialogueTrackMapper dialogueMapper;
    private final SoundscapeCueAssetMapper cueMapper;
    private final SoundscapeEpisodeMixPlanMapper mixPlanMapper;
    private final MasteredEpisodeJobMapper masterJobMapper;
    private final PromptShotSpecMapper promptSpecMapper;
    private final TimelineManifestMapper timelineManifestMapper;
    private final Phase3aOwnershipHelper ownership;
    private final Phase2aManagedMediaHelper mediaHelper;
    private final Phase3aMediaSignalHelper signalHelper;
    private final PlatformTransactionManager transactionManager;
    private final ReactiveEventOutboxService eventOutboxService;
    private final CanvasJson json;

    @Autowired
    public PerformanceSoundscapeMasteringService(
            PerformanceDialogueTrackMapper dialogueMapper,
            SoundscapeCueAssetMapper cueMapper,
            SoundscapeEpisodeMixPlanMapper mixPlanMapper,
            MasteredEpisodeJobMapper masterJobMapper,
            ObjectProvider<PromptShotSpecMapper> promptSpecMapperProvider,
            ObjectProvider<TimelineManifestMapper> timelineManifestMapperProvider,
            Phase3aOwnershipHelper ownership,
            Phase2aManagedMediaHelper mediaHelper,
            Phase3aMediaSignalHelper signalHelper,
            PlatformTransactionManager transactionManager,
            CanvasJson json,
            ObjectProvider<ReactiveEventOutboxService> eventOutboxProvider) {
        this.dialogueMapper = dialogueMapper;
        this.cueMapper = cueMapper;
        this.mixPlanMapper = mixPlanMapper;
        this.masterJobMapper = masterJobMapper;
        this.promptSpecMapper = promptSpecMapperProvider == null ? null : promptSpecMapperProvider.getIfAvailable();
        this.timelineManifestMapper = timelineManifestMapperProvider == null
                ? null : timelineManifestMapperProvider.getIfAvailable();
        this.ownership = ownership;
        this.mediaHelper = mediaHelper;
        this.signalHelper = signalHelper;
        this.transactionManager = transactionManager;
        this.json = json;
        this.eventOutboxService = eventOutboxProvider == null ? null : eventOutboxProvider.getIfAvailable();
    }

    public PerformanceSoundscapeMasteringService(
            PerformanceDialogueTrackMapper dialogueMapper,
            SoundscapeCueAssetMapper cueMapper,
            SoundscapeEpisodeMixPlanMapper mixPlanMapper,
            MasteredEpisodeJobMapper masterJobMapper,
            ObjectProvider<PromptShotSpecMapper> promptSpecMapperProvider,
            ObjectProvider<TimelineManifestMapper> timelineManifestMapperProvider,
            Phase3aOwnershipHelper ownership,
            Phase2aManagedMediaHelper mediaHelper,
            Phase3aMediaSignalHelper signalHelper,
            PlatformTransactionManager transactionManager,
            CanvasJson json) {
        this(dialogueMapper, cueMapper, mixPlanMapper, masterJobMapper, promptSpecMapperProvider,
                timelineManifestMapperProvider, ownership, mediaHelper, signalHelper,
                transactionManager, json, null);
    }

    public record PerformanceIssue(String code, String severity, String message) {
    }

    public record DialogueRouteRequest(
            Long shotId,
            Long characterAssetId,
            String deliveryMode,
            String dialogueText,
            String emotionStyle,
            Map<String, Object> prosodyMarkers,
            String dialogueAudioMediaId,
            String lipsyncVideoMediaId,
            Boolean syncToPromptSpec,
            String holderId,
            String overrideToken,
            Integer expectedVersion) {
    }

    public record DialogueTrackView(
            String evidenceGrade,
            String missingMandatoryChecksJson,
            Long id,
            Long projectId,
            Long shotId,
            Long characterAssetId,
            String deliveryMode,
            String dialogueText,
            String emotionStyle,
            Map<String, Object> prosodyMarkers,
            int speechStartMs,
            int speechEndMs,
            List<Double> envelopeBins,
            String dialogueAudioMediaId,
            String lipsyncVideoMediaId,
            Integer lipsyncAlignmentScore,
            String mouthGuardPromptClause,
            boolean gatePassed,
            List<PerformanceIssue> issues,
            int version,
            LocalDateTime updateTime) {
    }

    public record LipsyncVerifyRequest(
            Long shotId,
            String dialogueAudioMediaId,
            String lipsyncVideoMediaId) {
    }

    public record SoundscapeCueRegisterRequest(
            String cueCode,
            String category,
            String title,
            List<String> moodTags,
            Integer bpm,
            Integer hitPointMs,
            String audioMediaId,
            String synthesizePreset,
            Double synthesizeDurationSec,
            Integer expectedVersion) {
    }

    public record SoundscapeCueView(
            Long id,
            Long projectId,
            String cueCode,
            String category,
            String title,
            List<String> moodTags,
            Integer bpm,
            int hitPointMs,
            String audioMediaId,
            int durationMs,
            int version,
            LocalDateTime updateTime) {
    }

    public record BgmSegment(
            Long cueId,
            int startMs,
            int endMs,
            double baseGainDb,
            int fadeInMs,
            int fadeOutMs) {
    }

    public record SfxEvent(
            Long cueId,
            Long shotId,
            int triggerMs,
            double gainDb) {
    }

    public record MixPlanUpsertRequest(
            Long episodeId,
            Long timelineManifestId,
            List<BgmSegment> bgmSegments,
            List<SfxEvent> sfxEvents,
            Boolean duckingEnabled,
            Double duckingAttenuationDb,
            Double targetLufs,
            String subtitleTheme,
            Integer expectedVersion) {
    }

    public record MixPlanView(
            Long id,
            Long projectId,
            Long episodeId,
            Long timelineManifestId,
            List<BgmSegment> bgmSegments,
            List<SfxEvent> sfxEvents,
            boolean duckingEnabled,
            double duckingAttenuationDb,
            double targetLufs,
            String subtitleTheme,
            int version,
            LocalDateTime updateTime) {
    }

    public record MasterRenderRequest(
            Long episodeId,
            Long mixPlanId,
            Integer width,
            Integer height,
            Integer fps,
            Boolean syncToTimelineManifest,
            String holderId,
            String overrideToken) {
    }

    public record MasteredEpisodeJobView(
            Long id,
            Long projectId,
            Long episodeId,
            Long mixPlanId,
            String masteredVideoMediaId,
            int durationMs,
            Double measuredLufs,
            Double measuredTruePeakDb,
            int duckingWindowsCount,
            int sfxMixedCount,
            int lipsyncCheckedShots,
            boolean qcPassed,
            Map<String, Object> qcDetail,
            Long actorId,
            LocalDateTime createdAt,
            Long renderJobId,
            String status,
            String errorCode) {
        @JsonProperty(access = JsonProperty.Access.READ_ONLY)
        public String legalDisclaimer() {
            return CompliancePolicyService.DISCLAIMER;
        }

        @JsonProperty(access = JsonProperty.Access.READ_ONLY)
        public boolean autoPublishEnabled() {
            return false;
        }
    }

    private record ShotRenderSegment(
            Long shotId,
            RenderSubtitles.Segment captions,
            String camera,
            boolean spoken,
            String videoMediaId,
            String imageMediaId,
            String audioMediaId,
            double durationSec,
            double startSec) {
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public DialogueTrackView routeDialoguePerformance(Long projectId, DialogueRouteRequest req,
                                                      Long actorId, boolean humanAction) {
        ownership.requireProjectId(projectId);
        if (req == null || req.shotId() == null || req.shotId() <= 0) {
            throw SupervisionException.invalid("shotId 必须为正整数");
        }
        ownership.requireOwnedShot(projectId, req.shotId());
        ownership.verifyOptionalAssetOwnership(projectId, req.characterAssetId(), "characterAsset");
        String deliveryMode = normalizeEnum(req.deliveryMode(), VALID_DELIVERY_MODES, "deliveryMode");
        lexicon.require(projectId, "DIALOGUE_ROUTE", "SHOT", req.shotId(), req.dialogueText());
        String audioMediaId = ownership.verifyOptionalManagedMedia(projectId, req.dialogueAudioMediaId());
        String videoMediaId = ownership.verifyOptionalManagedMedia(projectId, req.lipsyncVideoMediaId());
        provenance.requireFinal(audioMediaId);
        provenance.requireFinal(videoMediaId);
        boolean syncPrompt = Boolean.TRUE.equals(req.syncToPromptSpec());
        if (syncPrompt) {
            ownership.requireControlledWriteAllowed(projectId, TargetKinds.SHOT, req.shotId(),
                    false, false, req.holderId(), req.overrideToken(), humanAction);
        }
        health.observe(projectId, req.dialogueText());
        String mouthClause = buildMouthGuardClause(deliveryMode);
        String prosodyJson = req.prosodyMarkers() == null ? "{}" : json.write(req.prosodyMarkers());
        LocalDateTime now = LocalDateTime.now();

        var required = ModalityCheckPlan.plan(true, audioMediaId != null, req.dialogueText()).required().stream()
                .filter(check -> List.of("TRANSCRIPTION", "TIMBRE", "LIPSYNC").contains(check)).toList();
        var pending = new RecheckEvidence.Grade(required, true);
        PerformanceDialogueTrackEntity existing = dialogueMapper.selectForUpdate(projectId, req.shotId());
        if (existing == null) {
            PerformanceDialogueTrackEntity created = PerformanceDialogueTrackEntity.builder()
                    .evidenceGrade(pending.name())
                    .missingMandatoryChecksJson(json.write(pending.missing()))
                    .projectId(projectId)
                    .shotId(req.shotId())
                    .characterAssetId(req.characterAssetId())
                    .deliveryMode(deliveryMode)
                    .dialogueText(trimOrNull(req.dialogueText()))
                    .emotionStyle(trimOrNull(req.emotionStyle()))
                    .prosodyMarkersJson(prosodyJson)
                    .speechStartMs(0)
                    .speechEndMs(0)
                    .envelopeBinsJson("[]")
                    .dialogueAudioMediaId(audioMediaId)
                    .lipsyncVideoMediaId(videoMediaId)
                    .lipsyncAlignmentScore(null)
                    .mouthGuardPromptClause(mouthClause)
                    .gatePassed(isClosedMouthMode(deliveryMode) ? 1 : 0)
                    .lastIssuesJson("[]")
                    .version(0)
                    .updatedBy(actorId)
                    .createTime(now)
                    .updateTime(now)
                    .build();
            try {
                dialogueMapper.insert(created);
                if (syncPrompt && promptSpecMapper != null) {
                    syncMouthGuardToPromptSpec(projectId, req.shotId(), mouthClause, actorId, now);
                }
                return toDialogueView(created);
            } catch (DuplicateKeyException raced) {
                existing = dialogueMapper.selectForUpdate(projectId, req.shotId());
                if (existing == null) {
                    throw raced;
                }
            }
        }
        int currentVersion = orZero(existing.getVersion());
        if (req.expectedVersion() != null && !req.expectedVersion().equals(currentVersion)) {
            throw SupervisionException.versionConflict("performanceDialogue", existing.getId(),
                    req.expectedVersion(), currentVersion);
        }
        boolean modeChanged = !Objects.equals(existing.getDeliveryMode(), deliveryMode);
        boolean audioChanged = audioMediaId != null && !Objects.equals(existing.getDialogueAudioMediaId(), audioMediaId);
        boolean videoChanged = videoMediaId != null && !Objects.equals(existing.getLipsyncVideoMediaId(), videoMediaId);
        boolean mediaOrModeChanged = modeChanged || audioChanged || videoChanged
                || !Objects.equals(existing.getDialogueText(), trimOrNull(req.dialogueText()))
                || !Objects.equals(existing.getCharacterAssetId(), req.characterAssetId());
        existing.setCharacterAssetId(req.characterAssetId());
        existing.setDeliveryMode(deliveryMode);
        existing.setDialogueText(trimOrNull(req.dialogueText()));
        existing.setEmotionStyle(trimOrNull(req.emotionStyle()));
        existing.setProsodyMarkersJson(prosodyJson);
        if (audioMediaId != null) {
            existing.setDialogueAudioMediaId(audioMediaId);
        }
        if (videoMediaId != null) {
            existing.setLipsyncVideoMediaId(videoMediaId);
        }
        if (mediaOrModeChanged) {
            if (audioChanged) {
                existing.setSpeechStartMs(0);
                existing.setSpeechEndMs(0);
                existing.setEnvelopeBinsJson("[]");
            }
            existing.setEvidenceGrade(pending.name());
            existing.setMissingMandatoryChecksJson(json.write(pending.missing()));
            existing.setLipsyncAlignmentScore(null);
            existing.setLastIssuesJson("[]");
            existing.setGatePassed(isClosedMouthMode(deliveryMode) ? 1 : 0);
        }
        existing.setMouthGuardPromptClause(mouthClause);
        existing.setVersion(currentVersion + 1);
        existing.setUpdatedBy(actorId);
        existing.setUpdateTime(now);
        dialogueMapper.updateById(existing);
        if (syncPrompt && promptSpecMapper != null) {
            syncMouthGuardToPromptSpec(projectId, req.shotId(), mouthClause, actorId, now);
        }
        return toDialogueView(existing);
    }

    public DialogueTrackView getDialogueTrack(Long projectId, Long shotId) {
        ownership.requireProjectId(projectId);
        if (shotId == null || shotId <= 0) {
            return null;
        }
        ownership.verifyOptionalShotOwnership(projectId, shotId);
        PerformanceDialogueTrackEntity entity = dialogueMapper.selectOne(
                Wrappers.<PerformanceDialogueTrackEntity>lambdaQuery()
                        .eq(PerformanceDialogueTrackEntity::getProjectId, projectId)
                        .eq(PerformanceDialogueTrackEntity::getShotId, shotId)
                        .last("LIMIT 1"));
        return entity == null ? null : toDialogueView(entity);
    }

    public Map<Long, DialogueTrackView> getDialogueTracksByShotIds(Long projectId, List<Long> shotIds) {
        ownership.requireProjectId(projectId);
        if (shotIds == null || shotIds.isEmpty()) {
            return Map.of();
        }
        List<PerformanceDialogueTrackEntity> rows = dialogueMapper.selectList(
                Wrappers.<PerformanceDialogueTrackEntity>lambdaQuery()
                        .eq(PerformanceDialogueTrackEntity::getProjectId, projectId)
                        .in(PerformanceDialogueTrackEntity::getShotId, shotIds));
        Map<Long, DialogueTrackView> map = new LinkedHashMap<>();
        for (PerformanceDialogueTrackEntity row : rows) {
            map.put(row.getShotId(), toDialogueView(row));
        }
        return map;
    }

    public MasteredEpisodeJobView getLatestMasteredJob(Long projectId, Long episodeId) {
        ownership.requireProjectId(projectId);
        if (episodeId != null) {
            ownership.verifyOptionalEpisodeOwnership(projectId, episodeId);
        }
        var query = Wrappers.<MasteredEpisodeJobEntity>lambdaQuery()
                .eq(MasteredEpisodeJobEntity::getProjectId, projectId)
                .isNotNull(MasteredEpisodeJobEntity::getMasteredVideoMediaId);
        if (episodeId != null) {
            query.eq(MasteredEpisodeJobEntity::getEpisodeId, episodeId);
        }
        query.orderByDesc(MasteredEpisodeJobEntity::getCreatedAt)
                .orderByDesc(MasteredEpisodeJobEntity::getId)
                .last("LIMIT 1");
        MasteredEpisodeJobEntity entity = masterJobMapper.selectOne(query);
        return entity == null ? null : toJobView(entity);
    }

    public List<DialogueTrackView> listDialogueTracks(Long projectId, Long episodeId) {
        ownership.requireProjectId(projectId);
        var query = Wrappers.<PerformanceDialogueTrackEntity>lambdaQuery()
                .eq(PerformanceDialogueTrackEntity::getProjectId, projectId);
        if (episodeId != null) {
            ownership.verifyOptionalEpisodeOwnership(projectId, episodeId);
            List<Long> shotIds = ownership.findProjectShotsByEpisode(projectId, episodeId).stream()
                    .map(StoryboardItem::getId)
                    .toList();
            if (shotIds.isEmpty()) {
                return List.of();
            }
            query.in(PerformanceDialogueTrackEntity::getShotId, shotIds);
        }
        query.orderByAsc(PerformanceDialogueTrackEntity::getShotId);
        return dialogueMapper.selectList(query).stream().map(this::toDialogueView).toList();
    }

    /**
     * 事务外真实 PCM RMS 能量包络与下半脸口部 ROI 帧差运动相关性分析。
     */
    public DialogueTrackView verifyLipsyncPerformance(Long projectId, LipsyncVerifyRequest req, CanvasActor actor) {
        MediaIoBoundary.requireOutsideTransaction();
        ownership.requireProjectId(projectId);
        if (req == null || req.shotId() == null || req.shotId() <= 0) {
            throw SupervisionException.invalid("shotId 必须为正整数");
        }
        ownership.requireOwnedShot(projectId, req.shotId());
        PerformanceDialogueTrackEntity snapshot = dialogueMapper.selectOne(
                Wrappers.<PerformanceDialogueTrackEntity>lambdaQuery()
                        .eq(PerformanceDialogueTrackEntity::getProjectId, projectId)
                        .eq(PerformanceDialogueTrackEntity::getShotId, req.shotId()));
        if (snapshot == null) {
            throw SupervisionException.notFound("镜头尚未配置对白表演路由: shotId=" + req.shotId());
        }
        String audioMediaId = req.dialogueAudioMediaId() != null && !req.dialogueAudioMediaId().isBlank()
                ? ownership.verifyOptionalManagedMedia(projectId, req.dialogueAudioMediaId())
                : snapshot.getDialogueAudioMediaId();
        String videoMediaId = req.lipsyncVideoMediaId() != null && !req.lipsyncVideoMediaId().isBlank()
                ? ownership.verifyOptionalManagedMedia(projectId, req.lipsyncVideoMediaId())
                : snapshot.getLipsyncVideoMediaId();
        provenance.requireFinal(audioMediaId);
        provenance.requireFinal(videoMediaId);

        List<Path> temps = new ArrayList<>();
        Phase3aMediaSignalHelper.AudioEnvelope audioEnv = null;
        Phase3aMediaSignalHelper.VideoMotionEnvelope motionEnv = null;
        try {
            if (audioMediaId != null) {
                Path audioTemp = mediaHelper.copyManagedMediaToTemp(
                        projectId, audioMediaId, actor, "afv-p3a-dlg-", ".aud");
                temps.add(audioTemp);
                audioEnv = signalHelper.analyzeAudioRmsEnvelope(audioTemp);
            }
            if (videoMediaId != null) {
                Path videoTemp = mediaHelper.copyManagedMediaToTemp(
                        projectId, videoMediaId, actor, "afv-p3a-lip-", ".mp4");
                temps.add(videoTemp);
                motionEnv = signalHelper.analyzeLowerFaceMotionEnvelope(videoTemp);
            }
        } catch (IOException ioEx) {
            throw new SupervisionException(500, "LIPSYNC_ANALYSIS_FAILED",
                    "音画口型能量分析失败: " + ioEx.getMessage(), Map.of());
        } finally {
            for (Path temp : temps) {
                mediaHelper.deleteQuietly(temp);
            }
        }

        EvaluationOutcome outcome = evaluateEnvelopeAlignment(snapshot.getDeliveryMode(), audioEnv, motionEnv);
        Phase3aMediaSignalHelper.AudioEnvelope finalAudioEnv = audioEnv;
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        return tx.execute(status -> {
            PerformanceDialogueTrackEntity locked = dialogueMapper.selectForUpdate(projectId, req.shotId());
            if (locked == null) {
                throw SupervisionException.notFound("镜头对白表演记录不存在");
            }
            locked.setDialogueAudioMediaId(audioMediaId);
            locked.setLipsyncVideoMediaId(videoMediaId);
            if (finalAudioEnv != null) {
                locked.setSpeechStartMs(finalAudioEnv.speechStartMs());
                locked.setSpeechEndMs(finalAudioEnv.speechEndMs());
                locked.setEnvelopeBinsJson(json.write(finalAudioEnv.bins()));
            }
            if (!Objects.equals(snapshot.getVersion(), locked.getVersion())) {
                throw SupervisionException.invalid("对白已修改，请重新核验");
            }
            boolean spoken = locked.getDialogueText() != null && !locked.getDialogueText().isBlank();
            var grade = new RecheckEvidence.Grade(spoken ? List.of("TRANSCRIPTION", "TIMBRE", "LIPSYNC")
                    : List.of(), true);
            locked.setEvidenceGrade(grade.name());
            locked.setMissingMandatoryChecksJson(json.write(grade.missing()));
            history.append(projectId, "shot", req.shotId(), videoMediaId, -1, "LIPSYNC", "VIDEO_AUDIO",
                    "L1_DETERMINISTIC", spoken ? null : "NO_DIALOGUE", grade, outcome.passed(), outcome);
            locked.setLipsyncAlignmentScore(outcome.score());
            locked.setGatePassed(outcome.passed() ? 1 : 0);
            locked.setLastIssuesJson(json.write(outcome.issues()));
            locked.setVersion(orZero(locked.getVersion()) + 1);
            locked.setUpdatedBy(actor.userId());
            locked.setUpdateTime(LocalDateTime.now());
            dialogueMapper.updateById(locked);
            return toDialogueView(locked);
        });
    }

    public record EvaluationOutcome(int score, boolean passed, List<PerformanceIssue> issues) {
    }

    public EvaluationOutcome evaluateEnvelopeAlignment(String deliveryMode,
                                                       Phase3aMediaSignalHelper.AudioEnvelope audioEnv,
                                                       Phase3aMediaSignalHelper.VideoMotionEnvelope motionEnv) {
        List<PerformanceIssue> issues = new ArrayList<>();
        if (isClosedMouthMode(deliveryMode)) {
            if (motionEnv != null && (motionEnv.meanMotion() > 0.06 || motionEnv.peakMotion() > 0.18)) {
                issues.add(new PerformanceIssue(
                        "OS_UNEXPECTED_MOUTH_FLAP", "ERROR",
                        String.format(Locale.ROOT,
                                "内心独白/旁白镜头(%s)口部区域检出异常大幅开合运动(mean=%.4f, peak=%.4f)",
                                deliveryMode, motionEnv.meanMotion(), motionEnv.peakMotion())));
                return new EvaluationOutcome(35, false, issues);
            }
            return new EvaluationOutcome(96, true, issues);
        }
        if ("NON_VERBAL_BREATH".equals(deliveryMode)) {
            return new EvaluationOutcome(90, true, issues);
        }
        // ON_SCREEN_LIPSYNC
        if (audioEnv == null && motionEnv == null) {
            issues.add(new PerformanceIssue("MISSING_AV_INPUT", "ERROR", "请至少绑定对白音频或待检视频以执行口型门禁"));
            return new EvaluationOutcome(0, false, issues);
        }
        if (audioEnv != null && motionEnv == null) {
            boolean hasSpeech = audioEnv.activeBinCount() > 0;
            if (!hasSpeech) {
                issues.add(new PerformanceIssue("SILENT_DIALOGUE_AUDIO", "ERROR", "对白音频未检出有效人声能量"));
                return new EvaluationOutcome(20, false, issues);
            }
            return new EvaluationOutcome(78, true, issues);
        }
        if (audioEnv == null) {
            return new EvaluationOutcome(motionEnv.meanMotion() > 0.01 ? 65 : 40, motionEnv.meanMotion() > 0.01, issues);
        }

        boolean audioActive = audioEnv.activeBinCount() >= 2;
        if (audioActive && motionEnv.meanMotion() < 0.008) {
            issues.add(new PerformanceIssue(
                    "VENTRILOQUIST_STATIC_MOUTH", "ERROR",
                    String.format(Locale.ROOT,
                            "检出腹语静止穿帮：对白发声活跃 %d 帧，但口部区域帧差均值为 %.4f",
                            audioEnv.activeBinCount(), motionEnv.meanMotion())));
            return new EvaluationOutcome(22, false, issues);
        }
        if (!audioActive && motionEnv.peakMotion() > 0.10) {
            issues.add(new PerformanceIssue(
                    "GHOST_MOUTH_FLAP_ON_SILENCE", "ERROR",
                    String.format(Locale.ROOT,
                            "检出无声张嘴穿帮：对白几乎静音，但口部运动峰值达 %.4f", motionEnv.peakMotion())));
            return new EvaluationOutcome(28, false, issues);
        }

        double audioThreshold = Math.max(0.015, audioEnv.peakRms() * 0.12);
        double motionThreshold = Math.max(0.008, motionEnv.peakMotion() * 0.15);
        double overlap = signalHelper.computeActiveOverlap(
                audioEnv.bins(), motionEnv.bins(), audioThreshold, motionThreshold);
        double corr = signalHelper.computePearsonCorrelation(audioEnv.bins(), motionEnv.bins());
        double normCorr = (corr + 1.0) / 2.0;
        int score = (int) Math.round(Math.max(0.0, Math.min(1.0, 0.65 * overlap + 0.35 * normCorr)) * 100.0);
        boolean passed = score >= 60 && issues.isEmpty();
        if (!passed && issues.isEmpty()) {
            issues.add(new PerformanceIssue(
                    "LIPSYNC_ENERGY_MISMATCH", "ERROR",
                    String.format(Locale.ROOT,
                            "音画口型包络对齐度不足（score=%d, overlap=%.2f, corr=%.2f）",
                            score, overlap, corr)));
        }
        return new EvaluationOutcome(score, passed, issues);
    }

    /**
     * 注册托管声景素材，或通过真实 FFmpeg 合成标准 BGM/SFX 托管音频。
     */
    public SoundscapeCueView registerSoundscapeCue(Long projectId, SoundscapeCueRegisterRequest req,
                                                   CanvasActor actor) {
        MediaIoBoundary.requireOutsideTransaction();
        ownership.requireProjectId(projectId);
        if (req == null || req.cueCode() == null || req.cueCode().isBlank()) {
            throw SupervisionException.invalid("cueCode 不能为空");
        }
        if (req.title() == null || req.title().isBlank()) {
            throw SupervisionException.invalid("声景素材标题 title 不能为空");
        }
        String category = normalizeEnum(req.category(), VALID_CUE_CATEGORIES, "category");
        String code = req.cueCode().trim();
        String audioMediaId;
        int durationMs;

        Path temp = null;
        try {
            if (req.synthesizePreset() != null && !req.synthesizePreset().isBlank()) {
                double dur = req.synthesizeDurationSec() == null ? 6.0 : req.synthesizeDurationSec();
                temp = Files.createTempFile("afv-p3a-cue-", ".wav");
                signalHelper.synthesizeSoundscapeCueWav(req.synthesizePreset(), dur, temp);
                Phase2aManagedMediaHelper.ProbeSummary probe = mediaHelper.probeFile(temp);
                durationMs = (int) Math.round(probe.durationSec() * 1000.0);
                MediaResource ingested = mediaHelper.ingestGuide(
                        projectId, temp, "cue-" + code + ".wav", "audio/wav", "p3a-cue-synth", actor,
                        ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT, MediaKind.AUDIO);
                audioMediaId = ingested.id();
            } else {
                audioMediaId = ownership.verifyRequiredManagedMedia(projectId, req.audioMediaId(), "audioMediaId");
                provenance.requireFinal(audioMediaId);
                temp = mediaHelper.copyManagedMediaToTemp(projectId, audioMediaId, actor, "afv-p3a-cue-p-", ".aud");
                Phase2aManagedMediaHelper.ProbeSummary probe = mediaHelper.probeFile(temp);
                if (!probe.hasAudio()) {
                    throw SupervisionException.invalid("所选托管媒体不包含音轨");
                }
                durationMs = (int) Math.round(probe.durationSec() * 1000.0);
            }
        } catch (IOException ioEx) {
            throw new SupervisionException(500, "SOUNDSCAPE_CUE_FAILED",
                    "声景素材入库或合成失败: " + ioEx.getMessage(), Map.of());
        } finally {
            mediaHelper.deleteQuietly(temp);
        }

        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return tx.execute(status -> {
            LocalDateTime now = LocalDateTime.now();
            SoundscapeCueAssetEntity existing = cueMapper.selectForUpdate(projectId, code);
            if (existing == null) {
                SoundscapeCueAssetEntity created = SoundscapeCueAssetEntity.builder()
                        .projectId(projectId)
                        .cueCode(code)
                        .category(category)
                        .title(req.title().trim())
                        .moodTagsJson(json.write(sanitizeStrings(req.moodTags())))
                        .bpm(req.bpm())
                        .hitPointMs(Math.max(0, req.hitPointMs() == null ? 0 : req.hitPointMs()))
                        .audioMediaId(audioMediaId)
                        .durationMs(durationMs)
                        .version(0)
                        .updatedBy(actor.userId())
                        .createTime(now)
                        .updateTime(now)
                        .build();
                TransactionTemplate insertTx = new TransactionTemplate(transactionManager);
                insertTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
                insertTx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
                Integer inserted = insertTx.execute(insertStatus -> cueMapper.insertIgnoreIfAbsent(created));
                existing = cueMapper.selectForUpdate(projectId, code);
                if (existing == null) {
                    throw new SupervisionException(500, "SOUNDSCAPE_CUE_FAILED", "声景素材初始化失败: " + code, Map.of());
                }
                if (inserted != null && inserted > 0) {
                    return toCueView(existing);
                }
            }
            int currentVersion = orZero(existing.getVersion());
            if (req.expectedVersion() != null && !req.expectedVersion().equals(currentVersion)) {
                throw SupervisionException.versionConflict("soundscapeCue", existing.getId(),
                        req.expectedVersion(), currentVersion);
            }
            existing.setCategory(category);
            existing.setTitle(req.title().trim());
            existing.setMoodTagsJson(json.write(sanitizeStrings(req.moodTags())));
            existing.setBpm(req.bpm());
            existing.setHitPointMs(Math.max(0, req.hitPointMs() == null ? 0 : req.hitPointMs()));
            existing.setAudioMediaId(audioMediaId);
            existing.setDurationMs(durationMs);
            existing.setVersion(currentVersion + 1);
            existing.setUpdatedBy(actor.userId());
            existing.setUpdateTime(now);
            cueMapper.updateById(existing);
            return toCueView(existing);
        });
    }

    public List<SoundscapeCueView> searchSoundscapeCues(Long projectId, String category, String moodKeyword) {
        ownership.requireProjectId(projectId);
        var query = Wrappers.<SoundscapeCueAssetEntity>lambdaQuery()
                .eq(SoundscapeCueAssetEntity::getProjectId, projectId);
        if (category != null && !category.isBlank() && !"ALL".equalsIgnoreCase(category)) {
            query.eq(SoundscapeCueAssetEntity::getCategory,
                    normalizeEnum(category, VALID_CUE_CATEGORIES, "category"));
        }
        query.orderByDesc(SoundscapeCueAssetEntity::getUpdateTime);
        String kw = moodKeyword == null ? "" : moodKeyword.trim().toLowerCase(Locale.ROOT);
        return cueMapper.selectList(query).stream()
                .map(this::toCueView)
                .filter(cue -> kw.isEmpty()
                        || cue.title().toLowerCase(Locale.ROOT).contains(kw)
                        || cue.cueCode().toLowerCase(Locale.ROOT).contains(kw)
                        || cue.moodTags().stream().anyMatch(t -> t.toLowerCase(Locale.ROOT).contains(kw)))
                .toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public MixPlanView upsertEpisodeMixPlan(Long projectId, MixPlanUpsertRequest req, Long actorId) {
        ownership.requireProjectId(projectId);
        if (req == null || req.episodeId() == null || req.episodeId() <= 0) {
            throw SupervisionException.invalid("episodeId 必须为正整数");
        }
        ownership.verifyOptionalEpisodeOwnership(projectId, req.episodeId());
        TimelineManifestEntity manifest = ownership.verifyOptionalTimelineManifestOwnership(
                projectId, req.timelineManifestId());
        if (manifest != null && manifest.getEpisodeId() != null && !req.episodeId().equals(manifest.getEpisodeId())) {
            throw SupervisionException.invalid("timelineManifestId 与当前 episodeId 不匹配");
        }
        List<BgmSegment> bgmSegments = req.bgmSegments() == null ? List.of() : req.bgmSegments();
        for (BgmSegment seg : bgmSegments) {
            provenance.requireFinal(ownership.requireOwnedCue(projectId, seg.cueId()).getAudioMediaId());
            if (seg.endMs() <= seg.startMs() || seg.startMs() < 0) {
                throw SupervisionException.invalid("BGM 段落时间区间无效: startMs=" + seg.startMs() + ", endMs=" + seg.endMs());
            }
        }
        List<SfxEvent> sfxEvents = req.sfxEvents() == null ? List.of() : req.sfxEvents();
        for (SfxEvent evt : sfxEvents) {
            provenance.requireFinal(ownership.requireOwnedCue(projectId, evt.cueId()).getAudioMediaId());
            ownership.verifyOptionalShotOwnership(projectId, evt.shotId());
            if (evt.triggerMs() < 0) {
                throw SupervisionException.invalid("SFX 触发时间码 triggerMs 不能为负数");
            }
        }
        double duckDb = boundedDouble(req.duckingAttenuationDb(), -10.0, -30.0, -1.0, "duckingAttenuationDb");
        double targetLufs = boundedDouble(req.targetLufs(), -16.0, -24.0, -8.0, "targetLufs");
        String theme = req.subtitleTheme() == null || req.subtitleTheme().isBlank()
                ? "COMIC_CHARACTER_BADGE"
                : normalizeEnum(req.subtitleTheme(), VALID_SUBTITLE_THEMES, "subtitleTheme");
        int duckingEnabled = !Boolean.FALSE.equals(req.duckingEnabled()) ? 1 : 0;
        LocalDateTime now = LocalDateTime.now();

        SoundscapeEpisodeMixPlanEntity existing = mixPlanMapper.selectForUpdate(projectId, req.episodeId());
        if (existing == null) {
            SoundscapeEpisodeMixPlanEntity created = SoundscapeEpisodeMixPlanEntity.builder()
                    .projectId(projectId)
                    .episodeId(req.episodeId())
                    .timelineManifestId(req.timelineManifestId())
                    .bgmSegmentsJson(json.write(bgmSegments))
                    .sfxEventsJson(json.write(sfxEvents))
                    .duckingEnabled(duckingEnabled)
                    .duckingAttenuationDb(dec(duckDb, 2))
                    .targetLufs(dec(targetLufs, 2))
                    .subtitleTheme(theme)
                    .version(0)
                    .updatedBy(actorId)
                    .createTime(now)
                    .updateTime(now)
                    .build();
            try {
                mixPlanMapper.insert(created);
                return toMixPlanView(created);
            } catch (DuplicateKeyException raced) {
                existing = mixPlanMapper.selectForUpdate(projectId, req.episodeId());
                if (existing == null) {
                    throw raced;
                }
            }
        }
        int currentVersion = orZero(existing.getVersion());
        if (req.expectedVersion() != null && !req.expectedVersion().equals(currentVersion)) {
            throw SupervisionException.versionConflict("soundscapeMixPlan", existing.getId(),
                    req.expectedVersion(), currentVersion);
        }
        existing.setTimelineManifestId(req.timelineManifestId());
        existing.setBgmSegmentsJson(json.write(bgmSegments));
        existing.setSfxEventsJson(json.write(sfxEvents));
        existing.setDuckingEnabled(duckingEnabled);
        existing.setDuckingAttenuationDb(dec(duckDb, 2));
        existing.setTargetLufs(dec(targetLufs, 2));
        existing.setSubtitleTheme(theme);
        existing.setVersion(currentVersion + 1);
        existing.setUpdatedBy(actorId);
        existing.setUpdateTime(now);
        mixPlanMapper.updateById(existing);
        return toMixPlanView(existing);
    }

    public List<MixPlanView> listMixPlans(Long projectId, Long episodeId) {
        ownership.requireProjectId(projectId);
        var query = Wrappers.<SoundscapeEpisodeMixPlanEntity>lambdaQuery()
                .eq(SoundscapeEpisodeMixPlanEntity::getProjectId, projectId);
        if (episodeId != null) {
            ownership.verifyOptionalEpisodeOwnership(projectId, episodeId);
            query.eq(SoundscapeEpisodeMixPlanEntity::getEpisodeId, episodeId);
        }
        query.orderByDesc(SoundscapeEpisodeMixPlanEntity::getUpdateTime);
        return mixPlanMapper.selectList(query).stream().map(this::toMixPlanView).toList();
    }

    public List<MasteredEpisodeJobView> listMasterJobs(Long projectId, Long episodeId) {
        ownership.requireProjectId(projectId);
        var query = Wrappers.<MasteredEpisodeJobEntity>lambdaQuery()
                .eq(MasteredEpisodeJobEntity::getProjectId, projectId);
        if (episodeId != null) {
            ownership.verifyOptionalEpisodeOwnership(projectId, episodeId);
            query.eq(MasteredEpisodeJobEntity::getEpisodeId, episodeId);
        }
        query.orderByDesc(MasteredEpisodeJobEntity::getCreatedAt);
        return masterJobMapper.selectList(query).stream().map(this::toJobView).toList();
    }

    /**
     * 事务外真实 FFmpeg 整集母带成片渲染：
     * 画面序列拼接 + Java2D 漫剧角色名牌字幕 PNG overlay（零 drawtext）
     * + 人声优先平滑 BGM 闪避（Dialogue Ducking）+ adelay 毫秒卡点 SFX
     * + loudnorm -16 LUFS 母带标准化 + ebur128 真实响度二次实测。
     */
    public MasteredEpisodeJobView renderMasteredEpisode(Long projectId, MasterRenderRequest req,
                                                        CanvasActor actor, boolean humanAction) {
        MediaIoBoundary.requireOutsideTransaction();
        ownership.requireProjectId(projectId);
        if (req == null || req.episodeId() == null || req.episodeId() <= 0) {
            throw SupervisionException.invalid("episodeId 必须为正整数");
        }
        var frozen = delivery.master(projectId, req.episodeId());
        continuity.requireEpisodeContinuity(projectId, req.episodeId(), actor);
        var mixPlan = frozen.mix();
        if (req.mixPlanId() != null && (mixPlan == null || !req.mixPlanId().equals(mixPlan.getId()))) {
            throw SupervisionException.invalid("请选择本次已签署的混音方案");
        }
        boolean syncManifest = Boolean.TRUE.equals(req.syncToTimelineManifest());
        Long manifestId = mixPlan == null ? null : mixPlan.getTimelineManifestId();
        TimelineManifestEntity manifest = manifestId == null
                ? null : ownership.verifyOptionalTimelineManifestOwnership(projectId, manifestId);
        if (manifest != null && manifest.getEpisodeId() != null && !req.episodeId().equals(manifest.getEpisodeId())) {
            throw SupervisionException.invalid("timelineManifestId 与当前 episodeId 不匹配");
        }
        var principal = renders.submittingPrincipal(projectId, actor);
        var permit = syncManifest && manifest != null
                ? renderAuthorization.prepare(projectId, ownership.resolveEpisodeTargetKind(projectId, req.episodeId()),
                        req.episodeId(), principal, req.holderId(), req.overrideToken(), humanAction)
                : null;

        for (var shot : frozen.shots()) {
            if (shot.getDuration() == null || shot.getDuration().signum() <= 0) {
                throw SupervisionException.invalid("请为所有镜头设置有效时长");
            }
        }
        for (var cue : frozen.soundtrack().values()) {
            provenance.requireFinal(cue.getAudioMediaId());
        }
        var properties = projects.selectById(projectId).getProperties();
        String ratio = properties == null || properties.isBlank() ? null
                : json.read(properties, JsonNode.class).path("aspectRatio").textValue();
        boolean portrait = ratio != null ? "9:16".equals(ratio)
                : manifest != null ? manifest.getHeight() > manifest.getWidth()
                : req.height() != null && req.width() != null && req.height() > req.width();
        var input = new LocalRenderJobs.Input(actor, manifest == null ? null : manifest.getVersion(),
                null, frozen.ticket(), portrait, syncManifest, principal, permit);
        var job = MasteredEpisodeJobEntity.builder().projectId(projectId).episodeId(req.episodeId())
                .mixPlanId(mixPlan == null ? null : mixPlan.getId()).status("QUEUED").actorId(actor.userId())
                .requestJson(json.write(input)).createdAt(LocalDateTime.now()).build();
        masterJobMapper.insert(job);
        renders.submit(projectId, "MASTER", job.getId());
        return toJobView(job);
    }

    public void runMaster(LocalRenderJobs.Claim claim, LocalRenderJobs.Input input, MasteredEpisodeJobEntity queued) {
        long projectId = claim.project();
        var actor = input.actor();
        var frozen = delivery.master(projectId, queued.getEpisodeId());
        var ticket = frozen.ticket();
        if (!ticket.equals(input.ticket())) {
            throw new DeliverySnapshotService.Stale();
        }
        var mixPlan = frozen.mix();
        boolean syncManifest = input.sync();
        Long manifestId = mixPlan == null ? null : mixPlan.getTimelineManifestId();
        int width = input.portrait() ? 1080 : 1920;
        int height = input.portrait() ? 1920 : 1080;
        int fps = 24;
        boolean duckingEnabled = mixPlan == null || Integer.valueOf(1).equals(mixPlan.getDuckingEnabled());
        double duckAttenDb = mixPlan == null ? -10.0 : mixPlan.getDuckingAttenuationDb().doubleValue();
        double targetLufs = -16.0;
        String subtitleTheme = mixPlan == null ? "COMIC_CHARACTER_BADGE" : mixPlan.getSubtitleTheme();

        List<BgmSegment> bgmSegments = mixPlan == null ? List.of() : readBgmSegments(mixPlan.getBgmSegmentsJson());
        List<SfxEvent> sfxEvents = mixPlan == null ? List.of() : readSfxEvents(mixPlan.getSfxEventsJson());
        var cueMap = frozen.soundtrack();
        for (var cue : cueMap.values()) {
            provenance.requireFinal(cue.getAudioMediaId());
        }
        var shots = frozen.shots();
        var trackByShot = frozen.tracks();
        var charNames = frozen.names();

        List<ShotRenderSegment> segments = new ArrayList<>();
        double cursorSec = 0.0;
        int lipsyncChecked = 0;
        List<double[]> duckingWindows = new ArrayList<>();
        for (StoryboardItem shot : shots) {
            PerformanceDialogueTrackEntity track = trackByShot.get(shot.getId());
            if (track != null && track.getLipsyncAlignmentScore() != null) {
                lipsyncChecked++;
            }
            double dur = ShotFrames.of(shot.getDuration().doubleValue(), fps).frames() / (double) fps;
            String videoRef = extractMediaRefIfManaged(projectId, Phase2aManagedMediaHelper.shotVideoReference(shot));
            String imageRef = extractMediaRefIfManaged(projectId, firstNonBlank(shot.getFirstFrameImageUrl(), shot.getImageUrl()));
            String audioRef = track == null ? null : track.getDialogueAudioMediaId();
            provenance.requireFinal(videoRef == null ? imageRef : videoRef);
            provenance.requireFinal(audioRef);
            String speaker = track != null && track.getCharacterAssetId() != null
                    ? charNames.getOrDefault(track.getCharacterAssetId(), "角色")
                    : null;
            var clip = frozen.clips().stream().filter(c -> shot.getId().equals(c.shotId())).findFirst().orElse(null);
            String camera = clip == null ? shot.getCameraMovement() : clip.cameraPreset();
            String performance = track == null ? null : track.getDialogueText();
            String voice = frozen.voiceText().get(shot.getId());
            var captions = RenderSubtitles.resolve(shot.getId(), cursorSec, dur, clip == null ? null : clip.subtitleText(),
                    frozen.subtitles(), speaker, performance, shot.getDialogue(), voice);
            boolean spoken = firstNonBlank(performance, firstNonBlank(shot.getDialogue(), voice)) != null;
            segments.add(new ShotRenderSegment(
                    shot.getId(), captions, camera, spoken, videoRef, imageRef, audioRef, dur, cursorSec));
            if (audioRef != null && !audioRef.isBlank()) {
                int spStart = orZero(track.getSpeechStartMs());
                int spEnd = orZero(track.getSpeechEndMs());
                double winStart = cursorSec + spStart / 1000.0;
                double winEnd = spEnd > spStart
                        ? Math.min(cursorSec + dur, cursorSec + spEnd / 1000.0)
                        : cursorSec + dur;
                if (winEnd > winStart) {
                    duckingWindows.add(new double[]{winStart, winEnd});
                }
            }
            cursorSec += dur;
        }
        double totalDurationSec = cursorSec;

        List<Path> temps = new ArrayList<>();
        Path workDir = null;
        try {
            workDir = Files.createTempDirectory("afv-p3a-master-");
            List<Path> videoParts = new ArrayList<>();
            int cacheHits = 0;
            for (int i = 0; i < segments.size(); i++) {
                ShotRenderSegment seg = segments.get(i);
                Path partMp4 = workDir.resolve("part-" + i + ".mp4");
                if (renderNormalizedVideoPart(projectId, seg, i, width, height, fps, subtitleTheme, actor, workDir, partMp4, temps)) {
                    cacheHits++;
                }
                videoParts.add(partMp4);
            }
            Path concatList = workDir.resolve("concat.txt");
            StringBuilder concatBody = new StringBuilder();
            for (Path part : videoParts) {
                concatBody.append("file '").append(part.toAbsolutePath().toString().replace("'", "'\\''")).append("'\n");
            }
            Files.writeString(concatList, concatBody.toString());
            Path mergedVideo = workDir.resolve("merged-video.mp4");
            mediaHelper.runFfmpeg(List.of(
                    "-f", "concat", "-safe", "0", "-i", concatList.toAbsolutePath().toString(),
                    "-c", "copy", mergedVideo.toAbsolutePath().toString()), 90);

            // 各镜头对白或环境声已按整数帧对齐为无损双声道，整集只混一次。
            List<String> mixCmd = new ArrayList<>(List.of("-i", mergedVideo.toString()));
            int nextInputIdx = 1;
            List<String> filterParts = new ArrayList<>();
            List<String> mixLabels = new ArrayList<>();
            mixLabels.add("[0:a]");

            // BGM 轨（启用人声优先闪避包络）
            String duckExpr = buildDuckingVolumeExpression(duckingEnabled ? duckingWindows : List.of(), duckAttenDb);
            for (BgmSegment bgm : bgmSegments) {
                SoundscapeCueAssetEntity cue = cueMap.get(bgm.cueId());
                Path bgmFile = mediaHelper.copyManagedMediaToTemp(
                        projectId, cue.getAudioMediaId(), actor, "afv-p3a-mbgm-", ".aud");
                temps.add(bgmFile);
                mixCmd.add("-stream_loop");
                mixCmd.add("-1");
                mixCmd.add("-i");
                mixCmd.add(bgmFile.toAbsolutePath().toString());
                double startSec = bgm.startMs() / 1000.0;
                double durSec = Math.max(0.2, Math.min(totalDurationSec - startSec, (bgm.endMs() - bgm.startMs()) / 1000.0));
                if (durSec <= 0.1) {
                    nextInputIdx++;
                    continue;
                }
                double fadeInSec = Math.min(durSec / 3.0, Math.max(0.0, bgm.fadeInMs() / 1000.0));
                double fadeOutSec = Math.min(durSec / 3.0, Math.max(0.0, bgm.fadeOutMs() / 1000.0));
                String lbl = "bgm" + nextInputIdx;
                StringBuilder chain = new StringBuilder();
                chain.append(String.format(Locale.ROOT,
                        "[%d:a]aformat=sample_rates=48000:channel_layouts=stereo,atrim=0:%.3f,asetpts=PTS-STARTPTS,volume=%.2fdB",
                        nextInputIdx, durSec, bgm.baseGainDb()));
                if (fadeInSec > 0.01) {
                    chain.append(String.format(Locale.ROOT, ",afade=t=in:st=0:d=%.3f", fadeInSec));
                }
                if (fadeOutSec > 0.01) {
                    chain.append(String.format(Locale.ROOT, ",afade=t=out:st=%.3f:d=%.3f",
                            Math.max(0.0, durSec - fadeOutSec), fadeOutSec));
                }
                int delayMs = Math.max(0, bgm.startMs());
                chain.append(String.format(Locale.ROOT, ",adelay=%d|%d", delayMs, delayMs));
                if (duckingEnabled && !duckingWindows.isEmpty()) {
                    chain.append(",volume='").append(duckExpr).append("':eval=frame");
                }
                chain.append("[").append(lbl).append("]");
                filterParts.add(chain.toString());
                mixLabels.add("[" + lbl + "]");
                nextInputIdx++;
            }

            // SFX 卡点轨
            int sfxMixedCount = 0;
            for (SfxEvent sfx : sfxEvents) {
                SoundscapeCueAssetEntity cue = cueMap.get(sfx.cueId());
                Path sfxFile = mediaHelper.copyManagedMediaToTemp(
                        projectId, cue.getAudioMediaId(), actor, "afv-p3a-msfx-", ".aud");
                temps.add(sfxFile);
                mixCmd.add("-i");
                mixCmd.add(sfxFile.toAbsolutePath().toString());
                int effectiveDelay = Math.max(0, sfx.triggerMs() - orZero(cue.getHitPointMs()));
                String lbl = "sfx" + nextInputIdx;
                filterParts.add(String.format(Locale.ROOT,
                        "[%d:a]aformat=sample_rates=48000:channel_layouts=stereo,volume=%.2fdB,adelay=%d|%d[%s]",
                        nextInputIdx, sfx.gainDb(), effectiveDelay, effectiveDelay, lbl));
                mixLabels.add("[" + lbl + "]");
                sfxMixedCount++;
                nextInputIdx++;
            }

            // 总混音 + loudnorm -16 LUFS 母带标准化
            String loudnorm = String.format(Locale.ROOT,
                    "loudnorm=I=%.2f:TP=-2.0:LRA=11:linear=false", targetLufs);
            filterParts.add(String.join("", mixLabels)
                    + String.format(Locale.ROOT,
                    "amix=inputs=%d:duration=first:normalize=0:dropout_transition=0,%s,aresample=48000,aformat=channel_layouts=stereo[aout]",
                    mixLabels.size(), loudnorm));

            Path masteredMp4 = workDir.resolve("mastered-episode-" + queued.getEpisodeId() + ".mp4");
            var captions = segments.stream().map(ShotRenderSegment::captions).toList();
            RenderSubtitles.softTrack(mixCmd, captions, temps);
            mixCmd.add("-filter_complex");
            mixCmd.add(String.join(";", filterParts));
            mixCmd.add("-map");
            mixCmd.add("0:v");
            mixCmd.add("-map");
            mixCmd.add("[aout]");
            RenderSubtitles.mapTrack(mixCmd, nextInputIdx, captions);
            mixCmd.add("-c:v");
            mixCmd.add("copy");
            mixCmd.add("-c:a");
            mixCmd.add("aac");
            mixCmd.add("-ar");
            mixCmd.add("48000");
            mixCmd.add("-b:a");
            mixCmd.add("192k");
            mixCmd.add("-movflags");
            mixCmd.add("+faststart");

            mixCmd.add(masteredMp4.toAbsolutePath().toString());

            mediaHelper.runFfmpeg(mixCmd, 180);
            // 动态归一化遇到长静段和突发音效时可能偏离目标。按实测值校准后，仍需重新测量最终编码。
            var initial = signalHelper.measureLoudnessEbur128(masteredMp4);
            double gain = Math.min(targetLufs - initial.integratedLufs(), -1.5 - initial.truePeakDb());
            if (Math.abs(gain) > 0.3) {
                var calibrated = workDir.resolve("calibrated.mp4");
                mediaHelper.runFfmpeg(List.of("-i", masteredMp4.toString(), "-map", "0",
                        "-c:s", "copy", "-c:v", "copy", "-af",
                        String.format(Locale.ROOT, "volume=%.2fdB", gain), "-c:a", "aac", "-b:a", "192k",
                        "-movflags", "+faststart", calibrated.toString()), 180);
                Files.move(calibrated, masteredMp4, StandardCopyOption.REPLACE_EXISTING);
            }
            complianceVideo.finish(projectId, queued.getEpisodeId(), ticket, segments.stream()
                    .map(seg -> new ComplianceVideo.Segment(seg.videoMediaId() == null ? seg.imageMediaId()
                            : seg.videoMediaId(), seg.durationSec())).toList(), masteredMp4, () -> {
                    });

            int frames = segments.stream().mapToInt(s -> ShotFrames.of(s.durationSec(), fps).frames()).sum();
            var probe = mediaHelper.probeMaster(masteredMp4, frames);
            Phase3aMediaSignalHelper.LoudnessMeasurement loudness = signalHelper.measureLoudnessEbur128(masteredMp4);
            MediaResource ingested = mediaHelper.ingestGuide(
                    projectId, masteredMp4, "mastered-ep-" + queued.getEpisodeId() + ".mp4", "video/mp4",
                    "p3a-master-ep", actor,
                        ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT, MediaKind.VIDEO);

            int durationMs = (int) Math.round(probe.durationSec() * 1000.0);
            boolean lufsInRange = Math.abs(loudness.integratedLufs() - targetLufs) <= 1.0;
            boolean peakSafe = loudness.truePeakDb() <= -1.0;
            var quality = verifyDialogue(masteredMp4, segments);
            boolean qcPassed = quality == DeliveryQuality.PASS && probe.hasVideo() && probe.hasAudio() && lufsInRange && peakSafe
                    && HonestDeliveryHardGate.dimensions(probe.width(), probe.height())
                    && Integer.valueOf(48000).equals(probe.sampleRate()) && Integer.valueOf(2).equals(probe.channels());

            Map<String, Object> qcDetail = new LinkedHashMap<>();
            for (var key : List.of("cloudVideoDurationMs", "bTier25dDurationMs", "cloudVideoRatio", "bTier25dRatio")) {
                qcDetail.put(key, frozen.disclosure().required(key).numberValue());
            }
            var tracks = new LinkedHashMap<String, String>();
            frozen.disclosure().required("targets").forEach(t -> tracks.put(t.required("shotId").asText(),
                    t.required("renderTrackType").asText()));
            qcDetail.put("renderTrackType", tracks);
            qcDetail.put("dialogueQuality", quality.name());
            qcDetail.put("fps", fps);
            qcDetail.put("width", probe.width());
            qcDetail.put("height", probe.height());
            qcDetail.put("frames", frames);
            qcDetail.put("framesVerified", true);
            qcDetail.put("sampleRate", probe.sampleRate());
            qcDetail.put("channels", probe.channels());
            qcDetail.put("cacheHits", cacheHits);
            qcDetail.put("deliverySnapshot", ticket);
            qcDetail.put("masterMediaDigest", ingested.content().contentHash());
            qcDetail.put("hasVideo", probe.hasVideo());
            qcDetail.put("hasAudio", probe.hasAudio());
            qcDetail.put("targetLufs", targetLufs);
            qcDetail.put("measuredLufs", loudness.integratedLufs());
            qcDetail.put("measuredTruePeakDb", loudness.truePeakDb());
            qcDetail.put("duckingEnabled", duckingEnabled);
            qcDetail.put("duckingAttenuationDb", duckAttenDb);
            qcDetail.put("subtitleTheme", subtitleTheme);
            qcDetail.put("shotCount", segments.size());
            qcDetail.put("lufsInRange", lufsInRange);
            qcDetail.put("peakSafe", peakSafe);

            int finalSfxMixed = sfxMixedCount;
            int finalLipsyncChecked = lipsyncChecked;
            Long mixPlanIdFinal = mixPlan == null ? null : mixPlan.getId();
            TransactionTemplate tx = new TransactionTemplate(transactionManager);
            tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
            MasteredEpisodeJobView published = tx.execute(status -> {
                charges.lockDispatch();
                if (!delivery.validateArtifact(projectId, queued.getEpisodeId(), ticket, null, ingested.id())) {
                    return null;
                }
                String episodeTargetKind = ownership.resolveEpisodeTargetKind(projectId, queued.getEpisodeId());
                if (syncManifest && manifestId != null) {
                    renderAuthorization.confirm(projectId, episodeTargetKind, queued.getEpisodeId(), input.principal(), input.permit());
                    var current = timelineManifestMapper.selectForUpdateById(projectId, manifestId);
                    if (current == null || !input.version().equals(current.getVersion())) {
                        throw new DeliverySnapshotService.Stale();
                    }
                    current.setRoughCutMediaId(ingested.id());
                    current.setRoughCutStale(0);
                    current.setUpdatedBy(actor.userId());
                    current.setUpdateTime(LocalDateTime.now());
                    timelineManifestMapper.updateById(current);
                }
                MasteredEpisodeJobEntity job = MasteredEpisodeJobEntity.builder()
                        .projectId(projectId)
                        .episodeId(queued.getEpisodeId())
                        .mixPlanId(mixPlanIdFinal)
                        .masteredVideoMediaId(ingested.id())
                        .durationMs(durationMs)
                        .measuredLufs(dec(loudness.integratedLufs(), 2))
                        .measuredTruePeakDb(dec(loudness.truePeakDb(), 2))
                        .duckingWindowsCount(duckingWindows.size())
                        .sfxMixedCount(finalSfxMixed)
                        .lipsyncCheckedShots(finalLipsyncChecked)
                        .qcPassed(qcPassed ? 1 : 0)
                        .qcDetailJson(json.write(qcDetail))
                        .actorId(actor.userId())
                        .createdAt(LocalDateTime.now())
                        .build();
                job.setId(claim.id());
                job.setStatus("COMPLETED");
                renders.completed(claim, masterJobMapper.update(job, claim.fence()));
                if (eventOutboxService != null) {
                    Map<String, Object> payload = new LinkedHashMap<>();
                    payload.put("jobId", job.getId());
                    payload.put("episodeId", queued.getEpisodeId());
                    payload.put("mixPlanId", mixPlanIdFinal);
                    payload.put("masteredVideoMediaId", ingested.id());
                    payload.put("durationMs", durationMs);
                    payload.put("measuredLufs", loudness.integratedLufs());
                    payload.put("measuredTruePeakDb", loudness.truePeakDb());
                    payload.put("duckingWindowsCount", duckingWindows.size());
                    payload.put("sfxMixedCount", finalSfxMixed);
                    payload.put("lipsyncCheckedShots", finalLipsyncChecked);
                    payload.put("qcPassed", qcPassed);
                    eventOutboxService.publishEvent(
                            projectId,
                            null,
                            Phase2bEventTypes.EPISODE_MASTER_RENDERED,
                            episodeTargetKind,
                            queued.getEpisodeId(),
                            payload);
                }
                return toJobView(job);
            });
            if (published == null) {
                throw new DeliverySnapshotService.Stale();
            }
            return;
        } catch (IOException ioEx) {
            throw new SupervisionException(500, "MASTER_RENDER_FAILED",
                    "整集声景母带成片渲染失败: " + ioEx.getMessage(), Map.of());
        } finally {
            for (Path temp : temps) {
                mediaHelper.deleteQuietly(temp);
            }
            if (workDir != null) {
                try (var stream = Files.walk(workDir)) {
                    stream.sorted(Comparator.reverseOrder()).forEach(mediaHelper::deleteQuietly);
                } catch (IOException ignored) {
                    // 临时目录清理失败不影响主流程
                }
            }
        }
    }

    public String buildDuckingVolumeExpression(List<double[]> windows, double attenuationDb) {
        if (windows == null || windows.isEmpty()) {
            return "1.0";
        }
        double linear = Math.max(0.03, Math.min(0.95, Math.pow(10.0, attenuationDb / 20.0)));
        StringBuilder cond = new StringBuilder();
        for (int i = 0; i < windows.size(); i++) {
            if (i > 0) {
                cond.append("+");
            }
            double[] w = windows.get(i);
            cond.append(String.format(Locale.ROOT, "between(t,%.3f,%.3f)", w[0], w[1]));
        }
        return String.format(Locale.ROOT, "if(gt(%s,0),%.4f,1.0)", cond, linear);
    }

    private boolean renderNormalizedVideoPart(Long projectId, ShotRenderSegment seg, int index,
                                              int width, int height, int fps, String subtitleTheme,
                                              CanvasActor actor, Path workDir, Path output, List<Path> temps) throws IOException {
        int frames = ShotFrames.of(seg.durationSec(), fps).frames();
        var key = cache.key(projectId, seg.shotId(), seg.videoMediaId(), seg.audioMediaId(),
                seg.captions().lines(),
                Arrays.asList(width, height, fps, frames, 48000, 2, seg.camera(), seg.spoken(), subtitleTheme, index, "Noto Sans CJK SC"));
        if (cache.restore(key, actor, output)) {
            return true;
        }
        var source = mediaHelper.copyManagedMediaToTemp(projectId, seg.videoMediaId(), actor, "afv-src-", ".mp4");
        Path audio = null;
        try {
            var picture = workDir.resolve("picture-" + index + ".mp4");
            var cmd = new ArrayList<>(List.of("-xerror", "-threads", "2", "-i", source.toString()));
            String scale = String.format(Locale.ROOT,
                    "scale=%d:%d:force_original_aspect_ratio=decrease,pad=%d:%d:(ow-iw)/2:(oh-ih)/2",
                    width, height, width, height);
            boolean dialogue = seg.spoken();
            subtitles.picture(cmd, scale, seg.camera(), width, height, fps, seg.captions(), subtitleTheme, index, temps);
            cmd.addAll(List.of("-an", "-frames:v", Integer.toString(frames), "-c:v", "libx264", "-threads", "3",
                    "-preset", "ultrafast", "-pix_fmt", "yuv420p", picture.toString()));
            mediaHelper.runFfmpeg(cmd, 120);
            if (seg.audioMediaId() != null) {
                audio = mediaHelper.copyManagedMediaToTemp(projectId, seg.audioMediaId(), actor, "afv-dialogue-", ".aud");
            }
            var mux = new ArrayList<>(List.of("-xerror", "-i", picture.toString()));
            if (audio != null || mediaHelper.probeFile(source).hasAudio()) {
                mux.addAll(List.of("-i", (audio == null ? source : audio).toString()));
            } else if (!dialogue) {
                mux.addAll(List.of("-f", "lavfi", "-i", "anullsrc=r=48000:cl=stereo"));
            } else {
                throw HonestDeliveryHardGate.blocked();
            }
            int samples = Math.multiplyExact(frames, 48000 / fps);
            mux.addAll(List.of("-map", "0:v", "-map", "1:a:0", "-c:v", "copy", "-af",
                    "aresample=48000,aformat=channel_layouts=stereo,apad=whole_len=" + samples
                            + ",atrim=end_sample=" + samples + ",asetpts=PTS-STARTPTS",
                    "-c:a", "alac", "-movie_timescale", "48000", output.toString()));
            mediaHelper.runFfmpeg(mux, 90);
            mediaHelper.probeMaster(output, frames);
            if (dialogue && signalHelper.analyzeAudioRmsEnvelope(output).activeBinCount() == 0) {
                throw HonestDeliveryHardGate.blocked();
            }
            cache.save(key, actor, output);
            return false;
        } finally {
            mediaHelper.deleteQuietly(source);
            mediaHelper.deleteQuietly(audio);
        }
    }

    private void syncMouthGuardToPromptSpec(Long projectId, Long shotId, String mouthClause,
                                            Long actorId, LocalDateTime now) {
        PromptShotSpecEntity spec = promptSpecMapper.selectForUpdate(projectId, shotId);
        if (spec == null) {
            return;
        }
        String neg = spec.getStyleAndNegativeGuards();
        if (neg == null || !neg.contains(mouthClause)) {
            spec.setStyleAndNegativeGuards(neg == null || neg.isBlank()
                    ? mouthClause : neg + " | " + mouthClause);
            spec.setVersion(orZero(spec.getVersion()) + 1);
            spec.setUpdatedBy(actorId);
            spec.setUpdateTime(now);
            promptSpecMapper.updateById(spec);
        }
    }

    public String buildMouthGuardClause(String deliveryMode) {
        return switch (deliveryMode) {
            case "INNER_MONOLOGUE_OS", "OFF_SCREEN_VO" ->
                    "mouth remains closed, subtle eye and brow micro-acting only, no lip movement";
            case "NON_VERBAL_BREATH" ->
                    "expressive breathing and subtle chest rise, lips parted slightly only on inhale/exhale, no spoken lip-sync";
            default ->
                    "clear natural articulated lip movement synchronized with spoken dialogue cadence, stable jaw anatomy";
        };
    }

    private boolean isClosedMouthMode(String deliveryMode) {
        return "INNER_MONOLOGUE_OS".equals(deliveryMode) || "OFF_SCREEN_VO".equals(deliveryMode);
    }

    private String extractMediaRefIfManaged(Long projectId, String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        if (MediaReference.managed(trimmed)
                || trimmed.matches("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")) {
            return ownership.verifyOptionalManagedMedia(projectId, trimmed);
        }
        return null;
    }

    private DialogueTrackView toDialogueView(PerformanceDialogueTrackEntity e) {
        Map<String, Object> prosody = e.getProsodyMarkersJson() == null || e.getProsodyMarkersJson().isBlank()
                ? Map.of() : json.read(e.getProsodyMarkersJson(), MAP_TYPE);
        List<Double> bins = e.getEnvelopeBinsJson() == null || e.getEnvelopeBinsJson().isBlank()
                ? List.of() : json.read(e.getEnvelopeBinsJson(), DOUBLE_LIST);
        List<PerformanceIssue> issues = e.getLastIssuesJson() == null || e.getLastIssuesJson().isBlank()
                ? List.of() : json.read(e.getLastIssuesJson(), ISSUE_LIST);
        return new DialogueTrackView(
                e.getEvidenceGrade(), e.getMissingMandatoryChecksJson(),
                e.getId(),
                e.getProjectId(),
                e.getShotId(),
                e.getCharacterAssetId(),
                e.getDeliveryMode(),
                e.getDialogueText(),
                e.getEmotionStyle(),
                prosody == null ? Map.of() : prosody,
                orZero(e.getSpeechStartMs()),
                orZero(e.getSpeechEndMs()),
                bins == null ? List.of() : bins,
                e.getDialogueAudioMediaId(),
                e.getLipsyncVideoMediaId(),
                e.getLipsyncAlignmentScore(),
                e.getMouthGuardPromptClause(),
                Integer.valueOf(1).equals(e.getGatePassed()),
                issues == null ? List.of() : issues,
                orZero(e.getVersion()),
                e.getUpdateTime());
    }

    private SoundscapeCueView toCueView(SoundscapeCueAssetEntity e) {
        List<String> tags = e.getMoodTagsJson() == null || e.getMoodTagsJson().isBlank()
                ? List.of() : json.read(e.getMoodTagsJson(), STRING_LIST);
        return new SoundscapeCueView(
                e.getId(),
                e.getProjectId(),
                e.getCueCode(),
                e.getCategory(),
                e.getTitle(),
                tags == null ? List.of() : tags,
                e.getBpm(),
                orZero(e.getHitPointMs()),
                e.getAudioMediaId(),
                orZero(e.getDurationMs()),
                orZero(e.getVersion()),
                e.getUpdateTime());
    }

    private MixPlanView toMixPlanView(SoundscapeEpisodeMixPlanEntity e) {
        return new MixPlanView(
                e.getId(),
                e.getProjectId(),
                e.getEpisodeId(),
                e.getTimelineManifestId(),
                readBgmSegments(e.getBgmSegmentsJson()),
                readSfxEvents(e.getSfxEventsJson()),
                Integer.valueOf(1).equals(e.getDuckingEnabled()),
                e.getDuckingAttenuationDb() == null ? -10.0 : e.getDuckingAttenuationDb().doubleValue(),
                e.getTargetLufs() == null ? -16.0 : e.getTargetLufs().doubleValue(),
                e.getSubtitleTheme(),
                orZero(e.getVersion()),
                e.getUpdateTime());
    }

    private MasteredEpisodeJobView toJobView(MasteredEpisodeJobEntity e) {
        Map<String, Object> detail = e.getQcDetailJson() == null || e.getQcDetailJson().isBlank()
                ? Map.of() : json.read(e.getQcDetailJson(), MAP_TYPE);
        return new MasteredEpisodeJobView(
                e.getId(),
                e.getProjectId(),
                e.getEpisodeId(),
                e.getMixPlanId(),
                e.getMasteredVideoMediaId(),
                orZero(e.getDurationMs()),
                e.getMeasuredLufs() == null ? null : e.getMeasuredLufs().doubleValue(),
                e.getMeasuredTruePeakDb() == null ? null : e.getMeasuredTruePeakDb().doubleValue(),
                orZero(e.getDuckingWindowsCount()),
                orZero(e.getSfxMixedCount()),
                orZero(e.getLipsyncCheckedShots()),
                Integer.valueOf(1).equals(e.getQcPassed()),
                detail == null ? Map.of() : detail,
                e.getActorId(),
                e.getCreatedAt(), e.getId(), e.getStatus(), e.getErrorMessage());
    }

    private List<BgmSegment> readBgmSegments(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<BgmSegment> list = json.read(raw, BGM_SEGMENT_LIST);
        return list == null ? List.of() : list;
    }

    private List<SfxEvent> readSfxEvents(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<SfxEvent> list = json.read(raw, SFX_EVENT_LIST);
        return list == null ? List.of() : list;
    }

    private List<String> sanitizeStrings(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        Set<String> set = new LinkedHashSet<>();
        for (String s : raw) {
            if (s != null && !s.isBlank()) {
                set.add(s.trim());
            }
        }
        return new ArrayList<>(set);
    }

    private String normalizeEnum(String raw, Set<String> allowed, String field) {
        if (raw == null || raw.isBlank()) {
            throw SupervisionException.invalid(field + " 不能为空");
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (!allowed.contains(upper)) {
            throw SupervisionException.invalid(field + " 取值无效: " + raw);
        }
        return upper;
    }

    private String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) {
            return a;
        }
        if (b != null && !b.isBlank()) {
            return b;
        }
        return null;
    }

    private String trimOrNull(String raw) {
        return raw == null || raw.isBlank() ? null : raw.trim();
    }

    private double boundedDouble(Double val, double defaultVal, double min, double max, String field) {
        double v = val == null ? defaultVal : val;
        if (!Double.isFinite(v) || v < min || v > max) {
            throw SupervisionException.invalid(field + " 超出有效范围 [" + min + ", " + max + "]");
        }
        return v;
    }

    private int evenDimension(int raw, int min, int max) {
        int clamped = Math.max(min, Math.min(max, raw));
        return clamped % 2 == 0 ? clamped : clamped + 1;
    }

    private BigDecimal dec(double value, int scale) {
        return BigDecimal.valueOf(value).setScale(scale, RoundingMode.HALF_UP);
    }

    private int orZero(Integer value) {
        return value == null ? 0 : value;
    }
}

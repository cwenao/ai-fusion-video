package com.stonewu.fusion.service.supervision.phase2a;

import com.stonewu.fusion.service.supervision.HealthReviewBoundary;
import com.stonewu.fusion.service.supervision.RenderSubtitles;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.mapper.supervision.phase3a.PerformanceDialogueTrackMapper;
import com.stonewu.fusion.entity.supervision.phase3a.PerformanceDialogueTrackEntity;
import com.stonewu.fusion.service.supervision.phase3a.RenderSegmentCache;
import com.stonewu.fusion.entity.supervision.RenderSegment;
import com.stonewu.fusion.service.supervision.LocalRenderJobs;
import com.stonewu.fusion.entity.supervision.phase3b.ShotTierRoutingPlanEntity;
import com.stonewu.fusion.service.supervision.ShotFrames;
import com.stonewu.fusion.mapper.supervision.phase3b.ShotTierRoutingPlanMapper;
import com.stonewu.fusion.service.supervision.ComplianceLexicon;
import com.stonewu.fusion.service.supervision.DeliverySnapshotService;
import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.supervision.ArtifactPurpose;
import com.stonewu.fusion.service.supervision.ArtifactProvenance;
import com.stonewu.fusion.service.supervision.StoryboardMutationGateway;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.phase2a.ShotPlanContinuityLinkEntity;
import com.stonewu.fusion.entity.supervision.phase2a.TimelineManifestEntity;
import com.stonewu.fusion.entity.supervision.phase2a.TimelineRenderJobEntity;
import com.stonewu.fusion.entity.supervision.phase2a.VoiceCastBindingEntity;
import com.stonewu.fusion.entity.supervision.phase2a.VoiceDialogueAudioEntity;
import com.stonewu.fusion.mapper.asset.AssetMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.ShotPlanContinuityLinkMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.TimelineManifestMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.TimelineRenderJobMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.VoiceCastBindingMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.VoiceDialogueAudioMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.media.model.MediaResource;
import com.stonewu.fusion.service.supervision.DecisionInboxService;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.SupervisionRequestContext;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.TargetLeaseService;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bOwnershipValidator;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * 模块 2A-3：角色音色锚点、台词时长锁、2D Animatic 动态预演合成与声明式多轨粗剪时间线服务。
 * 严格遵循数据库与 I/O 边界：所有 FFmpeg / FFprobe 合成、抽帧、托管媒体读写均在事务外执行。
 */
@Service
public class AnimaticAndTimelineService {
    @Autowired
    private ComplianceLexicon lexicon;

    @Autowired
    private HealthReviewBoundary health;

    @Autowired
    private LocalRenderJobs renders;

    @Autowired
    private RenderSegmentCache cache;

    @Autowired
    private RenderSubtitles subtitles;

    @Autowired
    private PerformanceDialogueTrackMapper performances;

    @Autowired
    private ChargeLedgerService charges;

    @Autowired
    private DeliverySnapshotService delivery;

    @Autowired
    private ArtifactProvenance provenance;

    @Autowired
    private StoryboardMutationGateway gateway;

    private static final TypeReference<List<VideoClip>> VIDEO_CLIP_LIST = new TypeReference<>() {
    };
    private static final TypeReference<List<DialogueClip>> DIALOGUE_CLIP_LIST = new TypeReference<>() {
    };
    private static final TypeReference<List<BgmSfxClip>> BGM_CLIP_LIST = new TypeReference<>() {
    };
    private static final TypeReference<List<SubtitleCue>> SUBTITLE_CUE_LIST = new TypeReference<>() {
    };
    private static final TypeReference<List<TimecodeEntry>> TIMECODE_LIST = new TypeReference<>() {
    };

    @Autowired
    private ShotTierRoutingPlanMapper routes;

    private final VoiceCastBindingMapper voiceCastMapper;
    private final VoiceDialogueAudioMapper dialogueAudioMapper;
    private final TimelineManifestMapper manifestMapper;
    private final TimelineRenderJobMapper renderJobMapper;
    private final ShotPlanContinuityLinkMapper linkMapper;
    private final StoryboardItemMapper storyboardItemMapper;
    private final AssetMapper assetMapper;
    private final Phase2aManagedMediaHelper mediaHelper;
    private final StoryboardPacingPlannerService pacingPlanner;
    private final DecisionInboxService decisionInboxService;
    private final TargetLeaseService leaseService;
    private final TargetGovernanceService governanceService;
    private final Phase2bOwnershipValidator ownershipValidator;
    private final PlatformTransactionManager transactionManager;
    private final CanvasJson json;

    @Autowired
    public AnimaticAndTimelineService(
            VoiceCastBindingMapper voiceCastMapper,
            VoiceDialogueAudioMapper dialogueAudioMapper,
            TimelineManifestMapper manifestMapper,
            TimelineRenderJobMapper renderJobMapper,
            ShotPlanContinuityLinkMapper linkMapper,
            ObjectProvider<StoryboardItemMapper> storyboardItemMapperProvider,
            ObjectProvider<AssetMapper> assetMapperProvider,
            Phase2aManagedMediaHelper mediaHelper,
            StoryboardPacingPlannerService pacingPlanner,
            DecisionInboxService decisionInboxService,
            ObjectProvider<TargetLeaseService> leaseServiceProvider,
            ObjectProvider<TargetGovernanceService> governanceServiceProvider,
            ObjectProvider<Phase2bOwnershipValidator> ownershipValidatorProvider,
            PlatformTransactionManager transactionManager,
            CanvasJson json) {
        this.voiceCastMapper = voiceCastMapper;
        this.dialogueAudioMapper = dialogueAudioMapper;
        this.manifestMapper = manifestMapper;
        this.renderJobMapper = renderJobMapper;
        this.linkMapper = linkMapper;
        this.storyboardItemMapper = storyboardItemMapperProvider == null
                ? null : storyboardItemMapperProvider.getIfAvailable();
        this.assetMapper = assetMapperProvider == null ? null : assetMapperProvider.getIfAvailable();
        this.mediaHelper = mediaHelper;
        this.pacingPlanner = pacingPlanner;
        this.decisionInboxService = decisionInboxService;
        this.leaseService = leaseServiceProvider == null ? null : leaseServiceProvider.getIfAvailable();
        this.governanceService = governanceServiceProvider == null ? null : governanceServiceProvider.getIfAvailable();
        this.ownershipValidator = ownershipValidatorProvider == null ? null : ownershipValidatorProvider.getIfAvailable();
        this.transactionManager = transactionManager;
        this.json = json;
    }

    public DeliverySnapshotService.Ticket freezeDelivery(long project, long episode, Long run) {
        return delivery.freeze(project, episode, run, null);
    }

    public record VoiceCastUpsertRequest(
            Long characterAssetId,
            String voiceCode,
            String voiceName,
            Double speechRate,
            String defaultEmotion,
            String sampleMediaId,
            String notes,
            Integer expectedVersion) {
    }

    public record VoiceCastView(
            Long id,
            Long projectId,
            Long characterAssetId,
            String characterName,
            String voiceCode,
            String voiceName,
            double speechRate,
            String defaultEmotion,
            String sampleMediaId,
            String notes,
            int version,
            LocalDateTime updateTime) {
    }

    public record DialogueAudioBindRequest(
            Long episodeId,
            Long sceneId,
            Long shotId,
            Long characterAssetId,
            String voiceCode,
            String dialogueText,
            String audioMediaId,
            Boolean generateGuideTrack,
            Double guideDurationSec,
            Integer leadLagMs,
            Boolean syncShotDuration,
            Integer expectedVersion) {
    }

    public record DialogueAudioView(
            Long id,
            Long projectId,
            Long episodeId,
            Long sceneId,
            Long shotId,
            Long characterAssetId,
            String voiceCode,
            String dialogueText,
            String audioMediaId,
            boolean isGuideTrack,
            double measuredDurationSec,
            Integer sampleRate,
            Integer channels,
            int leadLagMs,
            int version,
            LocalDateTime updateTime) {
    }

    public record VideoClip(
            Long shotId,
            String shotNumber,
            Long sceneId,
            String mediaResourceId,
            String mediaKind,
            double trimInSec,
            double trimOutSec,
            double playbackRate,
            String cameraPreset,
            String transitionMode,
            String subtitleText) {
    }

    public record DialogueClip(
            Long shotId,
            String mediaResourceId,
            double timelineStartSec,
            int leadLagMs,
            double durationSec,
            double volume) {
    }

    public record BgmSfxClip(
            String clipType,
            String mediaResourceId,
            double timelineStartSec,
            double durationSec,
            double baseVolume,
            double duckingVolume) {
    }

    public record SubtitleCue(
            Long shotId,
            double startSec,
            double endSec,
            String text,
            String speaker) {
    }

    public record TimecodeEntry(
            int clipIndex,
            Long shotId,
            String shotNumber,
            Long sceneId,
            double startSec,
            double endSec,
            double durationSec,
            String transitionMode,
            String mediaResourceId) {
    }

    public record TimelineManifestUpsertRequest(
            Long episodeId,
            Long sceneId,
            String title,
            Integer fps,
            Integer width,
            Integer height,
            List<VideoClip> videoClips,
            List<DialogueClip> dialogueClips,
            List<BgmSfxClip> bgmSfxClips,
            List<SubtitleCue> subtitleCues,
            Integer expectedVersion) {
    }

    public record TimelineManifestView(
            Long id,
            Long projectId,
            Long episodeId,
            Long sceneId,
            String scopeKey,
            String title,
            int fps,
            int width,
            int height,
            List<VideoClip> videoClips,
            List<DialogueClip> dialogueClips,
            List<BgmSfxClip> bgmSfxClips,
            List<SubtitleCue> subtitleCues,
            String animaticMediaId,
            Long animaticDecisionId,
            boolean animaticApproved,
            String roughCutMediaId,
            boolean roughCutStale,
            double totalDurationSec,
            List<TimecodeEntry> timecodeMap,
            int version,
            LocalDateTime updateTime) {
    }

    public record AnimaticRenderRequest(
            Long manifestId,
            Long episodeId,
            Long sceneId,
            String title,
            Integer width,
            Integer height,
            Integer fps,
            Boolean submitMilestoneLock) {
    }

    public record AnimaticRenderResult(
            Long manifestId,
            Long renderJobId,
            String animaticMediaId,
            double totalDurationSec,
            int clipCount,
            List<TimecodeEntry> timecodeMap,
            Long animaticDecisionId,
            boolean animaticApproved, Integer targetVersion, String status) {
    }

    public record PreVideoReadinessView(
            Long projectId,
            Long manifestId,
            Long episodeId,
            Long sceneId,
            boolean animaticRendered,
            String animaticMediaId,
            Long animaticDecisionId,
            String decisionStatus,
            boolean animaticApproved) {
    }

    public record HotSwapResult(
            Long manifestId,
            Long episodeId,
            Long shotId,
            String previousMediaId,
            String newMediaId,
            boolean roughCutStale,
            int manifestVersion,
            TimelineManifestView manifest) {
    }

    public record L1TimelinePatchRequest(
            Long manifestId,
            Long episodeId,
            Long shotId,
            Long prescriptionId,
            Integer trimInDeltaMs,
            Integer trimOutDeltaMs,
            Double playbackSpeedRatio,
            Integer jlCutAudioBridgeMs,
            String subtitlePatch) {
    }

    public record L1TimelinePatchResult(
            Long manifestId,
            Long episodeId,
            Long shotId,
            Long prescriptionId,
            double appliedTrimInSec,
            double appliedTrimOutSec,
            double appliedPlaybackRate,
            int appliedJlCutLeadLagMs,
            boolean subtitleUpdated,
            boolean roughCutStale,
            int manifestVersion,
            TimelineManifestView manifest) {
    }

    public record RoughCutRenderRequest(
            Long manifestId,
            Long episodeId,
            Long sceneId) {
    }

    public record RoughCutRenderResult(
            Long manifestId,
            Long renderJobId,
            String roughCutMediaId,
            double totalDurationSec,
            int clipCount,
            List<TimecodeEntry> timecodeMap,
            boolean roughCutStale, String status) {
    }

    public record TimecodeResolution(
            Long manifestId,
            double queryTimecodeSec,
            boolean matched,
            Integer clipIndex,
            Long shotId,
            String shotNumber,
            Long sceneId,
            double clipStartSec,
            double clipEndSec,
            double relativeOffsetSec,
            String transitionMode,
            String mediaResourceId) {
    }

    // ==================== 1. 角色音色锚点 ====================

    @Transactional(rollbackFor = Exception.class)
    public VoiceCastView upsertVoiceCast(Long projectId, VoiceCastUpsertRequest req, Long actorId) {
        if (req == null || req.characterAssetId() == null || req.characterAssetId() <= 0) {
            throw SupervisionException.invalid("characterAssetId 必须为正整数");
        }
        String voiceCode = requireNonBlank(req.voiceCode(), "音色编码 voiceCode 不能为空");
        String voiceName = (req.voiceName() == null || req.voiceName().isBlank())
                ? voiceCode : req.voiceName().trim();
        verifyAssetInProject(projectId, req.characterAssetId());
        String sampleMediaId = null;
        if (req.sampleMediaId() != null && !req.sampleMediaId().isBlank()) {
            sampleMediaId = mediaHelper.normalizeAndVerifyProjectMedia(projectId, req.sampleMediaId());
        }
        double rate = req.speechRate() == null ? 1.0 : Math.max(0.5, Math.min(2.0, req.speechRate()));
        LocalDateTime now = LocalDateTime.now();

        VoiceCastBindingEntity existing = voiceCastMapper.selectForUpdate(projectId, req.characterAssetId());
        if (existing != null) {
            int currentVersion = existing.getVersion() == null ? 0 : existing.getVersion();
            if (req.expectedVersion() != null && !req.expectedVersion().equals(currentVersion)) {
                throw SupervisionException.versionConflict(
                        "voiceCast", existing.getId(), req.expectedVersion(), currentVersion);
            }
            existing.setVoiceCode(voiceCode);
            existing.setVoiceName(voiceName);
            existing.setSpeechRate(BigDecimal.valueOf(rate).setScale(2, RoundingMode.HALF_UP));
            existing.setDefaultEmotion(trimToNull(req.defaultEmotion()));
            existing.setSampleMediaId(sampleMediaId);
            existing.setNotes(trimToNull(req.notes()));
            existing.setVersion(currentVersion + 1);
            existing.setUpdatedBy(actorId);
            existing.setUpdateTime(now);
            voiceCastMapper.updateById(existing);
            return toVoiceCastView(existing);
        }

        VoiceCastBindingEntity created = VoiceCastBindingEntity.builder()
                .projectId(projectId)
                .characterAssetId(req.characterAssetId())
                .voiceCode(voiceCode)
                .voiceName(voiceName)
                .speechRate(BigDecimal.valueOf(rate).setScale(2, RoundingMode.HALF_UP))
                .defaultEmotion(trimToNull(req.defaultEmotion()))
                .sampleMediaId(sampleMediaId)
                .notes(trimToNull(req.notes()))
                .version(0)
                .updatedBy(actorId)
                .createTime(now)
                .updateTime(now)
                .build();
        try {
            voiceCastMapper.insert(created);
            return toVoiceCastView(created);
        } catch (DuplicateKeyException duplicate) {
            throw SupervisionException.versionConflict("voiceCast", req.characterAssetId(), 0, 1);
        }
    }

    public List<VoiceCastView> listVoiceCasts(Long projectId) {
        return voiceCastMapper.selectList(
                        Wrappers.<VoiceCastBindingEntity>lambdaQuery()
                                .eq(VoiceCastBindingEntity::getProjectId, projectId)
                                .orderByAsc(VoiceCastBindingEntity::getCharacterAssetId))
                .stream().map(this::toVoiceCastView).toList();
    }

    // ==================== 2. 分镜台词音频与 FFprobe 时长锁 ====================

    public DialogueAudioView bindDialogueAudio(Long projectId, DialogueAudioBindRequest req, CanvasActor actor) {
        return bindDialogueAudio(projectId, req, actor, false);
    }

    public DialogueAudioView bindDialogueAudio(Long projectId, DialogueAudioBindRequest req,
                                               CanvasActor actor, boolean humanAction) {
        MediaIoBoundary.requireOutsideTransaction();
        if (req == null || req.shotId() == null || req.shotId() <= 0) {
            throw SupervisionException.invalid("shotId 必须为正整数");
        }
        if (ownershipValidator != null) {
            ownershipValidator.verifyOptionalShotOwnership(projectId, req.shotId());
            ownershipValidator.verifyOptionalSceneOwnership(projectId, req.sceneId());
            ownershipValidator.verifyOptionalEpisodeOwnership(projectId, req.episodeId());
            ownershipValidator.verifyOptionalAssetOwnership(projectId, req.characterAssetId(), "角色资产");
        }
        // 事务外预先校验并发租约，避免跨 worker 冲突时浪费 FFmpeg/FFprobe I/O
        SupervisionRequestContext.Scope preCtx = SupervisionRequestContext.current();
        if (!preCtx.trustedSystemWriteback() && leaseService != null) {
            leaseService.requireWriteAllowed(projectId, TargetKinds.SHOT, req.shotId(), preCtx.holderId());
        }
        boolean generateGuide = Boolean.TRUE.equals(req.generateGuideTrack());
        if (!generateGuide && (req.audioMediaId() == null || req.audioMediaId().isBlank())) {
            throw SupervisionException.invalid("请提供同项目配音 audioMediaId，或设置 generateGuideTrack=true 生成导轨占位音");
        }

        Path tempAudio = null;
        try {
            String resolvedMediaId;
            if (generateGuide) {
                double targetDur = req.guideDurationSec() != null && req.guideDurationSec() > 0.2
                        ? Math.min(30.0, req.guideDurationSec())
                        : Math.max(1.2, pacingPlanner.estimateDialogueDurationSec(req.dialogueText()));
                tempAudio = Files.createTempFile("afv-guide-vo-", ".wav");
                mediaHelper.runFfmpeg(List.of(
                        "-f", "lavfi",
                        "-i", String.format(Locale.ROOT, "sine=frequency=440:sample_rate=44100:duration=%.3f", targetDur),
                        "-af", "volume=0.05",
                        "-ac", "1",
                        "-ar", "44100",
                        tempAudio.toAbsolutePath().toString()), 30);
                MediaResource guideRes = mediaHelper.ingestGuide(
                        projectId, tempAudio,
                        "dialogue-guide-shot-" + req.shotId() + ".wav",
                        "audio/wav", "p2a-vo-guide", actor, ArtifactPurpose.TABLE_READ_VOICE_SAMPLE,
                        MediaKind.AUDIO);
                resolvedMediaId = guideRes.id();
            } else {
                resolvedMediaId = mediaHelper.normalizeAndVerifyProjectMedia(projectId, req.audioMediaId());
                tempAudio = mediaHelper.copyManagedMediaToTemp(projectId, resolvedMediaId, actor, "afv-vo-probe-", ".audio");
            }

            Phase2aManagedMediaHelper.ProbeSummary probe = mediaHelper.probeFile(tempAudio);
            if (!probe.hasAudio() || probe.durationSec() <= 0.0) {
                throw SupervisionException.invalid("绑定的音频媒体不含有效音频流或时长为 0");
            }

            String finalMediaId = resolvedMediaId;
            return persistDialogueAudioTx(projectId, req, finalMediaId, generateGuide, probe, actor.userId(), humanAction);
        } catch (IOException ioError) {
            throw SupervisionException.invalid("台词音频探测或导轨生成失败: " + ioError.getMessage());
        } finally {
            mediaHelper.deleteQuietly(tempAudio);
        }
    }

    public List<DialogueAudioView> listDialogueAudios(Long projectId, Long sceneId) {
        if (sceneId != null && ownershipValidator != null) {
            ownershipValidator.verifyOptionalSceneOwnership(projectId, sceneId);
        }
        var query = Wrappers.<VoiceDialogueAudioEntity>lambdaQuery()
                .eq(VoiceDialogueAudioEntity::getProjectId, projectId);
        if (sceneId != null) {
            query.eq(VoiceDialogueAudioEntity::getSceneId, sceneId);
        }
        query.orderByAsc(VoiceDialogueAudioEntity::getSceneId).orderByAsc(VoiceDialogueAudioEntity::getShotId);
        return dialogueAudioMapper.selectList(query).stream().map(this::toDialogueAudioView).toList();
    }

    private DialogueAudioView persistDialogueAudioTx(Long projectId, DialogueAudioBindRequest req,
                                                     String audioMediaId, boolean isGuide,
                                                     Phase2aManagedMediaHelper.ProbeSummary probe,
                                                     Long actorId, boolean humanAction) {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return tx.execute(status -> {
            if (Boolean.TRUE.equals(req.syncShotDuration())) {
                gateway.lockContent(projectId, req.shotId());
            }
            requireShotWriteAuthorized(projectId, req.shotId(), humanAction);
            StoryboardItem shot = ownershipValidator != null
                    ? ownershipValidator.findOwnedShot(projectId, req.shotId())
                    : (storyboardItemMapper == null ? null : storyboardItemMapper.selectById(req.shotId()));
            Long epId = req.episodeId() != null ? req.episodeId() : (shot == null ? null : shot.getStoryboardEpisodeId());
            Long scId = req.sceneId() != null ? req.sceneId() : (shot == null ? null : shot.getStoryboardSceneId());

            String voiceCode = trimToNull(req.voiceCode());
            if (voiceCode == null && req.characterAssetId() != null) {
                VoiceCastBindingEntity cast = voiceCastMapper.selectOne(
                        Wrappers.<VoiceCastBindingEntity>lambdaQuery()
                                .eq(VoiceCastBindingEntity::getProjectId, projectId)
                                .eq(VoiceCastBindingEntity::getCharacterAssetId, req.characterAssetId())
                                .last("LIMIT 1"));
                if (cast != null) {
                    voiceCode = cast.getVoiceCode();
                }
            }
            int leadLagMs = req.leadLagMs() == null ? 0 : req.leadLagMs();
            BigDecimal measured = BigDecimal.valueOf(probe.durationSec()).setScale(3, RoundingMode.HALF_UP);
            LocalDateTime now = LocalDateTime.now();

            health.observe(projectId, req.dialogueText());
            VoiceDialogueAudioEntity existing = dialogueAudioMapper.selectForUpdate(projectId, req.shotId());
            VoiceDialogueAudioEntity saved;
            if (existing != null) {
                int currentVersion = existing.getVersion() == null ? 0 : existing.getVersion();
                if (req.expectedVersion() != null && !req.expectedVersion().equals(currentVersion)) {
                    throw SupervisionException.versionConflict(
                            "voiceDialogueAudio", existing.getId(), req.expectedVersion(), currentVersion);
                }
                existing.setEpisodeId(epId);
                existing.setSceneId(scId);
                existing.setCharacterAssetId(req.characterAssetId());
                existing.setVoiceCode(voiceCode);
                existing.setDialogueText(trimToNull(req.dialogueText()));
                existing.setAudioMediaId(audioMediaId);
                existing.setIsGuideTrack(isGuide ? 1 : 0);
                existing.setMeasuredDurationSec(measured);
                existing.setSampleRate(probe.sampleRate());
                existing.setChannels(probe.channels());
                existing.setLeadLagMs(leadLagMs);
                existing.setVersion(currentVersion + 1);
                existing.setUpdatedBy(actorId);
                existing.setUpdateTime(now);
                dialogueAudioMapper.updateById(existing);
                saved = existing;
            } else {
                VoiceDialogueAudioEntity created = VoiceDialogueAudioEntity.builder()
                        .projectId(projectId)
                        .episodeId(epId)
                        .sceneId(scId)
                        .shotId(req.shotId())
                        .characterAssetId(req.characterAssetId())
                        .voiceCode(voiceCode)
                        .dialogueText(trimToNull(req.dialogueText()))
                        .audioMediaId(audioMediaId)
                        .isGuideTrack(isGuide ? 1 : 0)
                        .measuredDurationSec(measured)
                        .sampleRate(probe.sampleRate())
                        .channels(probe.channels())
                        .leadLagMs(leadLagMs)
                        .version(0)
                        .updatedBy(actorId)
                        .createTime(now)
                        .updateTime(now)
                        .build();
                dialogueAudioMapper.insert(created);
                saved = created;
            }

            if (Boolean.TRUE.equals(req.syncShotDuration()) && shot != null && storyboardItemMapper != null) {
                Map<String, Object> patch = new LinkedHashMap<>();
                patch.put("duration", BigDecimal.valueOf(probe.durationSec()).setScale(2, RoundingMode.HALF_UP));
                if (req.dialogueText() != null && !req.dialogueText().isBlank()) {
                    patch.put("dialogue", req.dialogueText().trim());
                }
                gateway.revise(projectId, shot.getId(), shot.getVersion(), patch, actorId);
            }
            return toDialogueAudioView(saved);
        });
    }

    // ==================== 3. 声明式多轨时间线清单 ====================

    @Transactional(rollbackFor = Exception.class)
    public TimelineManifestView upsertTimelineManifest(Long projectId, TimelineManifestUpsertRequest req, Long actorId) {
        if (req == null || (req.episodeId() == null && req.sceneId() == null)) {
            throw SupervisionException.invalid("请至少指定 episodeId 或 sceneId 作为时间线作用域");
        }
        if (ownershipValidator != null) {
            ownershipValidator.verifyOptionalEpisodeOwnership(projectId, req.episodeId());
            ownershipValidator.verifyOptionalSceneOwnership(projectId, req.sceneId());
        }
        String scopeKey = buildScopeKey(req.episodeId(), req.sceneId());
        List<VideoClip> verifiedVideos = verifyVideoClips(projectId, req.videoClips());
        List<DialogueClip> verifiedDialogues = verifyDialogueClips(projectId, req.dialogueClips());
        List<BgmSfxClip> verifiedBgms = verifyBgmClips(projectId, req.bgmSfxClips());
        List<SubtitleCue> subtitles = req.subtitleCues() == null ? List.of() : req.subtitleCues();
        lexicon.require(projectId, "SUBTITLE", "PROJECT", projectId, subtitles);
        if (ownershipValidator != null) {
            for (SubtitleCue cue : subtitles) {
                if (cue != null && cue.shotId() != null) {
                    ownershipValidator.verifyOptionalShotOwnership(projectId, cue.shotId());
                }
            }
        }

        List<TimecodeEntry> timecodeMap = buildTimecodeMap(verifiedVideos);
        double totalDuration = timecodeMap.isEmpty() ? 0.0 : timecodeMap.getLast().endSec();

        int fps = req.fps() == null ? 24 : Math.max(12, Math.min(60, req.fps()));
        int width = req.width() == null ? 640 : Math.max(320, Math.min(1920, req.width()));
        int height = req.height() == null ? 360 : Math.max(180, Math.min(1080, req.height()));
        String title = (req.title() == null || req.title().isBlank())
                ? "时间线 " + scopeKey : req.title().trim();
        LocalDateTime now = LocalDateTime.now();

        health.observe(projectId, List.of(title, verifiedVideos, subtitles));
        TimelineManifestEntity existing = manifestMapper.selectForUpdateByScope(projectId, scopeKey);
        if (existing != null) {
            int currentVersion = existing.getVersion() == null ? 0 : existing.getVersion();
            if (req.expectedVersion() != null && !req.expectedVersion().equals(currentVersion)) {
                throw SupervisionException.versionConflict(
                        "timelineManifest", existing.getId(), req.expectedVersion(), currentVersion);
            }
            existing.setEpisodeId(req.episodeId());
            existing.setSceneId(req.sceneId());
            existing.setTitle(title);
            existing.setFps(fps);
            existing.setWidth(width);
            existing.setHeight(height);
            existing.setVideoClipsJson(json.write(verifiedVideos));
            existing.setDialogueClipsJson(json.write(verifiedDialogues));
            existing.setBgmSfxClipsJson(json.write(verifiedBgms));
            existing.setSubtitleCuesJson(json.write(subtitles));
            existing.setRoughCutStale(1);
            existing.setTotalDurationSec(BigDecimal.valueOf(totalDuration).setScale(3, RoundingMode.HALF_UP));
            existing.setTimecodeMapJson(json.write(timecodeMap));
            existing.setVersion(currentVersion + 1);
            existing.setUpdatedBy(actorId);
            existing.setUpdateTime(now);
            manifestMapper.updateById(existing);
            return toManifestView(existing);
        }

        TimelineManifestEntity created = TimelineManifestEntity.builder()
                .projectId(projectId)
                .episodeId(req.episodeId())
                .sceneId(req.sceneId())
                .scopeKey(scopeKey)
                .title(title)
                .fps(fps)
                .width(width)
                .height(height)
                .videoClipsJson(json.write(verifiedVideos))
                .dialogueClipsJson(json.write(verifiedDialogues))
                .bgmSfxClipsJson(json.write(verifiedBgms))
                .subtitleCuesJson(json.write(subtitles))
                .animaticApproved(0)
                .roughCutStale(1)
                .totalDurationSec(BigDecimal.valueOf(totalDuration).setScale(3, RoundingMode.HALF_UP))
                .timecodeMapJson(json.write(timecodeMap))
                .version(0)
                .updatedBy(actorId)
                .createTime(now)
                .updateTime(now)
                .build();
        try {
            manifestMapper.insert(created);
            return toManifestView(created);
        } catch (DuplicateKeyException duplicate) {
            throw SupervisionException.versionConflict("timelineManifest", 0L, 0, 1);
        }
    }

    public List<TimelineManifestView> listTimelineManifests(Long projectId, Long episodeId) {
        if (episodeId != null && ownershipValidator != null) {
            ownershipValidator.verifyOptionalEpisodeOwnership(projectId, episodeId);
        }
        var query = Wrappers.<TimelineManifestEntity>lambdaQuery()
                .eq(TimelineManifestEntity::getProjectId, projectId);
        if (episodeId != null) {
            query.eq(TimelineManifestEntity::getEpisodeId, episodeId);
        }
        query.orderByDesc(TimelineManifestEntity::getUpdateTime).orderByDesc(TimelineManifestEntity::getId);
        return manifestMapper.selectList(query).stream().map(this::toManifestView).toList();
    }

    public TimelineManifestView getTimelineManifest(Long projectId, Long manifestId) {
        TimelineManifestEntity entity = requireManifest(projectId, manifestId);
        return toManifestView(entity);
    }

    // ==================== 4. 2D Animatic 真实合成与里程碑锁稿 ====================

    public AnimaticRenderResult renderAnimatic(Long projectId, AnimaticRenderRequest req, CanvasActor actor) {
        MediaIoBoundary.requireOutsideTransaction();
        if (req == null) {
            throw SupervisionException.invalid("Animatic 合成请求不能为空");
        }
        TimelineManifestView manifest = resolveOrAutoBuildManifest(projectId, req, actor.userId());
        if (manifest.videoClips().isEmpty()) {
            throw SupervisionException.invalid("时间线中没有可合成的分镜片段");
        }

        var job = queue(projectId, manifest, actor, "ANIMATIC_2D", req);
        return new AnimaticRenderResult(manifest.id(), job, null, manifest.totalDurationSec(),
                manifest.videoClips().size(), manifest.timecodeMap(), null, false, manifest.version(), "QUEUED");
    }

    private Long queue(long projectId, TimelineManifestView manifest, CanvasActor actor, String kind,
                       AnimaticRenderRequest request) {
        var input = new LocalRenderJobs.Input(actor, manifest.version(), request, null, false, false,
                renders.submittingPrincipal(projectId, actor), null);
        var job = TimelineRenderJobEntity.builder().projectId(projectId).manifestId(manifest.id())
                .renderKind(kind).status("QUEUED").actorId(actor.userId()).requestJson(json.write(input))
                .clipCount(manifest.videoClips().size()).createTime(LocalDateTime.now()).build();
        renderJobMapper.insert(job);
        renders.submit(projectId, kind, job.getId());
        return job.getId();
    }

    public void runCut(LocalRenderJobs.Claim claim, LocalRenderJobs.Input input, long manifestId) {
        var manifest = getTimelineManifest(claim.project(), manifestId);
        if (manifest.version() != input.version()) {
            throw new DeliverySnapshotService.Stale();
        }
        if ("ANIMATIC_2D".equals(claim.kind())) {
            animatic(claim, manifest, input.animatic(), input.actor());
        } else {
            roughCut(claim, manifest, input.actor());
        }
    }

    private List<RenderSubtitles.Segment> captions(long project, TimelineManifestView manifest, List<TimecodeEntry> time) {
        var results = new ArrayList<RenderSubtitles.Segment>();
        for (int i = 0; i < time.size(); i++) {
            var clip = manifest.videoClips().get(i);
            var window = time.get(i);
            var segment = RenderSubtitles.resolve(clip.shotId(), window.startSec(), window.durationSec(),
                    clip.subtitleText(), manifest.subtitleCues(), null);
            if (segment.lines().isEmpty() && clip.shotId() != null) {
                var shot = ownershipValidator.findOwnedShot(project, clip.shotId());
                var performance = performances.selectOne(Wrappers.<PerformanceDialogueTrackEntity>lambdaQuery()
                        .eq(PerformanceDialogueTrackEntity::getProjectId, project)
                        .eq(PerformanceDialogueTrackEntity::getShotId, clip.shotId()));
                var audio = dialogueAudioMapper.selectOne(Wrappers.<VoiceDialogueAudioEntity>lambdaQuery()
                        .eq(VoiceDialogueAudioEntity::getProjectId, project)
                        .eq(VoiceDialogueAudioEntity::getShotId, clip.shotId()));
                segment = RenderSubtitles.resolve(clip.shotId(), window.startSec(), window.durationSec(), null,
                        List.of(), null, performance == null ? null : performance.getDialogueText(),
                        shot == null ? null : shot.getDialogue(), audio == null ? null : audio.getDialogueText());
            }
            results.add(segment);
        }
        return results;
    }

    private RenderSegment previewKey(LocalRenderJobs.Claim claim, VideoClip clip, int number,
                                     int width, int height, int fps, RenderSubtitles.Segment segment) {
        if (clip.shotId() == null || clip.mediaResourceId() == null) {
            return null;
        }
        return cache.key(claim.project(), clip.shotId(), clip.mediaResourceId(), null, segment.lines(),
                List.of(claim.kind(), number, width, height, fps, clip));
    }

    private AnimaticRenderResult animatic(LocalRenderJobs.Claim claim, TimelineManifestView manifest,
                                          AnimaticRenderRequest req, CanvasActor actor) {
        long projectId = claim.project();
        int width = req.width() == null ? manifest.width() : Math.max(320, Math.min(1280, req.width()));
        int height = req.height() == null ? manifest.height() : Math.max(180, Math.min(720, req.height()));
        int fps = req.fps() == null ? manifest.fps() : Math.max(12, Math.min(30, req.fps()));
        List<TimecodeEntry> timecodeMap = buildTimecodeMap(manifest.videoClips());
        var captions = captions(projectId, manifest, timecodeMap);

        List<Path> cleanup = new ArrayList<>();
        try {
            List<Path> clipSegments = new ArrayList<>();
            for (int i = 0; i < manifest.videoClips().size(); i++) {
                VideoClip clip = manifest.videoClips().get(i);
                double clipDur = computeClipDuration(clip);
                Path segMp4 = Files.createTempFile("afv-animatic-seg-" + i + "-", ".mp4");
                cleanup.add(segMp4);
                var key = previewKey(claim, clip, i, width, height, fps, captions.get(i));
                if (key != null && cache.restore(key, actor, segMp4)) {
                    clipSegments.add(segMp4);
                    continue;
                }
                Path baseImage = Files.createTempFile("afv-animatic-img-" + i + "-", ".png");
                cleanup.add(baseImage);

                BufferedImage sourceImg = loadClipVisualAsImage(projectId, clip, width, height, actor, cleanup);
                drawAnimaticOverlay(sourceImg, clip, i + 1);
                ImageIO.write(sourceImg, "png", baseImage.toFile());

                renderAnimaticSegment(baseImage, segMp4, clipDur, width, height, fps, clip.cameraPreset(), captions.get(i), cleanup);
                if (key != null) {
                    cache.save(key, actor, segMp4);
                }
                clipSegments.add(segMp4);
            }

            Path concatVideo = Files.createTempFile("afv-animatic-vid-", ".mp4");
            cleanup.add(concatVideo);
            concatSegments(clipSegments, concatVideo, cleanup);

            double totalDur = timecodeMap.getLast().endSec();
            Path finalMp4 = Files.createTempFile("afv-animatic-final-", ".mp4");
            cleanup.add(finalMp4);
            mixAudioTracksIntoVideo(projectId, concatVideo, finalMp4, totalDur,
                    manifest.dialogueClips(), manifest.bgmSfxClips(), captions, actor, cleanup);

            Phase2aManagedMediaHelper.ProbeSummary outProbe = mediaHelper.probeFile(finalMp4);
            double measuredTotal = outProbe.durationSec() > 0 ? outProbe.durationSec() : totalDur;

            MediaResource animaticMedia = mediaHelper.ingestGuide(
                    projectId, finalMp4,
                    "animatic-manifest-" + manifest.id() + ".mp4",
                    "video/mp4", "p2a-animatic", actor, ArtifactPurpose.PRE_PRODUCTION_GUIDE, MediaKind.VIDEO);

            return recordAnimaticRenderTx(claim, manifest.version(), projectId, manifest.id(), animaticMedia.id(),
                    measuredTotal, manifest.videoClips().size(), timecodeMap,
                    Boolean.TRUE.equals(req.submitMilestoneLock()), actor.userId());
        } catch (IOException ioError) {
            throw SupervisionException.invalid("2D Animatic 预演合成失败: " + ioError.getMessage());
        } finally {
            for (Path p : cleanup) {
                mediaHelper.deleteQuietly(p);
            }
        }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PreVideoReadinessView getPreVideoReadiness(Long projectId, Long episodeId, Long sceneId) {
        if (ownershipValidator != null) {
            ownershipValidator.verifyOptionalEpisodeOwnership(projectId, episodeId);
            ownershipValidator.verifyOptionalSceneOwnership(projectId, sceneId);
        }
        String scopeKey = buildScopeKey(episodeId, sceneId);
        TimelineManifestEntity manifest = manifestMapper.selectOne(
                Wrappers.<TimelineManifestEntity>lambdaQuery()
                        .eq(TimelineManifestEntity::getProjectId, projectId)
                        .eq(TimelineManifestEntity::getScopeKey, scopeKey)
                        .last("LIMIT 1"));
        if (manifest == null) {
            return new PreVideoReadinessView(projectId, null, episodeId, sceneId, false, null, null, null, false);
        }
        String decisionStatus = null;
        boolean approved = false;
        if (manifest.getAnimaticDecisionId() != null) {
            var decision = decisionInboxService.get(projectId, manifest.getAnimaticDecisionId());
            decisionStatus = decision.status();
            approved = decisionInboxService.approvedAnimatic(projectId, decision.id(),
                    manifest.getId(), manifest.getAnimaticMediaId());
        }
        return new PreVideoReadinessView(
                projectId,
                manifest.getId(),
                manifest.getEpisodeId(),
                manifest.getSceneId(),
                manifest.getAnimaticMediaId() != null && !manifest.getAnimaticMediaId().isBlank(),
                manifest.getAnimaticMediaId(),
                manifest.getAnimaticDecisionId(),
                decisionStatus,
                approved);
    }

    // ==================== 5. 单镜热替换（Hot-Swap） ====================

    @Transactional(rollbackFor = Exception.class)
    public HotSwapResult refreshShotMediaOnTimeline(Long projectId, Long episodeId, Long shotId,
                                                    String newMediaId, Integer expectedVersion, Long actorId) {
        return refreshShotMediaOnTimeline(projectId, episodeId, shotId, newMediaId, expectedVersion, actorId, false);
    }

    @Transactional(rollbackFor = Exception.class)
    public HotSwapResult refreshShotMediaOnTimeline(Long projectId, Long episodeId, Long shotId,
                                                    String newMediaId, Integer expectedVersion,
                                                    Long actorId, boolean humanAction) {
        if (shotId == null || shotId <= 0) {
            throw SupervisionException.invalid("shotId 必须为正整数");
        }
        if (ownershipValidator != null) {
            ownershipValidator.verifyOptionalEpisodeOwnership(projectId, episodeId);
            ownershipValidator.verifyOptionalShotOwnership(projectId, shotId);
        }
        requireShotWriteAuthorized(projectId, shotId, humanAction);
        String verifiedMediaId = mediaHelper.normalizeAndVerifyProjectMedia(projectId, newMediaId);
        provenance.requireFinal(verifiedMediaId);

        List<TimelineManifestEntity> candidates = manifestMapper.selectList(
                Wrappers.<TimelineManifestEntity>lambdaQuery()
                        .eq(TimelineManifestEntity::getProjectId, projectId)
                        .eq(episodeId != null, TimelineManifestEntity::getEpisodeId, episodeId)
                        .orderByDesc(TimelineManifestEntity::getUpdateTime));

        TimelineManifestEntity target = null;
        for (TimelineManifestEntity m : candidates) {
            List<VideoClip> clips = readVideoClips(m);
            if (clips.stream().anyMatch(c -> Objects.equals(c.shotId(), shotId))) {
                target = manifestMapper.selectForUpdateById(projectId, m.getId());
                break;
            }
        }
        if (target == null) {
            throw SupervisionException.notFound("未找到包含镜头 #" + shotId + " 的时间线清单");
        }
        int currentVersion = target.getVersion() == null ? 0 : target.getVersion();
        if (expectedVersion != null && !expectedVersion.equals(currentVersion)) {
            throw SupervisionException.versionConflict(
                    "timelineManifest", target.getId(), expectedVersion, currentVersion);
        }

        List<VideoClip> clips = readVideoClips(target);
        String previousMediaId = null;
        List<VideoClip> updatedClips = new ArrayList<>(clips.size());
        for (VideoClip c : clips) {
            if (Objects.equals(c.shotId(), shotId)) {
                previousMediaId = c.mediaResourceId();
                updatedClips.add(new VideoClip(
                        c.shotId(), c.shotNumber(), c.sceneId(),
                        verifiedMediaId, "VIDEO",
                        c.trimInSec(), c.trimOutSec(), c.playbackRate(),
                        c.cameraPreset(), c.transitionMode(), c.subtitleText()));
            } else {
                updatedClips.add(c);
            }
        }

        List<TimecodeEntry> updatedMap = buildTimecodeMap(updatedClips);
        double totalDur = updatedMap.isEmpty() ? 0.0 : updatedMap.getLast().endSec();

        target.setVideoClipsJson(json.write(updatedClips));
        target.setTimecodeMapJson(json.write(updatedMap));
        target.setTotalDurationSec(BigDecimal.valueOf(totalDur).setScale(3, RoundingMode.HALF_UP));
        target.setRoughCutStale(1);
        target.setVersion(currentVersion + 1);
        target.setUpdatedBy(actorId);
        target.setUpdateTime(LocalDateTime.now());
        manifestMapper.updateById(target);

        TimelineManifestView view = toManifestView(target);
        return new HotSwapResult(
                target.getId(),
                target.getEpisodeId(),
                shotId,
                previousMediaId,
                verifiedMediaId,
                true,
                view.version(),
                view);
    }

    /**
     * 跨阶段闭环 C：直接将 Phase 2B L1 微创返修处方（裁剪入出点、倍速、J/L-Cut 音频桥接、字幕修订）
     * 应用至声明式多轨粗剪时间线清单并标记 roughCutStale=true，零视频算力消除切点割裂与拖沓。
     */
    @Transactional(rollbackFor = Exception.class)
    public L1TimelinePatchResult applyL1SurgicalPatch(Long projectId, L1TimelinePatchRequest req, Long actorId) {
        return applyL1SurgicalPatch(projectId, req, actorId, false);
    }

    @Transactional(rollbackFor = Exception.class)
    public L1TimelinePatchResult applyL1SurgicalPatch(Long projectId, L1TimelinePatchRequest req,
                                                      Long actorId, boolean humanAction) {
        if (req == null || req.shotId() == null || req.shotId() <= 0) {
            throw SupervisionException.invalid("应用 L1 时间线微调必须提供正整数 shotId");
        }
        if (ownershipValidator != null) {
            ownershipValidator.verifyOptionalEpisodeOwnership(projectId, req.episodeId());
            ownershipValidator.verifyOptionalShotOwnership(projectId, req.shotId());
        }
        requireShotWriteAuthorized(projectId, req.shotId(), humanAction);
        TimelineManifestEntity target = findAndLockManifestForShot(
                projectId, req.manifestId(), req.episodeId(), req.shotId());
        if (target == null) {
            throw SupervisionException.notFound("未找到包含镜头 #" + req.shotId() + " 的声明式时间线清单");
        }
        return applyL1PatchOnLockedManifest(target, req, actorId);
    }

    /**
     * 查找包含指定镜头的最新时间线清单并在存在时应用 L1 微创补丁；若项目尚未建立包含该镜头的时间线则返回 null。
     */
    @Transactional(rollbackFor = Exception.class)
    public L1TimelinePatchResult applyL1SurgicalPatchIfManifestPresent(Long projectId,
                                                                       L1TimelinePatchRequest req,
                                                                       Long actorId) {
        return applyL1SurgicalPatchIfManifestPresent(projectId, req, actorId, false);
    }

    @Transactional(rollbackFor = Exception.class)
    public L1TimelinePatchResult applyL1SurgicalPatchIfManifestPresent(Long projectId,
                                                                       L1TimelinePatchRequest req,
                                                                       Long actorId,
                                                                       boolean humanAction) {
        if (req == null || req.shotId() == null || req.shotId() <= 0) {
            return null;
        }
        if (ownershipValidator != null) {
            ownershipValidator.verifyOptionalEpisodeOwnership(projectId, req.episodeId());
            ownershipValidator.verifyOptionalShotOwnership(projectId, req.shotId());
        }
        TimelineManifestEntity target = findAndLockManifestForShot(
                projectId, req.manifestId(), req.episodeId(), req.shotId());
        if (target == null) {
            return null;
        }
        requireShotWriteAuthorized(projectId, req.shotId(), humanAction);
        return applyL1PatchOnLockedManifest(target, req, actorId);
    }

    private TimelineManifestEntity findAndLockManifestForShot(Long projectId, Long manifestId,
                                                              Long episodeId, Long shotId) {
        if (manifestId != null) {
            requireManifest(projectId, manifestId);
            TimelineManifestEntity locked = manifestMapper.selectForUpdateById(projectId, manifestId);
            if (locked == null) {
                throw SupervisionException.notFound("时间线清单 #" + manifestId + " 不存在");
            }
            List<VideoClip> clips = readVideoClips(locked);
            if (clips.stream().noneMatch(c -> Objects.equals(c.shotId(), shotId))) {
                throw SupervisionException.invalid("时间线清单 #" + manifestId + " 不包含镜头 #" + shotId);
            }
            return locked;
        }
        List<TimelineManifestEntity> candidates = manifestMapper.selectList(
                Wrappers.<TimelineManifestEntity>lambdaQuery()
                        .eq(TimelineManifestEntity::getProjectId, projectId)
                        .eq(episodeId != null, TimelineManifestEntity::getEpisodeId, episodeId)
                        .orderByDesc(TimelineManifestEntity::getUpdateTime)
                        .orderByDesc(TimelineManifestEntity::getId));
        for (TimelineManifestEntity candidate : candidates) {
            List<VideoClip> clips = readVideoClips(candidate);
            if (clips.stream().anyMatch(c -> Objects.equals(c.shotId(), shotId))) {
                return manifestMapper.selectForUpdateById(projectId, candidate.getId());
            }
        }
        return null;
    }

    private L1TimelinePatchResult applyL1PatchOnLockedManifest(TimelineManifestEntity target,
                                                               L1TimelinePatchRequest req,
                                                               Long actorId) {
        int currentVersion = target.getVersion() == null ? 0 : target.getVersion();
        int trimInDeltaMs = req.trimInDeltaMs() == null ? 0 : req.trimInDeltaMs();
        int trimOutDeltaMs = req.trimOutDeltaMs() == null ? 0 : req.trimOutDeltaMs();
        double speedRatio = (req.playbackSpeedRatio() == null || req.playbackSpeedRatio() <= 0)
                ? 1.0 : Math.max(0.25, Math.min(4.0, req.playbackSpeedRatio()));
        int jlCutBridgeMs = req.jlCutAudioBridgeMs() == null ? 0 : req.jlCutAudioBridgeMs();
        String subtitlePatch = trimToNull(req.subtitlePatch());

        List<VideoClip> clips = readVideoClips(target);
        List<VideoClip> updatedClips = new ArrayList<>(clips.size());
        double appliedTrimIn = 0.0;
        double appliedTrimOut = 0.0;
        double appliedRate = 1.0;

        for (VideoClip c : clips) {
            if (Objects.equals(c.shotId(), req.shotId())) {
                double baseIn = Math.max(0.0, c.trimInSec());
                double baseOut = c.trimOutSec() > baseIn ? c.trimOutSec() : baseIn + computeClipDuration(c);
                double nextIn = round3(Math.max(0.0, baseIn + trimInDeltaMs / 1000.0));
                double nextOut = round3(Math.max(nextIn + 0.5, baseOut + trimOutDeltaMs / 1000.0));
                double nextRate = round3(speedRatio);
                String nextTransition = jlCutBridgeMs != 0
                        ? StoryboardPacingPlannerService.MODE_AUDIO_JL
                        : c.transitionMode();
                String nextSubtitle = subtitlePatch != null ? subtitlePatch : c.subtitleText();
                appliedTrimIn = nextIn;
                appliedTrimOut = nextOut;
                appliedRate = nextRate;
                updatedClips.add(new VideoClip(
                        c.shotId(), c.shotNumber(), c.sceneId(),
                        c.mediaResourceId(), c.mediaKind(),
                        nextIn, nextOut, nextRate,
                        c.cameraPreset(), nextTransition, nextSubtitle));
            } else {
                updatedClips.add(c);
            }
        }

        List<TimecodeEntry> updatedMap = buildTimecodeMap(updatedClips);
        double totalDur = updatedMap.isEmpty() ? 0.0 : updatedMap.getLast().endSec();

        // 同步更新对白轨 J/L-Cut 桥接偏移（负值为 J-Cut 声先画后预入）
        List<DialogueClip> dialogues = (target.getDialogueClipsJson() == null || target.getDialogueClipsJson().isBlank())
                ? List.of() : json.read(target.getDialogueClipsJson(), DIALOGUE_CLIP_LIST);
        int appliedLeadLagMs = 0;
        List<DialogueClip> updatedDialogues = new ArrayList<>(dialogues.size());
        if (jlCutBridgeMs != 0) {
            appliedLeadLagMs = -Math.abs(jlCutBridgeMs);
        }
        for (DialogueClip d : dialogues) {
            if (jlCutBridgeMs != 0 && Objects.equals(d.shotId(), req.shotId())) {
                updatedDialogues.add(new DialogueClip(
                        d.shotId(), d.mediaResourceId(), d.timelineStartSec(),
                        appliedLeadLagMs, d.durationSec(), d.volume()));
            } else {
                updatedDialogues.add(d);
            }
        }

        // 同步更新字幕轨
        List<SubtitleCue> cues = (target.getSubtitleCuesJson() == null || target.getSubtitleCuesJson().isBlank())
                ? List.of() : json.read(target.getSubtitleCuesJson(), SUBTITLE_CUE_LIST);
        boolean subtitleUpdated = false;
        List<SubtitleCue> updatedCues = new ArrayList<>(cues.size());
        if (subtitlePatch != null) {
            boolean matchedCue = false;
            for (SubtitleCue cue : cues) {
                if (Objects.equals(cue.shotId(), req.shotId())) {
                    updatedCues.add(new SubtitleCue(
                            cue.shotId(), cue.startSec(), cue.endSec(), subtitlePatch, cue.speaker()));
                    matchedCue = true;
                    subtitleUpdated = true;
                } else {
                    updatedCues.add(cue);
                }
            }
            if (!matchedCue) {
                TimecodeEntry shotWindow = updatedMap.stream()
                        .filter(entry -> Objects.equals(entry.shotId(), req.shotId()))
                        .findFirst()
                        .orElse(null);
                if (shotWindow != null) {
                    updatedCues.add(new SubtitleCue(
                            req.shotId(), shotWindow.startSec(), shotWindow.endSec(), subtitlePatch, null));
                    subtitleUpdated = true;
                }
            }
        } else {
            updatedCues.addAll(cues);
        }

        health.observe(target.getProjectId(), subtitlePatch);
        target.setVideoClipsJson(json.write(updatedClips));
        target.setDialogueClipsJson(json.write(updatedDialogues));
        target.setSubtitleCuesJson(json.write(updatedCues));
        target.setTimecodeMapJson(json.write(updatedMap));
        target.setTotalDurationSec(BigDecimal.valueOf(totalDur).setScale(3, RoundingMode.HALF_UP));
        target.setRoughCutStale(1);
        target.setVersion(currentVersion + 1);
        target.setUpdatedBy(actorId);
        target.setUpdateTime(LocalDateTime.now());
        manifestMapper.updateById(target);

        TimelineManifestView view = toManifestView(target);
        return new L1TimelinePatchResult(
                target.getId(),
                target.getEpisodeId(),
                req.shotId(),
                req.prescriptionId(),
                appliedTrimIn,
                appliedTrimOut,
                appliedRate,
                appliedLeadLagMs,
                subtitleUpdated,
                true,
                view.version(),
                view);
    }

    // ==================== 6. 多轨粗剪真实 FFmpeg 渲染与时间码反查 ====================

    public RoughCutRenderResult renderRoughCut(Long projectId, RoughCutRenderRequest req, CanvasActor actor) {
        MediaIoBoundary.requireOutsideTransaction();
        if (req == null) {
            throw SupervisionException.invalid("粗剪渲染请求不能为空");
        }
        TimelineManifestEntity entity = resolveManifestForRender(projectId, req.manifestId(), req.episodeId(), req.sceneId());
        TimelineManifestView manifest = toManifestView(entity);
        if (manifest.videoClips().isEmpty()) {
            throw SupervisionException.invalid("时间线视频轨为空，无法渲染粗剪");
        }

        manifest.videoClips().forEach(clip -> provenance.requireFinal(clip.mediaResourceId()));
        manifest.dialogueClips().forEach(clip -> provenance.requireFinal(clip.mediaResourceId()));
        manifest.bgmSfxClips().forEach(clip -> provenance.requireFinal(clip.mediaResourceId()));
        var job = queue(projectId, manifest, actor, "ROUGH_CUT", null);
        return new RoughCutRenderResult(manifest.id(), job, null, manifest.totalDurationSec(),
                manifest.videoClips().size(), manifest.timecodeMap(), true, "QUEUED");
    }

    private RoughCutRenderResult roughCut(LocalRenderJobs.Claim claim, TimelineManifestView manifest, CanvasActor actor) {
        long projectId = claim.project();
        int width = manifest.width();
        int height = manifest.height();
        int fps = manifest.fps();
        List<TimecodeEntry> timecodeMap = buildTimecodeMap(manifest.videoClips());
        var captions = captions(projectId, manifest, timecodeMap);
        double totalDur = timecodeMap.getLast().endSec();

        List<Path> cleanup = new ArrayList<>();
        try {
            List<Path> segments = new ArrayList<>();
            for (int i = 0; i < manifest.videoClips().size(); i++) {
                VideoClip clip = manifest.videoClips().get(i);
                double clipDur = computeClipDuration(clip);
                Path segOut = Files.createTempFile("afv-rc-seg-" + i + "-", ".mp4");
                cleanup.add(segOut);
                var key = previewKey(claim, clip, i, width, height, fps, captions.get(i));
                if (key != null && cache.restore(key, actor, segOut)) {
                    segments.add(segOut);
                    continue;
                }

                if (clip.mediaResourceId() != null && !clip.mediaResourceId().isBlank()) {
                    Path src = mediaHelper.copyManagedMediaToTemp(
                            projectId, clip.mediaResourceId(), actor, "afv-rc-src-" + i + "-", ".media");
                    cleanup.add(src);
                    Phase2aManagedMediaHelper.ProbeSummary probe = mediaHelper.probeFile(src);
                    if (probe.hasVideo() && probe.durationSec() > 0.25 && !"IMAGE".equalsIgnoreCase(clip.mediaKind())) {
                        double trimIn = Math.max(0.0, clip.trimInSec());
                        double rate = clip.playbackRate() > 0.2 ? clip.playbackRate() : 1.0;
                        String geometry = String.format(Locale.ROOT,
                                "setpts=(PTS-STARTPTS)/%.3f,scale=%d:%d:force_original_aspect_ratio=decrease,"
                                        + "pad=%d:%d:(ow-iw)/2:(oh-ih)/2", rate, width, height, width, height);
                        var args = new ArrayList<>(List.of("-ss", String.format(Locale.ROOT, "%.3f", trimIn),
                                "-i", src.toAbsolutePath().toString()));
                        subtitles.picture(args, geometry, clip.cameraPreset(), width, height, fps, captions.get(i),
                                "CINEMATIC_CLEAN", i, cleanup);
                        args.addAll(List.of("-frames:v", Integer.toString(ShotFrames.of(clipDur, fps).frames()),
                                "-an", "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p",
                                segOut.toAbsolutePath().toString()));
                        mediaHelper.runFfmpeg(args, 60);
                    } else {
                        BufferedImage img = loadClipVisualAsImage(projectId, clip, width, height, actor, cleanup);
                        Path png = Files.createTempFile("afv-rc-img-" + i + "-", ".png");
                        cleanup.add(png);
                        ImageIO.write(img, "png", png.toFile());
                        renderAnimaticSegment(png, segOut, clipDur, width, height, fps, clip.cameraPreset(), captions.get(i), cleanup);
                    }
                } else {
                    BufferedImage slate = createSlateImage(width, height, clip);
                    Path png = Files.createTempFile("afv-rc-slate-" + i + "-", ".png");
                    cleanup.add(png);
                    ImageIO.write(slate, "png", png.toFile());
                    renderAnimaticSegment(png, segOut, clipDur, width, height, fps, "STATIC", captions.get(i), cleanup);
                }
                if (key != null) {
                    cache.save(key, actor, segOut);
                }
                segments.add(segOut);
            }

            Path concatVideo = Files.createTempFile("afv-rc-vid-", ".mp4");
            cleanup.add(concatVideo);
            concatSegments(segments, concatVideo, cleanup);

            Path finalMp4 = Files.createTempFile("afv-rc-final-", ".mp4");
            cleanup.add(finalMp4);
            mixAudioTracksIntoVideo(projectId, concatVideo, finalMp4, totalDur,
                    manifest.dialogueClips(), manifest.bgmSfxClips(), captions, actor, cleanup);

            Phase2aManagedMediaHelper.ProbeSummary finalProbe = mediaHelper.probeFile(finalMp4);
            double measuredTotal = finalProbe.durationSec() > 0 ? finalProbe.durationSec() : totalDur;

            MediaResource rcMedia = mediaHelper.ingestGuide(
                    projectId, finalMp4,
                    "rough-cut-manifest-" + manifest.id() + ".mp4",
                    "video/mp4", "p2a-roughcut", actor,
                        ArtifactPurpose.PRE_PRODUCTION_GUIDE, MediaKind.VIDEO);

            return recordRoughCutRenderTx(claim, manifest.version(), projectId, manifest.id(), rcMedia.id(),
                    measuredTotal, manifest.videoClips().size(), timecodeMap, actor.userId());
        } catch (IOException ioError) {
            throw SupervisionException.invalid("多轨粗剪渲染失败: " + ioError.getMessage());
        } finally {
            for (Path p : cleanup) {
                mediaHelper.deleteQuietly(p);
            }
        }
    }

    public TimecodeResolution resolveTimecode(Long projectId, Long manifestId, double timecodeSec) {
        if (timecodeSec < 0.0) {
            throw SupervisionException.invalid("查询时间码不能为负数");
        }
        TimelineManifestEntity entity = requireManifest(projectId, manifestId);
        List<TimecodeEntry> entries = (entity.getTimecodeMapJson() == null || entity.getTimecodeMapJson().isBlank())
                ? buildTimecodeMap(readVideoClips(entity))
                : json.read(entity.getTimecodeMapJson(), TIMECODE_LIST);

        for (int i = 0; i < entries.size(); i++) {
            TimecodeEntry entry = entries.get(i);
            boolean isLast = i == entries.size() - 1;
            if (timecodeSec >= entry.startSec() && (timecodeSec < entry.endSec() || (isLast && timecodeSec <= entry.endSec() + 0.05))) {
                double rel = Math.max(0.0, Math.min(entry.durationSec(), round3(timecodeSec - entry.startSec())));
                return new TimecodeResolution(
                        manifestId, round3(timecodeSec), true, entry.clipIndex(),
                        entry.shotId(), entry.shotNumber(), entry.sceneId(),
                        entry.startSec(), entry.endSec(), rel,
                        entry.transitionMode(), entry.mediaResourceId());
            }
        }
        return new TimecodeResolution(
                manifestId, round3(timecodeSec), false, null, null, null, null, 0.0, 0.0, 0.0, null, null);
    }

    // ==================== 内部渲染与事务辅助 ====================

    private AnimaticRenderResult recordAnimaticRenderTx(LocalRenderJobs.Claim claim, int version, Long projectId, Long manifestId, String animaticMediaId,
                                                        double totalDurationSec, int clipCount,
                                                        List<TimecodeEntry> timecodeMap,
                                                        boolean submitMilestoneLock, Long actorId) {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        return tx.execute(status -> {
            if (submitMilestoneLock) {
                charges.lockDispatch();
            }
            TimelineManifestEntity manifest = manifestMapper.selectForUpdateById(projectId, manifestId);
            if (manifest == null) {
                throw SupervisionException.notFound("时间线清单不存在");
            }
            LocalDateTime now = LocalDateTime.now();
            TimelineRenderJobEntity job = TimelineRenderJobEntity.builder()
                    .projectId(projectId)
                    .manifestId(manifestId)
                    .renderKind("ANIMATIC_2D")
                    .status("COMPLETED")
                    .outputMediaId(animaticMediaId)
                    .totalDurationSec(BigDecimal.valueOf(totalDurationSec).setScale(3, RoundingMode.HALF_UP))
                    .clipCount(clipCount)
                    .timecodeMapJson(json.write(timecodeMap))
                    .actorId(actorId)
                    .createTime(now)
                    .build();
            if (!Objects.equals(manifest.getVersion(), version)) {
                throw new DeliverySnapshotService.Stale();
            }
            job.setId(claim.id());
            renders.completed(claim, renderJobMapper.update(job, claim.fence()));

            Long decisionId = manifest.getAnimaticDecisionId();
            if (submitMilestoneLock) {
                String targetKind = manifest.getSceneId() != null
                        ? TargetKinds.STORYBOARD_SCENE : TargetKinds.STORYBOARD_EPISODE;
                Long targetId = manifest.getSceneId() != null ? manifest.getSceneId() : manifest.getEpisodeId();
                var decision = decisionInboxService.submit(
                        projectId,
                        new DecisionInboxService.SubmitDecisionRequest(
                                "MILESTONE_LOCK",
                                "ANIMATIC_PRE_VIZ",
                                "2D Animatic 预演锁稿确认：" + manifest.getTitle(),
                                "已完成 " + clipCount + " 个分镜的 2D Animatic 动态预演（总时长 " + round2(totalDurationSec)
                                        + "s），请总导演审看台词节奏与镜头切换后锁稿，放行 H3 批量生视频。",
                                targetKind,
                                targetId,
                                targetId == null ? null : List.of(targetId),
                                Map.of(
                                        "manifestId", manifestId,
                                        "animaticMediaId", animaticMediaId,
                                        "totalDurationSec", round3(totalDurationSec),
                                        "clipCount", clipCount),
                                "ANIMATIC_PIPELINE",
                                null,
                                false),
                        actorId);
                decisionId = decision.id();
            }

            manifest.setAnimaticApproved(0);
            manifest.setAnimaticMediaId(animaticMediaId);
            manifest.setAnimaticDecisionId(decisionId);
            manifest.setTotalDurationSec(BigDecimal.valueOf(totalDurationSec).setScale(3, RoundingMode.HALF_UP));
            manifest.setTimecodeMapJson(json.write(timecodeMap));
            manifest.setVersion((manifest.getVersion() == null ? 0 : manifest.getVersion()) + 1);
            manifest.setUpdatedBy(actorId);
            manifest.setUpdateTime(now);
            manifestMapper.updateById(manifest);

            boolean approved = manifest.getAnimaticApproved() != null && manifest.getAnimaticApproved() == 1;
            return new AnimaticRenderResult(
                    manifestId, job.getId(), animaticMediaId, round3(totalDurationSec),
                    clipCount, timecodeMap, decisionId, approved, manifest.getVersion(), "COMPLETED");
        });
    }

    private RoughCutRenderResult recordRoughCutRenderTx(LocalRenderJobs.Claim claim, int version, Long projectId, Long manifestId, String roughCutMediaId,
                                                        double totalDurationSec, int clipCount,
                                                        List<TimecodeEntry> timecodeMap, Long actorId) {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        return tx.execute(status -> {
            TimelineManifestEntity manifest = manifestMapper.selectForUpdateById(projectId, manifestId);
            if (manifest == null) {
                throw SupervisionException.notFound("时间线清单不存在");
            }
            LocalDateTime now = LocalDateTime.now();
            TimelineRenderJobEntity job = TimelineRenderJobEntity.builder()
                    .projectId(projectId)
                    .manifestId(manifestId)
                    .renderKind("ROUGH_CUT")
                    .status("COMPLETED")
                    .outputMediaId(roughCutMediaId)
                    .totalDurationSec(BigDecimal.valueOf(totalDurationSec).setScale(3, RoundingMode.HALF_UP))
                    .clipCount(clipCount)
                    .timecodeMapJson(json.write(timecodeMap))
                    .actorId(actorId)
                    .createTime(now)
                    .build();
            if (!Objects.equals(manifest.getVersion(), version)) {
                throw new DeliverySnapshotService.Stale();
            }
            job.setId(claim.id());
            renders.completed(claim, renderJobMapper.update(job, claim.fence()));

            manifest.setRoughCutMediaId(roughCutMediaId);
            manifest.setRoughCutStale(0);
            manifest.setTotalDurationSec(BigDecimal.valueOf(totalDurationSec).setScale(3, RoundingMode.HALF_UP));
            manifest.setTimecodeMapJson(json.write(timecodeMap));
            manifest.setVersion((manifest.getVersion() == null ? 0 : manifest.getVersion()) + 1);
            manifest.setUpdatedBy(actorId);
            manifest.setUpdateTime(now);
            manifestMapper.updateById(manifest);

            return new RoughCutRenderResult(
                    manifestId, job.getId(), roughCutMediaId, round3(totalDurationSec),
                    clipCount, timecodeMap, false, "COMPLETED");
        });
    }

    private TimelineManifestView resolveOrAutoBuildManifest(Long projectId, AnimaticRenderRequest req, Long actorId) {
        if (req.manifestId() != null) {
            return getTimelineManifest(projectId, req.manifestId());
        }
        if (req.episodeId() == null && req.sceneId() == null) {
            throw SupervisionException.invalid("请提供 manifestId，或提供 episodeId / sceneId 自动构建时间线");
        }
        if (ownershipValidator != null) {
            ownershipValidator.verifyOptionalEpisodeOwnership(projectId, req.episodeId());
            ownershipValidator.verifyOptionalSceneOwnership(projectId, req.sceneId());
        }
        String scopeKey = buildScopeKey(req.episodeId(), req.sceneId());
        TimelineManifestEntity existing = manifestMapper.selectOne(
                Wrappers.<TimelineManifestEntity>lambdaQuery()
                        .eq(TimelineManifestEntity::getProjectId, projectId)
                        .eq(TimelineManifestEntity::getScopeKey, scopeKey)
                        .last("LIMIT 1"));
        if (existing != null) {
            return toManifestView(existing);
        }

        List<StoryboardItem> shots = List.of();
        if (storyboardItemMapper != null) {
            var q = Wrappers.<StoryboardItem>lambdaQuery();
            if (req.sceneId() != null) {
                q.eq(StoryboardItem::getStoryboardSceneId, req.sceneId());
            } else {
                q.eq(StoryboardItem::getStoryboardEpisodeId, req.episodeId());
            }
            q.orderByAsc(StoryboardItem::getStoryboardSceneId)
                    .orderByAsc(StoryboardItem::getSortOrder)
                    .orderByAsc(StoryboardItem::getId);
            shots = storyboardItemMapper.selectList(q);
        }
        if (shots.isEmpty()) {
            throw SupervisionException.invalid("指定场次/分集下暂无分镜，请先创建分镜或提交显式时间线 Manifest");
        }

        List<VideoClip> vClips = new ArrayList<>();
        List<DialogueClip> dClips = new ArrayList<>();
        List<SubtitleCue> cues = new ArrayList<>();
        double cursor = 0.0;

        for (StoryboardItem shot : shots) {
            VoiceDialogueAudioEntity audio = dialogueAudioMapper.selectOne(
                    Wrappers.<VoiceDialogueAudioEntity>lambdaQuery()
                            .eq(VoiceDialogueAudioEntity::getProjectId, projectId)
                            .eq(VoiceDialogueAudioEntity::getShotId, shot.getId())
                            .last("LIMIT 1"));
            ShotPlanContinuityLinkEntity incomingLink = linkMapper.selectOne(
                    Wrappers.<ShotPlanContinuityLinkEntity>lambdaQuery()
                            .eq(ShotPlanContinuityLinkEntity::getProjectId, projectId)
                            .eq(ShotPlanContinuityLinkEntity::getToShotId, shot.getId())
                            .last("LIMIT 1"));

            double dur = shot.getDuration() != null && shot.getDuration().doubleValue() > 0.2
                    ? shot.getDuration().doubleValue()
                    : (audio != null ? audio.getMeasuredDurationSec().doubleValue() : 3.0);
            var route = routes.selectOne(Wrappers.<ShotTierRoutingPlanEntity>lambdaQuery()
                    .eq(ShotTierRoutingPlanEntity::getProjectId, projectId)
                    .eq(ShotTierRoutingPlanEntity::getShotId, shot.getId()));
            if (route != null && route.getTargetFrames() != null && shot.getVersion().equals(route.getTargetVersion())) {
                var target = new ShotFrames(route.getTargetFrames(), route.getTargetFps());
                dur = (double) target.frames() / target.fps();
            }
            String mediaId = extractFirstManagedId(shot.getGeneratedVideoUrl(), shot.getVideoUrl(),
                    shot.getFirstFrameImageUrl(), shot.getImageUrl(), shot.getGeneratedImageUrl());
            String mediaKind = MediaReference.managed(shot.getGeneratedVideoUrl()) || MediaReference.managed(shot.getVideoUrl())
                    ? "VIDEO" : "IMAGE";
            String transitionMode = incomingLink == null ? "SCENE_HARD_CUT" : incomingLink.getTransitionLinkMode();

            vClips.add(new VideoClip(
                    shot.getId(), shot.getShotNumber(), shot.getStoryboardSceneId(),
                    mediaId, mediaKind, 0.0, dur, 1.0, "ZOOM_IN", transitionMode, shot.getDialogue()));

            if (audio != null && audio.getAudioMediaId() != null) {
                int leadLag = audio.getLeadLagMs() != null ? audio.getLeadLagMs()
                        : (incomingLink != null && incomingLink.getAudioLeadLagMs() != null ? incomingLink.getAudioLeadLagMs() : 0);
                dClips.add(new DialogueClip(
                        shot.getId(), audio.getAudioMediaId(), round3(cursor), leadLag,
                        audio.getMeasuredDurationSec().doubleValue(), 1.0));
            }
            if (shot.getDialogue() != null && !shot.getDialogue().isBlank()) {
                cues.add(new SubtitleCue(shot.getId(), round3(cursor), round3(cursor + dur), shot.getDialogue(), null));
            }
            cursor += dur;
        }

        var request = new TimelineManifestUpsertRequest(req.episodeId(), req.sceneId(), req.title(),
                req.fps(), req.width(), req.height(), vClips, dClips, List.of(), cues, null);
        // 自动预演由类内调用创建时间线，显式确保清单和升域标记在同一短事务提交。
        return new TransactionTemplate(transactionManager).execute(status -> upsertTimelineManifest(projectId, request, actorId));
    }

    private BufferedImage loadClipVisualAsImage(Long projectId, VideoClip clip, int width, int height,
                                                CanvasActor actor, List<Path> cleanup) throws IOException {
        if (clip.mediaResourceId() != null && !clip.mediaResourceId().isBlank()) {
            Path src = mediaHelper.copyManagedMediaToTemp(projectId, clip.mediaResourceId(), actor, "afv-vis-", ".media");
            cleanup.add(src);
            BufferedImage direct = ImageIO.read(src.toFile());
            if (direct != null) {
                return scaleToCanvas(direct, width, height);
            }
            Path extracted = Files.createTempFile("afv-vis-frame-", ".png");
            cleanup.add(extracted);
            mediaHelper.runFfmpeg(List.of(
                    "-i", src.toAbsolutePath().toString(),
                    "-vframes", "1",
                    extracted.toAbsolutePath().toString()), 30);
            BufferedImage fromVideo = ImageIO.read(extracted.toFile());
            if (fromVideo != null) {
                return scaleToCanvas(fromVideo, width, height);
            }
        }
        return createSlateImage(width, height, clip);
    }

    private BufferedImage scaleToCanvas(BufferedImage src, int width, int height) {
        BufferedImage canvas = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = canvas.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setColor(new Color(14, 16, 22));
            g.fillRect(0, 0, width, height);
            double scale = Math.min((double) width / src.getWidth(), (double) height / src.getHeight());
            int drawW = Math.max(1, (int) Math.round(src.getWidth() * scale));
            int drawH = Math.max(1, (int) Math.round(src.getHeight() * scale));
            int dx = (width - drawW) / 2;
            int dy = (height - drawH) / 2;
            g.drawImage(src, dx, dy, drawW, drawH, null);
        } finally {
            g.dispose();
        }
        return canvas;
    }

    private BufferedImage createSlateImage(int width, int height, VideoClip clip) {
        BufferedImage canvas = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = canvas.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setColor(new Color(24, 30, 42));
            g.fillRect(0, 0, width, height);
            g.setColor(new Color(70, 90, 120));
            g.drawRect(12, 12, width - 25, height - 25);
            g.setColor(Color.WHITE);
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, Math.max(18, height / 16)));
            String label = clip.shotNumber() != null ? "SHOT " + clip.shotNumber() : "SHOT #" + clip.shotId();
            g.drawString(label, 32, height / 2 - 12);
        } finally {
            g.dispose();
        }
        return canvas;
    }

    private void drawAnimaticOverlay(BufferedImage canvas, VideoClip clip, int index) {
        int w = canvas.getWidth();
        int h = canvas.getHeight();
        Graphics2D g = canvas.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setColor(new Color(0, 0, 0, 165));
            g.fillRect(10, 10, 210, 26);
            g.setColor(Color.WHITE);
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 13));
            String header = String.format(Locale.ROOT, "#%d %s [%s]",
                    index,
                    clip.shotNumber() != null ? clip.shotNumber() : "S" + clip.shotId(),
                    clip.transitionMode() != null ? clip.transitionMode() : "CUT");
            g.drawString(header, 16, 28);

        } finally {
            g.dispose();
        }
    }

    private void renderAnimaticSegment(Path basePng, Path outMp4, double durationSec,
                                       int width, int height, int fps, String cameraPreset,
                                       RenderSubtitles.Segment segment, List<Path> cleanup) throws IOException {
        var args = new ArrayList<>(List.of("-loop", "1", "-framerate", Integer.toString(fps),
                "-i", basePng.toAbsolutePath().toString()));
        subtitles.picture(args, "scale=" + width + ":" + height, cameraPreset, width, height, fps,
                segment, "CINEMATIC_CLEAN", 0, cleanup);
        args.add("-t");
        args.add(String.format(Locale.ROOT, "%.3f", durationSec));
        args.add("-c:v");
        args.add("libx264");
        args.add("-preset");
        args.add("ultrafast");
        args.add("-pix_fmt");
        args.add("yuv420p");
        args.add(outMp4.toAbsolutePath().toString());
        mediaHelper.runFfmpeg(args, 60);
    }

    private void concatSegments(List<Path> segments, Path outMp4, List<Path> cleanup) throws IOException {
        if (segments.size() == 1) {
            Files.copy(segments.getFirst(), outMp4, StandardCopyOption.REPLACE_EXISTING);
            return;
        }
        Path concatList = Files.createTempFile("afv-concat-", ".txt");
        cleanup.add(concatList);
        StringBuilder sb = new StringBuilder();
        for (Path seg : segments) {
            String escaped = seg.toAbsolutePath().toString().replace("'", "'\\''");
            sb.append("file '").append(escaped).append("'\n");
        }
        Files.writeString(concatList, sb.toString());
        mediaHelper.runFfmpeg(List.of(
                "-f", "concat",
                "-safe", "0",
                "-i", concatList.toAbsolutePath().toString(),
                "-c", "copy",
                outMp4.toAbsolutePath().toString()), 60);
    }

    private void mixAudioTracksIntoVideo(Long projectId, Path videoOnlyMp4, Path finalMp4, double totalDurationSec,
                                         List<DialogueClip> dialogueClips, List<BgmSfxClip> bgmClips,
                                         List<RenderSubtitles.Segment> captions,
                                         CanvasActor actor, List<Path> cleanup) throws IOException {
        List<String> args = new ArrayList<>();
        args.add("-i");
        args.add(videoOnlyMp4.toAbsolutePath().toString());

        // 输入 1：静音底床确保时间线完整音轨长度
        args.add("-f");
        args.add("lavfi");
        args.add("-t");
        args.add(String.format(Locale.ROOT, "%.3f", Math.max(0.2, totalDurationSec)));
        args.add("-i");
        args.add("anullsrc=r=44100:cl=stereo");

        List<String> filterSteps = new ArrayList<>();
        List<String> mixLabels = new ArrayList<>();
        filterSteps.add("[1:a]aformat=sample_fmts=fltp:sample_rates=44100:channel_layouts=stereo[abase]");
        mixLabels.add("[abase]");

        int inputIdx = 2;
        boolean hasDialogue = dialogueClips != null && !dialogueClips.isEmpty();
        if (dialogueClips != null) {
            for (DialogueClip dc : dialogueClips) {
                if (dc.mediaResourceId() == null || dc.mediaResourceId().isBlank()) {
                    continue;
                }
                Path audioFile = mediaHelper.copyManagedMediaToTemp(
                        projectId, dc.mediaResourceId(), actor, "afv-mix-vo-", ".audio");
                cleanup.add(audioFile);
                args.add("-i");
                args.add(audioFile.toAbsolutePath().toString());

                double startSec = Math.max(0.0, dc.timelineStartSec() + (dc.leadLagMs() / 1000.0));
                long delayMs = Math.round(startSec * 1000.0);
                double vol = dc.volume() > 0 ? Math.min(2.0, dc.volume()) : 1.0;
                String label = "[ad" + inputIdx + "]";
                filterSteps.add(String.format(Locale.ROOT,
                        "[%d:a]aformat=sample_fmts=fltp:sample_rates=44100:channel_layouts=stereo,volume=%.2f,adelay=%d|%d%s",
                        inputIdx, vol, delayMs, delayMs, label));
                mixLabels.add(label);
                inputIdx++;
            }
        }

        if (bgmClips != null) {
            for (BgmSfxClip bc : bgmClips) {
                if (bc.mediaResourceId() == null || bc.mediaResourceId().isBlank()) {
                    continue;
                }
                Path bgmFile = mediaHelper.copyManagedMediaToTemp(
                        projectId, bc.mediaResourceId(), actor, "afv-mix-bgm-", ".audio");
                cleanup.add(bgmFile);
                args.add("-i");
                args.add(bgmFile.toAbsolutePath().toString());

                long delayMs = Math.max(0L, Math.round(bc.timelineStartSec() * 1000.0));
                double effectiveVol = hasDialogue
                        ? (bc.duckingVolume() > 0 ? Math.min(1.0, bc.duckingVolume()) : 0.25)
                        : (bc.baseVolume() > 0 ? Math.min(1.5, bc.baseVolume()) : 0.65);
                String label = "[ab" + inputIdx + "]";
                filterSteps.add(String.format(Locale.ROOT,
                        "[%d:a]aformat=sample_fmts=fltp:sample_rates=44100:channel_layouts=stereo,volume=%.2f,adelay=%d|%d%s",
                        inputIdx, effectiveVol, delayMs, delayMs, label));
                mixLabels.add(label);
                inputIdx++;
            }
        }

        RenderSubtitles.softTrack(args, captions, cleanup);
        if (mixLabels.size() == 1) {
            args.add("-map");
            args.add("0:v:0");
            args.add("-map");
            args.add("1:a:0");
        } else {
            filterSteps.add(String.join("", mixLabels) + "amix=inputs=" + mixLabels.size()
                    + ":duration=first:dropout_transition=0:normalize=0[aout]");
            args.add("-filter_complex");
            args.add(String.join(";", filterSteps));
            args.add("-map");
            args.add("0:v:0");
            args.add("-map");
            args.add("[aout]");
        }
        RenderSubtitles.mapTrack(args, inputIdx, captions);
        args.add("-c:v");
        args.add("copy");
        args.add("-c:a");
        args.add("aac");
        args.add("-b:a");
        args.add("128k");
        args.add("-t");
        args.add(String.format(Locale.ROOT, "%.3f", Math.max(0.2, totalDurationSec)));
        args.add("-movflags");
        args.add("+faststart");
        args.add(finalMp4.toAbsolutePath().toString());

        mediaHelper.runFfmpeg(args, 90);
    }

    private List<VideoClip> verifyVideoClips(Long projectId, List<VideoClip> clips) {
        if (clips == null || clips.isEmpty()) {
            throw SupervisionException.invalid("videoClips 至少需要包含 1 个片段");
        }
        List<VideoClip> verified = new ArrayList<>(clips.size());
        for (VideoClip c : clips) {
            if (ownershipValidator != null) {
                ownershipValidator.verifyOptionalShotOwnership(projectId, c.shotId());
                ownershipValidator.verifyOptionalSceneOwnership(projectId, c.sceneId());
            }
            String mediaId = (c.mediaResourceId() == null || c.mediaResourceId().isBlank())
                    ? null
                    : mediaHelper.normalizeAndVerifyProjectMedia(projectId, c.mediaResourceId());
            double trimIn = Math.max(0.0, c.trimInSec());
            double trimOut = c.trimOutSec() > trimIn ? c.trimOutSec() : trimIn + 3.0;
            double rate = c.playbackRate() > 0.2 ? Math.min(4.0, c.playbackRate()) : 1.0;
            String kind = (c.mediaKind() == null || c.mediaKind().isBlank()) ? "VIDEO" : c.mediaKind().trim().toUpperCase(Locale.ROOT);
            verified.add(new VideoClip(
                    c.shotId(), c.shotNumber(), c.sceneId(), mediaId, kind,
                    round3(trimIn), round3(trimOut), round2(rate),
                    c.cameraPreset() == null ? "STATIC" : c.cameraPreset().trim().toUpperCase(Locale.ROOT),
                    c.transitionMode() == null ? "SCENE_HARD_CUT" : c.transitionMode().trim().toUpperCase(Locale.ROOT),
                    c.subtitleText()));
        }
        return verified;
    }

    private List<DialogueClip> verifyDialogueClips(Long projectId, List<DialogueClip> clips) {
        if (clips == null || clips.isEmpty()) {
            return List.of();
        }
        List<DialogueClip> verified = new ArrayList<>(clips.size());
        for (DialogueClip c : clips) {
            if (ownershipValidator != null) {
                ownershipValidator.verifyOptionalShotOwnership(projectId, c.shotId());
            }
            String mediaId = mediaHelper.normalizeAndVerifyProjectMedia(projectId, c.mediaResourceId());
            verified.add(new DialogueClip(
                    c.shotId(), mediaId, Math.max(0.0, round3(c.timelineStartSec())),
                    c.leadLagMs(), Math.max(0.1, round3(c.durationSec())),
                    c.volume() > 0 ? round2(c.volume()) : 1.0));
        }
        return verified;
    }

    private List<BgmSfxClip> verifyBgmClips(Long projectId, List<BgmSfxClip> clips) {
        if (clips == null || clips.isEmpty()) {
            return List.of();
        }
        List<BgmSfxClip> verified = new ArrayList<>(clips.size());
        for (BgmSfxClip c : clips) {
            String mediaId = mediaHelper.normalizeAndVerifyProjectMedia(projectId, c.mediaResourceId());
            verified.add(new BgmSfxClip(
                    c.clipType() == null ? "BGM" : c.clipType().trim().toUpperCase(Locale.ROOT),
                    mediaId,
                    Math.max(0.0, round3(c.timelineStartSec())),
                    Math.max(0.1, round3(c.durationSec())),
                    c.baseVolume() > 0 ? round2(c.baseVolume()) : 0.65,
                    c.duckingVolume() > 0 ? round2(c.duckingVolume()) : 0.25));
        }
        return verified;
    }

    private List<TimecodeEntry> buildTimecodeMap(List<VideoClip> clips) {
        List<TimecodeEntry> entries = new ArrayList<>(clips.size());
        double cursor = 0.0;
        for (int i = 0; i < clips.size(); i++) {
            VideoClip c = clips.get(i);
            double dur = computeClipDuration(c);
            double start = round3(cursor);
            double end = round3(cursor + dur);
            entries.add(new TimecodeEntry(
                    i, c.shotId(), c.shotNumber(), c.sceneId(),
                    start, end, round3(dur), c.transitionMode(), c.mediaResourceId()));
            cursor += dur;
        }
        return entries;
    }

    private double computeClipDuration(VideoClip clip) {
        double raw = Math.max(0.2, clip.trimOutSec() - clip.trimInSec());
        double rate = clip.playbackRate() > 0.2 ? clip.playbackRate() : 1.0;
        return round3(Math.max(0.2, raw / rate));
    }

    private TimelineManifestEntity resolveManifestForRender(Long projectId, Long manifestId,
                                                            Long episodeId, Long sceneId) {
        if (manifestId != null) {
            return requireManifest(projectId, manifestId);
        }
        if (episodeId == null && sceneId == null) {
            throw SupervisionException.invalid("请提供 manifestId，或提供 episodeId / sceneId");
        }
        if (ownershipValidator != null) {
            ownershipValidator.verifyOptionalEpisodeOwnership(projectId, episodeId);
            ownershipValidator.verifyOptionalSceneOwnership(projectId, sceneId);
        }
        String scopeKey = buildScopeKey(episodeId, sceneId);
        TimelineManifestEntity entity = manifestMapper.selectOne(
                Wrappers.<TimelineManifestEntity>lambdaQuery()
                        .eq(TimelineManifestEntity::getProjectId, projectId)
                        .eq(TimelineManifestEntity::getScopeKey, scopeKey)
                        .last("LIMIT 1"));
        if (entity == null) {
            throw SupervisionException.notFound("未找到对应作用域的时间线清单: " + scopeKey);
        }
        return entity;
    }

    private TimelineManifestEntity requireManifest(Long projectId, Long manifestId) {
        TimelineManifestEntity entity = manifestMapper.selectById(manifestId);
        if (entity == null) {
            throw SupervisionException.notFound("时间线清单 #" + manifestId + " 不存在");
        }
        if (!projectId.equals(entity.getProjectId())) {
            throw new SupervisionException(403, "ACCESS_DENIED",
                    "时间线清单 #" + manifestId + " 不属于当前项目，禁止跨项目访问",
                    Map.of("entity", "timelineManifest", "entityId", String.valueOf(manifestId),
                            "projectId", String.valueOf(projectId)));
        }
        return entity;
    }

    private void requireShotWriteAuthorized(Long projectId, Long shotId, boolean humanAction) {
        if (shotId == null) {
            return;
        }
        SupervisionRequestContext.Scope ctx = SupervisionRequestContext.current();
        if (ctx.trustedSystemWriteback()) {
            return;
        }
        if (leaseService != null) {
            leaseService.requireWriteAllowed(projectId, TargetKinds.SHOT, shotId, ctx.holderId());
        }
        if (governanceService != null) {
            governanceService.requireWritable(
                    projectId, TargetKinds.SHOT, shotId, true, true,
                    ctx.overrideToken(), humanAction || ctx.humanOverride());
        }
    }

    private List<VideoClip> readVideoClips(TimelineManifestEntity e) {
        if (e.getVideoClipsJson() == null || e.getVideoClipsJson().isBlank()) {
            return List.of();
        }
        return json.read(e.getVideoClipsJson(), VIDEO_CLIP_LIST);
    }

    private String buildScopeKey(Long episodeId, Long sceneId) {
        if (sceneId != null) {
            return "SC:" + sceneId;
        }
        return "EP:" + episodeId;
    }

    private String extractFirstManagedId(String... urls) {
        for (String u : urls) {
            if (u != null && MediaReference.managed(u.trim())) {
                return MediaReference.id(u.trim());
            }
        }
        return null;
    }

    private void verifyAssetInProject(Long projectId, Long assetId) {
        if (assetMapper == null) {
            return;
        }
        Asset asset = assetMapper.selectById(assetId);
        if (asset == null) {
            throw SupervisionException.notFound("角色资产 #" + assetId + " 不存在");
        }
        if (!projectId.equals(asset.getProjectId())) {
            throw new SupervisionException(403, "ACCESS_DENIED",
                    "角色资产 #" + assetId + " 不属于当前项目，禁止跨项目引用",
                    Map.of("targetKind", TargetKinds.ASSET, "targetId", String.valueOf(assetId),
                            "projectId", String.valueOf(projectId)));
        }
    }

    private VoiceCastView toVoiceCastView(VoiceCastBindingEntity e) {
        String charName = null;
        if (assetMapper != null && e.getCharacterAssetId() != null) {
            Asset asset = assetMapper.selectById(e.getCharacterAssetId());
            if (asset != null) {
                charName = asset.getName();
            }
        }
        return new VoiceCastView(
                e.getId(),
                e.getProjectId(),
                e.getCharacterAssetId(),
                charName,
                e.getVoiceCode(),
                e.getVoiceName(),
                e.getSpeechRate() == null ? 1.0 : e.getSpeechRate().doubleValue(),
                e.getDefaultEmotion(),
                e.getSampleMediaId(),
                e.getNotes(),
                e.getVersion() == null ? 0 : e.getVersion(),
                e.getUpdateTime());
    }

    private DialogueAudioView toDialogueAudioView(VoiceDialogueAudioEntity e) {
        return new DialogueAudioView(
                e.getId(),
                e.getProjectId(),
                e.getEpisodeId(),
                e.getSceneId(),
                e.getShotId(),
                e.getCharacterAssetId(),
                e.getVoiceCode(),
                e.getDialogueText(),
                e.getAudioMediaId(),
                e.getIsGuideTrack() != null && e.getIsGuideTrack() == 1,
                e.getMeasuredDurationSec() == null ? 0.0 : e.getMeasuredDurationSec().doubleValue(),
                e.getSampleRate(),
                e.getChannels(),
                e.getLeadLagMs() == null ? 0 : e.getLeadLagMs(),
                e.getVersion() == null ? 0 : e.getVersion(),
                e.getUpdateTime());
    }

    private TimelineManifestView toManifestView(TimelineManifestEntity e) {
        List<VideoClip> videos = readVideoClips(e);
        List<DialogueClip> dialogues = (e.getDialogueClipsJson() == null || e.getDialogueClipsJson().isBlank())
                ? List.of() : json.read(e.getDialogueClipsJson(), DIALOGUE_CLIP_LIST);
        List<BgmSfxClip> bgms = (e.getBgmSfxClipsJson() == null || e.getBgmSfxClipsJson().isBlank())
                ? List.of() : json.read(e.getBgmSfxClipsJson(), BGM_CLIP_LIST);
        List<SubtitleCue> cues = (e.getSubtitleCuesJson() == null || e.getSubtitleCuesJson().isBlank())
                ? List.of() : json.read(e.getSubtitleCuesJson(), SUBTITLE_CUE_LIST);
        List<TimecodeEntry> tcMap = (e.getTimecodeMapJson() == null || e.getTimecodeMapJson().isBlank())
                ? buildTimecodeMap(videos) : json.read(e.getTimecodeMapJson(), TIMECODE_LIST);
        return new TimelineManifestView(
                e.getId(),
                e.getProjectId(),
                e.getEpisodeId(),
                e.getSceneId(),
                e.getScopeKey(),
                e.getTitle(),
                e.getFps() == null ? 24 : e.getFps(),
                e.getWidth() == null ? 640 : e.getWidth(),
                e.getHeight() == null ? 360 : e.getHeight(),
                new ArrayList<>(videos),
                new ArrayList<>(dialogues),
                new ArrayList<>(bgms),
                new ArrayList<>(cues),
                e.getAnimaticMediaId(),
                e.getAnimaticDecisionId(),
                e.getAnimaticApproved() != null && e.getAnimaticApproved() == 1,
                e.getRoughCutMediaId(),
                e.getRoughCutStale() == null || e.getRoughCutStale() == 1,
                e.getTotalDurationSec() == null ? 0.0 : e.getTotalDurationSec().doubleValue(),
                new ArrayList<>(tcMap),
                e.getVersion() == null ? 0 : e.getVersion(),
                e.getUpdateTime());
    }

    private String requireNonBlank(String value, String message) {
        if (value == null || value.isBlank()) {
            throw SupervisionException.invalid(message);
        }
        return value.trim();
    }

    private String trimToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    private double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private double round3(double value) {
        return Math.round(value * 1000.0) / 1000.0;
    }
}

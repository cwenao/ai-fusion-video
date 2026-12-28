package com.stonewu.fusion.service.supervision.phase4b;

import com.stonewu.fusion.service.supervision.ComplianceVideo;
import com.stonewu.fusion.service.supervision.CompliancePolicyService;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.stonewu.fusion.service.supervision.ComplianceLexicon;
import com.stonewu.fusion.service.supervision.DeliverySnapshotService;
import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.supervision.ArtifactPurpose;
import com.stonewu.fusion.service.supervision.ArtifactProvenance;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.phase2a.TimelineManifestEntity;
import com.stonewu.fusion.entity.supervision.phase2b.ShotRecipeEntity;
import com.stonewu.fusion.entity.supervision.phase3a.NarrativeBeatNodeEntity;
import com.stonewu.fusion.entity.supervision.phase3b.ShotTierRoutingPlanEntity;
import com.stonewu.fusion.entity.supervision.phase4b.ReleasePackageBundleEntity;
import com.stonewu.fusion.entity.supervision.phase4b.RetentionShotAttributionEntity;
import com.stonewu.fusion.entity.supervision.phase4b.RetentionTelemetryCurveEntity;
import com.stonewu.fusion.mapper.supervision.TargetGovernanceMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.TimelineManifestMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.ShotRecipeMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.NarrativeBeatNodeMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.ShotTierRoutingPlanMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.ReleasePackageBundleMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.RetentionShotAttributionMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.RetentionTelemetryCurveMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.media.model.MediaResource;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.SupervisionRequestContext;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.TargetLeaseService;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
import com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Phase 4B 能力 6：多端商业投放安全区封装器与观众留存时间码归因飞轮。
 * 严格约束：全部 FFmpeg / FFprobe / Java2D 均在数据库事务外执行，严禁 drawtext 与宿主机路径入口。
 */
@Service
public class ReleasePackagerAndRetentionFlywheelService {
    @Autowired
    private ComplianceVideo complianceVideo;

    @Autowired
    private ComplianceLexicon lexicon;

    @Autowired
    private DeliverySnapshotService delivery;

    @Autowired
    private ArtifactProvenance provenance;

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };
    private static final TypeReference<List<Map<String, Object>>> MAP_LIST = new TypeReference<>() {
    };
    private static final TypeReference<List<Long>> LONG_LIST = new TypeReference<>() {
    };

    private final ReleasePackageBundleMapper bundleMapper;
    private final RetentionTelemetryCurveMapper telemetryMapper;
    private final RetentionShotAttributionMapper attributionMapper;
    private final TimelineManifestMapper timelineManifestMapper;
    private final NarrativeBeatNodeMapper narrativeBeatMapper;
    private final ShotRecipeMapper shotRecipeMapper;
    private final ShotTierRoutingPlanMapper routingPlanMapper;
    private final ReactiveEventOutboxService eventOutboxService;
    private final TargetLeaseService leaseService;
    private final TargetGovernanceService governanceService;
    private final TargetGovernanceMapper governanceMapper;
    private final Phase4bOwnershipHelper ownershipHelper;
    private final Phase2aManagedMediaHelper mediaHelper;
    private final Phase4bSafeZoneAndRetentionHelper safeZoneHelper;
    private final PlatformTransactionManager transactionManager;
    private final CanvasJson json;

    @Autowired
    public ReleasePackagerAndRetentionFlywheelService(
            ReleasePackageBundleMapper bundleMapper,
            RetentionTelemetryCurveMapper telemetryMapper,
            RetentionShotAttributionMapper attributionMapper,
            ObjectProvider<TimelineManifestMapper> timelineManifestMapperProvider,
            ObjectProvider<NarrativeBeatNodeMapper> narrativeBeatMapperProvider,
            ObjectProvider<ShotRecipeMapper> shotRecipeMapperProvider,
            ObjectProvider<ShotTierRoutingPlanMapper> routingPlanMapperProvider,
            ReactiveEventOutboxService eventOutboxService,
            ObjectProvider<TargetLeaseService> leaseServiceProvider,
            ObjectProvider<TargetGovernanceService> governanceServiceProvider,
            ObjectProvider<TargetGovernanceMapper> governanceMapperProvider,
            Phase4bOwnershipHelper ownershipHelper,
            Phase2aManagedMediaHelper mediaHelper,
            Phase4bSafeZoneAndRetentionHelper safeZoneHelper,
            PlatformTransactionManager transactionManager,
            CanvasJson json) {
        this.bundleMapper = bundleMapper;
        this.telemetryMapper = telemetryMapper;
        this.attributionMapper = attributionMapper;
        this.timelineManifestMapper = getIfAvailable(timelineManifestMapperProvider);
        this.narrativeBeatMapper = getIfAvailable(narrativeBeatMapperProvider);
        this.shotRecipeMapper = getIfAvailable(shotRecipeMapperProvider);
        this.routingPlanMapper = getIfAvailable(routingPlanMapperProvider);
        this.eventOutboxService = eventOutboxService;
        this.leaseService = getIfAvailable(leaseServiceProvider);
        this.governanceService = getIfAvailable(governanceServiceProvider);
        this.governanceMapper = getIfAvailable(governanceMapperProvider);
        this.ownershipHelper = ownershipHelper;
        this.mediaHelper = mediaHelper;
        this.safeZoneHelper = safeZoneHelper;
        this.transactionManager = transactionManager;
        this.json = json;
    }

    public ReleasePackagerAndRetentionFlywheelService(
            ReleasePackageBundleMapper bundleMapper,
            RetentionTelemetryCurveMapper telemetryMapper,
            RetentionShotAttributionMapper attributionMapper,
            ObjectProvider<TimelineManifestMapper> timelineManifestMapperProvider,
            ObjectProvider<NarrativeBeatNodeMapper> narrativeBeatMapperProvider,
            ObjectProvider<ShotRecipeMapper> shotRecipeMapperProvider,
            ObjectProvider<ShotTierRoutingPlanMapper> routingPlanMapperProvider,
            ReactiveEventOutboxService eventOutboxService,
            Phase4bOwnershipHelper ownershipHelper,
            Phase2aManagedMediaHelper mediaHelper,
            Phase4bSafeZoneAndRetentionHelper safeZoneHelper,
            PlatformTransactionManager transactionManager,
            CanvasJson json) {
        this(bundleMapper, telemetryMapper, attributionMapper, timelineManifestMapperProvider,
                narrativeBeatMapperProvider, shotRecipeMapperProvider, routingPlanMapperProvider,
                eventOutboxService, null, null, null, ownershipHelper, mediaHelper,
                safeZoneHelper, transactionManager, json);
    }

    public record SafeZonePrecheckRequest(
            Long episodeId,
            String platformProfile,
            String masterVideoMediaId,
            String holderId,
            String dispatchId,
            String overrideToken) {
        public SafeZonePrecheckRequest(
                Long episodeId,
                String platformProfile,
                String masterVideoMediaId) {
            this(episodeId, platformProfile, masterVideoMediaId, null, null, null);
        }
    }

    public record BundlePackageRequest(
            Long episodeId,
            String platformProfile,
            String masterVideoMediaId,
            String coverTitle,
            String coverBadgeText,
            Double hookDurationSec,
            String sourceRunId,
            String holderId,
            String dispatchId,
            String overrideToken) {
        public BundlePackageRequest(
                Long episodeId,
                String platformProfile,
                String masterVideoMediaId,
                String coverTitle,
                String coverBadgeText,
                Double hookDurationSec,
                String sourceRunId) {
            this(episodeId, platformProfile, masterVideoMediaId, coverTitle, coverBadgeText,
                    hookDurationSec, sourceRunId, null, null, null);
        }
    }

    public record CoverCandidateView(
            int variantIndex,
            String mediaResourceId,
            double timestampSec,
            double contrastScore,
            String label) {
    }

    public record ReleaseBundleView(
            Long id,
            Long projectId,
            Long episodeId,
            String platformProfile,
            String masterVideoMediaId,
            boolean aspectRatioMatched,
            boolean safeZonePassed,
            double subtitleOcclusionRisk,
            double subjectRoiOcclusionRisk,
            String safeZonePreviewMediaId,
            List<CoverCandidateView> coverCandidates,
            String hookTeaserMediaId,
            Map<String, Object> complianceManifest,
            String bundleStatus,
            LocalDateTime updatedAt) {
        @JsonProperty(access = JsonProperty.Access.READ_ONLY)
        public String legalDisclaimer() {
            return CompliancePolicyService.DISCLAIMER;
        }

        @JsonProperty(access = JsonProperty.Access.READ_ONLY)
        public boolean autoPublishEnabled() {
            return false;
        }
    }

    public record TimecodeBucket(
            long startMs,
            long endMs,
            double retentionPct) {
    }

    public record IngestRetentionRequest(
            Long episodeId,
            String platformProfile,
            Long sampleViews,
            Double hook3sRetentionRate,
            Double completionRate,
            Double paywallConversionRate,
            List<TimecodeBucket> timecodeBuckets,
            String holderId,
            String dispatchId,
            String overrideToken) {
        public IngestRetentionRequest(
                Long episodeId,
                String platformProfile,
                Long sampleViews,
                Double hook3sRetentionRate,
                Double completionRate,
                Double paywallConversionRate,
                List<TimecodeBucket> timecodeBuckets) {
            this(episodeId, platformProfile, sampleViews, hook3sRetentionRate,
                    completionRate, paywallConversionRate, timecodeBuckets, null, null, null);
        }
    }

    public record RetentionCurveView(
            Long id,
            Long projectId,
            Long episodeId,
            String platformProfile,
            long sampleViews,
            double hook3sRetentionRate,
            double completionRate,
            double paywallConversionRate,
            List<TimecodeBucket> timecodeBuckets,
            LocalDateTime updatedAt) {
    }

    public record AnalyzeAttributionRequest(
            Long telemetryId,
            Long episodeId,
            String platformProfile,
            Map<Long, Long> shotRecipeBindings,
            Boolean writeBackRecipeWeights,
            String holderId,
            String dispatchId,
            String overrideToken) {
        public AnalyzeAttributionRequest(
                Long telemetryId,
                Long episodeId,
                String platformProfile,
                Map<Long, Long> shotRecipeBindings,
                Boolean writeBackRecipeWeights) {
            this(telemetryId, episodeId, platformProfile, shotRecipeBindings,
                    writeBackRecipeWeights, null, null, null);
        }
    }

    public record ShotAttributionView(
            Long id,
            Long projectId,
            Long telemetryId,
            Long episodeId,
            Long shotId,
            long startMs,
            long endMs,
            double retentionDeltaPct,
            String attributionClass,
            String linkedBeatType,
            Long linkedRecipeId,
            double recipeWeightDelta,
            String playbookRecommendation,
            LocalDateTime createdAt) {
    }

    public record PlaybookRecommendationView(
            Long projectId,
            Long episodeId,
            int totalAnalyzedShots,
            int viralHookCount,
            int dropOffSpikeCount,
            int dragZoneCount,
            List<String> recommendations,
            List<ShotAttributionView> topHooks,
            List<ShotAttributionView> topDropOffs) {
    }

    public ReleaseBundleView precheckReleaseSafeZone(Long projectId, SafeZonePrecheckRequest req, CanvasActor actor) {
        return precheckReleaseSafeZone(projectId, req, actor, false);
    }

    /**
     * 事务外执行 FFprobe + FFmpeg 抽帧 + Java2D 安全区热区预览图渲染与入库，并受分集租约与锁稿治理保护。
     */
    public ReleaseBundleView precheckReleaseSafeZone(Long projectId, SafeZonePrecheckRequest req,
                                                     CanvasActor actor, boolean humanAction) {
        if (req == null) {
            throw SupervisionException.invalid("安全区预检参数不能为空");
        }
        MediaIoBoundary.requireOutsideTransaction();
        ownershipHelper.requireOwnedStoryboardEpisode(projectId, req.episodeId());
        Phase4bSafeZoneAndRetentionHelper.PlatformDeadZone zone =
                safeZoneHelper.requirePlatformZone(req.platformProfile());
        String masterMediaId = ownershipHelper.validateRequiredMedia(
                projectId, req.masterVideoMediaId(), "masterVideoMediaId");
        provenance.requireFinal(masterMediaId);

        String effHolderId = resolveHolderId(req.holderId());
        String effOverrideToken = resolveOverrideToken(req.overrideToken());
        if (leaseService != null) {
            leaseService.requireWriteAllowed(projectId, TargetKinds.STORYBOARD_EPISODE, req.episodeId(), effHolderId);
        }
        if (governanceService != null) {
            governanceService.verifyWritableWithoutConsume(
                    projectId, TargetKinds.STORYBOARD_EPISODE, req.episodeId(),
                    false, false, effOverrideToken, humanAction);
        }

        Path workDir = null;
        Path videoTemp = null;
        boolean aspectMatched;
        Phase4bSafeZoneAndRetentionHelper.SafeZoneMetrics metrics;
        String previewMediaId;
        Phase2aManagedMediaHelper.ProbeSummary probe;
        try {
            workDir = Files.createTempDirectory("afv-p4b-sz-");
            videoTemp = mediaHelper.copyManagedMediaToTemp(
                    projectId, masterMediaId, actor, "afv-p4b-master-", ".mp4");
            probe = mediaHelper.probeFile(videoTemp);
            aspectMatched = safeZoneHelper.isAspectRatioMatched(probe.width(), probe.height(), zone);
            double duration = probe.durationSec() > 0 ? probe.durationSec() : 1.0;
            Phase4bSafeZoneAndRetentionHelper.ExtractedFrame midFrame =
                    safeZoneHelper.extractKeyframesFromVideo(videoTemp, duration, 1, workDir).getFirst();
            metrics = safeZoneHelper.analyzeFrameSafeZone(midFrame.image(), zone);

            Path previewPng = workDir.resolve("safe-zone-preview.png");
            safeZoneHelper.renderSafeZonePreviewPng(midFrame.image(), zone, metrics, aspectMatched, previewPng);
            MediaResource previewRes = mediaHelper.ingestGuide(
                    projectId, previewPng, "safe-zone-" + zone.profileCode().toLowerCase() + ".png",
                    "image/png", "p4b-sz", actor,
                        ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT, MediaKind.IMAGE);
            previewMediaId = previewRes.id();
        } catch (IOException ex) {
            throw new SupervisionException(422, "SAFE_ZONE_MEDIA_ERROR",
                    "安全区预检媒体处理失败: " + ex.getMessage(), Map.of());
        } finally {
            mediaHelper.deleteQuietly(videoTemp);
            deleteDirectoryQuietly(workDir);
        }

        final Phase2aManagedMediaHelper.ProbeSummary finalProbe = probe;
        final boolean finalAspect = aspectMatched;
        final Phase4bSafeZoneAndRetentionHelper.SafeZoneMetrics finalMetrics = metrics;
        final String finalPreviewId = previewMediaId;
        // 事务外预初始化治理行与发行包行，杜绝加锁事务内嵌套 REQUIRES_NEW
        if (governanceMapper != null) {
            governanceMapper.insertIgnoreIfAbsent(projectId, TargetKinds.STORYBOARD_EPISODE, req.episodeId());
        }
        bundleMapper.insertIgnoreIfAbsent(projectId, req.episodeId(), zone.profileCode(), masterMediaId);
        return runInTransaction(() -> {
            if (governanceService != null) {
                governanceService.lockRowForUpdate(projectId, TargetKinds.STORYBOARD_EPISODE, req.episodeId());
            }
            if (leaseService != null) {
                leaseService.requireWriteAllowed(projectId, TargetKinds.STORYBOARD_EPISODE, req.episodeId(), effHolderId);
            }
            if (governanceService != null) {
                governanceService.requireWritable(
                        projectId, TargetKinds.STORYBOARD_EPISODE, req.episodeId(),
                        false, false, effOverrideToken, humanAction);
            }
            ReleasePackageBundleEntity locked = bundleMapper.selectForUpdate(
                    projectId, req.episodeId(), zone.profileCode());
            locked.setMasterVideoMediaId(masterMediaId);
            locked.setAspectRatioMatched(finalAspect ? 1 : 0);
            locked.setSafeZonePassed(finalMetrics.safeZonePassed() && finalAspect ? 1 : 0);
            locked.setSubtitleOcclusionRisk(Phase4bSafeZoneAndRetentionHelper.bd4(finalMetrics.subtitleOcclusionRisk()));
            locked.setSubjectRoiOcclusionRisk(Phase4bSafeZoneAndRetentionHelper.bd4(finalMetrics.subjectRoiOcclusionRisk()));
            locked.setSafeZonePreviewMediaId(finalPreviewId);
            locked.setBundleStatus(finalMetrics.safeZonePassed() && finalAspect ? "PRECHECKED" : "BLOCKED");
            Map<String, Object> precheckMeta = new LinkedHashMap<>();
            precheckMeta.put("width", finalProbe.width());
            precheckMeta.put("height", finalProbe.height());
            precheckMeta.put("durationSec", finalProbe.durationSec());
            precheckMeta.put("platformProfile", zone.profileCode());
            precheckMeta.put("precheckedAt", LocalDateTime.now().toString());
            if (locked.getComplianceManifestJson() == null || locked.getComplianceManifestJson().isBlank()) {
                locked.setComplianceManifestJson(json.write(precheckMeta));
            }
            locked.setUpdatedAt(LocalDateTime.now());
            bundleMapper.updateById(locked);
            return toBundleView(locked);
        });
    }

    public ReleaseBundleView packageReleaseBundle(Long projectId, BundlePackageRequest req, CanvasActor actor) {
        return packageReleaseBundle(projectId, req, actor, false);
    }

    /**
     * 事务外执行完整发行包封装：安全区 HUD 预览图 + 3 张 Java2D 标题封面 + 3 秒 FFmpeg 钩子导流片 MP4 + 合规清单。
     */
    public ReleaseBundleView packageReleaseBundle(Long projectId, BundlePackageRequest req,
                                                  CanvasActor actor, boolean humanAction) {
        if (req == null) {
            throw SupervisionException.invalid("商业发行包参数不能为空");
        }
        MediaIoBoundary.requireOutsideTransaction();
        ownershipHelper.requireOwnedStoryboardEpisode(projectId, req.episodeId());
        Phase4bSafeZoneAndRetentionHelper.PlatformDeadZone zone =
                safeZoneHelper.requirePlatformZone(req.platformProfile());
        String masterMediaId = ownershipHelper.validateRequiredMedia(
                projectId, req.masterVideoMediaId(), "masterVideoMediaId");
        provenance.requireFinal(masterMediaId);
        double hookSec = 3.0;
        if (req.hookDurationSec() != null) {
            hookSec = Phase4bSafeZoneAndRetentionHelper.requireFinite(req.hookDurationSec(), "hookDurationSec");
            if (hookSec < 1.0 || hookSec > 10.0) {
                throw SupervisionException.invalid("hookDurationSec 必须在 [1.0, 10.0] 秒范围内");
            }
        }

        String effHolderId = resolveHolderId(req.holderId());
        String effOverrideToken = resolveOverrideToken(req.overrideToken());
        if (leaseService != null) {
            leaseService.requireWriteAllowed(projectId, TargetKinds.STORYBOARD_EPISODE, req.episodeId(), effHolderId);
        }
        if (governanceService != null) {
            governanceService.verifyWritableWithoutConsume(
                    projectId, TargetKinds.STORYBOARD_EPISODE, req.episodeId(),
                    false, false, effOverrideToken, humanAction);
        }

        var signed = delivery.release(projectId, req.episodeId(), masterMediaId, null);
        var episode = signed.episode();
        List<String> complianceTexts = new ArrayList<>(signed.dialogue());
        if (episode.title() != null) {
            complianceTexts.add(episode.title());
        }
        if (episode.synopsis() != null) {
            complianceTexts.add(episode.synopsis());
        }
        if (req.coverTitle() != null) {
            complianceTexts.add(req.coverTitle());
        }
        if (req.coverBadgeText() != null && !req.coverBadgeText().isBlank()) {
            complianceTexts.add(req.coverBadgeText());
        }
        var rulePack = lexicon.active(projectId);
        var violations = lexicon.scan(projectId, rulePack, "RELEASE", "SNAPSHOT",
                signed.ticket().deliverySnapshotId(), complianceTexts);
        if (!violations.isEmpty()) {
            throw ComplianceLexicon.blocked("COMPLIANCE_LEXICON_BLOCKED");
        }
        var compliance = rulePack == null ? safeZoneHelper.scanComplianceKeywords(complianceTexts)
                : new Phase4bSafeZoneAndRetentionHelper.ComplianceScanResult(violations.isEmpty(), violations);

        List<String> modelCodes = collectModelCodesForEpisode(projectId, req.episodeId());
        String title = (req.coverTitle() == null || req.coverTitle().isBlank())
                ? (episode.title() == null ? "EP " + episode.episodeNumber() : episode.title())
                : req.coverTitle().trim();
        String badge = (req.coverBadgeText() == null || req.coverBadgeText().isBlank())
                ? "EP" + (episode.episodeNumber() == null ? 1 : episode.episodeNumber())
                : req.coverBadgeText().trim();

        Path workDir = null;
        Path videoTemp = null;
        Phase2aManagedMediaHelper.ProbeSummary probe;
        boolean aspectMatched;
        Phase4bSafeZoneAndRetentionHelper.SafeZoneMetrics metrics;
        String previewMediaId;
        List<CoverCandidateView> covers = new ArrayList<>();
        String hookTeaserMediaId;
        double actualHookSec;
        try {
            workDir = Files.createTempDirectory("afv-p4b-pkg-");
            videoTemp = mediaHelper.copyManagedMediaToTemp(
                    projectId, masterMediaId, actor, "afv-p4b-pkg-src-", ".mp4");
            complianceVideo.verify(projectId, req.episodeId(), signed.ticket(), videoTemp, () -> {
            });
            probe = mediaHelper.probeFile(videoTemp);
            aspectMatched = safeZoneHelper.isAspectRatioMatched(probe.width(), probe.height(), zone);
            double duration = probe.durationSec() > 0 ? probe.durationSec() : 1.0;

            List<Phase4bSafeZoneAndRetentionHelper.ExtractedFrame> frames =
                    safeZoneHelper.extractKeyframesFromVideo(videoTemp, duration, 3, workDir);
            frames.sort(Comparator.comparingDouble(
                    Phase4bSafeZoneAndRetentionHelper.ExtractedFrame::contrastScore).reversed());
            Phase4bSafeZoneAndRetentionHelper.ExtractedFrame bestFrame = frames.getFirst();
            metrics = safeZoneHelper.analyzeFrameSafeZone(bestFrame.image(), zone);

            Path previewPng = workDir.resolve("safe-zone-preview.png");
            safeZoneHelper.renderSafeZonePreviewPng(bestFrame.image(), zone, metrics, aspectMatched, previewPng);
            previewMediaId = mediaHelper.ingestGuide(
                    projectId, previewPng, "safe-zone-" + zone.profileCode().toLowerCase() + ".png",
                    "image/png", "p4b-sz", actor,
                        ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT, MediaKind.IMAGE).id();

            for (int i = 0; i < frames.size(); i++) {
                var frame = frames.get(i);
                Path coverPng = workDir.resolve("cover-" + (i + 1) + ".png");
                safeZoneHelper.renderCoverCandidatePng(frame.image(), title, badge, i, coverPng);
                String coverMediaId = mediaHelper.ingestGuide(
                        projectId, coverPng, "cover-" + (i + 1) + ".png",
                        "image/png", "p4b-cov", actor,
                        ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT, MediaKind.IMAGE).id();
                covers.add(new CoverCandidateView(
                        i + 1, coverMediaId, frame.timestampSec(), frame.contrastScore(),
                        "封面候选 #" + (i + 1) + "（对比度 " + frame.contrastScore() + "）"));
            }

            Path hookMp4 = workDir.resolve("hook-teaser.mp4");
            actualHookSec = safeZoneHelper.trimHookTeaserMp4(
                    videoTemp, duration, hookSec, probe.hasAudio(), hookMp4);
            complianceVideo.verifyDerivative(projectId, req.episodeId(), signed.ticket(), hookMp4);
            hookTeaserMediaId = mediaHelper.ingestGuide(
                    projectId, hookMp4, "hook-teaser-" + req.episodeId() + ".mp4",
                    "video/mp4", "p4b-hook", actor,
                        ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT, MediaKind.VIDEO).id();
        } catch (IOException ex) {
            throw new SupervisionException(422, "RELEASE_BUNDLE_MEDIA_ERROR",
                    "商业发行包封装失败: " + ex.getMessage(), Map.of());
        } finally {
            mediaHelper.deleteQuietly(videoTemp);
            deleteDirectoryQuietly(workDir);
        }

        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("deliverySnapshot", signed.ticket());
        manifest.put("legalDisclaimer", CompliancePolicyService.DISCLAIMER);
        manifest.put("autoPublishEnabled", false);
        manifest.put("platformProfile", zone.profileCode());
        manifest.put("width", probe.width());
        manifest.put("height", probe.height());
        manifest.put("durationSec", probe.durationSec());
        manifest.put("hookTeaserDurationSec", actualHookSec);
        manifest.put("complianceClean", compliance.clean());
        manifest.put("flaggedKeywords", compliance.flaggedKeywords());
        manifest.put("modelProvenance", modelCodes);
        manifest.put("sourceRunId", req.sourceRunId());
        manifest.put("packagedAt", LocalDateTime.now().toString());

        final boolean finalAspect = aspectMatched;
        final Phase4bSafeZoneAndRetentionHelper.SafeZoneMetrics finalMetrics = metrics;
        final String finalPreviewId = previewMediaId;
        final String finalHookId = hookTeaserMediaId;
        final Long actorId = actor == null ? null : actor.userId();
        final String finalStatus = (compliance.clean() && finalAspect && finalMetrics.safeZonePassed())
                ? "PACKAGED"
                : "BLOCKED";

        // 事务外预建治理行，发行包只在复验通过后写入。
        if (governanceMapper != null) {
            governanceMapper.insertIgnoreIfAbsent(projectId, TargetKinds.STORYBOARD_EPISODE, req.episodeId());
        }
        ReleaseBundleView result = runInTransaction(() -> {
            try {
                delivery.release(projectId, req.episodeId(), masterMediaId, signed.ticket());
            } catch (DeliverySnapshotService.Stale stale) {
                return null;
            }
            if (governanceService != null) {
                governanceService.lockRowForUpdate(projectId, TargetKinds.STORYBOARD_EPISODE, req.episodeId());
            }
            if (leaseService != null) {
                leaseService.requireWriteAllowed(projectId, TargetKinds.STORYBOARD_EPISODE, req.episodeId(), effHolderId);
            }
            if (governanceService != null) {
                governanceService.requireWritable(
                        projectId, TargetKinds.STORYBOARD_EPISODE, req.episodeId(),
                        false, false, effOverrideToken, humanAction);
            }
            bundleMapper.insertIgnoreIfAbsent(projectId, req.episodeId(), zone.profileCode(), masterMediaId);
            ReleasePackageBundleEntity locked = bundleMapper.selectForUpdate(
                    projectId, req.episodeId(), zone.profileCode());
            locked.setMasterVideoMediaId(masterMediaId);
            locked.setAspectRatioMatched(finalAspect ? 1 : 0);
            locked.setSafeZonePassed(finalMetrics.safeZonePassed() && finalAspect ? 1 : 0);
            locked.setSubtitleOcclusionRisk(Phase4bSafeZoneAndRetentionHelper.bd4(finalMetrics.subtitleOcclusionRisk()));
            locked.setSubjectRoiOcclusionRisk(Phase4bSafeZoneAndRetentionHelper.bd4(finalMetrics.subjectRoiOcclusionRisk()));
            locked.setSafeZonePreviewMediaId(finalPreviewId);
            locked.setCoverCandidatesJson(json.write(covers));
            locked.setHookTeaserMediaId(finalHookId);
            locked.setComplianceManifestJson(json.write(manifest));
            locked.setBundleStatus(finalStatus);
            locked.setUpdatedAt(LocalDateTime.now());
            bundleMapper.updateById(locked);

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("bundleId", locked.getId());
            payload.put("episodeId", req.episodeId());
            payload.put("platformProfile", zone.profileCode());
            payload.put("bundleStatus", finalStatus);
            payload.put("safeZonePassed", finalMetrics.safeZonePassed() && finalAspect);
            payload.put("complianceClean", compliance.clean());
            payload.put("coverCount", covers.size());
            payload.put("hookTeaserMediaId", finalHookId);
            payload.put("actorId", actorId);
            eventOutboxService.publishEvent(
                    projectId, null, Phase2bEventTypes.RELEASE_BUNDLE_PACKAGED,
                    "releasePackageBundle", locked.getId(), payload);

            return toBundleView(locked);
        });
        if (result == null) {
            throw new DeliverySnapshotService.Stale();
        }
        return result;
    }

    public List<ReleaseBundleView> listReleaseBundles(Long projectId, Long episodeId) {
        ownershipHelper.verifyOptionalEpisodeOwnership(projectId, episodeId);
        var query = Wrappers.<ReleasePackageBundleEntity>lambdaQuery()
                .eq(ReleasePackageBundleEntity::getProjectId, projectId);
        if (episodeId != null) {
            query.eq(ReleasePackageBundleEntity::getEpisodeId, episodeId);
        }
        query.orderByDesc(ReleasePackageBundleEntity::getUpdatedAt)
                .orderByDesc(ReleasePackageBundleEntity::getId);
        return bundleMapper.selectList(query).stream().map(this::toBundleView).toList();
    }

    public RetentionCurveView ingestRetentionTelemetry(Long projectId, IngestRetentionRequest req) {
        return ingestRetentionTelemetry(projectId, req, false);
    }

    public RetentionCurveView ingestRetentionTelemetry(Long projectId, IngestRetentionRequest req, boolean humanAction) {
        if (req == null) {
            throw SupervisionException.invalid("留存遥测参数不能为空");
        }
        ownershipHelper.requireOwnedStoryboardEpisode(projectId, req.episodeId());
        String profile = safeZoneHelper.requirePlatformZone(req.platformProfile()).profileCode();
        long sampleViews = req.sampleViews() == null ? 0L : req.sampleViews();
        if (sampleViews < 0) {
            throw SupervisionException.invalid("sampleViews 不能为负数");
        }
        double hook3s = validateRate(req.hook3sRetentionRate(), "hook3sRetentionRate");
        double completion = validateRate(req.completionRate(), "completionRate");
        double paywall = validateRate(req.paywallConversionRate(), "paywallConversionRate");
        if (req.timecodeBuckets() == null || req.timecodeBuckets().isEmpty()) {
            throw SupervisionException.invalid("timecodeBuckets 不能为空");
        }
        List<TimecodeBucket> normalizedBuckets = new ArrayList<>();
        for (TimecodeBucket bucket : req.timecodeBuckets()) {
            if (bucket == null || bucket.startMs() < 0 || bucket.endMs() <= bucket.startMs()) {
                throw SupervisionException.invalid("留存时间桶必须满足 0 <= startMs < endMs");
            }
            double pct = Phase4bSafeZoneAndRetentionHelper.requireFinite(bucket.retentionPct(), "retentionPct");
            if (pct < 0.0 || pct > 100.0) {
                throw SupervisionException.invalid("retentionPct 必须在 [0, 100] 范围内");
            }
            normalizedBuckets.add(new TimecodeBucket(bucket.startMs(), bucket.endMs(),
                    Phase4bSafeZoneAndRetentionHelper.round2(pct)));
        }
        normalizedBuckets.sort(Comparator.comparingLong(TimecodeBucket::startMs));

        String effHolderId = resolveHolderId(req.holderId());
        String effOverrideToken = resolveOverrideToken(req.overrideToken());

        // 事务外预初始化治理行与遥测行，杜绝加锁事务内嵌套 REQUIRES_NEW
        if (governanceMapper != null) {
            governanceMapper.insertIgnoreIfAbsent(projectId, TargetKinds.STORYBOARD_EPISODE, req.episodeId());
        }
        telemetryMapper.insertIgnoreIfAbsent(projectId, req.episodeId(), profile);

        return runInTransaction(() -> {
            if (governanceService != null) {
                governanceService.lockRowForUpdate(projectId, TargetKinds.STORYBOARD_EPISODE, req.episodeId());
            }
            if (leaseService != null) {
                leaseService.requireWriteAllowed(projectId, TargetKinds.STORYBOARD_EPISODE, req.episodeId(), effHolderId);
            }
            if (governanceService != null) {
                governanceService.requireWritable(
                        projectId, TargetKinds.STORYBOARD_EPISODE, req.episodeId(),
                        false, false, effOverrideToken, humanAction);
            }
            RetentionTelemetryCurveEntity locked = telemetryMapper.selectForUpdate(projectId, req.episodeId(), profile);
            locked.setSampleViews(sampleViews);
            locked.setHook3sRetentionRate(Phase4bSafeZoneAndRetentionHelper.bd4(hook3s));
            locked.setCompletionRate(Phase4bSafeZoneAndRetentionHelper.bd4(completion));
            locked.setPaywallConversionRate(Phase4bSafeZoneAndRetentionHelper.bd4(paywall));
            locked.setTimecodeBucketsJson(json.write(normalizedBuckets));
            locked.setUpdatedAt(LocalDateTime.now());
            telemetryMapper.updateById(locked);
            return toCurveView(locked);
        });
    }

    public List<RetentionCurveView> listRetentionCurves(Long projectId, Long episodeId) {
        ownershipHelper.verifyOptionalEpisodeOwnership(projectId, episodeId);
        var query = Wrappers.<RetentionTelemetryCurveEntity>lambdaQuery()
                .eq(RetentionTelemetryCurveEntity::getProjectId, projectId);
        if (episodeId != null) {
            query.eq(RetentionTelemetryCurveEntity::getEpisodeId, episodeId);
        }
        query.orderByDesc(RetentionTelemetryCurveEntity::getUpdatedAt);
        return telemetryMapper.selectList(query).stream().map(this::toCurveView).toList();
    }

    public List<ShotAttributionView> analyzeRetentionAttribution(Long projectId, AnalyzeAttributionRequest req) {
        return analyzeRetentionAttribution(projectId, req, false);
    }

    public List<ShotAttributionView> analyzeRetentionAttribution(Long projectId, AnalyzeAttributionRequest req,
                                                                 boolean humanAction) {
        if (req == null) {
            throw SupervisionException.invalid("留存归因参数不能为空");
        }
        RetentionTelemetryCurveEntity initialCurve;
        if (req.telemetryId() != null) {
            initialCurve = ownershipHelper.requireOwnedTelemetry(projectId, req.telemetryId());
        } else {
            ownershipHelper.requireOwnedStoryboardEpisode(projectId, req.episodeId());
            String profile = safeZoneHelper.requirePlatformZone(req.platformProfile()).profileCode();
            initialCurve = telemetryMapper.selectOne(Wrappers.<RetentionTelemetryCurveEntity>lambdaQuery()
                    .eq(RetentionTelemetryCurveEntity::getProjectId, projectId)
                    .eq(RetentionTelemetryCurveEntity::getEpisodeId, req.episodeId())
                    .eq(RetentionTelemetryCurveEntity::getPlatformProfile, profile));
            if (initialCurve == null) {
                throw SupervisionException.notFound("未找到对应的留存曲线，请先调用 telemetry ingest");
            }
        }

        boolean writeBack = Boolean.TRUE.equals(req.writeBackRecipeWeights());
        Map<Long, Long> explicitBindings = req.shotRecipeBindings() == null
                ? Map.of()
                : req.shotRecipeBindings();
        // 预先校验绑定配方的跨项目归属；writeBack=true 时严禁反写 GLOBAL 或跨项目共享配方
        for (Long recipeId : explicitBindings.values()) {
            if (recipeId != null) {
                ShotRecipeEntity recipe = ownershipHelper.requireOwnedOrGlobalRecipe(projectId, recipeId);
                if (writeBack && ("GLOBAL".equalsIgnoreCase(recipe.getScope())
                        || !Objects.equals(recipe.getProjectId(), projectId))) {
                    throw new SupervisionException(403, "ACCESS_DENIED",
                            "禁止通过项目留存归因反写 GLOBAL 或跨项目共享镜头配方",
                            Map.of("recipeId", String.valueOf(recipeId), "projectId", String.valueOf(projectId)));
                }
            }
        }

        String effHolderId = resolveHolderId(req.holderId());
        String effOverrideToken = resolveOverrideToken(req.overrideToken());
        Long targetEpisodeId = initialCurve.getEpisodeId();
        String targetProfile = initialCurve.getPlatformProfile();

        if (writeBack && governanceMapper != null) {
            governanceMapper.insertIgnoreIfAbsent(projectId, TargetKinds.STORYBOARD_EPISODE, targetEpisodeId);
        }

        return runInTransaction(() -> {
            if (writeBack) {
                if (governanceService != null) {
                    governanceService.lockRowForUpdate(projectId, TargetKinds.STORYBOARD_EPISODE, targetEpisodeId);
                }
                if (leaseService != null) {
                    leaseService.requireWriteAllowed(
                            projectId, TargetKinds.STORYBOARD_EPISODE, targetEpisodeId, effHolderId);
                }
                if (governanceService != null) {
                    governanceService.requireWritable(
                            projectId, TargetKinds.STORYBOARD_EPISODE, targetEpisodeId,
                            false, false, effOverrideToken, humanAction);
                }
            }

            // 严格串行锁：锁定当前遥测曲线行，保证同一 (telemetryId, shotId) 重复归因绝对幂等
            RetentionTelemetryCurveEntity curve = telemetryMapper.selectForUpdate(
                    projectId, targetEpisodeId, targetProfile);
            if (curve == null) {
                throw SupervisionException.notFound("留存曲线不存在或已被删除");
            }

            List<TimecodeBucket> buckets = readBuckets(curve.getTimecodeBucketsJson());
            if (buckets.isEmpty()) {
                return List.of();
            }

            List<ShotWindow> windows = resolveShotWindows(projectId, curve.getEpisodeId());
            if (windows.isEmpty()) {
                throw SupervisionException.invalid("该分集尚未建立分镜或时间线镜头时序");
            }
            Map<Long, String> beatTypeByShot = loadBeatTypeByShot(projectId);

            // 读取该曲线上次已应用的归因记录，用于计算净差值（严禁重复叠加双倍权重）
            List<RetentionShotAttributionEntity> previousRows = attributionMapper.selectList(
                    Wrappers.<RetentionShotAttributionEntity>lambdaQuery()
                            .eq(RetentionShotAttributionEntity::getProjectId, projectId)
                            .eq(RetentionShotAttributionEntity::getTelemetryId, curve.getId()));
            boolean hasAppliedBaseline = previousRows.stream().anyMatch(prev ->
                    prev.getLinkedRecipeId() != null
                            && prev.getRecipeWeightDelta() != null
                            && Math.abs(prev.getRecipeWeightDelta().doubleValue()) > 1e-9);
            boolean persistRows = writeBack || !hasAppliedBaseline;
            TreeMap<Long, RecipeDeltaAcc> recipeAdjustments = new TreeMap<>();
            if (writeBack) {
                for (RetentionShotAttributionEntity prev : previousRows) {
                    Long prevRecipeId = prev.getLinkedRecipeId();
                    double prevDelta = prev.getRecipeWeightDelta() == null
                            ? 0.0
                            : prev.getRecipeWeightDelta().doubleValue();
                    if (prevRecipeId != null && Math.abs(prevDelta) > 1e-9) {
                        ShotRecipeEntity prevRecipe = ownershipHelper.requireOwnedOrGlobalRecipe(projectId, prevRecipeId);
                        if ("GLOBAL".equalsIgnoreCase(prevRecipe.getScope())
                                || !Objects.equals(prevRecipe.getProjectId(), projectId)) {
                            continue;
                        }
                        RecipeDeltaAcc acc = recipeAdjustments.computeIfAbsent(prevRecipeId, k -> new RecipeDeltaAcc());
                        acc.scoreDelta -= prevDelta;
                        if (prevDelta > 0.0) {
                            acc.approvedDelta -= 1;
                        } else {
                            acc.rejectedDelta -= 1;
                        }
                    }
                }
            }

            // 仅在允许落库时替换旧归因记录；若已有已反写权重基线而本次为 writeBack=false 预演，保留基线以免破坏后续幂等回滚
            if (persistRows) {
                attributionMapper.delete(Wrappers.<RetentionShotAttributionEntity>lambdaQuery()
                        .eq(RetentionShotAttributionEntity::getProjectId, projectId)
                        .eq(RetentionShotAttributionEntity::getTelemetryId, curve.getId()));
            }

            List<RetentionShotAttributionEntity> saved = new ArrayList<>();
            LocalDateTime now = LocalDateTime.now();

            for (ShotWindow window : windows) {
                double startPct = interpolateRetention(buckets, window.startMs());
                double endPct = interpolateRetention(buckets, window.endMs());
                double deltaPct = Phase4bSafeZoneAndRetentionHelper.round4(endPct - startPct);

                String attrClass;
                double computedWeightDelta;
                String recommendation;
                if (window.startMs() < 5000L && deltaPct >= -2.0) {
                    attrClass = "VIRAL_HOOK_PEAK";
                    computedWeightDelta = 0.08;
                    recommendation = "黄金开场高留存镜头，建议沉淀为项目标准 Hook 配方并优先复用。";
                } else if (deltaPct <= -8.0) {
                    attrClass = "DROP_OFF_SPIKE";
                    computedWeightDelta = -0.10;
                    recommendation = "明显掉人断崖（" + deltaPct + "%），建议收紧时长、前置冲突或改用 S 级强动态运镜。";
                } else if (deltaPct >= 0.0) {
                    attrClass = "HIGH_HOLD";
                    computedWeightDelta = 0.05;
                    recommendation = "高留存承接镜头，保持当前节奏密度与情绪衔接。";
                } else {
                    attrClass = "DRAG_ZONE";
                    computedWeightDelta = -0.04;
                    recommendation = "轻微流失拖拽区（" + deltaPct + "%），建议插入动作反打或压缩纯对白停顿。";
                }

                Long linkedRecipeId = explicitBindings.get(window.shotId());
                String linkedBeatType = beatTypeByShot.get(window.shotId());
                double appliedDelta = (writeBack && linkedRecipeId != null && shotRecipeMapper != null)
                        ? computedWeightDelta
                        : 0.0;

                if (appliedDelta != 0.0) {
                    RecipeDeltaAcc acc = recipeAdjustments.computeIfAbsent(linkedRecipeId, k -> new RecipeDeltaAcc());
                    acc.scoreDelta += appliedDelta;
                    if (appliedDelta > 0.0) {
                        acc.approvedDelta += 1;
                    } else {
                        acc.rejectedDelta += 1;
                    }
                }

                RetentionShotAttributionEntity row = RetentionShotAttributionEntity.builder()
                        .projectId(projectId)
                        .telemetryId(curve.getId())
                        .episodeId(curve.getEpisodeId())
                        .shotId(window.shotId())
                        .startMs(window.startMs())
                        .endMs(window.endMs())
                        .retentionDeltaPct(BigDecimal.valueOf(deltaPct).setScale(4, RoundingMode.HALF_UP))
                        .attributionClass(attrClass)
                        .linkedBeatType(linkedBeatType)
                        .linkedRecipeId(linkedRecipeId)
                        .recipeWeightDelta(Phase4bSafeZoneAndRetentionHelper.bd4(appliedDelta))
                        .playbookRecommendation(recommendation)
                        .createdAt(now)
                        .build();
                if (persistRows) {
                    attributionMapper.insert(row);
                }
                saved.add(row);
            }

            // 闭环 L：按 recipeId ASC 顺序应用净差值反写当前项目专属 ShotRecipe 商业权重（严禁污染 GLOBAL 或跨项目配方）
            if (writeBack && shotRecipeMapper != null) {
                for (Map.Entry<Long, RecipeDeltaAcc> entry : recipeAdjustments.entrySet()) {
                    RecipeDeltaAcc acc = entry.getValue();
                    if (Math.abs(acc.scoreDelta) <= 1e-9 && acc.approvedDelta == 0 && acc.rejectedDelta == 0) {
                        continue;
                    }
                    ShotRecipeEntity recipe = shotRecipeMapper.selectByIdForUpdate(entry.getKey());
                    if (recipe == null || "GLOBAL".equalsIgnoreCase(recipe.getScope())
                            || !Objects.equals(recipe.getProjectId(), projectId)) {
                        continue;
                    }
                    int nextApproved = Math.max(0,
                            (recipe.getApprovedCount() == null ? 0 : recipe.getApprovedCount()) + acc.approvedDelta);
                    int nextRejected = Math.max(0,
                            (recipe.getRejectedCount() == null ? 0 : recipe.getRejectedCount()) + acc.rejectedDelta);
                    double curScore = recipe.getWinRateScore() == null ? 0.5 : recipe.getWinRateScore().doubleValue();
                    double nextScore = Phase4bSafeZoneAndRetentionHelper.clamp01(curScore + acc.scoreDelta);
                    recipe.setApprovedCount(nextApproved);
                    recipe.setRejectedCount(nextRejected);
                    recipe.setWinRateScore(BigDecimal.valueOf(nextScore).setScale(4, RoundingMode.HALF_UP));
                    recipe.setUpdateTime(now);
                    shotRecipeMapper.updateById(recipe);
                }
            }
            return saved.stream().map(this::toAttributionView).toList();
        });
    }

    private static final class RecipeDeltaAcc {
        double scoreDelta;
        int approvedDelta;
        int rejectedDelta;
    }

    public PlaybookRecommendationView getRetentionPlaybookRecommendations(Long projectId, Long episodeId) {
        ownershipHelper.verifyOptionalEpisodeOwnership(projectId, episodeId);
        var query = Wrappers.<RetentionShotAttributionEntity>lambdaQuery()
                .eq(RetentionShotAttributionEntity::getProjectId, projectId);
        if (episodeId != null) {
            query.eq(RetentionShotAttributionEntity::getEpisodeId, episodeId);
        }
        List<RetentionShotAttributionEntity> all = attributionMapper.selectList(query);
        int viral = 0;
        int drops = 0;
        int drags = 0;
        List<ShotAttributionView> hooks = new ArrayList<>();
        List<ShotAttributionView> dropOffs = new ArrayList<>();
        Set<String> recs = new LinkedHashSet<>();

        for (RetentionShotAttributionEntity row : all) {
            ShotAttributionView view = toAttributionView(row);
            switch (row.getAttributionClass()) {
                case "VIRAL_HOOK_PEAK" -> {
                    viral++;
                    hooks.add(view);
                }
                case "DROP_OFF_SPIKE" -> {
                    drops++;
                    dropOffs.add(view);
                }
                case "DRAG_ZONE" -> drags++;
                default -> {
                    // HIGH_HOLD 仅计入总数
                }
            }
            if (row.getPlaybookRecommendation() != null && !row.getPlaybookRecommendation().isBlank()) {
                recs.add(row.getPlaybookRecommendation());
            }
        }
        hooks.sort(Comparator.comparingDouble(ShotAttributionView::retentionDeltaPct).reversed());
        dropOffs.sort(Comparator.comparingDouble(ShotAttributionView::retentionDeltaPct));
        return new PlaybookRecommendationView(
                projectId,
                episodeId,
                all.size(),
                viral,
                drops,
                drags,
                new ArrayList<>(recs),
                hooks.stream().limit(5).toList(),
                dropOffs.stream().limit(5).toList());
    }

    private record ShotWindow(Long shotId, long startMs, long endMs) {
    }

    private List<ShotWindow> resolveShotWindows(Long projectId, Long episodeId) {
        if (timelineManifestMapper != null) {
            TimelineManifestEntity manifest = timelineManifestMapper.selectOne(
                    Wrappers.<TimelineManifestEntity>lambdaQuery()
                            .eq(TimelineManifestEntity::getProjectId, projectId)
                            .eq(TimelineManifestEntity::getEpisodeId, episodeId)
                            .orderByDesc(TimelineManifestEntity::getUpdateTime)
                            .last("LIMIT 1"));
            if (manifest != null && manifest.getTimecodeMapJson() != null
                    && !manifest.getTimecodeMapJson().isBlank()) {
                List<Map<String, Object>> entries = json.read(manifest.getTimecodeMapJson(), MAP_LIST);
                if (entries != null && !entries.isEmpty()) {
                    List<ShotWindow> fromManifest = new ArrayList<>();
                    for (Map<String, Object> e : entries) {
                        Long shotId = longVal(e.get("shotId"));
                        Long startMs = longVal(e.get("startMs"));
                        Long endMs = longVal(e.get("endMs"));
                        if (startMs == null && e.get("startSec") instanceof Number n) {
                            startMs = Math.round(n.doubleValue() * 1000.0);
                        }
                        if (endMs == null && e.get("endSec") instanceof Number n) {
                            endMs = Math.round(n.doubleValue() * 1000.0);
                        }
                        if (shotId != null && startMs != null && endMs != null && endMs > startMs) {
                            fromManifest.add(new ShotWindow(shotId, startMs, endMs));
                        }
                    }
                    if (!fromManifest.isEmpty()) {
                        return fromManifest;
                    }
                }
            }
        }
        List<StoryboardItem> shots = ownershipHelper.listProjectShots(projectId, List.of(episodeId));
        List<ShotWindow> windows = new ArrayList<>();
        long cursor = 0L;
        for (StoryboardItem shot : shots) {
            double durSec = shot.getDuration() == null || shot.getDuration().doubleValue() <= 0
                    ? 3.0
                    : shot.getDuration().doubleValue();
            long durMs = Math.max(500L, Math.round(durSec * 1000.0));
            windows.add(new ShotWindow(shot.getId(), cursor, cursor + durMs));
            cursor += durMs;
        }
        return windows;
    }

    private double interpolateRetention(List<TimecodeBucket> buckets, long targetMs) {
        if (targetMs <= buckets.getFirst().startMs()) {
            return buckets.getFirst().retentionPct();
        }
        for (TimecodeBucket b : buckets) {
            if (targetMs >= b.startMs() && targetMs <= b.endMs()) {
                return b.retentionPct();
            }
        }
        return buckets.getLast().retentionPct();
    }

    private Map<Long, String> loadBeatTypeByShot(Long projectId) {
        Map<Long, String> map = new LinkedHashMap<>();
        if (narrativeBeatMapper == null) {
            return map;
        }
        for (NarrativeBeatNodeEntity node : narrativeBeatMapper.selectList(
                Wrappers.<NarrativeBeatNodeEntity>lambdaQuery()
                        .eq(NarrativeBeatNodeEntity::getProjectId, projectId))) {
            if (node.getLinkedShotIdsJson() == null || node.getLinkedShotIdsJson().isBlank()) {
                continue;
            }
            List<Long> shotIds = json.read(node.getLinkedShotIdsJson(), LONG_LIST);
            if (shotIds == null) {
                continue;
            }
            for (Long shotId : shotIds) {
                if (shotId != null) {
                    map.putIfAbsent(shotId, node.getBeatType());
                }
            }
        }
        return map;
    }

    private List<String> collectModelCodesForEpisode(Long projectId, Long episodeId) {
        Set<String> codes = new LinkedHashSet<>();
        if (routingPlanMapper != null) {
            for (ShotTierRoutingPlanEntity plan : routingPlanMapper.selectList(
                    Wrappers.<ShotTierRoutingPlanEntity>lambdaQuery()
                            .eq(ShotTierRoutingPlanEntity::getProjectId, projectId)
                            .eq(ShotTierRoutingPlanEntity::getEpisodeId, episodeId))) {
                if (plan.getSelectedModelCode() != null && !plan.getSelectedModelCode().isBlank()) {
                    codes.add(plan.getSelectedModelCode());
                }
            }
        }
        return new ArrayList<>(codes);
    }

    private double validateRate(Double value, String fieldName) {
        if (value == null) {
            return 0.0;
        }
        double finite = Phase4bSafeZoneAndRetentionHelper.requireFinite(value, fieldName);
        if (finite < 0.0 || finite > 1.0) {
            throw SupervisionException.invalid(fieldName + " 必须在 [0, 1] 范围内");
        }
        return finite;
    }

    private String resolveHolderId(String raw) {
        if (raw != null && !raw.isBlank()) {
            return raw.trim();
        }
        return SupervisionRequestContext.current().holderId();
    }

    private String resolveOverrideToken(String raw) {
        if (raw != null && !raw.isBlank()) {
            return raw.trim();
        }
        return SupervisionRequestContext.current().overrideToken();
    }

    private <T> T runInTransaction(Supplier<T> action) {
        if (transactionManager == null) {
            return action.get();
        }
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return template.execute(status -> action.get());
    }

    private void deleteDirectoryQuietly(Path dir) {
        if (dir == null || !Files.exists(dir)) {
            return;
        }
        try (Stream<Path> stream = Files.walk(dir)) {
            stream.sorted(Collections.reverseOrder()).forEach(mediaHelper::deleteQuietly);
        } catch (IOException ignored) {
            // 临时目录清理不影响主流程
        }
    }

    private List<CoverCandidateView> readCovers(String rawJson) {
        if (rawJson == null || rawJson.isBlank()) {
            return List.of();
        }
        List<Map<String, Object>> list = json.read(rawJson, MAP_LIST);
        if (list == null) {
            return List.of();
        }
        List<CoverCandidateView> covers = new ArrayList<>();
        for (Map<String, Object> m : list) {
            int idx = m.get("variantIndex") instanceof Number n ? n.intValue() : 1;
            double ts = m.get("timestampSec") instanceof Number n ? n.doubleValue() : 0.0;
            double cs = m.get("contrastScore") instanceof Number n ? n.doubleValue() : 0.0;
            covers.add(new CoverCandidateView(
                    idx, strVal(m.get("mediaResourceId")), ts, cs, strVal(m.get("label"))));
        }
        return covers;
    }

    private List<TimecodeBucket> readBuckets(String rawJson) {
        if (rawJson == null || rawJson.isBlank()) {
            return List.of();
        }
        List<Map<String, Object>> list = json.read(rawJson, MAP_LIST);
        if (list == null) {
            return List.of();
        }
        List<TimecodeBucket> buckets = new ArrayList<>();
        for (Map<String, Object> m : list) {
            Long s = longVal(m.get("startMs"));
            Long e = longVal(m.get("endMs"));
            double pct = m.get("retentionPct") instanceof Number n ? n.doubleValue() : 0.0;
            if (s != null && e != null && e > s) {
                buckets.add(new TimecodeBucket(s, e, pct));
            }
        }
        buckets.sort(Comparator.comparingLong(TimecodeBucket::startMs));
        return buckets;
    }

    private ReleaseBundleView toBundleView(ReleasePackageBundleEntity entity) {
        Map<String, Object> manifest = (entity.getComplianceManifestJson() == null
                || entity.getComplianceManifestJson().isBlank())
                ? Map.of()
                : json.read(entity.getComplianceManifestJson(), MAP_TYPE);
        return new ReleaseBundleView(
                entity.getId(),
                entity.getProjectId(),
                entity.getEpisodeId(),
                entity.getPlatformProfile(),
                entity.getMasterVideoMediaId(),
                Integer.valueOf(1).equals(entity.getAspectRatioMatched()),
                Integer.valueOf(1).equals(entity.getSafeZonePassed()),
                entity.getSubtitleOcclusionRisk() == null ? 0.0 : entity.getSubtitleOcclusionRisk().doubleValue(),
                entity.getSubjectRoiOcclusionRisk() == null ? 0.0 : entity.getSubjectRoiOcclusionRisk().doubleValue(),
                entity.getSafeZonePreviewMediaId(),
                readCovers(entity.getCoverCandidatesJson()),
                entity.getHookTeaserMediaId(),
                manifest == null ? Map.of() : manifest,
                entity.getBundleStatus(),
                entity.getUpdatedAt());
    }

    private RetentionCurveView toCurveView(RetentionTelemetryCurveEntity entity) {
        return new RetentionCurveView(
                entity.getId(),
                entity.getProjectId(),
                entity.getEpisodeId(),
                entity.getPlatformProfile(),
                entity.getSampleViews() == null ? 0L : entity.getSampleViews(),
                entity.getHook3sRetentionRate() == null ? 0.0 : entity.getHook3sRetentionRate().doubleValue(),
                entity.getCompletionRate() == null ? 0.0 : entity.getCompletionRate().doubleValue(),
                entity.getPaywallConversionRate() == null ? 0.0 : entity.getPaywallConversionRate().doubleValue(),
                readBuckets(entity.getTimecodeBucketsJson()),
                entity.getUpdatedAt());
    }

    private ShotAttributionView toAttributionView(RetentionShotAttributionEntity entity) {
        return new ShotAttributionView(
                entity.getId(),
                entity.getProjectId(),
                entity.getTelemetryId(),
                entity.getEpisodeId(),
                entity.getShotId(),
                entity.getStartMs() == null ? 0L : entity.getStartMs(),
                entity.getEndMs() == null ? 0L : entity.getEndMs(),
                entity.getRetentionDeltaPct() == null ? 0.0 : entity.getRetentionDeltaPct().doubleValue(),
                entity.getAttributionClass(),
                entity.getLinkedBeatType(),
                entity.getLinkedRecipeId(),
                entity.getRecipeWeightDelta() == null ? 0.0 : entity.getRecipeWeightDelta().doubleValue(),
                entity.getPlaybookRecommendation(),
                entity.getCreatedAt());
    }

    private String strVal(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private Long longVal(Object v) {
        return v instanceof Number n ? n.longValue() : null;
    }

    private static <T> T getIfAvailable(ObjectProvider<T> provider) {
        return provider == null ? null : provider.getIfAvailable();
    }
}

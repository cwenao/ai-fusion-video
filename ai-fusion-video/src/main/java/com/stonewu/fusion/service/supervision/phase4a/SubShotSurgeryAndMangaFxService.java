package com.stonewu.fusion.service.supervision.phase4a;

import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.supervision.ArtifactPurpose;
import com.stonewu.fusion.service.supervision.StoryboardMutationGateway;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.phase4a.MangaFxLayerSpecEntity;
import com.stonewu.fusion.entity.supervision.phase4a.SubShotSurgeryPlanEntity;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.MangaFxLayerSpecMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.SubShotSurgeryPlanMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.storyboard.ShotVideoState;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.SupervisionRequestContext;
import com.stonewu.fusion.service.supervision.TargetGovernanceService.RenderLock;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
import com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 能力 2：L1.5 亚镜头时空冻结微创续接与声明式漫剧原生分格/动效合成器。
 */
@Service
public class SubShotSurgeryAndMangaFxService {
    @Autowired
    private StoryboardMutationGateway gateway;

    private static final Set<String> VALID_STRATEGIES = Set.of(
            "TAIL_BRIDGE_GEN", "MID_IMPACT_MASK_BRIDGE", "SPEED_RAMP_TRIM");
    private static final Set<String> VALID_PANEL_LAYOUTS = Set.of(
            "FULL", "DUAL_DIAGONAL_CLASH", "TRIPLE_STEP_ZOOM", "INSET_REACTION_PIP");
    private static final Set<String> VALID_SPEEDLINES = Set.of(
            "NONE", "RADIAL_FOCUS", "DIRECTIONAL_RUSH");
    private static final Set<String> VALID_MOOD_LUTS = Set.of(
            "NONE", "MEMORY_DESAT_COOL", "AWAKEN_CRIMSON_CONTRAST", "DREAM_SOFT_BLOOM");

    private static final TypeReference<List<Phase4aMediaCompositorHelper.TimeRangeMs>> RANGE_LIST =
            new TypeReference<>() {
            };
    private static final TypeReference<List<Phase4aMediaCompositorHelper.ImpactFlashFrame>> FLASH_LIST =
            new TypeReference<>() {
            };
    private static final TypeReference<List<Phase4aMediaCompositorHelper.ShakeSegment>> SHAKE_LIST =
            new TypeReference<>() {
            };
    private static final TypeReference<List<Phase4aMediaCompositorHelper.OnomatopoeiaItem>> ONO_LIST =
            new TypeReference<>() {
            };
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };

    private final SubShotSurgeryPlanMapper surgeryMapper;
    private final MangaFxLayerSpecMapper fxMapper;
    private final StoryboardItemMapper storyboardItemMapper;
    private final AnimaticAndTimelineService animaticAndTimelineService;
    private final ReactiveEventOutboxService eventOutboxService;
    private final Phase4aOwnershipHelper ownership;
    private final Phase2aManagedMediaHelper mediaHelper;
    private final Phase4aMediaCompositorHelper compositor;
    private final PlatformTransactionManager transactionManager;
    private final CanvasJson json;

    @Autowired
    public SubShotSurgeryAndMangaFxService(
            SubShotSurgeryPlanMapper surgeryMapper,
            MangaFxLayerSpecMapper fxMapper,
            ObjectProvider<StoryboardItemMapper> storyboardItemMapperProvider,
            ObjectProvider<AnimaticAndTimelineService> animaticAndTimelineServiceProvider,
            ObjectProvider<ReactiveEventOutboxService> eventOutboxServiceProvider,
            Phase4aOwnershipHelper ownership,
            Phase2aManagedMediaHelper mediaHelper,
            Phase4aMediaCompositorHelper compositor,
            PlatformTransactionManager transactionManager,
            CanvasJson json) {
        this.surgeryMapper = surgeryMapper;
        this.fxMapper = fxMapper;
        this.storyboardItemMapper = storyboardItemMapperProvider == null
                ? null : storyboardItemMapperProvider.getIfAvailable();
        this.animaticAndTimelineService = animaticAndTimelineServiceProvider == null
                ? null : animaticAndTimelineServiceProvider.getIfAvailable();
        this.eventOutboxService = eventOutboxServiceProvider == null
                ? null : eventOutboxServiceProvider.getIfAvailable();
        this.ownership = ownership;
        this.mediaHelper = mediaHelper;
        this.compositor = compositor;
        this.transactionManager = transactionManager;
        this.json = json;
    }

    public SubShotSurgeryAndMangaFxService(
            SubShotSurgeryPlanMapper surgeryMapper,
            MangaFxLayerSpecMapper fxMapper,
            StoryboardItemMapper storyboardItemMapper,
            Phase4aOwnershipHelper ownership,
            Phase2aManagedMediaHelper mediaHelper,
            Phase4aMediaCompositorHelper compositor,
            PlatformTransactionManager transactionManager,
            CanvasJson json) {
        this.surgeryMapper = surgeryMapper;
        this.fxMapper = fxMapper;
        this.storyboardItemMapper = storyboardItemMapper;
        this.animaticAndTimelineService = null;
        this.eventOutboxService = null;
        this.ownership = ownership;
        this.mediaHelper = mediaHelper;
        this.compositor = compositor;
        this.transactionManager = transactionManager;
        this.json = json;
    }

    private record ShotSnapshot(Long id, String videoUrl, String generatedVideoUrl, Integer version) {
        static ShotSnapshot of(StoryboardItem shot) {
            return new ShotSnapshot(shot.getId(), shot.getVideoUrl(), shot.getGeneratedVideoUrl(), shot.getVersion());
        }
    }

    private StoryboardItem lockRenderTarget(Long projectId, ShotSnapshot original, RenderLock initialLock,
                                             String holder, String token, boolean humanAction) {
        gateway.lockContent(projectId, original.id());
        StoryboardItem current = ownership.lockForRender(projectId, original.id(), initialLock, holder, token, humanAction);
        if (!original.equals(ShotSnapshot.of(current))) {
            throw new SupervisionException(409, "SHOT_SOURCE_CHANGED", "镜头已更新，请重新渲染",
                    Map.of("shotId", original.id()));
        }
        return current;
    }

    private void replaceVideo(Long projectId, CanvasActor actor, StoryboardItem current, String mediaId) {
        String ref = MediaReference.of(mediaId);
        gateway.revise(projectId, current.getId(), current.getVersion(), Map.of(
                "video_url", ref, "generated_video_url", ref,
                "video_review_status", ShotVideoState.PENDING, "video_locked", false), actor.userId());
    }

    private AnimaticAndTimelineService.HotSwapResult refreshTimeline(
            Long projectId, StoryboardItem shot, String mediaId, CanvasActor actor, boolean humanAction) {
        // 当前事务已锁定并授权同一镜头，时间线回填不得再次消费单次授权。
        return SupervisionRequestContext.runAsTrustedSystemWriteback(() ->
                animaticAndTimelineService.refreshShotMediaOnTimeline(
                        projectId, shot.getStoryboardEpisodeId(), shot.getId(), mediaId, null,
                        actor == null ? null : actor.userId(), humanAction));
    }

    public record SurgeryPlanCreateRequest(
            Long shotId,
            String sourceVideoMediaId,
            List<Phase4aMediaCompositorHelper.TimeRangeMs> keepRanges,
            List<Phase4aMediaCompositorHelper.TimeRangeMs> defectRanges,
            String surgeryStrategy,
            String diagnosisNote,
            String holderId,
            String overrideToken) {
    }

    public record SurgeryPlanView(
            Long id,
            Long projectId,
            Long shotId,
            String sourceVideoMediaId,
            List<Phase4aMediaCompositorHelper.TimeRangeMs> keepRanges,
            List<Phase4aMediaCompositorHelper.TimeRangeMs> defectRanges,
            String surgeryStrategy,
            String extractedBridgeAnchorMediaId,
            String bridgeClipMediaId,
            String splicedOutputMediaId,
            double savedComputePct,
            String status,
            String diagnosisNote,
            LocalDateTime updatedAt) {
    }

    public record SurgerySpliceRequest(
            String bridgeClipMediaId,
            Double speedFactor,
            Boolean applyToShot,
            Boolean applyToTimeline,
            String holderId,
            String overrideToken) {
        public SurgerySpliceRequest(
                String bridgeClipMediaId,
                Double speedFactor,
                Boolean applyToShot,
                String holderId,
                String overrideToken) {
            this(bridgeClipMediaId, speedFactor, applyToShot, false, holderId, overrideToken);
        }
    }

    public record MangaFxSpecUpsertRequest(
            Long shotId,
            String panelLayout,
            String speedlineStyle,
            List<Phase4aMediaCompositorHelper.ImpactFlashFrame> impactFlashFrames,
            List<Phase4aMediaCompositorHelper.ShakeSegment> cameraShakeCurve,
            List<Phase4aMediaCompositorHelper.OnomatopoeiaItem> onomatopoeiaItems,
            String moodLutPreset,
            List<String> partnerMediaIds,
            String holderId,
            String overrideToken) {
    }

    public record MangaFxSpecView(
            Long id,
            Long projectId,
            Long shotId,
            String panelLayout,
            String speedlineStyle,
            List<Phase4aMediaCompositorHelper.ImpactFlashFrame> impactFlashFrames,
            List<Phase4aMediaCompositorHelper.ShakeSegment> cameraShakeCurve,
            List<Phase4aMediaCompositorHelper.OnomatopoeiaItem> onomatopoeiaItems,
            String moodLutPreset,
            List<String> partnerMediaIds,
            String renderedFxMediaId,
            boolean appliedToTimeline,
            LocalDateTime updatedAt) {
    }

    public record MangaFxRenderRequest(
            Long shotId,
            String sourceVideoMediaId,
            Integer width,
            Integer height,
            Integer fps,
            Boolean applyToTimeline,
            String holderId,
            String overrideToken) {
    }

    public List<SurgeryPlanView> listSurgeryPlans(Long projectId, Long shotId) {
        ownership.requireProjectId(projectId);
        if (shotId != null) {
            ownership.requireOwnedShot(projectId, shotId);
        }
        var query = Wrappers.<SubShotSurgeryPlanEntity>lambdaQuery()
                .eq(SubShotSurgeryPlanEntity::getProjectId, projectId);
        if (shotId != null) {
            query.eq(SubShotSurgeryPlanEntity::getShotId, shotId);
        }
        query.orderByDesc(SubShotSurgeryPlanEntity::getId);
        return surgeryMapper.selectList(query).stream().map(this::toSurgeryView).toList();
    }

    public SurgeryPlanView createSurgeryPlan(Long projectId, SurgeryPlanCreateRequest req,
                                             CanvasActor actor, boolean humanAction) {
        MediaIoBoundary.requireOutsideTransaction();
        ownership.requireProjectId(projectId);
        if (req == null || req.shotId() == null || req.shotId() <= 0) {
            throw SupervisionException.invalid("shotId 必须为正整数");
        }
        StoryboardItem shot = ownership.requireOwnedShot(projectId, req.shotId());
        ShotSnapshot original = ShotSnapshot.of(shot);
        String sourceMediaId = ownership.requireFinalMedia(projectId, req.sourceVideoMediaId(), "sourceVideoMediaId");
        String strategy = normalizeEnum(req.surgeryStrategy(), VALID_STRATEGIES, "TAIL_BRIDGE_GEN", "surgeryStrategy");
        RenderLock initialLock = ownership.verifyRender(projectId, shot, req.holderId(), req.overrideToken(), humanAction);

        // 事务外探测源视频真实时长并提取黄金保留段末帧 PNG
        Path tempVideo = null;
        Path anchorPng = null;
        long measuredDurationMs;
        double savedPct;
        String anchorMediaId;
        List<Phase4aMediaCompositorHelper.TimeRangeMs> keepSorted;
        List<Phase4aMediaCompositorHelper.TimeRangeMs> defectSorted;
        try {
            tempVideo = mediaHelper.copyManagedMediaToTemp(projectId, sourceMediaId, actor, "afv-p4a-src-", ".mp4");
            Phase2aManagedMediaHelper.ProbeSummary probe = mediaHelper.probeFile(tempVideo);
            if (!probe.hasVideo() || probe.durationSec() <= 0.0) {
                throw SupervisionException.invalid("源视频缺少有效视频流或时长为 0");
            }
            measuredDurationMs = Math.max(1L, Math.round(probe.durationSec() * 1000.0));
            keepSorted = validateRanges(req.keepRanges(), measuredDurationMs, "keepRanges", true);
            defectSorted = validateRanges(
                    req.defectRanges() == null ? List.of() : req.defectRanges(),
                    measuredDurationMs, "defectRanges", false);
            long totalKeepMs = 0L;
            for (Phase4aMediaCompositorHelper.TimeRangeMs r : keepSorted) {
                totalKeepMs += (r.endMs() - r.startMs());
            }
            savedPct = Math.min(100.0, Math.round((totalKeepMs * 10000.0) / measuredDurationMs) / 100.0);

            Phase4aMediaCompositorHelper.TimeRangeMs anchorRange = keepSorted.getFirst();
            long anchorMs = Math.max(anchorRange.startMs(), anchorRange.endMs() - 80L);
            anchorPng = Files.createTempFile("afv-p4a-anchor-", ".png");
            compositor.extractFrameAtMsPng(tempVideo, anchorMs, anchorPng);
            anchorMediaId = mediaHelper.ingestGuide(
                    projectId, anchorPng, "shot-" + req.shotId() + "-bridge-anchor.png", "image/png",
                    "p4a-anchor", actor,
                        ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT, MediaKind.IMAGE).id();
        } catch (IOException ex) {
            throw SupervisionException.invalid("亚镜头探测或锚点帧提取失败: " + ex.getMessage());
        } finally {
            mediaHelper.deleteQuietly(tempVideo);
            mediaHelper.deleteQuietly(anchorPng);
        }

        String note = req.diagnosisNote() != null && !req.diagnosisNote().isBlank()
                ? req.diagnosisNote().trim()
                : String.format(Locale.ROOT, "源时长 %dms，保留 %d 段，预计节省 %.2f%% 重生成算力",
                measuredDurationMs, keepSorted.size(), savedPct);

        return inTx(() -> {
            lockRenderTarget(projectId, original, initialLock,
                    req.holderId(), req.overrideToken(), humanAction);
            LocalDateTime now = LocalDateTime.now();
            SubShotSurgeryPlanEntity entity = SubShotSurgeryPlanEntity.builder()
                    .projectId(projectId)
                    .shotId(req.shotId())
                    .sourceVideoMediaId(sourceMediaId)
                    .keepRangesJson(json.write(keepSorted))
                    .defectRangesJson(json.write(defectSorted))
                    .surgeryStrategy(strategy)
                    .extractedBridgeAnchorMediaId(anchorMediaId)
                    .savedComputePct(dec(savedPct, 2))
                    .status("ANCHOR_EXTRACTED")
                    .diagnosisNote(note)
                    .createdAt(now)
                    .updatedAt(now)
                    .build();
            surgeryMapper.insert(entity);
            return toSurgeryView(entity);
        });
    }

    public SurgeryPlanView executeSurgerySplice(Long projectId, Long planId, SurgerySpliceRequest req,
                                                CanvasActor actor, boolean humanAction) {
        MediaIoBoundary.requireOutsideTransaction();
        ownership.requireProjectId(projectId);
        if (planId == null || planId <= 0) {
            throw SupervisionException.invalid("planId 必须为正整数");
        }
        SubShotSurgeryPlanEntity plan = surgeryMapper.selectById(planId);
        if (plan == null) {
            throw SupervisionException.notFound("亚镜头手术计划不存在: " + planId);
        }
        ownership.requireProjectMatch(projectId, plan.getProjectId(), "subshotSurgeryPlan", planId);
        StoryboardItem shot = ownership.requireOwnedShot(projectId, plan.getShotId());
        ShotSnapshot original = ShotSnapshot.of(shot);

        String rawBridge = (req != null && hasText(req.bridgeClipMediaId()))
                ? req.bridgeClipMediaId()
                : plan.getBridgeClipMediaId();
        ownership.requireFinalMedia(projectId, plan.getSourceVideoMediaId(), "sourceVideoMediaId");
        String bridgeMediaId = hasText(rawBridge)
                ? ownership.requireFinalMedia(projectId, rawBridge, "bridgeClipMediaId") : null;
        if (hasText(plan.getExtractedBridgeAnchorMediaId())) {
            ownership.requireFinalMedia(projectId, plan.getExtractedBridgeAnchorMediaId(), "bridgeAnchor");
        }
        double speedFactor = (req == null || req.speedFactor() == null) ? 1.0 : req.speedFactor();
        if (!Double.isFinite(speedFactor) || speedFactor < 0.5 || speedFactor > 2.0) {
            throw SupervisionException.invalid("speedFactor 必须在 [0.5, 2.0] 范围内");
        }
        boolean applyToShot = req != null && Boolean.TRUE.equals(req.applyToShot());
        boolean applyToTimeline = req != null && Boolean.TRUE.equals(req.applyToTimeline());
        boolean writeProtected = applyToShot || applyToTimeline;
        String holder = req == null ? null : req.holderId();
        String token = req == null ? null : req.overrideToken();
        RenderLock initialLock = ownership.verifyRender(projectId, shot, holder, token, humanAction);

        List<Phase4aMediaCompositorHelper.TimeRangeMs> keepRanges = json.read(plan.getKeepRangesJson(), RANGE_LIST);

        Path srcFile = null;
        Path bridgeFile = null;
        Path anchorFile = null;
        Path outMp4 = null;
        String splicedMediaId;
        String probeNote;
        try {
            srcFile = mediaHelper.copyManagedMediaToTemp(projectId, plan.getSourceVideoMediaId(), actor, "afv-p4a-sp-src-", ".mp4");
            Phase2aManagedMediaHelper.ProbeSummary probe = mediaHelper.probeFile(srcFile);
            if (!probe.hasVideo()) {
                throw SupervisionException.invalid("源视频不包含有效视频流");
            }
            if (hasText(bridgeMediaId)) {
                bridgeFile = mediaHelper.copyManagedMediaToTemp(projectId, bridgeMediaId, actor, "afv-p4a-sp-br-", ".mp4");
            }
            if (hasText(plan.getExtractedBridgeAnchorMediaId())) {
                anchorFile = mediaHelper.copyManagedMediaToTemp(projectId, plan.getExtractedBridgeAnchorMediaId(),
                        actor, "afv-p4a-sp-an-", ".png");
            }
            int w = probe.width() != null && probe.width() > 0 ? probe.width() : 640;
            int h = probe.height() != null && probe.height() > 0 ? probe.height() : 360;
            outMp4 = Files.createTempFile("afv-p4a-spliced-", ".mp4");
            compositor.executeSubShotSurgerySplice(
                    new Phase4aMediaCompositorHelper.SurgerySpliceSpec(
                            srcFile, probe, keepRanges, plan.getSurgeryStrategy(),
                            bridgeFile, anchorFile, speedFactor, w, h, 24),
                    outMp4);
            Phase2aManagedMediaHelper.ProbeSummary outProbe = mediaHelper.probeFile(outMp4);
            if (!outProbe.hasVideo() || outProbe.durationSec() <= 0.0) {
                throw SupervisionException.invalid("缝合输出成片无效");
            }
            splicedMediaId = mediaHelper.ingestGuide(
                    projectId, outMp4, "shot-" + plan.getShotId() + "-spliced.mp4", "video/mp4",
                    "p4a-splice", actor,
                        ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT, MediaKind.VIDEO).id();
            probeNote = String.format(Locale.ROOT, "已完成 %s 缝合，成片时长 %.2fs (%dx%d)",
                    plan.getSurgeryStrategy(), outProbe.durationSec(),
                    outProbe.width() == null ? w : outProbe.width(),
                    outProbe.height() == null ? h : outProbe.height());
        } catch (IOException ex) {
            throw SupervisionException.invalid("亚镜头缝合执行失败: " + ex.getMessage());
        } finally {
            mediaHelper.deleteQuietly(srcFile);
            mediaHelper.deleteQuietly(bridgeFile);
            mediaHelper.deleteQuietly(anchorFile);
            mediaHelper.deleteQuietly(outMp4);
        }

        return inTx(() -> {
            StoryboardItem current = lockRenderTarget(projectId, original, initialLock,
                    holder, token, humanAction);
            SubShotSurgeryPlanEntity locked = surgeryMapper.selectByIdForUpdate(projectId, planId);
            if (locked == null) {
                throw SupervisionException.notFound("亚镜头手术计划不存在: " + planId);
            }
            if (!plan.equals(locked)) {
                throw new SupervisionException(409, "SURGERY_PLAN_CHANGED", "手术计划已更新，请重新拼接",
                        Map.of("planId", planId));
            }
            locked.setBridgeClipMediaId(bridgeMediaId);
            locked.setSplicedOutputMediaId(splicedMediaId);
            locked.setStatus(writeProtected ? "APPLIED" : "SPLICED");
            locked.setDiagnosisNote(probeNote);
            locked.setUpdatedAt(LocalDateTime.now());
            surgeryMapper.updateById(locked);
            if (applyToShot) {
                replaceVideo(projectId, actor, current, splicedMediaId);
            }
            Long timelineManifestId = null;
            Integer timelineVersion = null;
            if (applyToTimeline && animaticAndTimelineService != null) {
                var swapped = refreshTimeline(projectId, current, splicedMediaId, actor, humanAction);
                timelineManifestId = swapped.manifestId();
                timelineVersion = swapped.manifestVersion();
            }
            if (writeProtected && eventOutboxService != null) {
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("mode", "SUBSHOT_SURGERY_SPLICE");
                payload.put("planId", locked.getId());
                payload.put("shotId", locked.getShotId());
                payload.put("splicedOutputMediaId", splicedMediaId);
                payload.put("surgeryStrategy", locked.getSurgeryStrategy());
                payload.put("appliedToShot", applyToShot);
                payload.put("appliedToTimeline", applyToTimeline);
                payload.put("timelineManifestId", timelineManifestId);
                payload.put("timelineVersion", timelineVersion);
                payload.put("savedComputePct", locked.getSavedComputePct());
                payload.put("actorId", actor == null ? null : actor.userId());
                eventOutboxService.publishEvent(
                        projectId, null, Phase2bEventTypes.SUBSHOT_SURGERY_SPLICED,
                        "subshotSurgeryPlan", locked.getId(), payload);
            }
            return toSurgeryView(locked);
        });
    }

    public MangaFxSpecView getMangaFxSpec(Long projectId, Long shotId) {
        ownership.requireProjectId(projectId);
        ownership.requireOwnedShot(projectId, shotId);
        MangaFxLayerSpecEntity entity = fxMapper.selectOne(Wrappers.<MangaFxLayerSpecEntity>lambdaQuery()
                .eq(MangaFxLayerSpecEntity::getProjectId, projectId)
                .eq(MangaFxLayerSpecEntity::getShotId, shotId));
        return entity == null ? null : toMangaFxView(entity);
    }

    public MangaFxSpecView upsertMangaFxSpec(Long projectId, MangaFxSpecUpsertRequest req,
                                             Long actorId, boolean humanAction) {
        ownership.requireProjectId(projectId);
        if (req == null || req.shotId() == null || req.shotId() <= 0) {
            throw SupervisionException.invalid("shotId 必须为正整数");
        }
        ownership.requireOwnedShot(projectId, req.shotId());
        String layout = normalizeEnum(req.panelLayout(), VALID_PANEL_LAYOUTS, "FULL", "panelLayout");
        String speedline = normalizeEnum(req.speedlineStyle(), VALID_SPEEDLINES, "NONE", "speedlineStyle");
        String moodLut = normalizeEnum(req.moodLutPreset(), VALID_MOOD_LUTS, "NONE", "moodLutPreset");

        List<String> verifiedPartners = new ArrayList<>();
        if (req.partnerMediaIds() != null) {
            for (String p : req.partnerMediaIds()) {
                if (hasText(p)) {
                    verifiedPartners.add(ownership.requireFinalMedia(projectId, p, "partnerMediaId"));
                }
            }
        }
        List<Phase4aMediaCompositorHelper.ImpactFlashFrame> flashes = validateFlashes(req.impactFlashFrames());
        List<Phase4aMediaCompositorHelper.ShakeSegment> shakes = validateShakes(req.cameraShakeCurve());
        List<Phase4aMediaCompositorHelper.OnomatopoeiaItem> onos = validateOnomatopoeia(req.onomatopoeiaItems());

        ownership.verifyControlledWriteAllowedWithoutConsume(
                projectId, TargetKinds.SHOT, req.shotId(), false, false,
                req.holderId(), req.overrideToken(), humanAction);

        ensureMangaFxRowExists(projectId, req.shotId());
        return inTx(() -> {
            ownership.requireControlledWriteAllowed(
                    projectId, TargetKinds.SHOT, req.shotId(), false, false,
                    req.holderId(), req.overrideToken(), humanAction);
            ownership.lockOwnedShot(projectId, req.shotId());
            MangaFxLayerSpecEntity locked = fxMapper.selectForUpdate(projectId, req.shotId());
            if (locked == null) {
                throw SupervisionException.notFound("漫剧动效配置初始化失败");
            }
            locked.setPanelLayout(layout);
            locked.setSpeedlineStyle(speedline);
            locked.setImpactFlashFramesJson(json.write(flashes));
            locked.setCameraShakeCurveJson(json.write(shakes));
            locked.setOnomatopoeiaItemsJson(json.write(onos));
            locked.setMoodLutPreset(moodLut);
            locked.setPartnerMediaIdsJson(json.write(verifiedPartners));
            locked.setRenderedFxMediaId(null);
            locked.setAppliedToTimeline(0);
            locked.setUpdatedAt(LocalDateTime.now());
            fxMapper.updateById(locked);
            // MyBatis-Plus 默认 FieldStrategy.NOT_NULL 会跳过 null 字段，显式 SQL SET NULL 清除陈旧渲染产物
            fxMapper.update(null, Wrappers.<MangaFxLayerSpecEntity>lambdaUpdate()
                    .eq(MangaFxLayerSpecEntity::getId, locked.getId())
                    .set(MangaFxLayerSpecEntity::getRenderedFxMediaId, null));
            return toMangaFxView(locked);
        });
    }

    public MangaFxSpecView renderMangaFx(Long projectId, MangaFxRenderRequest req,
                                         CanvasActor actor, boolean humanAction) {
        MediaIoBoundary.requireOutsideTransaction();
        ownership.requireProjectId(projectId);
        if (req == null || req.shotId() == null || req.shotId() <= 0) {
            throw SupervisionException.invalid("shotId 必须为正整数");
        }
        StoryboardItem shot = ownership.requireOwnedShot(projectId, req.shotId());
        ShotSnapshot original = ShotSnapshot.of(shot);
        MangaFxLayerSpecEntity spec = fxMapper.selectOne(Wrappers.<MangaFxLayerSpecEntity>lambdaQuery()
                .eq(MangaFxLayerSpecEntity::getProjectId, projectId)
                .eq(MangaFxLayerSpecEntity::getShotId, req.shotId()));
        if (spec == null) {
            throw SupervisionException.notFound("尚未配置漫剧分格动效规格，请先调用 upsert: shotId=" + req.shotId());
        }
        String rawSrc = hasText(req.sourceVideoMediaId())
                ? req.sourceVideoMediaId()
                : Phase2aManagedMediaHelper.shotVideoReference(shot);
        String sourceMediaId = ownership.requireFinalMedia(projectId, rawSrc, "sourceVideoMediaId");

        boolean apply = Boolean.TRUE.equals(req.applyToTimeline());
        RenderLock initialLock = ownership.verifyRender(projectId, shot, req.holderId(), req.overrideToken(), humanAction);

        List<String> partnerIds = hasText(spec.getPartnerMediaIdsJson())
                ? json.read(spec.getPartnerMediaIdsJson(), STRING_LIST) : List.of();
        List<Phase4aMediaCompositorHelper.ImpactFlashFrame> flashes = hasText(spec.getImpactFlashFramesJson())
                ? json.read(spec.getImpactFlashFramesJson(), FLASH_LIST) : List.of();
        List<Phase4aMediaCompositorHelper.ShakeSegment> shakes = hasText(spec.getCameraShakeCurveJson())
                ? json.read(spec.getCameraShakeCurveJson(), SHAKE_LIST) : List.of();
        List<Phase4aMediaCompositorHelper.OnomatopoeiaItem> onos = hasText(spec.getOnomatopoeiaItemsJson())
                ? json.read(spec.getOnomatopoeiaItemsJson(), ONO_LIST) : List.of();

        List<Path> tempFiles = new ArrayList<>();
        String renderedMediaId;
        try {
            Path srcFile = mediaHelper.copyManagedMediaToTemp(projectId, sourceMediaId, actor, "afv-p4a-fx-src-", ".mp4");
            tempFiles.add(srcFile);
            Phase2aManagedMediaHelper.ProbeSummary probe = mediaHelper.probeFile(srcFile);
            if (!probe.hasVideo() || probe.durationSec() <= 0.0) {
                throw SupervisionException.invalid("源视频不包含有效视频流");
            }
            List<Path> partnerFiles = new ArrayList<>();
            List<Boolean> partnerIsVideo = new ArrayList<>();
            for (String pid : partnerIds) {
                String verified = ownership.requireFinalMedia(projectId, pid, "partnerMediaId");
                Path pf = mediaHelper.copyManagedMediaToTemp(projectId, verified, actor, "afv-p4a-fx-p-", ".bin");
                tempFiles.add(pf);
                boolean isVid = false;
                try {
                    Phase2aManagedMediaHelper.ProbeSummary pProbe = mediaHelper.probeFile(pf);
                    isVid = pProbe.hasVideo() && pProbe.durationSec() >= 0.4;
                } catch (IOException ignored) {
                    isVid = false;
                }
                partnerFiles.add(pf);
                partnerIsVideo.add(isVid);
            }

            int width = req.width() != null ? req.width() : (probe.width() != null && probe.width() >= 320 ? probe.width() : 640);
            int height = req.height() != null ? req.height() : (probe.height() != null && probe.height() >= 180 ? probe.height() : 360);
            int fps = req.fps() != null ? req.fps() : 24;
            if (width < 320 || width > 1920 || height < 180 || height > 1080 || fps < 12 || fps > 60) {
                throw SupervisionException.invalid("width 须在 [320,1920]、height 须在 [180,1080]、fps 须在 [12,60]");
            }

            Path outMp4 = Files.createTempFile("afv-p4a-fx-out-", ".mp4");
            tempFiles.add(outMp4);
            compositor.renderMangaFxVideo(new Phase4aMediaCompositorHelper.MangaFxRenderSpec(
                    srcFile, probe, partnerFiles, partnerIsVideo,
                    spec.getPanelLayout(), spec.getSpeedlineStyle(),
                    flashes, shakes, onos, spec.getMoodLutPreset(),
                    width, height, fps), outMp4);

            Phase2aManagedMediaHelper.ProbeSummary outProbe = mediaHelper.probeFile(outMp4);
            if (!outProbe.hasVideo() || outProbe.durationSec() <= 0.0) {
                throw SupervisionException.invalid("动效合成输出视频无效");
            }
            renderedMediaId = mediaHelper.ingestGuide(
                    projectId, outMp4, "shot-" + req.shotId() + "-mangafx.mp4", "video/mp4",
                    "p4a-mangafx", actor,
                        ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT, MediaKind.VIDEO).id();
        } catch (IOException ex) {
            throw SupervisionException.invalid("漫剧原生动效渲染失败: " + ex.getMessage());
        } finally {
            for (Path p : tempFiles) {
                mediaHelper.deleteQuietly(p);
            }
        }

        return inTx(() -> {
            StoryboardItem current = lockRenderTarget(projectId, original, initialLock,
                    req.holderId(), req.overrideToken(), humanAction);
            MangaFxLayerSpecEntity locked = fxMapper.selectForUpdate(projectId, req.shotId());
            // 两次查询分属不同会话。逐字段比较整份规格（含 JSON 参数、LUT、更新时间和上次产物），
            // 同一数据库时间精度内发生的改动也不能被旧产物覆盖。
            if (!spec.equals(locked)) {
                throw new SupervisionException(409, "MANGA_FX_SPEC_CHANGED", "动效规格已更新，请重新渲染",
                        Map.of("shotId", req.shotId()));
            }
            locked.setRenderedFxMediaId(renderedMediaId);
            locked.setAppliedToTimeline(apply ? 1 : 0);
            Long timelineManifestId = null;
            Integer timelineVersion = null;
            if (apply) {
                replaceVideo(projectId, actor, current, renderedMediaId);
                if (animaticAndTimelineService != null
                        && containsShotOnTimeline(projectId, current.getStoryboardEpisodeId(), locked.getShotId())) {
                    var swapped = refreshTimeline(projectId, current, renderedMediaId, actor, humanAction);
                    timelineManifestId = swapped.manifestId();
                    timelineVersion = swapped.manifestVersion();
                }
                if (eventOutboxService != null) {
                    Map<String, Object> payload = new LinkedHashMap<>();
                    payload.put("mode", "MANGA_FX_RENDER");
                    payload.put("specId", locked.getId());
                    payload.put("shotId", locked.getShotId());
                    payload.put("renderedFxMediaId", renderedMediaId);
                    payload.put("panelLayout", locked.getPanelLayout());
                    payload.put("moodLutPreset", locked.getMoodLutPreset());
                    payload.put("appliedToTimeline", true);
                    payload.put("timelineManifestId", timelineManifestId);
                    payload.put("timelineVersion", timelineVersion);
                    payload.put("actorId", actor == null ? null : actor.userId());
                    eventOutboxService.publishEvent(
                            projectId, null, Phase2bEventTypes.SUBSHOT_SURGERY_SPLICED,
                            "mangaFxSpec", locked.getId(), payload);
                }
            }
            locked.setUpdatedAt(LocalDateTime.now());
            fxMapper.updateById(locked);
            return toMangaFxView(locked);
        });
    }

    /**
     * 闭环 J：供总导演 10 秒拍板简报（OPTION_A_SALVAGE）在既有事务内零 FFmpeg I/O 创建/关联 L1.5 手术计划。
     */
    public Long createOrLinkSalvagePlanInCurrentTx(Long projectId, Long shotId, String sourceVideoMediaId,
                                                   long estimatedDurationMs, String diagnosisNote) {
        ownership.requireProjectId(projectId);
        ownership.requireOwnedShot(projectId, shotId);
        String verifiedMedia = ownership.requireFinalMedia(projectId, sourceVideoMediaId, "sourceVideoMediaId");
        SubShotSurgeryPlanEntity existing = surgeryMapper.selectOne(Wrappers.<SubShotSurgeryPlanEntity>lambdaQuery()
                .eq(SubShotSurgeryPlanEntity::getProjectId, projectId)
                .eq(SubShotSurgeryPlanEntity::getShotId, shotId)
                .eq(SubShotSurgeryPlanEntity::getSourceVideoMediaId, verifiedMedia)
                .in(SubShotSurgeryPlanEntity::getStatus, List.of("PLANNED", "ANCHOR_EXTRACTED"))
                .orderByDesc(SubShotSurgeryPlanEntity::getId)
                .last("LIMIT 1"));
        if (existing != null) {
            return existing.getId();
        }
        long durMs = Math.max(1000L, estimatedDurationMs);
        long splitMs = Math.max(500L, Math.round(durMs * 0.70));
        if (splitMs >= durMs) {
            splitMs = durMs - 1L;
        }
        List<Phase4aMediaCompositorHelper.TimeRangeMs> keep = List.of(
                new Phase4aMediaCompositorHelper.TimeRangeMs(0L, splitMs));
        List<Phase4aMediaCompositorHelper.TimeRangeMs> defect = List.of(
                new Phase4aMediaCompositorHelper.TimeRangeMs(splitMs, durMs));
        double savedPct = Math.min(100.0, Math.round((splitMs * 10000.0) / durMs) / 100.0);
        LocalDateTime now = LocalDateTime.now();
        SubShotSurgeryPlanEntity created = SubShotSurgeryPlanEntity.builder()
                .projectId(projectId)
                .shotId(shotId)
                .sourceVideoMediaId(verifiedMedia)
                .keepRangesJson(json.write(keep))
                .defectRangesJson(json.write(defect))
                .surgeryStrategy("TAIL_BRIDGE_GEN")
                .savedComputePct(dec(savedPct, 2))
                .status("PLANNED")
                .diagnosisNote(hasText(diagnosisNote) ? diagnosisNote.trim() : "十秒拍板简报自动派发 L1.5 亚镜头抢救计划")
                .createdAt(now)
                .updatedAt(now)
                .build();
        surgeryMapper.insert(created);
        return created.getId();
    }

    /**
     * 闭环 K：在开启加锁事务前预初始化漫剧动效行，避免事务内嵌套 REQUIRES_NEW 双连接占用。
     */
    public void ensureMangaFxRowPreTx(Long projectId, Long shotId) {
        ownership.requireProjectId(projectId);
        ownership.requireOwnedShot(projectId, shotId);
        fxMapper.insertIgnoreIfAbsent(projectId, shotId);
    }

    /** 镜头与规格的自增 ID 顺序可能相反，须按规格主键逐行锁定。 */
    public void lockMangaFxSpecs(Long projectId, List<Long> shotIds) {
        if (shotIds.isEmpty()) {
            return;
        }
        var specs = fxMapper.selectList(Wrappers.<MangaFxLayerSpecEntity>lambdaQuery()
                .select(MangaFxLayerSpecEntity::getId, MangaFxLayerSpecEntity::getShotId)
                .eq(MangaFxLayerSpecEntity::getProjectId, projectId)
                .in(MangaFxLayerSpecEntity::getShotId, shotIds)
                .orderByAsc(MangaFxLayerSpecEntity::getId));
        if (specs.size() != shotIds.size()) {
            throw SupervisionException.notFound("动效规格不存在，请重新预览手令");
        }
        for (var spec : specs) {
            var locked = fxMapper.selectForUpdate(projectId, spec.getShotId());
            if (locked == null || !spec.getId().equals(locked.getId())) {
                throw new SupervisionException(409, "MANGA_FX_SPEC_CHANGED", "动效规格已更新，请重新预览手令", Map.of());
            }
        }
    }

    /**
     * 闭环 K：供全局导演手令在当前事务内直接更新已预初始化的漫剧动效层规格并清空陈旧渲染产物。
     */
    public MangaFxSpecView upsertMangaFxSpecInCurrentTx(Long projectId, Long shotId,
                                                        String panelLayout, String speedlineStyle,
                                                        String moodLutPreset) {
        ownership.requireProjectId(projectId);
        ownership.requireOwnedShot(projectId, shotId);
        String layout = hasText(panelLayout)
                ? normalizeEnum(panelLayout, VALID_PANEL_LAYOUTS, "FULL", "panelLayout") : null;
        String speedline = hasText(speedlineStyle)
                ? normalizeEnum(speedlineStyle, VALID_SPEEDLINES, "NONE", "speedlineStyle") : null;
        String lut = hasText(moodLutPreset)
                ? normalizeEnum(moodLutPreset, VALID_MOOD_LUTS, "NONE", "moodLutPreset") : null;
        if (layout == null && speedline == null && lut == null) {
            return null;
        }
        MangaFxLayerSpecEntity locked = fxMapper.selectForUpdate(projectId, shotId);
        if (locked == null) {
            throw SupervisionException.notFound("漫剧动效配置尚未预初始化: shotId=" + shotId);
        }
        if (layout != null) {
            locked.setPanelLayout(layout);
        }
        if (speedline != null) {
            locked.setSpeedlineStyle(speedline);
        }
        if (lut != null) {
            locked.setMoodLutPreset(lut);
        }
        locked.setRenderedFxMediaId(null);
        locked.setAppliedToTimeline(0);
        locked.setUpdatedAt(LocalDateTime.now());
        fxMapper.updateById(locked);
        fxMapper.update(null, Wrappers.<MangaFxLayerSpecEntity>lambdaUpdate()
                .eq(MangaFxLayerSpecEntity::getId, locked.getId())
                .set(MangaFxLayerSpecEntity::getRenderedFxMediaId, null));
        return toMangaFxView(locked);
    }

    /**
     * 闭环 K（事务外入口）：先独立预初始化行再批量更新漫剧 LUT/分格/速度线预设并重置应用态。
     */
    public MangaFxSpecView upsertMangaFxSpecFromDirective(Long projectId, Long shotId,
                                                         String panelLayout, String speedlineStyle,
                                                         String moodLutPreset) {
        String layout = hasText(panelLayout)
                ? normalizeEnum(panelLayout, VALID_PANEL_LAYOUTS, "FULL", "panelLayout") : null;
        String speedline = hasText(speedlineStyle)
                ? normalizeEnum(speedlineStyle, VALID_SPEEDLINES, "NONE", "speedlineStyle") : null;
        String lut = hasText(moodLutPreset)
                ? normalizeEnum(moodLutPreset, VALID_MOOD_LUTS, "NONE", "moodLutPreset") : null;
        if (layout == null && speedline == null && lut == null) {
            return null;
        }
        ensureMangaFxRowPreTx(projectId, shotId);
        return inTx(() -> {
            ownership.requireControlledWriteAllowed(projectId, TargetKinds.SHOT, shotId, false, false, null, null, false);
            ownership.lockOwnedShot(projectId, shotId);
            return upsertMangaFxSpecInCurrentTx(projectId, shotId, layout, speedline, lut);
        });
    }

    public static boolean isValidPanelLayout(String raw) {
        return raw != null && VALID_PANEL_LAYOUTS.contains(raw.trim().toUpperCase(Locale.ROOT));
    }

    public static boolean isValidSpeedlineStyle(String raw) {
        return raw != null && VALID_SPEEDLINES.contains(raw.trim().toUpperCase(Locale.ROOT));
    }

    public static boolean isValidMoodLutPreset(String raw) {
        return raw != null && VALID_MOOD_LUTS.contains(raw.trim().toUpperCase(Locale.ROOT));
    }

    private boolean containsShotOnTimeline(Long projectId, Long episodeId, Long shotId) {
        if (animaticAndTimelineService == null) {
            return false;
        }
        List<AnimaticAndTimelineService.TimelineManifestView> manifests =
                animaticAndTimelineService.listTimelineManifests(projectId, episodeId);
        for (AnimaticAndTimelineService.TimelineManifestView manifest : manifests) {
            if (manifest.videoClips() != null
                    && manifest.videoClips().stream().anyMatch(c -> Objects.equals(c.shotId(), shotId))) {
                return true;
            }
        }
        return false;
    }

    public List<Phase4aMediaCompositorHelper.TimeRangeMs> validateRanges(
            List<Phase4aMediaCompositorHelper.TimeRangeMs> raw, long durationMs, String field, boolean requiredNonEmpty) {
        if (raw == null || raw.isEmpty()) {
            if (requiredNonEmpty) {
                throw SupervisionException.invalid(field + " 不能为空");
            }
            return List.of();
        }
        List<Phase4aMediaCompositorHelper.TimeRangeMs> sorted = new ArrayList<>(raw);
        for (Phase4aMediaCompositorHelper.TimeRangeMs r : sorted) {
            if (r == null) {
                throw SupervisionException.invalid(field + " 包含空区间");
            }
            if (r.startMs() < 0 || r.endMs() <= r.startMs() || r.endMs() > durationMs) {
                throw SupervisionException.invalid(
                        String.format(Locale.ROOT, "%s 区间非法 [%d, %d]，须满足 0 <= startMs < endMs <= %d",
                                field, r.startMs(), r.endMs(), durationMs));
            }
        }
        sorted.sort(Comparator.comparingLong(Phase4aMediaCompositorHelper.TimeRangeMs::startMs));
        for (int i = 1; i < sorted.size(); i++) {
            if (sorted.get(i).startMs() < sorted.get(i - 1).endMs()) {
                throw SupervisionException.invalid(field + " 存在重叠毫秒区间");
            }
        }
        return sorted;
    }

    private List<Phase4aMediaCompositorHelper.ImpactFlashFrame> validateFlashes(
            List<Phase4aMediaCompositorHelper.ImpactFlashFrame> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<Phase4aMediaCompositorHelper.ImpactFlashFrame> res = new ArrayList<>();
        for (Phase4aMediaCompositorHelper.ImpactFlashFrame f : raw) {
            if (f == null || f.startFrame() < 0 || f.endFrame() < f.startFrame() || f.endFrame() > 100000) {
                throw SupervisionException.invalid("impactFlashFrames 帧区间非法");
            }
            res.add(f);
        }
        return res;
    }

    private List<Phase4aMediaCompositorHelper.ShakeSegment> validateShakes(
            List<Phase4aMediaCompositorHelper.ShakeSegment> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<Phase4aMediaCompositorHelper.ShakeSegment> res = new ArrayList<>();
        for (Phase4aMediaCompositorHelper.ShakeSegment s : raw) {
            if (s == null || !Double.isFinite(s.startSec()) || !Double.isFinite(s.endSec())
                    || !Double.isFinite(s.frequencyHz()) || s.startSec() < 0 || s.endSec() <= s.startSec()) {
                throw SupervisionException.invalid("cameraShakeCurve 含非法时间或频率参数");
            }
            if (s.amplitudePx() < 2 || s.amplitudePx() > 24) {
                throw SupervisionException.invalid("cameraShakeCurve.amplitudePx 必须在 [2, 24] 范围内");
            }
            if (s.frequencyHz() < 5.0 || s.frequencyHz() > 80.0) {
                throw SupervisionException.invalid("cameraShakeCurve.frequencyHz 必须在 [5, 80] 范围内");
            }
            res.add(new Phase4aMediaCompositorHelper.ShakeSegment(
                    s.startSec(), s.endSec(), s.amplitudePx(), s.frequencyHz()));
        }
        return res;
    }

    private List<Phase4aMediaCompositorHelper.OnomatopoeiaItem> validateOnomatopoeia(
            List<Phase4aMediaCompositorHelper.OnomatopoeiaItem> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<Phase4aMediaCompositorHelper.OnomatopoeiaItem> res = new ArrayList<>();
        for (Phase4aMediaCompositorHelper.OnomatopoeiaItem item : raw) {
            if (item == null || item.text() == null || item.text().isBlank()) {
                continue;
            }
            if (!Double.isFinite(item.xRatio()) || !Double.isFinite(item.yRatio()) || !Double.isFinite(item.angleDeg())) {
                throw SupervisionException.invalid("onomatopoeiaItems 含非法坐标或旋转参数");
            }
            if (item.xRatio() < 0.05 || item.xRatio() > 0.95) {
                throw SupervisionException.invalid("onomatopoeiaItems.xRatio 必须在 [0.05, 0.95] 范围内");
            }
            if (item.yRatio() < 0.05 || item.yRatio() > 0.95) {
                throw SupervisionException.invalid("onomatopoeiaItems.yRatio 必须在 [0.05, 0.95] 范围内");
            }
            if (item.angleDeg() < -45.0 || item.angleDeg() > 45.0) {
                throw SupervisionException.invalid("onomatopoeiaItems.angleDeg 必须在 [-45, 45] 范围内");
            }
            int fontSize = item.fontSize() == 0 ? 64 : item.fontSize();
            if (fontSize < 24 || fontSize > 140) {
                throw SupervisionException.invalid("onomatopoeiaItems.fontSize 必须在 [24, 140] 范围内");
            }
            String text = item.text().trim();
            if (text.length() > 16) {
                throw SupervisionException.invalid("onomatopoeiaItems.text 长度不能超过 16");
            }
            res.add(new Phase4aMediaCompositorHelper.OnomatopoeiaItem(
                    text, item.xRatio(), item.yRatio(), fontSize, item.angleDeg(), item.colorHex()));
        }
        return res;
    }

    private void ensureMangaFxRowExists(Long projectId, Long shotId) {
        TransactionTemplate tt = new TransactionTemplate(transactionManager);
        tt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        tt.executeWithoutResult(status -> fxMapper.insertIgnoreIfAbsent(projectId, shotId));
    }

    private <T> T inTx(java.util.function.Supplier<T> supplier) {
        TransactionTemplate tt = new TransactionTemplate(transactionManager);
        tt.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return tt.execute(status -> supplier.get());
    }

    private SurgeryPlanView toSurgeryView(SubShotSurgeryPlanEntity e) {
        return new SurgeryPlanView(
                e.getId(), e.getProjectId(), e.getShotId(), e.getSourceVideoMediaId(),
                hasText(e.getKeepRangesJson()) ? json.read(e.getKeepRangesJson(), RANGE_LIST) : List.of(),
                hasText(e.getDefectRangesJson()) ? json.read(e.getDefectRangesJson(), RANGE_LIST) : List.of(),
                e.getSurgeryStrategy(),
                e.getExtractedBridgeAnchorMediaId(),
                e.getBridgeClipMediaId(),
                e.getSplicedOutputMediaId(),
                e.getSavedComputePct() == null ? 0.0 : e.getSavedComputePct().doubleValue(),
                e.getStatus(),
                e.getDiagnosisNote(),
                e.getUpdatedAt());
    }

    private MangaFxSpecView toMangaFxView(MangaFxLayerSpecEntity e) {
        return new MangaFxSpecView(
                e.getId(), e.getProjectId(), e.getShotId(),
                e.getPanelLayout(), e.getSpeedlineStyle(),
                hasText(e.getImpactFlashFramesJson()) ? json.read(e.getImpactFlashFramesJson(), FLASH_LIST) : List.of(),
                hasText(e.getCameraShakeCurveJson()) ? json.read(e.getCameraShakeCurveJson(), SHAKE_LIST) : List.of(),
                hasText(e.getOnomatopoeiaItemsJson()) ? json.read(e.getOnomatopoeiaItemsJson(), ONO_LIST) : List.of(),
                e.getMoodLutPreset(),
                hasText(e.getPartnerMediaIdsJson()) ? json.read(e.getPartnerMediaIdsJson(), STRING_LIST) : List.of(),
                e.getRenderedFxMediaId(),
                Integer.valueOf(1).equals(e.getAppliedToTimeline()),
                e.getUpdatedAt());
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

    private BigDecimal dec(double v, int scale) {
        return BigDecimal.valueOf(v).setScale(scale, RoundingMode.HALF_UP);
    }

    private boolean hasText(String s) {
        return s != null && !s.isBlank();
    }
}

package com.stonewu.fusion.service.supervision.phase3a;

import com.stonewu.fusion.service.supervision.ShotFrames;
import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.supervision.ArtifactPurpose;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.phase2a.PromptShotSpecEntity;
import com.stonewu.fusion.entity.supervision.phase3a.StageBlockingPlanEntity;
import com.stonewu.fusion.entity.supervision.phase3a.StageKeyframeAnchorPairEntity;
import com.stonewu.fusion.mapper.supervision.phase2a.PromptShotSpecMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.StageBlockingPlanMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.StageKeyframeAnchorPairMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.media.model.MediaResource;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
import com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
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

/**
 * 模块 3A-2：2.5D 舞台机位走位、180° 轴线几何硬门禁与首尾双关键帧空间锚定编译器。
 */
@Service
public class SpatialStageBlockingService {
    private static final double DEFAULT_TELEPORT_THRESHOLD_M = 2.5;
    private static final Set<String> VALID_HANDS = Set.of("LEFT", "RIGHT", "BOTH", "NONE");
    private static final Set<String> VALID_ELEVATIONS = Set.of("EYE_LEVEL", "LOW_ANGLE", "HIGH_ANGLE");
    private static final Set<String> VALID_RIG_PRESETS = Set.of(
            "ESTABLISHING", "OTS_A_TO_B", "OTS_B_TO_A", "TWO_SHOT", "SINGLE_CU");
    private static final TypeReference<List<StageActorInput>> ACTOR_LIST = new TypeReference<>() {
    };
    private static final TypeReference<List<ActorProjection>> PROJECTION_LIST = new TypeReference<>() {
    };
    private static final TypeReference<List<SpatialIssue>> ISSUE_LIST = new TypeReference<>() {
    };

    private final StageBlockingPlanMapper blockingMapper;
    private final StageKeyframeAnchorPairMapper anchorMapper;
    private final PromptShotSpecMapper promptSpecMapper;
    private final Phase3aOwnershipHelper ownership;
    private final Phase2aManagedMediaHelper mediaHelper;
    private final Phase3aMediaSignalHelper signalHelper;
    private final PlatformTransactionManager transactionManager;
    private final ReactiveEventOutboxService eventOutboxService;
    private final CanvasJson json;

    @Autowired
    public SpatialStageBlockingService(
            StageBlockingPlanMapper blockingMapper,
            StageKeyframeAnchorPairMapper anchorMapper,
            ObjectProvider<PromptShotSpecMapper> promptSpecMapperProvider,
            Phase3aOwnershipHelper ownership,
            Phase2aManagedMediaHelper mediaHelper,
            Phase3aMediaSignalHelper signalHelper,
            PlatformTransactionManager transactionManager,
            CanvasJson json,
            ObjectProvider<ReactiveEventOutboxService> eventOutboxProvider) {
        this.blockingMapper = blockingMapper;
        this.anchorMapper = anchorMapper;
        this.promptSpecMapper = promptSpecMapperProvider == null ? null : promptSpecMapperProvider.getIfAvailable();
        this.ownership = ownership;
        this.mediaHelper = mediaHelper;
        this.signalHelper = signalHelper;
        this.transactionManager = transactionManager;
        this.json = json;
        this.eventOutboxService = eventOutboxProvider == null ? null : eventOutboxProvider.getIfAvailable();
    }

    public SpatialStageBlockingService(
            StageBlockingPlanMapper blockingMapper,
            StageKeyframeAnchorPairMapper anchorMapper,
            ObjectProvider<PromptShotSpecMapper> promptSpecMapperProvider,
            Phase3aOwnershipHelper ownership,
            Phase2aManagedMediaHelper mediaHelper,
            Phase3aMediaSignalHelper signalHelper,
            PlatformTransactionManager transactionManager,
            CanvasJson json) {
        this(blockingMapper, anchorMapper, promptSpecMapperProvider, ownership, mediaHelper,
                signalHelper, transactionManager, json, null);
    }

    public record StageActorInput(
            Long assetId,
            Long variantId,
            String label,
            double x,
            double z,
            double facingDeg,
            String posture,
            Long heldPropAssetId,
            String heldPropHand,
            Boolean repositioned,
            String previewMediaId) {
    }

    public record CameraRigInput(
            double camX,
            double camZ,
            double lookAtX,
            double lookAtZ,
            Double fovDeg,
            String elevation,
            String rigPreset) {
    }

    public record BlockingPlanUpsertRequest(
            Long sceneId,
            Long shotId,
            Double stageWidthM,
            Double stageDepthM,
            Long primaryAxisAAssetId,
            Long primaryAxisBAssetId,
            Boolean intentionalAxisCross,
            List<StageActorInput> actors,
            CameraRigInput camera,
            Integer expectedVersion) {
    }

    public record ActorProjection(
            Long assetId,
            String label,
            double x,
            double z,
            double facingDeg,
            double depthM,
            double lateralM,
            double screenX,
            String screenSlot,
            String depthRole,
            String viewAngle,
            String gazeDirection,
            String heldPropHand,
            String propScreenSide,
            boolean behindCamera) {
    }

    public record DerivedProjection(
            List<ActorProjection> actors,
            Double primaryAxisSideSigned,
            String compiledFramingAxisClause,
            String compiledInitialStateClause,
            String compiledEndStateClause,
            String handednessGuardClause) {
    }

    public record SpatialIssue(
            String code,
            String severity,
            Long shotId,
            Long previousShotId,
            Long actorAssetId,
            Double suggestedCamX,
            Double suggestedCamZ,
            Double distanceMeters,
            String message) {
    }

    public record BlockingPlanView(
            Long id,
            Long projectId,
            Long sceneId,
            Long shotId,
            double stageWidthM,
            double stageDepthM,
            Long primaryAxisAAssetId,
            Long primaryAxisBAssetId,
            boolean intentionalAxisCross,
            List<StageActorInput> actors,
            CameraRigInput camera,
            DerivedProjection projection,
            boolean geometricPassed,
            List<SpatialIssue> issues,
            int version,
            LocalDateTime updateTime) {
    }

    public record SceneSpatialValidationReport(
            Long projectId,
            Long sceneId,
            int shotCount,
            boolean geometricPassed,
            int axisCrossCount,
            int teleportCount,
            List<SpatialIssue> issues,
            List<BlockingPlanView> plans) {
    }

    public record ComposeKeyframePairRequest(
            Long shotId,
            String firstKeyframeMediaId,
            String lastKeyframeMediaId,
            Boolean syncToPromptSpec,
            String holderId,
            String overrideToken) {
    }

    public record KeyframeAnchorPairView(
            Long id,
            Long projectId,
            Long shotId,
            Long blockingPlanId,
            String stageGuideMediaId,
            String firstKeyframeMediaId,
            String lastKeyframeMediaId,
            String compiledFramingAxisClause,
            String compiledInitialStateClause,
            String compiledEndStateClause,
            String handednessGuardClause,
            boolean syncToPromptSpec,
            int version,
            LocalDateTime updateTime) {
    }

    public record BlockingDetailView(
            BlockingPlanView plan,
            KeyframeAnchorPairView anchorPair) {
    }

    @Transactional(rollbackFor = Exception.class)
    public BlockingPlanView upsertBlockingPlan(Long projectId, BlockingPlanUpsertRequest req, Long actorId) {
        ownership.requireProjectId(projectId);
        if (req == null || req.shotId() == null || req.shotId() <= 0) {
            throw SupervisionException.invalid("shotId 必须为正整数");
        }
        StoryboardItem shot = ownership.requireOwnedShot(projectId, req.shotId());
        if (shot != null && shot.getStoryboardSceneId() != null && req.sceneId() != null
                && !Objects.equals(req.sceneId(), shot.getStoryboardSceneId())) {
            throw SupervisionException.invalid("sceneId 与镜头所属分镜场次不一致");
        }
        Long sceneId = req.sceneId() != null
                ? req.sceneId()
                : (shot == null ? null : shot.getStoryboardSceneId());
        if (sceneId == null || sceneId <= 0) {
            throw SupervisionException.invalid("sceneId 必须为正整数");
        }
        ownership.verifyOptionalSceneOwnership(projectId, sceneId);
        if (req.camera() == null) {
            throw SupervisionException.invalid("camera 配置不能为空");
        }
        double stageW = boundedDouble(req.stageWidthM(), 10.0, 2.0, 200.0, "stageWidthM");
        double stageD = boundedDouble(req.stageDepthM(), 10.0, 2.0, 200.0, "stageDepthM");
        double fov = boundedDouble(req.camera().fovDeg(), 50.0, 15.0, 130.0, "fovDeg");
        String elevation = normalizeOptionalEnum(req.camera().elevation(), VALID_ELEVATIONS, "EYE_LEVEL", "elevation");
        String rigPreset = normalizeOptionalEnum(req.camera().rigPreset(), VALID_RIG_PRESETS, "TWO_SHOT", "rigPreset");
        CameraRigInput normalizedCamera = new CameraRigInput(
                req.camera().camX(), req.camera().camZ(),
                req.camera().lookAtX(), req.camera().lookAtZ(),
                fov, elevation, rigPreset);

        ownership.verifyOptionalAssetOwnership(projectId, req.primaryAxisAAssetId(), "primaryAxisAAsset");
        ownership.verifyOptionalAssetOwnership(projectId, req.primaryAxisBAssetId(), "primaryAxisBAsset");

        List<StageActorInput> actors = new ArrayList<>();
        if (req.actors() != null) {
            for (StageActorInput actor : req.actors()) {
                ownership.verifyOptionalAssetOwnership(projectId, actor.assetId(), "stageActorAsset");
                ownership.verifyOptionalVariantOwnership(projectId, actor.variantId());
                ownership.verifyOptionalAssetOwnership(projectId, actor.heldPropAssetId(), "heldPropAsset");
                String previewId = ownership.verifyOptionalManagedMedia(projectId, actor.previewMediaId());
                String hand = normalizeOptionalEnum(actor.heldPropHand(), VALID_HANDS, "NONE", "heldPropHand");
                actors.add(new StageActorInput(
                        actor.assetId(), actor.variantId(), actor.label(),
                        actor.x(), actor.z(), actor.facingDeg(), actor.posture(),
                        actor.heldPropAssetId(), hand, actor.repositioned(), previewId));
            }
        }

        Long[] axisPair = resolveAxisPair(req.primaryAxisAAssetId(), req.primaryAxisBAssetId(), actors);
        DerivedProjection projection = computeProjection(
                actors, normalizedCamera, axisPair[0], axisPair[1], stageW, stageD);

        LocalDateTime now = LocalDateTime.now();
        StageBlockingPlanEntity existing = blockingMapper.selectForUpdate(projectId, req.shotId());
        if (existing == null) {
            StageBlockingPlanEntity created = StageBlockingPlanEntity.builder()
                    .projectId(projectId)
                    .sceneId(sceneId)
                    .shotId(req.shotId())
                    .stageWidthM(dec(stageW, 2))
                    .stageDepthM(dec(stageD, 2))
                    .primaryAxisAAssetId(axisPair[0])
                    .primaryAxisBAssetId(axisPair[1])
                    .intentionalAxisCross(Boolean.TRUE.equals(req.intentionalAxisCross()) ? 1 : 0)
                    .actorsJson(json.write(actors))
                    .cameraJson(json.write(normalizedCamera))
                    .derivedProjectionJson(json.write(projection))
                    .geometricPassed(1)
                    .lastIssuesJson("[]")
                    .version(0)
                    .updatedBy(actorId)
                    .createTime(now)
                    .updateTime(now)
                    .build();
            try {
                blockingMapper.insert(created);
                return toBlockingView(created);
            } catch (DuplicateKeyException raced) {
                existing = blockingMapper.selectForUpdate(projectId, req.shotId());
                if (existing == null) {
                    throw raced;
                }
            }
        }
        int currentVersion = orZero(existing.getVersion());
        if (req.expectedVersion() != null && !req.expectedVersion().equals(currentVersion)) {
            throw SupervisionException.versionConflict("stageBlockingPlan", existing.getId(),
                    req.expectedVersion(), currentVersion);
        }
        existing.setSceneId(sceneId);
        existing.setStageWidthM(dec(stageW, 2));
        existing.setStageDepthM(dec(stageD, 2));
        existing.setPrimaryAxisAAssetId(axisPair[0]);
        existing.setPrimaryAxisBAssetId(axisPair[1]);
        existing.setIntentionalAxisCross(Boolean.TRUE.equals(req.intentionalAxisCross()) ? 1 : 0);
        existing.setActorsJson(json.write(actors));
        existing.setCameraJson(json.write(normalizedCamera));
        existing.setDerivedProjectionJson(json.write(projection));
        existing.setVersion(currentVersion + 1);
        existing.setUpdatedBy(actorId);
        existing.setUpdateTime(now);
        blockingMapper.updateById(existing);
        return toBlockingView(existing);
    }

    public BlockingDetailView getBlockingDetail(Long projectId, Long shotId) {
        ownership.requireProjectId(projectId);
        ownership.verifyOptionalShotOwnership(projectId, shotId);
        StageBlockingPlanEntity plan = blockingMapper.selectOne(
                Wrappers.<StageBlockingPlanEntity>lambdaQuery()
                        .eq(StageBlockingPlanEntity::getProjectId, projectId)
                        .eq(StageBlockingPlanEntity::getShotId, shotId));
        if (plan == null) {
            return new BlockingDetailView(null, null);
        }
        StageKeyframeAnchorPairEntity anchor = anchorMapper.selectOne(
                Wrappers.<StageKeyframeAnchorPairEntity>lambdaQuery()
                        .eq(StageKeyframeAnchorPairEntity::getProjectId, projectId)
                        .eq(StageKeyframeAnchorPairEntity::getShotId, shotId));
        return new BlockingDetailView(toBlockingView(plan), anchor == null ? null : toAnchorView(anchor));
    }

    @Transactional(rollbackFor = Exception.class)
    public SceneSpatialValidationReport validateSceneSpatialContinuity(Long projectId, Long sceneId,
                                                                       Double maxStepMeters,
                                                                       boolean persistFlags) {
        return validateSceneSpatialContinuityInternal(projectId, sceneId, maxStepMeters, persistFlags);
    }

    SceneSpatialValidationReport validateSceneSpatialContinuityInternal(Long projectId, Long sceneId,
                                                                        Double maxStepMeters,
                                                                        boolean persistFlags) {
        ownership.requireProjectId(projectId);
        if (sceneId == null || sceneId <= 0) {
            throw SupervisionException.invalid("sceneId 必须为正整数");
        }
        ownership.verifyOptionalSceneOwnership(projectId, sceneId);
        double teleportThreshold = maxStepMeters == null
                ? DEFAULT_TELEPORT_THRESHOLD_M : Math.max(0.5, Math.min(50.0, maxStepMeters));

        List<StageBlockingPlanEntity> plans = blockingMapper.selectList(
                Wrappers.<StageBlockingPlanEntity>lambdaQuery()
                        .eq(StageBlockingPlanEntity::getProjectId, projectId)
                        .eq(StageBlockingPlanEntity::getSceneId, sceneId));
        if (plans.isEmpty()) {
            return new SceneSpatialValidationReport(projectId, sceneId, 0, true, 0, 0, List.of(), List.of());
        }

        // 按分镜 sortOrder 严格排序
        List<StoryboardItem> sceneShots = ownership.findProjectShotsByScene(projectId, sceneId);
        Map<Long, Integer> shotOrderMap = new HashMap<>();
        for (int i = 0; i < sceneShots.size(); i++) {
            shotOrderMap.put(sceneShots.get(i).getId(), i);
        }
        plans.sort(Comparator
                .comparing((StageBlockingPlanEntity p) -> shotOrderMap.getOrDefault(p.getShotId(), Integer.MAX_VALUE))
                .thenComparing(StageBlockingPlanEntity::getShotId));

        List<SpatialIssue> allIssues = new ArrayList<>();
        Map<Long, List<SpatialIssue>> issuesByShot = new LinkedHashMap<>();
        int axisCrossCount = 0;
        int teleportCount = 0;

        StageBlockingPlanEntity prev = null;
        for (StageBlockingPlanEntity curr : plans) {
            issuesByShot.putIfAbsent(curr.getShotId(), new ArrayList<>());
            if (prev != null) {
                List<StageActorInput> prevActors = readActors(prev.getActorsJson());
                List<StageActorInput> currActors = readActors(curr.getActorsJson());
                CameraRigInput prevCam = readCamera(prev.getCameraJson());
                CameraRigInput currCam = readCamera(curr.getCameraJson());

                // 1. 180° 主互动轴线跨镜跳轴检测
                if (prev.getPrimaryAxisAAssetId() != null && prev.getPrimaryAxisBAssetId() != null
                        && sameUnorderedPair(
                                prev.getPrimaryAxisAAssetId(), prev.getPrimaryAxisBAssetId(),
                                curr.getPrimaryAxisAAssetId(), curr.getPrimaryAxisBAssetId())) {
                    StageActorInput aCurr = findActorByAssetId(currActors, prev.getPrimaryAxisAAssetId());
                    StageActorInput bCurr = findActorByAssetId(currActors, prev.getPrimaryAxisBAssetId());
                    StageActorInput aPrev = findActorByAssetId(prevActors, prev.getPrimaryAxisAAssetId());
                    StageActorInput bPrev = findActorByAssetId(prevActors, prev.getPrimaryAxisBAssetId());
                    if (aCurr != null && bCurr != null && aPrev != null && bPrev != null) {
                        double prevSide = signedCross(
                                bPrev.x() - aPrev.x(), bPrev.z() - aPrev.z(),
                                prevCam.camX() - aPrev.x(), prevCam.camZ() - aPrev.z());
                        double currSide = signedCross(
                                bCurr.x() - aCurr.x(), bCurr.z() - aCurr.z(),
                                currCam.camX() - aCurr.x(), currCam.camZ() - aCurr.z());
                        boolean intentional = Integer.valueOf(1).equals(curr.getIntentionalAxisCross());
                        if (!intentional && Math.abs(prevSide) > 1e-4 && Math.abs(currSide) > 1e-4
                                && prevSide * currSide < 0) {
                            double[] reflected = reflectPointAcrossLine(
                                    currCam.camX(), currCam.camZ(),
                                    aCurr.x(), aCurr.z(), bCurr.x(), bCurr.z());
                            axisCrossCount++;
                            SpatialIssue issue = new SpatialIssue(
                                    "GEOMETRIC_180_AXIS_CROSS", "ERROR",
                                    curr.getShotId(), prev.getShotId(), null,
                                    round2(reflected[0]), round2(reflected[1]), null,
                                    String.format(Locale.ROOT,
                                            "镜头 #%d 相对前镜 #%d 越过 180° 主互动轴线（AB 银幕左右落位将颠倒），建议将机位镜像修正至 (%.2f, %.2f)",
                                            curr.getShotId(), prev.getShotId(), reflected[0], reflected[1]));
                            allIssues.add(issue);
                            issuesByShot.get(curr.getShotId()).add(issue);
                        }
                    }
                }

                // 2. 角色无走位声明瞬移检测
                for (StageActorInput currActor : currActors) {
                    if (currActor.assetId() == null || Boolean.TRUE.equals(currActor.repositioned())) {
                        continue;
                    }
                    StageActorInput prevActor = findActorByAssetId(prevActors, currActor.assetId());
                    if (prevActor != null) {
                        double dist = Math.hypot(currActor.x() - prevActor.x(), currActor.z() - prevActor.z());
                        if (dist > teleportThreshold) {
                            teleportCount++;
                            SpatialIssue issue = new SpatialIssue(
                                    "UNEXPLAINED_ACTOR_TELEPORT", "ERROR",
                                    curr.getShotId(), prev.getShotId(), currActor.assetId(),
                                    null, null, round2(dist),
                                    String.format(Locale.ROOT,
                                            "角色 %s 在相邻镜头 #%d -> #%d 之间无走位声明位移 %.2fm（阈值 %.2fm）",
                                            safeLabel(currActor), prev.getShotId(), curr.getShotId(),
                                            dist, teleportThreshold));
                            allIssues.add(issue);
                            issuesByShot.get(curr.getShotId()).add(issue);
                        }
                    }
                }
            }
            prev = curr;
        }

        List<BlockingPlanView> views = new ArrayList<>();
        for (StageBlockingPlanEntity plan : plans) {
            List<SpatialIssue> shotIssues = issuesByShot.getOrDefault(plan.getShotId(), List.of());
            boolean shotPassed = shotIssues.isEmpty();
            if (persistFlags) {
                plan.setGeometricPassed(shotPassed ? 1 : 0);
                plan.setLastIssuesJson(json.write(shotIssues));
                plan.setUpdateTime(LocalDateTime.now());
                blockingMapper.updateById(plan);
            }
            views.add(toBlockingViewWithOverride(plan, shotPassed, shotIssues));
        }
        if (persistFlags && axisCrossCount > 0 && eventOutboxService != null) {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("sceneId", sceneId);
            payload.put("shotCount", plans.size());
            payload.put("axisCrossCount", axisCrossCount);
            payload.put("teleportCount", teleportCount);
            payload.put("blockedShotIds", allIssues.stream()
                    .filter(i -> "GEOMETRIC_180_AXIS_CROSS".equals(i.code()))
                    .map(SpatialIssue::shotId)
                    .distinct()
                    .toList());
            eventOutboxService.publishEvent(
                    projectId,
                    null,
                    Phase2bEventTypes.STAGE_AXIS_CROSS_BLOCKED,
                    TargetKinds.STORYBOARD_SCENE,
                    sceneId,
                    payload);
        }
        return new SceneSpatialValidationReport(
                projectId, sceneId, plans.size(), allIssues.isEmpty(), axisCrossCount, teleportCount, allIssues, views);
    }

    /**
     * 事务外渲染双联 2.5D 舞台导图 + 绑定首尾双关键帧，可选同步回写 Phase 2A 提示词规范（遵守锁稿与租约）。
     */
    public KeyframeAnchorPairView composeKeyframeAnchorPair(Long projectId, ComposeKeyframePairRequest req,
                                                            CanvasActor actor, boolean humanAction) {
        MediaIoBoundary.requireOutsideTransaction();
        ownership.requireProjectId(projectId);
        if (req == null || req.shotId() == null || req.shotId() <= 0) {
            throw SupervisionException.invalid("shotId 必须为正整数");
        }
        ownership.verifyOptionalShotOwnership(projectId, req.shotId());
        String firstMediaId = ownership.verifyOptionalManagedMedia(projectId, req.firstKeyframeMediaId());
        String lastMediaId = ownership.verifyOptionalManagedMedia(projectId, req.lastKeyframeMediaId());
        boolean syncToPrompt = Boolean.TRUE.equals(req.syncToPromptSpec());
        if (syncToPrompt) {
            ownership.verifyControlledWriteAllowedWithoutConsume(projectId, TargetKinds.SHOT, req.shotId(),
                    false, false, req.holderId(), req.overrideToken(), humanAction);
        }

        StageBlockingPlanEntity plan = blockingMapper.selectOne(
                Wrappers.<StageBlockingPlanEntity>lambdaQuery()
                        .eq(StageBlockingPlanEntity::getProjectId, projectId)
                        .eq(StageBlockingPlanEntity::getShotId, req.shotId()));
        if (plan == null) {
            throw SupervisionException.notFound("该镜头尚未配置 2.5D 舞台走位方案: shotId=" + req.shotId());
        }

        SceneSpatialValidationReport validation = validateSceneSpatialContinuityInternal(
                projectId, plan.getSceneId(), DEFAULT_TELEPORT_THRESHOLD_M, false);
        BlockingPlanView planView = validation.plans().stream()
                .filter(p -> Objects.equals(p.shotId(), req.shotId()))
                .findFirst()
                .orElseGet(() -> toBlockingView(plan));
        SpatialIssue crossIssue = planView.issues().stream()
                .filter(i -> "GEOMETRIC_180_AXIS_CROSS".equals(i.code()))
                .findFirst()
                .orElse(null);

        // 事务外安全加载缩略图与绘制双联 PNG
        List<Path> temps = new ArrayList<>();
        String stageGuideMediaId;
        try {
            BufferedImage firstImg = loadOptionalImage(projectId, firstMediaId, actor, temps);
            BufferedImage lastImg = loadOptionalImage(projectId, lastMediaId, actor, temps);

            List<Phase3aMediaSignalHelper.StageGuideActor> guideActors = new ArrayList<>();
            List<StageActorInput> rawActors = planView.actors();
            List<ActorProjection> projected = planView.projection().actors();
            for (int i = 0; i < projected.size(); i++) {
                ActorProjection p = projected.get(i);
                StageActorInput raw = i < rawActors.size() ? rawActors.get(i) : null;
                BufferedImage thumb = raw == null ? null : loadOptionalImage(projectId, raw.previewMediaId(), actor, temps);
                guideActors.add(new Phase3aMediaSignalHelper.StageGuideActor(
                        p.assetId(), p.label(), p.x(), p.z(), p.facingDeg(),
                        p.screenX(), p.screenSlot(), p.viewAngle(), p.depthRole(),
                        p.heldPropHand(), p.propScreenSide(), thumb));
            }
            Phase3aMediaSignalHelper.StageGuideSpec guideSpec = new Phase3aMediaSignalHelper.StageGuideSpec(
                    planView.stageWidthM(),
                    planView.stageDepthM(),
                    planView.camera().camX(),
                    planView.camera().camZ(),
                    planView.camera().lookAtX(),
                    planView.camera().lookAtZ(),
                    planView.camera().fovDeg(),
                    crossIssue == null ? null : crossIssue.suggestedCamX(),
                    crossIssue == null ? null : crossIssue.suggestedCamZ(),
                    planView.primaryAxisAAssetId(),
                    planView.primaryAxisBAssetId(),
                    planView.geometricPassed(),
                    guideActors,
                    firstImg,
                    lastImg,
                    "SHOT #" + req.shotId() + " · " + planView.camera().rigPreset() + " · " + planView.camera().elevation(),
                    planView.projection().handednessGuardClause());

            Path guidePng = Files.createTempFile("afv-p3a-stage-guide-", ".png");
            temps.add(guidePng);
            signalHelper.renderStageGuideDualPng(guideSpec, guidePng);
            MediaResource ingested = mediaHelper.ingestGuide(
                    projectId, guidePng, "stage-guide-shot-" + req.shotId() + ".png", "image/png",
                    "p3a-stage-guide", actor,
                    ArtifactPurpose.ANIMATIC_GUIDE_FRAME, MediaKind.IMAGE);
            stageGuideMediaId = ingested.id();
        } catch (IOException ioEx) {
            throw new SupervisionException(500, "STAGE_GUIDE_RENDER_FAILED",
                    "渲染 2.5D 舞台空间引导图失败: " + ioEx.getMessage(), Map.of());
        } finally {
            for (Path temp : temps) {
                mediaHelper.deleteQuietly(temp);
            }
        }

        // 短事务内落库锚点对并按需同步 Phase 2A PromptShotSpec
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return tx.execute(status -> {
            LocalDateTime now = LocalDateTime.now();
            if (syncToPrompt) {
                ownership.requireControlledWriteAllowed(projectId, TargetKinds.SHOT, req.shotId(),
                        false, false, req.holderId(), req.overrideToken(), humanAction);
            }
            StageKeyframeAnchorPairEntity existing = anchorMapper.selectForUpdate(projectId, req.shotId());
            if (existing == null) {
                existing = StageKeyframeAnchorPairEntity.builder()
                        .projectId(projectId)
                        .shotId(req.shotId())
                        .blockingPlanId(plan.getId())
                        .stageGuideMediaId(stageGuideMediaId)
                        .firstFrameMediaId(firstMediaId)
                        .firstKeyframeMediaId(firstMediaId)
                        .lastFrameMediaId(lastMediaId)
                        .lastKeyframeMediaId(lastMediaId)
                        .compiledFramingAxisClause(planView.projection().compiledFramingAxisClause())
                        .compiledInitialStateClause(planView.projection().compiledInitialStateClause())
                        .compiledEndStateClause(planView.projection().compiledEndStateClause())
                        .handednessGuardClause(planView.projection().handednessGuardClause())
                        .syncToPromptSpec(syncToPrompt ? 1 : 0)
                        .version(0)
                        .updatedBy(actor.userId())
                        .createTime(now)
                        .updateTime(now)
                        .build();
                anchorMapper.insert(existing);
            } else {
                existing.setBlockingPlanId(plan.getId());
                existing.setStageGuideMediaId(stageGuideMediaId);
                existing.setFirstFrameMediaId(firstMediaId);
                existing.setFirstKeyframeMediaId(firstMediaId);
                existing.setLastFrameMediaId(lastMediaId);
                existing.setLastKeyframeMediaId(lastMediaId);
                existing.setCompiledFramingAxisClause(planView.projection().compiledFramingAxisClause());
                existing.setCompiledInitialStateClause(planView.projection().compiledInitialStateClause());
                existing.setCompiledEndStateClause(planView.projection().compiledEndStateClause());
                existing.setHandednessGuardClause(planView.projection().handednessGuardClause());
                existing.setSyncToPromptSpec(syncToPrompt ? 1 : existing.getSyncToPromptSpec());
                existing.setVersion(orZero(existing.getVersion()) + 1);
                existing.setUpdatedBy(actor.userId());
                existing.setUpdateTime(now);
                anchorMapper.updateById(existing);
            }
            if (syncToPrompt && promptSpecMapper != null) {
                syncClausesToPromptSpec(projectId, plan.getSceneId(), req.shotId(), planView.projection(),
                        actor.userId(), now);
            }
            return toAnchorView(existing);
        });
    }

    public DerivedProjection computeProjection(List<StageActorInput> actors, CameraRigInput camera,
                                               Long axisAAssetId, Long axisBAssetId,
                                               double stageWidthM, double stageDepthM) {
        double dx = camera.lookAtX() - camera.camX();
        double dz = camera.lookAtZ() - camera.camZ();
        double len = Math.hypot(dx, dz);
        if (len < 1e-6) {
            throw SupervisionException.invalid("摄像机位置与 lookAt 目标点不能重合");
        }
        double fx = dx / len;
        double fz = dz / len;
        // 右手平面坐标系：F=(fx,fz), R=(fz,-fx)
        double rx = fz;
        double rz = -fx;
        double fovDeg = camera.fovDeg() == null ? 50.0 : camera.fovDeg();
        double halfTan = Math.tan(Math.toRadians(fovDeg) / 2.0);

        List<ActorProjection> projected = new ArrayList<>();
        List<String> framingParts = new ArrayList<>();
        List<String> handednessParts = new ArrayList<>();
        List<String> initialParts = new ArrayList<>();
        List<String> endParts = new ArrayList<>();

        for (StageActorInput actor : actors) {
            double relX = actor.x() - camera.camX();
            double relZ = actor.z() - camera.camZ();
            double depth = relX * fx + relZ * fz;
            double lateral = relX * rx + relZ * rz;
            boolean behindCamera = depth <= 0.05;
            double safeDepth = Math.max(depth, 0.05);
            double rawScreenX = 0.5 + (lateral / safeDepth) / (2.0 * halfTan);
            double screenX = clamp(rawScreenX, 0.0, 1.0);
            String screenSlot = screenX < 0.38 ? "SCREEN_LEFT"
                    : (screenX > 0.62 ? "SCREEN_RIGHT" : "SCREEN_CENTER");

            String depthRole = "MIDGROUND";
            if (behindCamera || (depth < 1.65 && Math.abs(screenX - 0.5) < 0.48 && actors.size() > 1)) {
                depthRole = "FOREGROUND_OCCLUDER_OTS";
            } else if (depth > Math.max(stageWidthM, stageDepthM) * 0.65) {
                depthRole = "BACKGROUND";
            }

            // 角色朝向：0°=+Z, 90°=+X -> A=(sin, cos)
            double rad = Math.toRadians(actor.facingDeg());
            double ax = Math.sin(rad);
            double az = Math.cos(rad);
            double vLen = Math.hypot(camera.camX() - actor.x(), camera.camZ() - actor.z());
            double vx = vLen < 1e-6 ? -fx : (camera.camX() - actor.x()) / vLen;
            double vz = vLen < 1e-6 ? -fz : (camera.camZ() - actor.z()) / vLen;
            double facingDotCam = ax * vx + az * vz;
            String viewAngle;
            if (facingDotCam >= 0.78) {
                viewAngle = "FRONTAL";
            } else if (facingDotCam >= 0.25) {
                viewAngle = "THREE_QUARTER";
            } else if (facingDotCam >= -0.35) {
                viewAngle = "PROFILE";
            } else {
                viewAngle = "OVER_SHOULDER_BACK";
            }
            double gazeLat = ax * rx + az * rz;
            String gazeDirection;
            if (gazeLat > 0.18) {
                gazeDirection = "LOOKING_SCREEN_RIGHT";
            } else if (gazeLat < -0.18) {
                gazeDirection = "LOOKING_SCREEN_LEFT";
            } else {
                gazeDirection = facingDotCam >= 0 ? "LOOKING_TOWARD_CAMERA" : "LOOKING_AWAY_FROM_CAMERA";
            }

            // 持物真实银幕左右判定：使用与摄像机相同的右向算子 AR=(az, -ax)
            String hand = actor.heldPropHand() == null ? "NONE" : actor.heldPropHand();
            String propScreenSide = "NONE";
            if ("RIGHT".equals(hand) || "LEFT".equals(hand)) {
                double sign = "RIGHT".equals(hand) ? 1.0 : -1.0;
                double hx = az * sign;
                double hz = -ax * sign;
                double handDotR = hx * rx + hz * rz;
                double handDotF = hx * fx + hz * fz;
                if (handDotR > 0.15) {
                    propScreenSide = "VIEWER_RIGHT_SIDE";
                } else if (handDotR < -0.15) {
                    propScreenSide = "VIEWER_LEFT_SIDE";
                } else {
                    propScreenSide = handDotF < 0 ? "VIEWER_NEAR_CAMERA" : "VIEWER_FAR_FROM_CAMERA";
                }
                handednessParts.add(String.format(Locale.ROOT,
                        "%s holds prop strictly in anatomical %s hand (appears on %s of body; do NOT mirror)",
                        safeLabel(actor), hand, propScreenSide));
            } else if ("BOTH".equals(hand)) {
                propScreenSide = "BOTH_HANDS_CENTER";
                handednessParts.add(safeLabel(actor) + " holds prop with BOTH hands centered");
            }

            ActorProjection proj = new ActorProjection(
                    actor.assetId(), safeLabel(actor),
                    round2(actor.x()), round2(actor.z()), round2(actor.facingDeg()),
                    round2(depth), round2(lateral), round3(screenX),
                    screenSlot, depthRole, viewAngle, gazeDirection,
                    hand, propScreenSide, behindCamera);
            projected.add(proj);
            framingParts.add(String.format(Locale.ROOT,
                    "%s at %s(x=%.2f, %s, %s, %s)",
                    proj.label(), proj.screenSlot(), proj.screenX(),
                    proj.viewAngle(), proj.gazeDirection(), proj.depthRole()));
            initialParts.add(String.format(Locale.ROOT,
                    "%s starts in %s posture=%s at %s",
                    proj.label(), proj.viewAngle(),
                    actor.posture() == null ? "STAND" : actor.posture(),
                    proj.screenSlot()));
            endParts.add(String.format(Locale.ROOT,
                    "%s holds %s eyeline=%s for handoff",
                    proj.label(), proj.screenSlot(), proj.gazeDirection()));
        }

        Double axisSide = null;
        if (axisAAssetId != null && axisBAssetId != null) {
            StageActorInput a = findActorByAssetId(actors, axisAAssetId);
            StageActorInput b = findActorByAssetId(actors, axisBAssetId);
            if (a != null && b != null) {
                axisSide = round4(signedCross(
                        b.x() - a.x(), b.z() - a.z(),
                        camera.camX() - a.x(), camera.camZ() - a.z()));
            }
        }
        String framingClause = String.format(Locale.ROOT,
                "[RIG:%s/%s FOV:%.0f° AXIS_SIDE:%s] %s",
                camera.rigPreset(), camera.elevation(), fovDeg,
                axisSide == null ? "N/A" : (axisSide >= 0 ? "+" : "-"),
                String.join("; ", framingParts));
        String handednessClause = handednessParts.isEmpty()
                ? "Maintain anatomical left/right consistency; do NOT mirror frame."
                : String.join("; ", handednessParts);
        return new DerivedProjection(
                projected,
                axisSide,
                framingClause,
                String.join("; ", initialParts),
                String.join("; ", endParts),
                handednessClause);
    }

    public double[] reflectPointAcrossLine(double px, double pz,
                                           double ax, double az, double bx, double bz) {
        double abx = bx - ax;
        double abz = bz - az;
        double lenSq = abx * abx + abz * abz;
        if (lenSq < 1e-8) {
            return new double[]{px, pz};
        }
        double t = ((px - ax) * abx + (pz - az) * abz) / lenSq;
        double projX = ax + t * abx;
        double projZ = az + t * abz;
        return new double[]{2.0 * projX - px, 2.0 * projZ - pz};
    }

    private void syncClausesToPromptSpec(Long projectId, Long sceneId, Long shotId,
                                         DerivedProjection projection, Long actorId, LocalDateTime now) {
        PromptShotSpecEntity spec = promptSpecMapper.selectForUpdate(projectId, shotId);
        if (spec == null) {
            spec = PromptShotSpecEntity.builder()
                    .projectId(projectId)
                    .sceneId(sceneId)
                    .shotId(shotId)
                    .modelProfile("H3_DEFAULT")
                    .targetDurationSec(BigDecimal.valueOf(3.50))
                    .framingAndAxis(projection.compiledFramingAxisClause())
                    .initialFrameState(projection.compiledInitialStateClause())
                    .endFrameHandoffState(projection.compiledEndStateClause())
                    .styleAndNegativeGuards(projection.handednessGuardClause())
                    .compiledVersion(0)
                    .completenessScore(0)
                    .gatePassed(0)
                    .version(0)
                    .updatedBy(actorId)
                    .createTime(now)
                    .updateTime(now)
                    .build();
            promptSpecMapper.insert(spec);
            return;
        }
        spec.setFramingAndAxis(projection.compiledFramingAxisClause());
        spec.setInitialFrameState(projection.compiledInitialStateClause());
        spec.setEndFrameHandoffState(projection.compiledEndStateClause());
        String existingNeg = spec.getStyleAndNegativeGuards();
        if (existingNeg == null || !existingNeg.contains(projection.handednessGuardClause())) {
            spec.setStyleAndNegativeGuards(existingNeg == null || existingNeg.isBlank()
                    ? projection.handednessGuardClause()
                    : existingNeg + " | " + projection.handednessGuardClause());
        }
        spec.setVersion(orZero(spec.getVersion()) + 1);
        spec.setUpdatedBy(actorId);
        spec.setUpdateTime(now);
        promptSpecMapper.updateById(spec);
    }

    private BufferedImage loadOptionalImage(Long projectId, String mediaId, CanvasActor actor,
                                            List<Path> temps) throws IOException {
        if (mediaId == null || mediaId.isBlank()) {
            return null;
        }
        Path file = mediaHelper.copyManagedMediaToTemp(projectId, mediaId, actor, "afv-p3a-img-", ".img");
        temps.add(file);
        return ImageIO.read(file.toFile());
    }

    private Long[] resolveAxisPair(Long a, Long b, List<StageActorInput> actors) {
        if (a != null && b != null && !a.equals(b)) {
            return new Long[]{a, b};
        }
        List<Long> ids = actors.stream()
                .map(StageActorInput::assetId)
                .filter(Objects::nonNull)
                .distinct()
                .sorted()
                .toList();
        if (ids.size() >= 2) {
            return new Long[]{ids.get(0), ids.get(1)};
        }
        return new Long[]{a, b};
    }

    private boolean sameUnorderedPair(Long a1, Long b1, Long a2, Long b2) {
        if (a1 == null || b1 == null || a2 == null || b2 == null) {
            return false;
        }
        return (a1.equals(a2) && b1.equals(b2)) || (a1.equals(b2) && b1.equals(a2));
    }

    private StageActorInput findActorByAssetId(List<StageActorInput> actors, Long assetId) {
        if (assetId == null) {
            return null;
        }
        for (StageActorInput actor : actors) {
            if (assetId.equals(actor.assetId())) {
                return actor;
            }
        }
        return null;
    }

    private double signedCross(double ux, double uz, double vx, double vz) {
        return ux * vz - uz * vx;
    }

    private BlockingPlanView toBlockingView(StageBlockingPlanEntity e) {
        List<SpatialIssue> issues = e.getLastIssuesJson() == null || e.getLastIssuesJson().isBlank()
                ? List.of() : json.read(e.getLastIssuesJson(), ISSUE_LIST);
        return toBlockingViewWithOverride(e, Integer.valueOf(1).equals(e.getGeometricPassed()),
                issues == null ? List.of() : issues);
    }

    private BlockingPlanView toBlockingViewWithOverride(StageBlockingPlanEntity e, boolean passed,
                                                        List<SpatialIssue> issues) {
        DerivedProjection proj = e.getDerivedProjectionJson() == null || e.getDerivedProjectionJson().isBlank()
                ? new DerivedProjection(List.of(), null, "", "", "", "")
                : json.read(e.getDerivedProjectionJson(), DerivedProjection.class);
        return new BlockingPlanView(
                e.getId(),
                e.getProjectId(),
                e.getSceneId(),
                e.getShotId(),
                e.getStageWidthM() == null ? 10.0 : e.getStageWidthM().doubleValue(),
                e.getStageDepthM() == null ? 10.0 : e.getStageDepthM().doubleValue(),
                e.getPrimaryAxisAAssetId(),
                e.getPrimaryAxisBAssetId(),
                Integer.valueOf(1).equals(e.getIntentionalAxisCross()),
                readActors(e.getActorsJson()),
                readCamera(e.getCameraJson()),
                proj,
                passed,
                issues,
                orZero(e.getVersion()),
                e.getUpdateTime());
    }

    private KeyframeAnchorPairView toAnchorView(StageKeyframeAnchorPairEntity e) {
        return new KeyframeAnchorPairView(
                e.getId(),
                e.getProjectId(),
                e.getShotId(),
                e.getBlockingPlanId(),
                e.getStageGuideMediaId(),
                ShotFrames.anchor(e.getFirstFrameMediaId(), e.getFirstKeyframeMediaId(), true),
                ShotFrames.anchor(e.getLastFrameMediaId(), e.getLastKeyframeMediaId(), false),
                e.getCompiledFramingAxisClause(),
                e.getCompiledInitialStateClause(),
                e.getCompiledEndStateClause(),
                e.getHandednessGuardClause(),
                Integer.valueOf(1).equals(e.getSyncToPromptSpec()),
                orZero(e.getVersion()),
                e.getUpdateTime());
    }

    private List<StageActorInput> readActors(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<StageActorInput> list = json.read(raw, ACTOR_LIST);
        return list == null ? List.of() : list;
    }

    private CameraRigInput readCamera(String raw) {
        return json.read(raw, CameraRigInput.class);
    }

    private String normalizeOptionalEnum(String raw, Set<String> allowed, String defaultVal, String field) {
        if (raw == null || raw.isBlank()) {
            return defaultVal;
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (!allowed.contains(upper)) {
            throw SupervisionException.invalid(field + " 取值无效: " + raw);
        }
        return upper;
    }

    private String safeLabel(StageActorInput actor) {
        if (actor.label() != null && !actor.label().isBlank()) {
            return actor.label().trim();
        }
        return actor.assetId() == null ? "Actor" : "A" + actor.assetId();
    }

    private double boundedDouble(Double value, double defaultVal, double min, double max, String field) {
        double v = value == null ? defaultVal : value;
        if (!Double.isFinite(v) || v < min || v > max) {
            throw SupervisionException.invalid(field + " 超出有效范围 [" + min + ", " + max + "]");
        }
        return v;
    }

    private double clamp(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }

    private BigDecimal dec(double v, int scale) {
        return BigDecimal.valueOf(v).setScale(scale, RoundingMode.HALF_UP);
    }

    private double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private double round3(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }

    private double round4(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }

    private int orZero(Integer value) {
        return value == null ? 0 : value;
    }
}

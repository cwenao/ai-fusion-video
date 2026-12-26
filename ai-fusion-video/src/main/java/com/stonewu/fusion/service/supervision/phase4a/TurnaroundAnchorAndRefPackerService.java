package com.stonewu.fusion.service.supervision.phase4a;

import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.supervision.ArtifactPurpose;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.phase2a.BibleCharacterVariantEntity;
import com.stonewu.fusion.entity.supervision.phase2a.BibleSceneRigEntity;
import com.stonewu.fusion.entity.supervision.phase3a.StageBlockingPlanEntity;
import com.stonewu.fusion.entity.supervision.phase3b.ShotTierRoutingPlanEntity;
import com.stonewu.fusion.entity.supervision.phase4a.ScaleLineupBoardEntity;
import com.stonewu.fusion.entity.supervision.phase4a.ShotReferencePackEntity;
import com.stonewu.fusion.entity.supervision.phase4a.VisualAnchorMatrixEntity;
import com.stonewu.fusion.entity.supervision.phase4b.WorldStateSnapshotEntity;
import com.stonewu.fusion.mapper.asset.AssetMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardEpisodeMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.ScaleLineupBoardMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.ShotReferencePackMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.VisualAnchorMatrixMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.WorldStateSnapshotMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.media.model.MediaResource;
import com.stonewu.fusion.service.supervision.CanonicalTargetKey;
import com.stonewu.fusion.service.supervision.SupervisionApproval;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import com.stonewu.fusion.service.supervision.TargetGovernanceService.TargetKey;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 能力 1：多视角定妆锚点矩阵、身高比例尺合成板与机位感知参考图装配引擎。
 */
@Service
public class TurnaroundAnchorAndRefPackerService {
    private static final Set<String> VALID_TARGET_KINDS = Set.of("CHARACTER_VARIANT", "PROP");
    private static final Set<String> CLOSEUP_SCALES = Set.of("CU", "ECU", "CLOSE_UP", "EXTREME_CLOSE_UP");
    private static final Set<String> HIGH_TIERS = Set.of("S_HERO", "A_CORE");
    private static final TypeReference<List<LineupMemberSpec>> LINEUP_MEMBER_LIST = new TypeReference<>() {
    };
    private static final TypeReference<List<SlotBinding>> SLOT_BINDING_LIST = new TypeReference<>() {
    };
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };
    private static final TypeReference<List<Phase4aMediaCompositorHelper.AntiBleedZone>> ZONE_LIST =
            new TypeReference<>() {
            };

    private final VisualAnchorMatrixMapper anchorMapper;
    private final ScaleLineupBoardMapper lineupMapper;
    private final ShotReferencePackMapper refPackMapper;
    private final WorldStateSnapshotMapper worldStateMapper;
    private final StoryboardEpisodeMapper storyboardEpisodeMapper;
    private final AssetMapper assetMapper;
    private final Phase4aOwnershipHelper ownership;
    private final Phase2aManagedMediaHelper mediaHelper;
    private final Phase4aMediaCompositorHelper compositor;
    private final PlatformTransactionManager transactionManager;
    private final CanvasJson json;

    @Autowired
    public TurnaroundAnchorAndRefPackerService(
            VisualAnchorMatrixMapper anchorMapper,
            ScaleLineupBoardMapper lineupMapper,
            ShotReferencePackMapper refPackMapper,
            ObjectProvider<WorldStateSnapshotMapper> worldStateMapperProvider,
            ObjectProvider<StoryboardEpisodeMapper> storyboardEpisodeMapperProvider,
            ObjectProvider<AssetMapper> assetMapperProvider,
            Phase4aOwnershipHelper ownership,
            Phase2aManagedMediaHelper mediaHelper,
            Phase4aMediaCompositorHelper compositor,
            PlatformTransactionManager transactionManager,
            CanvasJson json) {
        this.anchorMapper = anchorMapper;
        this.lineupMapper = lineupMapper;
        this.refPackMapper = refPackMapper;
        this.worldStateMapper = worldStateMapperProvider == null ? null : worldStateMapperProvider.getIfAvailable();
        this.storyboardEpisodeMapper = storyboardEpisodeMapperProvider == null
                ? null : storyboardEpisodeMapperProvider.getIfAvailable();
        this.assetMapper = assetMapperProvider == null ? null : assetMapperProvider.getIfAvailable();
        this.ownership = ownership;
        this.mediaHelper = mediaHelper;
        this.compositor = compositor;
        this.transactionManager = transactionManager;
        this.json = json;
    }

    public TurnaroundAnchorAndRefPackerService(
            VisualAnchorMatrixMapper anchorMapper,
            ScaleLineupBoardMapper lineupMapper,
            ShotReferencePackMapper refPackMapper,
            Phase4aOwnershipHelper ownership,
            Phase2aManagedMediaHelper mediaHelper,
            Phase4aMediaCompositorHelper compositor,
            PlatformTransactionManager transactionManager,
            CanvasJson json) {
        this.anchorMapper = anchorMapper;
        this.lineupMapper = lineupMapper;
        this.refPackMapper = refPackMapper;
        this.worldStateMapper = null;
        this.storyboardEpisodeMapper = null;
        this.assetMapper = null;
        this.ownership = ownership;
        this.mediaHelper = mediaHelper;
        this.compositor = compositor;
        this.transactionManager = transactionManager;
        this.json = json;
    }

    public record AnchorMatrixUpsertRequest(
            String targetKind,
            Long targetId,
            String frontMediaId,
            String side3qMediaId,
            String backMediaId,
            String expressionGridMediaId,
            String propDetailMediaId,
            Double heightCm,
            String bodyRatioTag,
            Boolean lockBaseline,
            String holderId,
            String overrideToken) {
    }

    public record AnchorMatrixView(
            Long id,
            Long projectId,
            String targetKind,
            Long targetId,
            String frontMediaId,
            String side3qMediaId,
            String backMediaId,
            String expressionGridMediaId,
            String propDetailMediaId,
            Double heightCm,
            String bodyRatioTag,
            int completenessScore,
            boolean gatePassed,
            int lockedVersion,
            LocalDateTime updatedAt) {
    }

    public record CompletenessGateRequest(
            String targetKind,
            Long targetId,
            Double cameraAzimuthDeg,
            String shotScaleCode,
            String shotTier,
            String holderId,
            String dispatchId,
            String overrideToken) {
        public CompletenessGateRequest(
                String targetKind,
                Long targetId,
                Double cameraAzimuthDeg,
                String shotScaleCode,
                String shotTier) {
            this(targetKind, targetId, cameraAzimuthDeg, shotScaleCode, shotTier, null, null, null);
        }
    }

    public record CompletenessGateReport(
            Long projectId,
            String targetKind,
            Long targetId,
            int completenessScore,
            boolean gatePassed,
            List<String> presentSlots,
            List<String> missingRequiredSlots,
            List<String> missingRecommendedSlots,
            String diagnosis) {
    }

    public record LineupMemberSpec(
            Long targetId,
            String label,
            Double heightCm,
            String bodyRatioTag,
            String mediaId) {
    }

    public record ScaleLineupComposeRequest(
            String boardCode,
            String title,
            List<LineupMemberSpec> members,
            Boolean lockBoard,
            String holderId,
            String overrideToken) {
    }

    public record ScaleLineupBoardView(
            Long id,
            Long projectId,
            String boardCode,
            String title,
            List<LineupMemberSpec> members,
            String renderedLineupMediaId,
            boolean locked,
            LocalDateTime updatedAt) {
    }

    public record ActorRefInput(
            Long characterVariantId,
            String label,
            Double facingDeg,
            Double screenXRatio,
            Double depthScale) {
    }

    public record RefPackCompileRequest(
            Long shotId,
            Double cameraAzimuthDeg,
            String shotScaleCode,
            String shotTier,
            Integer maxSlotBudget,
            String sceneBackdropMediaId,
            String colorTempTag,
            List<ActorRefInput> actors,
            List<Long> propAssetIds,
            String holderId,
            String overrideToken) {
    }

    public record SlotBinding(
            String targetKind,
            Long targetId,
            String label,
            String slotKind,
            String mediaId,
            double relativeAzimuthDeg,
            int priority,
            String reason) {
    }

    public record ShotReferencePackView(
            Long id,
            Long projectId,
            Long shotId,
            double cameraAzimuthDeg,
            String shotScaleCode,
            int maxSlotBudget,
            List<SlotBinding> selectedSlotBindings,
            String photobashedHeadPlateMediaId,
            String photobashedTailPlateMediaId,
            List<Phase4aMediaCompositorHelper.AntiBleedZone> antiBleedLayout,
            boolean readinessPassed,
            String diagnosisText,
            LocalDateTime updatedAt) {
    }

    public List<AnchorMatrixView> listAnchorMatrices(Long projectId, String targetKind, Long targetId) {
        ownership.requireProjectId(projectId);
        if (targetKind != null && !targetKind.isBlank()) {
            String normalizedKind = normalizeTargetKind(targetKind);
            if (targetId != null) {
                resolveGovernanceKeyForTarget(projectId, normalizedKind, targetId);
            }
            var query = Wrappers.<VisualAnchorMatrixEntity>lambdaQuery()
                    .eq(VisualAnchorMatrixEntity::getProjectId, projectId)
                    .eq(VisualAnchorMatrixEntity::getTargetKind, normalizedKind);
            if (targetId != null) {
                query.eq(VisualAnchorMatrixEntity::getTargetId, targetId);
            }
            query.orderByAsc(VisualAnchorMatrixEntity::getId);
            return anchorMapper.selectList(query).stream().map(this::toAnchorView).toList();
        }
        return anchorMapper.selectList(Wrappers.<VisualAnchorMatrixEntity>lambdaQuery()
                        .eq(VisualAnchorMatrixEntity::getProjectId, projectId)
                        .orderByAsc(VisualAnchorMatrixEntity::getTargetKind)
                        .orderByAsc(VisualAnchorMatrixEntity::getTargetId))
                .stream().map(this::toAnchorView).toList();
    }

    public AnchorMatrixView upsertAnchorMatrix(Long projectId, AnchorMatrixUpsertRequest req,
                                               Long actorId, boolean humanAction) {
        ownership.requireProjectId(projectId);
        if (req == null) {
            throw SupervisionException.invalid("请求体不能为空");
        }
        if (Boolean.TRUE.equals(req.lockBaseline())) {
            SupervisionApproval.requireManager(humanAction);
        }
        String targetKind = normalizeTargetKind(req.targetKind());
        Long govAssetId = resolveGovernanceKeyForTarget(projectId, targetKind, req.targetId());

        String frontId = ownership.verifyOptionalManagedMedia(projectId, req.frontMediaId());
        String side3qId = ownership.verifyOptionalManagedMedia(projectId, req.side3qMediaId());
        String backId = ownership.verifyOptionalManagedMedia(projectId, req.backMediaId());
        String exprId = ownership.verifyOptionalManagedMedia(projectId, req.expressionGridMediaId());
        String propId = ownership.verifyOptionalManagedMedia(projectId, req.propDetailMediaId());
        Double heightCm = req.heightCm() == null ? null : boundedDouble(req.heightCm(), 30.0, 350.0, "heightCm");

        ownership.verifyControlledWriteAllowedWithoutConsume(
                projectId, TargetKinds.ASSET, govAssetId, false, false,
                req.holderId(), req.overrideToken(), humanAction);

        ensureAnchorRowExists(projectId, targetKind, req.targetId());

        return inTx(() -> {
            ownership.requireControlledWriteAllowed(
                    projectId, TargetKinds.ASSET, govAssetId, false, false,
                    req.holderId(), req.overrideToken(), humanAction);
            VisualAnchorMatrixEntity entity = anchorMapper.selectForUpdate(projectId, targetKind, req.targetId());
            if (entity == null) {
                throw SupervisionException.notFound("定妆矩阵行初始化失败");
            }
            boolean slotChanged = (req.frontMediaId() != null && !Objects.equals(entity.getFrontMediaId(), frontId))
                    || (req.side3qMediaId() != null && !Objects.equals(entity.getSide3qMediaId(), side3qId))
                    || (req.backMediaId() != null && !Objects.equals(entity.getBackMediaId(), backId))
                    || (req.expressionGridMediaId() != null && !Objects.equals(entity.getExpressionGridMediaId(), exprId))
                    || (req.propDetailMediaId() != null && !Objects.equals(entity.getPropDetailMediaId(), propId));

            if (req.frontMediaId() != null) {
                entity.setFrontMediaId(frontId);
            }
            if (req.side3qMediaId() != null) {
                entity.setSide3qMediaId(side3qId);
            }
            if (req.backMediaId() != null) {
                entity.setBackMediaId(backId);
            }
            if (req.expressionGridMediaId() != null) {
                entity.setExpressionGridMediaId(exprId);
            }
            if (req.propDetailMediaId() != null) {
                entity.setPropDetailMediaId(propId);
            }
            if (heightCm != null) {
                entity.setHeightCm(dec(heightCm, 2));
            }
            if (req.bodyRatioTag() != null) {
                entity.setBodyRatioTag(trimOrNull(req.bodyRatioTag(), 48));
            }
            // 任何槽位变更先重置门禁状态并重新计算确定性完备度
            if (slotChanged || entity.getCompletenessScore() == null) {
                entity.setGatePassed(0);
            }
            CompletenessGateReport eval = computeCompleteness(projectId, entity, 0.0, "MS", null);
            entity.setCompletenessScore(eval.completenessScore());
            entity.setGatePassed(eval.gatePassed() ? 1 : 0);
            int ver = entity.getLockedVersion() == null ? 0 : entity.getLockedVersion();
            if (Boolean.TRUE.equals(req.lockBaseline())) {
                if (!eval.gatePassed()) {
                    throw SupervisionException.invalid("定妆矩阵未通过完备度门禁，无法锁定版本: " + eval.diagnosis());
                }
                entity.setLockedVersion(ver + 1);
            } else if (slotChanged) {
                entity.setLockedVersion(ver + 1);
            }
            entity.setUpdatedAt(LocalDateTime.now());
            anchorMapper.updateById(entity);
            return toAnchorView(entity);
        });
    }

    public CompletenessGateReport evaluateCompletenessGate(Long projectId, CompletenessGateRequest req) {
        return evaluateCompletenessGate(projectId, req, false);
    }

    public CompletenessGateReport evaluateCompletenessGate(Long projectId, CompletenessGateRequest req,
                                                           boolean humanAction) {
        ownership.requireProjectId(projectId);
        if (req == null) {
            throw SupervisionException.invalid("请求体不能为空");
        }
        String targetKind = normalizeTargetKind(req.targetKind());
        Long govAssetId = resolveGovernanceKeyForTarget(projectId, targetKind, req.targetId());
        double azimuth = req.cameraAzimuthDeg() == null ? 0.0 : normalizeAzimuth180(req.cameraAzimuthDeg());
        String scaleCode = normalizeScaleCode(req.shotScaleCode());
        String tier = req.shotTier() == null ? null : req.shotTier().trim().toUpperCase(Locale.ROOT);

        ownership.verifyControlledWriteAllowedWithoutConsume(
                projectId, TargetKinds.ASSET, govAssetId, false, false,
                req.holderId(), req.overrideToken(), humanAction);

        VisualAnchorMatrixEntity entity = anchorMapper.selectOne(Wrappers.<VisualAnchorMatrixEntity>lambdaQuery()
                .eq(VisualAnchorMatrixEntity::getProjectId, projectId)
                .eq(VisualAnchorMatrixEntity::getTargetKind, targetKind)
                .eq(VisualAnchorMatrixEntity::getTargetId, req.targetId()));
        if (entity == null) {
            throw SupervisionException.notFound("未找到目标定妆矩阵，请先创建: " + targetKind + "#" + req.targetId());
        }
        CompletenessGateReport report = computeCompleteness(projectId, entity, azimuth, scaleCode, tier);
        inTx(() -> {
            ownership.requireControlledWriteAllowed(
                    projectId, TargetKinds.ASSET, govAssetId, false, false,
                    req.holderId(), req.overrideToken(), humanAction);
            VisualAnchorMatrixEntity locked = anchorMapper.selectForUpdate(projectId, targetKind, req.targetId());
            if (locked != null) {
                locked.setCompletenessScore(report.completenessScore());
                locked.setGatePassed(report.gatePassed() ? 1 : 0);
                locked.setUpdatedAt(LocalDateTime.now());
                anchorMapper.updateById(locked);
            }
            return null;
        });
        return report;
    }

    public List<ScaleLineupBoardView> listScaleLineupBoards(Long projectId) {
        ownership.requireProjectId(projectId);
        return lineupMapper.selectList(Wrappers.<ScaleLineupBoardEntity>lambdaQuery()
                        .eq(ScaleLineupBoardEntity::getProjectId, projectId)
                        .orderByAsc(ScaleLineupBoardEntity::getId))
                .stream().map(this::toLineupView).toList();
    }

    public ScaleLineupBoardView composeScaleLineupBoard(Long projectId, ScaleLineupComposeRequest req,
                                                        CanvasActor actor, boolean humanAction) {
        MediaIoBoundary.requireOutsideTransaction();
        ownership.requireProjectId(projectId);
        if (req == null || req.boardCode() == null || req.boardCode().isBlank()) {
            throw SupervisionException.invalid("boardCode 不能为空");
        }
        if (req.members() == null || req.members().isEmpty() || req.members().size() > 12) {
            throw SupervisionException.invalid("members 数量须在 1..12 之间");
        }
        if (Boolean.TRUE.equals(req.lockBoard())) {
            SupervisionApproval.requireManager(humanAction);
        }
        String boardCode = req.boardCode().trim();
        if (boardCode.length() > 64) {
            throw SupervisionException.invalid("boardCode 长度不能超过 64");
        }
        String title = (req.title() == null || req.title().isBlank()) ? boardCode : req.title().trim();

        // 前置锁检查
        ScaleLineupBoardEntity existing = lineupMapper.selectOne(Wrappers.<ScaleLineupBoardEntity>lambdaQuery()
                .eq(ScaleLineupBoardEntity::getProjectId, projectId)
                .eq(ScaleLineupBoardEntity::getBoardCode, boardCode));
        if (existing != null && Integer.valueOf(1).equals(existing.getLocked()) && !humanAction) {
            throw new SupervisionException(409, "LOCKED_OVERWRITE_FORBIDDEN",
                    "该身高比例板已锁定，须由人类导演授权后再重新合成",
                    Map.of("boardCode", boardCode));
        }

        List<LineupMemberSpec> normalizedMembers = new ArrayList<>();
        List<Long> assetGovIds = new ArrayList<>();
        for (LineupMemberSpec m : req.members()) {
            if (m == null || m.targetId() == null || m.targetId() <= 0) {
                throw SupervisionException.invalid("成员 targetId 必须为正整数");
            }
            BibleCharacterVariantEntity variant = ownership.requireOwnedCharacterVariant(projectId, m.targetId());
            if (variant != null && variant.getCharacterAssetId() != null) {
                assetGovIds.add(variant.getCharacterAssetId());
            }
            VisualAnchorMatrixEntity matrix = anchorMapper.selectOne(Wrappers.<VisualAnchorMatrixEntity>lambdaQuery()
                    .eq(VisualAnchorMatrixEntity::getProjectId, projectId)
                    .eq(VisualAnchorMatrixEntity::getTargetKind, "CHARACTER_VARIANT")
                    .eq(VisualAnchorMatrixEntity::getTargetId, m.targetId()));
            Double heightCm = m.heightCm() != null
                    ? boundedDouble(m.heightCm(), 30.0, 350.0, "heightCm")
                    : (matrix != null && matrix.getHeightCm() != null ? matrix.getHeightCm().doubleValue() : null);
            if (heightCm == null) {
                throw SupervisionException.invalid("角色变体缺少 heightCm: " + m.targetId());
            }
            String mediaId = m.mediaId() != null && !m.mediaId().isBlank()
                    ? ownership.verifyRequiredManagedMedia(projectId, m.mediaId(), "member.mediaId")
                    : (matrix == null ? null : matrix.getFrontMediaId());
            if (mediaId == null || mediaId.isBlank()) {
                throw SupervisionException.invalid("角色变体缺少可用于比例板的定妆正视图: " + m.targetId());
            }
            String label = (m.label() != null && !m.label().isBlank())
                    ? m.label().trim()
                    : (variant != null && variant.getVariantName() != null ? variant.getVariantName() : "Var#" + m.targetId());
            String ratioTag = m.bodyRatioTag() != null ? m.bodyRatioTag() : (matrix == null ? null : matrix.getBodyRatioTag());
            normalizedMembers.add(new LineupMemberSpec(m.targetId(), label, heightCm, ratioTag, mediaId));
        }

        // 按全局顺序检查锁/租约
        assetGovIds.stream().distinct().sorted(Comparator.comparing(
                    id -> new TargetKey(TargetKinds.ASSET, id), TargetKey.ORDER)).forEach(assetId ->
                ownership.verifyControlledWriteAllowedWithoutConsume(
                        projectId, TargetKinds.ASSET, assetId, false, false,
                        req.holderId(), req.overrideToken(), humanAction));

        // 事务外下载真实图片并 Java2D 渲染 PNG
        List<Path> tempFiles = new ArrayList<>();
        String renderedMediaId;
        try {
            List<Phase4aMediaCompositorHelper.LineupMemberRenderSpec> renderSpecs = new ArrayList<>();
            for (LineupMemberSpec m : normalizedMembers) {
                Path imgPath = mediaHelper.copyManagedMediaToTemp(projectId, m.mediaId(), actor, "afv-p4a-lu-", ".img");
                tempFiles.add(imgPath);
                BufferedImage img = ImageIO.read(imgPath.toFile());
                if (img == null) {
                    throw SupervisionException.invalid("无法解码角色定妆图片: " + m.mediaId());
                }
                renderSpecs.add(new Phase4aMediaCompositorHelper.LineupMemberRenderSpec(
                        m.targetId(), m.label(), m.heightCm(), m.bodyRatioTag(), img));
            }
            Path outPng = Files.createTempFile("afv-p4a-lineup-", ".png");
            tempFiles.add(outPng);
            compositor.renderScaleLineupBoardPng(renderSpecs, title, outPng);
            MediaResource ingested = mediaHelper.ingestGuide(
                    projectId, outPng, "scale-lineup-" + boardCode + ".png", "image/png",
                    "p4a-lineup", actor,
                    ArtifactPurpose.ANIMATIC_GUIDE_FRAME, MediaKind.IMAGE);
            renderedMediaId = ingested.id();
        } catch (IOException ex) {
            throw SupervisionException.invalid("身高比例尺合成板渲染失败: " + ex.getMessage());
        } finally {
            for (Path p : tempFiles) {
                mediaHelper.deleteQuietly(p);
            }
        }

        ensureLineupRowExists(projectId, boardCode, title);
        return inTx(() -> {
            assetGovIds.stream().distinct().sorted(Comparator.comparing(
                    id -> new TargetKey(TargetKinds.ASSET, id), TargetKey.ORDER)).forEach(assetId ->
                    ownership.requireControlledWriteAllowed(
                            projectId, TargetKinds.ASSET, assetId, false, false,
                            req.holderId(), req.overrideToken(), humanAction));
            ScaleLineupBoardEntity locked = lineupMapper.selectForUpdate(projectId, boardCode);
            if (locked == null) {
                throw SupervisionException.notFound("比例板初始化失败");
            }
            if (Integer.valueOf(1).equals(locked.getLocked()) && !humanAction) {
                throw new SupervisionException(409, "LOCKED_OVERWRITE_FORBIDDEN",
                        "该身高比例板已锁定，须由人类导演授权后再重新合成",
                        Map.of("boardCode", boardCode));
            }
            locked.setTitle(title);
            locked.setMemberSpecsJson(json.write(normalizedMembers));
            locked.setRenderedLineupMediaId(renderedMediaId);
            if (Boolean.TRUE.equals(req.lockBoard())) {
                locked.setLocked(1);
            }
            locked.setUpdatedAt(LocalDateTime.now());
            lineupMapper.updateById(locked);
            return toLineupView(locked);
        });
    }

    public ShotReferencePackView compileViewAwareRefPack(Long projectId, RefPackCompileRequest req,
                                                         CanvasActor actor, boolean humanAction) {
        MediaIoBoundary.requireOutsideTransaction();
        ownership.requireProjectId(projectId);
        if (req == null || req.shotId() == null || req.shotId() <= 0) {
            throw SupervisionException.invalid("shotId 必须为正整数");
        }
        StoryboardItem shot = ownership.requireOwnedShot(projectId, req.shotId());
        ownership.verifyControlledWriteAllowedWithoutConsume(
                projectId, TargetKinds.SHOT, req.shotId(), false, false,
                req.holderId(), req.overrideToken(), humanAction);

        StageBlockingPlanEntity blocking = ownership.findStageBlockingReadOnly(projectId, req.shotId());
        BibleSceneRigEntity sceneRig = shot != null && shot.getStoryboardSceneId() != null
                ? ownership.findSceneRigReadOnly(projectId, shot.getStoryboardSceneId())
                : null;
        ShotTierRoutingPlanEntity routing = ownership.findShotRoutingReadOnly(projectId, req.shotId());

        double camAzimuth = req.cameraAzimuthDeg() != null
                ? normalizeAzimuth180(req.cameraAzimuthDeg())
                : deriveCameraAzimuthFromBlocking(blocking);
        String scaleCode = normalizeScaleCode(
                req.shotScaleCode() != null ? req.shotScaleCode() : (shot == null ? null : shot.getShotType()));
        String shotTier = req.shotTier() != null
                ? req.shotTier().trim().toUpperCase(Locale.ROOT)
                : (routing == null ? null : routing.getShotTier());
        int maxBudget = req.maxSlotBudget() == null ? 4 : Math.max(1, Math.min(8, req.maxSlotBudget()));

        String backdropMediaId = req.sceneBackdropMediaId() != null && !req.sceneBackdropMediaId().isBlank()
                ? ownership.verifyRequiredManagedMedia(projectId, req.sceneBackdropMediaId(), "sceneBackdropMediaId")
                : (sceneRig == null ? null : ownership.verifyOptionalManagedMedia(projectId, sceneRig.getEstablishingMasterMediaId()));
        String colorTemp = req.colorTempTag() != null && !req.colorTempTag().isBlank()
                ? req.colorTempTag().trim()
                : (sceneRig == null ? null : sceneRig.getColorTempTag());

        // 闭环 I：只读读取该集 World-State ENTRY（或最新已结算 EXIT）快照，未显式强制覆盖时纳入变体与道具优选
        List<WorldStateSnapshotEntity> worldStates = loadWorldStateForShot(projectId, shot);
        boolean usedWorldStateVariant = false;
        boolean usedWorldStateProps = false;
        List<ActorRefInput> resolvedActors = resolveActorsForRefPack(projectId, req, blocking);
        if ((req.actors() == null || req.actors().isEmpty()) && !worldStates.isEmpty()) {
            List<ActorRefInput> applied = applyWorldStateVariants(projectId, resolvedActors, worldStates);
            if (applied != null) {
                resolvedActors = applied;
                usedWorldStateVariant = true;
            }
        }
        List<Long> propIds = req.propAssetIds() == null ? new ArrayList<>() : new ArrayList<>(req.propAssetIds());
        if (propIds.isEmpty() && !worldStates.isEmpty()) {
            List<Long> derivedProps = derivePropIdsFromWorldState(projectId, worldStates);
            if (!derivedProps.isEmpty()) {
                propIds.addAll(derivedProps);
                usedWorldStateProps = true;
            }
        }
        for (Long propId : propIds) {
            ownership.requireOwnedAsset(projectId, propId, "propAsset");
        }

        List<SlotBinding> candidateBindings = new ArrayList<>();
        List<String> missingNotes = new ArrayList<>();
        boolean isCloseup = CLOSEUP_SCALES.contains(scaleCode);
        List<ActorPlateSource> actorPlateSources = new ArrayList<>();

        for (int i = 0; i < resolvedActors.size(); i++) {
            ActorRefInput a = resolvedActors.get(i);
            BibleCharacterVariantEntity variant = ownership.requireOwnedCharacterVariant(projectId, a.characterVariantId());
            VisualAnchorMatrixEntity matrix = anchorMapper.selectOne(Wrappers.<VisualAnchorMatrixEntity>lambdaQuery()
                    .eq(VisualAnchorMatrixEntity::getProjectId, projectId)
                    .eq(VisualAnchorMatrixEntity::getTargetKind, "CHARACTER_VARIANT")
                    .eq(VisualAnchorMatrixEntity::getTargetId, a.characterVariantId()));
            String label = (a.label() != null && !a.label().isBlank())
                    ? a.label().trim()
                    : (variant != null && variant.getVariantName() != null ? variant.getVariantName() : "Var#" + a.characterVariantId());
            if (matrix == null) {
                missingNotes.add(label + " 缺少定妆矩阵记录");
                continue;
            }
            double relAz = Math.abs(normalizeAzimuth180(camAzimuth - (a.facingDeg() == null ? 0.0 : a.facingDeg())));
            String preferredSlot = selectSlotForAzimuth(relAz, isCloseup);
            String chosenMedia = getSlotMedia(matrix, preferredSlot);
            String actualSlot = preferredSlot;
            if (chosenMedia == null) {
                missingNotes.add(label + " 缺少首选视角槽位 " + preferredSlot + " (相对方位角 " + round1(relAz) + "°)");
                String fallbackSlot = findAvailableCharacterSlot(matrix);
                if (fallbackSlot != null) {
                    actualSlot = fallbackSlot;
                    chosenMedia = getSlotMedia(matrix, fallbackSlot);
                }
            }
            if (chosenMedia != null) {
                double screenX = a.screenXRatio() != null
                        ? boundedDouble(a.screenXRatio(), 0.05, 0.95, "screenXRatio")
                        : (resolvedActors.size() == 1 ? 0.5 : 0.25 + (0.5 * i / Math.max(1, resolvedActors.size() - 1)));
                screenX = clamp(screenX, 0.12, 0.88);
                double depthScale = a.depthScale() != null
                        ? boundedDouble(a.depthScale(), 0.4, 1.5, "depthScale")
                        : 1.0;
                depthScale = clamp(depthScale, 0.55, 1.25);
                double heightCm = matrix.getHeightCm() == null ? 172.0 : matrix.getHeightCm().doubleValue();
                candidateBindings.add(new SlotBinding(
                        "CHARACTER_VARIANT", a.characterVariantId(), label, actualSlot, chosenMedia,
                        round1(relAz), isCloseup && "EXPRESSION_GRID".equals(actualSlot) ? 100 : (90 - i),
                        preferredSlot.equals(actualSlot) ? "MATCHED_AZIMUTH" : "MISSING_" + preferredSlot));
                actorPlateSources.add(new ActorPlateSource(label, actualSlot, chosenMedia, heightCm, screenX, depthScale));
            }
        }

        PropPlateSource propPlateSource = null;
        for (Long propId : propIds) {
            Asset propAsset = ownership.requireOwnedAsset(projectId, propId, "propAsset");
            VisualAnchorMatrixEntity propMatrix = anchorMapper.selectOne(Wrappers.<VisualAnchorMatrixEntity>lambdaQuery()
                    .eq(VisualAnchorMatrixEntity::getProjectId, projectId)
                    .eq(VisualAnchorMatrixEntity::getTargetKind, "PROP")
                    .eq(VisualAnchorMatrixEntity::getTargetId, propId));
            String pLabel = propAsset == null ? "PROP#" + propId : propAsset.getName();
            if (propMatrix == null || propMatrix.getPropDetailMediaId() == null) {
                missingNotes.add("道具 " + pLabel + " 缺少 PROP_DETAIL 锚点图");
                continue;
            }
            candidateBindings.add(new SlotBinding(
                    "PROP", propId, pLabel, "PROP_DETAIL", propMatrix.getPropDetailMediaId(),
                    0.0, 80, "PROP_ANCHOR"));
            if (propPlateSource == null) {
                propPlateSource = new PropPlateSource(pLabel, propMatrix.getPropDetailMediaId());
            }
        }

        // 严格受限于 maxSlotBudget
        candidateBindings.sort(Comparator.comparingInt(SlotBinding::priority).reversed());
        List<SlotBinding> selected = candidateBindings.size() > maxBudget
                ? new ArrayList<>(candidateBindings.subList(0, maxBudget))
                : candidateBindings;

        boolean readiness = !selected.isEmpty() && missingNotes.isEmpty();
        if (selected.isEmpty()) {
            missingNotes.add("未选中任何有效定妆参考槽位");
        }
        String worldStateNote = "";
        if (usedWorldStateVariant || usedWorldStateProps) {
            List<String> parts = new ArrayList<>();
            if (usedWorldStateVariant) {
                parts.add("activeVariantId");
            }
            if (usedWorldStateProps) {
                parts.add("propInventory");
            }
            worldStateNote = "（已自动联动世界状态: " + String.join("+", parts) + "）";
        }
        String diagnosis = missingNotes.isEmpty()
                ? "机位方位角 " + round1(camAzimuth) + "° (" + scaleCode + (shotTier == null ? "" : "/" + shotTier)
                + ") 全部锚点就绪，已锁定 " + selected.size() + "/" + maxBudget + " 槽位" + worldStateNote
                : String.join("；", missingNotes) + worldStateNote;

        // 事务外真实合成首帧与尾帧实拍级锚定板
        List<Path> tempFiles = new ArrayList<>();
        String headPlateId;
        String tailPlateId;
        List<Phase4aMediaCompositorHelper.AntiBleedZone> zones;
        try {
            BufferedImage backdropImg = loadOptionalImage(projectId, backdropMediaId, actor, tempFiles);
            BufferedImage propImg = propPlateSource == null
                    ? null
                    : loadOptionalImage(projectId, propPlateSource.mediaId(), actor, tempFiles);

            List<Phase4aMediaCompositorHelper.PhotobashActorPlacement> headActors = new ArrayList<>();
            List<Phase4aMediaCompositorHelper.PhotobashActorPlacement> tailActors = new ArrayList<>();
            for (int i = 0; i < actorPlateSources.size() && i < maxBudget; i++) {
                ActorPlateSource src = actorPlateSources.get(i);
                BufferedImage img = loadOptionalImage(projectId, src.mediaId(), actor, tempFiles);
                headActors.add(new Phase4aMediaCompositorHelper.PhotobashActorPlacement(
                        src.label(), src.slotKind(), src.heightCm(), src.screenX(), src.depthScale(), img));
                // 尾帧做确定性微位移与景深推进以区分首尾状态
                double tailShift = (i % 2 == 0) ? 0.04 : -0.04;
                double tailScreenX = clamp(src.screenX() + tailShift, 0.14, 0.86);
                double tailDepth = clamp(src.depthScale() * 1.05, 0.55, 1.25);
                tailActors.add(new Phase4aMediaCompositorHelper.PhotobashActorPlacement(
                        src.label(), src.slotKind(), src.heightCm(), tailScreenX, tailDepth, img));
            }

            String shotHeader = "SHOT #" + req.shotId() + " (" + scaleCode + " · AZ " + round1(camAzimuth) + "°)";
            Path headPng = Files.createTempFile("afv-p4a-head-plate-", ".png");
            Path tailPng = Files.createTempFile("afv-p4a-tail-plate-", ".png");
            tempFiles.add(headPng);
            tempFiles.add(tailPng);

            zones = compositor.renderPhotobashedPlatePng(
                    new Phase4aMediaCompositorHelper.PhotobashPlateSpec(
                            "HEAD PLATE", shotHeader, colorTemp, backdropImg, headActors,
                            propImg, propPlateSource == null ? null : propPlateSource.label()),
                    headPng);
            compositor.renderPhotobashedPlatePng(
                    new Phase4aMediaCompositorHelper.PhotobashPlateSpec(
                            "TAIL PLATE", shotHeader, colorTemp, backdropImg, tailActors,
                            propImg, propPlateSource == null ? null : propPlateSource.label()),
                    tailPng);

            headPlateId = mediaHelper.ingestGuide(
                    projectId, headPng, "shot-" + req.shotId() + "-head-plate.png", "image/png",
                    "p4a-head-plate", actor,
                    ArtifactPurpose.ANIMATIC_GUIDE_FRAME, MediaKind.IMAGE).id();
            tailPlateId = mediaHelper.ingestGuide(
                    projectId, tailPng, "shot-" + req.shotId() + "-tail-plate.png", "image/png",
                    "p4a-tail-plate", actor,
                    ArtifactPurpose.ANIMATIC_GUIDE_FRAME, MediaKind.IMAGE).id();
        } catch (IOException ex) {
            throw SupervisionException.invalid("实拍级锚定板渲染失败: " + ex.getMessage());
        } finally {
            for (Path p : tempFiles) {
                mediaHelper.deleteQuietly(p);
            }
        }

        ensureRefPackRowExists(projectId, req.shotId());
        double finalAz = camAzimuth;
        return inTx(() -> {
            ownership.requireControlledWriteAllowed(
                    projectId, TargetKinds.SHOT, req.shotId(), false, false,
                    req.holderId(), req.overrideToken(), humanAction);
            ShotReferencePackEntity locked = refPackMapper.selectForUpdate(projectId, req.shotId());
            if (locked == null) {
                throw SupervisionException.notFound("参考图装配包初始化失败");
            }
            locked.setCameraAzimuthDeg(dec(finalAz, 2));
            locked.setShotScaleCode(scaleCode);
            locked.setMaxSlotBudget(maxBudget);
            locked.setSelectedSlotBindingsJson(json.write(selected));
            locked.setPhotobashedHeadPlateMediaId(headPlateId);
            locked.setPhotobashedTailPlateMediaId(tailPlateId);
            locked.setAntiBleedLayoutJson(json.write(zones));
            locked.setReadinessPassed(readiness ? 1 : 0);
            locked.setDiagnosisText(diagnosis);
            locked.setUpdatedAt(LocalDateTime.now());
            refPackMapper.updateById(locked);
            return toRefPackView(locked);
        });
    }

    public ShotReferencePackView getShotReferencePack(Long projectId, Long shotId) {
        ownership.requireProjectId(projectId);
        ownership.requireOwnedShot(projectId, shotId);
        ShotReferencePackEntity entity = refPackMapper.selectOne(Wrappers.<ShotReferencePackEntity>lambdaQuery()
                .eq(ShotReferencePackEntity::getProjectId, projectId)
                .eq(ShotReferencePackEntity::getShotId, shotId));
        if (entity == null) {
            return null;
        }
        return toRefPackView(entity);
    }

    private CompletenessGateReport computeCompleteness(Long projectId, VisualAnchorMatrixEntity entity,
                                                       double cameraAzimuthDeg, String scaleCode, String shotTier) {
        List<String> present = new ArrayList<>();
        List<String> missingReq = new ArrayList<>();
        List<String> missingRec = new ArrayList<>();
        int score = 0;

        if ("PROP".equals(entity.getTargetKind())) {
            if (hasText(entity.getPropDetailMediaId())) {
                present.add("PROP_DETAIL");
                score += 60;
            } else {
                missingReq.add("PROP_DETAIL");
            }
            if (hasText(entity.getFrontMediaId())) {
                present.add("FRONT");
                score += 40;
            } else {
                missingRec.add("FRONT");
            }
        } else {
            double absAz = Math.abs(normalizeAzimuth180(cameraAzimuthDeg));
            boolean highTier = shotTier != null && HIGH_TIERS.contains(shotTier);
            boolean needSide3q = absAz > 35.0 || highTier;
            boolean needBack = absAz >= 125.0 || highTier;
            boolean needExpr = CLOSEUP_SCALES.contains(scaleCode);

            if (hasText(entity.getFrontMediaId())) {
                present.add("FRONT");
                score += 40;
            } else {
                missingReq.add("FRONT");
            }
            if (hasText(entity.getSide3qMediaId())) {
                present.add("SIDE_3Q");
                score += 25;
            } else if (needSide3q) {
                missingReq.add("SIDE_3Q");
            } else {
                missingRec.add("SIDE_3Q");
            }
            if (hasText(entity.getBackMediaId())) {
                present.add("BACK");
                score += 15;
            } else if (needBack) {
                missingReq.add("BACK");
            } else {
                missingRec.add("BACK");
            }
            if (hasText(entity.getExpressionGridMediaId())) {
                present.add("EXPRESSION_GRID");
                score += 20;
            } else if (needExpr) {
                missingReq.add("EXPRESSION_GRID");
            } else {
                missingRec.add("EXPRESSION_GRID");
            }
        }
        boolean passed = missingReq.isEmpty();
        String diagnosis = passed
                ? "定妆完备度门禁通过（评分 " + score + "/100）"
                : "缺少必填定妆视角槽位: " + String.join(", ", missingReq) + "（当前评分 " + score + "/100）";
        return new CompletenessGateReport(
                projectId, entity.getTargetKind(), entity.getTargetId(),
                Math.min(100, score), passed, present, missingReq, missingRec, diagnosis);
    }

    private List<ActorRefInput> resolveActorsForRefPack(Long projectId, RefPackCompileRequest req,
                                                        StageBlockingPlanEntity blocking) {
        if (req.actors() != null && !req.actors().isEmpty()) {
            return req.actors();
        }
        List<ActorRefInput> derived = new ArrayList<>();
        if (blocking != null && hasText(blocking.getActorsJson())) {
            JsonNode arr = json.read(blocking.getActorsJson(), JsonNode.class);
            if (arr != null && arr.isArray()) {
                for (int i = 0; i < arr.size(); i++) {
                    JsonNode n = arr.get(i);
                    long variantId = n.path("variantId").asLong(0);
                    if (variantId > 0) {
                        derived.add(new ActorRefInput(
                                variantId,
                                n.path("label").asText(null),
                                n.path("facingDeg").asDouble(0.0),
                                null,
                                null));
                    }
                }
            }
        }
        return derived;
    }

    private List<WorldStateSnapshotEntity> loadWorldStateForShot(Long projectId, StoryboardItem shot) {
        if (worldStateMapper == null || shot == null) {
            return List.of();
        }
        Integer episodeNo = null;
        if (storyboardEpisodeMapper != null && shot.getStoryboardEpisodeId() != null) {
            StoryboardEpisode ep = storyboardEpisodeMapper.selectById(shot.getStoryboardEpisodeId());
            if (ep != null) {
                episodeNo = ep.getEpisodeNumber();
            }
        }
        if (episodeNo != null && episodeNo > 0) {
            List<WorldStateSnapshotEntity> entry = worldStateMapper.selectList(
                    Wrappers.<WorldStateSnapshotEntity>lambdaQuery()
                            .eq(WorldStateSnapshotEntity::getProjectId, projectId)
                            .eq(WorldStateSnapshotEntity::getEpisodeNo, episodeNo)
                            .eq(WorldStateSnapshotEntity::getBoundaryType, "ENTRY")
                            .orderByAsc(WorldStateSnapshotEntity::getEntityKey));
            if (entry != null && !entry.isEmpty()) {
                return entry;
            }
            List<WorldStateSnapshotEntity> prevExits = worldStateMapper.selectList(
                    Wrappers.<WorldStateSnapshotEntity>lambdaQuery()
                            .eq(WorldStateSnapshotEntity::getProjectId, projectId)
                            .le(WorldStateSnapshotEntity::getEpisodeNo, episodeNo)
                            .eq(WorldStateSnapshotEntity::getBoundaryType, "EXIT")
                            .orderByDesc(WorldStateSnapshotEntity::getEpisodeNo)
                            .orderByAsc(WorldStateSnapshotEntity::getEntityKey));
            if (prevExits != null && !prevExits.isEmpty()) {
                int latestEp = prevExits.getFirst().getEpisodeNo();
                return prevExits.stream()
                        .filter(s -> Objects.equals(s.getEpisodeNo(), latestEp))
                        .toList();
            }
        }
        // [P3-3] 当前集及更早集数无快照时返回空列表，禁止跨集回退拉取未来集状态
        return List.of();
    }

    private List<ActorRefInput> applyWorldStateVariants(Long projectId,
                                                        List<ActorRefInput> derivedActors,
                                                        List<WorldStateSnapshotEntity> snapshots) {
        Map<Long, Long> variantByAssetId = new LinkedHashMap<>();
        List<Long> fallbackVariants = new ArrayList<>();
        for (WorldStateSnapshotEntity snap : snapshots) {
            Long vid = snap.getActiveVariantId();
            if (vid == null || vid <= 0) {
                continue;
            }
            BibleCharacterVariantEntity variant = ownership.requireOwnedCharacterVariant(projectId, vid);
            if (variant != null && variant.getCharacterAssetId() != null) {
                variantByAssetId.putIfAbsent(variant.getCharacterAssetId(), vid);
            }
            if (!fallbackVariants.contains(vid)) {
                fallbackVariants.add(vid);
            }
        }
        if (fallbackVariants.isEmpty()) {
            return null;
        }
        if (derivedActors.isEmpty()) {
            List<ActorRefInput> fromWorld = new ArrayList<>();
            for (Long vid : fallbackVariants) {
                fromWorld.add(new ActorRefInput(vid, null, 0.0, null, null));
            }
            return fromWorld;
        }
        boolean changed = false;
        List<ActorRefInput> updated = new ArrayList<>(derivedActors.size());
        for (ActorRefInput actorInput : derivedActors) {
            BibleCharacterVariantEntity currentVar =
                    ownership.requireOwnedCharacterVariant(projectId, actorInput.characterVariantId());
            Long charAssetId = currentVar == null ? null : currentVar.getCharacterAssetId();
            Long worldVariantId = charAssetId == null ? null : variantByAssetId.get(charAssetId);
            if (worldVariantId != null && !worldVariantId.equals(actorInput.characterVariantId())) {
                updated.add(new ActorRefInput(
                        worldVariantId, actorInput.label(), actorInput.facingDeg(),
                        actorInput.screenXRatio(), actorInput.depthScale()));
                changed = true;
            } else {
                updated.add(actorInput);
            }
        }
        return changed ? updated : null;
    }

    private List<Long> derivePropIdsFromWorldState(Long projectId, List<WorldStateSnapshotEntity> snapshots) {
        if (assetMapper == null) {
            return List.of();
        }
        List<String> propNames = new ArrayList<>();
        for (WorldStateSnapshotEntity snap : snapshots) {
            if (!hasText(snap.getPropInventoryJson())) {
                continue;
            }
            List<String> parsed = json.read(snap.getPropInventoryJson(), STRING_LIST);
            if (parsed != null) {
                for (String name : parsed) {
                    if (hasText(name) && !propNames.contains(name.trim())) {
                        propNames.add(name.trim());
                    }
                }
            }
        }
        if (propNames.isEmpty()) {
            return List.of();
        }
        List<Asset> props = assetMapper.selectList(Wrappers.<Asset>lambdaQuery()
                .eq(Asset::getProjectId, projectId)
                .eq(Asset::getType, "prop")
                .in(Asset::getName, propNames)
                .orderByAsc(Asset::getId));
        if (props == null || props.isEmpty()) {
            return List.of();
        }
        return props.stream().map(Asset::getId).toList();
    }

    private double deriveCameraAzimuthFromBlocking(StageBlockingPlanEntity blocking) {
        if (blocking == null || !hasText(blocking.getCameraJson())) {
            return 0.0;
        }
        JsonNode cam = json.read(blocking.getCameraJson(), JsonNode.class);
        double dx = cam.path("lookAtX").asDouble(0.0) - cam.path("camX").asDouble(0.0);
        double dz = cam.path("lookAtZ").asDouble(1.0) - cam.path("camZ").asDouble(0.0);
        if (Math.hypot(dx, dz) < 1e-6) {
            return 0.0;
        }
        return normalizeAzimuth180(Math.toDegrees(Math.atan2(dx, dz)));
    }

    private String selectSlotForAzimuth(double absRelativeAzDeg, boolean isCloseup) {
        if (isCloseup) {
            return "EXPRESSION_GRID";
        }
        if (absRelativeAzDeg <= 45.0) {
            return "FRONT";
        }
        if (absRelativeAzDeg <= 135.0) {
            return "SIDE_3Q";
        }
        return "BACK";
    }

    private String getSlotMedia(VisualAnchorMatrixEntity m, String slot) {
        return switch (slot) {
            case "FRONT" -> blankToNull(m.getFrontMediaId());
            case "SIDE_3Q" -> blankToNull(m.getSide3qMediaId());
            case "BACK" -> blankToNull(m.getBackMediaId());
            case "EXPRESSION_GRID" -> blankToNull(m.getExpressionGridMediaId());
            case "PROP_DETAIL" -> blankToNull(m.getPropDetailMediaId());
            default -> null;
        };
    }

    private String findAvailableCharacterSlot(VisualAnchorMatrixEntity m) {
        for (String s : List.of("FRONT", "SIDE_3Q", "BACK", "EXPRESSION_GRID")) {
            if (getSlotMedia(m, s) != null) {
                return s;
            }
        }
        return null;
    }

    private BufferedImage loadOptionalImage(Long projectId, String mediaId, CanvasActor actor, List<Path> tempFiles)
            throws IOException {
        if (mediaId == null || mediaId.isBlank()) {
            return null;
        }
        Path file = mediaHelper.copyManagedMediaToTemp(projectId, mediaId, actor, "afv-p4a-img-", ".img");
        tempFiles.add(file);
        return ImageIO.read(file.toFile());
    }

    private Long resolveGovernanceKeyForTarget(Long projectId, String targetKind, Long targetId) {
        if (targetId == null || targetId <= 0) {
            throw SupervisionException.invalid("targetId 必须为正整数");
        }
        if ("CHARACTER_VARIANT".equals(targetKind)) {
            BibleCharacterVariantEntity variant = ownership.requireOwnedCharacterVariant(projectId, targetId);
            return variant == null ? targetId : variant.getCharacterAssetId();
        }
        Asset asset = ownership.requireOwnedAsset(projectId, targetId, "propAsset");
        return asset == null ? targetId : asset.getId();
    }

    private void ensureAnchorRowExists(Long projectId, String targetKind, Long targetId) {
        TransactionTemplate tt = new TransactionTemplate(transactionManager);
        tt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        tt.executeWithoutResult(status -> anchorMapper.insertIgnoreIfAbsent(projectId, targetKind, targetId));
    }

    private void ensureLineupRowExists(Long projectId, String boardCode, String title) {
        TransactionTemplate tt = new TransactionTemplate(transactionManager);
        tt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        tt.executeWithoutResult(status -> lineupMapper.insertIgnoreIfAbsent(projectId, boardCode, title));
    }

    private void ensureRefPackRowExists(Long projectId, Long shotId) {
        TransactionTemplate tt = new TransactionTemplate(transactionManager);
        tt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        tt.executeWithoutResult(status -> refPackMapper.insertIgnoreIfAbsent(projectId, shotId));
    }

    private <T> T inTx(java.util.function.Supplier<T> supplier) {
        TransactionTemplate tt = new TransactionTemplate(transactionManager);
        tt.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return tt.execute(status -> supplier.get());
    }

    private AnchorMatrixView toAnchorView(VisualAnchorMatrixEntity e) {
        return new AnchorMatrixView(
                e.getId(), e.getProjectId(), e.getTargetKind(), e.getTargetId(),
                e.getFrontMediaId(), e.getSide3qMediaId(), e.getBackMediaId(),
                e.getExpressionGridMediaId(), e.getPropDetailMediaId(),
                e.getHeightCm() == null ? null : e.getHeightCm().doubleValue(),
                e.getBodyRatioTag(),
                e.getCompletenessScore() == null ? 0 : e.getCompletenessScore(),
                Integer.valueOf(1).equals(e.getGatePassed()),
                e.getLockedVersion() == null ? 0 : e.getLockedVersion(),
                e.getUpdatedAt());
    }

    private ScaleLineupBoardView toLineupView(ScaleLineupBoardEntity e) {
        List<LineupMemberSpec> members = hasText(e.getMemberSpecsJson())
                ? json.read(e.getMemberSpecsJson(), LINEUP_MEMBER_LIST)
                : List.of();
        return new ScaleLineupBoardView(
                e.getId(), e.getProjectId(), e.getBoardCode(), e.getTitle(),
                members, e.getRenderedLineupMediaId(), Integer.valueOf(1).equals(e.getLocked()), e.getUpdatedAt());
    }

    private ShotReferencePackView toRefPackView(ShotReferencePackEntity e) {
        List<SlotBinding> bindings = hasText(e.getSelectedSlotBindingsJson())
                ? json.read(e.getSelectedSlotBindingsJson(), SLOT_BINDING_LIST)
                : List.of();
        List<Phase4aMediaCompositorHelper.AntiBleedZone> zones = hasText(e.getAntiBleedLayoutJson())
                ? json.read(e.getAntiBleedLayoutJson(), ZONE_LIST)
                : List.of();
        return new ShotReferencePackView(
                e.getId(), e.getProjectId(), e.getShotId(),
                e.getCameraAzimuthDeg() == null ? 0.0 : e.getCameraAzimuthDeg().doubleValue(),
                e.getShotScaleCode(),
                e.getMaxSlotBudget() == null ? 4 : e.getMaxSlotBudget(),
                bindings,
                e.getPhotobashedHeadPlateMediaId(),
                e.getPhotobashedTailPlateMediaId(),
                zones,
                Integer.valueOf(1).equals(e.getReadinessPassed()),
                e.getDiagnosisText(),
                e.getUpdatedAt());
    }

    private String normalizeTargetKind(String raw) {
        if (raw == null || raw.isBlank()) {
            throw SupervisionException.invalid("targetKind 不能为空");
        }
        String norm = raw.trim().toUpperCase(Locale.ROOT);
        if (!VALID_TARGET_KINDS.contains(norm)) {
            throw SupervisionException.invalid("targetKind 仅支持 CHARACTER_VARIANT 或 PROP: " + raw);
        }
        return norm;
    }

    private String normalizeScaleCode(String raw) {
        if (raw == null || raw.isBlank()) {
            return "MS";
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (upper.contains("大特写") || "ECU".equals(upper) || "EXTREME_CLOSE_UP".equals(upper)) {
            return "ECU";
        }
        if (upper.contains("特写") || "CU".equals(upper) || "CLOSE_UP".equals(upper)) {
            return "CU";
        }
        if (upper.contains("近景") || "MCU".equals(upper)) {
            return "MCU";
        }
        if (upper.contains("全景") || "FS".equals(upper)) {
            return "FS";
        }
        if (upper.contains("远景") || "WS".equals(upper)) {
            return "WS";
        }
        return upper.length() > 24 ? upper.substring(0, 24) : upper;
    }

    private double normalizeAzimuth180(double deg) {
        if (!Double.isFinite(deg)) {
            throw SupervisionException.invalid("方位角必须为有限数值");
        }
        double d = deg % 360.0;
        if (d > 180.0) {
            d -= 360.0;
        }
        if (d < -180.0) {
            d += 360.0;
        }
        return d;
    }

    private double boundedDouble(Double val, double min, double max, String label) {
        if (val == null || !Double.isFinite(val) || val < min || val > max) {
            throw SupervisionException.invalid(label + " 必须在 [" + min + ", " + max + "] 范围内");
        }
        return val;
    }

    private double clamp(double v, double min, double max) {
        if (!Double.isFinite(v)) {
            return min;
        }
        return Math.max(min, Math.min(max, v));
    }

    private BigDecimal dec(double v, int scale) {
        return BigDecimal.valueOf(v).setScale(scale, RoundingMode.HALF_UP);
    }

    private double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    private boolean hasText(String s) {
        return s != null && !s.isBlank();
    }

    private String blankToNull(String s) {
        return hasText(s) ? s.trim() : null;
    }

    private String trimOrNull(String s, int maxLen) {
        if (!hasText(s)) {
            return null;
        }
        String t = s.trim();
        return t.length() > maxLen ? t.substring(0, maxLen) : t;
    }

    private record ActorPlateSource(
            String label,
            String slotKind,
            String mediaId,
            double heightCm,
            double screenX,
            double depthScale) {
    }

    private record PropPlateSource(String label, String mediaId) {
    }
}

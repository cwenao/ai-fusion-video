package com.stonewu.fusion.service.supervision.phase4a;

import com.stonewu.fusion.service.supervision.ArtifactProvenance;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.script.ScriptEpisode;
import com.stonewu.fusion.entity.script.ScriptSceneItem;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.storyboard.StoryboardScene;
import com.stonewu.fusion.entity.supervision.phase2a.BibleCharacterVariantEntity;
import com.stonewu.fusion.entity.supervision.phase2a.BibleSceneRigEntity;
import com.stonewu.fusion.entity.supervision.phase3a.PerformanceDialogueTrackEntity;
import com.stonewu.fusion.entity.supervision.phase3a.StageBlockingPlanEntity;
import com.stonewu.fusion.entity.supervision.phase3b.ShotTierRoutingPlanEntity;
import com.stonewu.fusion.mapper.asset.AssetMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.BibleCharacterVariantMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.BibleSceneRigMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.PerformanceDialogueTrackMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.StageBlockingPlanMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.ShotTierRoutingPlanMapper;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.SupervisionRequestContext;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.TargetLeaseService;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bOwnershipValidator;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Phase 4A 统一跨项目归属隔离、租约/锁稿保护及只读跨阶段上下文读取助手。
 * 委托复用既有 {@link Phase2bOwnershipValidator}、{@link Phase2aManagedMediaHelper}、
 * {@link TargetLeaseService} 和 {@link TargetGovernanceService}，零修改前序阶段业务服务。
 */
@Component
public class Phase4aOwnershipHelper {
    @Autowired
    private ArtifactProvenance provenance;

    private final Phase2bOwnershipValidator ownershipValidator;
    private final Phase2aManagedMediaHelper mediaHelper;
    private final AssetMapper assetMapper;
    private final StoryboardItemMapper storyboardItemMapper;
    private final BibleCharacterVariantMapper variantMapper;
    private final BibleSceneRigMapper sceneRigMapper;
    private final StageBlockingPlanMapper stageBlockingMapper;
    private final PerformanceDialogueTrackMapper performanceDialogueMapper;
    private final ShotTierRoutingPlanMapper routingPlanMapper;
    private final TargetLeaseService leaseService;
    private final TargetGovernanceService governanceService;

    @Autowired
    public Phase4aOwnershipHelper(
            Phase2bOwnershipValidator ownershipValidator,
            Phase2aManagedMediaHelper mediaHelper,
            ObjectProvider<AssetMapper> assetMapperProvider,
            ObjectProvider<StoryboardItemMapper> storyboardItemMapperProvider,
            ObjectProvider<BibleCharacterVariantMapper> variantMapperProvider,
            ObjectProvider<BibleSceneRigMapper> sceneRigMapperProvider,
            ObjectProvider<StageBlockingPlanMapper> stageBlockingMapperProvider,
            ObjectProvider<PerformanceDialogueTrackMapper> performanceDialogueMapperProvider,
            ObjectProvider<ShotTierRoutingPlanMapper> routingPlanMapperProvider,
            ObjectProvider<TargetLeaseService> leaseServiceProvider,
            ObjectProvider<TargetGovernanceService> governanceServiceProvider) {
        this.ownershipValidator = ownershipValidator;
        this.mediaHelper = mediaHelper;
        this.assetMapper = assetMapperProvider == null ? null : assetMapperProvider.getIfAvailable();
        this.storyboardItemMapper = storyboardItemMapperProvider == null ? null : storyboardItemMapperProvider.getIfAvailable();
        this.variantMapper = variantMapperProvider == null ? null : variantMapperProvider.getIfAvailable();
        this.sceneRigMapper = sceneRigMapperProvider == null ? null : sceneRigMapperProvider.getIfAvailable();
        this.stageBlockingMapper = stageBlockingMapperProvider == null ? null : stageBlockingMapperProvider.getIfAvailable();
        this.performanceDialogueMapper = performanceDialogueMapperProvider == null ? null : performanceDialogueMapperProvider.getIfAvailable();
        this.routingPlanMapper = routingPlanMapperProvider == null ? null : routingPlanMapperProvider.getIfAvailable();
        this.leaseService = leaseServiceProvider == null ? null : leaseServiceProvider.getIfAvailable();
        this.governanceService = governanceServiceProvider == null ? null : governanceServiceProvider.getIfAvailable();
    }

    public Phase4aOwnershipHelper(
            Phase2bOwnershipValidator ownershipValidator,
            Phase2aManagedMediaHelper mediaHelper,
            AssetMapper assetMapper,
            StoryboardItemMapper storyboardItemMapper,
            BibleCharacterVariantMapper variantMapper,
            BibleSceneRigMapper sceneRigMapper,
            StageBlockingPlanMapper stageBlockingMapper,
            PerformanceDialogueTrackMapper performanceDialogueMapper,
            ShotTierRoutingPlanMapper routingPlanMapper,
            TargetLeaseService leaseService,
            TargetGovernanceService governanceService) {
        this.ownershipValidator = ownershipValidator;
        this.mediaHelper = mediaHelper;
        this.assetMapper = assetMapper;
        this.storyboardItemMapper = storyboardItemMapper;
        this.variantMapper = variantMapper;
        this.sceneRigMapper = sceneRigMapper;
        this.stageBlockingMapper = stageBlockingMapper;
        this.performanceDialogueMapper = performanceDialogueMapper;
        this.routingPlanMapper = routingPlanMapper;
        this.leaseService = leaseService;
        this.governanceService = governanceService;
    }

    public void requireProjectId(Long projectId) {
        if (projectId == null || projectId <= 0) {
            throw SupervisionException.invalid("projectId 必须为正整数");
        }
    }

    public void requireProjectMatch(Long projectId, Long actualProjectId, String entityName, Object entityId) {
        ownershipValidator.requireProjectMatch(projectId, actualProjectId, entityName, entityId);
    }

    public StoryboardItem requireOwnedShot(Long projectId, Long shotId) {
        requireProjectId(projectId);
        if (shotId == null || shotId <= 0) {
            throw SupervisionException.invalid("shotId 必须为正整数");
        }
        StoryboardItem shot = ownershipValidator.findOwnedShot(projectId, shotId);
        if (shot == null && storyboardItemMapper != null) {
            throw SupervisionException.notFound("镜头不存在: " + shotId);
        }
        return shot;
    }

    public void verifyOptionalShotOwnership(Long projectId, Long shotId) {
        requireProjectId(projectId);
        if (shotId != null) {
            ownershipValidator.verifyOptionalShotOwnership(projectId, shotId);
        }
    }

    public String requireOwnedEpisodeAndResolveTargetKind(Long projectId, Long episodeId) {
        requireProjectId(projectId);
        if (episodeId == null || episodeId <= 0) {
            throw SupervisionException.invalid("episodeId 必须为正整数");
        }
        StoryboardEpisode sbEp = ownershipValidator.findOwnedStoryboardEpisode(projectId, episodeId);
        if (sbEp != null) {
            return TargetKinds.STORYBOARD_EPISODE;
        }
        ScriptEpisode scriptEp = ownershipValidator.findOwnedScriptEpisode(projectId, episodeId);
        if (scriptEp != null) {
            return TargetKinds.SCRIPT_EPISODE;
        }
        throw SupervisionException.notFound("分集不存在: " + episodeId);
    }

    public String resolveEpisodeTargetKind(Long projectId, Long episodeId) {
        requireProjectId(projectId);
        if (episodeId == null) {
            return TargetKinds.STORYBOARD_EPISODE;
        }
        StoryboardEpisode sbEp = ownershipValidator.findOwnedStoryboardEpisode(projectId, episodeId);
        if (sbEp != null) {
            return TargetKinds.STORYBOARD_EPISODE;
        }
        ScriptEpisode scriptEp = ownershipValidator.findOwnedScriptEpisode(projectId, episodeId);
        if (scriptEp != null) {
            return TargetKinds.SCRIPT_EPISODE;
        }
        return TargetKinds.STORYBOARD_EPISODE;
    }

    public String requireOwnedSceneAndResolveTargetKind(Long projectId, Long sceneId) {
        requireProjectId(projectId);
        if (sceneId == null || sceneId <= 0) {
            throw SupervisionException.invalid("sceneId 必须为正整数");
        }
        StoryboardScene sbScene = ownershipValidator.findOwnedStoryboardScene(projectId, sceneId);
        if (sbScene != null) {
            return TargetKinds.STORYBOARD_SCENE;
        }
        ScriptSceneItem scriptScene = ownershipValidator.findOwnedScriptScene(projectId, sceneId);
        if (scriptScene != null) {
            return TargetKinds.SCRIPT_SCENE;
        }
        throw SupervisionException.notFound("场次不存在: " + sceneId);
    }

    public void verifyOptionalSceneOwnership(Long projectId, Long sceneId) {
        requireProjectId(projectId);
        if (sceneId != null) {
            ownershipValidator.verifyOptionalSceneOwnership(projectId, sceneId);
        }
    }

    public BibleCharacterVariantEntity requireOwnedCharacterVariant(Long projectId, Long variantId) {
        requireProjectId(projectId);
        if (variantId == null || variantId <= 0) {
            throw SupervisionException.invalid("characterVariantId 必须为正整数");
        }
        if (variantMapper == null) {
            return null;
        }
        BibleCharacterVariantEntity variant = variantMapper.selectById(variantId);
        if (variant == null) {
            throw SupervisionException.notFound("角色变体不存在: " + variantId);
        }
        ownershipValidator.requireProjectMatch(projectId, variant.getProjectId(), "characterVariant", variantId);
        return variant;
    }

    public Asset requireOwnedAsset(Long projectId, Long assetId, String label) {
        requireProjectId(projectId);
        if (assetId == null || assetId <= 0) {
            throw SupervisionException.invalid(label + " 必须为正整数");
        }
        ownershipValidator.verifyOptionalAssetOwnership(projectId, assetId, label);
        if (assetMapper == null) {
            return null;
        }
        Asset asset = assetMapper.selectById(assetId);
        if (asset == null) {
            throw SupervisionException.notFound(label + " 不存在: " + assetId);
        }
        return asset;
    }

    public void verifyOptionalAssetOwnership(Long projectId, Long assetId, String label) {
        requireProjectId(projectId);
        if (assetId != null) {
            ownershipValidator.verifyOptionalAssetOwnership(projectId, assetId, label);
        }
    }

    public String verifyOptionalManagedMedia(Long projectId, String rawMediaRef) {
        if (rawMediaRef == null || rawMediaRef.isBlank()) {
            return null;
        }
        String trimmed = rawMediaRef.trim();
        ownershipValidator.rejectUnsafeHostPath(trimmed);
        return mediaHelper.normalizeAndVerifyProjectMedia(projectId, trimmed);
    }

    public String requireFinalMedia(Long projectId, String rawMediaRef, String label) {
        String id = verifyRequiredManagedMedia(projectId, rawMediaRef, label);
        provenance.requireFinal(id);
        return id;
    }

    public String verifyRequiredManagedMedia(Long projectId, String rawMediaRef, String label) {
        if (rawMediaRef == null || rawMediaRef.isBlank()) {
            throw SupervisionException.invalid(label + " 不能为空");
        }
        String trimmed = rawMediaRef.trim();
        ownershipValidator.rejectUnsafeHostPath(trimmed);
        return mediaHelper.normalizeAndVerifyProjectMedia(projectId, trimmed);
    }

    public void verifyControlledWriteAllowedWithoutConsume(Long projectId, String targetKind, Long targetId,
                                                           boolean hasFinalizedMedia, boolean regenerateRequested,
                                                           String explicitHolderId, String explicitOverrideToken,
                                                           boolean humanAction) {
        if (targetId == null || targetId <= 0) {
            return;
        }
        SupervisionRequestContext.Scope scope = SupervisionRequestContext.current();
        String holderId = firstNonBlank(explicitHolderId, scope.holderId());
        String overrideToken = firstNonBlank(explicitOverrideToken, scope.overrideToken());
        boolean effectiveHuman = humanAction || scope.humanOverride();
        if (leaseService != null) {
            leaseService.requireWriteAllowed(projectId, targetKind, targetId, holderId);
        }
        if (governanceService != null) {
            governanceService.verifyWritableWithoutConsume(
                    projectId, targetKind, targetId, hasFinalizedMedia, regenerateRequested,
                    overrideToken, effectiveHuman);
        }
    }

    public void requireControlledWriteAllowed(Long projectId, String targetKind, Long targetId,
                                              boolean hasFinalizedMedia, boolean regenerateRequested,
                                              String explicitHolderId, String explicitOverrideToken,
                                              boolean humanAction) {
        if (targetId == null || targetId <= 0) {
            return;
        }
        SupervisionRequestContext.Scope scope = SupervisionRequestContext.current();
        String holderId = firstNonBlank(explicitHolderId, scope.holderId());
        String overrideToken = firstNonBlank(explicitOverrideToken, scope.overrideToken());
        boolean effectiveHuman = humanAction || scope.humanOverride();
        governanceService.requireWritable(
                projectId, targetKind, targetId, hasFinalizedMedia, regenerateRequested,
                overrideToken, effectiveHuman);
        if (leaseService != null) {
            leaseService.requireWriteAllowed(projectId, targetKind, targetId, holderId);
        }
    }

    public TargetGovernanceService.RenderLock verifyRender(Long projectId, StoryboardItem shot, String holder,
                                                            String token, boolean humanAction) {
        var scope = SupervisionRequestContext.current();
        leaseService.requireWriteAllowed(projectId, TargetKinds.SHOT, shot.getId(), firstNonBlank(holder, scope.holderId()));
        return governanceService.verifyRender(projectId, shot, firstNonBlank(token, scope.overrideToken()),
                humanAction || scope.humanOverride());
    }

    public StoryboardItem lockForRender(Long projectId, Long shotId, TargetGovernanceService.RenderLock original,
                                        String holder, String token, boolean humanAction) {
        var scope = SupervisionRequestContext.current();
        StoryboardItem shot = governanceService.lockForRender(projectId, shotId, original,
                firstNonBlank(token, scope.overrideToken()), humanAction || scope.humanOverride());
        leaseService.requireWriteAllowed(projectId, TargetKinds.SHOT, shotId, firstNonBlank(holder, scope.holderId()));
        return shot;
    }

    public StoryboardItem lockOwnedShot(Long projectId, Long shotId) {
        return ownershipValidator.lockOwnedShot(projectId, shotId);
    }

    public StageBlockingPlanEntity findStageBlockingReadOnly(Long projectId, Long shotId) {
        if (stageBlockingMapper == null || shotId == null) {
            return null;
        }
        return stageBlockingMapper.selectOne(Wrappers.<StageBlockingPlanEntity>lambdaQuery()
                .eq(StageBlockingPlanEntity::getProjectId, projectId)
                .eq(StageBlockingPlanEntity::getShotId, shotId)
                .last("LIMIT 1"));
    }

    public BibleSceneRigEntity findSceneRigReadOnly(Long projectId, Long sceneId) {
        if (sceneRigMapper == null || sceneId == null) {
            return null;
        }
        return sceneRigMapper.selectOne(Wrappers.<BibleSceneRigEntity>lambdaQuery()
                .eq(BibleSceneRigEntity::getProjectId, projectId)
                .eq(BibleSceneRigEntity::getSceneId, sceneId)
                .last("LIMIT 1"));
    }

    public ShotTierRoutingPlanEntity findShotRoutingReadOnly(Long projectId, Long shotId) {
        if (routingPlanMapper == null || shotId == null) {
            return null;
        }
        return routingPlanMapper.selectOne(Wrappers.<ShotTierRoutingPlanEntity>lambdaQuery()
                .eq(ShotTierRoutingPlanEntity::getProjectId, projectId)
                .eq(ShotTierRoutingPlanEntity::getShotId, shotId)
                .last("LIMIT 1"));
    }

    public PerformanceDialogueTrackEntity findPerformanceDialogueReadOnly(Long projectId, Long shotId) {
        if (performanceDialogueMapper == null || shotId == null) {
            return null;
        }
        return performanceDialogueMapper.selectOne(Wrappers.<PerformanceDialogueTrackEntity>lambdaQuery()
                .eq(PerformanceDialogueTrackEntity::getProjectId, projectId)
                .eq(PerformanceDialogueTrackEntity::getShotId, shotId)
                .last("LIMIT 1"));
    }

    public List<StoryboardItem> findShotsByEpisode(Long projectId, Long episodeId) {
        if (storyboardItemMapper == null || episodeId == null) {
            return List.of();
        }
        return storyboardItemMapper.episodeShots(episodeId);
    }

    public List<StoryboardItem> findShotsByScene(Long projectId, Long sceneId) {
        if (storyboardItemMapper == null || sceneId == null) {
            return List.of();
        }
        return storyboardItemMapper.selectList(Wrappers.<StoryboardItem>lambdaQuery()
                .eq(StoryboardItem::getStoryboardSceneId, sceneId)
                .orderByAsc(StoryboardItem::getStoryboardEpisodeId)
                .orderByAsc(StoryboardItem::getSortOrder)
                .orderByAsc(StoryboardItem::getId));
    }

    public String findAssetName(Long projectId, Long assetId) {
        if (assetMapper == null || assetId == null) {
            return null;
        }
        Asset asset = assetMapper.selectById(assetId);
        if (asset == null || !Objects.equals(projectId, asset.getProjectId())) {
            return null;
        }
        return asset.getName();
    }

    public Map<String, Object> accessDeniedDetails(String entity, Object id, Long projectId) {
        return Map.of("entity", entity, "entityId", String.valueOf(id), "projectId", String.valueOf(projectId));
    }

    private String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) {
            return a.trim();
        }
        if (b != null && !b.isBlank()) {
            return b.trim();
        }
        return null;
    }
}

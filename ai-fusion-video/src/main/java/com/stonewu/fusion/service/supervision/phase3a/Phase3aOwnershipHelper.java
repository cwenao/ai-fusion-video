package com.stonewu.fusion.service.supervision.phase3a;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.asset.AssetItem;
import com.stonewu.fusion.entity.script.Script;
import com.stonewu.fusion.entity.script.ScriptEpisode;
import com.stonewu.fusion.entity.script.ScriptSceneItem;
import com.stonewu.fusion.entity.storyboard.Storyboard;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.storyboard.StoryboardScene;
import com.stonewu.fusion.entity.supervision.phase2a.BibleCharacterVariantEntity;
import com.stonewu.fusion.entity.supervision.phase2a.TimelineManifestEntity;
import com.stonewu.fusion.entity.supervision.phase3a.NarrativeBeatNodeEntity;
import com.stonewu.fusion.entity.supervision.phase3a.SoundscapeCueAssetEntity;
import com.stonewu.fusion.entity.supervision.phase3a.SoundscapeEpisodeMixPlanEntity;
import com.stonewu.fusion.entity.supervision.phase3a.StageBlockingPlanEntity;
import com.stonewu.fusion.mapper.asset.AssetItemMapper;
import com.stonewu.fusion.mapper.asset.AssetMapper;
import com.stonewu.fusion.mapper.script.ScriptEpisodeMapper;
import com.stonewu.fusion.mapper.script.ScriptMapper;
import com.stonewu.fusion.mapper.script.ScriptSceneItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardEpisodeMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardSceneMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.BibleCharacterVariantMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.TimelineManifestMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.NarrativeBeatNodeMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.SoundscapeCueAssetMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.SoundscapeEpisodeMixPlanMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.StageBlockingPlanMapper;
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
 * Phase 3A 统一跨项目归属隔离与租约/锁稿校验助手。
 * 委托复用 {@link Phase2bOwnershipValidator}，不修改既有类，避免与 Phase 3B 冲突。
 * 所有剧本/分镜查询均显式锁定当前 projectId 所属主档 ID，严禁全库无过滤查询。
 */
@Component
public class Phase3aOwnershipHelper {
    private final Phase2bOwnershipValidator ownershipValidator;
    private final Phase2aManagedMediaHelper mediaHelper;
    private final ScriptMapper scriptMapper;
    private final ScriptEpisodeMapper scriptEpisodeMapper;
    private final ScriptSceneItemMapper scriptSceneMapper;
    private final StoryboardMapper storyboardMapper;
    private final StoryboardEpisodeMapper storyboardEpisodeMapper;
    private final StoryboardSceneMapper storyboardSceneMapper;
    private final StoryboardItemMapper storyboardItemMapper;
    private final AssetMapper assetMapper;
    private final AssetItemMapper assetItemMapper;
    private final BibleCharacterVariantMapper variantMapper;
    private final TimelineManifestMapper timelineManifestMapper;
    private final NarrativeBeatNodeMapper beatNodeMapper;
    private final StageBlockingPlanMapper blockingPlanMapper;
    private final SoundscapeCueAssetMapper cueAssetMapper;
    private final SoundscapeEpisodeMixPlanMapper mixPlanMapper;
    private final TargetLeaseService leaseService;
    private final TargetGovernanceService governanceService;

    @Autowired
    public Phase3aOwnershipHelper(
            Phase2bOwnershipValidator ownershipValidator,
            Phase2aManagedMediaHelper mediaHelper,
            ObjectProvider<ScriptMapper> scriptMapperProvider,
            ObjectProvider<ScriptEpisodeMapper> scriptEpisodeMapperProvider,
            ObjectProvider<ScriptSceneItemMapper> scriptSceneMapperProvider,
            ObjectProvider<StoryboardMapper> storyboardMapperProvider,
            ObjectProvider<StoryboardEpisodeMapper> storyboardEpisodeMapperProvider,
            ObjectProvider<StoryboardSceneMapper> storyboardSceneMapperProvider,
            ObjectProvider<StoryboardItemMapper> storyboardItemMapperProvider,
            ObjectProvider<AssetMapper> assetMapperProvider,
            ObjectProvider<AssetItemMapper> assetItemMapperProvider,
            ObjectProvider<BibleCharacterVariantMapper> variantMapperProvider,
            ObjectProvider<TimelineManifestMapper> timelineManifestMapperProvider,
            NarrativeBeatNodeMapper beatNodeMapper,
            StageBlockingPlanMapper blockingPlanMapper,
            SoundscapeCueAssetMapper cueAssetMapper,
            SoundscapeEpisodeMixPlanMapper mixPlanMapper,
            ObjectProvider<TargetLeaseService> leaseServiceProvider,
            ObjectProvider<TargetGovernanceService> governanceServiceProvider) {
        this.ownershipValidator = ownershipValidator;
        this.mediaHelper = mediaHelper;
        this.scriptMapper = scriptMapperProvider == null ? null : scriptMapperProvider.getIfAvailable();
        this.scriptEpisodeMapper = scriptEpisodeMapperProvider == null ? null : scriptEpisodeMapperProvider.getIfAvailable();
        this.scriptSceneMapper = scriptSceneMapperProvider == null ? null : scriptSceneMapperProvider.getIfAvailable();
        this.storyboardMapper = storyboardMapperProvider == null ? null : storyboardMapperProvider.getIfAvailable();
        this.storyboardEpisodeMapper = storyboardEpisodeMapperProvider == null ? null : storyboardEpisodeMapperProvider.getIfAvailable();
        this.storyboardSceneMapper = storyboardSceneMapperProvider == null ? null : storyboardSceneMapperProvider.getIfAvailable();
        this.storyboardItemMapper = storyboardItemMapperProvider == null ? null : storyboardItemMapperProvider.getIfAvailable();
        this.assetMapper = assetMapperProvider == null ? null : assetMapperProvider.getIfAvailable();
        this.assetItemMapper = assetItemMapperProvider == null ? null : assetItemMapperProvider.getIfAvailable();
        this.variantMapper = variantMapperProvider == null ? null : variantMapperProvider.getIfAvailable();
        this.timelineManifestMapper = timelineManifestMapperProvider == null ? null : timelineManifestMapperProvider.getIfAvailable();
        this.beatNodeMapper = beatNodeMapper;
        this.blockingPlanMapper = blockingPlanMapper;
        this.cueAssetMapper = cueAssetMapper;
        this.mixPlanMapper = mixPlanMapper;
        this.leaseService = leaseServiceProvider == null ? null : leaseServiceProvider.getIfAvailable();
        this.governanceService = governanceServiceProvider == null ? null : governanceServiceProvider.getIfAvailable();
    }

    public Phase3aOwnershipHelper(
            Phase2bOwnershipValidator ownershipValidator,
            Phase2aManagedMediaHelper mediaHelper,
            ScriptMapper scriptMapper,
            ScriptEpisodeMapper scriptEpisodeMapper,
            ScriptSceneItemMapper scriptSceneMapper,
            StoryboardMapper storyboardMapper,
            StoryboardEpisodeMapper storyboardEpisodeMapper,
            StoryboardSceneMapper storyboardSceneMapper,
            StoryboardItemMapper storyboardItemMapper,
            AssetMapper assetMapper,
            AssetItemMapper assetItemMapper,
            BibleCharacterVariantMapper variantMapper,
            TimelineManifestMapper timelineManifestMapper,
            NarrativeBeatNodeMapper beatNodeMapper,
            StageBlockingPlanMapper blockingPlanMapper,
            SoundscapeCueAssetMapper cueAssetMapper,
            SoundscapeEpisodeMixPlanMapper mixPlanMapper,
            TargetLeaseService leaseService,
            TargetGovernanceService governanceService) {
        this.ownershipValidator = ownershipValidator;
        this.mediaHelper = mediaHelper;
        this.scriptMapper = scriptMapper;
        this.scriptEpisodeMapper = scriptEpisodeMapper;
        this.scriptSceneMapper = scriptSceneMapper;
        this.storyboardMapper = storyboardMapper;
        this.storyboardEpisodeMapper = storyboardEpisodeMapper;
        this.storyboardSceneMapper = storyboardSceneMapper;
        this.storyboardItemMapper = storyboardItemMapper;
        this.assetMapper = assetMapper;
        this.assetItemMapper = assetItemMapper;
        this.variantMapper = variantMapper;
        this.timelineManifestMapper = timelineManifestMapper;
        this.beatNodeMapper = beatNodeMapper;
        this.blockingPlanMapper = blockingPlanMapper;
        this.cueAssetMapper = cueAssetMapper;
        this.mixPlanMapper = mixPlanMapper;
        this.leaseService = leaseService;
        this.governanceService = governanceService;
    }

    public void requireProjectId(Long projectId) {
        if (projectId == null || projectId <= 0) {
            throw SupervisionException.invalid("projectId 必须为正整数");
        }
    }

    public List<Long> findProjectScriptIds(Long projectId) {
        requireProjectId(projectId);
        if (scriptMapper == null) {
            return List.of();
        }
        return scriptMapper.selectList(Wrappers.<Script>lambdaQuery()
                        .eq(Script::getProjectId, projectId))
                .stream()
                .map(Script::getId)
                .filter(Objects::nonNull)
                .toList();
    }

    public List<Long> findProjectStoryboardIds(Long projectId) {
        requireProjectId(projectId);
        if (storyboardMapper == null) {
            return List.of();
        }
        return storyboardMapper.selectList(Wrappers.<Storyboard>lambdaQuery()
                        .eq(Storyboard::getProjectId, projectId))
                .stream()
                .map(Storyboard::getId)
                .filter(Objects::nonNull)
                .toList();
    }

    public List<ScriptEpisode> findProjectScriptEpisodes(Long projectId, Integer episodeNumber) {
        List<Long> scriptIds = findProjectScriptIds(projectId);
        if (scriptIds.isEmpty() || scriptEpisodeMapper == null) {
            return List.of();
        }
        var query = Wrappers.<ScriptEpisode>lambdaQuery()
                .in(ScriptEpisode::getScriptId, scriptIds);
        if (episodeNumber != null) {
            query.eq(ScriptEpisode::getEpisodeNumber, episodeNumber);
        }
        query.orderByAsc(ScriptEpisode::getEpisodeNumber).orderByAsc(ScriptEpisode::getId);
        return scriptEpisodeMapper.selectList(query);
    }

    public List<ScriptSceneItem> findProjectScriptScenes(Long projectId, List<Long> episodeIds) {
        List<Long> scriptIds = findProjectScriptIds(projectId);
        if (scriptIds.isEmpty() || scriptSceneMapper == null) {
            return List.of();
        }
        var query = Wrappers.<ScriptSceneItem>lambdaQuery()
                .in(ScriptSceneItem::getScriptId, scriptIds);
        if (episodeIds != null && !episodeIds.isEmpty()) {
            query.in(ScriptSceneItem::getEpisodeId, episodeIds);
        }
        query.orderByAsc(ScriptSceneItem::getSortOrder).orderByAsc(ScriptSceneItem::getId);
        return scriptSceneMapper.selectList(query);
    }

    public List<StoryboardEpisode> findProjectStoryboardEpisodes(Long projectId, Integer episodeNumber) {
        List<Long> boardIds = findProjectStoryboardIds(projectId);
        if (boardIds.isEmpty() || storyboardEpisodeMapper == null) {
            return List.of();
        }
        var query = Wrappers.<StoryboardEpisode>lambdaQuery()
                .in(StoryboardEpisode::getStoryboardId, boardIds);
        if (episodeNumber != null) {
            query.eq(StoryboardEpisode::getEpisodeNumber, episodeNumber);
        }
        query.orderByAsc(StoryboardEpisode::getEpisodeNumber).orderByAsc(StoryboardEpisode::getId);
        return storyboardEpisodeMapper.selectList(query);
    }

    public List<StoryboardItem> findProjectShotsByEpisode(Long projectId, Long episodeId) {
        List<Long> boardIds = findProjectStoryboardIds(projectId);
        if (boardIds.isEmpty() || storyboardItemMapper == null) {
            return List.of();
        }
        var query = Wrappers.<StoryboardItem>lambdaQuery()
                .in(StoryboardItem::getStoryboardId, boardIds);
        if (episodeId != null) {
            query.eq(StoryboardItem::getStoryboardEpisodeId, episodeId);
        }
        query.orderByAsc(StoryboardItem::getStoryboardSceneId)
                .orderByAsc(StoryboardItem::getSortOrder)
                .orderByAsc(StoryboardItem::getId);
        return storyboardItemMapper.selectList(query);
    }

    public List<StoryboardItem> findProjectShotsByScene(Long projectId, Long sceneId) {
        List<Long> boardIds = findProjectStoryboardIds(projectId);
        if (boardIds.isEmpty() || storyboardItemMapper == null) {
            return List.of();
        }
        return storyboardItemMapper.selectList(Wrappers.<StoryboardItem>lambdaQuery()
                .in(StoryboardItem::getStoryboardId, boardIds)
                .eq(StoryboardItem::getStoryboardSceneId, sceneId)
                .orderByAsc(StoryboardItem::getSortOrder)
                .orderByAsc(StoryboardItem::getId));
    }

    public List<Asset> findProjectAssets(Long projectId, String type) {
        requireProjectId(projectId);
        if (assetMapper == null) {
            return List.of();
        }
        var query = Wrappers.<Asset>lambdaQuery().eq(Asset::getProjectId, projectId);
        if (type != null && !type.isBlank()) {
            query.eq(Asset::getType, type);
        }
        return assetMapper.selectList(query);
    }

    public Long resolveAssetIdFromAssetItem(Long projectId, Long assetItemId) {
        if (assetItemMapper == null || assetItemId == null) {
            return null;
        }
        AssetItem item = assetItemMapper.selectById(assetItemId);
        if (item == null) {
            return null;
        }
        if (assetMapper != null && item.getAssetId() != null) {
            Asset parent = assetMapper.selectById(item.getAssetId());
            if (parent != null && !Objects.equals(projectId, parent.getProjectId())) {
                throw denied("assetItem", assetItemId, projectId);
            }
        }
        return item.getAssetId();
    }

    public void verifyOptionalEpisodeOwnership(Long projectId, Long episodeId) {
        requireProjectId(projectId);
        if (episodeId == null) {
            return;
        }
        ownershipValidator.verifyOptionalEpisodeOwnership(projectId, episodeId);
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

    public void verifyOptionalSceneOwnership(Long projectId, Long sceneId) {
        requireProjectId(projectId);
        if (sceneId == null) {
            return;
        }
        ownershipValidator.verifyOptionalSceneOwnership(projectId, sceneId);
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

    public StoryboardItem requireOwnedShotIfPresent(Long projectId, Long shotId) {
        requireProjectId(projectId);
        if (shotId == null) {
            return null;
        }
        return ownershipValidator.findOwnedShot(projectId, shotId);
    }

    public void verifyOptionalAssetOwnership(Long projectId, Long assetId, String label) {
        requireProjectId(projectId);
        if (assetId != null) {
            ownershipValidator.verifyOptionalAssetOwnership(projectId, assetId, label);
        }
    }

    public void verifyRequiredAssetOwnership(Long projectId, Long assetId, String label) {
        requireProjectId(projectId);
        if (assetId == null || assetId <= 0) {
            throw SupervisionException.invalid(label + " 必须为正整数");
        }
        ownershipValidator.verifyOptionalAssetOwnership(projectId, assetId, label);
        if (assetMapper != null) {
            Asset asset = assetMapper.selectById(assetId);
            if (asset == null) {
                throw SupervisionException.notFound(label + " 不存在: " + assetId);
            }
        }
    }

    public void verifyOptionalVariantOwnership(Long projectId, Long variantId) {
        requireProjectId(projectId);
        if (variantId == null || variantMapper == null) {
            return;
        }
        BibleCharacterVariantEntity variant = variantMapper.selectById(variantId);
        if (variant == null) {
            throw SupervisionException.notFound("角色变体不存在: " + variantId);
        }
        ownershipValidator.requireProjectMatch(projectId, variant.getProjectId(), "characterVariant", variantId);
    }

    public TimelineManifestEntity verifyOptionalTimelineManifestOwnership(Long projectId, Long manifestId) {
        requireProjectId(projectId);
        if (manifestId == null || timelineManifestMapper == null) {
            return null;
        }
        TimelineManifestEntity manifest = timelineManifestMapper.selectById(manifestId);
        if (manifest == null) {
            throw SupervisionException.notFound("时间线清单不存在: " + manifestId);
        }
        ownershipValidator.requireProjectMatch(projectId, manifest.getProjectId(), "timelineManifest", manifestId);
        return manifest;
    }

    public NarrativeBeatNodeEntity verifyOptionalBeatOwnership(Long projectId, Long beatId) {
        requireProjectId(projectId);
        if (beatId == null || beatNodeMapper == null) {
            return null;
        }
        NarrativeBeatNodeEntity beat = beatNodeMapper.selectById(beatId);
        if (beat == null) {
            throw SupervisionException.notFound("叙事节拍不存在: " + beatId);
        }
        ownershipValidator.requireProjectMatch(projectId, beat.getProjectId(), "narrativeBeat", beatId);
        return beat;
    }

    public StageBlockingPlanEntity requireOwnedBlockingPlan(Long projectId, Long blockingPlanId) {
        requireProjectId(projectId);
        if (blockingPlanId == null || blockingPlanId <= 0) {
            throw SupervisionException.invalid("blockingPlanId 必须为正整数");
        }
        StageBlockingPlanEntity plan = blockingPlanMapper.selectById(blockingPlanId);
        if (plan == null) {
            throw SupervisionException.notFound("舞台走位方案不存在: " + blockingPlanId);
        }
        ownershipValidator.requireProjectMatch(projectId, plan.getProjectId(), "stageBlockingPlan", blockingPlanId);
        return plan;
    }

    public SoundscapeCueAssetEntity requireOwnedCue(Long projectId, Long cueId) {
        requireProjectId(projectId);
        if (cueId == null || cueId <= 0) {
            throw SupervisionException.invalid("cueId 必须为正整数");
        }
        SoundscapeCueAssetEntity cue = cueAssetMapper.selectById(cueId);
        if (cue == null) {
            throw SupervisionException.notFound("声景素材不存在: " + cueId);
        }
        ownershipValidator.requireProjectMatch(projectId, cue.getProjectId(), "soundscapeCue", cueId);
        return cue;
    }

    public SoundscapeEpisodeMixPlanEntity requireOwnedMixPlan(Long projectId, Long mixPlanId) {
        requireProjectId(projectId);
        if (mixPlanId == null || mixPlanId <= 0) {
            throw SupervisionException.invalid("mixPlanId 必须为正整数");
        }
        SoundscapeEpisodeMixPlanEntity plan = mixPlanMapper.selectById(mixPlanId);
        if (plan == null) {
            throw SupervisionException.notFound("声景混音编排不存在: " + mixPlanId);
        }
        ownershipValidator.requireProjectMatch(projectId, plan.getProjectId(), "soundscapeMixPlan", mixPlanId);
        return plan;
    }

    public String verifyOptionalManagedMedia(Long projectId, String rawMediaRef) {
        if (rawMediaRef == null || rawMediaRef.isBlank()) {
            return null;
        }
        ownershipValidator.rejectUnsafeHostPath(rawMediaRef.trim());
        return mediaHelper.normalizeAndVerifyProjectMedia(projectId, rawMediaRef.trim());
    }

    public String verifyRequiredManagedMedia(Long projectId, String rawMediaRef, String label) {
        if (rawMediaRef == null || rawMediaRef.isBlank()) {
            throw SupervisionException.invalid(label + " 不能为空");
        }
        ownershipValidator.rejectUnsafeHostPath(rawMediaRef.trim());
        return mediaHelper.normalizeAndVerifyProjectMedia(projectId, rawMediaRef.trim());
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
        if (leaseService != null) {
            leaseService.requireWriteAllowed(projectId, targetKind, targetId, holderId);
        }
        if (governanceService != null) {
            governanceService.requireWritable(
                    projectId, targetKind, targetId, hasFinalizedMedia, regenerateRequested,
                    overrideToken, effectiveHuman);
        }
    }

    private SupervisionException denied(String entity, Object entityId, Long projectId) {
        return new SupervisionException(403, "ACCESS_DENIED",
                entity + " 不属于当前项目，禁止跨项目访问",
                Map.of("entity", entity, "entityId", String.valueOf(entityId),
                        "projectId", String.valueOf(projectId)));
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

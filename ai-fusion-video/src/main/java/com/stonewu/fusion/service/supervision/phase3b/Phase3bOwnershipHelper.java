package com.stonewu.fusion.service.supervision.phase3b;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.storyboard.Storyboard;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.phase2b.ProductionRunEntity;
import com.stonewu.fusion.entity.supervision.phase3b.AutonomyGovernancePolicyEntity;
import com.stonewu.fusion.entity.supervision.phase3b.CrossEpisodeCircuitEventEntity;
import com.stonewu.fusion.entity.supervision.phase3b.ModelCapabilityProfileEntity;
import com.stonewu.fusion.entity.supervision.phase3b.ScreeningRoomNoteEntity;
import com.stonewu.fusion.entity.supervision.phase3b.SeasonBatchRunEntity;
import com.stonewu.fusion.entity.supervision.phase3b.SeasonEpisodeDagNodeEntity;
import com.stonewu.fusion.entity.supervision.phase3b.ShotTierRoutingPlanEntity;
import com.stonewu.fusion.entity.supervision.phase3b.TasteCalibrationAnchorEntity;
import com.stonewu.fusion.mapper.asset.AssetMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardEpisodeMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.ProductionRunMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.CrossEpisodeCircuitEventMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.ModelCapabilityProfileMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.ScreeningRoomNoteMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.SeasonBatchRunMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.SeasonEpisodeDagNodeMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.ShotTierRoutingPlanMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.TasteCalibrationAnchorMapper;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bOwnershipValidator;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Phase 3B 独立所有权与跨项目 IDOR 拦截助手：
 * 复用注入 Phase2bOwnershipValidator（零修改 Phase2bOwnershipValidator.java），
 * 并补齐 Phase 3B 新增实体及 Storyboard 作用域查询的 projectId 强校验。
 */
@Service
public class Phase3bOwnershipHelper {
    private final Phase2bOwnershipValidator baseValidator;
    private final StoryboardMapper storyboardMapper;
    private final StoryboardEpisodeMapper storyboardEpisodeMapper;
    private final StoryboardItemMapper storyboardItemMapper;
    private final AssetMapper assetMapper;
    private final ModelCapabilityProfileMapper modelProfileMapper;
    private final ShotTierRoutingPlanMapper routingPlanMapper;
    private final TasteCalibrationAnchorMapper tasteAnchorMapper;
    private final ScreeningRoomNoteMapper screeningNoteMapper;
    private final SeasonBatchRunMapper batchRunMapper;
    private final SeasonEpisodeDagNodeMapper dagNodeMapper;
    private final CrossEpisodeCircuitEventMapper circuitEventMapper;
    private final ProductionRunMapper productionRunMapper;

    @Autowired
    public Phase3bOwnershipHelper(
            Phase2bOwnershipValidator baseValidator,
            ObjectProvider<StoryboardMapper> storyboardMapperProvider,
            ObjectProvider<StoryboardEpisodeMapper> storyboardEpisodeMapperProvider,
            ObjectProvider<StoryboardItemMapper> storyboardItemMapperProvider,
            ObjectProvider<AssetMapper> assetMapperProvider,
            ObjectProvider<ModelCapabilityProfileMapper> modelProfileMapperProvider,
            ObjectProvider<ShotTierRoutingPlanMapper> routingPlanMapperProvider,
            ObjectProvider<TasteCalibrationAnchorMapper> tasteAnchorMapperProvider,
            ObjectProvider<ScreeningRoomNoteMapper> screeningNoteMapperProvider,
            ObjectProvider<SeasonBatchRunMapper> batchRunMapperProvider,
            ObjectProvider<SeasonEpisodeDagNodeMapper> dagNodeMapperProvider,
            ObjectProvider<CrossEpisodeCircuitEventMapper> circuitEventMapperProvider,
            ObjectProvider<ProductionRunMapper> productionRunMapperProvider) {
        this.baseValidator = baseValidator;
        this.storyboardMapper = storyboardMapperProvider == null ? null : storyboardMapperProvider.getIfAvailable();
        this.storyboardEpisodeMapper = storyboardEpisodeMapperProvider == null
                ? null : storyboardEpisodeMapperProvider.getIfAvailable();
        this.storyboardItemMapper = storyboardItemMapperProvider == null
                ? null : storyboardItemMapperProvider.getIfAvailable();
        this.assetMapper = assetMapperProvider == null ? null : assetMapperProvider.getIfAvailable();
        this.modelProfileMapper = modelProfileMapperProvider == null ? null : modelProfileMapperProvider.getIfAvailable();
        this.routingPlanMapper = routingPlanMapperProvider == null ? null : routingPlanMapperProvider.getIfAvailable();
        this.tasteAnchorMapper = tasteAnchorMapperProvider == null ? null : tasteAnchorMapperProvider.getIfAvailable();
        this.screeningNoteMapper = screeningNoteMapperProvider == null ? null : screeningNoteMapperProvider.getIfAvailable();
        this.batchRunMapper = batchRunMapperProvider == null ? null : batchRunMapperProvider.getIfAvailable();
        this.dagNodeMapper = dagNodeMapperProvider == null ? null : dagNodeMapperProvider.getIfAvailable();
        this.circuitEventMapper = circuitEventMapperProvider == null ? null : circuitEventMapperProvider.getIfAvailable();
        this.productionRunMapper = productionRunMapperProvider == null
                ? null : productionRunMapperProvider.getIfAvailable();
    }

    public Phase3bOwnershipHelper(
            Phase2bOwnershipValidator baseValidator,
            StoryboardMapper storyboardMapper,
            StoryboardEpisodeMapper storyboardEpisodeMapper,
            StoryboardItemMapper storyboardItemMapper,
            AssetMapper assetMapper) {
        this.baseValidator = baseValidator;
        this.storyboardMapper = storyboardMapper;
        this.storyboardEpisodeMapper = storyboardEpisodeMapper;
        this.storyboardItemMapper = storyboardItemMapper;
        this.assetMapper = assetMapper;
        this.modelProfileMapper = null;
        this.routingPlanMapper = null;
        this.tasteAnchorMapper = null;
        this.screeningNoteMapper = null;
        this.batchRunMapper = null;
        this.dagNodeMapper = null;
        this.circuitEventMapper = null;
        this.productionRunMapper = null;
    }

    public void requireProjectMatch(Long expectedProjectId, Long actualProjectId, String entityName, Object entityId) {
        baseValidator.requireProjectMatch(expectedProjectId, actualProjectId, entityName, entityId);
    }

    public String validateTargetOwnership(Long projectId, String targetKind, Long targetId) {
        return baseValidator.validateTargetOwnership(projectId, targetKind, targetId);
    }

    public String validateOptionalMediaReference(Long projectId, String mediaResourceId, String mediaUrl) {
        return baseValidator.validateOptionalMediaReference(projectId, mediaResourceId, mediaUrl);
    }

    public void validateMediaList(Long projectId, List<String> mediaIds) {
        baseValidator.validateMediaList(projectId, mediaIds);
    }

    public void rejectUnsafeHostPath(String url) {
        baseValidator.rejectUnsafeHostPath(url);
    }

    public StoryboardItem findOwnedShot(Long projectId, Long shotId) {
        return baseValidator.findOwnedShot(projectId, shotId);
    }

    public StoryboardEpisode findOwnedStoryboardEpisode(Long projectId, Long episodeId) {
        return baseValidator.findOwnedStoryboardEpisode(projectId, episodeId);
    }

    public void verifyOptionalShotOwnership(Long projectId, Long shotId) {
        baseValidator.verifyOptionalShotOwnership(projectId, shotId);
    }

    public void verifyOptionalEpisodeOwnership(Long projectId, Long episodeId) {
        baseValidator.verifyOptionalEpisodeOwnership(projectId, episodeId);
    }

    public void verifyOptionalSceneOwnership(Long projectId, Long sceneId) {
        baseValidator.verifyOptionalSceneOwnership(projectId, sceneId);
    }

    public void verifyOptionalAssetOwnership(Long projectId, Long assetId, String label) {
        if (assetId == null) {
            return;
        }
        if (assetMapper != null) {
            Asset asset = assetMapper.selectById(assetId);
            if (asset != null && !Objects.equals(projectId, asset.getProjectId())) {
                throw new SupervisionException(403, "ACCESS_DENIED",
                        label + " 不属于当前项目，禁止跨项目引用",
                        Map.of("targetKind", TargetKinds.ASSET, "targetId", String.valueOf(assetId),
                                "projectId", String.valueOf(projectId)));
            }
            return;
        }
        baseValidator.verifyOptionalAssetOwnership(projectId, assetId, label);
    }

    public void verifyAssetListOwnership(Long projectId, List<Long> assetIds, String label) {
        if (assetIds == null || assetIds.isEmpty()) {
            return;
        }
        for (Long assetId : assetIds) {
            if (assetId == null || assetId <= 0) {
                throw SupervisionException.invalid(label + " 包含无效资产 ID");
            }
            verifyOptionalAssetOwnership(projectId, assetId, label);
        }
    }

    public ModelCapabilityProfileEntity requireOwnedModelProfile(Long projectId, Long profileId) {
        if (modelProfileMapper == null) {
            throw SupervisionException.notFound("模型画像 #" + profileId + " 不存在");
        }
        ModelCapabilityProfileEntity entity = modelProfileMapper.selectById(profileId);
        if (entity == null) {
            throw SupervisionException.notFound("模型画像 #" + profileId + " 不存在");
        }
        if (!Objects.equals(0L, entity.getProjectId())) {
            requireProjectMatch(projectId, entity.getProjectId(), "模型能力画像", profileId);
        }
        return entity;
    }

    public ShotTierRoutingPlanEntity requireOwnedRoutingPlan(Long projectId, Long planId) {
        if (routingPlanMapper == null) {
            throw SupervisionException.notFound("镜头路由计划 #" + planId + " 不存在");
        }
        ShotTierRoutingPlanEntity entity = routingPlanMapper.selectById(planId);
        if (entity == null) {
            throw SupervisionException.notFound("镜头路由计划 #" + planId + " 不存在");
        }
        requireProjectMatch(projectId, entity.getProjectId(), "镜头路由计划", planId);
        return entity;
    }

    public TasteCalibrationAnchorEntity requireOwnedTasteAnchor(Long projectId, Long anchorId) {
        if (tasteAnchorMapper == null) {
            throw SupervisionException.notFound("审美校准锚点 #" + anchorId + " 不存在");
        }
        TasteCalibrationAnchorEntity entity = tasteAnchorMapper.selectById(anchorId);
        if (entity == null) {
            throw SupervisionException.notFound("审美校准锚点 #" + anchorId + " 不存在");
        }
        requireProjectMatch(projectId, entity.getProjectId(), "审美校准锚点", anchorId);
        return entity;
    }

    public ScreeningRoomNoteEntity requireOwnedScreeningNote(Long projectId, Long noteId) {
        if (screeningNoteMapper == null) {
            throw SupervisionException.notFound("看片室批注 #" + noteId + " 不存在");
        }
        ScreeningRoomNoteEntity entity = screeningNoteMapper.selectById(noteId);
        if (entity == null) {
            throw SupervisionException.notFound("看片室批注 #" + noteId + " 不存在");
        }
        requireProjectMatch(projectId, entity.getProjectId(), "看片室批注", noteId);
        return entity;
    }

    public SeasonBatchRunEntity requireOwnedBatch(Long projectId, Long batchId) {
        if (batchRunMapper == null) {
            throw SupervisionException.notFound("整季批次 #" + batchId + " 不存在");
        }
        SeasonBatchRunEntity entity = batchRunMapper.selectById(batchId);
        if (entity == null) {
            throw SupervisionException.notFound("整季批次 #" + batchId + " 不存在");
        }
        requireProjectMatch(projectId, entity.getProjectId(), "整季批次", batchId);
        return entity;
    }

    public SeasonEpisodeDagNodeEntity requireOwnedDagNode(Long projectId, Long batchId, Long nodeId) {
        if (dagNodeMapper == null) {
            throw SupervisionException.notFound("DAG 节点 #" + nodeId + " 不存在");
        }
        SeasonEpisodeDagNodeEntity entity = dagNodeMapper.selectById(nodeId);
        if (entity == null) {
            throw SupervisionException.notFound("DAG 节点 #" + nodeId + " 不存在");
        }
        requireProjectMatch(projectId, entity.getProjectId(), "DAG 节点", nodeId);
        if (batchId != null && !Objects.equals(batchId, entity.getBatchId())) {
            throw SupervisionException.invalid("DAG 节点 #" + nodeId + " 不属于指定批次 #" + batchId);
        }
        return entity;
    }

    public CrossEpisodeCircuitEventEntity requireOwnedCircuitEvent(Long projectId, Long eventId) {
        if (circuitEventMapper == null) {
            throw SupervisionException.notFound("熔断事件 #" + eventId + " 不存在");
        }
        CrossEpisodeCircuitEventEntity entity = circuitEventMapper.selectById(eventId);
        if (entity == null) {
            throw SupervisionException.notFound("熔断事件 #" + eventId + " 不存在");
        }
        requireProjectMatch(projectId, entity.getProjectId(), "跨集熔断事件", eventId);
        return entity;
    }

    public ProductionRunEntity requireOwnedProductionRun(Long projectId, Long runId) {
        if (runId == null || runId <= 0) {
            throw SupervisionException.invalid("linkedRunId 必须为正整数");
        }
        if (productionRunMapper == null) {
            throw SupervisionException.notFound("Production Run #" + runId + " 不存在");
        }
        ProductionRunEntity entity = productionRunMapper.selectById(runId);
        if (entity == null) {
            throw SupervisionException.notFound("Production Run #" + runId + " 不存在");
        }
        requireProjectMatch(projectId, entity.getProjectId(), "Production Run", runId);
        return entity;
    }

    public void verifyPolicyProjectMatch(Long projectId, AutonomyGovernancePolicyEntity policy) {
        if (policy != null) {
            requireProjectMatch(projectId, policy.getProjectId(), "自动驾驶策略", policy.getId());
        }
    }

    public List<StoryboardEpisode> findProjectStoryboardEpisodes(Long projectId) {
        if (storyboardMapper == null || storyboardEpisodeMapper == null) {
            return List.of();
        }
        List<Storyboard> boards = storyboardMapper.selectList(
                Wrappers.<Storyboard>lambdaQuery().eq(Storyboard::getProjectId, projectId));
        if (boards == null || boards.isEmpty()) {
            return List.of();
        }
        List<Long> boardIds = boards.stream().map(Storyboard::getId).toList();
        return storyboardEpisodeMapper.selectList(
                Wrappers.<StoryboardEpisode>lambdaQuery()
                        .in(StoryboardEpisode::getStoryboardId, boardIds)
                        .orderByAsc(StoryboardEpisode::getEpisodeNumber)
                        .orderByAsc(StoryboardEpisode::getId));
    }

    public List<StoryboardItem> findProjectStoryboardItemsByEpisode(Long projectId, Long episodeId) {
        if (storyboardMapper == null || storyboardItemMapper == null || episodeId == null) {
            return List.of();
        }
        verifyOptionalEpisodeOwnership(projectId, episodeId);
        List<Storyboard> boards = storyboardMapper.selectList(
                Wrappers.<Storyboard>lambdaQuery().eq(Storyboard::getProjectId, projectId));
        if (boards == null || boards.isEmpty()) {
            return List.of();
        }
        List<Long> boardIds = boards.stream().map(Storyboard::getId).toList();
        return storyboardItemMapper.selectList(
                Wrappers.<StoryboardItem>lambdaQuery()
                        .in(StoryboardItem::getStoryboardId, boardIds)
                        .eq(StoryboardItem::getStoryboardEpisodeId, episodeId)
                        .orderByAsc(StoryboardItem::getSortOrder)
                        .orderByAsc(StoryboardItem::getId));
    }
}

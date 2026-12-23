package com.stonewu.fusion.service.supervision.phase4b;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.storyboard.Storyboard;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.DecisionInboxEntity;
import com.stonewu.fusion.entity.supervision.phase2a.BibleCharacterVariantEntity;
import com.stonewu.fusion.entity.supervision.phase2a.BibleSceneRigEntity;
import com.stonewu.fusion.entity.supervision.phase2b.ProductionRunEntity;
import com.stonewu.fusion.entity.supervision.phase2b.ShotRecipeEntity;
import com.stonewu.fusion.entity.supervision.phase4b.AgentWorkbenchSessionEntity;
import com.stonewu.fusion.entity.supervision.phase4b.DirectorDirectiveEntity;
import com.stonewu.fusion.entity.supervision.phase4b.ExecutiveDecisionBriefEntity;
import com.stonewu.fusion.entity.supervision.phase4b.ReleasePackageBundleEntity;
import com.stonewu.fusion.entity.supervision.phase4b.RetentionTelemetryCurveEntity;
import com.stonewu.fusion.mapper.storyboard.StoryboardEpisodeMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardMapper;
import com.stonewu.fusion.mapper.supervision.DecisionInboxMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.BibleCharacterVariantMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.BibleSceneRigMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.ProductionRunMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.ShotRecipeMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.AgentWorkbenchSessionMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.DirectorDirectiveMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.ExecutiveDecisionBriefMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.ReleasePackageBundleMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.RetentionTelemetryCurveMapper;
import com.stonewu.fusion.service.supervision.CanonicalTargetKey;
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
 * Phase 4B 独立所有权与跨项目 IDOR 拦截助手：
 * 复用注入 Phase2bOwnershipValidator（零修改既有 Phase 1/2/3 服务），
 * 并补齐 Phase 4B 全部实体及关联对象（Decision/Run/Media/Episode/Shot/Recipe）的 projectId 强校验。
 */
@Service
public class Phase4bOwnershipHelper {
    private final Phase2bOwnershipValidator baseValidator;
    private final StoryboardMapper storyboardMapper;
    private final StoryboardEpisodeMapper storyboardEpisodeMapper;
    private final StoryboardItemMapper storyboardItemMapper;
    private final DecisionInboxMapper decisionInboxMapper;
    private final ProductionRunMapper productionRunMapper;
    private final ShotRecipeMapper shotRecipeMapper;
    private final AgentWorkbenchSessionMapper workbenchSessionMapper;
    private final ExecutiveDecisionBriefMapper executiveBriefMapper;
    private final DirectorDirectiveMapper directiveMapper;
    private final ReleasePackageBundleMapper releaseBundleMapper;
    private final RetentionTelemetryCurveMapper retentionCurveMapper;
    private final BibleCharacterVariantMapper bibleVariantMapper;
    private final BibleSceneRigMapper bibleSceneRigMapper;

    @Autowired
    public Phase4bOwnershipHelper(
            Phase2bOwnershipValidator baseValidator,
            ObjectProvider<StoryboardMapper> storyboardMapperProvider,
            ObjectProvider<StoryboardEpisodeMapper> storyboardEpisodeMapperProvider,
            ObjectProvider<StoryboardItemMapper> storyboardItemMapperProvider,
            ObjectProvider<DecisionInboxMapper> decisionInboxMapperProvider,
            ObjectProvider<ProductionRunMapper> productionRunMapperProvider,
            ObjectProvider<ShotRecipeMapper> shotRecipeMapperProvider,
            ObjectProvider<AgentWorkbenchSessionMapper> workbenchSessionMapperProvider,
            ObjectProvider<ExecutiveDecisionBriefMapper> executiveBriefMapperProvider,
            ObjectProvider<DirectorDirectiveMapper> directiveMapperProvider,
            ObjectProvider<ReleasePackageBundleMapper> releaseBundleMapperProvider,
            ObjectProvider<RetentionTelemetryCurveMapper> retentionCurveMapperProvider,
            ObjectProvider<BibleCharacterVariantMapper> bibleVariantMapperProvider,
            ObjectProvider<BibleSceneRigMapper> bibleSceneRigMapperProvider) {
        this.baseValidator = baseValidator;
        this.storyboardMapper = getIfAvailable(storyboardMapperProvider);
        this.storyboardEpisodeMapper = getIfAvailable(storyboardEpisodeMapperProvider);
        this.storyboardItemMapper = getIfAvailable(storyboardItemMapperProvider);
        this.decisionInboxMapper = getIfAvailable(decisionInboxMapperProvider);
        this.productionRunMapper = getIfAvailable(productionRunMapperProvider);
        this.shotRecipeMapper = getIfAvailable(shotRecipeMapperProvider);
        this.workbenchSessionMapper = getIfAvailable(workbenchSessionMapperProvider);
        this.executiveBriefMapper = getIfAvailable(executiveBriefMapperProvider);
        this.directiveMapper = getIfAvailable(directiveMapperProvider);
        this.releaseBundleMapper = getIfAvailable(releaseBundleMapperProvider);
        this.retentionCurveMapper = getIfAvailable(retentionCurveMapperProvider);
        this.bibleVariantMapper = getIfAvailable(bibleVariantMapperProvider);
        this.bibleSceneRigMapper = getIfAvailable(bibleSceneRigMapperProvider);
    }

    public Phase4bOwnershipHelper(
            Phase2bOwnershipValidator baseValidator,
            StoryboardMapper storyboardMapper,
            StoryboardEpisodeMapper storyboardEpisodeMapper,
            StoryboardItemMapper storyboardItemMapper,
            DecisionInboxMapper decisionInboxMapper,
            ProductionRunMapper productionRunMapper,
            ShotRecipeMapper shotRecipeMapper) {
        this.baseValidator = baseValidator;
        this.storyboardMapper = storyboardMapper;
        this.storyboardEpisodeMapper = storyboardEpisodeMapper;
        this.storyboardItemMapper = storyboardItemMapper;
        this.decisionInboxMapper = decisionInboxMapper;
        this.productionRunMapper = productionRunMapper;
        this.shotRecipeMapper = shotRecipeMapper;
        this.workbenchSessionMapper = null;
        this.executiveBriefMapper = null;
        this.directiveMapper = null;
        this.releaseBundleMapper = null;
        this.retentionCurveMapper = null;
        this.bibleVariantMapper = null;
        this.bibleSceneRigMapper = null;
    }

    public void requireProjectMatch(Long expectedProjectId, Long actualProjectId, String entityName, Object entityId) {
        baseValidator.requireProjectMatch(expectedProjectId, actualProjectId, entityName, entityId);
    }

    public CanonicalTargetKey.DirtyTargetRef validateCanonicalTargetOwnership(Long projectId, String rawKey) {
        CanonicalTargetKey.DirtyTargetRef ref = CanonicalTargetKey.parse(rawKey);
        if (isCoreGovernanceKind(ref.targetKind())) {
            baseValidator.validateTargetOwnership(projectId, ref.targetKind(), ref.targetId());
            return ref;
        }
        if (CanonicalTargetKey.CHARACTER_VARIANT.equals(ref.targetKind())) {
            if (bibleVariantMapper == null) {
                throw new SupervisionException(403, "ACCESS_DENIED",
                        "无法校验角色变体归属，拒绝访问",
                        Map.of("targetKind", ref.targetKind(), "targetId", String.valueOf(ref.targetId())));
            }
            BibleCharacterVariantEntity variant = bibleVariantMapper.selectById(ref.targetId());
            if (variant == null || !Objects.equals(projectId, variant.getProjectId())) {
                throw new SupervisionException(403, "ACCESS_DENIED",
                        "角色变体不存在或不属于当前项目，禁止访问",
                        Map.of("targetKind", ref.targetKind(), "targetId", String.valueOf(ref.targetId()),
                                "projectId", String.valueOf(projectId)));
            }
            return ref;
        }
        if (CanonicalTargetKey.SCENE_RIG.equals(ref.targetKind())) {
            if (bibleSceneRigMapper == null) {
                throw new SupervisionException(403, "ACCESS_DENIED",
                        "无法校验场次 SceneRig 归属，拒绝访问",
                        Map.of("targetKind", ref.targetKind(), "targetId", String.valueOf(ref.targetId())));
            }
            BibleSceneRigEntity rig = bibleSceneRigMapper.selectById(ref.targetId());
            if (rig == null || !Objects.equals(projectId, rig.getProjectId())) {
                throw new SupervisionException(403, "ACCESS_DENIED",
                        "场次 SceneRig 不存在或不属于当前项目，禁止访问",
                        Map.of("targetKind", ref.targetKind(), "targetId", String.valueOf(ref.targetId()),
                                "projectId", String.valueOf(projectId)));
            }
            return ref;
        }
        throw new SupervisionException(403, "ACCESS_DENIED",
                "不支持或无权访问的目标类型: " + ref.targetKind(),
                Map.of("targetKind", ref.targetKind(), "targetId", String.valueOf(ref.targetId())));
    }

    public String formatCanonicalKey(String rawKey) {
        CanonicalTargetKey.DirtyTargetRef ref = CanonicalTargetKey.parse(rawKey);
        return ref.canonicalKey();
    }

    public boolean isCoreGovernanceKind(String normalizedKind) {
        return TargetKinds.SCRIPT.equals(normalizedKind)
                || TargetKinds.SCRIPT_EPISODE.equals(normalizedKind)
                || TargetKinds.SCRIPT_SCENE.equals(normalizedKind)
                || TargetKinds.ASSET.equals(normalizedKind)
                || TargetKinds.ASSET_ITEM.equals(normalizedKind)
                || TargetKinds.STORYBOARD.equals(normalizedKind)
                || TargetKinds.STORYBOARD_EPISODE.equals(normalizedKind)
                || TargetKinds.STORYBOARD_SCENE.equals(normalizedKind)
                || TargetKinds.SHOT.equals(normalizedKind);
    }

    public String validateRequiredMedia(Long projectId, String rawMediaRef, String label) {
        if (rawMediaRef == null || rawMediaRef.isBlank()) {
            throw SupervisionException.invalid(label + " 不能为空");
        }
        String validated = baseValidator.validateOptionalMediaReference(projectId, rawMediaRef, null);
        if (validated == null) {
            throw SupervisionException.invalid(label + " 必须为有效的托管媒体 ID 或 media:// 引用");
        }
        return validated;
    }

    public String validateOptionalMedia(Long projectId, String rawMediaRef) {
        if (rawMediaRef == null || rawMediaRef.isBlank()) {
            return null;
        }
        return baseValidator.validateOptionalMediaReference(projectId, rawMediaRef, null);
    }

    public StoryboardEpisode requireOwnedStoryboardEpisode(Long projectId, Long episodeId) {
        if (episodeId == null || episodeId <= 0) {
            throw SupervisionException.invalid("episodeId 必须为正整数");
        }
        StoryboardEpisode episode = baseValidator.findOwnedStoryboardEpisode(projectId, episodeId);
        if (episode == null) {
            throw SupervisionException.notFound("分镜分集 #" + episodeId + " 不存在");
        }
        return episode;
    }

    public void verifyOptionalEpisodeOwnership(Long projectId, Long episodeId) {
        if (episodeId != null) {
            baseValidator.verifyOptionalEpisodeOwnership(projectId, episodeId);
        }
    }

    public StoryboardItem findOwnedShot(Long projectId, Long shotId) {
        return baseValidator.findOwnedShot(projectId, shotId);
    }

    public DecisionInboxEntity requireOwnedDecision(Long projectId, Long decisionId) {
        if (decisionId == null || decisionId <= 0) {
            throw SupervisionException.invalid("decisionId 必须为正整数");
        }
        if (decisionInboxMapper == null) {
            throw SupervisionException.notFound("决策事项 #" + decisionId + " 不存在");
        }
        DecisionInboxEntity entity = decisionInboxMapper.selectById(decisionId);
        if (entity == null) {
            throw SupervisionException.notFound("决策事项 #" + decisionId + " 不存在");
        }
        requireProjectMatch(projectId, entity.getProjectId(), "决策事项", decisionId);
        return entity;
    }

    public ProductionRunEntity requireOwnedProductionRun(Long projectId, Long runId) {
        if (runId == null || runId <= 0) {
            throw SupervisionException.invalid("runId 必须为正整数");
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

    public ShotRecipeEntity requireOwnedOrGlobalRecipe(Long projectId, Long recipeId) {
        if (recipeId == null || recipeId <= 0) {
            throw SupervisionException.invalid("recipeId 必须为正整数");
        }
        if (shotRecipeMapper == null) {
            throw SupervisionException.notFound("镜头配方 #" + recipeId + " 不存在");
        }
        ShotRecipeEntity entity = shotRecipeMapper.selectById(recipeId);
        if (entity == null) {
            throw SupervisionException.notFound("镜头配方 #" + recipeId + " 不存在");
        }
        if (!"GLOBAL".equalsIgnoreCase(entity.getScope()) && !Objects.equals(projectId, entity.getProjectId())) {
            throw new SupervisionException(403, "ACCESS_DENIED",
                    "镜头配方不属于当前项目，禁止跨项目引用",
                    Map.of("recipeId", String.valueOf(recipeId), "projectId", String.valueOf(projectId)));
        }
        return entity;
    }

    public AgentWorkbenchSessionEntity requireOwnedSession(Long projectId, Long sessionId) {
        if (sessionId == null || sessionId <= 0) {
            throw SupervisionException.invalid("sessionId 必须为正整数");
        }
        if (workbenchSessionMapper == null) {
            throw SupervisionException.notFound("工作台会话 #" + sessionId + " 不存在");
        }
        AgentWorkbenchSessionEntity entity = workbenchSessionMapper.selectById(sessionId);
        if (entity == null) {
            throw SupervisionException.notFound("工作台会话 #" + sessionId + " 不存在");
        }
        requireProjectMatch(projectId, entity.getProjectId(), "工作台会话", sessionId);
        return entity;
    }

    public ExecutiveDecisionBriefEntity requireOwnedBrief(Long projectId, Long briefId) {
        if (executiveBriefMapper == null) {
            throw SupervisionException.notFound("拍板简报 #" + briefId + " 不存在");
        }
        ExecutiveDecisionBriefEntity entity = executiveBriefMapper.selectById(briefId);
        if (entity == null) {
            throw SupervisionException.notFound("拍板简报 #" + briefId + " 不存在");
        }
        requireProjectMatch(projectId, entity.getProjectId(), "拍板简报", briefId);
        return entity;
    }

    public DirectorDirectiveEntity requireOwnedDirectiveByCode(Long projectId, String directiveCode) {
        if (directiveCode == null || directiveCode.isBlank()) {
            throw SupervisionException.invalid("directiveCode 不能为空");
        }
        if (directiveMapper == null) {
            throw SupervisionException.notFound("导演手令 " + directiveCode + " 不存在");
        }
        String code = directiveCode.trim();
        DirectorDirectiveEntity owned = directiveMapper.selectOne(
                Wrappers.<DirectorDirectiveEntity>lambdaQuery()
                        .eq(DirectorDirectiveEntity::getProjectId, projectId)
                        .eq(DirectorDirectiveEntity::getDirectiveCode, code));
        if (owned != null) {
            return owned;
        }
        DirectorDirectiveEntity other = directiveMapper.selectOne(
                Wrappers.<DirectorDirectiveEntity>lambdaQuery()
                        .eq(DirectorDirectiveEntity::getDirectiveCode, code)
                        .last("LIMIT 1"));
        if (other != null) {
            requireProjectMatch(projectId, other.getProjectId(), "导演手令", code);
        }
        throw SupervisionException.notFound("导演手令 " + directiveCode + " 不存在");
    }

    public ReleasePackageBundleEntity requireOwnedBundle(Long projectId, Long bundleId) {
        if (releaseBundleMapper == null) {
            throw SupervisionException.notFound("发行包 #" + bundleId + " 不存在");
        }
        ReleasePackageBundleEntity entity = releaseBundleMapper.selectById(bundleId);
        if (entity == null) {
            throw SupervisionException.notFound("发行包 #" + bundleId + " 不存在");
        }
        requireProjectMatch(projectId, entity.getProjectId(), "发行包", bundleId);
        return entity;
    }

    public RetentionTelemetryCurveEntity requireOwnedTelemetry(Long projectId, Long telemetryId) {
        if (telemetryId == null || telemetryId <= 0) {
            throw SupervisionException.invalid("telemetryId 必须为正整数");
        }
        if (retentionCurveMapper == null) {
            throw SupervisionException.notFound("留存曲线 #" + telemetryId + " 不存在");
        }
        RetentionTelemetryCurveEntity entity = retentionCurveMapper.selectById(telemetryId);
        if (entity == null) {
            throw SupervisionException.notFound("留存曲线 #" + telemetryId + " 不存在");
        }
        requireProjectMatch(projectId, entity.getProjectId(), "留存曲线", telemetryId);
        return entity;
    }

    public List<StoryboardEpisode> listProjectEpisodes(Long projectId) {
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

    public List<StoryboardItem> listProjectShots(Long projectId, List<Long> episodeIds) {
        if (storyboardMapper == null || storyboardItemMapper == null) {
            return List.of();
        }
        List<Storyboard> boards = storyboardMapper.selectList(
                Wrappers.<Storyboard>lambdaQuery().eq(Storyboard::getProjectId, projectId));
        if (boards == null || boards.isEmpty()) {
            return List.of();
        }
        List<Long> boardIds = boards.stream().map(Storyboard::getId).toList();
        var query = Wrappers.<StoryboardItem>lambdaQuery()
                .in(StoryboardItem::getStoryboardId, boardIds);
        if (episodeIds != null && !episodeIds.isEmpty()) {
            query.in(StoryboardItem::getStoryboardEpisodeId, episodeIds);
        }
        query.orderByAsc(StoryboardItem::getStoryboardEpisodeId)
                .orderByAsc(StoryboardItem::getSortOrder)
                .orderByAsc(StoryboardItem::getId);
        return storyboardItemMapper.selectList(query);
    }

    private static <T> T getIfAvailable(ObjectProvider<T> provider) {
        return provider == null ? null : provider.getIfAvailable();
    }
}

package com.stonewu.fusion.service.supervision.phase2a;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.script.Script;
import com.stonewu.fusion.entity.script.ScriptEpisode;
import com.stonewu.fusion.entity.script.ScriptSceneItem;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.storyboard.StoryboardScene;
import com.stonewu.fusion.entity.supervision.TargetReviewEventEntity;
import com.stonewu.fusion.entity.supervision.phase2a.BibleCharacterVariantEntity;
import com.stonewu.fusion.entity.supervision.phase2a.BibleSceneRigEntity;
import com.stonewu.fusion.entity.supervision.phase2a.PromptShotSpecEntity;
import com.stonewu.fusion.entity.supervision.phase2a.ShotPlanContinuityLinkEntity;
import com.stonewu.fusion.entity.supervision.phase2a.VlmCriticReportEntity;
import com.stonewu.fusion.mapper.asset.AssetMapper;
import com.stonewu.fusion.mapper.script.ScriptEpisodeMapper;
import com.stonewu.fusion.mapper.script.ScriptMapper;
import com.stonewu.fusion.mapper.script.ScriptSceneItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardEpisodeMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardSceneMapper;
import com.stonewu.fusion.mapper.supervision.TargetReviewEventMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.BibleCharacterVariantMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.BibleSceneRigMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.PromptShotSpecMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.ShotPlanContinuityLinkMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.VlmCriticReportMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.AestheticMemoryService;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bOwnershipValidator;
import com.stonewu.fusion.service.supervision.phase2b.ShotRecipeFlywheelService;
import com.stonewu.fusion.service.supervision.phase3a.NarrativeBeatEpistemicService;
import com.stonewu.fusion.service.supervision.phase3a.SpatialStageBlockingService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 模块 2A-1：可执行剧集圣经（角色跨集/跨场变体、场次连续性锚点包）与工序级聚合 Context Pack 服务。
 */
@Service
public class SeriesBibleService {
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };
    private static final TypeReference<List<Long>> LONG_LIST = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, String>> STRING_MAP = new TypeReference<>() {
    };

    private final BibleCharacterVariantMapper variantMapper;
    private final BibleSceneRigMapper sceneRigMapper;
    private final ShotPlanContinuityLinkMapper continuityLinkMapper;
    private final PromptShotSpecMapper promptSpecMapper;
    private final VlmCriticReportMapper criticReportMapper;
    private final Phase2aManagedMediaHelper mediaHelper;
    private final AestheticMemoryService aestheticMemoryService;
    private final TargetGovernanceService governanceService;
    private final TargetReviewEventMapper reviewEventMapper;
    private final AssetMapper assetMapper;
    private final ScriptMapper scriptMapper;
    private final ScriptEpisodeMapper scriptEpisodeMapper;
    private final ScriptSceneItemMapper scriptSceneMapper;
    private final StoryboardEpisodeMapper storyboardEpisodeMapper;
    private final StoryboardSceneMapper storyboardSceneMapper;
    private final StoryboardItemMapper storyboardItemMapper;
    private final ShotRecipeFlywheelService recipeFlywheelService;
    private final Phase2bOwnershipValidator ownershipValidator;
    private final ObjectProvider<NarrativeBeatEpistemicService> narrativeServiceProvider;
    private final ObjectProvider<SpatialStageBlockingService> stageBlockingServiceProvider;
    private final CanvasJson json;

    @Autowired
    public SeriesBibleService(
            BibleCharacterVariantMapper variantMapper,
            BibleSceneRigMapper sceneRigMapper,
            ShotPlanContinuityLinkMapper continuityLinkMapper,
            PromptShotSpecMapper promptSpecMapper,
            VlmCriticReportMapper criticReportMapper,
            Phase2aManagedMediaHelper mediaHelper,
            AestheticMemoryService aestheticMemoryService,
            TargetGovernanceService governanceService,
            TargetReviewEventMapper reviewEventMapper,
            ObjectProvider<AssetMapper> assetMapperProvider,
            ObjectProvider<ScriptMapper> scriptMapperProvider,
            ObjectProvider<ScriptEpisodeMapper> scriptEpisodeMapperProvider,
            ObjectProvider<ScriptSceneItemMapper> scriptSceneMapperProvider,
            ObjectProvider<StoryboardEpisodeMapper> storyboardEpisodeMapperProvider,
            ObjectProvider<StoryboardSceneMapper> storyboardSceneMapperProvider,
            ObjectProvider<StoryboardItemMapper> storyboardItemMapperProvider,
            ObjectProvider<ShotRecipeFlywheelService> recipeFlywheelProvider,
            ObjectProvider<Phase2bOwnershipValidator> ownershipValidatorProvider,
            ObjectProvider<NarrativeBeatEpistemicService> narrativeServiceProvider,
            ObjectProvider<SpatialStageBlockingService> stageBlockingServiceProvider,
            CanvasJson json) {
        this.variantMapper = variantMapper;
        this.sceneRigMapper = sceneRigMapper;
        this.continuityLinkMapper = continuityLinkMapper;
        this.promptSpecMapper = promptSpecMapper;
        this.criticReportMapper = criticReportMapper;
        this.mediaHelper = mediaHelper;
        this.aestheticMemoryService = aestheticMemoryService;
        this.governanceService = governanceService;
        this.reviewEventMapper = reviewEventMapper;
        this.assetMapper = assetMapperProvider == null ? null : assetMapperProvider.getIfAvailable();
        this.scriptMapper = scriptMapperProvider == null ? null : scriptMapperProvider.getIfAvailable();
        this.scriptEpisodeMapper = scriptEpisodeMapperProvider == null ? null : scriptEpisodeMapperProvider.getIfAvailable();
        this.scriptSceneMapper = scriptSceneMapperProvider == null ? null : scriptSceneMapperProvider.getIfAvailable();
        this.storyboardEpisodeMapper = storyboardEpisodeMapperProvider == null ? null : storyboardEpisodeMapperProvider.getIfAvailable();
        this.storyboardSceneMapper = storyboardSceneMapperProvider == null ? null : storyboardSceneMapperProvider.getIfAvailable();
        this.storyboardItemMapper = storyboardItemMapperProvider == null ? null : storyboardItemMapperProvider.getIfAvailable();
        this.recipeFlywheelService = recipeFlywheelProvider == null ? null : recipeFlywheelProvider.getIfAvailable();
        this.ownershipValidator = ownershipValidatorProvider == null ? null : ownershipValidatorProvider.getIfAvailable();
        this.narrativeServiceProvider = narrativeServiceProvider;
        this.stageBlockingServiceProvider = stageBlockingServiceProvider;
        this.json = json;
    }

    public SeriesBibleService(
            BibleCharacterVariantMapper variantMapper,
            BibleSceneRigMapper sceneRigMapper,
            ShotPlanContinuityLinkMapper continuityLinkMapper,
            PromptShotSpecMapper promptSpecMapper,
            VlmCriticReportMapper criticReportMapper,
            Phase2aManagedMediaHelper mediaHelper,
            AestheticMemoryService aestheticMemoryService,
            TargetGovernanceService governanceService,
            TargetReviewEventMapper reviewEventMapper,
            ObjectProvider<AssetMapper> assetMapperProvider,
            ObjectProvider<ScriptMapper> scriptMapperProvider,
            ObjectProvider<ScriptEpisodeMapper> scriptEpisodeMapperProvider,
            ObjectProvider<ScriptSceneItemMapper> scriptSceneMapperProvider,
            ObjectProvider<StoryboardEpisodeMapper> storyboardEpisodeMapperProvider,
            ObjectProvider<StoryboardSceneMapper> storyboardSceneMapperProvider,
            ObjectProvider<StoryboardItemMapper> storyboardItemMapperProvider,
            ObjectProvider<ShotRecipeFlywheelService> recipeFlywheelProvider,
            ObjectProvider<Phase2bOwnershipValidator> ownershipValidatorProvider,
            CanvasJson json) {
        this(variantMapper, sceneRigMapper, continuityLinkMapper, promptSpecMapper, criticReportMapper,
                mediaHelper, aestheticMemoryService, governanceService, reviewEventMapper,
                assetMapperProvider, scriptMapperProvider, scriptEpisodeMapperProvider, scriptSceneMapperProvider,
                storyboardEpisodeMapperProvider, storyboardSceneMapperProvider, storyboardItemMapperProvider,
                recipeFlywheelProvider, ownershipValidatorProvider, null, null, json);
    }

    public SeriesBibleService(
            BibleCharacterVariantMapper variantMapper,
            BibleSceneRigMapper sceneRigMapper,
            ShotPlanContinuityLinkMapper continuityLinkMapper,
            PromptShotSpecMapper promptSpecMapper,
            VlmCriticReportMapper criticReportMapper,
            Phase2aManagedMediaHelper mediaHelper,
            AestheticMemoryService aestheticMemoryService,
            TargetGovernanceService governanceService,
            TargetReviewEventMapper reviewEventMapper,
            ObjectProvider<AssetMapper> assetMapperProvider,
            ObjectProvider<ScriptEpisodeMapper> scriptEpisodeMapperProvider,
            ObjectProvider<ScriptSceneItemMapper> scriptSceneMapperProvider,
            ObjectProvider<StoryboardEpisodeMapper> storyboardEpisodeMapperProvider,
            ObjectProvider<StoryboardSceneMapper> storyboardSceneMapperProvider,
            ObjectProvider<StoryboardItemMapper> storyboardItemMapperProvider,
            CanvasJson json) {
        this(variantMapper, sceneRigMapper, continuityLinkMapper, promptSpecMapper, criticReportMapper,
                mediaHelper, aestheticMemoryService, governanceService, reviewEventMapper,
                assetMapperProvider, null, scriptEpisodeMapperProvider, scriptSceneMapperProvider,
                storyboardEpisodeMapperProvider, storyboardSceneMapperProvider, storyboardItemMapperProvider,
                null, null, json);
    }

    public record CharacterVariantUpsertRequest(
            Long characterAssetId,
            String variantCode,
            String variantName,
            Integer fromEpisode,
            Integer fromScene,
            Integer toEpisode,
            Integer toScene,
            String appearanceTraits,
            String costumeDamageTraits,
            List<String> referenceMediaIds,
            List<Long> propAssetIds,
            String notes,
            Boolean active,
            Integer expectedVersion) {
    }

    public record CharacterVariantView(
            Long id,
            Long projectId,
            Long characterAssetId,
            String characterName,
            String variantCode,
            String variantName,
            int fromEpisode,
            int fromScene,
            int toEpisode,
            int toScene,
            String appearanceTraits,
            String costumeDamageTraits,
            List<String> referenceMediaIds,
            List<Long> propAssetIds,
            String notes,
            int version,
            boolean active,
            LocalDateTime updateTime) {
    }

    public record SceneRigUpsertRequest(
            Integer episodeNumber,
            Long sceneId,
            String sceneCode,
            String establishingMasterMediaId,
            String lightingDirection,
            String colorTempTag,
            String axis180Rule,
            String timeWeatherTag,
            Map<String, String> characterVariantMap,
            List<Long> presentPropAssetIds,
            String spatialNotes,
            Integer expectedVersion) {
    }

    public record SceneRigView(
            Long id,
            Long projectId,
            int episodeNumber,
            Long sceneId,
            String sceneCode,
            String establishingMasterMediaId,
            String lightingDirection,
            String colorTempTag,
            String axis180Rule,
            String timeWeatherTag,
            Map<String, String> characterVariantMap,
            List<Long> presentPropAssetIds,
            String spatialNotes,
            int version,
            LocalDateTime updateTime) {
    }

    public record NeighborHandoffView(
            Long previousShotId,
            String previousShotNumber,
            String incomingLinkMode,
            String tailFrameMediaId,
            String previousEndFrameState,
            String eyelineDirection,
            int audioLeadLagMs,
            Long nextShotId,
            String nextShotNumber,
            String outgoingLinkMode) {
    }

    public record DefectSummaryItem(
            String source,
            String verdictOrDecision,
            List<String> tags,
            String note,
            LocalDateTime createTime) {
    }

    public record RecommendedRecipeSummary(
            Long recipeId,
            String title,
            String framingScale,
            String cameraMotion,
            BigDecimal optimalDurationMinSec,
            BigDecimal optimalDurationMaxSec,
            String continuityLinkMode,
            BigDecimal winRateScore,
            double matchScore,
            List<String> negativeGuardTerms,
            Map<String, String> promptSkeletonSummary) {
    }

    public record NarrativeEpistemicSliceSummary(
            int episodeNumber,
            int beatOrder,
            String openingHookType,
            Double openingHookDeadlineSec,
            int peakTensionScore,
            String cliffhangerType,
            List<String> activeForeshadowSummaries,
            List<NarrativeBeatEpistemicService.CharacterEpistemicBrief> characters,
            boolean truncated) {
    }

    public record StageBlockingSummary(
            Long blockingPlanId,
            Long sceneId,
            Long shotId,
            boolean geometricPassed,
            Double primaryAxisSideSigned,
            String rigPreset,
            String elevation,
            String compiledFramingAxisClause,
            String handednessGuardClause,
            String firstKeyframeMediaId,
            String lastKeyframeMediaId,
            String stageGuideMediaId,
            List<String> actorScreenPositions) {
    }

    public record ContextPackView(
            Long projectId,
            Long episodeId,
            Integer episodeNumber,
            Long sceneId,
            Long shotId,
            String scriptSnippet,
            List<CharacterVariantView> activeCharacterVariants,
            SceneRigView sceneRig,
            NeighborHandoffView neighborHandoff,
            List<String> positiveExemplars,
            List<String> negativeAvoidanceRules,
            List<String> directorDirectives,
            List<DefectSummaryItem> unresolvedDefects,
            List<RecommendedRecipeSummary> recommendedRecipes,
            NarrativeEpistemicSliceSummary narrativeEpistemicSlice,
            StageBlockingSummary stageBlockingSummary,
            Integer tokenBudgetChars,
            int estimatedChars,
            boolean trimmed,
            List<String> trimmedSections) {
    }

    @CacheEvict(value = "supervisionPhase2aBible", key = "#projectId")
    @Transactional(rollbackFor = Exception.class)
    public CharacterVariantView upsertCharacterVariant(Long projectId, CharacterVariantUpsertRequest req, Long actorId) {
        if (req == null || req.characterAssetId() == null || req.characterAssetId() <= 0) {
            throw SupervisionException.invalid("角色资产 ID 必须为正整数");
        }
        String variantCode = requireNonBlank(req.variantCode(), "变体编码 variantCode 不能为空");
        String appearance = requireNonBlank(req.appearanceTraits(), "外观硬性特征词 appearanceTraits 不能为空");
        verifyAssetInProject(projectId, req.characterAssetId(), "角色资产");
        List<String> verifiedMedia = mediaHelper.verifyProjectMediaList(projectId, req.referenceMediaIds());
        List<Long> propIds = sanitizeIds(req.propAssetIds());
        for (Long propId : propIds) {
            verifyAssetInProject(projectId, propId, "随身道具资产");
        }
        int fromEp = req.fromEpisode() == null ? 1 : Math.max(1, req.fromEpisode());
        int fromSc = req.fromScene() == null ? 1 : Math.max(1, req.fromScene());
        int toEp = req.toEpisode() == null ? 9999 : Math.max(1, req.toEpisode());
        int toSc = req.toScene() == null ? 9999 : Math.max(1, req.toScene());
        if (compareScope(fromEp, fromSc, toEp, toSc) > 0) {
            throw SupervisionException.invalid("变体生效范围起止无效：起始集/场不能晚于结束集/场");
        }
        String variantName = (req.variantName() == null || req.variantName().isBlank())
                ? variantCode : req.variantName().trim();
        LocalDateTime now = LocalDateTime.now();

        BibleCharacterVariantEntity existing = variantMapper.selectForUpdate(
                projectId, req.characterAssetId(), variantCode);
        if (existing != null) {
            int currentVersion = existing.getVersion() == null ? 0 : existing.getVersion();
            if (req.expectedVersion() != null && !req.expectedVersion().equals(currentVersion)) {
                throw SupervisionException.versionConflict(
                        "bibleCharacterVariant", existing.getId(), req.expectedVersion(), currentVersion);
            }
            existing.setVariantName(variantName);
            existing.setFromEpisode(fromEp);
            existing.setFromScene(fromSc);
            existing.setToEpisode(toEp);
            existing.setToScene(toSc);
            existing.setAppearanceTraits(appearance);
            existing.setCostumeDamageTraits(trimToNull(req.costumeDamageTraits()));
            existing.setReferenceMediaIdsJson(json.write(verifiedMedia));
            existing.setPropAssetIdsJson(json.write(propIds));
            existing.setNotes(trimToNull(req.notes()));
            if (req.active() != null) {
                existing.setActive(req.active() ? 1 : 0);
            }
            existing.setVersion(currentVersion + 1);
            existing.setCreatedBy(actorId);
            existing.setUpdateTime(now);
            variantMapper.updateById(existing);
            return toVariantView(existing);
        }

        BibleCharacterVariantEntity created = BibleCharacterVariantEntity.builder()
                .projectId(projectId)
                .characterAssetId(req.characterAssetId())
                .variantCode(variantCode)
                .variantName(variantName)
                .fromEpisode(fromEp)
                .fromScene(fromSc)
                .toEpisode(toEp)
                .toScene(toSc)
                .appearanceTraits(appearance)
                .costumeDamageTraits(trimToNull(req.costumeDamageTraits()))
                .referenceMediaIdsJson(json.write(verifiedMedia))
                .propAssetIdsJson(json.write(propIds))
                .notes(trimToNull(req.notes()))
                .version(0)
                .active(req.active() == null || req.active() ? 1 : 0)
                .createdBy(actorId)
                .createTime(now)
                .updateTime(now)
                .build();
        try {
            variantMapper.insert(created);
            return toVariantView(created);
        } catch (DuplicateKeyException duplicate) {
            throw SupervisionException.versionConflict("bibleCharacterVariant", req.characterAssetId(), 0, 1);
        }
    }

    @Cacheable(value = "supervisionPhase2aBible", key = "#projectId")
    public List<CharacterVariantView> listAllCharacterVariants(Long projectId) {
        List<BibleCharacterVariantEntity> rows = variantMapper.selectList(
                Wrappers.<BibleCharacterVariantEntity>lambdaQuery()
                        .eq(BibleCharacterVariantEntity::getProjectId, projectId)
                        .orderByAsc(BibleCharacterVariantEntity::getCharacterAssetId)
                        .orderByAsc(BibleCharacterVariantEntity::getFromEpisode)
                        .orderByAsc(BibleCharacterVariantEntity::getFromScene)
                        .orderByAsc(BibleCharacterVariantEntity::getId));
        List<CharacterVariantView> result = new ArrayList<>();
        for (BibleCharacterVariantEntity row : rows) {
            result.add(toVariantView(row));
        }
        return result;
    }

    public List<CharacterVariantView> listCharacterVariants(Long projectId, Long characterAssetId,
                                                            Integer episodeNumber, Integer sceneNumber) {
        if (characterAssetId != null && ownershipValidator != null) {
            ownershipValidator.verifyOptionalAssetOwnership(projectId, characterAssetId, "角色资产");
        }
        List<CharacterVariantView> all = listAllCharacterVariants(projectId);
        List<CharacterVariantView> filtered = new ArrayList<>();
        for (CharacterVariantView view : all) {
            if (characterAssetId != null && !characterAssetId.equals(view.characterAssetId())) {
                continue;
            }
            if (episodeNumber != null) {
                int sc = sceneNumber == null ? 1 : sceneNumber;
                if (!view.active() || !matchesScope(view, episodeNumber, sc)) {
                    continue;
                }
            }
            filtered.add(view);
        }
        return filtered;
    }

    @CacheEvict(value = "supervisionPhase2aBible", key = "#projectId")
    @Transactional(rollbackFor = Exception.class)
    public SceneRigView upsertSceneRig(Long projectId, SceneRigUpsertRequest req, Long actorId) {
        if (req == null || req.sceneId() == null || req.sceneId() <= 0) {
            throw SupervisionException.invalid("场次编号 sceneId 必须为正整数");
        }
        if (ownershipValidator != null) {
            ownershipValidator.verifyOptionalSceneOwnership(projectId, req.sceneId());
        }
        String lighting = requireNonBlank(req.lightingDirection(), "主光源方向 lightingDirection 不能为空");
        String colorTemp = requireNonBlank(req.colorTempTag(), "主色温标签 colorTempTag 不能为空");
        String axisRule = requireNonBlank(req.axis180Rule(), "180度空间轴线约定 axis180Rule 不能为空");

        String masterMediaId = null;
        if (req.establishingMasterMediaId() != null && !req.establishingMasterMediaId().isBlank()) {
            masterMediaId = mediaHelper.normalizeAndVerifyProjectMedia(projectId, req.establishingMasterMediaId());
        }
        List<Long> propIds = sanitizeIds(req.presentPropAssetIds());
        for (Long propId : propIds) {
            verifyAssetInProject(projectId, propId, "在场道具资产");
        }
        Map<String, String> variantMap = new LinkedHashMap<>();
        if (req.characterVariantMap() != null) {
            for (Map.Entry<String, String> entry : req.characterVariantMap().entrySet()) {
                if (entry.getKey() != null && !entry.getKey().isBlank()
                        && entry.getValue() != null && !entry.getValue().isBlank()) {
                    Long charAssetId = tryParseLong(entry.getKey());
                    if (charAssetId != null) {
                        verifyAssetInProject(projectId, charAssetId, "场次角色资产");
                    }
                    variantMap.put(entry.getKey().trim(), entry.getValue().trim());
                }
            }
        }
        int episodeNo = req.episodeNumber() == null ? 1 : Math.max(1, req.episodeNumber());
        LocalDateTime now = LocalDateTime.now();

        BibleSceneRigEntity existing = sceneRigMapper.selectForUpdate(projectId, req.sceneId());
        if (existing != null) {
            int currentVersion = existing.getVersion() == null ? 0 : existing.getVersion();
            if (req.expectedVersion() != null && !req.expectedVersion().equals(currentVersion)) {
                throw SupervisionException.versionConflict(
                        "bibleSceneRig", existing.getId(), req.expectedVersion(), currentVersion);
            }
            existing.setEpisodeNumber(episodeNo);
            existing.setSceneCode(trimToNull(req.sceneCode()));
            existing.setEstablishingMasterMediaId(masterMediaId);
            existing.setLightingDirection(lighting);
            existing.setColorTempTag(colorTemp);
            existing.setAxis180Rule(axisRule);
            existing.setTimeWeatherTag(trimToNull(req.timeWeatherTag()));
            existing.setCharacterVariantMapJson(json.write(variantMap));
            existing.setPresentPropAssetIdsJson(json.write(propIds));
            existing.setSpatialNotes(trimToNull(req.spatialNotes()));
            existing.setVersion(currentVersion + 1);
            existing.setCreatedBy(actorId);
            existing.setUpdateTime(now);
            sceneRigMapper.updateById(existing);
            return toSceneRigView(existing);
        }

        BibleSceneRigEntity created = BibleSceneRigEntity.builder()
                .projectId(projectId)
                .episodeNumber(episodeNo)
                .sceneId(req.sceneId())
                .sceneCode(trimToNull(req.sceneCode()))
                .establishingMasterMediaId(masterMediaId)
                .lightingDirection(lighting)
                .colorTempTag(colorTemp)
                .axis180Rule(axisRule)
                .timeWeatherTag(trimToNull(req.timeWeatherTag()))
                .characterVariantMapJson(json.write(variantMap))
                .presentPropAssetIdsJson(json.write(propIds))
                .spatialNotes(trimToNull(req.spatialNotes()))
                .version(0)
                .createdBy(actorId)
                .createTime(now)
                .updateTime(now)
                .build();
        try {
            sceneRigMapper.insert(created);
            return toSceneRigView(created);
        } catch (DuplicateKeyException duplicate) {
            throw SupervisionException.versionConflict("bibleSceneRig", req.sceneId(), 0, 1);
        }
    }

    public List<SceneRigView> listSceneRigs(Long projectId, Integer episodeNumber) {
        var query = Wrappers.<BibleSceneRigEntity>lambdaQuery()
                .eq(BibleSceneRigEntity::getProjectId, projectId);
        if (episodeNumber != null) {
            query.eq(BibleSceneRigEntity::getEpisodeNumber, episodeNumber);
        }
        query.orderByAsc(BibleSceneRigEntity::getEpisodeNumber)
                .orderByAsc(BibleSceneRigEntity::getSceneId);
        return sceneRigMapper.selectList(query).stream().map(this::toSceneRigView).toList();
    }

    public SceneRigView getSceneRig(Long projectId, Long sceneId) {
        if (sceneId == null) {
            return null;
        }
        BibleSceneRigEntity entity = sceneRigMapper.selectOne(
                Wrappers.<BibleSceneRigEntity>lambdaQuery()
                        .eq(BibleSceneRigEntity::getProjectId, projectId)
                        .eq(BibleSceneRigEntity::getSceneId, sceneId)
                        .last("LIMIT 1"));
        return entity == null ? null : toSceneRigView(entity);
    }

    /**
     * 工序级聚合上下文包（Context Pack）：单次聚合剧本、生效角色变体、SceneRig、相邻镜头接力状态、
     * 审美记忆规则与未解决缺陷，并支持按 tokenBudgetChars 自动裁剪。
     */
    public ContextPackView getContextPack(Long projectId, Long episodeId, Long sceneId,
                                          Long shotId, Integer tokenBudgetChars) {
        if (ownershipValidator != null) {
            ownershipValidator.verifyOptionalShotOwnership(projectId, shotId);
            ownershipValidator.verifyOptionalSceneOwnership(projectId, sceneId);
            ownershipValidator.verifyOptionalEpisodeOwnership(projectId, episodeId);
        }
        StoryboardItem shot = ownershipValidator != null
                ? ownershipValidator.findOwnedShot(projectId, shotId)
                : ((shotId != null && storyboardItemMapper != null) ? storyboardItemMapper.selectById(shotId) : null);
        Long resolvedSceneId = sceneId != null ? sceneId : (shot == null ? null : shot.getStoryboardSceneId());
        Long resolvedEpisodeId = episodeId != null ? episodeId : (shot == null ? null : shot.getStoryboardEpisodeId());

        StoryboardScene sbScene = ownershipValidator != null
                ? ownershipValidator.findOwnedStoryboardScene(projectId, resolvedSceneId)
                : ((resolvedSceneId != null && storyboardSceneMapper != null)
                        ? storyboardSceneMapper.selectById(resolvedSceneId) : null);
        if (resolvedEpisodeId == null && sbScene != null) {
            resolvedEpisodeId = sbScene.getEpisodeId();
        }
        StoryboardEpisode sbEpisode = ownershipValidator != null
                ? ownershipValidator.findOwnedStoryboardEpisode(projectId, resolvedEpisodeId)
                : ((resolvedEpisodeId != null && storyboardEpisodeMapper != null)
                        ? storyboardEpisodeMapper.selectById(resolvedEpisodeId) : null);

        int episodeNumber = resolveEpisodeNumber(sbEpisode, resolvedSceneId, projectId);
        int sceneOrder = resolveSceneOrder(sbScene);

        SceneRigView sceneRig = getSceneRig(projectId, resolvedSceneId);
        if (sceneRig != null && sceneRig.episodeNumber() > 0 && sbEpisode == null) {
            episodeNumber = sceneRig.episodeNumber();
        }

        String scriptSnippet = buildScriptSnippet(projectId, sbEpisode, sbScene, shot, resolvedEpisodeId, resolvedSceneId);
        List<CharacterVariantView> activeVariants = resolveEffectiveCharacterVariants(
                projectId, episodeNumber, sceneOrder, sceneRig, shot);
        NeighborHandoffView handoff = resolveNeighborHandoff(projectId, resolvedSceneId, shot);

        AestheticMemoryService.AestheticContext aesthetic = aestheticMemoryService.getProjectContext(projectId);
        List<String> positiveExemplars = new ArrayList<>();
        for (var ex : aesthetic.exemplars()) {
            positiveExemplars.add(ex.getTitle() + "：" + ex.getContent());
        }
        List<String> negativeAvoidance = new ArrayList<>();
        for (var av : aesthetic.avoidanceRules()) {
            negativeAvoidance.add("[" + av.getDefectTag() + " x" + av.getHitCount() + "] " + av.getContent());
        }
        List<String> directives = new ArrayList<>();
        for (var dir : aesthetic.directives()) {
            directives.add(dir.getTitle() + "：" + dir.getContent());
        }

        List<DefectSummaryItem> unresolvedDefects = collectUnresolvedDefects(projectId, resolvedSceneId, shotId);
        List<RecommendedRecipeSummary> recommendedRecipes = collectRecommendedRecipes(
                projectId, sbScene, sceneRig, shot);
        NarrativeEpistemicSliceSummary narrativeSlice = collectNarrativeEpistemicSlice(
                projectId, episodeNumber, activeVariants, tokenBudgetChars);
        StageBlockingSummary stageBlockingSummary = collectStageBlockingSummary(projectId, shotId);

        List<String> trimmedSections = new ArrayList<>();
        boolean trimmed = false;
        int estimatedChars = estimateChars(scriptSnippet, activeVariants, sceneRig, handoff,
                positiveExemplars, negativeAvoidance, directives, unresolvedDefects, recommendedRecipes,
                narrativeSlice, stageBlockingSummary);

        if (tokenBudgetChars != null && tokenBudgetChars > 0 && estimatedChars > tokenBudgetChars) {
            trimmed = true;
            int budget = Math.max(300, tokenBudgetChars);
            int maxScriptChars = Math.max(120, budget / 3);
            if (scriptSnippet.length() > maxScriptChars) {
                scriptSnippet = scriptSnippet.substring(0, maxScriptChars) + "...[按预算裁剪]";
                trimmedSections.add("scriptSnippet");
            }
            if (estimateChars(scriptSnippet, activeVariants, sceneRig, handoff,
                    positiveExemplars, negativeAvoidance, directives, unresolvedDefects, recommendedRecipes,
                    narrativeSlice, stageBlockingSummary) > budget
                    && narrativeSlice != null && narrativeSlice.activeForeshadowSummaries().size() > 1) {
                narrativeSlice = new NarrativeEpistemicSliceSummary(
                        narrativeSlice.episodeNumber(),
                        narrativeSlice.beatOrder(),
                        narrativeSlice.openingHookType(),
                        narrativeSlice.openingHookDeadlineSec(),
                        narrativeSlice.peakTensionScore(),
                        narrativeSlice.cliffhangerType(),
                        List.of(narrativeSlice.activeForeshadowSummaries().getFirst()),
                        narrativeSlice.characters(),
                        true);
                trimmedSections.add("narrativeEpistemicSlice");
            }
            if (estimateChars(scriptSnippet, activeVariants, sceneRig, handoff,
                    positiveExemplars, negativeAvoidance, directives, unresolvedDefects, recommendedRecipes,
                    narrativeSlice, stageBlockingSummary) > budget
                    && recommendedRecipes.size() > 1) {
                recommendedRecipes = new ArrayList<>(recommendedRecipes.subList(0, 1));
                trimmedSections.add("recommendedRecipes");
            }
            if (estimateChars(scriptSnippet, activeVariants, sceneRig, handoff,
                    positiveExemplars, negativeAvoidance, directives, unresolvedDefects, recommendedRecipes,
                    narrativeSlice, stageBlockingSummary) > budget
                    && !recommendedRecipes.isEmpty()) {
                RecommendedRecipeSummary top = recommendedRecipes.getFirst();
                recommendedRecipes = List.of(new RecommendedRecipeSummary(
                        top.recipeId(), top.title(), top.framingScale(), top.cameraMotion(),
                        top.optimalDurationMinSec(), top.optimalDurationMaxSec(), top.continuityLinkMode(),
                        top.winRateScore(), top.matchScore(),
                        top.negativeGuardTerms().size() > 3
                                ? top.negativeGuardTerms().subList(0, 3) : top.negativeGuardTerms(),
                        Map.of()));
                if (!trimmedSections.contains("recommendedRecipes")) {
                    trimmedSections.add("recommendedRecipes");
                }
            }
            if (estimateChars(scriptSnippet, activeVariants, sceneRig, handoff,
                    positiveExemplars, negativeAvoidance, directives, unresolvedDefects, recommendedRecipes,
                    narrativeSlice, stageBlockingSummary) > budget
                    && positiveExemplars.size() > 2) {
                positiveExemplars = new ArrayList<>(positiveExemplars.subList(0, 2));
                trimmedSections.add("positiveExemplars");
            }
            if (estimateChars(scriptSnippet, activeVariants, sceneRig, handoff,
                    positiveExemplars, negativeAvoidance, directives, unresolvedDefects, recommendedRecipes,
                    narrativeSlice, stageBlockingSummary) > budget
                    && negativeAvoidance.size() > 3) {
                negativeAvoidance = new ArrayList<>(negativeAvoidance.subList(0, 3));
                trimmedSections.add("negativeAvoidanceRules");
            }
            if (estimateChars(scriptSnippet, activeVariants, sceneRig, handoff,
                    positiveExemplars, negativeAvoidance, directives, unresolvedDefects, recommendedRecipes,
                    narrativeSlice, stageBlockingSummary) > budget
                    && unresolvedDefects.size() > 3) {
                unresolvedDefects = new ArrayList<>(unresolvedDefects.subList(0, 3));
                trimmedSections.add("unresolvedDefects");
            }
            if (estimateChars(scriptSnippet, activeVariants, sceneRig, handoff,
                    positiveExemplars, negativeAvoidance, directives, unresolvedDefects, recommendedRecipes,
                    narrativeSlice, stageBlockingSummary) > budget
                    && scriptSnippet.length() > 80) {
                scriptSnippet = scriptSnippet.substring(0, 80) + "...[裁剪]";
                if (!trimmedSections.contains("scriptSnippet")) {
                    trimmedSections.add("scriptSnippet");
                }
            }
            estimatedChars = estimateChars(scriptSnippet, activeVariants, sceneRig, handoff,
                    positiveExemplars, negativeAvoidance, directives, unresolvedDefects, recommendedRecipes,
                    narrativeSlice, stageBlockingSummary);
        }

        return new ContextPackView(
                projectId,
                resolvedEpisodeId,
                episodeNumber,
                resolvedSceneId,
                shotId,
                scriptSnippet,
                activeVariants,
                sceneRig,
                handoff,
                positiveExemplars,
                negativeAvoidance,
                directives,
                unresolvedDefects,
                recommendedRecipes,
                narrativeSlice,
                stageBlockingSummary,
                tokenBudgetChars,
                estimatedChars,
                trimmed,
                trimmedSections);
    }

    public List<CharacterVariantView> resolveEffectiveCharacterVariants(Long projectId, int episodeNumber,
                                                                        int sceneOrder, SceneRigView sceneRig,
                                                                        StoryboardItem shot) {
        List<CharacterVariantView> all = listAllCharacterVariants(projectId);
        if (all.isEmpty()) {
            return List.of();
        }
        Map<Long, List<CharacterVariantView>> byChar = new LinkedHashMap<>();
        for (CharacterVariantView v : all) {
            if (!v.active()) {
                continue;
            }
            byChar.computeIfAbsent(v.characterAssetId(), k -> new ArrayList<>()).add(v);
        }

        Set<Long> targetCharacterIds = new LinkedHashSet<>();
        if (sceneRig != null && sceneRig.characterVariantMap() != null) {
            for (String key : sceneRig.characterVariantMap().keySet()) {
                Long parsed = tryParseLong(key);
                if (parsed != null) {
                    targetCharacterIds.add(parsed);
                }
            }
        }
        if (targetCharacterIds.isEmpty()) {
            targetCharacterIds.addAll(byChar.keySet());
        }

        List<CharacterVariantView> selected = new ArrayList<>();
        for (Long charId : targetCharacterIds) {
            List<CharacterVariantView> candidates = byChar.get(charId);
            if (candidates == null || candidates.isEmpty()) {
                continue;
            }
            String forcedCode = (sceneRig != null && sceneRig.characterVariantMap() != null)
                    ? sceneRig.characterVariantMap().get(String.valueOf(charId)) : null;
            CharacterVariantView matched = null;
            if (forcedCode != null && !forcedCode.isBlank()) {
                for (CharacterVariantView c : candidates) {
                    if (forcedCode.equalsIgnoreCase(c.variantCode())) {
                        matched = c;
                        break;
                    }
                }
            }
            if (matched == null) {
                matched = candidates.stream()
                        .filter(c -> matchesScope(c, episodeNumber, sceneOrder))
                        .min(Comparator.comparingInt(c -> scopeSpan(c)))
                        .orElse(null);
            }
            if (matched == null) {
                matched = candidates.stream()
                        .filter(c -> "default".equalsIgnoreCase(c.variantCode()))
                        .findFirst()
                        .orElse(candidates.getFirst());
            }
            selected.add(matched);
        }
        return selected;
    }

    private NeighborHandoffView resolveNeighborHandoff(Long projectId, Long sceneId, StoryboardItem shot) {
        if (shot == null) {
            return null;
        }
        ShotPlanContinuityLinkEntity incoming = continuityLinkMapper.selectOne(
                Wrappers.<ShotPlanContinuityLinkEntity>lambdaQuery()
                        .eq(ShotPlanContinuityLinkEntity::getProjectId, projectId)
                        .eq(ShotPlanContinuityLinkEntity::getToShotId, shot.getId())
                        .last("LIMIT 1"));
        ShotPlanContinuityLinkEntity outgoing = continuityLinkMapper.selectOne(
                Wrappers.<ShotPlanContinuityLinkEntity>lambdaQuery()
                        .eq(ShotPlanContinuityLinkEntity::getProjectId, projectId)
                        .eq(ShotPlanContinuityLinkEntity::getFromShotId, shot.getId())
                        .last("LIMIT 1"));

        Long prevShotId = incoming != null ? incoming.getFromShotId() : null;
        Long nextShotId = outgoing != null ? outgoing.getToShotId() : null;
        String prevShotNumber = null;
        String nextShotNumber = null;

        if ((prevShotId == null || nextShotId == null) && sceneId != null && storyboardItemMapper != null) {
            List<StoryboardItem> sceneShots = storyboardItemMapper.selectList(
                    Wrappers.<StoryboardItem>lambdaQuery()
                            .eq(StoryboardItem::getStoryboardSceneId, sceneId)
                            .orderByAsc(StoryboardItem::getSortOrder)
                            .orderByAsc(StoryboardItem::getId));
            for (int i = 0; i < sceneShots.size(); i++) {
                if (Objects.equals(sceneShots.get(i).getId(), shot.getId())) {
                    if (prevShotId == null && i > 0) {
                        prevShotId = sceneShots.get(i - 1).getId();
                        prevShotNumber = sceneShots.get(i - 1).getShotNumber();
                    }
                    if (nextShotId == null && i + 1 < sceneShots.size()) {
                        nextShotId = sceneShots.get(i + 1).getId();
                        nextShotNumber = sceneShots.get(i + 1).getShotNumber();
                    }
                    break;
                }
            }
        }
        if (prevShotId != null && prevShotNumber == null && storyboardItemMapper != null) {
            StoryboardItem prev = ownershipValidator != null
                    ? ownershipValidator.findOwnedShot(projectId, prevShotId)
                    : storyboardItemMapper.selectById(prevShotId);
            prevShotNumber = prev == null ? null : prev.getShotNumber();
        }
        if (nextShotId != null && nextShotNumber == null && storyboardItemMapper != null) {
            StoryboardItem next = ownershipValidator != null
                    ? ownershipValidator.findOwnedShot(projectId, nextShotId)
                    : storyboardItemMapper.selectById(nextShotId);
            nextShotNumber = next == null ? null : next.getShotNumber();
        }

        String prevEndFrameState = null;
        if (prevShotId != null) {
            PromptShotSpecEntity prevSpec = promptSpecMapper.selectOne(
                    Wrappers.<PromptShotSpecEntity>lambdaQuery()
                            .eq(PromptShotSpecEntity::getProjectId, projectId)
                            .eq(PromptShotSpecEntity::getShotId, prevShotId)
                            .last("LIMIT 1"));
            if (prevSpec != null) {
                prevEndFrameState = prevSpec.getEndFrameHandoffState();
            }
        }

        return new NeighborHandoffView(
                prevShotId,
                prevShotNumber,
                incoming == null ? null : incoming.getTransitionLinkMode(),
                incoming == null ? null : incoming.getTailFrameMediaId(),
                prevEndFrameState,
                incoming == null ? null : incoming.getEyelineDirection(),
                incoming == null || incoming.getAudioLeadLagMs() == null ? 0 : incoming.getAudioLeadLagMs(),
                nextShotId,
                nextShotNumber,
                outgoing == null ? null : outgoing.getTransitionLinkMode());
    }

    private List<DefectSummaryItem> collectUnresolvedDefects(Long projectId, Long sceneId, Long shotId) {
        List<DefectSummaryItem> defects = new ArrayList<>();
        String targetKind = shotId != null ? TargetKinds.SHOT : (sceneId != null ? TargetKinds.STORYBOARD_SCENE : null);
        Long targetId = shotId != null ? shotId : sceneId;
        if (targetKind != null && targetId != null) {
            var gov = governanceService.getSnapshot(projectId, targetKind, targetId);
            if ("REJECTED".equals(gov.state()) || "PRECHECK_FAILED".equals(gov.state()) || "DIRTY".equals(gov.state())) {
                defects.add(new DefectSummaryItem(
                        "GOVERNANCE",
                        gov.state(),
                        gov.lastDefectTags(),
                        gov.lastReviewNote() != null ? gov.lastReviewNote() : gov.dirtyReason(),
                        gov.updateTime()));
            }
            List<TargetReviewEventEntity> recentEvents = reviewEventMapper.selectList(
                    Wrappers.<TargetReviewEventEntity>lambdaQuery()
                            .eq(TargetReviewEventEntity::getProjectId, projectId)
                            .eq(TargetReviewEventEntity::getTargetKind, targetKind)
                            .eq(TargetReviewEventEntity::getTargetId, targetId)
                            .in(TargetReviewEventEntity::getDecision, List.of("REJECTED", "PRECHECK_FAILED"))
                            .orderByDesc(TargetReviewEventEntity::getCreateTime)
                            .last("LIMIT 3"));
            for (TargetReviewEventEntity ev : recentEvents) {
                List<String> tags = ev.getDefectTagsJson() == null ? List.of()
                        : json.read(ev.getDefectTagsJson(), STRING_LIST);
                defects.add(new DefectSummaryItem("REVIEW_EVENT", ev.getDecision(), tags, ev.getNote(), ev.getCreateTime()));
            }
            List<VlmCriticReportEntity> criticFailures = criticReportMapper.selectList(
                    Wrappers.<VlmCriticReportEntity>lambdaQuery()
                            .eq(VlmCriticReportEntity::getProjectId, projectId)
                            .eq(VlmCriticReportEntity::getTargetKind, targetKind)
                            .eq(VlmCriticReportEntity::getTargetId, targetId)
                            .ne(VlmCriticReportEntity::getVerdict, "PASS")
                            .orderByDesc(VlmCriticReportEntity::getCreateTime)
                            .last("LIMIT 3"));
            for (VlmCriticReportEntity cr : criticFailures) {
                List<String> dims = cr.getViolatedDimensionsJson() == null ? List.of()
                        : json.read(cr.getViolatedDimensionsJson(), STRING_LIST);
                defects.add(new DefectSummaryItem("VLM_CRITIC", cr.getVerdict(), dims, cr.getSummary(), cr.getCreateTime()));
            }
        }
        return defects;
    }

    private String buildScriptSnippet(Long projectId, StoryboardEpisode sbEpisode, StoryboardScene sbScene,
                                      StoryboardItem shot, Long episodeId, Long sceneId) {
        Script projectScript = scriptMapper == null ? null : scriptMapper.selectOne(
                Wrappers.<Script>lambdaQuery()
                        .eq(Script::getProjectId, projectId)
                        .last("LIMIT 1"));
        Long projectScriptId = projectScript == null ? null : projectScript.getId();

        StringBuilder sb = new StringBuilder();
        if (sbEpisode != null) {
            sb.append("【第").append(sbEpisode.getEpisodeNumber()).append("集】")
                    .append(sbEpisode.getTitle() == null ? "" : sbEpisode.getTitle()).append("\n");
            if (sbEpisode.getSynopsis() != null && !sbEpisode.getSynopsis().isBlank()) {
                sb.append(sbEpisode.getSynopsis().trim()).append("\n");
            }
            if (sbEpisode.getScriptEpisodeId() != null && scriptEpisodeMapper != null && projectScriptId != null) {
                ScriptEpisode sEp = scriptEpisodeMapper.selectById(sbEpisode.getScriptEpisodeId());
                if (sEp != null && Objects.equals(projectScriptId, sEp.getScriptId())
                        && sEp.getSynopsis() != null && !sEp.getSynopsis().isBlank()) {
                    sb.append("剧本分集梗概：").append(sEp.getSynopsis().trim()).append("\n");
                }
            }
        }
        if (sbScene != null) {
            sb.append("【场次 ").append(sbScene.getSceneNumber() == null ? sbScene.getId() : sbScene.getSceneNumber())
                    .append("】").append(sbScene.getSceneHeading() == null ? "" : sbScene.getSceneHeading()).append("\n");
            if (scriptSceneMapper != null && projectScriptId != null && sbScene.getSceneNumber() != null) {
                ScriptSceneItem matchedScriptScene = scriptSceneMapper.selectOne(
                        Wrappers.<ScriptSceneItem>lambdaQuery()
                                .eq(ScriptSceneItem::getScriptId, projectScriptId)
                                .eq(ScriptSceneItem::getSceneNumber, sbScene.getSceneNumber())
                                .last("LIMIT 1"));
                if (matchedScriptScene != null) {
                    if (matchedScriptScene.getSceneDescription() != null) {
                        sb.append(matchedScriptScene.getSceneDescription().trim()).append("\n");
                    }
                    if (matchedScriptScene.getDialogues() != null) {
                        sb.append("场次对白：").append(matchedScriptScene.getDialogues().trim()).append("\n");
                    }
                }
            }
        } else if (sceneId != null && scriptSceneMapper != null && projectScriptId != null) {
            ScriptSceneItem sScene = ownershipValidator != null
                    ? ownershipValidator.findOwnedScriptScene(projectId, sceneId)
                    : scriptSceneMapper.selectById(sceneId);
            if (sScene != null && Objects.equals(projectScriptId, sScene.getScriptId())) {
                sb.append("【剧本场次 ").append(sScene.getSceneNumber()).append("】")
                        .append(sScene.getSceneHeading() == null ? "" : sScene.getSceneHeading()).append("\n");
                if (sScene.getSceneDescription() != null) {
                    sb.append(sScene.getSceneDescription().trim()).append("\n");
                }
            }
        } else if (episodeId != null && scriptEpisodeMapper != null && projectScriptId != null) {
            ScriptEpisode sEp = ownershipValidator != null
                    ? ownershipValidator.findOwnedScriptEpisode(projectId, episodeId)
                    : scriptEpisodeMapper.selectById(episodeId);
            if (sEp != null && Objects.equals(projectScriptId, sEp.getScriptId())) {
                sb.append("【剧本第").append(sEp.getEpisodeNumber()).append("集】")
                        .append(sEp.getTitle() == null ? "" : sEp.getTitle()).append("\n");
                if (sEp.getSynopsis() != null) {
                    sb.append(sEp.getSynopsis().trim()).append("\n");
                }
            }
        }
        if (shot != null) {
            sb.append("【当前分镜 ").append(shot.getShotNumber() == null ? "#" + shot.getId() : shot.getShotNumber())
                    .append("】画面：").append(shot.getContent() == null ? "" : shot.getContent().trim());
            if (shot.getDialogue() != null && !shot.getDialogue().isBlank()) {
                sb.append("；台词：").append(shot.getDialogue().trim());
            }
            if (shot.getDuration() != null) {
                sb.append("；规划时长：").append(shot.getDuration()).append("s");
            }
        }
        return sb.toString().trim();
    }

    private int resolveEpisodeNumber(StoryboardEpisode sbEpisode, Long sceneId, Long projectId) {
        if (sbEpisode != null && sbEpisode.getEpisodeNumber() != null) {
            return sbEpisode.getEpisodeNumber();
        }
        SceneRigView rig = getSceneRig(projectId, sceneId);
        if (rig != null) {
            return rig.episodeNumber();
        }
        return 1;
    }

    private int resolveSceneOrder(StoryboardScene sbScene) {
        if (sbScene == null) {
            return 1;
        }
        if (sbScene.getSceneNumber() != null && sbScene.getSceneNumber().contains("-")) {
            String[] parts = sbScene.getSceneNumber().split("-", 2);
            Long parsed = tryParseLong(parts[1].replaceAll("[^0-9]", ""));
            if (parsed != null && parsed > 0) {
                return parsed.intValue();
            }
        }
        return sbScene.getSortOrder() == null ? 1 : sbScene.getSortOrder() + 1;
    }

    private boolean matchesScope(CharacterVariantView v, int episodeNumber, int sceneNumber) {
        return compareScope(episodeNumber, sceneNumber, v.fromEpisode(), v.fromScene()) >= 0
                && compareScope(episodeNumber, sceneNumber, v.toEpisode(), v.toScene()) <= 0;
    }

    private int compareScope(int epA, int scA, int epB, int scB) {
        if (epA != epB) {
            return Integer.compare(epA, epB);
        }
        return Integer.compare(scA, scB);
    }

    private int scopeSpan(CharacterVariantView v) {
        return (v.toEpisode() - v.fromEpisode()) * 10000 + (v.toScene() - v.fromScene());
    }

    private List<RecommendedRecipeSummary> collectRecommendedRecipes(Long projectId,
                                                                     StoryboardScene sbScene,
                                                                     SceneRigView sceneRig,
                                                                     StoryboardItem shot) {
        if (recipeFlywheelService == null) {
            return List.of();
        }
        String sceneCategory = null;
        if (sbScene != null && sbScene.getSceneHeading() != null && !sbScene.getSceneHeading().isBlank()) {
            sceneCategory = sbScene.getSceneHeading().trim();
        } else if (sceneRig != null && sceneRig.sceneCode() != null && !sceneRig.sceneCode().isBlank()) {
            sceneCategory = sceneRig.sceneCode().trim();
        }
        String framing = shot == null ? null : trimToNull(shot.getShotType());
        String camera = shot == null ? null : trimToNull(shot.getCameraMovement());
        BigDecimal targetDuration = shot == null ? null : shot.getDuration();

        List<ShotRecipeFlywheelService.ShotRecipeView> hits = recipeFlywheelService.recommendRecipes(
                projectId,
                new ShotRecipeFlywheelService.RecommendRecipeRequest(
                        null, sceneCategory, framing, camera, targetDuration, true, 3));
        if (hits == null || hits.isEmpty()) {
            return List.of();
        }
        List<RecommendedRecipeSummary> summaries = new ArrayList<>(hits.size());
        for (var recipe : hits) {
            Map<String, String> compactSkeleton = new LinkedHashMap<>();
            if (recipe.promptSlotSkeleton() != null) {
                for (Map.Entry<String, Object> entry : recipe.promptSlotSkeleton().entrySet()) {
                    if (entry.getValue() == null) {
                        continue;
                    }
                    String text = String.valueOf(entry.getValue()).trim();
                    if (!text.isBlank()) {
                        compactSkeleton.put(entry.getKey(),
                                text.length() > 64 ? text.substring(0, 64) + "..." : text);
                    }
                }
            }
            summaries.add(new RecommendedRecipeSummary(
                    recipe.id(),
                    recipe.title(),
                    recipe.framingScale(),
                    recipe.cameraMotion(),
                    recipe.optimalDurationMinSec(),
                    recipe.optimalDurationMaxSec(),
                    recipe.continuityLinkMode(),
                    recipe.winRateScore(),
                    recipe.matchScore(),
                    recipe.negativeGuardTerms() == null ? List.of() : recipe.negativeGuardTerms(),
                    compactSkeleton));
        }
        return summaries;
    }

    private NarrativeEpistemicSliceSummary collectNarrativeEpistemicSlice(Long projectId,
                                                                          int episodeNumber,
                                                                          List<CharacterVariantView> activeVariants,
                                                                          Integer tokenBudgetChars) {
        NarrativeBeatEpistemicService narrativeService = narrativeServiceProvider == null
                ? null : narrativeServiceProvider.getIfAvailable();
        if (narrativeService == null) {
            return null;
        }
        List<Long> charAssetIds = activeVariants.stream()
                .map(CharacterVariantView::characterAssetId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        int sliceBudget = tokenBudgetChars == null ? 1600 : Math.max(300, Math.min(1600, tokenBudgetChars / 3));
        var slice = narrativeService.getNarrativeContextSlice(projectId, episodeNumber, 1, charAssetIds, sliceBudget);
        var contract = narrativeService.getEpisodeContract(projectId, episodeNumber);
        int peakTension = narrativeService.getEpisodePeakTension(projectId, episodeNumber);
        if (contract == null && peakTension == 0
                && slice.characters().isEmpty() && slice.activeForeshadowSummaries().isEmpty()) {
            return null;
        }
        return new NarrativeEpistemicSliceSummary(
                episodeNumber,
                slice.beatOrder(),
                contract == null ? null : contract.openingHookType(),
                contract == null ? null : contract.openingHookDeadlineSec(),
                peakTension,
                contract == null ? null : contract.cliffhangerType(),
                slice.activeForeshadowSummaries(),
                slice.characters(),
                slice.truncated());
    }

    private StageBlockingSummary collectStageBlockingSummary(Long projectId, Long shotId) {
        if (shotId == null || shotId <= 0) {
            return null;
        }
        SpatialStageBlockingService blockingService = stageBlockingServiceProvider == null
                ? null : stageBlockingServiceProvider.getIfAvailable();
        if (blockingService == null) {
            return null;
        }
        var detail = blockingService.getBlockingDetail(projectId, shotId);
        if (detail == null || detail.plan() == null) {
            return null;
        }
        var plan = detail.plan();
        var anchor = detail.anchorPair();
        List<String> positions = new ArrayList<>();
        if (plan.projection() != null && plan.projection().actors() != null) {
            for (var actor : plan.projection().actors()) {
                positions.add(actor.label() + ":" + actor.screenSlot()
                        + "(" + actor.gazeDirection() + ",hand=" + actor.heldPropHand()
                        + "/" + actor.propScreenSide() + ")");
            }
        }
        return new StageBlockingSummary(
                plan.id(),
                plan.sceneId(),
                plan.shotId(),
                plan.geometricPassed(),
                plan.projection() == null ? null : plan.projection().primaryAxisSideSigned(),
                plan.camera() == null ? null : plan.camera().rigPreset(),
                plan.camera() == null ? null : plan.camera().elevation(),
                plan.projection() == null ? null : plan.projection().compiledFramingAxisClause(),
                plan.projection() == null ? null : plan.projection().handednessGuardClause(),
                anchor == null ? null : anchor.firstKeyframeMediaId(),
                anchor == null ? null : anchor.lastKeyframeMediaId(),
                anchor == null ? null : anchor.stageGuideMediaId(),
                positions);
    }

    private int estimateChars(String scriptSnippet,
                              List<CharacterVariantView> variants,
                              SceneRigView sceneRig,
                              NeighborHandoffView handoff,
                              List<String> exemplars,
                              List<String> avoidance,
                              List<String> directives,
                              List<DefectSummaryItem> defects,
                              List<RecommendedRecipeSummary> recommendedRecipes,
                              NarrativeEpistemicSliceSummary narrativeSlice,
                              StageBlockingSummary stageBlockingSummary) {
        int total = scriptSnippet == null ? 0 : scriptSnippet.length();
        for (CharacterVariantView v : variants) {
            total += safeLen(v.variantCode()) + safeLen(v.appearanceTraits()) + safeLen(v.costumeDamageTraits());
        }
        if (sceneRig != null) {
            total += safeLen(sceneRig.lightingDirection()) + safeLen(sceneRig.colorTempTag())
                    + safeLen(sceneRig.axis180Rule()) + safeLen(sceneRig.spatialNotes());
        }
        if (handoff != null) {
            total += safeLen(handoff.previousEndFrameState()) + safeLen(handoff.eyelineDirection());
        }
        for (String item : exemplars) {
            total += safeLen(item);
        }
        for (String item : avoidance) {
            total += safeLen(item);
        }
        for (String item : directives) {
            total += safeLen(item);
        }
        for (DefectSummaryItem d : defects) {
            total += safeLen(d.note()) + 24;
        }
        if (recommendedRecipes != null) {
            for (RecommendedRecipeSummary r : recommendedRecipes) {
                total += safeLen(r.title()) + safeLen(r.framingScale()) + safeLen(r.cameraMotion())
                        + safeLen(r.continuityLinkMode()) + 32;
                for (String guard : r.negativeGuardTerms()) {
                    total += safeLen(guard);
                }
                for (String val : r.promptSkeletonSummary().values()) {
                    total += safeLen(val);
                }
            }
        }
        if (narrativeSlice != null) {
            total += safeLen(narrativeSlice.openingHookType()) + safeLen(narrativeSlice.cliffhangerType()) + 32;
            for (String fs : narrativeSlice.activeForeshadowSummaries()) {
                total += safeLen(fs);
            }
            for (var ch : narrativeSlice.characters()) {
                total += safeLen(ch.characterName()) + 16;
                for (var fact : ch.knownFacts()) {
                    total += safeLen(fact.factCode()) + safeLen(fact.statement());
                }
                for (var secret : ch.forbiddenSecretFacts()) {
                    total += safeLen(secret.factCode()) + safeLen(secret.statement());
                }
            }
        }
        if (stageBlockingSummary != null) {
            total += safeLen(stageBlockingSummary.compiledFramingAxisClause())
                    + safeLen(stageBlockingSummary.handednessGuardClause()) + 40;
            for (String pos : stageBlockingSummary.actorScreenPositions()) {
                total += safeLen(pos);
            }
        }
        return total;
    }

    private void verifyAssetInProject(Long projectId, Long assetId, String label) {
        if (assetMapper == null) {
            return;
        }
        Asset asset = assetMapper.selectById(assetId);
        if (asset == null) {
            throw SupervisionException.notFound(label + " #" + assetId + " 不存在");
        }
        if (!projectId.equals(asset.getProjectId())) {
            throw new SupervisionException(403, "ACCESS_DENIED",
                    label + " #" + assetId + " 不属于当前项目，禁止跨项目引用",
                    Map.of("targetKind", TargetKinds.ASSET, "targetId", String.valueOf(assetId),
                            "projectId", String.valueOf(projectId)));
        }
    }

    private CharacterVariantView toVariantView(BibleCharacterVariantEntity e) {
        String characterName = null;
        if (assetMapper != null && e.getCharacterAssetId() != null) {
            Asset asset = assetMapper.selectById(e.getCharacterAssetId());
            if (asset != null) {
                characterName = asset.getName();
            }
        }
        List<String> mediaIds = (e.getReferenceMediaIdsJson() == null || e.getReferenceMediaIdsJson().isBlank())
                ? List.of() : json.read(e.getReferenceMediaIdsJson(), STRING_LIST);
        List<Long> propIds = (e.getPropAssetIdsJson() == null || e.getPropAssetIdsJson().isBlank())
                ? List.of() : json.read(e.getPropAssetIdsJson(), LONG_LIST);
        return new CharacterVariantView(
                e.getId(),
                e.getProjectId(),
                e.getCharacterAssetId(),
                characterName,
                e.getVariantCode(),
                e.getVariantName(),
                e.getFromEpisode() == null ? 1 : e.getFromEpisode(),
                e.getFromScene() == null ? 1 : e.getFromScene(),
                e.getToEpisode() == null ? 9999 : e.getToEpisode(),
                e.getToScene() == null ? 9999 : e.getToScene(),
                e.getAppearanceTraits(),
                e.getCostumeDamageTraits(),
                new ArrayList<>(mediaIds),
                new ArrayList<>(propIds),
                e.getNotes(),
                e.getVersion() == null ? 0 : e.getVersion(),
                e.getActive() == null || e.getActive() == 1,
                e.getUpdateTime());
    }

    private SceneRigView toSceneRigView(BibleSceneRigEntity e) {
        Map<String, String> variantMap = (e.getCharacterVariantMapJson() == null || e.getCharacterVariantMapJson().isBlank())
                ? Map.of() : json.read(e.getCharacterVariantMapJson(), STRING_MAP);
        List<Long> propIds = (e.getPresentPropAssetIdsJson() == null || e.getPresentPropAssetIdsJson().isBlank())
                ? List.of() : json.read(e.getPresentPropAssetIdsJson(), LONG_LIST);
        return new SceneRigView(
                e.getId(),
                e.getProjectId(),
                e.getEpisodeNumber() == null ? 1 : e.getEpisodeNumber(),
                e.getSceneId(),
                e.getSceneCode(),
                e.getEstablishingMasterMediaId(),
                e.getLightingDirection(),
                e.getColorTempTag(),
                e.getAxis180Rule(),
                e.getTimeWeatherTag(),
                new LinkedHashMap<>(variantMap),
                new ArrayList<>(propIds),
                e.getSpatialNotes(),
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

    private List<Long> sanitizeIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        Set<Long> set = new LinkedHashSet<>();
        for (Long id : ids) {
            if (id != null && id > 0) {
                set.add(id);
            }
        }
        return new ArrayList<>(set);
    }

    private Long tryParseLong(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private int safeLen(String text) {
        return text == null ? 0 : text.length();
    }
}

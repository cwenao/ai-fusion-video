package com.stonewu.fusion.service.supervision;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.asset.AssetItem;
import com.stonewu.fusion.entity.script.Script;
import com.stonewu.fusion.entity.script.ScriptSceneItem;
import com.stonewu.fusion.entity.storyboard.Storyboard;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.storyboard.StoryboardScene;
import com.stonewu.fusion.entity.supervision.TargetGovernanceEntity;
import com.stonewu.fusion.entity.supervision.TargetLineageEntity;
import com.stonewu.fusion.entity.supervision.TargetReviewEventEntity;
import com.stonewu.fusion.mapper.asset.AssetItemMapper;
import com.stonewu.fusion.mapper.asset.AssetMapper;
import com.stonewu.fusion.mapper.script.ScriptMapper;
import com.stonewu.fusion.mapper.script.ScriptSceneItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardSceneMapper;
import com.stonewu.fusion.mapper.supervision.TargetGovernanceMapper;
import com.stonewu.fusion.mapper.supervision.TargetLineageMapper;
import com.stonewu.fusion.mapper.supervision.TargetReviewEventMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
import com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService;
import com.stonewu.fusion.service.supervision.phase3b.SeasonBatchDagAndCircuitBreakerService;
import com.stonewu.fusion.service.supervision.TargetGovernanceService.TargetKey;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Map;
import java.util.Queue;
import java.util.Set;

/**
 * 能力四：全链路血缘依赖图（Script/Scene -> Asset -> AssetItem -> Storyboard Shot -> Video）、
 * 级联标脏传播（仅影响受波及下游，未波及的已锁镜头保持锁定）与最小重跑清单输出。
 */
@Service
public class ImpactLineageService {
    @Autowired
    private ReshootFreezeRegistry freezes;
    private static final TypeReference<List<Long>> LONG_LIST = new TypeReference<>() {
    };

    private final TargetLineageMapper lineageMapper;
    private final TargetGovernanceMapper governanceMapper;
    private final TargetGovernanceService governanceService;
    private final TargetReviewEventMapper reviewEventMapper;
    private final MediaPrecheckService precheckService;
    private final ScriptMapper scriptMapper;
    private final ScriptSceneItemMapper scriptSceneMapper;
    private final AssetMapper assetMapper;
    private final AssetItemMapper assetItemMapper;
    private final StoryboardMapper storyboardMapper;
    private final StoryboardSceneMapper storyboardSceneMapper;
    private final StoryboardItemMapper storyboardItemMapper;
    private final CanvasJson json;
    private final ReactiveEventOutboxService eventOutboxService;
    private final ObjectProvider<SeasonBatchDagAndCircuitBreakerService> seasonDagServiceProvider;

    @Autowired
    public ImpactLineageService(
            TargetLineageMapper lineageMapper,
            TargetGovernanceMapper governanceMapper,
            TargetGovernanceService governanceService,
            TargetReviewEventMapper reviewEventMapper,
            MediaPrecheckService precheckService,
            ScriptMapper scriptMapper,
            ScriptSceneItemMapper scriptSceneMapper,
            AssetMapper assetMapper,
            AssetItemMapper assetItemMapper,
            StoryboardMapper storyboardMapper,
            StoryboardSceneMapper storyboardSceneMapper,
            StoryboardItemMapper storyboardItemMapper,
            CanvasJson json,
            ObjectProvider<ReactiveEventOutboxService> eventOutboxProvider,
            ObjectProvider<SeasonBatchDagAndCircuitBreakerService> seasonDagServiceProvider) {
        this.lineageMapper = lineageMapper;
        this.governanceMapper = governanceMapper;
        this.governanceService = governanceService;
        this.reviewEventMapper = reviewEventMapper;
        this.precheckService = precheckService;
        this.scriptMapper = scriptMapper;
        this.scriptSceneMapper = scriptSceneMapper;
        this.assetMapper = assetMapper;
        this.assetItemMapper = assetItemMapper;
        this.storyboardMapper = storyboardMapper;
        this.storyboardSceneMapper = storyboardSceneMapper;
        this.storyboardItemMapper = storyboardItemMapper;
        this.json = json;
        this.eventOutboxService = eventOutboxProvider == null ? null : eventOutboxProvider.getIfAvailable();
        this.seasonDagServiceProvider = seasonDagServiceProvider;
    }

    public ImpactLineageService(
            TargetLineageMapper lineageMapper,
            TargetGovernanceMapper governanceMapper,
            TargetGovernanceService governanceService,
            TargetReviewEventMapper reviewEventMapper,
            MediaPrecheckService precheckService,
            ScriptMapper scriptMapper,
            ScriptSceneItemMapper scriptSceneMapper,
            AssetMapper assetMapper,
            AssetItemMapper assetItemMapper,
            StoryboardMapper storyboardMapper,
            StoryboardSceneMapper storyboardSceneMapper,
            StoryboardItemMapper storyboardItemMapper,
            CanvasJson json,
            ObjectProvider<ReactiveEventOutboxService> eventOutboxProvider) {
        this(lineageMapper, governanceMapper, governanceService, reviewEventMapper, precheckService,
                scriptMapper, scriptSceneMapper, assetMapper, assetItemMapper, storyboardMapper,
                storyboardSceneMapper, storyboardItemMapper, json, eventOutboxProvider, null);
    }

    public record NodeKey(String kind, Long id) {
    }

    public record ImpactReport(
            Long projectId,
            String sourceKind,
            Long sourceId,
            String reason,
            List<TargetGovernanceService.GovernanceSnapshot> markedDirtyTargets) {
    }

    public record RerunManifestItem(
            String targetKind,
            Long targetId,
            String state,
            int version,
            List<String> defectTags,
            String reviewNote,
            String timecode,
            String dirtyReason,
            String dirtySourceKind,
            Long dirtySourceId,
            int consecutiveReworks,
            MediaPrecheckService.PrecheckReport latestPrecheck) {
    }

    public record MinimalRerunManifest(
            Long projectId,
            int totalRerunTargets,
            Map<String, Integer> countByState,
            List<RerunManifestItem> items) {
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public TargetLineageEntity addEdge(Long projectId, String upstreamKind, Long upstreamId,
                                       String downstreamKind, Long downstreamId, String relationType) {
        String uKind = TargetKinds.normalize(upstreamKind);
        String dKind = TargetKinds.normalize(downstreamKind);
        String rel = (relationType == null || relationType.isBlank()) ? "DEPENDS_ON" : relationType.trim().toUpperCase();
        TargetLineageEntity existing = lineageMapper.selectOne(Wrappers.<TargetLineageEntity>lambdaQuery()
                .eq(TargetLineageEntity::getProjectId, projectId)
                .eq(TargetLineageEntity::getUpstreamKind, uKind)
                .eq(TargetLineageEntity::getUpstreamId, upstreamId)
                .eq(TargetLineageEntity::getDownstreamKind, dKind)
                .eq(TargetLineageEntity::getDownstreamId, downstreamId)
                .eq(TargetLineageEntity::getRelationType, rel));
        if (existing != null) {
            return existing;
        }
        TargetLineageEntity created = TargetLineageEntity.builder()
                .projectId(projectId)
                .upstreamKind(uKind)
                .upstreamId(upstreamId)
                .downstreamKind(dKind)
                .downstreamId(downstreamId)
                .relationType(rel)
                .createTime(LocalDateTime.now())
                .build();
        try {
            lineageMapper.insert(created);
            return created;
        } catch (DuplicateKeyException duplicate) {
            return lineageMapper.selectOne(Wrappers.<TargetLineageEntity>lambdaQuery()
                    .eq(TargetLineageEntity::getProjectId, projectId)
                    .eq(TargetLineageEntity::getUpstreamKind, uKind)
                    .eq(TargetLineageEntity::getUpstreamId, upstreamId)
                    .eq(TargetLineageEntity::getDownstreamKind, dKind)
                    .eq(TargetLineageEntity::getDownstreamId, downstreamId)
                    .eq(TargetLineageEntity::getRelationType, rel));
        }
    }

    /**
     * 从项目当前的真实业务数据（剧本场次、主资产/子资产、分镜场次、镜头）自动同步全链路血缘边。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public List<TargetLineageEntity> syncFromProject(Long projectId) {
        Script script = scriptMapper.selectOne(
                Wrappers.<Script>lambdaQuery().eq(Script::getProjectId, projectId).last("LIMIT 1"));
        List<ScriptSceneItem> scriptScenes = script == null ? List.of() : scriptSceneMapper.selectList(
                Wrappers.<ScriptSceneItem>lambdaQuery().eq(ScriptSceneItem::getScriptId, script.getId()));

        List<Asset> assets = assetMapper.selectList(
                Wrappers.<Asset>lambdaQuery().eq(Asset::getProjectId, projectId));
        List<Long> assetIds = assets.stream().map(Asset::getId).toList();
        List<AssetItem> assetItems = assetIds.isEmpty() ? List.of() : assetItemMapper.selectList(
                Wrappers.<AssetItem>lambdaQuery().in(AssetItem::getAssetId, assetIds));

        // 1. Asset -> AssetItem
        for (AssetItem item : assetItems) {
            addEdge(projectId, TargetKinds.ASSET, item.getAssetId(), TargetKinds.ASSET_ITEM, item.getId(),
                    "ASSET_TO_ITEM");
        }

        // 2. ScriptScene -> Asset
        Map<String, Long> scriptSceneByNumber = new HashMap<>();
        Map<String, Long> scriptSceneByHeading = new HashMap<>();
        for (ScriptSceneItem sc : scriptScenes) {
            if (sc.getSceneNumber() != null && !sc.getSceneNumber().isBlank()) {
                scriptSceneByNumber.put(sc.getSceneNumber().trim(), sc.getId());
            }
            if (sc.getSceneHeading() != null && !sc.getSceneHeading().isBlank()) {
                scriptSceneByHeading.put(sc.getSceneHeading().trim(), sc.getId());
            }
            if (sc.getSceneAssetId() != null) {
                addEdge(projectId, TargetKinds.SCRIPT_SCENE, sc.getId(), TargetKinds.ASSET, sc.getSceneAssetId(),
                        "SCENE_TO_ASSET");
            }
            for (Long ref : parseIds(sc.getCharacterAssetIds())) {
                addEdge(projectId, TargetKinds.SCRIPT_SCENE, sc.getId(), TargetKinds.ASSET, ref, "SCENE_TO_ASSET");
            }
            for (Long ref : parseIds(sc.getPropAssetIds())) {
                addEdge(projectId, TargetKinds.SCRIPT_SCENE, sc.getId(), TargetKinds.ASSET, ref, "SCENE_TO_ASSET");
            }
        }

        // 3. ScriptScene -> StoryboardScene -> Shot, AssetItem -> Shot
        Storyboard storyboard = storyboardMapper.selectOne(
                Wrappers.<Storyboard>lambdaQuery().eq(Storyboard::getProjectId, projectId).last("LIMIT 1"));
        if (storyboard != null) {
            List<StoryboardScene> boardScenes = storyboardSceneMapper.selectList(
                    Wrappers.<StoryboardScene>lambdaQuery().eq(StoryboardScene::getStoryboardId, storyboard.getId()));
            Map<Long, Long> boardSceneToScriptScene = new HashMap<>();
            for (StoryboardScene bs : boardScenes) {
                Long matchedScriptScene = null;
                if (bs.getSceneNumber() != null && scriptSceneByNumber.containsKey(bs.getSceneNumber().trim())) {
                    matchedScriptScene = scriptSceneByNumber.get(bs.getSceneNumber().trim());
                } else if (bs.getSceneHeading() != null && scriptSceneByHeading.containsKey(bs.getSceneHeading().trim())) {
                    matchedScriptScene = scriptSceneByHeading.get(bs.getSceneHeading().trim());
                }
                if (matchedScriptScene != null) {
                    boardSceneToScriptScene.put(bs.getId(), matchedScriptScene);
                    addEdge(projectId, TargetKinds.SCRIPT_SCENE, matchedScriptScene,
                            TargetKinds.STORYBOARD_SCENE, bs.getId(), "SCRIPT_TO_BOARD_SCENE");
                }
            }

            List<StoryboardItem> shots = storyboardItemMapper.selectList(
                    Wrappers.<StoryboardItem>lambdaQuery().eq(StoryboardItem::getStoryboardId, storyboard.getId()));
            for (StoryboardItem shot : shots) {
                if (shot.getStoryboardSceneId() != null) {
                    addEdge(projectId, TargetKinds.STORYBOARD_SCENE, shot.getStoryboardSceneId(),
                            TargetKinds.SHOT, shot.getId(), "BOARD_SCENE_TO_SHOT");
                    Long scriptSceneId = boardSceneToScriptScene.get(shot.getStoryboardSceneId());
                    if (scriptSceneId != null) {
                        addEdge(projectId, TargetKinds.SCRIPT_SCENE, scriptSceneId,
                                TargetKinds.SHOT, shot.getId(), "SCENE_TO_SHOT");
                    }
                }
                if (shot.getSceneAssetItemId() != null) {
                    addEdge(projectId, TargetKinds.ASSET_ITEM, shot.getSceneAssetItemId(),
                            TargetKinds.SHOT, shot.getId(), "ASSET_TO_SHOT");
                }
                for (Long ref : parseIds(shot.getCharacterIds())) {
                    addEdge(projectId, TargetKinds.ASSET_ITEM, ref, TargetKinds.SHOT, shot.getId(), "ASSET_TO_SHOT");
                }
                for (Long ref : parseIds(shot.getPropIds())) {
                    addEdge(projectId, TargetKinds.ASSET_ITEM, ref, TargetKinds.SHOT, shot.getId(), "ASSET_TO_SHOT");
                }
            }
        }
        return listEdges(projectId);
    }

    public List<TargetLineageEntity> listEdges(Long projectId) {
        return lineageMapper.selectList(Wrappers.<TargetLineageEntity>lambdaQuery()
                .eq(TargetLineageEntity::getProjectId, projectId)
                .orderByAsc(TargetLineageEntity::getId));
    }

    List<StoryboardItem> affectedShots(long project, String kind, long id) {
        var all = storyboardItemMapper.projectShots(project);
        if ("global".equals(kind) && project == id) {
            return all;
        }
        var linked = new HashSet<>(downstream(project, kind, id));
        var cast = new HashSet<Long>();
        if (TargetKinds.ASSET.equals(kind)) {
            assetItemMapper.selectList(Wrappers.<AssetItem>lambdaQuery().eq(AssetItem::getAssetId, id))
                    .forEach(item -> cast.add(item.getId()));
        } else if (TargetKinds.ASSET_ITEM.equals(kind)) {
            cast.add(id);
        }
        return all.stream().filter(shot -> linked.contains(new NodeKey(TargetKinds.SHOT, shot.getId()))
                || TargetKinds.STORYBOARD_SCENE.equals(kind) && Objects.equals(id, shot.getStoryboardSceneId())
                || TargetKinds.STORYBOARD_EPISODE.equals(kind) && Objects.equals(id, shot.getStoryboardEpisodeId())
                || TargetKinds.STORYBOARD.equals(kind) && Objects.equals(id, shot.getStoryboardId())
                || TargetKinds.SHOT.equals(kind) && id == shot.getId()
                || cast.contains(shot.getSceneAssetItemId()) || parseIds(shot.getCharacterIds()).stream().anyMatch(cast::contains)
                || parseIds(shot.getPropIds()).stream().anyMatch(cast::contains)).toList();
    }

    List<NodeKey> downstream(Long projectId, String normalizedSource, Long sourceId) {
        List<TargetLineageEntity> allEdges = listEdges(projectId);
        Map<NodeKey, List<NodeKey>> adjacency = new HashMap<>();
        for (TargetLineageEntity edge : allEdges) {
            NodeKey from = new NodeKey(edge.getUpstreamKind(), edge.getUpstreamId());
            NodeKey to = new NodeKey(edge.getDownstreamKind(), edge.getDownstreamId());
            adjacency.computeIfAbsent(from, ignored -> new ArrayList<>()).add(to);
        }

        NodeKey origin = new NodeKey(normalizedSource, sourceId);
        Set<NodeKey> visited = new HashSet<>();
        visited.add(origin);
        Queue<NodeKey> queue = new ArrayDeque<>();
        queue.add(origin);

        List<NodeKey> reachable = new ArrayList<>();
        while (!queue.isEmpty()) {
            NodeKey current = queue.poll();
            for (NodeKey next : adjacency.getOrDefault(current, List.of())) {
                if (visited.add(next)) {
                    queue.add(next);
                    reachable.add(next);
                }
            }
        }
        return reachable;
    }

    /**
     * 沿血缘图向下游级联标脏：
     * 仅标记从 (sourceKind, sourceId) 可达的下游节点为 DIRTY，未受波及的已锁定镜头绝对不受影响。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public ImpactReport propagateDirty(Long projectId, String sourceKind, Long sourceId, String reason, Long actorId) {
        return propagateDirty(projectId, sourceKind, sourceId, reason, actorId, false);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public ImpactReport propagateDirty(Long projectId, String sourceKind, Long sourceId, String reason, Long actorId,
                                       boolean canInvalidateProtected) {
        String normalizedSource = TargetKinds.normalize(sourceKind);
        List<NodeKey> downstream = downstream(projectId, normalizedSource, sourceId);
        governanceService.lockTargetsForUpdate(projectId, downstream.stream()
                .map(key -> new TargetKey(key.kind(), key.id())).toList());
        return markDownstream(projectId, normalizedSource, sourceId, reason, actorId, canInvalidateProtected, downstream);
    }

    /** 调用方已按统一顺序锁定全部下游。复用同一份集合，避免加锁后重新展开已删除的节点。 */
    ImpactReport markDownstream(Long projectId, String normalizedSource, Long sourceId, String reason, Long actorId,
                                boolean canInvalidateProtected, List<NodeKey> downstream) {
        List<TargetGovernanceService.GovernanceSnapshot> marked = new ArrayList<>();
        String safeReason = (reason == null || reason.isBlank())
                ? "上游 " + normalizedSource + " #" + sourceId + " 发生变更，需要重新核验或补拍"
                : reason.trim();

        for (NodeKey next : downstream) {
            TargetGovernanceService.GovernanceSnapshot snapshot = governanceService.markDirty(
                    projectId, next.kind(), next.id(), normalizedSource, sourceId, safeReason,
                    canInvalidateProtected);
            marked.add(snapshot);
            reviewEventMapper.insert(TargetReviewEventEntity.builder()
                    .projectId(projectId)
                    .targetKind(next.kind())
                    .targetId(next.id())
                    .revisionNo(Math.max(1, snapshot.revisionCount()))
                    .decision("DIRTY")
                    .note(safeReason)
                    .actorId(actorId)
                    .createTime(LocalDateTime.now())
                    .build());
        }

        var affectedShots = downstream.stream().filter(node -> TargetKinds.SHOT.equals(node.kind()))
                .map(NodeKey::id).toList();
        if (affectedShots.size() > 1) {
            freezes.register(projectId, normalizedSource, sourceId, affectedShots);
        }

        // 跨阶段闭环 B：触发下游级联标脏时在同一事务发布 LINEAGE_DIRTY_PROPAGATED 事件
        if (eventOutboxService != null && !marked.isEmpty()) {
            List<Map<String, Object>> affectedTargets = new ArrayList<>(marked.size());
            for (TargetGovernanceService.GovernanceSnapshot snap : marked) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("targetKind", snap.targetKind());
                item.put("targetId", snap.targetId());
                item.put("state", snap.state());
                item.put("version", snap.version());
                affectedTargets.add(item);
            }
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("sourceKind", normalizedSource);
            payload.put("sourceId", sourceId);
            payload.put("reason", safeReason);
            payload.put("actorId", actorId);
            payload.put("affectedCount", marked.size());
            payload.put("affectedTargets", affectedTargets);
            eventOutboxService.publishEvent(
                    projectId, null, Phase2bEventTypes.LINEAGE_DIRTY_PROPAGATED,
                    normalizedSource, sourceId, payload);
        }

        // 跨阶段闭环 G：共享资产标脏同事务自动检查 RUNNING/CIRCUIT_BROKEN 的整季批次并按带类型引用键实时熔断（零碰撞、零重复发布）
        SeasonBatchDagAndCircuitBreakerService seasonDagService = seasonDagServiceProvider == null
                ? null : seasonDagServiceProvider.getIfAvailable();
        if (seasonDagService != null) {
            Set<CanonicalTargetKey.DirtyTargetRef> dirtyTargets = new LinkedHashSet<>();
            if (CanonicalTargetKey.isCrossEpisodeTrackableKind(normalizedSource)) {
                dirtyTargets.add(new CanonicalTargetKey.DirtyTargetRef(normalizedSource, sourceId));
            }
            for (TargetGovernanceService.GovernanceSnapshot snap : marked) {
                if (CanonicalTargetKey.isCrossEpisodeTrackableKind(snap.targetKind())) {
                    dirtyTargets.add(new CanonicalTargetKey.DirtyTargetRef(snap.targetKind(), snap.targetId()));
                }
            }
            if (!dirtyTargets.isEmpty()) {
                seasonDagService.autoTripCircuitsForDirtyAssets(
                        projectId, normalizedSource, sourceId, dirtyTargets, safeReason);
            }
        }

        return new ImpactReport(projectId, normalizedSource, sourceId, safeReason, marked);
    }

    /**
     * 输出最小重跑清单（Minimal Re-run Manifest）：
     * 汇总所有 REJECTED、DIRTY、PRECHECK_FAILED 目标及其精确缺陷标签、上游标脏源与预检摘要。
     */
    public MinimalRerunManifest getMinimalRerunManifest(Long projectId) {
        List<TargetGovernanceEntity> candidates = governanceMapper.selectList(
                Wrappers.<TargetGovernanceEntity>lambdaQuery()
                        .eq(TargetGovernanceEntity::getProjectId, projectId)
                        .in(TargetGovernanceEntity::getState,
                                TargetGovernanceState.REJECTED.name(),
                                TargetGovernanceState.DIRTY.name(),
                                TargetGovernanceState.PRECHECK_FAILED.name())
                        .orderByAsc(TargetGovernanceEntity::getTargetKind)
                        .orderByAsc(TargetGovernanceEntity::getTargetId));

        Map<String, Integer> countByState = new LinkedHashMap<>();
        countByState.put(TargetGovernanceState.REJECTED.name(), 0);
        countByState.put(TargetGovernanceState.DIRTY.name(), 0);
        countByState.put(TargetGovernanceState.PRECHECK_FAILED.name(), 0);

        List<RerunManifestItem> items = new ArrayList<>();
        for (TargetGovernanceEntity row : candidates) {
            TargetGovernanceService.GovernanceSnapshot snap = governanceService.getSnapshot(
                    projectId, row.getTargetKind(), row.getTargetId());
            countByState.merge(snap.state(), 1, Integer::sum);
            MediaPrecheckService.PrecheckReport precheck = precheckService.getLatest(
                    projectId, snap.targetKind(), snap.targetId());
            items.add(new RerunManifestItem(
                    snap.targetKind(),
                    snap.targetId(),
                    snap.state(),
                    snap.version(),
                    snap.lastDefectTags(),
                    snap.lastReviewNote(),
                    snap.lastReviewTimecode(),
                    snap.dirtyReason(),
                    snap.dirtySourceKind(),
                    snap.dirtySourceId(),
                    snap.consecutiveReworks(),
                    precheck));
        }
        return new MinimalRerunManifest(projectId, items.size(), countByState, items);
    }

    private List<Long> parseIds(String rawJson) {
        if (rawJson == null || rawJson.isBlank()) {
            return List.of();
        }
        try {
            List<Long> parsed = json.read(rawJson, LONG_LIST);
            return parsed == null ? List.of() : parsed;
        } catch (RuntimeException ignored) {
            return List.of();
        }
    }
}

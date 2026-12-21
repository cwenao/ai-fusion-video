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
import com.stonewu.fusion.entity.supervision.MediaPrecheckEntity;
import com.stonewu.fusion.entity.supervision.TargetGovernanceEntity;
import com.stonewu.fusion.entity.supervision.TargetLineageEntity;
import com.stonewu.fusion.mapper.asset.AssetItemMapper;
import com.stonewu.fusion.mapper.asset.AssetMapper;
import com.stonewu.fusion.mapper.script.ScriptMapper;
import com.stonewu.fusion.mapper.script.ScriptSceneItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardSceneMapper;
import com.stonewu.fusion.mapper.supervision.MediaPrecheckMapper;
import com.stonewu.fusion.mapper.supervision.TargetGovernanceMapper;
import com.stonewu.fusion.mapper.supervision.TargetLineageMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 能力二：平台内置确定性结构 Gate 引擎
 * 1. 剧本场次覆盖率（100%，精确输出缺失场次 ID）
 * 2. 悬空引用拦截（0 悬空）
 * 3. 镜头序号与目标唯一性（0 重复）
 * 4. 同步读回与媒体完备性核验（零漂移 + 有效媒体达标 + 无未处理预检失败）
 */
@Service
@RequiredArgsConstructor
public class DeterministicGateService {
    private static final TypeReference<List<Long>> LONG_LIST = new TypeReference<>() {
    };

    private final ScriptMapper scriptMapper;
    private final ScriptSceneItemMapper scriptSceneMapper;
    private final AssetMapper assetMapper;
    private final AssetItemMapper assetItemMapper;
    private final StoryboardMapper storyboardMapper;
    private final StoryboardSceneMapper storyboardSceneMapper;
    private final StoryboardItemMapper storyboardItemMapper;
    private final TargetLineageMapper lineageMapper;
    private final TargetGovernanceMapper governanceMapper;
    private final MediaPrecheckMapper precheckMapper;
    private final CanvasJson json;

    public record GateBlocker(
            String gateCode,
            String severity,
            String targetKind,
            String targetId,
            String field,
            String code,
            String message,
            Map<String, Object> details) {
    }

    public record GateCheckResult(
            String code,
            String name,
            boolean passed,
            Object actual,
            Object expected,
            int blockerCount) {
    }

    public record GateReport(
            Long projectId,
            boolean passed,
            Instant evaluatedAt,
            Map<String, Object> metrics,
            List<GateCheckResult> gates,
            List<GateBlocker> blockers) {
    }

    public GateReport evaluate(Long projectId, Long episodeId, boolean requireMediaReady) {
        List<GateBlocker> blockers = new ArrayList<>();
        List<GateCheckResult> gates = new ArrayList<>();

        Script script = scriptMapper.selectOne(
                Wrappers.<Script>lambdaQuery().eq(Script::getProjectId, projectId).last("LIMIT 1"));
        List<ScriptSceneItem> scriptScenes = script == null ? List.of() : scriptSceneMapper.selectList(
                Wrappers.<ScriptSceneItem>lambdaQuery()
                        .eq(ScriptSceneItem::getScriptId, script.getId())
                        .eq(episodeId != null, ScriptSceneItem::getEpisodeId, episodeId));

        List<Asset> assets = assetMapper.selectList(
                Wrappers.<Asset>lambdaQuery().eq(Asset::getProjectId, projectId));
        Set<Long> assetIds = assets.stream().map(Asset::getId).collect(Collectors.toSet());
        List<AssetItem> assetItems = assetIds.isEmpty() ? List.of() : assetItemMapper.selectList(
                Wrappers.<AssetItem>lambdaQuery().in(AssetItem::getAssetId, assetIds));
        Set<Long> assetItemIds = assetItems.stream().map(AssetItem::getId).collect(Collectors.toSet());

        Storyboard storyboard = storyboardMapper.selectOne(
                Wrappers.<Storyboard>lambdaQuery().eq(Storyboard::getProjectId, projectId).last("LIMIT 1"));
        List<StoryboardScene> boardScenes = storyboard == null ? List.of() : storyboardSceneMapper.selectList(
                Wrappers.<StoryboardScene>lambdaQuery().eq(StoryboardScene::getStoryboardId, storyboard.getId()));
        List<StoryboardItem> shots = storyboard == null ? List.of() : storyboardItemMapper.selectList(
                Wrappers.<StoryboardItem>lambdaQuery().eq(StoryboardItem::getStoryboardId, storyboard.getId()));

        List<TargetLineageEntity> lineageEdges = lineageMapper.selectList(
                Wrappers.<TargetLineageEntity>lambdaQuery().eq(TargetLineageEntity::getProjectId, projectId));
        List<TargetGovernanceEntity> govRows = governanceMapper.selectList(
                Wrappers.<TargetGovernanceEntity>lambdaQuery().eq(TargetGovernanceEntity::getProjectId, projectId));
        List<MediaPrecheckEntity> prechecks = precheckMapper.selectList(
                Wrappers.<MediaPrecheckEntity>lambdaQuery().eq(MediaPrecheckEntity::getProjectId, projectId));

        // 1. 剧本场次覆盖率核验
        List<GateBlocker> coverageBlockers = checkScriptSceneCoverage(scriptScenes, boardScenes, shots, lineageEdges);
        blockers.addAll(coverageBlockers);
        int sceneTotal = scriptScenes.size();
        int sceneCovered = sceneTotal - coverageBlockers.size();
        double coveragePct = sceneTotal == 0 ? 100.0 : Math.round(sceneCovered * 1000.0 / sceneTotal) / 10.0;
        List<String> missingSceneIds = coverageBlockers.stream().map(GateBlocker::targetId).toList();
        gates.add(new GateCheckResult(
                "SCRIPT_SCENE_COVERAGE",
                "剧本场次覆盖率",
                coverageBlockers.isEmpty(),
                coveragePct,
                100.0,
                coverageBlockers.size()));

        // 2. 悬空引用拦截
        Set<Long> scriptSceneIds = scriptScenes.stream().map(ScriptSceneItem::getId).collect(Collectors.toSet());
        Set<Long> boardSceneIds = boardScenes.stream().map(StoryboardScene::getId).collect(Collectors.toSet());
        Set<Long> shotIds = shots.stream().map(StoryboardItem::getId).collect(Collectors.toSet());
        List<GateBlocker> danglingBlockers = checkDanglingReferences(
                scriptScenes, shots, lineageEdges, assetIds, assetItemIds, scriptSceneIds, boardSceneIds, shotIds);
        blockers.addAll(danglingBlockers);
        gates.add(new GateCheckResult(
                "DANGLING_REFERENCES",
                "悬空引用拦截",
                danglingBlockers.isEmpty(),
                danglingBlockers.size(),
                0,
                danglingBlockers.size()));

        // 3. 镜头序号与目标唯一性
        List<GateBlocker> uniquenessBlockers = checkShotUniqueness(shots);
        blockers.addAll(uniquenessBlockers);
        gates.add(new GateCheckResult(
                "SHOT_UNIQUENESS",
                "镜头序号与目标唯一性",
                uniquenessBlockers.isEmpty(),
                uniquenessBlockers.size(),
                0,
                uniquenessBlockers.size()));

        // 4. 同步读回与媒体完备性核验
        MediaCompletenessOutcome mediaOutcome = checkSyncAndMediaCompleteness(
                assetItems, shots, govRows, prechecks, requireMediaReady);
        blockers.addAll(mediaOutcome.blockers());
        gates.add(new GateCheckResult(
                "SYNC_MEDIA_COMPLETENESS",
                "同步读回与媒体完备性",
                mediaOutcome.blockers().isEmpty(),
                mediaOutcome.completenessPct(),
                100.0,
                mediaOutcome.blockers().size()));

        boolean allPassed = blockers.isEmpty();
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("scriptSceneTotal", sceneTotal);
        metrics.put("scriptSceneCovered", sceneCovered);
        metrics.put("scriptSceneCoveragePct", coveragePct);
        metrics.put("missingSceneIds", missingSceneIds);
        metrics.put("danglingReferenceCount", danglingBlockers.size());
        metrics.put("duplicateShotCount", uniquenessBlockers.size());
        metrics.put("mediaTargetTotal", mediaOutcome.totalTargets());
        metrics.put("mediaReadyCount", mediaOutcome.readyTargets());
        metrics.put("mediaCompletenessPct", mediaOutcome.completenessPct());
        metrics.put("precheckFailedCount", mediaOutcome.precheckFailedCount());
        metrics.put("promptDriftCount", mediaOutcome.promptDriftCount());

        return new GateReport(projectId, allPassed, Instant.now(), metrics, gates, blockers);
    }

    public void enforceOrThrow(Long projectId, Long episodeId, boolean requireMediaReady) {
        GateReport report = evaluate(projectId, episodeId, requireMediaReady);
        if (!report.passed()) {
            throw new SupervisionException(
                    409,
                    "GATE_CHECK_FAILED",
                    "确定性结构 Gate 核验未通过，请先修复阻塞项（共 " + report.blockers().size() + " 项）",
                    Map.of("blockers", report.blockers(), "metrics", report.metrics()));
        }
    }

    private List<GateBlocker> checkScriptSceneCoverage(List<ScriptSceneItem> scriptScenes,
                                                       List<StoryboardScene> boardScenes,
                                                       List<StoryboardItem> shots,
                                                       List<TargetLineageEntity> lineageEdges) {
        List<GateBlocker> result = new ArrayList<>();
        Set<Long> coveredByLineage = new HashSet<>();
        for (TargetLineageEntity edge : lineageEdges) {
            if (TargetKinds.SCRIPT_SCENE.equals(edge.getUpstreamKind())
                    && (TargetKinds.SHOT.equals(edge.getDownstreamKind())
                    || TargetKinds.STORYBOARD_SCENE.equals(edge.getDownstreamKind()))) {
                coveredByLineage.add(edge.getUpstreamId());
            }
        }
        Set<Long> nonEmptyBoardSceneIds = shots.stream()
                .map(StoryboardItem::getStoryboardSceneId)
                .filter(id -> id != null && id > 0)
                .collect(Collectors.toSet());
        Set<String> coveredSceneNumbers = new HashSet<>();
        Set<String> coveredSceneHeadings = new HashSet<>();
        for (StoryboardScene bs : boardScenes) {
            if (!nonEmptyBoardSceneIds.isEmpty() && !nonEmptyBoardSceneIds.contains(bs.getId())) {
                continue;
            }
            if (bs.getSceneNumber() != null && !bs.getSceneNumber().isBlank()) {
                coveredSceneNumbers.add(bs.getSceneNumber().trim());
            }
            if (bs.getSceneHeading() != null && !bs.getSceneHeading().isBlank()) {
                coveredSceneHeadings.add(bs.getSceneHeading().trim());
            }
        }

        for (ScriptSceneItem scene : scriptScenes) {
            boolean byLineage = coveredByLineage.contains(scene.getId());
            boolean byNumber = scene.getSceneNumber() != null && !scene.getSceneNumber().isBlank()
                    && coveredSceneNumbers.contains(scene.getSceneNumber().trim());
            boolean byHeading = scene.getSceneHeading() != null && !scene.getSceneHeading().isBlank()
                    && coveredSceneHeadings.contains(scene.getSceneHeading().trim());
            if (!byLineage && !byNumber && !byHeading) {
                result.add(new GateBlocker(
                        "SCRIPT_SCENE_COVERAGE",
                        "ERROR",
                        TargetKinds.SCRIPT_SCENE,
                        String.valueOf(scene.getId()),
                        "sceneNumber",
                        "MISSING_STORYBOARD_SCENE",
                        "剧本场次 " + safeLabel(scene.getSceneNumber(), scene.getSceneHeading(), scene.getId()) + " 尚未被任何有效分镜覆盖",
                        Map.of(
                                "sceneId", String.valueOf(scene.getId()),
                                "sceneNumber", scene.getSceneNumber() == null ? "" : scene.getSceneNumber(),
                                "sceneHeading", scene.getSceneHeading() == null ? "" : scene.getSceneHeading())));
            }
        }
        return result;
    }

    private List<GateBlocker> checkDanglingReferences(List<ScriptSceneItem> scriptScenes,
                                                      List<StoryboardItem> shots,
                                                      List<TargetLineageEntity> lineageEdges,
                                                      Set<Long> assetIds,
                                                      Set<Long> assetItemIds,
                                                      Set<Long> scriptSceneIds,
                                                      Set<Long> boardSceneIds,
                                                      Set<Long> shotIds) {
        List<GateBlocker> result = new ArrayList<>();
        for (ScriptSceneItem scene : scriptScenes) {
            if (scene.getSceneAssetId() != null && !assetIds.contains(scene.getSceneAssetId())) {
                result.add(danglingBlocker(TargetKinds.SCRIPT_SCENE, scene.getId(), "sceneAssetId",
                        TargetKinds.ASSET, scene.getSceneAssetId()));
            }
            for (Long ref : parseIds(scene.getCharacterAssetIds())) {
                if (!assetIds.contains(ref)) {
                    result.add(danglingBlocker(TargetKinds.SCRIPT_SCENE, scene.getId(), "characterAssetIds",
                            TargetKinds.ASSET, ref));
                }
            }
            for (Long ref : parseIds(scene.getPropAssetIds())) {
                if (!assetIds.contains(ref)) {
                    result.add(danglingBlocker(TargetKinds.SCRIPT_SCENE, scene.getId(), "propAssetIds",
                            TargetKinds.ASSET, ref));
                }
            }
        }
        for (StoryboardItem shot : shots) {
            if (shot.getStoryboardSceneId() != null && !boardSceneIds.contains(shot.getStoryboardSceneId())) {
                result.add(danglingBlocker(TargetKinds.SHOT, shot.getId(), "storyboardSceneId",
                        TargetKinds.STORYBOARD_SCENE, shot.getStoryboardSceneId()));
            }
            if (shot.getSceneAssetItemId() != null && !assetItemIds.contains(shot.getSceneAssetItemId())) {
                result.add(danglingBlocker(TargetKinds.SHOT, shot.getId(), "sceneAssetItemId",
                        TargetKinds.ASSET_ITEM, shot.getSceneAssetItemId()));
            }
            for (Long ref : parseIds(shot.getCharacterIds())) {
                if (!assetItemIds.contains(ref)) {
                    result.add(danglingBlocker(TargetKinds.SHOT, shot.getId(), "characterIds",
                            TargetKinds.ASSET_ITEM, ref));
                }
            }
            for (Long ref : parseIds(shot.getPropIds())) {
                if (!assetItemIds.contains(ref)) {
                    result.add(danglingBlocker(TargetKinds.SHOT, shot.getId(), "propIds",
                            TargetKinds.ASSET_ITEM, ref));
                }
            }
        }
        for (TargetLineageEntity edge : lineageEdges) {
            if (!targetExists(edge.getUpstreamKind(), edge.getUpstreamId(), assetIds, assetItemIds, scriptSceneIds,
                    boardSceneIds, shotIds)) {
                result.add(danglingBlocker(edge.getDownstreamKind(), edge.getDownstreamId(), "lineage.upstream",
                        edge.getUpstreamKind(), edge.getUpstreamId()));
            }
            if (!targetExists(edge.getDownstreamKind(), edge.getDownstreamId(), assetIds, assetItemIds, scriptSceneIds,
                    boardSceneIds, shotIds)) {
                result.add(danglingBlocker(edge.getUpstreamKind(), edge.getUpstreamId(), "lineage.downstream",
                        edge.getDownstreamKind(), edge.getDownstreamId()));
            }
        }
        return result;
    }

    private boolean targetExists(String kind, Long id, Set<Long> assetIds, Set<Long> assetItemIds,
                                 Set<Long> scriptSceneIds, Set<Long> boardSceneIds, Set<Long> shotIds) {
        if (id == null) {
            return false;
        }
        return switch (kind) {
            case TargetKinds.ASSET -> assetIds.contains(id);
            case TargetKinds.ASSET_ITEM -> assetItemIds.contains(id);
            case TargetKinds.SCRIPT_SCENE -> scriptSceneIds.contains(id);
            case TargetKinds.STORYBOARD_SCENE -> boardSceneIds.contains(id);
            case TargetKinds.SHOT -> shotIds.contains(id);
            default -> true;
        };
    }

    private GateBlocker danglingBlocker(String targetKind, Long targetId, String field,
                                        String refKind, Long refId) {
        return new GateBlocker(
                "DANGLING_REFERENCES",
                "ERROR",
                targetKind,
                String.valueOf(targetId),
                field,
                "DANGLING_REFERENCE",
                targetKind + " #" + targetId + " 的字段 " + field + " 引用了不存在的 " + refKind + " #" + refId,
                Map.of("missingRefKind", refKind, "missingRefId", String.valueOf(refId)));
    }

    private List<GateBlocker> checkShotUniqueness(List<StoryboardItem> shots) {
        List<GateBlocker> result = new ArrayList<>();
        Map<String, List<Long>> bySceneAndShotNumber = new HashMap<>();
        for (StoryboardItem shot : shots) {
            String keyNumber = shot.getShotNumber();
            if (keyNumber == null || keyNumber.isBlank()) {
                result.add(new GateBlocker(
                        "SHOT_UNIQUENESS",
                        "ERROR",
                        TargetKinds.SHOT,
                        String.valueOf(shot.getId()),
                        "shotNumber",
                        "BLANK_SHOT_NUMBER",
                        "镜头 #" + shot.getId() + " 缺少镜头序号 shotNumber",
                        Map.of("shotId", String.valueOf(shot.getId()))));
                continue;
            }
            String scopeKey = (shot.getStoryboardSceneId() == null ? "0" : shot.getStoryboardSceneId())
                    + "::" + keyNumber.trim();
            bySceneAndShotNumber.computeIfAbsent(scopeKey, ignored -> new ArrayList<>()).add(shot.getId());
        }
        for (Map.Entry<String, List<Long>> entry : bySceneAndShotNumber.entrySet()) {
            if (entry.getValue().size() > 1) {
                String[] parts = entry.getKey().split("::", 2);
                String shotNumber = parts.length > 1 ? parts[1] : entry.getKey();
                result.add(new GateBlocker(
                        "SHOT_UNIQUENESS",
                        "ERROR",
                        TargetKinds.SHOT,
                        entry.getValue().stream().map(String::valueOf).collect(Collectors.joining(",")),
                        "shotNumber",
                        "DUPLICATE_SHOT_NUMBER",
                        "场次内存在重复镜头号 " + shotNumber + "（镜头 ID: " + entry.getValue() + "）",
                        Map.of(
                                "shotNumber", shotNumber,
                                "duplicateShotIds", entry.getValue().stream().map(String::valueOf).toList())));
            }
        }
        return result;
    }

    private record MediaCompletenessOutcome(
            int totalTargets,
            int readyTargets,
            double completenessPct,
            int precheckFailedCount,
            int promptDriftCount,
            List<GateBlocker> blockers) {
    }

    private MediaCompletenessOutcome checkSyncAndMediaCompleteness(List<AssetItem> assetItems,
                                                                   List<StoryboardItem> shots,
                                                                   List<TargetGovernanceEntity> govRows,
                                                                   List<MediaPrecheckEntity> prechecks,
                                                                   boolean requireMediaReady) {
        List<GateBlocker> blockers = new ArrayList<>();
        int totalTargets = assetItems.size() + shots.size();
        int readyTargets = 0;
        int promptDriftCount = 0;

        Map<String, MediaPrecheckEntity> latestPrecheck = new HashMap<>();
        for (MediaPrecheckEntity pc : prechecks) {
            String key = pc.getTargetKind() + ":" + pc.getTargetId();
            MediaPrecheckEntity prev = latestPrecheck.get(key);
            if (prev == null || (pc.getId() != null && prev.getId() != null && pc.getId() > prev.getId())) {
                latestPrecheck.put(key, pc);
            }
        }

        int precheckFailedCount = 0;
        for (TargetGovernanceEntity gov : govRows) {
            if (TargetGovernanceState.PRECHECK_FAILED.name().equals(gov.getState())) {
                precheckFailedCount++;
                blockers.add(new GateBlocker(
                        "SYNC_MEDIA_COMPLETENESS",
                        "ERROR",
                        gov.getTargetKind(),
                        String.valueOf(gov.getTargetId()),
                        "precheck",
                        "MEDIA_PRECHECK_FAILED",
                        gov.getTargetKind() + " #" + gov.getTargetId() + " 媒体技术预检未通过，禁止进入交付",
                        Map.of("lastReviewNote", gov.getLastReviewNote() == null ? "" : gov.getLastReviewNote())));
            }
        }

        for (AssetItem item : assetItems) {
            boolean hasImage = item.getImageUrl() != null && !item.getImageUrl().isBlank();
            if (hasImage) {
                readyTargets++;
            } else if (requireMediaReady) {
                blockers.add(new GateBlocker(
                        "SYNC_MEDIA_COMPLETENESS",
                        "ERROR",
                        TargetKinds.ASSET_ITEM,
                        String.valueOf(item.getId()),
                        "imageUrl",
                        "ASSET_MEDIA_MISSING",
                        "子资产 #" + item.getId() + " 缺少已回填的有效图片媒体",
                        Map.of("assetItemId", String.valueOf(item.getId()))));
            }
        }

        for (StoryboardItem shot : shots) {
            boolean hasPrompt = (shot.getVideoPrompt() != null && !shot.getVideoPrompt().isBlank())
                    || (shot.getFirstFramePrompt() != null && !shot.getFirstFramePrompt().isBlank())
                    || (shot.getContent() != null && !shot.getContent().isBlank());
            if (!hasPrompt) {
                promptDriftCount++;
                blockers.add(new GateBlocker(
                        "SYNC_MEDIA_COMPLETENESS",
                        "ERROR",
                        TargetKinds.SHOT,
                        String.valueOf(shot.getId()),
                        "videoPrompt",
                        "EMPTY_SHOT_PROMPT",
                        "镜头 #" + shot.getId() + " 缺少画面描述与视频提示词",
                        Map.of("shotId", String.valueOf(shot.getId()))));
            }
            boolean hasVideo = (shot.getGeneratedVideoUrl() != null && !shot.getGeneratedVideoUrl().isBlank())
                    || (shot.getVideoUrl() != null && !shot.getVideoUrl().isBlank());
            MediaPrecheckEntity pc = latestPrecheck.get(TargetKinds.SHOT + ":" + shot.getId());
            if (hasVideo && (pc == null || (pc.getPassed() != null && pc.getPassed() == 1))) {
                readyTargets++;
            } else if (requireMediaReady && !hasVideo) {
                blockers.add(new GateBlocker(
                        "SYNC_MEDIA_COMPLETENESS",
                        "ERROR",
                        TargetKinds.SHOT,
                        String.valueOf(shot.getId()),
                        "generatedVideoUrl",
                        "SHOT_VIDEO_MISSING",
                        "镜头 #" + shot.getId() + " 尚未生成有效视频成片",
                        Map.of("shotId", String.valueOf(shot.getId()))));
            }
        }

        double pct = totalTargets == 0 ? 100.0 : Math.round(readyTargets * 1000.0 / totalTargets) / 10.0;
        return new MediaCompletenessOutcome(totalTargets, readyTargets, pct, precheckFailedCount, promptDriftCount, blockers);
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

    private String safeLabel(String number, String heading, Long id) {
        if (number != null && !number.isBlank()) {
            return number;
        }
        if (heading != null && !heading.isBlank()) {
            return heading;
        }
        return "#" + id;
    }
}

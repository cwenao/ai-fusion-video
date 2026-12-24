package com.stonewu.fusion.service.supervision.phase2b;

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
import com.stonewu.fusion.mapper.asset.AssetItemMapper;
import com.stonewu.fusion.mapper.asset.AssetMapper;
import com.stonewu.fusion.mapper.script.ScriptEpisodeMapper;
import com.stonewu.fusion.mapper.script.ScriptMapper;
import com.stonewu.fusion.mapper.script.ScriptSceneItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardEpisodeMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardSceneMapper;
import com.stonewu.fusion.repository.media.MediaResourceRepository;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.TargetKinds;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Phase 2B 统一安全边界校验器：
 * 1. 强校验所有媒体引用（mediaResourceId / media://...）归属当前 projectId，跨项目一律 403 ACCESS_DENIED；
 * 2. 禁止暴露或接受任意宿主机本地路径；
 * 3. 强校验所有目标对象归属当前 projectId，跨项目一律 403 ACCESS_DENIED。
 */
@Service
public class Phase2bOwnershipValidator {
    private static final String UUID_REGEX = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";

    private final MediaResourceRepository mediaResources;
    private final ScriptMapper scriptMapper;
    private final ScriptEpisodeMapper scriptEpisodeMapper;
    private final ScriptSceneItemMapper scriptSceneMapper;
    private final AssetMapper assetMapper;
    private final AssetItemMapper assetItemMapper;
    private final StoryboardMapper storyboardMapper;
    private final StoryboardEpisodeMapper storyboardEpisodeMapper;
    private final StoryboardSceneMapper storyboardSceneMapper;
    private final StoryboardItemMapper storyboardItemMapper;

    @Autowired
    public Phase2bOwnershipValidator(
            ObjectProvider<MediaResourceRepository> mediaResourcesProvider,
            ObjectProvider<ScriptMapper> scriptMapperProvider,
            ObjectProvider<ScriptEpisodeMapper> scriptEpisodeMapperProvider,
            ObjectProvider<ScriptSceneItemMapper> scriptSceneMapperProvider,
            ObjectProvider<AssetMapper> assetMapperProvider,
            ObjectProvider<AssetItemMapper> assetItemMapperProvider,
            ObjectProvider<StoryboardMapper> storyboardMapperProvider,
            ObjectProvider<StoryboardEpisodeMapper> storyboardEpisodeMapperProvider,
            ObjectProvider<StoryboardSceneMapper> storyboardSceneMapperProvider,
            ObjectProvider<StoryboardItemMapper> storyboardItemMapperProvider) {
        this.mediaResources = mediaResourcesProvider == null ? null : mediaResourcesProvider.getIfAvailable();
        this.scriptMapper = scriptMapperProvider == null ? null : scriptMapperProvider.getIfAvailable();
        this.scriptEpisodeMapper = scriptEpisodeMapperProvider == null ? null : scriptEpisodeMapperProvider.getIfAvailable();
        this.scriptSceneMapper = scriptSceneMapperProvider == null ? null : scriptSceneMapperProvider.getIfAvailable();
        this.assetMapper = assetMapperProvider == null ? null : assetMapperProvider.getIfAvailable();
        this.assetItemMapper = assetItemMapperProvider == null ? null : assetItemMapperProvider.getIfAvailable();
        this.storyboardMapper = storyboardMapperProvider == null ? null : storyboardMapperProvider.getIfAvailable();
        this.storyboardEpisodeMapper = storyboardEpisodeMapperProvider == null ? null : storyboardEpisodeMapperProvider.getIfAvailable();
        this.storyboardSceneMapper = storyboardSceneMapperProvider == null ? null : storyboardSceneMapperProvider.getIfAvailable();
        this.storyboardItemMapper = storyboardItemMapperProvider == null ? null : storyboardItemMapperProvider.getIfAvailable();
    }

    public Phase2bOwnershipValidator(MediaResourceRepository mediaResources,
                                     StoryboardMapper storyboardMapper,
                                     StoryboardItemMapper storyboardItemMapper,
                                     AssetMapper assetMapper,
                                     AssetItemMapper assetItemMapper) {
        this.mediaResources = mediaResources;
        this.scriptMapper = null;
        this.scriptEpisodeMapper = null;
        this.scriptSceneMapper = null;
        this.assetMapper = assetMapper;
        this.assetItemMapper = assetItemMapper;
        this.storyboardMapper = storyboardMapper;
        this.storyboardEpisodeMapper = null;
        this.storyboardSceneMapper = null;
        this.storyboardItemMapper = storyboardItemMapper;
    }

    public void requireProjectMatch(Long expectedProjectId, Long actualProjectId, String entityName, Object entityId) {
        if (actualProjectId == null || !Objects.equals(expectedProjectId, actualProjectId)) {
            throw new SupervisionException(403, "ACCESS_DENIED",
                    entityName + " 不属于当前项目，禁止跨项目访问",
                    Map.of("entity", entityName, "entityId", String.valueOf(entityId),
                            "projectId", String.valueOf(expectedProjectId)));
        }
    }

    public String validateTargetOwnership(Long projectId, String rawTargetKind, Long targetId) {
        String normalizedKind = TargetKinds.normalize(rawTargetKind);
        boolean required = switch (normalizedKind) {
            case TargetKinds.SHOT, TargetKinds.STORYBOARD_EPISODE, TargetKinds.STORYBOARD_SCENE,
                    TargetKinds.SCRIPT_EPISODE, TargetKinds.SCRIPT_SCENE -> true;
            default -> false;
        };
        return checkOwnership(projectId, normalizedKind, targetId, required);
    }

    public String validateExistingTargetOwnership(Long projectId, String rawTargetKind, Long targetId) {
        return checkOwnership(projectId, TargetKinds.normalize(rawTargetKind), targetId, true);
    }

    private String checkOwnership(Long projectId, String normalizedKind, Long targetId, boolean required) {
        if (targetId == null || targetId <= 0) {
            throw SupervisionException.invalid("目标 ID 必须为正整数");
        }
        Long ownerProjectId = resolveTargetProjectId(normalizedKind, targetId);
        if (required && ownerProjectId == null) {
            throw SupervisionException.notFound("目标不存在，请刷新后重试");
        }
        if (ownerProjectId != null && !Objects.equals(projectId, ownerProjectId)) {
            throw new SupervisionException(403, "ACCESS_DENIED",
                    "目标对象不属于当前项目，禁止跨项目操作",
                    Map.of("targetKind", normalizedKind, "targetId", String.valueOf(targetId),
                            "projectId", String.valueOf(projectId)));
        }
        return normalizedKind;
    }

    public String validateOptionalMediaReference(Long projectId, String mediaResourceId, String mediaUrl) {
        if (mediaUrl != null && !mediaUrl.isBlank()) {
            String trimmedUrl = mediaUrl.trim();
            rejectUnsafeHostPath(trimmedUrl);
            if (MediaReference.managed(trimmedUrl)) {
                String extracted = MediaReference.id(trimmedUrl);
                verifyManagedMediaOwnership(projectId, extracted);
                if (mediaResourceId == null || mediaResourceId.isBlank()) {
                    return extracted;
                }
            }
        }
        if (mediaResourceId != null && !mediaResourceId.isBlank()) {
            String cleaned = mediaResourceId.trim();
            if (MediaReference.managed(cleaned)) {
                cleaned = MediaReference.id(cleaned);
            } else if (!cleaned.matches(UUID_REGEX)) {
                throw SupervisionException.invalid("托管媒体编号格式无效: " + mediaResourceId);
            }
            verifyManagedMediaOwnership(projectId, cleaned);
            return cleaned;
        }
        return null;
    }

    public void validateMediaList(Long projectId, List<String> mediaIds) {
        if (mediaIds == null || mediaIds.isEmpty()) {
            return;
        }
        for (String id : mediaIds) {
            if (id == null || id.isBlank()) {
                continue;
            }
            validateOptionalMediaReference(projectId, id, null);
        }
    }

    public void verifyManagedMediaOwnership(Long projectId, String mediaId) {
        if (mediaResources == null) {
            return;
        }
        var row = mediaResources.get(mediaId, false);
        if (!Objects.equals(row.resource().projectId(), projectId)) {
            throw new SupervisionException(403, "ACCESS_DENIED",
                    "托管媒体不属于当前项目，禁止跨项目引用",
                    Map.of("mediaResourceId", mediaId, "projectId", String.valueOf(projectId)));
        }
    }

    public void rejectUnsafeHostPath(String url) {
        String lower = url.toLowerCase(Locale.ROOT);
        if (lower.startsWith("file:") || lower.contains("..")) {
            throw SupervisionException.invalid("禁止传递宿主机本地文件路径或路径穿越地址");
        }
        if (url.startsWith("/") && !url.startsWith("/media/") && !url.startsWith("/api/media-content/")) {
            throw SupervisionException.invalid("禁止传递宿主机任意本地路径，请使用托管媒体引用（media://...）");
        }
        if (url.length() >= 2 && Character.isLetter(url.charAt(0)) && url.charAt(1) == ':') {
            throw SupervisionException.invalid("禁止传递宿主机绝对路径");
        }
    }

    /** 在所有治理行已锁定后按镜头 ID 升序调用，校验当前读返回的实际分镜归属。 */
    public StoryboardItem lockOwnedShot(Long projectId, Long shotId) {
        StoryboardItem shot = storyboardItemMapper.selectOne(Wrappers.<StoryboardItem>lambdaQuery()
                .eq(StoryboardItem::getId, shotId).last("FOR UPDATE"));
        if (shot == null) {
            throw SupervisionException.notFound("镜头不存在，请刷新后重试");
        }
        requireProjectMatch(projectId, resolveStoryboardProjectId(shot.getStoryboardId()), "镜头", shotId);
        return shot;
    }

    public StoryboardItem findOwnedShot(Long projectId, Long shotId) {
        if (storyboardItemMapper == null || shotId == null) {
            return null;
        }
        StoryboardItem shot = storyboardItemMapper.selectById(shotId);
        if (shot == null) {
            return null;
        }
        Long ownerProject = resolveStoryboardProjectId(shot.getStoryboardId());
        if (!Objects.equals(projectId, ownerProject)) {
            throw new SupervisionException(403, "ACCESS_DENIED",
                    "镜头不属于当前项目，禁止跨项目操作",
                    Map.of("targetKind", TargetKinds.SHOT, "targetId", String.valueOf(shotId),
                            "projectId", String.valueOf(projectId)));
        }
        return shot;
    }

    public StoryboardScene findOwnedStoryboardScene(Long projectId, Long sceneId) {
        if (storyboardSceneMapper == null || sceneId == null) {
            return null;
        }
        StoryboardScene scene = storyboardSceneMapper.selectById(sceneId);
        if (scene == null) {
            return null;
        }
        Long ownerProject = resolveStoryboardProjectId(scene.getStoryboardId());
        if (ownerProject != null && !Objects.equals(projectId, ownerProject)) {
            throw new SupervisionException(403, "ACCESS_DENIED",
                    "分镜场次不属于当前项目，禁止跨项目访问",
                    Map.of("targetKind", TargetKinds.STORYBOARD_SCENE, "targetId", String.valueOf(sceneId),
                            "projectId", String.valueOf(projectId)));
        }
        return scene;
    }

    public StoryboardEpisode findOwnedStoryboardEpisode(Long projectId, Long episodeId) {
        if (storyboardEpisodeMapper == null || episodeId == null) {
            return null;
        }
        StoryboardEpisode episode = storyboardEpisodeMapper.selectById(episodeId);
        if (episode == null) {
            return null;
        }
        Long ownerProject = resolveStoryboardProjectId(episode.getStoryboardId());
        if (ownerProject != null && !Objects.equals(projectId, ownerProject)) {
            throw new SupervisionException(403, "ACCESS_DENIED",
                    "分镜分集不属于当前项目，禁止跨项目访问",
                    Map.of("targetKind", TargetKinds.STORYBOARD_EPISODE, "targetId", String.valueOf(episodeId),
                            "projectId", String.valueOf(projectId)));
        }
        return episode;
    }

    public ScriptSceneItem findOwnedScriptScene(Long projectId, Long sceneId) {
        if (scriptSceneMapper == null || scriptMapper == null || sceneId == null) {
            return null;
        }
        ScriptSceneItem scene = scriptSceneMapper.selectById(sceneId);
        if (scene == null) {
            return null;
        }
        Script script = scene.getScriptId() == null ? null : scriptMapper.selectById(scene.getScriptId());
        if (script != null && !Objects.equals(projectId, script.getProjectId())) {
            throw new SupervisionException(403, "ACCESS_DENIED",
                    "剧本场次不属于当前项目，禁止跨项目访问",
                    Map.of("targetKind", TargetKinds.SCRIPT_SCENE, "targetId", String.valueOf(sceneId),
                            "projectId", String.valueOf(projectId)));
        }
        return scene;
    }

    public ScriptEpisode findOwnedScriptEpisode(Long projectId, Long episodeId) {
        if (scriptEpisodeMapper == null || scriptMapper == null || episodeId == null) {
            return null;
        }
        ScriptEpisode episode = scriptEpisodeMapper.selectById(episodeId);
        if (episode == null) {
            return null;
        }
        Script script = episode.getScriptId() == null ? null : scriptMapper.selectById(episode.getScriptId());
        if (script != null && !Objects.equals(projectId, script.getProjectId())) {
            throw new SupervisionException(403, "ACCESS_DENIED",
                    "剧本分集不属于当前项目，禁止跨项目访问",
                    Map.of("targetKind", TargetKinds.SCRIPT_EPISODE, "targetId", String.valueOf(episodeId),
                            "projectId", String.valueOf(projectId)));
        }
        return episode;
    }

    public void verifyOptionalShotOwnership(Long projectId, Long shotId) {
        if (shotId != null) {
            findOwnedShot(projectId, shotId);
        }
    }

    public void verifyOptionalSceneOwnership(Long projectId, Long sceneId) {
        if (sceneId == null) {
            return;
        }
        StoryboardScene sbScene = findOwnedStoryboardScene(projectId, sceneId);
        if (sbScene == null) {
            findOwnedScriptScene(projectId, sceneId);
        }
    }

    public void verifyOptionalEpisodeOwnership(Long projectId, Long episodeId) {
        if (episodeId == null) {
            return;
        }
        StoryboardEpisode sbEp = findOwnedStoryboardEpisode(projectId, episodeId);
        if (sbEp == null) {
            findOwnedScriptEpisode(projectId, episodeId);
        }
    }

    public void verifyOptionalAssetOwnership(Long projectId, Long assetId, String label) {
        if (assetMapper == null || assetId == null) {
            return;
        }
        Asset asset = assetMapper.selectById(assetId);
        if (asset != null && !Objects.equals(projectId, asset.getProjectId())) {
            throw new SupervisionException(403, "ACCESS_DENIED",
                    label + " 不属于当前项目，禁止跨项目引用",
                    Map.of("targetKind", TargetKinds.ASSET, "targetId", String.valueOf(assetId),
                            "projectId", String.valueOf(projectId)));
        }
    }

    private Long resolveTargetProjectId(String targetKind, Long targetId) {
        return switch (targetKind) {
            case TargetKinds.SCRIPT -> {
                if (scriptMapper == null) {
                    yield null;
                }
                Script s = scriptMapper.selectById(targetId);
                yield s == null ? null : s.getProjectId();
            }
            case TargetKinds.SCRIPT_EPISODE -> {
                if (scriptEpisodeMapper == null || scriptMapper == null) {
                    yield null;
                }
                ScriptEpisode ep = scriptEpisodeMapper.selectById(targetId);
                if (ep == null) {
                    yield null;
                }
                Script s = scriptMapper.selectById(ep.getScriptId());
                yield s == null ? null : s.getProjectId();
            }
            case TargetKinds.SCRIPT_SCENE -> {
                if (scriptSceneMapper == null || scriptMapper == null) {
                    yield null;
                }
                ScriptSceneItem sc = scriptSceneMapper.selectById(targetId);
                if (sc == null) {
                    yield null;
                }
                Script s = scriptMapper.selectById(sc.getScriptId());
                yield s == null ? null : s.getProjectId();
            }
            case TargetKinds.ASSET -> {
                if (assetMapper == null) {
                    yield null;
                }
                Asset asset = assetMapper.selectById(targetId);
                yield asset == null ? null : asset.getProjectId();
            }
            case TargetKinds.ASSET_ITEM -> {
                if (assetItemMapper == null || assetMapper == null) {
                    yield null;
                }
                AssetItem item = assetItemMapper.selectById(targetId);
                if (item == null) {
                    yield null;
                }
                Asset asset = assetMapper.selectById(item.getAssetId());
                yield asset == null ? null : asset.getProjectId();
            }
            case TargetKinds.STORYBOARD -> resolveStoryboardProjectId(targetId);
            case TargetKinds.STORYBOARD_EPISODE -> {
                if (storyboardEpisodeMapper == null) {
                    yield null;
                }
                StoryboardEpisode ep = storyboardEpisodeMapper.selectById(targetId);
                yield ep == null ? null : resolveStoryboardProjectId(ep.getStoryboardId());
            }
            case TargetKinds.STORYBOARD_SCENE -> {
                if (storyboardSceneMapper == null) {
                    yield null;
                }
                StoryboardScene sc = storyboardSceneMapper.selectById(targetId);
                yield sc == null ? null : resolveStoryboardProjectId(sc.getStoryboardId());
            }
            case TargetKinds.SHOT -> {
                if (storyboardItemMapper == null) {
                    yield null;
                }
                StoryboardItem shot = storyboardItemMapper.selectById(targetId);
                yield shot == null ? null : resolveStoryboardProjectId(shot.getStoryboardId());
            }
            default -> null;
        };
    }

    private Long resolveStoryboardProjectId(Long storyboardId) {
        if (storyboardMapper == null || storyboardId == null) {
            return null;
        }
        Storyboard board = storyboardMapper.selectById(storyboardId);
        return board == null ? null : board.getProjectId();
    }
}

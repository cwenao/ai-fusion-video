package com.stonewu.fusion.service.supervision;

import org.springframework.context.annotation.Lazy;
import org.springframework.beans.factory.annotation.Autowired;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.mapper.resource.ResourceMutationMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.resource.ResourceMutationMapper.NewResource;
import com.stonewu.fusion.repository.resource.ResourceReadRepository;
import com.stonewu.fusion.service.canvas.model.CanvasValueType;
import com.stonewu.fusion.service.supervision.TargetGovernanceService.TargetKey;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cache.CacheManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.*;

import static com.stonewu.fusion.service.canvas.model.CanvasValueType.*;

/** 所有写入加入调用方短事务。资源命令由 GovernanceMutationObserver 统一处理批次租约与血缘。 */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class StoryboardMutationGateway {
    @Autowired
    private ArtifactProvenance provenance;

    @Lazy
    @Autowired
    private HealthReviewBoundary health;

    private final ResourceMutationMapper mutations;
    private final ResourceReadRepository resources;
    private final StoryboardItemMapper shots;
    private final CacheManager caches;
    private final ObjectProvider<ImpactLineageService> lineage;
    private final ObjectProvider<TargetGovernanceService> governance;

    private static final Set<String> REVIEW = Set.of("video_locked", "video_review_status");

    @Transactional(propagation = Propagation.SUPPORTS)
    public List<ImpactLineageService.NodeKey> downstream(long project, long shot) {
        return lineage.getObject().downstream(project, TargetKinds.SHOT, shot).stream()
                .filter(key -> !resources.historical(CanvasValueType.fromCode(key.kind()), key.id()).deleted())
                .toList();
    }

    public void lockContent(long project, long shot) {
        var targets = new ArrayList<TargetKey>();
        targets.add(new TargetKey(TargetKinds.SHOT, shot));
        downstream(project, shot).forEach(key -> targets.add(new TargetKey(key.kind(), key.id())));
        governance.getObject().lockTargetsForUpdate(project, targets);
    }

    /** 调用者已按全局顺序锁定治理闭包。只写指定列，禁止旧实体整行覆盖。 */
    public void revise(long project, long id, int expected, Map<String, Object> columns, Long actor) {
        var current = governance.getObject().lockShotForUpdate(project, id);
        if (current.getVersion() != expected || patch(SHOT, id, expected, columns, false) != 1) {
            throw SupervisionException.versionConflict(TargetKinds.SHOT, id, expected, current.getVersion());
        }
        if (columns.containsKey("dialogue") || columns.containsKey("video_prompt") || columns.containsKey("content")) {
            health.observe(project, "SHOT", columns);
        }
        var changed = new TreeSet<>(columns.keySet());
        changed.removeAll(REVIEW);
        changed.removeIf(column -> Objects.equals(previous(current, column), columns.get(column)));
        if (changed.contains("duration")) {
            var board = resources.require(STORYBOARD, current.getStoryboardId(), true);
            long duration = shots.totalDurationSeconds(board.resourceId());
            if (duration > Integer.MAX_VALUE) {
                throw SupervisionException.invalid("分镜总时长超过上限");
            }
            if (resources.data(board).path("totalDuration").longValue() != duration
                    && patch(STORYBOARD, board.resourceId(), board.version(), Map.of("total_duration", duration), false) != 1) {
                throw SupervisionException.versionConflict(TargetKinds.STORYBOARD, board.resourceId(),
                        board.version(), resources.require(STORYBOARD, board.resourceId(), true).version());
            }
        }
        if (!changed.isEmpty()) {
            lineage.getObject().markDownstream(project, TargetKinds.SHOT, id, "镜头变更 " + String.join(",", changed),
                    actor, true, downstream(project, id));
        }
    }

    private Object previous(StoryboardItem shot, String column) {
        return switch (column) {
            case "provenance_type" -> shot.getProvenanceType();
            case "video_prompt" -> shot.getVideoPrompt();
            case "duration" -> shot.getDuration();
            case "camera_movement" -> shot.getCameraMovement();
            case "dialogue" -> shot.getDialogue();
            case "custom_data" -> shot.getCustomData();
            case "video_url" -> shot.getVideoUrl();
            case "generated_video_url" -> shot.getGeneratedVideoUrl();
            default -> throw new IllegalArgumentException("未登记的镜头变更字段 " + column);
        };
    }

    public int patch(CanvasValueType type, long id, int version, Map<String, Object> values, boolean deleted) {
        provenance.verifyColumns(values);
        if (type == SHOT && ("APPROVED".equals(values.get("video_review_status"))
                || Boolean.TRUE.equals(values.get("video_locked")))) {
            var current = shots.selectById(id);
            if (current == null) {
                throw SupervisionException.notFound("镜头已删除");
            }
            provenance.verifyReference(current.getVideoUrl());
            provenance.verifyReference(current.getGeneratedVideoUrl());
        }
        boolean board = isBoard(type);
        if (board) {
            invalidate(type, id);
        }
        int count = mutations.patch(type, id, version, values, deleted);
        if (board && count == 1) {
            invalidate(type, id);
        }
        return count;
    }

    /** 仅用于同事务刚插入的项目副本重绑引用，保留源版本。 */
    public int rebindCopy(CanvasValueType type, long id, Map<String, Object> columns) {
        provenance.verifyColumns(columns);
        int count = mutations.replaceCopy(type, id, columns);
        if (count == 1 && isBoard(type)) {
            invalidate(type, id);
        }
        return count;
    }

    public void create(NewResource row, boolean copy) {
        provenance.verifyColumns(row.getColumns());
        if (copy) {
            mutations.insertCopy(row);
        } else {
            mutations.insert(row);
        }
        if (isBoard(row.getType())) {
            invalidate(row.getType(), row.getId());
        }
    }

    private boolean isBoard(CanvasValueType type) {
        return type == SHOT || type == STORYBOARD || type == STORYBOARD_EPISODE || type == STORYBOARD_SCENE;
    }

    public void scenes(long board, long episode) {
        evict("storyboardStatistics", board);
        evict("storyboardScene", "storyboard:" + board);
        evict("storyboardScene", "episode:" + episode);
    }

    private void invalidate(CanvasValueType type, long id) {
        ObjectNode row = resources.raw(type, id, false);
        long board = type == STORYBOARD ? id : row.path("storyboardId").longValue();
        evict("storyboard", board);
        if (type == SHOT) {
            evict("storyboard", "project:" + resources.raw(STORYBOARD, board, false).path("projectId").longValue());
        }
        evict("storyboardStatistics", board);
        evict("resourceDocument", "v2:" + type.code() + ":" + id + ":" + row.path("version").intValue());
        if (type == STORYBOARD) {
            evict("storyboard", "project:" + row.path("projectId").longValue());
        } else if (type == STORYBOARD_EPISODE) {
            evict("storyboardEpisode", id);
            evict("storyboardEpisode", "storyboard:" + board);
            if (row.hasNonNull("scriptEpisodeId")) {
                evict("storyboardEpisode", "binding:" + board + ":" + row.get("scriptEpisodeId").longValue());
            }
        } else if (type == STORYBOARD_SCENE) {
            evict("storyboardScene", id);
            scenes(board, row.path("episodeId").longValue());
        } else {
            evict("storyboardItem", id);
            evict("storyboardItem", "storyboard:" + board);
            if (row.hasNonNull("storyboardSceneId")) {
                long scene = row.get("storyboardSceneId").longValue();
                evict("storyboardItem", "scene:" + scene);
                evict("storyboardScene", scene);
                scenes(board, resources.raw(STORYBOARD_SCENE, scene, false).path("episodeId").longValue());
            }
        }
    }

    private record Key(String cache, Object value) {
    }

    private final class Evictions implements TransactionSynchronization {
        private final Set<Key> keys = new LinkedHashSet<>();

        @Override
        public void afterCommit() {
            keys.forEach(key -> Objects.requireNonNull(caches.getCache(key.cache())).evict(key.value()));
        }
    }

    private void evict(String name, Object key) {
        var batch = TransactionSynchronizationManager.getSynchronizations().stream()
                .filter(Evictions.class::isInstance).map(Evictions.class::cast).findFirst().orElseGet(() -> {
                    var created = new Evictions();
                    TransactionSynchronizationManager.registerSynchronization(created);
                    return created;
                });
        batch.keys.add(new Key(name, key));
    }
}

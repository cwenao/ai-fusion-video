package com.stonewu.fusion.service.mcp;

import com.stonewu.fusion.service.storyboard.VideoEditGuard;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.repository.resource.StoryboardReadRepository;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.mcp.McpProjectCredentials.ProjectGrant;
import com.stonewu.fusion.service.mcp.McpProjectResources.PageRequest;
import com.stonewu.fusion.service.resource.ResourceQueryService;
import com.stonewu.fusion.service.generation.ProjectGenerationScope;
import com.stonewu.fusion.service.resource.StoryboardResourceQueryService;
import com.stonewu.fusion.service.storyboard.ShotVideoState;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static com.stonewu.fusion.service.canvas.model.CanvasValueType.SHOT;
import static com.stonewu.fusion.service.canvas.model.CanvasValueType.STORYBOARD_SCENE;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.project-mcp.enabled", havingValue = "true")
class McpProjectVideos {
    private final ResourceQueryService resources;
    private final StoryboardReadRepository storyboards;
    private final McpProjectMedia media;
    private final StoryboardResourceQueryService queries;
    private final CanvasJson json;
    private final VideoEditGuard guard;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String, Object> generationContext(ProjectGrant grant, ProjectGenerationScope scope) {
        var scene = scene(grant, scope.sceneId());
        var existing = new ArrayList<Long>();
        var pending = new ArrayList<Long>();
        for (long id : scope.targetIds()) {
            var data = shot(grant, scope.sceneId(), id);
            if (!scope.regenerate() && ShotVideoState.hasVideo(data)) {
                existing.add(id);
            } else {
                ShotVideoState.requireEditable(data);
                pending.add(id);
            }
        }
        if (!pending.isEmpty()) {
            guard.requireUnlockedSelections(pending);
        }
        return Map.of("selectedStoryboardItemIds", scope.targetIds(), "storyboardId", scene.path("storyboardId").longValue(),
                "storyboardSceneId", scope.sceneId(), "promptOnly", false, "existingStoryboardItemIds", existing);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ObjectNode history(ProjectGrant grant, long sceneId, long shotId) {
        scene(grant, sceneId);
        var current = shot(grant, sceneId, shotId);
        var result = state(sceneId, current).put("hasVideo", ShotVideoState.hasVideo(current));
        var events = result.putArray("videoHistory");
        queries.videoHistory(shotId, grant.actor()).forEach(event -> events.add(json.object(event)));
        return result;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ObjectNode get(ProjectGrant grant, long sceneId, long shotId) {
        scene(grant, sceneId);
        return link(grant, sceneId, shot(grant, sceneId, shotId));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ObjectNode batchGet(ProjectGrant grant, long sceneId, List<Long> ids, PageRequest page) {
        scene(grant, sceneId);
        var result = json.object(Map.of("sceneId", Long.toString(sceneId)));
        if (page != null) {
            var found = storyboards.pageChildren(SHOT, STORYBOARD_SCENE, sceneId, page.number(), page.size());
            ids = found.getRecords();
            result.put("page", page.number()).put("pageSize", page.size()).put("total", found.getTotal())
                    .put("hasMore", found.getCurrent() < found.getPages());
        }
        var items = result.putArray("items");
        for (long id : ids) {
            items.add(link(grant, sceneId, shot(grant, sceneId, id)));
        }
        return result;
    }

    private ObjectNode scene(ProjectGrant grant, long sceneId) {
        var scene = resources.get(STORYBOARD_SCENE, sceneId, grant.actor());
        if (!Objects.equals(scene.header().projectId(), grant.projectId())) {
            throw McpProjectFailure.missing();
        }
        return scene.data();
    }

    private ObjectNode shot(ProjectGrant grant, long sceneId, long shotId) {
        var shot = resources.get(SHOT, shotId, grant.actor());
        if (!Objects.equals(shot.header().projectId(), grant.projectId())
                || shot.data().path("storyboardSceneId").longValue() != sceneId) {
            throw McpProjectFailure.missing();
        }
        return shot.data();
    }

    private ObjectNode state(long sceneId, ObjectNode shot) {
        var result = json.object(Map.of("shotId", shot.path("id").asText(), "sceneId", Long.toString(sceneId)));
        result.set("version", shot.get("version"));
        result.set("videoReviewStatus", shot.get("videoReviewStatus"));
        result.set("videoLocked", shot.get("videoLocked"));
        return result;
    }

    private ObjectNode link(ProjectGrant grant, long sceneId, ObjectNode shot) {
        var result = state(sceneId, shot).putNull("videoUrl");
        String field = ShotVideoState.videoField(shot);
        String reference = shot.path(field).asText("");
        if (reference.isBlank()) {
            return result.put("state", "not_generated");
        }
        result.put("slot", field.equals("videoUrl") ? "video" : "generatedVideo");
        media.readVideoUrl(grant, reference, result);
        return result;
    }
}

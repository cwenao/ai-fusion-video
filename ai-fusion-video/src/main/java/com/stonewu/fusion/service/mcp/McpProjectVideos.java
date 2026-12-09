package com.stonewu.fusion.service.mcp;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.repository.resource.StoryboardReadRepository;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.mcp.McpProjectCredentials.ProjectGrant;
import com.stonewu.fusion.service.mcp.McpProjectResources.PageRequest;
import com.stonewu.fusion.service.resource.ResourceQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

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
    private final CanvasJson json;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public long generationStoryboard(ProjectGrant grant, long sceneId, List<Long> ids) {
        var scene = scene(grant, sceneId);
        for (long id : ids) {
            shot(grant, sceneId, id);
        }
        return scene.path("storyboardId").longValue();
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

    private ObjectNode link(ProjectGrant grant, long sceneId, ObjectNode shot) {
        var result = json.object(Map.of("shotId", shot.path("id").asText(), "sceneId", Long.toString(sceneId)))
                .putNull("videoUrl");
        String generated = shot.path("generatedVideoUrl").asText("");
        String reference = generated.isBlank() ? shot.path("videoUrl").asText("") : generated;
        if (reference.isBlank()) {
            return result.put("state", "not_generated");
        }
        result.put("slot", generated.isBlank() ? "video" : "generatedVideo");
        media.readVideoUrl(grant, reference, result);
        return result;
    }
}

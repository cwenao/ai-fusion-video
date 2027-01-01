package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.repository.resource.ResourceReadRepository;
import com.stonewu.fusion.service.resource.ResourceMutationObserver;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.service.resource.model.ResourceMutation;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Set;

import static com.stonewu.fusion.service.canvas.model.CanvasValueType.*;

@Component
@RequiredArgsConstructor
public class HealthResourceObserver implements ResourceMutationObserver {
    private final HealthReviewBoundary health;
    private final ResourceReadRepository resources;

    @Override
    public void validateAndApply(ResourceMutation mutation, ResourceCommandContext context) {
        for (var change : mutation.changes()) {
            if (!change.deleted() && Set.of(PROJECT, ASSET, ASSET_ITEM, SCRIPT, SCRIPT_EPISODE, SCRIPT_SCENE, STORYBOARD,
                    STORYBOARD_EPISODE, STORYBOARD_SCENE, SHOT).contains(change.resourceType())) {
                var row = resources.require(change.resourceType(), change.resourceId(), false);
                if (row.projectId() != null) {
                    health.observe(row.projectId(), change.resourceType().name(), resources.data(row));
                }
            }
        }
    }
}

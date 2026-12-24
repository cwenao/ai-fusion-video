package com.stonewu.fusion.service.generation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.service.ai.ToolExecutionContext;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.MediaResourceQueries;
import com.stonewu.fusion.service.resource.ResourceQueryService;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.service.resource.model.ResourceHeader;
import com.stonewu.fusion.service.resource.model.ResourceSnapshot;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static com.stonewu.fusion.service.canvas.model.CanvasValueType.SHOT;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class ProjectGenerationToolScopeTests {
    private final CanvasActor actor = new CanvasActor(5L, null);
    private final ToolExecutionContext context = ToolExecutionContext.forInvocation(5L, 1, 5L,
            new ResourceCommandContext(actor, "agent", null, "child", "tool", "owner", 1L));
    private final CanvasJson json = new CanvasJson(new ObjectMapper());
    private final ResourceQueryService resources = mock(ResourceQueryService.class);
    private final ProjectGenerationToolScope tools = new ProjectGenerationToolScope(
            resources, mock(MediaResourceQueries.class), json);
    private final ProjectGenerationScope selected = videoScope(false);

    @Test
    void skipsUnauthorizedToolUseBeforeReadingAnotherProjectOrGeneratingForAnUnselectedShot() {
        assertThatThrownBy(() -> tools.check(selected, "get_project", Map.of("projectId", 44L), context))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> tools.check(selected, "generate_video", Map.of("reviewTargetId", 99L), context))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> tools.check(selected, "update_storyboard_item_video", Map.of("storyboardItemId", 31L), context))
                .isInstanceOf(BusinessException.class);
        verifyNoInteractions(resources);
    }

    @Test
    void rechecksSceneMembershipAndRequiresExplicitReplacementOfAnExistingVideo() {
        var header = new ResourceHeader(SHOT, 31L, 11L, 1, false);
        var shot = json.object(Map.of("storyboardSceneId", 26, "generatedVideoUrl", "https://example.com/video.mp4"));
        when(resources.get(SHOT, 31L, actor)).thenReturn(new ResourceSnapshot(header, shot));
        var args = Map.<String, Object>of("reviewTargetId", 31L);
        assertThatThrownBy(() -> tools.check(videoScope(true), "generate_video", args, context))
                .hasMessageContaining("移出");
        shot.put("storyboardSceneId", 25);
        assertThatThrownBy(() -> tools.check(selected, "generate_video", args, context))
                .hasMessageContaining("已有成品");
        assertThatCode(() -> tools.check(videoScope(true), "generate_video", args, context)).doesNotThrowAnyException();
    }

    private ProjectGenerationScope videoScope(boolean regenerate) {
        return new ProjectGenerationScope(11L, ProjectMediaPipeline.VIDEO, 25L, List.of(31L), regenerate, "request", "web:u:1:t:0");
    }
}

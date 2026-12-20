package com.stonewu.fusion.mapper.resource;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.stonewu.fusion.service.canvas.model.CanvasValueType;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Map;
import java.util.List;
import java.util.Set;

@Mapper
public interface ResourceReadMapper {
    record Header(long id, int version, boolean deleted, Long projectId) {
    }

    Header header(@Param("type") CanvasValueType type, @Param("id") long id,
                  @Param("historical") boolean historical, @Param("includeDeleted") boolean includeDeleted,
                  @Param("lock") boolean lock);

    List<Header> eventHeaders(@Param("type") CanvasValueType type, @Param("ids") Set<Long> ids);

    Map<String, Object> data(@Param("type") CanvasValueType type, @Param("id") long id, @Param("version") int version);

    Map<String, Object> raw(@Param("type") CanvasValueType type, @Param("id") long id, @Param("lock") boolean lock);

    record WorkspaceSummary(String name, int version, long scriptEpisodeCount, long scriptSceneCount,
                            long episodeCount, long sceneCount, long itemCount) {
    }

    WorkspaceSummary workspaceSummary(@Param("projectId") long projectId, @Param("scriptId") Long scriptId,
                                      @Param("storyboardId") Long storyboardId);

    List<Map<String, Object>> episodeScenes(@Param("episodeId") long episodeId);

    List<Map<String, Object>> scriptScenes(@Param("scriptId") long scriptId);

    Long currentStoryboard(@Param("projectId") long projectId);

    List<Long> storyboardChildren(@Param("type") CanvasValueType type, @Param("parentType") CanvasValueType parentType,
                                  @Param("parentId") long parentId, @Param("page") IPage<Long> page);

    List<Map<String, Object>> storyboardChildData(@Param("type") CanvasValueType type,
                                                @Param("parentType") CanvasValueType parentType,
                                                @Param("parentId") long parentId);

    long countStoryboardChildren(@Param("type") CanvasValueType type, @Param("storyboardId") long storyboardId);

    record ShotCount(Long episodeId, Long sceneId, long itemCount, long missingSceneCount) {
    }

    List<ShotCount> storyboardShotCounts(@Param("storyboardId") long storyboardId);

    List<Header> stageResources(@Param("type") CanvasValueType type, @Param("projectId") long projectId);

    List<Header> lockProjectResources(@Param("type") CanvasValueType type, @Param("projectId") long projectId);
}

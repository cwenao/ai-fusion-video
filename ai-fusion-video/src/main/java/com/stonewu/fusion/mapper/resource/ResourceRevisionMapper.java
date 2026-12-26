package com.stonewu.fusion.mapper.resource;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import com.stonewu.fusion.entity.resource.ResourceRevisionEntity;
import com.stonewu.fusion.service.storyboard.dto.ShotVideoChange;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface ResourceRevisionMapper extends BaseMapper<ResourceRevisionEntity> {
    ResourceRevisionEntity batchVideoWriteback(@Param("project") long project, @Param("shot") long shot,
                                               @Param("version") int version, @Param("run") String run,
                                               @Param("parentKind") String parentKind, @Param("parentId") long parentId);

    int capture(@Param("row") ResourceRevisionEntity row);

    record GenerationChange(String agentType, String parentRunId, Long userId, Long teamId, String frameType) {
    }

    record WritebackVersion(int version, Integer parentVersion) {
    }

    record PromptRevision(int version, String prompt, LocalDateTime replacedAt) {
    }

    List<PromptRevision> shotPromptHistory(@Param("id") long id, @Param("field") String field,
                                         @Param("through") int through);

    List<ShotVideoChange> shotVideoHistory(@Param("id") long id, @Param("through") int through);

    List<GenerationChange> generationChanges(@Param("type") String type, @Param("id") long id,
                                               @Param("after") int after, @Param("through") int through);

    WritebackVersion generationWritebackRequest(@Param("userId") long userId, @Param("requestId") String requestId);
}

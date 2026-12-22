package com.stonewu.fusion.mapper.supervision.phase2a;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase2a.TimelineManifestEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface TimelineManifestMapper extends BaseMapper<TimelineManifestEntity> {
    TimelineManifestEntity selectForUpdateByScope(@Param("projectId") Long projectId,
                                                  @Param("scopeKey") String scopeKey);

    TimelineManifestEntity selectForUpdateById(@Param("projectId") Long projectId,
                                               @Param("id") Long id);
}

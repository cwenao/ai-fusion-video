package com.stonewu.fusion.mapper.supervision.phase3a;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase3a.PerformanceDialogueTrackEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface PerformanceDialogueTrackMapper extends BaseMapper<PerformanceDialogueTrackEntity> {
    PerformanceDialogueTrackEntity selectForUpdate(@Param("projectId") Long projectId,
                                                   @Param("shotId") Long shotId);
}

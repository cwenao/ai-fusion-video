package com.stonewu.fusion.mapper.supervision.phase3a;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase3a.SoundscapeEpisodeMixPlanEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface SoundscapeEpisodeMixPlanMapper extends BaseMapper<SoundscapeEpisodeMixPlanEntity> {
    SoundscapeEpisodeMixPlanEntity selectForUpdate(@Param("projectId") Long projectId,
                                                   @Param("episodeId") Long episodeId);
}

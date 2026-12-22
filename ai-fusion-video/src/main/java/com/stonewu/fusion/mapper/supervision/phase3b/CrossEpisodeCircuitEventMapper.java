package com.stonewu.fusion.mapper.supervision.phase3b;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase3b.CrossEpisodeCircuitEventEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface CrossEpisodeCircuitEventMapper extends BaseMapper<CrossEpisodeCircuitEventEntity> {
    CrossEpisodeCircuitEventEntity selectByIdForUpdate(@Param("id") Long id);
}

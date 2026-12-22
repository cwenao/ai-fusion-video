package com.stonewu.fusion.mapper.supervision.phase2b;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase2b.TournamentSessionEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface TournamentSessionMapper extends BaseMapper<TournamentSessionEntity> {
    TournamentSessionEntity selectByIdForUpdate(@Param("id") Long id);
}

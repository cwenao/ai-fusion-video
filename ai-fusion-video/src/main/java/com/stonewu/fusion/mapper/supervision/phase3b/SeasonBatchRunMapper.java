package com.stonewu.fusion.mapper.supervision.phase3b;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase3b.SeasonBatchRunEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface SeasonBatchRunMapper extends BaseMapper<SeasonBatchRunEntity> {
    SeasonBatchRunEntity selectByIdForUpdate(@Param("id") Long id);

    long databaseSeconds();

    SeasonBatchRunEntity takeBatch();
}

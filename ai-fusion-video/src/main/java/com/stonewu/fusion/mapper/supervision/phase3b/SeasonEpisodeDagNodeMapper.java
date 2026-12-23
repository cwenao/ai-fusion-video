package com.stonewu.fusion.mapper.supervision.phase3b;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase3b.SeasonEpisodeDagNodeEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface SeasonEpisodeDagNodeMapper extends BaseMapper<SeasonEpisodeDagNodeEntity> {
    SeasonEpisodeDagNodeEntity selectByIdForUpdate(@Param("id") Long id);

    List<SeasonEpisodeDagNodeEntity> selectBatchNodesForUpdate(@Param("batchId") Long batchId);
}

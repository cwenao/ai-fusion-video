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

    SeasonEpisodeDagNodeEntity takeNode(long batch);

    int claim(@Param("id") long id, @Param("epoch") long epoch);

    int heartbeat(@Param("node") SeasonEpisodeDagNodeEntity node);

    int finish(@Param("node") SeasonEpisodeDagNodeEntity node, @Param("state") String state,
               @Param("progress") String progress, @Param("retry") boolean retry,
               @Param("decision") Long decision);
}

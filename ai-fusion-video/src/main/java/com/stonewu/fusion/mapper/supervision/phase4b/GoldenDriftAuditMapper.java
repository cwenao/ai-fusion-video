package com.stonewu.fusion.mapper.supervision.phase4b;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase4b.GoldenDriftAuditEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface GoldenDriftAuditMapper extends BaseMapper<GoldenDriftAuditEntity> {
    int insertIgnoreIfAbsent(@Param("projectId") Long projectId,
                             @Param("episodeNo") Integer episodeNo,
                             @Param("baselineEpisodeNo") Integer baselineEpisodeNo);

    GoldenDriftAuditEntity selectForUpdate(@Param("projectId") Long projectId,
                                           @Param("episodeNo") Integer episodeNo);
}

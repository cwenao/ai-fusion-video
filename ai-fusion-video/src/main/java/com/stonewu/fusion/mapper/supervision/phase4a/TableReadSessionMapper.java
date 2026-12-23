package com.stonewu.fusion.mapper.supervision.phase4a;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase4a.TableReadSessionEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface TableReadSessionMapper extends BaseMapper<TableReadSessionEntity> {
    int insertIgnoreIfAbsent(@Param("projectId") Long projectId,
                             @Param("episodeId") Long episodeId);

    TableReadSessionEntity selectForUpdate(@Param("projectId") Long projectId,
                                           @Param("episodeId") Long episodeId);
}

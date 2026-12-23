package com.stonewu.fusion.mapper.supervision.phase4a;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase4a.MangaFxLayerSpecEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface MangaFxLayerSpecMapper extends BaseMapper<MangaFxLayerSpecEntity> {
    int insertIgnoreIfAbsent(@Param("projectId") Long projectId,
                             @Param("shotId") Long shotId);

    MangaFxLayerSpecEntity selectForUpdate(@Param("projectId") Long projectId,
                                           @Param("shotId") Long shotId);
}

package com.stonewu.fusion.mapper.supervision.phase4b;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase4b.RetentionTelemetryCurveEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface RetentionTelemetryCurveMapper extends BaseMapper<RetentionTelemetryCurveEntity> {
    int insertIgnoreIfAbsent(@Param("projectId") Long projectId,
                             @Param("episodeId") Long episodeId,
                             @Param("platformProfile") String platformProfile);

    RetentionTelemetryCurveEntity selectForUpdate(@Param("projectId") Long projectId,
                                                  @Param("episodeId") Long episodeId,
                                                  @Param("platformProfile") String platformProfile);
}

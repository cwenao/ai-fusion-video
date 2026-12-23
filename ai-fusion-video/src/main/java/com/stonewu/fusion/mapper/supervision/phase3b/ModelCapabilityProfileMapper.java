package com.stonewu.fusion.mapper.supervision.phase3b;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase3b.ModelCapabilityProfileEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface ModelCapabilityProfileMapper extends BaseMapper<ModelCapabilityProfileEntity> {
    ModelCapabilityProfileEntity selectByIdForUpdate(@Param("id") Long id);

    ModelCapabilityProfileEntity selectByKeyForUpdate(@Param("projectId") Long projectId,
                                                      @Param("modelCode") String modelCode,
                                                      @Param("generationMode") String generationMode);

    int insertIgnoreIfAbsent(ModelCapabilityProfileEntity entity);
}

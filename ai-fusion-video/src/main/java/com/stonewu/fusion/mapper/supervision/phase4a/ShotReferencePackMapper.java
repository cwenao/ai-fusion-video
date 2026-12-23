package com.stonewu.fusion.mapper.supervision.phase4a;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase4a.ShotReferencePackEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface ShotReferencePackMapper extends BaseMapper<ShotReferencePackEntity> {
    int insertIgnoreIfAbsent(@Param("projectId") Long projectId,
                             @Param("shotId") Long shotId);

    ShotReferencePackEntity selectForUpdate(@Param("projectId") Long projectId,
                                            @Param("shotId") Long shotId);
}

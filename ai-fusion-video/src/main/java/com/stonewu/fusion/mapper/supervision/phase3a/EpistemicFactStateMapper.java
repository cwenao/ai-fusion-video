package com.stonewu.fusion.mapper.supervision.phase3a;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase3a.EpistemicFactStateEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface EpistemicFactStateMapper extends BaseMapper<EpistemicFactStateEntity> {
    EpistemicFactStateEntity selectForUpdate(@Param("projectId") Long projectId,
                                             @Param("factCode") String factCode,
                                             @Param("characterAssetId") Long characterAssetId);
}

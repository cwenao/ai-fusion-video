package com.stonewu.fusion.mapper.supervision.phase4b;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase4b.ReleasePackageBundleEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface ReleasePackageBundleMapper extends BaseMapper<ReleasePackageBundleEntity> {
    int insertIgnoreIfAbsent(@Param("projectId") Long projectId,
                             @Param("episodeId") Long episodeId,
                             @Param("platformProfile") String platformProfile,
                             @Param("masterVideoMediaId") String masterVideoMediaId);

    ReleasePackageBundleEntity selectForUpdate(@Param("projectId") Long projectId,
                                               @Param("episodeId") Long episodeId,
                                               @Param("platformProfile") String platformProfile);
}

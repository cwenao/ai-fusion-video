package com.stonewu.fusion.mapper.supervision.phase3a;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase3a.NarrativeEpisodeContractEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface NarrativeEpisodeContractMapper extends BaseMapper<NarrativeEpisodeContractEntity> {
    NarrativeEpisodeContractEntity selectForUpdate(@Param("projectId") Long projectId,
                                                   @Param("episodeNumber") Integer episodeNumber);
}

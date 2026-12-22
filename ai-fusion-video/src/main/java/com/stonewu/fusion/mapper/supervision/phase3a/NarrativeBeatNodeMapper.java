package com.stonewu.fusion.mapper.supervision.phase3a;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase3a.NarrativeBeatNodeEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface NarrativeBeatNodeMapper extends BaseMapper<NarrativeBeatNodeEntity> {
    NarrativeBeatNodeEntity selectForUpdate(@Param("projectId") Long projectId,
                                            @Param("episodeNumber") Integer episodeNumber,
                                            @Param("beatOrder") Integer beatOrder);
}

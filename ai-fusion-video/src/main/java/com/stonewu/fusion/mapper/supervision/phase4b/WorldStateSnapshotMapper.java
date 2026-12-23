package com.stonewu.fusion.mapper.supervision.phase4b;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase4b.WorldStateSnapshotEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface WorldStateSnapshotMapper extends BaseMapper<WorldStateSnapshotEntity> {
    int insertIgnoreIfAbsent(@Param("projectId") Long projectId,
                             @Param("episodeNo") Integer episodeNo,
                             @Param("boundaryType") String boundaryType,
                             @Param("entityKey") String entityKey,
                             @Param("stateHash") String stateHash);

    WorldStateSnapshotEntity selectForUpdate(@Param("projectId") Long projectId,
                                             @Param("episodeNo") Integer episodeNo,
                                             @Param("boundaryType") String boundaryType,
                                             @Param("entityKey") String entityKey);
}

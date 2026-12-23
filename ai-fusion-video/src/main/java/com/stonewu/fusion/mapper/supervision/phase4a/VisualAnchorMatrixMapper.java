package com.stonewu.fusion.mapper.supervision.phase4a;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase4a.VisualAnchorMatrixEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface VisualAnchorMatrixMapper extends BaseMapper<VisualAnchorMatrixEntity> {
    int insertIgnoreIfAbsent(@Param("projectId") Long projectId,
                             @Param("targetKind") String targetKind,
                             @Param("targetId") Long targetId);

    VisualAnchorMatrixEntity selectForUpdate(@Param("projectId") Long projectId,
                                             @Param("targetKind") String targetKind,
                                             @Param("targetId") Long targetId);
}

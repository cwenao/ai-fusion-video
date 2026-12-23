package com.stonewu.fusion.mapper.supervision.phase4a;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase4a.ScaleLineupBoardEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface ScaleLineupBoardMapper extends BaseMapper<ScaleLineupBoardEntity> {
    int insertIgnoreIfAbsent(@Param("projectId") Long projectId,
                             @Param("boardCode") String boardCode,
                             @Param("title") String title);

    ScaleLineupBoardEntity selectForUpdate(@Param("projectId") Long projectId,
                                           @Param("boardCode") String boardCode);
}

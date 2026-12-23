package com.stonewu.fusion.mapper.supervision.phase4b;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase4b.DirectorDirectiveEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface DirectorDirectiveMapper extends BaseMapper<DirectorDirectiveEntity> {
    DirectorDirectiveEntity selectByIdForUpdate(@Param("id") Long id);

    DirectorDirectiveEntity selectByCodeForUpdate(@Param("projectId") Long projectId,
                                                  @Param("directiveCode") String directiveCode);
}

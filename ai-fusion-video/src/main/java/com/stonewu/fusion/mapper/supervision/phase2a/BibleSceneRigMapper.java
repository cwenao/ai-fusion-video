package com.stonewu.fusion.mapper.supervision.phase2a;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase2a.BibleSceneRigEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface BibleSceneRigMapper extends BaseMapper<BibleSceneRigEntity> {
    BibleSceneRigEntity selectForUpdate(@Param("projectId") Long projectId,
                                        @Param("sceneId") Long sceneId);
}

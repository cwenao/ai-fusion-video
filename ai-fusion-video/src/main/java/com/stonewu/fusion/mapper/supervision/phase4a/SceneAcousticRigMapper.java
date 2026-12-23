package com.stonewu.fusion.mapper.supervision.phase4a;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase4a.SceneAcousticRigEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface SceneAcousticRigMapper extends BaseMapper<SceneAcousticRigEntity> {
    int insertIgnoreIfAbsent(@Param("projectId") Long projectId,
                             @Param("sceneId") Long sceneId);

    SceneAcousticRigEntity selectForUpdate(@Param("projectId") Long projectId,
                                           @Param("sceneId") Long sceneId);
}

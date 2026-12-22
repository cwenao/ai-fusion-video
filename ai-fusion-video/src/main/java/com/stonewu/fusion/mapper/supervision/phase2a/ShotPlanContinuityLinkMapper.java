package com.stonewu.fusion.mapper.supervision.phase2a;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase2a.ShotPlanContinuityLinkEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface ShotPlanContinuityLinkMapper extends BaseMapper<ShotPlanContinuityLinkEntity> {
    ShotPlanContinuityLinkEntity selectForUpdate(@Param("projectId") Long projectId,
                                                 @Param("fromShotId") Long fromShotId,
                                                 @Param("toShotId") Long toShotId);
}

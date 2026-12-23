package com.stonewu.fusion.mapper.supervision.phase4a;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase4a.SubShotSurgeryPlanEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface SubShotSurgeryPlanMapper extends BaseMapper<SubShotSurgeryPlanEntity> {
    SubShotSurgeryPlanEntity selectByIdForUpdate(@Param("projectId") Long projectId,
                                                 @Param("planId") Long planId);
}

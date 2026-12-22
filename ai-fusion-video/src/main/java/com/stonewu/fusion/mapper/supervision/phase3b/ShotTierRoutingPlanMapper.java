package com.stonewu.fusion.mapper.supervision.phase3b;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase3b.ShotTierRoutingPlanEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface ShotTierRoutingPlanMapper extends BaseMapper<ShotTierRoutingPlanEntity> {
    ShotTierRoutingPlanEntity selectByProjectAndShotForUpdate(@Param("projectId") Long projectId,
                                                             @Param("shotId") Long shotId);

    int insertIgnoreIfAbsent(ShotTierRoutingPlanEntity entity);
}

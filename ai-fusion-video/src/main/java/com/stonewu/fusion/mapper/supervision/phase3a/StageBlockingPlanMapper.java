package com.stonewu.fusion.mapper.supervision.phase3a;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase3a.StageBlockingPlanEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface StageBlockingPlanMapper extends BaseMapper<StageBlockingPlanEntity> {
    StageBlockingPlanEntity selectForUpdate(@Param("projectId") Long projectId,
                                            @Param("shotId") Long shotId);
}

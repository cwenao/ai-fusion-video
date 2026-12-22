package com.stonewu.fusion.mapper.supervision.phase3b;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase3b.AutonomyGovernancePolicyEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface AutonomyGovernancePolicyMapper extends BaseMapper<AutonomyGovernancePolicyEntity> {
    AutonomyGovernancePolicyEntity selectByProjectForUpdate(@Param("projectId") Long projectId);

    int insertIgnoreIfAbsent(@Param("projectId") Long projectId,
                             @Param("mandatoryHumanGatesJson") String mandatoryHumanGatesJson);
}

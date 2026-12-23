package com.stonewu.fusion.mapper.supervision.phase4b;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase4b.AgentWorkbenchSessionEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface AgentWorkbenchSessionMapper extends BaseMapper<AgentWorkbenchSessionEntity> {
    AgentWorkbenchSessionEntity selectByIdForUpdate(@Param("id") Long id);
}

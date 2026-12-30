package com.stonewu.fusion.mapper.supervision.phase4b;

import java.util.List;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase4b.AgentWorkbenchSessionEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface AgentWorkbenchSessionMapper extends BaseMapper<AgentWorkbenchSessionEntity> {
    boolean live(@Param("id") long id);

    List<Long> handoverIds(@Param("project") long project, @Param("principal") String principal);

    AgentWorkbenchSessionEntity selectByIdForUpdate(@Param("id") Long id);
}

package com.stonewu.fusion.mapper.supervision.phase2b;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase2b.EventConsumerCursorEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface EventConsumerCursorMapper extends BaseMapper<EventConsumerCursorEntity> {
    int upsertMonotonicCursor(@Param("projectId") Long projectId,
                              @Param("consumerId") String consumerId,
                              @Param("lastEventId") long lastEventId);
}

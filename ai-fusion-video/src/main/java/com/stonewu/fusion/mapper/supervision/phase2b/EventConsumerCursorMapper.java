package com.stonewu.fusion.mapper.supervision.phase2b;

import java.util.List;
import java.util.Map;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase2b.EventConsumerCursorEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface EventConsumerCursorMapper extends BaseMapper<EventConsumerCursorEntity> {
    int fence(long projectId);

    int published(long projectId, long eventId);

    int remember(long projectId, String consumerId, long start, long end);

    long latest(long projectId);

    Long oldest(long projectId);

    boolean pruned(long projectId, long oldest);

    long confirmed(long projectId, String consumerId);

    List<Long> shots(long projectId, long cursor, int limit);

    List<Map<String, Object>> page(long projectId, String kind, Long runId, long cursor, int limit);

    List<Map<String, Object>> totals(long projectId, Long runId);

    int upsertMonotonicCursor(@Param("projectId") Long projectId,
                              @Param("consumerId") String consumerId,
                              @Param("lastEventId") long lastEventId);
}

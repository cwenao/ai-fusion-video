package com.stonewu.fusion.mapper.supervision.phase2b;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase2b.EventOutboxEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface EventOutboxMapper extends BaseMapper<EventOutboxEntity> {
    List<EventOutboxEntity> selectPendingBatchForUpdateSkipLocked(
            @Param("projectId") Long projectId,
            @Param("limit") int limit,
            @Param("staleBefore") LocalDateTime staleBefore);

    EventOutboxEntity selectByIdForUpdate(@Param("id") Long id);
}

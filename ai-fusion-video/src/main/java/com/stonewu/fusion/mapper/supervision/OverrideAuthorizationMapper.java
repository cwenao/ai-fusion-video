package com.stonewu.fusion.mapper.supervision;

import java.time.LocalDateTime;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.OverrideAuthorizationEntity;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface OverrideAuthorizationMapper extends BaseMapper<OverrideAuthorizationEntity> {
    int consume(long id);
    LocalDateTime databaseTime();
}

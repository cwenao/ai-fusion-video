package com.stonewu.fusion.mapper.supervision;

import java.time.LocalDateTime;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.TargetLeaseEntity;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface TargetLeaseMapper extends BaseMapper<TargetLeaseEntity> {
    LocalDateTime databaseTime();
}

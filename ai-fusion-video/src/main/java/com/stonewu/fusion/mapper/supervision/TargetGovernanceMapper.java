package com.stonewu.fusion.mapper.supervision;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.TargetGovernanceEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface TargetGovernanceMapper extends BaseMapper<TargetGovernanceEntity> {
    int insertIgnoreIfAbsent(@Param("projectId") Long projectId,
                             @Param("targetKind") String targetKind,
                             @Param("targetId") Long targetId);

    TargetGovernanceEntity selectForUpdate(@Param("projectId") Long projectId,
                                           @Param("targetKind") String targetKind,
                                           @Param("targetId") Long targetId);
}

package com.stonewu.fusion.mapper.supervision;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.TargetGovernanceEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Mapper
public interface TargetGovernanceMapper extends BaseMapper<TargetGovernanceEntity> {
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    int insertIgnoreIfAbsent(@Param("projectId") Long projectId,
                             @Param("targetKind") String targetKind,
                             @Param("targetId") Long targetId);

    TargetGovernanceEntity selectForUpdate(@Param("projectId") Long projectId,
                                           @Param("targetKind") String targetKind,
                                           @Param("targetId") Long targetId);
}

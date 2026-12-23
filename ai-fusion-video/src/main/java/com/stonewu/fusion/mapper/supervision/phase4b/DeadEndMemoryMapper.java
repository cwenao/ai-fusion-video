package com.stonewu.fusion.mapper.supervision.phase4b;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase4b.DeadEndMemoryEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface DeadEndMemoryMapper extends BaseMapper<DeadEndMemoryEntity> {
    int insertIgnoreIfAbsent(@Param("projectId") Long projectId,
                             @Param("scopeTargetKey") String scopeTargetKey,
                             @Param("stageCode") String stageCode,
                             @Param("signatureHash") String signatureHash,
                             @Param("failedMutationSummary") String failedMutationSummary,
                             @Param("rejectionCode") String rejectionCode,
                             @Param("avoidanceDirective") String avoidanceDirective);

    DeadEndMemoryEntity selectForUpdate(@Param("projectId") Long projectId,
                                        @Param("scopeTargetKey") String scopeTargetKey,
                                        @Param("signatureHash") String signatureHash);
}

package com.stonewu.fusion.mapper.supervision.phase2b;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase2b.BudgetPoolAllocationEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface BudgetPoolAllocationMapper extends BaseMapper<BudgetPoolAllocationEntity> {
    int insertIgnoreIfAbsent(@Param("projectId") Long projectId,
                             @Param("explorationQuota") int explorationQuota,
                             @Param("productionQuota") int productionQuota);

    BudgetPoolAllocationEntity selectByProjectIdForUpdate(@Param("projectId") Long projectId);
}

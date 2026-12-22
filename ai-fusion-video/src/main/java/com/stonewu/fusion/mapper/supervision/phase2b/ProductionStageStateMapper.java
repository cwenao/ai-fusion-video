package com.stonewu.fusion.mapper.supervision.phase2b;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase2b.ProductionStageStateEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface ProductionStageStateMapper extends BaseMapper<ProductionStageStateEntity> {
    ProductionStageStateEntity selectByRunAndStageForUpdate(@Param("runId") Long runId,
                                                            @Param("stageCode") String stageCode);
}

package com.stonewu.fusion.mapper.supervision;

import java.util.List;
import com.stonewu.fusion.entity.supervision.ComputeLedgerEntity;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.DispatchPlan;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface DispatchPlanMapper extends BaseMapper<DispatchPlan> {
    List<ComputeLedgerEntity> refundableCredits();
}

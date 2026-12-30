package com.stonewu.fusion.mapper.supervision;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.GlobalBudgetPolicy;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface GlobalBudgetPolicyMapper extends BaseMapper<GlobalBudgetPolicy> {
    int adjust(long delta);
    int postActual(long delta);
    long committed();
    void beginConfiguration();
    long consumed();
}

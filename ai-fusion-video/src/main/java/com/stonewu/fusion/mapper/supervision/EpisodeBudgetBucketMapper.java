package com.stonewu.fusion.mapper.supervision;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.EpisodeBudgetBucket;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface EpisodeBudgetBucketMapper extends BaseMapper<EpisodeBudgetBucket> {
    long allocated(long project);
    boolean overdrawn(long project, long available);
    int spent(long project);
    Long forRun(long project, long run);
    Long forShot(long project, long shot);
}

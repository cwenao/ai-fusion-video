package com.stonewu.fusion.mapper.supervision.director;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.director.CritiqueRuleObservation;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface CritiqueRuleObservationMapper extends BaseMapper<CritiqueRuleObservation> {
    record Counts(long compliantCount, long evaluatedCount, long unverifiedCount) {
    }

    Counts counts(long project, long rule, Long episode, Long character);
}

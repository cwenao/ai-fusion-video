package com.stonewu.fusion.mapper.supervision.phase4b;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase4b.ExecutiveDecisionBriefEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface ExecutiveDecisionBriefMapper extends BaseMapper<ExecutiveDecisionBriefEntity> {
    int insertIgnoreIfAbsent(@Param("projectId") Long projectId,
                             @Param("decisionId") Long decisionId,
                             @Param("targetKey") String targetKey,
                             @Param("headlineConflict") String headlineConflict,
                             @Param("attemptsRootCause") String attemptsRootCause,
                             @Param("optionCardsJson") String optionCardsJson,
                             @Param("recommendedOptionCode") String recommendedOptionCode);

    ExecutiveDecisionBriefEntity selectForUpdate(@Param("projectId") Long projectId,
                                                 @Param("decisionId") Long decisionId);
}

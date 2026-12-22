package com.stonewu.fusion.mapper.supervision.phase3a;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase3a.StageKeyframeAnchorPairEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface StageKeyframeAnchorPairMapper extends BaseMapper<StageKeyframeAnchorPairEntity> {
    StageKeyframeAnchorPairEntity selectForUpdate(@Param("projectId") Long projectId,
                                                  @Param("shotId") Long shotId);
}

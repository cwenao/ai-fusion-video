package com.stonewu.fusion.mapper.supervision.phase2a;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase2a.VlmCriticReportEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface VlmCriticReportMapper extends BaseMapper<VlmCriticReportEntity> {
    VlmCriticReportEntity selectLatestForUpdate(@Param("projectId") Long projectId,
                                                @Param("targetKind") String targetKind,
                                                @Param("targetId") Long targetId);
}

package com.stonewu.fusion.mapper.supervision.director;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.director.ReshootFreeze;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

@Mapper
public interface ReshootFreezeMapper extends BaseMapper<ReshootFreeze> {
    void freeze(long project, String kind, long source, String ids);
    List<ReshootFreeze> intersecting(long project, String ids);
}

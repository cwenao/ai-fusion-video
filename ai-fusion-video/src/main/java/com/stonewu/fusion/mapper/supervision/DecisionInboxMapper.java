package com.stonewu.fusion.mapper.supervision;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.DecisionInboxEntity;
import org.apache.ibatis.annotations.Mapper;
import java.util.List;

@Mapper
public interface DecisionInboxMapper extends BaseMapper<DecisionInboxEntity> {
    List<DecisionInboxEntity> pendingExternal();
}

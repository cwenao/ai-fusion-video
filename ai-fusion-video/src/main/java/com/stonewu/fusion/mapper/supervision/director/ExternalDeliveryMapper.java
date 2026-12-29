package com.stonewu.fusion.mapper.supervision.director;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.director.ExternalDelivery;
import org.apache.ibatis.annotations.Mapper;
import java.util.List;

@Mapper
public interface ExternalDeliveryMapper extends BaseMapper<ExternalDelivery> {
    List<Long> due();
}

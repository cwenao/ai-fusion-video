package com.stonewu.fusion.mapper.supervision.phase2a;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase2a.VoiceCastBindingEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface VoiceCastBindingMapper extends BaseMapper<VoiceCastBindingEntity> {
    VoiceCastBindingEntity selectForUpdate(@Param("projectId") Long projectId,
                                           @Param("characterAssetId") Long characterAssetId);
}

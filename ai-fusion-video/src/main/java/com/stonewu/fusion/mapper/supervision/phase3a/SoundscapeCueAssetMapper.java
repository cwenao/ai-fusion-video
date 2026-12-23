package com.stonewu.fusion.mapper.supervision.phase3a;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase3a.SoundscapeCueAssetEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface SoundscapeCueAssetMapper extends BaseMapper<SoundscapeCueAssetEntity> {
    SoundscapeCueAssetEntity selectForUpdate(@Param("projectId") Long projectId,
                                             @Param("cueCode") String cueCode);

    int insertIgnoreIfAbsent(SoundscapeCueAssetEntity entity);
}

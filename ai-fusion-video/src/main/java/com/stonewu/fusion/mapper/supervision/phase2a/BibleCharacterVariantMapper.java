package com.stonewu.fusion.mapper.supervision.phase2a;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase2a.BibleCharacterVariantEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface BibleCharacterVariantMapper extends BaseMapper<BibleCharacterVariantEntity> {
    BibleCharacterVariantEntity selectForUpdate(@Param("projectId") Long projectId,
                                                @Param("characterAssetId") Long characterAssetId,
                                                @Param("variantCode") String variantCode);
}

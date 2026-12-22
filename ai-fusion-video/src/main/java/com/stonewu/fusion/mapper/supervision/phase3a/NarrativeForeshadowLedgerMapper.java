package com.stonewu.fusion.mapper.supervision.phase3a;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase3a.NarrativeForeshadowLedgerEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface NarrativeForeshadowLedgerMapper extends BaseMapper<NarrativeForeshadowLedgerEntity> {
    NarrativeForeshadowLedgerEntity selectForUpdate(@Param("projectId") Long projectId,
                                                    @Param("threadCode") String threadCode);
}

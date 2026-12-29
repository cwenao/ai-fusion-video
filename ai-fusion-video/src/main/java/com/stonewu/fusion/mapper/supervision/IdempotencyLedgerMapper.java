package com.stonewu.fusion.mapper.supervision;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.IdempotencyLedgerEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface IdempotencyLedgerMapper extends BaseMapper<IdempotencyLedgerEntity> {
    String directivePreview(@Param("project") long project, @Param("principal") String principal,
                            @Param("directive") String directive);

}

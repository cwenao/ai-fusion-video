package com.stonewu.fusion.mapper.supervision.phase4a;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase4a.VocalActingScoreEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface VocalActingScoreMapper extends BaseMapper<VocalActingScoreEntity> {
    int insertIgnoreIfAbsent(@Param("projectId") Long projectId,
                             @Param("episodeId") Long episodeId,
                             @Param("shotId") Long shotId,
                             @Param("lineIndex") Integer lineIndex,
                             @Param("dialogueText") String dialogueText,
                             @Param("emotionTag") String emotionTag);

    VocalActingScoreEntity selectForUpdate(@Param("projectId") Long projectId,
                                           @Param("shotId") Long shotId,
                                           @Param("lineIndex") Integer lineIndex);
}

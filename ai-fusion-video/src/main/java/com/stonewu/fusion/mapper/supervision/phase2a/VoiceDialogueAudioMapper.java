package com.stonewu.fusion.mapper.supervision.phase2a;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.phase2a.VoiceDialogueAudioEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface VoiceDialogueAudioMapper extends BaseMapper<VoiceDialogueAudioEntity> {
    VoiceDialogueAudioEntity selectForUpdate(@Param("projectId") Long projectId,
                                             @Param("shotId") Long shotId);
}

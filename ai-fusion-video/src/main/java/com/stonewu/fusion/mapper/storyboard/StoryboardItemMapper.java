package com.stonewu.fusion.mapper.storyboard;

import java.util.List;


import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface StoryboardItemMapper extends BaseMapper<StoryboardItem> {
    List<StoryboardItem> projectShots(@Param("projectId") long projectId);

    long totalDurationSeconds(@Param("storyboardId") long storyboardId);

    Long lockedVideoSource(@Param("projectId") Long projectId, @Param("mediaIds") List<String> mediaIds);

    List<StoryboardItem> episodeShots(@Param("episodeId") long episodeId);

    List<Long> composeClipIds(@Param("episodeId") long episodeId);
}

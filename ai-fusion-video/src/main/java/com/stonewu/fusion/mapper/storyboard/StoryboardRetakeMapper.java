package com.stonewu.fusion.mapper.storyboard;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.storyboard.StoryboardRetake;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface StoryboardRetakeMapper extends BaseMapper<StoryboardRetake> {
    record History(int version, String video, String poster, boolean generated) {
    }

    List<History> history(@Param("project") long project, @Param("shot") long shot);
}

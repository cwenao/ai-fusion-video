package com.stonewu.fusion.mapper.storyboard;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.storyboard.StoryboardRetake;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface StoryboardRetakeMapper extends BaseMapper<StoryboardRetake> {
    record History(int version, String video, String poster, boolean generated) {
    }

    record TaskStatus(String id, String state, boolean cancelled, String jobState, boolean permitHeld,
                      LocalDateTime updatedAt, long attempts, LocalDateTime submittedAt, String video) {
    }

    List<TaskStatus> tasks(@Param("project") long project, @Param("actor") long actor, @Param("ids") List<String> ids);

    long composeMillis(@Param("project") long project, @Param("actor") long actor, @Param("ids") List<String> ids);

    List<History> history(@Param("project") long project, @Param("shot") long shot);
}

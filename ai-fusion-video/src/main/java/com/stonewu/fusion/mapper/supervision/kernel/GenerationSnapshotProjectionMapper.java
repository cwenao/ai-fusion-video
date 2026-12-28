package com.stonewu.fusion.mapper.supervision.kernel;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.generation.AudioTask;
import com.stonewu.fusion.entity.supervision.kernel.GenerationSnapshotProjection;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface GenerationSnapshotProjectionMapper extends BaseMapper<GenerationSnapshotProjection> {
    List<String> unprojectedSubmissions(@Param("project") long project);

    List<AudioTask> unprojectedAudio(@Param("project") long project);
}

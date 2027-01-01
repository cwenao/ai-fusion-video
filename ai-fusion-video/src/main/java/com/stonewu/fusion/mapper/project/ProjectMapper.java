package com.stonewu.fusion.mapper.project;


import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.project.Project;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface ProjectMapper extends BaseMapper<Project> {

    List<String> reviewInputs(@Param("id") long id);

    List<String> cloudVideos(@Param("id") long id);

    Long latestFoodVeto(@Param("id") long id);

    Long lock(@Param("id") long id);

    Long lockActive(@Param("id") long id);
}

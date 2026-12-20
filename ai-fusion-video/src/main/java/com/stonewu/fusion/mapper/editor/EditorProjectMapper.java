package com.stonewu.fusion.mapper.editor;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.editor.EditorProject;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface EditorProjectMapper extends BaseMapper<EditorProject> {
    boolean hasStudioWork(@Param("project") long project);
}

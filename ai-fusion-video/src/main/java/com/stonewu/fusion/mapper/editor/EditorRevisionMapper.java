package com.stonewu.fusion.mapper.editor;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.editor.EditorRevision;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface EditorRevisionMapper extends BaseMapper<EditorRevision> {
    List<EditorRevision> sharedPrevis(@Param("project") long project, @Param("scene") long scene,
                                      @Param("version") int version, @Param("targets") String targets,
                                      @Param("before") Long before);
}

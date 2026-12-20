package com.stonewu.fusion.mapper.editor;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.editor.EditorJob;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface EditorJobMapper extends BaseMapper<EditorJob> {
    List<EditorJob> visible(@Param("project") long project, @Param("user") long user,
                            @Param("document") String document, @Param("after") String after);

    EditorJob next();

    int claim(String id);

    int renew(EditorJob job);

    int complete(EditorJob job);

    int cancel(EditorJob job);
}

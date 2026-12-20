package com.stonewu.fusion.mapper.editor;

import com.stonewu.fusion.service.editor.WritingRevisions.Material;

import com.stonewu.fusion.service.editor.WritingRevisions.ShotWindow;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.editor.EditorDocument;
import com.stonewu.fusion.service.editor.WritingRevisions.Impact;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface EditorDocumentMapper extends BaseMapper<EditorDocument> {
    List<String> versions(@Param("project") long project, @Param("editor") String editor);

    List<Material> materials(@Param("project") long project, @Param("assets") List<Long> assets,
                             @Param("offset") int offset);

    List<ShotWindow> windows(@Param("project") long project, @Param("episode") long episode,
                             @Param("offset") int offset, @Param("shots") List<String> shots);

    List<Impact> impacts(@Param("project") long project, @Param("episode") long episode);
}

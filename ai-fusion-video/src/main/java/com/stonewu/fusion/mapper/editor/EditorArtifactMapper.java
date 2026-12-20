package com.stonewu.fusion.mapper.editor;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.editor.EditorArtifact;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

@Mapper
public interface EditorArtifactMapper extends BaseMapper<EditorArtifact> {
    record Totals(long bytes, int pending) {
    }

    record Candidate(String id, String purpose, String headDigest) {
    }

    List<Candidate> unbound(@Param("project") long project, @Param("cutoff") LocalDateTime cutoff,
                            @Param("now") LocalDateTime now, @Param("after") String after,
                            @Param("ids") List<String> ids);

    boolean layerBound(@Param("project") long project, @Param("doc") String doc, @Param("object") String object);

    Totals usage(@Param("project") long project);

    Set<String> retained(@Param("project") long project, @Param("digests") List<String> digests);
}

package com.stonewu.fusion.mapper.project;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.project.McpProjectCredential;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import java.util.List;

@Mapper
public interface McpProjectCredentialMapper extends BaseMapper<McpProjectCredential> {
    List<String> activeStages(@Param("project") long project, @Param("principal") String principal);
}

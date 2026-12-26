package com.stonewu.fusion.mapper.supervision;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.stonewu.fusion.entity.supervision.ProjectBudgetEntity;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface ProjectBudgetMapper extends BaseMapper<ProjectBudgetEntity> {
    int insertIgnoreIfAbsent(@Param("projectId") Long projectId);

    ProjectBudgetEntity selectByProjectIdForUpdate(@Param("projectId") Long projectId);

    default ProjectBudgetEntity ensurePool(long project) {
        var query = Wrappers.<ProjectBudgetEntity>lambdaQuery().eq(ProjectBudgetEntity::getProjectId, project);
        var pool = selectOne(query);
        if (pool == null) {
            insertIgnoreIfAbsent(project);
            return selectByProjectIdForUpdate(project);
        }
        return pool;
    }
}

package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.entity.supervision.director.DirectorAudit;
import com.stonewu.fusion.repository.canvas.CanvasAccessRepository;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.mapper.supervision.director.DirectorAuditMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;

@Component
@RequiredArgsConstructor
public class DirectorAuditLog {
    private final DirectorAuditMapper mapper;
    private final CanvasAccessRepository access;

    @Transactional
    public void externalCall(long project, CanvasActor actor) {
        // 全项目凭证的请求参数可能指向权限范围外的项目，不向该项目写入审计。
        if (access.project(project, actor).isPresent()) {
            append(project, project, "EXTERNAL_MCP", actor.userId(), 1);
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void append(long project, long subject, String operation, long actor, int version) {
        var row = new DirectorAudit();
        row.setProjectId(project);
        row.setSubjectId(subject);
        row.setOperation(operation);
        row.setActorId(actor);
        row.setVersion(version);
        row.setCreatedAt(LocalDateTime.now());
        mapper.insert(row);
    }
}

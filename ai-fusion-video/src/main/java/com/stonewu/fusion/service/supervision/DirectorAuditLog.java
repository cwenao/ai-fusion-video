package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.entity.supervision.director.DirectorAudit;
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

    @Transactional
    public void externalCall(long project, long actor) {
        append(project, project, "EXTERNAL_MCP", actor, 1);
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

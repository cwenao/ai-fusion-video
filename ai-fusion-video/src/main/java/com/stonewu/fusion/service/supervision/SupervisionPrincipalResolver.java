package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.service.canvas.CanvasAccessPolicy;
import com.stonewu.fusion.service.canvas.CanvasActorResolver;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.mcp.McpProjectCredentials;
import com.stonewu.fusion.service.supervision.runtime.ExecutionPrincipal;
import com.stonewu.fusion.service.supervision.runtime.PrincipalScope;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class SupervisionPrincipalResolver {
    private final CanvasActorResolver actors;
    private final CanvasAccessPolicy access;
    private final ObjectProvider<McpProjectCredentials> credentials;

    public ExecutionPrincipal require(long projectId, boolean write) {
        var binding = PrincipalScope.current();
        if (binding != null) {
            var principal = binding.principal();
            var actor = new CanvasActor(principal.userId(), principal.teamId());
            if (principal.credentialId() != null) {
                credentials.getObject().recheckPrincipal(principal.credentialId(), projectId, actor, write);
            } else if (write) {
                access.requireProjectEditor(projectId, actor);
            } else {
                access.requireProject(projectId, actor);
            }
            return principal;
        }
        var actor = actors.current();
        if (write) {
            access.requireProjectEditor(projectId, actor);
        } else {
            access.requireProject(projectId, actor);
        }
        return new ExecutionPrincipal(actor.userId(), actor.teamId(), null);
    }

    public boolean canForceRelease(long projectId, ExecutionPrincipal principal) {
        return principal.credentialId() == null && access.canManageProject(projectId,
                new CanvasActor(principal.userId(), principal.teamId()));
    }
}

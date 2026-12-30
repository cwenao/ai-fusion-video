package com.stonewu.fusion.service.mcp;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.enums.ai.AiModelTypeEnum;
import com.stonewu.fusion.service.ai.AiModelService;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.supervision.SupervisionRequestContext;
import com.stonewu.fusion.service.supervision.phase2a.OpenAiCompatibleVisionProvider;
import com.stonewu.fusion.service.supervision.runtime.ExecutionPrincipal;
import com.stonewu.fusion.service.supervision.runtime.PrincipalScope;
import com.stonewu.fusion.service.supervision.season.SeasonProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.*;

@Component
@ConditionalOnProperty(name = "app.project-mcp.enabled", havingValue = "true")
@RequiredArgsConstructor
class McpSeasonProvider implements SeasonProvider {
    private final McpProjectTools tools;
    private final McpProjectCredentials credentials;
    private final AiModelService models;
    private final OpenAiCompatibleVisionProvider vision;

    @Override
    public String visionVersion() {
        return vision.isAvailable() ? vision.evaluationVersion() : null;
    }

    @Override
    public Map<String, Long> models() {
        var result = new TreeMap<String, Long>();
        for (var type : List.of(AiModelTypeEnum.IMAGE, AiModelTypeEnum.TTS, AiModelTypeEnum.VIDEO, AiModelTypeEnum.CHAT)) {
            var model = models.getDefaultByType(type.getType());
            if (model != null) {
                result.put(type.name(), model.getId());
            }
        }
        return result;
    }

    @Override
    public ObjectNode perform(long project, ExecutionPrincipal principal, Action action, ObjectNode args) {
        var actor = new CanvasActor(principal.userId(), principal.teamId());
        credentials.recheckPrincipal(principal.credentialId(), project, actor, true);
        var grant = new McpProjectCredentials.Grant(principal.credentialId(), project, actor, McpProjectCredentials.READ_WRITE);
        var operation = McpProjectTool.valueOf(action.name());
        new McpFacet("", "", "", tools.activeStages(grant)).require(grant, operation, "");
        var target = credentials.authorizeProject(grant, project, operation.write);
        var scope = new SupervisionRequestContext.Scope(null, null, null, false, List.of(), false);
        return PrincipalScope.runWith(principal, null, () -> SupervisionRequestContext.runWith(scope,
                () -> tools.seasonAction(action, target, args)));
    }
}

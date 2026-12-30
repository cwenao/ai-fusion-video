package com.stonewu.fusion.service.mcp;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.JsonNode;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.supervision.kernel.GenerationSnapshotProjection;
import com.stonewu.fusion.mapper.supervision.kernel.GenerationSnapshotProjectionMapper;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.mapper.script.ScriptEpisodeMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.ShotTierRoutingPlanMapper;
import com.stonewu.fusion.service.supervision.ApprovalDependencyDigestService;
import com.stonewu.fusion.service.supervision.FormalAdmissionService;
import com.stonewu.fusion.service.canvas.CanvasJson;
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
    private final FormalAdmissionService admission;
    private final ScriptEpisodeMapper episodes;
    private final ShotTierRoutingPlanMapper routes;
    private final CanvasJson json;
    private final GenerationSnapshotProjectionMapper projections;

    @Override
    public List<String> storyBlockers(long project, long script, StoryboardEpisode episode) {
        var blockers = new ArrayList<String>();
        int number = episode.getEpisodeNumber();
        var source = episode.getScriptEpisodeId() == null ? null : episodes.selectById(episode.getScriptEpisodeId());
        if (source == null || !Objects.equals(source.getScriptId(), script)
                || !Objects.equals(source.getEpisodeNumber(), number)
                || source.getRawContent() == null || source.getRawContent().isBlank()) {
            blockers.add("请关联第 " + number + " 集剧本正文");
        }
        if (!admission.epistemic(project, number)) {
            blockers.add("请完成第 " + number + " 集节拍和叙事审核");
        }
        if (!admission.continuous(project, number)) {
            blockers.add("请核对第 " + number + " 集世界状态连续性");
        }
        return blockers;
    }

    @Override
    public void lockRoutes(long project, JsonNode artifacts) {
        var shots = new TreeSet<Long>();
        artifacts.fieldNames().forEachRemaining(id -> shots.add(Long.valueOf(id)));
        for (var id : shots) {
            var proof = artifacts.required(id.toString());
            var plan = routes.selectByProjectAndShotForUpdate(project, id);
            if (plan == null || !Objects.equals(plan.getPlanVersion(), proof.required("planVersion").longValue())
                    || !Objects.equals(plan.getTargetVersion(), proof.required("inputVersion").intValue())
                    || !plan.getSelectedGenerationMode().equals(proof.required("generationMode").asText())
                    || !ApprovalDependencyDigestService.routingDigest(json, plan).equals(plan.getRoutingDigest())) {
                throw ApprovalDependencyDigestService.stale();
            }
        }
    }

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
        if (action == Action.GENERATION_GET && args.has("runId")) {
            long run = args.remove("productionRunId").longValue();
            long epoch = args.remove("runEpoch").longValue();
            long shot = args.remove("shotId").longValue();
            var output = projections.selectOne(Wrappers.<GenerationSnapshotProjection>lambdaQuery()
                    .eq(GenerationSnapshotProjection::getProjectId, project)
                    .eq(GenerationSnapshotProjection::getProductionRunId, run)
                    .eq(GenerationSnapshotProjection::getRunEpoch, epoch)
                    .eq(GenerationSnapshotProjection::getAgentRunId, args.required("runId").asText())
                    .eq(GenerationSnapshotProjection::getTargetKind, "SHOT")
                    .eq(GenerationSnapshotProjection::getTargetId, shot)
                    .eq(GenerationSnapshotProjection::getSource, "PROJECT")
                    .eq(GenerationSnapshotProjection::getModality, "VIDEO")
                    .eq(GenerationSnapshotProjection::getStage, "WRITEBACK")
                    .eq(GenerationSnapshotProjection::getStatus, "SUCCEEDED"));
            if (output != null) {
                return json.object(Map.of("status", output.getStatus(), "terminal", true,
                        "mediaResourceIds", json.read(output.getArtifactMediaIdsJson(), JsonNode.class)));
            }
            var agent = PrincipalScope.runWith(principal, null, () -> SupervisionRequestContext.runWith(scope,
                    () -> tools.seasonAction(action, target, args)));
            if (agent.path("terminal").asBoolean() && !"COMPLETED".equals(agent.path("status").asText())) {
                return agent;
            }
            return json.object(Map.of("terminal", false));
        }
        return PrincipalScope.runWith(principal, null, () -> SupervisionRequestContext.runWith(scope,
                () -> tools.seasonAction(action, target, args)));
    }
}

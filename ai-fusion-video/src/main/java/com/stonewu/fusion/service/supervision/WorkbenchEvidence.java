package com.stonewu.fusion.service.supervision;

import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import com.stonewu.fusion.mapper.storyboard.StoryboardSceneMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.ReleasePackageBundleMapper;
import com.stonewu.fusion.entity.supervision.phase4b.ReleasePackageBundleEntity;
import com.stonewu.fusion.mapper.supervision.phase4b.GoldenDriftAuditMapper;
import com.stonewu.fusion.entity.supervision.phase4b.GoldenDriftAuditEntity;
import com.stonewu.fusion.mapper.supervision.phase2b.RepairPrescriptionMapper;
import com.stonewu.fusion.entity.supervision.phase2b.RepairPrescriptionEntity;
import com.stonewu.fusion.mapper.supervision.phase2a.VlmCriticReportMapper;
import com.stonewu.fusion.entity.supervision.phase2a.VlmCriticReportEntity;
import com.stonewu.fusion.mapper.supervision.MediaPrecheckMapper;
import com.stonewu.fusion.entity.supervision.MediaPrecheckEntity;
import com.stonewu.fusion.mapper.supervision.phase4b.DeadEndMemoryMapper;
import com.stonewu.fusion.entity.supervision.phase4b.DeadEndMemoryEntity;
import com.stonewu.fusion.mapper.supervision.phase2a.BibleSceneRigMapper;
import com.stonewu.fusion.entity.supervision.phase2a.BibleSceneRigEntity;
import com.stonewu.fusion.mapper.supervision.phase3a.StageBlockingPlanMapper;
import com.stonewu.fusion.entity.supervision.phase3a.StageBlockingPlanEntity;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.supervision.phase4b.AgentWorkbenchSessionEntity;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.phase2a.StoryboardPacingPlannerService;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.service.supervision.phase3b.Phase3bOwnershipHelper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class WorkbenchEvidence {
    @Autowired
    private StoryboardSceneMapper scenes;

    private final FormalAdmissionService admission;
    private final Phase3bOwnershipHelper ownership;
    private final StoryboardItemMapper shots;
    private final StoryboardPacingPlannerService pacing;
    private final CanvasJson json;
    private final StageBlockingPlanMapper blocking;
    private final BibleSceneRigMapper rigs;
    private final DeadEndMemoryMapper memories;
    private final MediaPrecheckMapper checks;
    private final VlmCriticReportMapper critics;
    private final RepairPrescriptionMapper repairs;
    private final GoldenDriftAuditMapper drift;
    private final ReleasePackageBundleMapper bundles;

    public void verify(AgentWorkbenchSessionEntity session, CanonicalTargetKey.DirtyTargetRef ref,
                       List<String> checklist) {
        long project = session.getProjectId();
        if (checklist == null || checklist.isEmpty() || session.getStageCode() == null) {
            throw SupervisionException.invalid("工作台缺少有效的阶段清单");
        }
        if (TargetKinds.STORYBOARD_EPISODE.equals(ref.targetKind())
                && ownership.findOwnedStoryboardEpisode(project, ref.targetId()) == null) {
            throw SupervisionException.notFound("分集已删除");
        }
        if (TargetKinds.STORYBOARD_SCENE.equals(ref.targetKind()) && scenes.selectById(ref.targetId()) == null) {
            throw SupervisionException.notFound("场次已删除");
        }
        var items = switch (ref.targetKind()) {
            case TargetKinds.SHOT -> List.of(admission.owned(project, ref.targetId()));
            case TargetKinds.STORYBOARD_EPISODE -> shots.episodeShots(ref.targetId());
            case TargetKinds.STORYBOARD_SCENE -> shots.selectList(Wrappers.<StoryboardItem>lambdaQuery()
                    .eq(StoryboardItem::getStoryboardSceneId, ref.targetId()));
            default -> List.<StoryboardItem>of();
        };
        var missing = new LinkedHashSet<String>();
        // 剧本和资产阶段尚无镜头，镜头引用、布景校验在建立镜头后才有适用对象。
        if (items.isEmpty() && Set.of("SCRIPT", "ASSET_ANCHOR").contains(session.getStageCode())) {
            return;
        }
        if (items.isEmpty()) {
            missing.addAll(checklist);
        }
        for (var shot : items) {
            long id = shot.getId();
            var episode = admission.episode(project, shot);
            int number = episode.getEpisodeNumber();
            Long scene = shot.getStoryboardSceneId();
            switch (session.getStageCode()) {
                case "VIDEO_SUBMIT" -> {
                    missing.addAll(admission.missing(project, shot));
                    var check = checks.selectOne(query(project, "target_id", id, new MediaPrecheckEntity())
                            .eq("target_kind", TargetKinds.SHOT));
                    var critic = critics.selectOne(query(project, "target_id", id, new VlmCriticReportEntity())
                            .eq("target_kind", TargetKinds.SHOT));
                    if (check == null || !Integer.valueOf(1).equals(check.getPassed())) {
                        missing.add("PRECHECK_PASSED");
                    }
                    if (critic == null || !"PASS".equals(critic.getVerdict()) || check == null
                            || critic.getMediaResourceId() == null
                            || !critic.getMediaResourceId().equals(check.getMediaResourceId())) {
                        missing.add("VLM_CRITIC_EVALUATED");
                    }
                }
                case "VIDEO_PROMPT" -> {
                    if (!admission.complete(project, shot)) {
                        missing.add("PROMPT_8DIM_COMPLETE");
                    }
                    if (session.getCompressedContextJson() == null) {
                        missing.add("DEAD_END_CHECKED");
                        continue;
                    }
                    var reviewed = json.read(session.getCompressedContextJson(), JsonNode.class).path("deadEndAvoidances");
                    var active = memories.selectList(Wrappers.<DeadEndMemoryEntity>lambdaQuery()
                            .eq(DeadEndMemoryEntity::getProjectId, project).eq(DeadEndMemoryEntity::getActive, 1)
                            .eq(DeadEndMemoryEntity::getScopeTargetKey, session.getScopeTargetKey()));
                    if (!reviewed.isArray() || active.stream().anyMatch(row -> !reviewed.toString().contains(
                            json.write("[" + row.getRejectionCode() + " x" + row.getHitCount() + "] "
                                    + row.getAvoidanceDirective())))) {
                        missing.add("DEAD_END_CHECKED");
                    }
                }
                case "SCRIPT" -> {
                    if (!admission.epistemic(project, number)) {
                        missing.addAll(checklist);
                    }
                }
                case "ASSET_ANCHOR" -> {
                    if (!admission.references(project, id)) {
                        missing.add("CHARACTER_VARIANT_BOUND");
                    }
                    if (scene == null || !rigs.exists(query(project, "scene_id", scene, new BibleSceneRigEntity()))) {
                        missing.add("SCENE_RIG_READY");
                    }
                }
                case "SHOT_PLAN" -> {
                    if (scene == null || !pacing.validateShotPlan(project,
                            new StoryboardPacingPlannerService.ShotPlanValidateRequest(scene, null, null)).passed()) {
                        missing.add("PACING_WINDOW_VALID");
                    }
                    var stage = blocking.selectOne(query(project, "shot_id", id, new StageBlockingPlanEntity()));
                    if (stage == null || !Integer.valueOf(1).equals(stage.getGeometricPassed())) {
                        missing.add("STAGE_AXIS_180_PASS");
                    }
                    if (!admission.continuous(project, number)) {
                        missing.add("WORLD_STATE_CONTINUITY_PASS");
                    }
                }
                case "SURGICAL_REPAIR" -> {
                    var repair = repairs.selectOne(query(project, "target_id", id, new RepairPrescriptionEntity())
                            .eq("target_kind", TargetKinds.SHOT));
                    if (repair == null || !"APPLIED".equals(repair.getStatus()) || repair.getAcknowledgedBy() == null
                            || repair.getTimelinePatchJson() == null) {
                        missing.addAll(checklist);
                    }
                }
                case "MASTER_RELEASE" -> {
                    var audit = drift.selectOne(query(project, "episode_no", number, new GoldenDriftAuditEntity()));
                    if (audit == null || !Integer.valueOf(0).equals(audit.getAutopilotHalted())) {
                        missing.add("GOLDEN_DRIFT_SAFE");
                    }
                    var bundle = bundles.selectOne(query(project, "episode_id", episode.getId(),
                            new ReleasePackageBundleEntity()));
                    if (bundle == null || !Integer.valueOf(1).equals(bundle.getSafeZonePassed())
                            || !Integer.valueOf(1).equals(bundle.getAspectRatioMatched())) {
                        missing.add("SAFE_ZONE_PRECHECK_PASS");
                    }
                    if (bundle == null || bundle.getComplianceManifestJson() == null || !"PACKAGED".equals(bundle.getBundleStatus())
                            || !json.read(bundle.getComplianceManifestJson(), JsonNode.class).path("complianceClean").asBoolean()) {
                        missing.add("COMPLIANCE_CLEAN");
                    }
                }
                default -> throw SupervisionException.invalid("未知工作台工序");
            }
        }
        if (!missing.isEmpty()) {
            throw new SupervisionException(409, "GATE_CHECKLIST_INCOMPLETE", "请先完成工序审核",
                    Map.of("missingGates", missing));
        }
    }

    private <T> QueryWrapper<T> query(long project, String key, long id, T entity) {
        return Wrappers.query(entity).eq("project_id", project).eq(key, id).orderByDesc("id").last("LIMIT 1");
    }
}

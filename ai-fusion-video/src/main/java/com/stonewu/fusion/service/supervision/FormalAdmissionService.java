package com.stonewu.fusion.service.supervision;

import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Map;
import java.util.List;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.mapper.media.MediaResourceMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.phase2a.VideoPromptCompilerService;
import com.stonewu.fusion.entity.supervision.phase2a.PromptShotSpecEntity;
import com.stonewu.fusion.mapper.supervision.phase2a.PromptShotSpecMapper;
import com.stonewu.fusion.service.supervision.phase4b.AgentWorkbenchAndWorldContinuityService;
import com.stonewu.fusion.service.supervision.phase3a.NarrativeBeatEpistemicService;
import com.stonewu.fusion.entity.supervision.phase3a.NarrativeEpisodeContractEntity;
import com.stonewu.fusion.mapper.supervision.phase3a.NarrativeEpisodeContractMapper;
import com.stonewu.fusion.entity.supervision.phase4a.VisualAnchorMatrixEntity;
import com.stonewu.fusion.mapper.supervision.phase4a.VisualAnchorMatrixMapper;
import com.stonewu.fusion.entity.supervision.phase4a.ShotReferencePackEntity;
import com.stonewu.fusion.mapper.supervision.phase4a.ShotReferencePackMapper;
import com.stonewu.fusion.entity.supervision.phase4a.TableReadSessionEntity;
import com.stonewu.fusion.mapper.supervision.phase4a.TableReadSessionMapper;
import com.stonewu.fusion.entity.supervision.phase2a.TimelineManifestEntity;
import com.stonewu.fusion.mapper.supervision.phase2a.TimelineManifestMapper;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.mapper.storyboard.StoryboardSceneMapper;
import com.stonewu.fusion.service.supervision.phase3b.Phase3bOwnershipHelper;
import org.springframework.beans.factory.ObjectProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class FormalAdmissionService {
    private final Phase3bOwnershipHelper ownership;
    private final StoryboardSceneMapper scenes;
    private final TimelineManifestMapper manifests;
    private final DecisionInboxService decisions;
    private final TableReadSessionMapper reads;
    private final ApprovalDependencyDigestService evidence;
    private final ShotReferencePackMapper packs;
    private final VisualAnchorMatrixMapper anchors;
    private final NarrativeEpisodeContractMapper contracts;
    private final NarrativeBeatEpistemicService narrative;
    private final ObjectProvider<AgentWorkbenchAndWorldContinuityService> world;
    private final PromptShotSpecMapper specs;
    private final VideoPromptCompilerService prompts;
    private final MediaResourceMapper resources;
    private final CanvasJson json;
    private final CommercialAdmission commercial;

    public record Readiness(String shotId, int targetVersion, boolean passed, List<String> missingGates) {
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Readiness check(long project, long id) {
        var shot = owned(project, id);
        var missing = missing(project, shot);
        return new Readiness(Long.toString(id), shot.getVersion(), missing.isEmpty(), missing);
    }

    public StoryboardItem owned(long project, long id) {
        var shot = ownership.findOwnedShot(project, id);
        if (shot == null || shot.getVersion() == null) {
            throw SupervisionException.notFound("目标镜头不存在");
        }
        return shot;
    }

    public StoryboardItem require(long project, long id) {
        return require(project, id, null);
    }

    public StoryboardItem require(long project, long id, String run) {
        var shot = owned(project, id);
        var missing = missing(project, shot, run);
        if (!missing.isEmpty()) {
            throw new SupervisionException(409, "FORMAL_ADMISSION_DENIED", "请先完成开拍前审核",
                    Map.of("shotId", String.valueOf(id), "missingGates", missing));
        }
        return shot;
    }

    public StoryboardEpisode episode(long project, StoryboardItem shot) {
        if (shot == null || shot.getVersion() == null || shot.getStoryboardId() == null) {
            throw SupervisionException.notFound("镜头或修订不存在");
        }
        Long id = shot.getStoryboardEpisodeId();
        if (shot.getStoryboardSceneId() != null) {
            var scene = scenes.selectById(shot.getStoryboardSceneId());
            if (scene == null || !shot.getStoryboardId().equals(scene.getStoryboardId())
                    || id != null && !id.equals(scene.getEpisodeId())) {
                throw SupervisionException.notFound("镜头所属场次不存在或已变化");
            }
            id = scene.getEpisodeId();
        }
        if (id == null) {
            throw new SupervisionException(409, "TARGET_CONFIRMATION_REQUIRED", "请先指定镜头所属分集", Map.of());
        }
        var episode = ownership.findOwnedStoryboardEpisode(project, id);
        if (episode == null || episode.getEpisodeNumber() == null || !episode.getStoryboardId().equals(shot.getStoryboardId())) {
            throw SupervisionException.notFound("镜头所属分集不存在");
        }
        return episode;
    }

    public List<String> missing(long project, StoryboardItem shot) {
        return missing(project, shot, null);
    }

    private List<String> missing(long project, StoryboardItem shot, String run) {
        var ep = episode(project, shot);
        if (commercial.commercial(project)) {
            return commercial.beforeShoot(project, shot);
        }
        var missing = new ArrayList<String>();
        if (!animatic(project, ep.getId(), shot, run)) {
            missing.add("ANIMATIC_APPROVED");
        }
        var read = reads.selectOne(Wrappers.<TableReadSessionEntity>lambdaQuery()
                .eq(TableReadSessionEntity::getProjectId, project).eq(TableReadSessionEntity::getEpisodeId, ep.getId()));
        if (read == null || read.getApprovedBy() == null || read.getApprovedAt() == null
                || !Integer.valueOf(1).equals(read.getGatePassed()) || !evidence.approved(read)) {
            missing.add("TABLE_READ_APPROVED");
        }
        if (!references(project, shot.getId())) {
            missing.add("VIEW_AWARE_REF_PACK");
        }
        if (!epistemic(project, ep.getEpisodeNumber())) {
            missing.add("EPISTEMIC_NO_LEAK");
        }
        if (!continuous(project, ep.getEpisodeNumber())) {
            missing.add("WORLD_STATE_CONTINUITY_PASS");
        }
        if (!complete(project, shot)) {
            missing.add("PROMPT_8DIM_COMPLETE");
        }
        return List.copyOf(missing);
    }

    private boolean animatic(long project, long episode, StoryboardItem shot, String run) {
        var rows = manifests.selectList(Wrappers.<TimelineManifestEntity>lambdaQuery()
                .eq(TimelineManifestEntity::getProjectId, project)
                .eq(TimelineManifestEntity::getEpisodeId, episode)
                .isNotNull(TimelineManifestEntity::getAnimaticDecisionId));
        for (var row : rows) {
            if (row.getSceneId() != null && !row.getSceneId().equals(shot.getStoryboardSceneId())) {
                continue;
            }
            var decision = decisions.get(project, row.getAnimaticDecisionId());
            boolean scoped = row.getSceneId() == null
                    ? TargetKinds.STORYBOARD_EPISODE.equals(decision.targetKind()) && row.getEpisodeId().equals(decision.targetId())
                    : TargetKinds.STORYBOARD_SCENE.equals(decision.targetKind()) && row.getSceneId().equals(decision.targetId());
            if (!scoped || row.getAnimaticMediaId() == null) {
                continue;
            }
            var preview = resources.selectById(row.getAnimaticMediaId());
            if (preview == null || !Long.valueOf(project).equals(preview.getProjectId())
                    || !"READY".equals(preview.getState()) || !"VIDEO".equals(preview.getMediaKind())) {
                continue;
            }
            if (row.getVideoClipsJson() == null) {
                continue;
            }
            for (var clip : json.read(row.getVideoClipsJson(), JsonNode.class)) {
                if (shot.getId().equals(clip.path("shotId").asLong())
                        && decisions.approvedAnimatic(project, row.getAnimaticDecisionId(), row.getId(),
                        row.getAnimaticMediaId(), run, shot.getId())) {
                    return true;
                }
            }
        }
        return false;
    }

    public boolean epistemic(long project, int number) {
        var row = contracts.selectOne(Wrappers.<NarrativeEpisodeContractEntity>lambdaQuery()
                .eq(NarrativeEpisodeContractEntity::getProjectId, project)
                .eq(NarrativeEpisodeContractEntity::getEpisodeNumber, number));
        if (row == null || !Integer.valueOf(1).equals(row.getGatePassed())) {
            return false;
        }
        var report = narrative.evaluateNarrativeGate(project, number, false);
        return report.gatePassed() && report.leakCount() == 0 && report.beatCount() > 0;
    }

    public boolean continuous(long project, int number) {
        var service = world.getObject();
        if (number == 1) {
            return service.listWorldStateSnapshots(project, number).stream()
                    .anyMatch(s -> "ENTRY".equals(s.boundaryType()));
        }
        var report = service.evaluateWorldStateContinuityGate(project, number - 1, number);
        return report.passed() && report.checkedEntities() > 0;
    }

    public boolean complete(long project, StoryboardItem shot) {
        if (shot == null || shot.getVersion() == null || shot.getStoryboardId() == null) {
            return false;
        }
        var row = specs.selectOne(Wrappers.<PromptShotSpecEntity>lambdaQuery()
                .eq(PromptShotSpecEntity::getProjectId, project).eq(PromptShotSpecEntity::getShotId, shot.getId()));
        return row != null && shot.getVersion().equals(row.getTargetVersion())
                && Integer.valueOf(1).equals(row.getGatePassed())
                && prompts.evaluateCompletenessGate(project, new VideoPromptCompilerService.CompletenessGateRequest(
                shot.getId(), shot.getStoryboardSceneId(), row.getModelProfile(), null, null, null, null)).passed();
    }

    public boolean references(long project, long shot) {
        var row = packs.selectOne(Wrappers.<ShotReferencePackEntity>lambdaQuery()
                .eq(ShotReferencePackEntity::getProjectId, project).eq(ShotReferencePackEntity::getShotId, shot));
        if (row == null || row.getSelectedSlotBindingsJson() == null || !Integer.valueOf(1).equals(row.getReadinessPassed())) {
            return false;
        }
        var slots = json.read(row.getSelectedSlotBindingsJson(), JsonNode.class);
        if (!slots.isArray() || slots.isEmpty()) {
            return false;
        }
        for (var slot : slots) {
            var matrix = anchors.selectOne(Wrappers.<VisualAnchorMatrixEntity>lambdaQuery()
                    .eq(VisualAnchorMatrixEntity::getProjectId, project)
                    .eq(VisualAnchorMatrixEntity::getTargetKind, slot.path("targetKind").asText())
                    .eq(VisualAnchorMatrixEntity::getTargetId, slot.path("targetId").asLong()));
            String id = slot.path("mediaId").asText();
            if (matrix == null || !Integer.valueOf(1).equals(matrix.getGatePassed())
                    || !Arrays.asList(matrix.getFrontMediaId(), matrix.getSide3qMediaId(), matrix.getBackMediaId(),
                    matrix.getPropDetailMediaId(), matrix.getExpressionGridMediaId()).contains(id)) {
                return false;
            }
            var resource = resources.selectById(id);
            if (resource == null || !Long.valueOf(project).equals(resource.getProjectId())
                    || !"READY".equals(resource.getState())) {
                return false;
            }
        }
        return true;
    }
}

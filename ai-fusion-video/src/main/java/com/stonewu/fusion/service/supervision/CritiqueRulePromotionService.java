package com.stonewu.fusion.service.supervision;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.director.CritiqueReplay;
import com.stonewu.fusion.entity.supervision.director.CritiqueRule;
import com.stonewu.fusion.mapper.storyboard.StoryboardEpisodeMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.supervision.director.CritiqueReplayMapper;
import com.stonewu.fusion.mapper.supervision.director.CritiqueRuleMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.RepairPinpointAnnotationMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.ScreeningRoomNoteMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.runtime.PrincipalScope;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bOwnershipValidator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

@Service
@RequiredArgsConstructor
public class CritiqueRulePromotionService {
    private final CritiqueRuleMapper rules;
    private final CritiqueReplayMapper replays;
    private final RepairPinpointAnnotationMapper annotations;
    private final ScreeningRoomNoteMapper notes;
    private final StoryboardItemMapper shots;
    private final StoryboardEpisodeMapper episodes;
    private final TargetGovernanceService governance;
    private final SupervisionPrincipalResolver principals;
    private final CanvasJson json;
    private final DirectorAuditLog audit;
    private final Phase2bOwnershipValidator ownership;

    public record Draft(String sourceKind, long sourceId, String constraintText, List<String> positiveExamples,
                        List<String> negativeExamples, List<Long> characterIds, List<Long> sceneIds,
                        int effectiveFromEpisode, int effectiveToEpisode) {
    }

    public record Impact(Long shotId, String shotNumber, String lockState, int targetVersion, String reason) {
    }

    public record View(CritiqueRule rule, String replayDigest, List<Impact> potentialFalseImpactShots) {
    }

    public record Confirmation(int version, String replayDigest) {
    }

    private static final TypeReference<List<Long>> IDS = new TypeReference<>() {
    };

    private boolean matches(CritiqueRule rule, StoryboardItem shot) {
        if (shot.getStoryboardEpisodeId() == null) {
            return false;
        }
        var episode = episodes.selectById(shot.getStoryboardEpisodeId());
        if (episode == null || episode.getEpisodeNumber() < rule.getEffectiveFromEpisode()
                || episode.getEpisodeNumber() > rule.getEffectiveToEpisode()) {
            return false;
        }
        var scenes = json.read(rule.getSceneIdsJson(), IDS);
        var cast = json.read(rule.getCharacterIdsJson(), IDS);
        return (scenes.isEmpty() || scenes.contains(shot.getStoryboardSceneId()))
                && (cast.isEmpty() || shot.getCharacterIds() != null && !shot.getCharacterIds().isBlank()
                && !Collections.disjoint(cast, json.read(shot.getCharacterIds(), IDS)));
    }

    private List<Impact> replay(CritiqueRule rule) {
        var impacts = new ArrayList<Impact>();
        for (var shot : shots.projectShots(rule.getProjectId())) {
            if (matches(rule, shot)) {
                var state = governance.getSnapshot(rule.getProjectId(), TargetKinds.SHOT, shot.getId());
                String reason = "集数在生效范围内"
                        + (json.read(rule.getSceneIdsJson(), IDS).isEmpty() ? "" : "，场景匹配")
                        + (json.read(rule.getCharacterIdsJson(), IDS).isEmpty() ? "" : "，出场角色匹配");
                impacts.add(new Impact(shot.getId(), shot.getShotNumber(), state.state(), shot.getVersion(), reason));
            }
        }
        return impacts;
    }

    @Transactional
    public View draft(long project, Draft input, long actor) {
        if (input.constraintText() == null || input.constraintText().isBlank() || input.positiveExamples() == null
                || input.negativeExamples() == null || input.characterIds() == null || input.sceneIds() == null
                || input.effectiveFromEpisode() < 1 || input.effectiveToEpisode() < input.effectiveFromEpisode()) {
            throw SupervisionException.invalid("请填写约束、正反例、角色场景和有效集数");
        }
        for (var id : input.sceneIds()) {
            ownership.validateExistingTargetOwnership(project, TargetKinds.STORYBOARD_SCENE, id);
        }
        for (var id : input.characterIds()) {
            ownership.validateExistingTargetOwnership(project, TargetKinds.ASSET_ITEM, id);
        }
        if ("CANVAS_REDLINE".equals(input.sourceKind())) {
            var source = annotations.selectById(input.sourceId());
            if (source == null || source.getProjectId() != project || !TargetKinds.SHOT.equals(source.getTargetKind())) {
                throw SupervisionException.notFound("画框批注不存在");
            }
        } else if ("SCREENING_NOTE".equals(input.sourceKind())) {
            var source = notes.selectById(input.sourceId());
            if (source == null || source.getProjectId() != project) {
                throw SupervisionException.notFound("看片批注不存在");
            }
        } else {
            throw SupervisionException.invalid("请选择画框或看片批注");
        }
        var rule = new CritiqueRule();
        rule.setProjectId(project);
        rule.setSourceId(input.sourceId());
        rule.setSourceKind(input.sourceKind());
        rule.setConstraintText(input.constraintText());
        rule.setPositiveExamplesJson(json.write(input.positiveExamples()));
        rule.setNegativeExamplesJson(json.write(input.negativeExamples()));
        rule.setCharacterIdsJson(json.write(input.characterIds()));
        rule.setSceneIdsJson(json.write(input.sceneIds()));
        rule.setEffectiveFromEpisode(input.effectiveFromEpisode());
        rule.setEffectiveToEpisode(input.effectiveToEpisode());
        rule.setStatus("DRAFT_REPLAYED");
        rule.setVersion(0);
        rule.setCreatedAt(LocalDateTime.now());
        var impacts = replay(rule);
        rules.insert(rule);
        var check = new CritiqueReplay();
        check.setProjectId(project);
        check.setRuleId(rule.getId());
        check.setImpactsJson(json.write(impacts));
        check.setReplayDigest(json.hash(List.of(rule.getId(), input, impacts)));
        check.setCreatedAt(LocalDateTime.now());
        replays.insert(check);
        audit.append(project, rule.getId(), "RULE_DRAFTED", actor, 0);
        return new View(rule, check.getReplayDigest(), impacts);
    }

    public List<CritiqueRule> list(long project, String status) {
        return rules.selectList(Wrappers.<CritiqueRule>lambdaQuery().eq(CritiqueRule::getProjectId, project)
                .eq(status != null, CritiqueRule::getStatus, status).orderByAsc(CritiqueRule::getId));
    }

    public List<String> constraints(long project, long id) {
        var active = list(project, "ACTIVE");
        if (active.isEmpty()) {
            return List.of();
        }
        var shot = shots.selectById(id);
        return active.stream().filter(r -> matches(r, shot)).map(CritiqueRule::getConstraintText).toList();
    }

    private View view(CritiqueRule rule) {
        var record = replays.selectOne(Wrappers.<CritiqueReplay>lambdaQuery()
                .eq(CritiqueReplay::getRuleId, rule.getId()).eq(CritiqueReplay::getProjectId, rule.getProjectId()));
        return new View(rule, record.getReplayDigest(), json.read(record.getImpactsJson(), new TypeReference<>() {
        }));
    }

    public View get(long project, long id) {
        var rule = rules.selectById(id);
        if (rule == null || rule.getProjectId() != project) {
            throw SupervisionException.notFound("规则不存在");
        }
        return view(rule);
    }

    @Transactional
    public View change(long project, long id, Confirmation confirm, boolean activate) {
        var actor = principals.require(project, true);
        SupervisionApproval.requireManager(PrincipalScope.current() == null && principals.canForceRelease(project, actor));
        var rule = rules.selectOne(Wrappers.<CritiqueRule>lambdaQuery().eq(CritiqueRule::getProjectId, project)
                .eq(CritiqueRule::getId, id).last("FOR UPDATE"));
        if (rule == null) {
            throw SupervisionException.notFound("规则不存在");
        }
        var saved = view(rule);
        if (rule.getVersion() != confirm.version() || !(activate ? "DRAFT_REPLAYED" : "ACTIVE").equals(rule.getStatus())
                || activate && (!saved.replayDigest().equals(confirm.replayDigest())
                || !saved.potentialFalseImpactShots().equals(replay(rule)))) {
            throw ApprovalDependencyDigestService.stale();
        }
        rule.setStatus(activate ? "ACTIVE" : "REVOKED");
        rule.setVersion(rule.getVersion() + 1);
        rules.updateById(rule);
        audit.append(project, id, "RULE_" + rule.getStatus(), actor.userId(), rule.getVersion());
        return saved;
    }
}

package com.stonewu.fusion.service.supervision.phase5a;

import com.stonewu.fusion.service.supervision.HealthReviewBoundary;
import org.springframework.beans.factory.annotation.Autowired;
import com.stonewu.fusion.service.supervision.ComplianceLexicon;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.stonewu.fusion.dto.supervision.phase5a.Phase5aContracts.*;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.supervision.TargetReviewEventEntity;
import com.stonewu.fusion.entity.supervision.phase2a.BibleSceneRigEntity;
import com.stonewu.fusion.entity.supervision.phase3a.NarrativeBeatNodeEntity;
import com.stonewu.fusion.entity.supervision.phase4b.RetentionShotAttributionEntity;
import com.stonewu.fusion.entity.supervision.phase5a.EpisodeScriptBlockEntity;
import com.stonewu.fusion.entity.supervision.phase5a.EpisodeScriptIrEntity;
import com.stonewu.fusion.mapper.asset.AssetMapper;
import com.stonewu.fusion.mapper.supervision.TargetReviewEventMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.BibleSceneRigMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.NarrativeBeatNodeMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.RetentionShotAttributionMapper;
import com.stonewu.fusion.mapper.supervision.phase5a.EpisodeScriptBlockMapper;
import com.stonewu.fusion.mapper.supervision.phase5a.EpisodeScriptIrMapper;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.TargetGovernanceService.TargetKey;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetGovernanceState;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bOwnershipValidator;
import com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService;

import com.stonewu.fusion.service.supervision.phase5b.StudioIpVaultAndCanonHandoverService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.stonewu.fusion.service.supervision.TargetKinds.STORYBOARD_EPISODE;
import static com.stonewu.fusion.service.supervision.phase5a.Phase5aOwnershipHelper.*;

@Service
@RequiredArgsConstructor
public class ExecutableScriptIrAndBudgetGateService {
    @Autowired
    private HealthReviewBoundary health;
    private final ComplianceLexicon lexicon;

    private final EpisodeScriptIrMapper scripts;
    private final EpisodeScriptBlockMapper blocks;
    private final NarrativeBeatNodeMapper beats;
    private final AssetMapper assets;
    private final BibleSceneRigMapper rigs;
    private final RetentionShotAttributionMapper retention;
    private final TargetReviewEventMapper defects;
    private final Phase5aOwnershipHelper guard;
    private final Phase2bOwnershipValidator ownership;
    private final TargetGovernanceService governance;
    private final ReactiveEventOutboxService events;
    private final CanvasJson json;
    private final ObjectProvider<StudioIpVaultAndCanonHandoverService> studio;

    @Transactional(readOnly = true)
    public ScriptResult loadScript(Long project, Long episodeId) {
        guard.episode(project, episodeId);
        var ir = scripts.selectOne(Wrappers.<EpisodeScriptIrEntity>lambdaQuery()
                .eq(EpisodeScriptIrEntity::getProjectId, project).eq(EpisodeScriptIrEntity::getEpisodeId, episodeId));
        if (ir == null) {
            throw SupervisionException.notFound("尚未保存剧本");
        }
        var items = readBlocks(project, ir);
        var preview = ScriptPhysics.assess(new Compile(episodeId, ir.getScriptVersion(), ir.getTargetDurationSec(),
                ir.getNewCharacterBudgetMax(), ir.getNewSceneBudgetMax(), ir.getNewPropBudgetMax(), items),
                new EpisodeScriptIrEntity(), existingAssets(project));
        return new ScriptResult(ir, items, preview.violations(), preview.draft());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ScriptResult compileAndGate(Long project, Compile req, CanvasActor actor, boolean humanAction) {
        var episode = guard.episode(project, req.episodeId());
        guard.lock(project, List.of(new TargetKey(STORYBOARD_EPISODE, episode.getId())));
        var ir = find(project, episode.getId());
        boolean locked = ir != null && "LOCKED".equals(ir.getGateStatus());
        if (locked) {
            guard.requireApproval(project, episode.getId(), humanAction);
        } else {
            guard.checkWritable(project, new TargetKey(STORYBOARD_EPISODE, episode.getId()), humanAction, true);
        }
        check(req.expectedVersion() == null || req.expectedVersion() >= 0, "剧本版本不能为负数");
        int version = ir == null ? 0 : ir.getScriptVersion();
        if (req.expectedVersion() != null && req.expectedVersion() != version) {
            throw SupervisionException.versionConflict(STORYBOARD_EPISODE, episode.getId(), req.expectedVersion(), version);
        }
        if (ir == null) {
            ir = new EpisodeScriptIrEntity();
            ir.setEpisodeId(episode.getId());
            ir.setProjectId(project);
            ir.setDerivedBeatCount(0);
        }
        ScriptPhysics.verify(lexicon, project, episode.getId(), req.blocks());
        health.observe(project, "SCRIPT", req.blocks());
        var report = ScriptPhysics.assess(req, ir, existingAssets(project));
        validateReferences(project, episode.getEpisodeNumber(), req.blocks());
        ir.setScriptVersion(version + 1);
        var risks = warnings(project);
        if (!report.draft().isEmpty()) {
            risks.addAll(studio.getObject().reuseSuggestions(project, actor, report.draft()));
        }
        ir.setRetentionRiskWarningsJson(json.write(risks));
        ir.setUpdatedAt(LocalDateTime.now());
        if (version == 0) {
            ir.setCreatedAt(ir.getUpdatedAt());
            scripts.insert(ir);
        } else {
            ir.setLockedAt(null);
            ir.setLockedBy(null);
            scripts.update(ir, Wrappers.<EpisodeScriptIrEntity>lambdaUpdate()
                    .eq(EpisodeScriptIrEntity::getId, ir.getId())
                    .set(EpisodeScriptIrEntity::getLockedAt, null)
                    .set(EpisodeScriptIrEntity::getLockedBy, null));
            blocks.delete(Wrappers.<EpisodeScriptBlockEntity>lambdaQuery()
                    .eq(EpisodeScriptBlockEntity::getProjectId, project)
                    .eq(EpisodeScriptBlockEntity::getScriptIrId, ir.getId()));
        }
        if (locked) {
            governance.transition(project, STORYBOARD_EPISODE, episode.getId(), null, TargetGovernanceState.DRAFT,
                    actor.userId(), "剧本修订", null, true);
        }
        int order = 0;
        for (var b : req.blocks()) {
            var row = new EpisodeScriptBlockEntity();
            row.setProjectId(project);
            row.setScriptIrId(ir.getId());
            row.setEpisodeId(ir.getEpisodeId());
            row.setBlockOrder(++order);
            row.setBlockType(b.blockType());
            row.setSceneCode(b.sceneCode());
            row.setSpeakerCharacterId(b.speakerCharacterId());
            row.setReferencedSceneRigId(b.referencedSceneRigId());
            row.setEstimatedDurationMs(b.estimatedDurationMs());
            row.setNewAssetDeclarationsJson(json.write(b.newAssetDeclarations()));
            row.setVisualActionText(b.visualActionText());
            row.setDialogueText(b.dialogueText());
            row.setCliffhangerRefCode(b.cliffhangerRefCode());
            row.setCliffhangerPayoffEpisodeNo(b.cliffhangerPayoffEpisodeNo());
            row.setShootabilityViolationCode(report.codes().get(order));
            blocks.insert(row);
        }
        return new ScriptResult(ir, req.blocks(), report.violations(), report.draft());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ScriptResult lockAndDeriveScriptIr(Long project, Lock req, Long actor, boolean humanAction) {
        check(req.scriptVersion() != null && req.scriptVersion() > 0, "锁稿版本须为正整数");
        var episode = guard.episode(project, req.episodeId());
        guard.lock(project, List.of(new TargetKey(STORYBOARD_EPISODE, episode.getId())));
        guard.requireApproval(project, episode.getId(), humanAction);
        var ir = find(project, episode.getId());
        if (ir == null || !"PASSED".equals(ir.getGateStatus())) {
            throw conflict("SCRIPT_GATE_REQUIRED", "请先通过剧本门禁");
        }
        if (!ir.getScriptVersion().equals(req.scriptVersion())) {
            throw SupervisionException.versionConflict(STORYBOARD_EPISODE, episode.getId(),
                    req.scriptVersion(), ir.getScriptVersion());
        }
        var items = readBlocks(project, ir);
        ScriptPhysics.verify(lexicon, project, episode.getId(), items);
        validateReferences(project, episode.getEpisodeNumber(), items);
        var report = ScriptPhysics.assess(new Compile(episode.getId(), ir.getScriptVersion(), ir.getTargetDurationSec(),
                ir.getNewCharacterBudgetMax(), ir.getNewSceneBudgetMax(), ir.getNewPropBudgetMax(), items),
                ir, existingAssets(project));
        if (!report.violations().isEmpty()) {
            throw conflict("SCRIPT_GATE_REQUIRED", "素材库发生变化，请重新校验剧本");
        }
        governance.transition(project, STORYBOARD_EPISODE, episode.getId(), null, TargetGovernanceState.LOCKED,
                actor, "剧本锁稿", null, true);
        derive(project, episode.getEpisodeNumber(), items, actor, ir.getDerivedBeatCount());
        ir.setDerivedBeatCount(items.size());
        ir.setGateStatus("LOCKED");
        ir.setLockedBy(actor);
        ir.setLockedAt(LocalDateTime.now());
        ir.setUpdatedAt(ir.getLockedAt());
        scripts.updateById(ir);
        events.publishEvent(project, null, Phase2bEventTypes.SCRIPT_IR_LOCKED_AND_DERIVED,
                STORYBOARD_EPISODE, episode.getId(), Map.of("scriptVersion", ir.getScriptVersion(),
                        "derivedBeatCount", items.size(), "extractionDraft", report.draft()));
        return new ScriptResult(ir, items, List.of(), report.draft());
    }

    private void derive(Long project, int number, List<Block> items, Long actor, int previousCount) {
        int elapsed = 0;
        int order = 0;
        for (var b : items) {
            var beat = beats.selectForUpdate(project, number, ++order);
            if (beat == null) {
                beat = NarrativeBeatNodeEntity.builder().projectId(project).episodeNumber(number)
                        .beatOrder(order).version(0).build();
            } else {
                beat.setVersion(beat.getVersion() + 1);
            }
            beat.setBeatType(order == 1 ? "OPENING_3S_HOOK" : switch (b.blockType()) {
                case "CLIFFHANGER_HOOK" -> "CLIFFHANGER_CUT";
                case "VISUAL_ACTION" -> "INCITING_SPARK";
                case "DIALOGUE" -> "CONFLICT_ESCALATION";
                default -> "INFO_REVEAL";
            });
            beat.setSummary(String.join(" ", b.sceneCode(), b.visualActionText() == null ? "" : b.visualActionText(),
                    b.dialogueText() == null ? "" : b.dialogueText()).strip());
            beat.setStartEstSec(BigDecimal.valueOf(elapsed, 3).setScale(2, RoundingMode.HALF_UP));
            beat.setDurationEstSec(BigDecimal.valueOf(b.estimatedDurationMs(), 3).setScale(2, RoundingMode.HALF_UP));
            beat.setDialogueChars(ScriptPhysics.chars(b.dialogueText()));
            beat.setActorAssetIdsJson(json.write(b.speakerCharacterId() == null ? List.of() : List.of(b.speakerCharacterId())));
            beat.setUpdatedBy(actor);
            beat.setUpdateTime(LocalDateTime.now());
            if (beat.getId() == null) {
                beats.insert(beat);
            } else {
                beats.updateById(beat);
            }
            elapsed += b.estimatedDurationMs();
        }
        if (previousCount > order) {
            beats.delete(Wrappers.<NarrativeBeatNodeEntity>lambdaQuery()
                    .eq(NarrativeBeatNodeEntity::getProjectId, project)
                    .eq(NarrativeBeatNodeEntity::getEpisodeNumber, number)
                    .between(NarrativeBeatNodeEntity::getBeatOrder, order + 1, previousCount));
        }
    }

    private void validateReferences(Long project, int episode, List<Block> items) {
        for (var b : items) {
            if (b.speakerCharacterId() != null) {
                check("character".equals(guard.asset(project, b.speakerCharacterId()).getType()), "发言者必须为角色资产");
            }
            if (b.referencedSceneRigId() != null) {
                check(b.referencedSceneRigId() > 0, "场景编号须为正整数");
                var rig = rigs.selectById(b.referencedSceneRigId());
                ownership.requireProjectMatch(project, rig == null ? null : rig.getProjectId(), "场景", b.referencedSceneRigId());
            }
            if (b.cliffhangerPayoffEpisodeNo() != null) {
                check(b.cliffhangerPayoffEpisodeNo() > episode, "跨集悬念请指定之后的集号");
            }
        }
    }

    private Set<String> existingAssets(Long project) {
        Set<String> keys = new HashSet<>();
        assets.selectList(Wrappers.<Asset>lambdaQuery().select(Asset::getType, Asset::getName)
                .eq(Asset::getProjectId, project)).forEach(a -> keys.add(ScriptPhysics.key(a.getType(), a.getName())));
        rigs.selectList(Wrappers.<BibleSceneRigEntity>lambdaQuery().select(BibleSceneRigEntity::getSceneCode)
                .eq(BibleSceneRigEntity::getProjectId, project)).forEach(r -> keys.add(ScriptPhysics.key("scene", r.getSceneCode())));
        return keys;
    }

    private Set<String> warnings(Long project) {
        Set<String> result = new LinkedHashSet<>();
        retention.selectList(Wrappers.<RetentionShotAttributionEntity>lambdaQuery()
                .eq(RetentionShotAttributionEntity::getProjectId, project)
                .in(RetentionShotAttributionEntity::getAttributionClass, "DROP_OFF_SPIKE", "DRAG_ZONE")
                .orderByDesc(RetentionShotAttributionEntity::getId).last("LIMIT 10"))
                .forEach(r -> result.add("镜头 " + r.getShotId() + " 曾出现流失（" + r.getAttributionClass() + "）"
                        + (r.getPlaybookRecommendation() == null ? "" : "，" + r.getPlaybookRecommendation())));
        if (defects.exists(Wrappers.<TargetReviewEventEntity>lambdaQuery().eq(TargetReviewEventEntity::getProjectId, project)
                .and(q -> q.like(TargetReviewEventEntity::getDefectTagsJson, "DROP_OFF")
                        .or().like(TargetReviewEventEntity::getDefectTagsJson, "划走")))) {
            result.add("既往审片有划走风险，请复核开场与长对白");
        }
        return result;
    }

    private EpisodeScriptIrEntity find(Long project, Long episode) {
        return scripts.selectOne(Wrappers.<EpisodeScriptIrEntity>lambdaQuery()
                .eq(EpisodeScriptIrEntity::getProjectId, project).eq(EpisodeScriptIrEntity::getEpisodeId, episode)
                .last("FOR UPDATE"));
    }

    private List<Block> readBlocks(Long project, EpisodeScriptIrEntity ir) {
        return blocks.selectList(Wrappers.<EpisodeScriptBlockEntity>lambdaQuery()
                .eq(EpisodeScriptBlockEntity::getProjectId, project)
                .eq(EpisodeScriptBlockEntity::getScriptIrId, ir.getId())
                .orderByAsc(EpisodeScriptBlockEntity::getBlockOrder)).stream()
                .map(b -> new Block(b.getSceneCode(), b.getBlockType(), b.getSpeakerCharacterId(), b.getReferencedSceneRigId(),
                        json.read(b.getNewAssetDeclarationsJson(), new TypeReference<List<AssetDeclaration>>() {}),
                        b.getVisualActionText(), b.getDialogueText(), b.getEstimatedDurationMs(),
                        b.getCliffhangerRefCode(), b.getCliffhangerPayoffEpisodeNo())).toList();
    }
}

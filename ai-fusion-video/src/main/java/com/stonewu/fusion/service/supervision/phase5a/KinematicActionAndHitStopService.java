package com.stonewu.fusion.service.supervision.phase5a;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.stonewu.fusion.dto.supervision.phase5a.Phase5aContracts.*;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.storyboard.StoryboardScene;
import com.stonewu.fusion.entity.supervision.phase2a.PromptShotSpecEntity;
import com.stonewu.fusion.entity.supervision.phase2a.ShotPlanContinuityLinkEntity;
import com.stonewu.fusion.entity.supervision.phase4a.MangaFxLayerSpecEntity;
import com.stonewu.fusion.entity.supervision.phase5a.ActionSequenceStripEntity;
import com.stonewu.fusion.mapper.storyboard.StoryboardSceneMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.PromptShotSpecMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.ShotPlanContinuityLinkMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.MangaFxLayerSpecMapper;
import com.stonewu.fusion.mapper.supervision.phase5a.ActionSequenceStripMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import com.stonewu.fusion.service.supervision.phase2a.VideoPromptCompilerService.VideoPromptSlots;
import com.stonewu.fusion.service.supervision.phase4a.Phase4aOwnershipHelper;
import com.stonewu.fusion.service.supervision.phase5a.HitStopCompositor.Clip;

import lombok.RequiredArgsConstructor;

import org.springframework.cache.annotation.CacheEvict;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

import static com.stonewu.fusion.service.supervision.phase5a.Phase5aOwnershipHelper.*;

@Service
@RequiredArgsConstructor
public class KinematicActionAndHitStopService {
    private static final List<String> PHASES = List.of("WIND_UP", "DASH", "CLASH", "RECOIL", "POSE");
    private static final Set<String> BRIDGES = Set.of("IMPACT_CLASH_REVERSAL", "WHIP_PAN_BRIDGE");
    private final Phase5aOwnershipHelper guard;
    private final Phase4aOwnershipHelper craft;
    private final Phase2aManagedMediaHelper media;
    private final StoryboardSceneMapper scenes;
    private final ShotPlanContinuityLinkMapper links;
    private final PromptShotSpecMapper prompts;
    private final MangaFxLayerSpecMapper effects;
    private final ActionSequenceStripMapper strips;
    private final PlatformTransactionManager transactions;
    private final HitStopCompositor compositor;
    private final CanvasJson json;

    static void validate(TimeRemap spec) {
        check(spec != null && within(spec.slowMoFactor(), .45, .60) && within(spec.fastStepFactor(), 1.80, 2.40),
                "慢镜倍率须在 0.45 至 0.60，疾冲倍率须在 1.80 至 2.40");
        check("TWOS".equals(spec.animeStepCadence()) || "THREES".equals(spec.animeStepCadence()), "请选择二拍一或三拍一");
        check(spec.hitStopFreezeMs() != null && spec.hitStopFreezeMs() >= 80 && spec.hitStopFreezeMs() <= 160,
                "顿帧时长须在 80 至 160 毫秒之间");
    }

    private static boolean within(Double value, double min, double max) {
        return value != null && Double.isFinite(value) && value >= min && value <= max;
    }

    static List<Violation> evaluate(List<Motion> shots) {
        check(shots != null && shots.size() >= 3 && shots.size() <= 10, "请选择 3 至 10 个连续镜头");
        var violations = new ArrayList<Violation>();
        Motion last = null;
        boolean clash = false;
        for (Motion shot : shots) {
            check(shot != null && shot.phase() != null && PHASES.contains(shot.phase())
                    && within(shot.entryVectorDeg(), 0, 360) && within(shot.exitVectorDeg(), 0, 360)
                    && within(shot.momentumLevel(), 0, 100), "请核对动作阶段、方向和动量");
            text(shot.pose(), 500, "动作姿态");
            String bridge = shot.cutBridgeType();
            check(bridge == null || "NONE".equals(bridge) || BRIDGES.contains(bridge), "切镜方式无效");
            clash |= "CLASH".equals(shot.phase());
            if (last != null) {
                check(PHASES.indexOf(last.phase()) <= PHASES.indexOf(shot.phase()), "请按蓄力、突进、碰撞、反冲、定势排序");
                double distance = Math.abs(last.exitVectorDeg() - shot.entryVectorDeg());
                if (Math.min(distance, 360 - distance) > 120 && (bridge == null || !BRIDGES.contains(bridge))) {
                    violations.add(new Violation(last.shotId(), shot.shotId(), "动势反向", "调整入镜方向或声明碰撞反转、甩镜过渡"));
                }
                if (("DASH".equals(shot.phase()) || "DASH".equals(last.phase()))
                        && last.momentumLevel() > 0 && shot.momentumLevel() == 0) {
                    violations.add(new Violation(last.shotId(), shot.shotId(), "突进动量归零", "保留突进惯性至碰撞镜头"));
                }
            }
            last = shot;
        }
        check(clash, "请指定打击镜头");
        return violations;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    @CacheEvict(value = "phase5a", key = "#project")
    public ActionSequenceStripEntity upsertAndGate(Long project, Sequence req, boolean human) {
        text(req.sequenceCode(), 64, "序列编码");
        text(req.title(), 128, "动作名称");
        validate(req.timeRemapSpec());
        var violations = evaluate(req.shots());
        var previousStrip = find(project, req.sequenceCode(), false);
        var oldIds = previousStrip == null ? List.<Long>of() : shotIds(previousStrip);
        var shots = lockChain(project, req.episodeId(), req.shots(), oldIds, human, true);
        var row = find(project, req.sequenceCode(), true);
        if (row != null && !shotIds(row).equals(oldIds)
                && !shotIds(row).equals(req.shots().stream().map(Motion::shotId).toList())) {
            throw stale();
        }
        if (row == null) {
            row = new ActionSequenceStripEntity();
            row.setProjectId(project);
            row.setEpisodeId(req.episodeId());
            row.setSequenceCode(req.sequenceCode());
            row.setCreatedAt(now());
        }
        check(req.episodeId().equals(row.getEpisodeId()), "该序列编码已用于其他分集");
        var slots = new ArrayList<CompiledMotion>();
        Long previous = null;
        for (Motion m : req.shots()) {
            var stage = craft.findStageBlockingReadOnly(project, m.shotId());
            var link = previous == null ? null : links.selectOne(Wrappers.<ShotPlanContinuityLinkEntity>lambdaQuery()
                    .eq(ShotPlanContinuityLinkEntity::getProjectId, project)
                    .eq(ShotPlanContinuityLinkEntity::getFromShotId, previous)
                    .eq(ShotPlanContinuityLinkEntity::getToShotId, m.shotId()));
            var source = prompts.selectOne(Wrappers.<PromptShotSpecEntity>lambdaQuery()
                    .eq(PromptShotSpecEntity::getProjectId, project).eq(PromptShotSpecEntity::getShotId, m.shotId()));
            String arc = m.phase() + " " + m.pose() + " 动量 " + m.momentumLevel();
            if (stage != null) {
                arc += " 舞台坐标 " + stage.getActorsJson() + " 机位 " + stage.getCameraJson();
            }
            if (m.cutBridgeType() != null && !"NONE".equals(m.cutBridgeType())) {
                arc += " 切镜 " + m.cutBridgeType();
            }
            String entry = "入镜方向 " + m.entryVectorDeg() + "°";
            if (link != null && link.getHandoffPoseNote() != null) {
                entry += " 承接 " + link.getHandoffPoseNote();
            }
            var compiled = new VideoPromptSlots(source == null ? null : source.getSubjectVariantAnchors(),
                    source == null ? null : source.getSceneLightingAnchor(),
                    source == null ? null : source.getFramingAndAxis(),
                    source == null ? null : source.getCameraMovement(), entry, arc,
                    "出镜方向 " + m.exitVectorDeg() + "°", source == null ? null : source.getStyleAndNegativeGuards());
            slots.add(new CompiledMotion(m.shotId(), link == null ? null : link.getChainGroupId(), compiled));
            previous = m.shotId();
        }
        String oldShots = row.getOrderedShotIdsJson();
        String oldMotion = row.getBeatPhasesJson();
        String oldTiming = row.getTimeRemapSpecJson();
        row.setTitle(req.title());
        row.setOrderedShotIdsJson(json.write(shots.stream().map(StoryboardItem::getId).toList()));
        row.setBeatPhasesJson(json.write(req.shots()));
        row.setCompiledMotionSlotsJson(json.write(slots));
        row.setMomentumGateStatus(violations.isEmpty() ? "PASSED" : "BLOCKED");
        row.setViolationDetailsJson(json.write(violations));
        row.setTimeRemapSpecJson(json.write(req.timeRemapSpec()));
        row.setUpdatedAt(now());
        if (row.getId() == null) {
            try {
                strips.insert(row);
            } catch (DuplicateKeyException race) {
                throw conflict("SEQUENCE_EXISTS", "序列编码已被占用，请刷新重试");
            }
        } else if (!row.getOrderedShotIdsJson().equals(oldShots) || !row.getBeatPhasesJson().equals(oldMotion)
                || !row.getTimeRemapSpecJson().equals(oldTiming) || !violations.isEmpty()) {
            invalidate(row);
        } else {
            strips.updateById(row);
        }
        return row;
    }

    private List<StoryboardItem> lockChain(Long project, Long episode, List<Motion> motions, List<Long> oldIds,
                                           boolean human, boolean consume) {
        guard.episode(project, episode);
        var selected = motions.stream().map(m -> guard.shot(project, m.shotId())).toList();
        // 换镜时旧成员也会失去动作链约束，必须一并保护，不能通过移除锁定镜头绕过授权。
        var members = new ArrayList<>(selected);
        var selectedIds = selected.stream().map(StoryboardItem::getId).toList();
        oldIds.stream().filter(id -> !selectedIds.contains(id)).map(id -> guard.shot(project, id)).forEach(members::add);
        var keys = members.stream().flatMap(s -> parentsAndShot(s).stream()).distinct().toList();
        guard.writable(project, keys, human, consume);
        var sceneOrder = scenes.selectList(Wrappers.<StoryboardScene>lambdaQuery().eq(StoryboardScene::getEpisodeId, episode)
                .orderByAsc(StoryboardScene::getSortOrder, StoryboardScene::getId)).stream().map(StoryboardScene::getId).toList();
        var chain = craft.findShotsByEpisode(project, episode).stream()
                .sorted(Comparator.comparingInt((StoryboardItem s) -> sceneOrder.indexOf(s.getStoryboardSceneId()))
                        .thenComparing(StoryboardItem::getSortOrder).thenComparing(StoryboardItem::getId)).toList();
        int start = chain.stream().map(StoryboardItem::getId).toList().indexOf(selected.getFirst().getId());
        check(start >= 0 && start + selected.size() <= chain.size()
                && chain.subList(start, start + selected.size()).equals(selected), "请选择同一分集内顺序连续的镜头");
        return selected;
    }

    @Transactional(readOnly = true)
    public List<ActionSequenceStripEntity> episodeStrips(long project, long episode) {
        return strips.selectList(Wrappers.<ActionSequenceStripEntity>lambdaQuery()
                .eq(ActionSequenceStripEntity::getProjectId, project)
                .eq(ActionSequenceStripEntity::getEpisodeId, episode)
                .orderByAsc(ActionSequenceStripEntity::getId));
    }

    public List<Long> shotIds(ActionSequenceStripEntity row) {
        return json.read(row.getOrderedShotIdsJson(), new TypeReference<List<Long>>() {});
    }

    @Transactional(propagation = Propagation.MANDATORY)
    @CacheEvict(value = "phase5a", key = "#project")
    public void requestRecheck(long project, long episode, long shot, List<ActionSequenceStripEntity> expected) {
        var current = episodeStrips(project, episode).stream().filter(s -> shotIds(s).contains(shot)).toList();
        if (!current.equals(expected)) {
            throw stale();
        }
        for (var row : current) {
            strips.update(null, Wrappers.<ActionSequenceStripEntity>lambdaUpdate()
                    .eq(ActionSequenceStripEntity::getProjectId, project)
                    .eq(ActionSequenceStripEntity::getEpisodeId, episode)
                    .eq(ActionSequenceStripEntity::getId, row.getId())
                    .set(ActionSequenceStripEntity::getMomentumGateStatus, "PENDING")
                    .set(ActionSequenceStripEntity::getRenderedSequenceMediaId, null)
                    .set(ActionSequenceStripEntity::getUpdatedAt, now()));
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    @CacheEvict(value = "phase5a", key = "#project")
    public long importPreset(long project, Sequence request) {
        if (find(project, request.sequenceCode(), true) != null) {
            throw conflict("SEQUENCE_EXISTS", "目标已有该动作序列，请选择空白目标");
        }
        return upsertAndGate(project, request, false).getId();
    }

    private void invalidate(ActionSequenceStripEntity row) {
        row.setRenderedSequenceMediaId(null);
        strips.update(row, Wrappers.<ActionSequenceStripEntity>lambdaUpdate()
                .eq(ActionSequenceStripEntity::getProjectId, row.getProjectId())
                .eq(ActionSequenceStripEntity::getId, row.getId())
                .set(ActionSequenceStripEntity::getRenderedSequenceMediaId, null));
    }

    private record CompiledMotion(Long shotId, String chainGroupId, VideoPromptSlots slots) {
    }

    private record Job(ActionSequenceStripEntity row, List<Clip> clips) {
    }

    @CacheEvict(value = "phase5a", key = "#project")
    public ActionSequenceStripEntity renderActionHitStop(Long project, Render req, CanvasActor actor, boolean human) {
        MediaIoBoundary.requireOutsideTransaction();
        text(req.sequenceCode(), 64, "序列编码");
        validate(req.timeRemapSpec());
        var tx = new TransactionTemplate(transactions);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        Job job = tx.execute(status -> {
            var row = find(project, req.sequenceCode(), false);
            if (row == null) {
                throw SupervisionException.notFound("动作序列不存在");
            }
            if (!"PASSED".equals(row.getMomentumGateStatus())) {
                throw conflict("MOMENTUM_BLOCKED", "请先通过动势门禁");
            }
            return verify(project, row, human, false);
        });
        String mediaId = compositor.render(project, actor, job.clips(), req.timeRemapSpec());
        return tx.execute(status -> {
            Job current = verify(project, job.row(), human, true);
            if (!current.clips().equals(job.clips())) {
                throw stale();
            }
            var row = current.row();
            String spec = json.write(req.timeRemapSpec());
            if (!spec.equals(row.getTimeRemapSpecJson())) {
                row.setTimeRemapSpecJson(spec);
                invalidate(row);
            }
            row.setRenderedSequenceMediaId(mediaId);
            row.setUpdatedAt(now());
            strips.updateById(row);
            return row;
        });
    }

    private Job verify(Long project, ActionSequenceStripEntity snapshot, boolean human, boolean consume) {
        var motions = json.read(snapshot.getBeatPhasesJson(), new TypeReference<List<Motion>>() {});
        var shots = lockChain(project, snapshot.getEpisodeId(), motions, List.of(), human, consume);
        if (!snapshot.equals(find(project, snapshot.getSequenceCode(), true))) {
            throw stale();
        }
        var clips = new ArrayList<Clip>();
        for (int i = 0; i < shots.size(); i++) {
            var shot = shots.get(i);
            String id = media.normalizeAndVerifyProjectMedia(project, shot.getVideoUrl());
            var fx = effects.selectOne(Wrappers.<MangaFxLayerSpecEntity>lambdaQuery()
                    .eq(MangaFxLayerSpecEntity::getProjectId, project).eq(MangaFxLayerSpecEntity::getShotId, shot.getId()));
            clips.add(new Clip(id, motions.get(i).phase(), fx));
        }
        return new Job(snapshot, clips);
    }

    private ActionSequenceStripEntity find(Long project, String code, boolean lock) {
        return strips.selectOne(Wrappers.<ActionSequenceStripEntity>lambdaQuery()
                .eq(ActionSequenceStripEntity::getProjectId, project)
                .eq(ActionSequenceStripEntity::getSequenceCode, code).last(lock, "FOR UPDATE"));
    }

    private static LocalDateTime now() {
        return LocalDateTime.now().truncatedTo(ChronoUnit.MICROS);
    }

    private static SupervisionException stale() {
        return conflict("SEQUENCE_CHANGED", "动作序列或源视频已变化，请重新合成");
    }
}

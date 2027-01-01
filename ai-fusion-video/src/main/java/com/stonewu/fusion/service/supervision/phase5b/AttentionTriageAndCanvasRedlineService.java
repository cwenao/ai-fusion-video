package com.stonewu.fusion.service.supervision.phase5b;

import com.stonewu.fusion.service.supervision.SupervisionRequestContext;
import com.stonewu.fusion.service.supervision.SupervisionPrincipalResolver;
import com.stonewu.fusion.service.supervision.RenderAuthorization;
import org.springframework.context.ApplicationEventPublisher;
import com.stonewu.fusion.service.supervision.CanvasRepairWorker;
import com.stonewu.fusion.service.supervision.ApprovalDependencyDigestService;
import com.stonewu.fusion.service.supervision.StoryboardMutationGateway;
import org.springframework.beans.factory.annotation.Autowired;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.phase4a.MangaFxLayerSpecEntity;
import com.stonewu.fusion.entity.supervision.phase4a.SubShotSurgeryPlanEntity;
import com.stonewu.fusion.entity.supervision.phase5b.EpisodeAttentionTriageEntity;
import com.stonewu.fusion.entity.supervision.phase5b.RedShotZeroCostPreviewEntity;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.MangaFxLayerSpecMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.SubShotSurgeryPlanMapper;
import com.stonewu.fusion.mapper.supervision.phase5b.EpisodeAttentionTriageMapper;
import com.stonewu.fusion.mapper.supervision.phase5b.RedShotZeroCostPreviewMapper;
import com.stonewu.fusion.service.canvas.CanvasAccessPolicy;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.supervision.PartialSignOffService;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.TargetGovernanceState;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
import com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService;
import com.stonewu.fusion.service.supervision.phase2b.SurgicalRepairRouterService;
import com.stonewu.fusion.service.supervision.phase2b.SurgicalRepairRouterService.RegionBox;
import com.stonewu.fusion.service.supervision.phase4a.Phase4aMediaCompositorHelper.TimeRangeMs;
import com.stonewu.fusion.service.supervision.phase4a.Phase4aMediaCompositorHelper.ImpactFlashFrame;
import com.stonewu.fusion.service.supervision.phase4a.SubShotSurgeryAndMangaFxService;
import com.stonewu.fusion.service.supervision.phase4b.Phase4bOwnershipHelper;
import com.stonewu.fusion.service.supervision.phase5b.Phase5bOwnershipHelper.Key;
import com.stonewu.fusion.dto.supervision.phase5a.Phase5aContracts.Violation;
import com.stonewu.fusion.entity.supervision.phase5a.ActionSequenceStripEntity;
import com.stonewu.fusion.service.supervision.phase5a.KinematicActionAndHitStopService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.*;

import static com.stonewu.fusion.dto.supervision.phase5b.Phase5b.*;

@Service
@RequiredArgsConstructor
public class AttentionTriageAndCanvasRedlineService {
    @Autowired
    private ApprovalDependencyDigestService dependencies;

    @Autowired
    private StoryboardMutationGateway gateway;

    private final ApplicationEventPublisher events;
    private final RenderAuthorization authorization;
    private final SupervisionPrincipalResolver principals;
    private final Phase5bOwnershipHelper ownership;
    private final Phase4bOwnershipHelper boards;
    private final CanvasAccessPolicy access;
    private final TriageEvidence evidence;
    private final TriageMedia media;
    private final EpisodeAttentionTriageMapper triages;
    private final RedShotZeroCostPreviewMapper previews;
    private final StoryboardItemMapper shots;
    private final PartialSignOffService signOff;
    private final SurgicalRepairRouterService repairs;
    private final SubShotSurgeryAndMangaFxService surgery;
    private final SubShotSurgeryPlanMapper plans;
    private final MangaFxLayerSpecMapper layers;
    private final ReactiveEventOutboxService outbox;
    private final CanvasJson json;
    private final ObjectProvider<KinematicActionAndHitStopService> actions;

    // 既有时长列受数据库 CHECK 约束，长片的实测毫秒数仅存于同一行的审片摘要。
    private static final int DURATION_COLUMN_MAX_MS = 90_000;

    private record Summary(String revision, List<Shot> shots, List<Long> previewIds, Integer longReelDurationMs) {
    }

    @CacheEvict(value = "phase2bFlywheelMetrics", key = "#project")
    public Triage buildAttentionTriage(long project, Build req, CanvasActor actor) {
        MediaIoBoundary.requireOutsideTransaction();
        access.requireProjectEditor(id(project), actor);
        long episode = id(req.episodeId());
        boards.requireOwnedStoryboardEpisode(project, episode);
        List<TriageEvidence.Finding> inputs = inspect(project, episode);
        if (inputs.isEmpty()) {
            throw conflict("本集还没有镜头，请先创建分镜");
        }
        var result = media.render(project, episode, inputs, actor);
        var key = new Key(project, TargetKinds.STORYBOARD_EPISODE, episode);
        return ownership.locked(List.of(key), rows -> {
            access.requireProjectEditor(project, actor);
            boards.requireOwnedStoryboardEpisode(project, episode);
            rows.forEach(ownership::writable);
            if (!inputs.equals(inspect(project, episode))) {
                throw conflict("镜头或预审结果已更新，请重新生成审片");
            }
            var previous = find(project, episode);
            for (var red : result.previews()) {
                previews.insert(red);
            }
            boolean longReel = result.duration() != null && result.duration() > DURATION_COLUMN_MAX_MS;
            Summary summary = new Summary(UUID.randomUUID().toString(), result.shots(),
                    result.previews().stream().map(RedShotZeroCostPreviewEntity::getId).toList(),
                    longReel ? result.duration() : null);
            var row = EpisodeAttentionTriageEntity.builder().projectId(project).episodeId(episode)
                    .totalShotCount(inputs.size()).greenShotIdsJson(ids(result, "GREEN"))
                    .amberShotIdsJson(ids(result, "AMBER")).redShotIdsJson(ids(result, "RED"))
                    .greenContactStripMediaId(result.strip()).amberHighlightReelMediaId(result.reel())
                    .amberReelDurationMs(longReel ? null : result.duration()).greenBatchSignedOff(0)
                    .triageSummaryJson(json.write(summary)).build();
            if (previous == null) {
                triages.insert(row);
            } else {
                triages.update(row, Wrappers.<EpisodeAttentionTriageEntity>lambdaUpdate()
                        .eq(EpisodeAttentionTriageEntity::getId, previous.getId())
                        .set(result.strip() == null, EpisodeAttentionTriageEntity::getGreenContactStripMediaId, null)
                        .set(result.reel() == null, EpisodeAttentionTriageEntity::getAmberHighlightReelMediaId, null)
                        .set(row.getAmberReelDurationMs() == null, EpisodeAttentionTriageEntity::getAmberReelDurationMs, null));
            }
            return read(project, episode);
        });
    }

    private String ids(TriageMedia.Render result, String color) {
        return json.write(result.shots().stream().filter(s -> color.equals(s.color())).map(Shot::shotId).toList());
    }

    private List<TriageEvidence.Finding> inspect(long project, long episode) {
        var risks = motionRisks(project, episode);
        return boards.listProjectShots(project, List.of(episode)).stream()
                .map(s -> evidence.inspect(project, s, risks.getOrDefault(s.getId(), List.of()))).toList();
    }

    private Map<Long, List<String>> motionRisks(long project, long episode) {
        var result = new HashMap<Long, List<String>>();
        var service = actions.getObject();
        for (var strip : service.episodeStrips(project, episode)) {
            if ("PASSED".equals(strip.getMomentumGateStatus())) {
                continue;
            }
            var details = Arrays.stream(json.read(strip.getViolationDetailsJson(), Violation[].class))
                    .map(v -> "#" + v.fromShotId() + " → #" + v.toShotId() + " " + v.reason())
                    .toList();
            String reason = "动作链 " + strip.getSequenceCode() + " "
                    + ("BLOCKED".equals(strip.getMomentumGateStatus()) ? "动势未通过" : "动势待重验")
                    + " " + String.join("、", details);
            for (long id : service.shotIds(strip)) {
                result.computeIfAbsent(id, ignored -> new ArrayList<>()).add(reason.strip());
            }
        }
        return result;
    }

    private EpisodeAttentionTriageEntity find(long project, long episode) {
        return triages.selectOne(Wrappers.<EpisodeAttentionTriageEntity>lambdaQuery()
                .eq(EpisodeAttentionTriageEntity::getProjectId, project)
                .eq(EpisodeAttentionTriageEntity::getEpisodeId, episode));
    }

    public Triage latest(long project, long episode, CanvasActor actor) {
        access.requireProject(project, actor);
        return read(project, episode);
    }

    Triage read(long project, long episode) {
        var row = find(project, episode);
        if (row == null) {
            return null;
        }
        var summary = json.read(row.getTriageSummaryJson(), Summary.class);
        List<RedShotZeroCostPreviewEntity> reds = summary.previewIds().isEmpty() ? List.of()
                : previews.selectList(Wrappers.<RedShotZeroCostPreviewEntity>lambdaQuery()
                .eq(RedShotZeroCostPreviewEntity::getProjectId, project)
                .eq(RedShotZeroCostPreviewEntity::getEpisodeId, episode)
                .in(RedShotZeroCostPreviewEntity::getId, summary.previewIds())
                .orderByAsc(RedShotZeroCostPreviewEntity::getId));
        return new Triage(episode, summary.revision(), summary.shots(), row.getGreenContactStripMediaId(),
                row.getGreenBatchSignedOff() == 1, row.getAmberHighlightReelMediaId(),
                summary.longReelDurationMs() == null ? row.getAmberReelDurationMs() : summary.longReelDurationMs(), reds);
    }

    RedlineProtection protection(long project, long episode, Triage triage) {
        var ids = new ArrayList<Long>();
        ids.add(episode);
        List<StoryboardItem> reds = triage == null || triage.previews().isEmpty() ? List.of()
                : shots.selectList(Wrappers.<StoryboardItem>lambdaQuery()
                        .select(StoryboardItem::getId, StoryboardItem::getStoryboardSceneId)
                        .eq(StoryboardItem::getStoryboardEpisodeId, episode)
                        .in(StoryboardItem::getId, triage.previews().stream()
                                .map(RedShotZeroCostPreviewEntity::getShotId).toList()));
        for (var shot : reds) {
            ids.add(shot.getId());
            ids.add(shot.getStoryboardSceneId());
        }
        var locked = ownership.protectedTargets(project, ids);
        var targets = new LinkedHashMap<Long, List<RedlineTarget>>();
        var revisions = new HashMap<Key, RedlineTarget>();
        for (var shot : reds) {
            var keys = List.of(new Key(project, TargetKinds.STORYBOARD_EPISODE, episode),
                    new Key(project, TargetKinds.STORYBOARD_SCENE, shot.getStoryboardSceneId()),
                    new Key(project, TargetKinds.SHOT, shot.getId()));
            targets.put(shot.getId(), keys.stream().filter(locked::contains)
                    .map(key -> revisions.computeIfAbsent(key, k -> new RedlineTarget(k.kind(), k.target(),
                            dependencies.target(project, k.kind(), k.target()).targetVersion()))).toList());
        }
        return new RedlineProtection(locked.contains(new Key(project, TargetKinds.STORYBOARD_EPISODE, episode)),
                reds.stream().filter(shot -> locked.contains(new Key(project, TargetKinds.SHOT, shot.getId()))
                        || locked.contains(new Key(project, TargetKinds.STORYBOARD_SCENE, shot.getStoryboardSceneId())))
                        .map(StoryboardItem::getId).toList(), targets);
    }

    private Triage current(long project, long episode, String revision) {
        boards.requireOwnedStoryboardEpisode(project, episode);
        Triage triage = read(project, episode);
        if (triage == null || !triage.revision().equals(revision)) {
            throw conflict("审片单已变化，请刷新后再确认");
        }
        return triage;
    }

    private void requireOwnedPreview(long project, long episode, long previewId) {
        var preview = previews.selectById(previewId);
        if (preview == null || preview.getProjectId() != project || preview.getEpisodeId() != episode) {
            throw denied();
        }
    }

    private RedShotZeroCostPreviewEntity pending(Triage triage, long previewId) {
        var red = triage.previews().stream().filter(r -> r.getId() == previewId).findFirst().orElseThrow(
                () -> conflict("预览已过期，请刷新审片单"));
        if (!"PENDING".equals(red.getHumanDecision())) {
            throw conflict("已拍板，请刷新审片单");
        }
        return red;
    }

    private Shot checkShot(long project, Triage triage, long shotId, Map<Long, List<String>> risks) {
        var shot = triage.shots().stream().filter(s -> s.shotId() == shotId).findFirst().orElseThrow();
        var item = shots.selectOne(Wrappers.<StoryboardItem>lambdaQuery().eq(StoryboardItem::getId, shotId)
                .eq(StoryboardItem::getStoryboardEpisodeId, triage.episodeId()).last("FOR UPDATE"));
        if (item == null) {
            throw conflict("原镜头已移除，请重新生成审片");
        }
        var fresh = evidence.inspect(project, item, risks.getOrDefault(shotId, List.of())).measured(shot.durationMs());
        // 红灯画框会将动势改为待重验。允许该变化，仍严格比对原片、版本和独立预审证据。
        if (!shot.equals(fresh) && !("RED".equals(shot.color()) && "RED".equals(fresh.color())
                && shot.version() == fresh.version() && shot.mediaId().equals(fresh.mediaId())
                && fresh.videoUrlDigest().equals(shot.videoUrlDigest())
                && fresh.generatedVideoUrlDigest().equals(shot.generatedVideoUrlDigest())
                && fresh.dependencyDigest().equals(shot.dependencyDigest())
                && fresh.evidence().equals(shot.evidence()))) {
            throw conflict("镜头或预检结果已变更，请重新生成审片");
        }
        boards.findOwnedShot(project, shotId);
        return shot;
    }

    @CacheEvict(value = "phase2bFlywheelMetrics", key = "#project")
    public Triage decideAttentionTriage(long project, Decide req, CanvasActor actor, boolean humanAction) {
        if (!humanAction || !Boolean.TRUE.equals(req.humanAction()) || !access.canManageProject(id(project), actor)) {
            throw humanRequired();
        }
        long episode = id(req.episodeId());
        if (req.decision() == null || req.revision() == null || req.revision().isBlank()) {
            throw bad("请指定审片单和拍板操作");
        }
        boolean green = req.decision() == Decision.SIGN_OFF_GREEN;
        if (!green) {
            requireOwnedPreview(project, episode, id(req.previewId()));
        }
        Triage view = current(project, episode, req.revision());
        if (green && req.previewId() != null) {
            throw bad("批签绿灯镜头无需选择红灯预览");
        }
        List<Long> targets = green ? view.shots().stream().filter(s -> "GREEN".equals(s.color()))
                .map(Shot::shotId).sorted().toList() : List.of(pending(view, req.previewId()).getShotId());
        List<Key> keys = new ArrayList<>();
        keys.add(new Key(project, TargetKinds.STORYBOARD_EPISODE, episode));
        targets.forEach(shot -> keys.add(new Key(project, TargetKinds.SHOT, shot)));
        if (req.decision() == Decision.ADOPT_ZERO_COST_PREVIEW) {
            for (long shot : targets) {
                gateway.downstream(project, shot).forEach(node -> keys.add(new Key(project, node.kind(), node.id())));
            }
        }
        return ownership.locked(keys, rows -> {
            if (!access.canManageProject(project, actor)) {
                throw humanRequired();
            }
            Triage triage = current(project, episode, req.revision());
            if (green && (triage.greenBatchSignedOff() || targets.isEmpty())) {
                throw conflict("没有待签收的绿灯镜头");
            }
            ownership.requireAction(rows, "ATTENTION_TRIAGE");
            var risks = motionRisks(project, episode);
            var event = new LinkedHashMap<String, Object>();
            event.put("decision", req.decision());
            event.put("actorId", actor.userId());
            event.put("shotIds", targets);
            if (green) {
                for (long target : targets.stream().sorted().toList()) {
                    checkShot(project, triage, target, risks);
                }
                var approvals = targets.stream().map(t -> {
                    var current = dependencies.target(project, TargetKinds.SHOT, t);
                    return new PartialSignOffService.TargetItemRef(TargetKinds.SHOT, t, "三帧胶片墙签收",
                            current.targetVersion(), current.dependencyDigest());
                }).toList();
                signOff.batchSignOff(project, new PartialSignOffService.BatchSignOffRequest(
                        approvals, List.of(), true), actor.userId());
                triages.update(null, Wrappers.<EpisodeAttentionTriageEntity>lambdaUpdate()
                        .eq(EpisodeAttentionTriageEntity::getProjectId, project)
                        .eq(EpisodeAttentionTriageEntity::getEpisodeId, episode)
                        .set(EpisodeAttentionTriageEntity::getGreenBatchSignedOff, 1));
            } else {
                var red = pending(triage, req.previewId());
                var shot = checkShot(project, triage, red.getShotId(), risks);
                if (req.decision() == Decision.ADOPT_ZERO_COST_PREVIEW) {
                    if (red.getPaidCreditCost().signum() != 0) {
                        throw conflict("预览积分异常，请重新生成");
                    }
                    if (Boolean.TRUE.equals(shots.selectById(shot.shotId()).getVideoLocked())
                            && !TargetGovernanceState.parse(rows.get(new Key(project, TargetKinds.SHOT, shot.shotId()))
                                    .getState()).isProtected()) {
                        throw conflict("请先解锁原片再采纳预修");
                    }
                    String ref = MediaReference.of(boards.validateRequiredMedia(project, red.getPreviewMediaId(), "预览"));
                    gateway.revise(project, shot.shotId(), shot.version(), Map.of(
                            "video_url", ref, "generated_video_url", ref, "video_review_status", "PENDING"), actor.userId());
                } else if (req.decision() == Decision.AUTHORIZE_PAID_L15) {
                    if (red.getCompiledL15PlanId() == null) {
                        red.setCompiledL15PlanId(plan(project, shot, red.getDefectWindowStartMs(), red.getDefectCategory()));
                    }
                    event.put("planId", red.getCompiledL15PlanId());
                    if (red.getLinkedAnnotationId() != null) {
                        var principal = principals.require(project, true);
                        // 审片操作已消费一次性授权。渲染只继承人类身份和租约，避免把同一令牌再当作渲染授权。
                        var context = SupervisionRequestContext.current();
                        var scope = new SupervisionRequestContext.Scope(context.holderId(), context.dispatchId(),
                                null, humanAction, context.leaseTokens(), false);
                        var permit = SupervisionRequestContext.runWith(scope, () -> authorization.prepare(
                                project, TargetKinds.SHOT, shot.shotId(), principal, null, null, humanAction));
                        events.publishEvent(new CanvasRepairWorker.Order(project, episode, shot.shotId(), shot.version(),
                                shot.durationMs(), red.getLinkedAnnotationId(), red.getCompiledL15PlanId(), actor, principal, permit));
                    }
                }
                red.setHumanDecision(req.decision().name());
                red.setDecidedBy(actor.userId());
                red.setDecidedAt(LocalDateTime.now());
                previews.updateById(red);
                event.put("previewId", red.getId());
            }
            outbox.publishEvent(project, null, Phase2bEventTypes.ATTENTION_TRIAGE_DECIDED,
                    TargetKinds.STORYBOARD_EPISODE, episode, event);
            return read(project, episode);
        });
    }

    @CacheEvict(value = "phase2bFlywheelMetrics", key = "#project")
    public RedShotZeroCostPreviewEntity compileCanvasRedlineToPrescription(long project, Redline req, CanvasActor actor) {
        access.requireProjectEditor(id(project), actor);
        long episode = id(req.episodeId());
        boards.requireOwnedStoryboardEpisode(project, episode);
        long preview = id(req.previewId());
        requireOwnedPreview(project, episode, preview);
        RegionBox box = region(req.box());
        if (req.defect() == null || req.frameTimeMs() == null || req.frameTimeMs() < 0) {
            throw bad("请选择画面、时间和问题类型");
        }
        var view = read(project, episode);
        if (view == null) {
            throw conflict("请先生成审片单");
        }
        long target = pending(view, preview).getShotId();
        var key = new Key(project, TargetKinds.SHOT, target);
        var keys = new ArrayList<>(List.of(key, new Key(project, TargetKinds.STORYBOARD_EPISODE, episode)));
        var service = actions.getObject();
        List<ActionSequenceStripEntity> affected = req.defect() == Defect.MOMENTUM_REVERSE
                ? service.episodeStrips(project, episode).stream().filter(s -> service.shotIds(s).contains(target)).toList()
                : List.of();
        for (var strip : affected) {
            service.shotIds(strip).forEach(id -> keys.add(new Key(project, TargetKinds.SHOT, id)));
        }
        return ownership.locked(keys, rows -> {
            access.requireProjectEditor(project, actor);
            ownership.requireAction(rows, "CANVAS_REDLINE");
            var triage = current(project, episode, view.revision());
            var red = pending(triage, preview);
            Shot shot = checkShot(project, triage, target, motionRisks(project, episode));
            long time = req.frameTimeMs();
            if (time >= shot.durationMs()) {
                throw bad("请在视频时长内选择问题帧");
            }
            if (red.getLinkedAnnotationId() != null) {
                throw conflict("本次预览已生成处方，请刷新后查看");
            }
            String tag = switch (req.defect()) {
                case IDENTITY_BLEED, EXTRA_DIGITS_LIMB -> "CHARACTER_COLLAPSE";
                case TRAILING_LIP_FLAP -> "LIP_SYNC_MISMATCH";
                case MOMENTUM_REVERSE -> "ACTION_DISCONTINUITY";
                case SAFE_ZONE_OCCLUSION -> "COMPOSITION_LIGHTING";
            };
            var annotation = repairs.annotateAndCompile(project, new SurgicalRepairRouterService.AnnotateAndCompileRequest(
                    TargetKinds.SHOT, target, time, box, req.defect().name(), List.of(tag), shot.mediaId(),
                    SurgicalRepairRouterService.LEVEL_L1, null, null, null, null, null), actor.userId());
            red.setLinkedAnnotationId(annotation.annotationId());
            if (req.defect() == Defect.SAFE_ZONE_OCCLUSION || req.defect() == Defect.MOMENTUM_REVERSE || time == 0) {
                layers.insertIgnoreIfAbsent(project, target);
                var layer = surgery.upsertMangaFxSpecInCurrentTx(project, target,
                        req.defect() == Defect.SAFE_ZONE_OCCLUSION ? "INSET_REACTION_PIP" : "DUAL_DIAGONAL_CLASH",
                        "RADIAL_FOCUS", null);
                int frame = Math.toIntExact(time * 24 / 1000);
                layers.update(null, Wrappers.<MangaFxLayerSpecEntity>lambdaUpdate()
                        .eq(MangaFxLayerSpecEntity::getId, layer.id())
                        .set(MangaFxLayerSpecEntity::getImpactFlashFramesJson,
                                json.write(List.of(new ImpactFlashFrame(frame, frame + 2, true)))));
                red.setCompiledMangaFxId(layer.id());
            }
            if (req.defect() == Defect.MOMENTUM_REVERSE) {
                service.requestRecheck(project, episode, target, affected);
            }
            if (time > 0 && req.defect() != Defect.SAFE_ZONE_OCCLUSION) {
                red.setCompiledL15PlanId(plan(project, shot, time, req.defect().name()));
            }
            previews.updateById(red);
            return red;
        });
    }

    static RegionBox region(List<Double> box) {
        if (box == null || box.size() != 4 || box.stream().anyMatch(n -> n == null || !Double.isFinite(n) || n < 0 || n > 1)
                || box.get(2) < 0.0001 || box.get(3) < 0.0001
                || box.get(0) + box.get(2) > 1 || box.get(1) + box.get(3) > 1) {
            throw bad("请在画面内框选有效区域");
        }
        return new RegionBox(BigDecimal.valueOf(box.get(0)), BigDecimal.valueOf(box.get(1)),
                BigDecimal.valueOf(box.get(2)), BigDecimal.valueOf(box.get(3)));
    }

    // Phase 4A 的通用抢救接口固定按 70% 切分。这里保留精确的画框时间并生成同一 PLANNED 契约。
    private long plan(long project, Shot shot, long split, String note) {
        if (split <= 0 || split >= shot.durationMs()) {
            throw conflict("请先在首帧之后框选需要修复的尾段");
        }
        var row = SubShotSurgeryPlanEntity.builder().projectId(project).shotId(shot.shotId())
                .sourceVideoMediaId(shot.mediaId()).surgeryStrategy("TAIL_BRIDGE_GEN").status("PLANNED")
                .keepRangesJson(json.write(List.of(new TimeRangeMs(0, split))))
                .defectRangesJson(json.write(List.of(new TimeRangeMs(split, shot.durationMs()))))
                .savedComputePct(BigDecimal.valueOf(split * 100).divide(BigDecimal.valueOf(shot.durationMs()),
                        2, RoundingMode.HALF_UP)).diagnosisNote(note).build();
        plans.insert(row);
        return row.getId();
    }
}

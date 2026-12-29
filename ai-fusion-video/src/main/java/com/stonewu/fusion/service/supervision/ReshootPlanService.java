package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;

import org.springframework.beans.factory.annotation.Autowired;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.entity.supervision.director.DirectorPolicy;
import com.stonewu.fusion.entity.supervision.director.ReshootFreeze;
import com.stonewu.fusion.entity.supervision.director.RepresentativeTrial;
import com.stonewu.fusion.entity.supervision.phase3b.ShotTierRoutingPlanEntity;
import com.stonewu.fusion.mapper.supervision.director.DirectorPolicyMapper;
import com.stonewu.fusion.mapper.supervision.director.RepresentativeTrialMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.EventConsumerCursorMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.ProductionRunMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.ShotTierRoutingPlanMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.VoiceCastBindingMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.VisualAnchorMatrixMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.DirectorDirectiveMapper;
import com.stonewu.fusion.entity.supervision.phase4b.DirectorDirectiveEntity;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.generation.ProjectGenerationScope;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.service.supervision.kernel.RunEpochService;
import com.stonewu.fusion.service.supervision.kernel.EpisodeScheduleCircuitBreakerService.Forecast;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bOwnershipValidator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.*;

@Service
@RequiredArgsConstructor
public class ReshootPlanService {
    @Autowired
    private ChargeLedgerService charges;

    private final StoryboardItemMapper shots;
    private final DirectorDirectiveMapper directives;
    private final DirectorPolicyMapper policies;
    private final ReshootFreezeRegistry freezes;
    private final ImpactLineageService lineage;
    private final TargetGovernanceService governance;
    private final ApprovalDependencyDigestService evidence;
    private final Phase2bOwnershipValidator ownership;
    private final RunEpochService epochs;
    private final ProductionRunMapper runs;
    private final EventConsumerCursorMapper ledger;
    private final ShotTierRoutingPlanMapper routes;
    private final RepresentativeTrialMapper trials;
    private final VoiceCastBindingMapper voices;
    private final VisualAnchorMatrixMapper anchors;
    private final BudgetObservabilityService budgets;
    private final CanvasJson json;
    private final DispatchGuard guard;
    private final DirectorAuditLog audit;

    public record Source(String sourceKind, long sourceId, long runId, long runEpoch) {
    }

    public record Shot(Long shotId, String shotNumber, int targetVersion, String dependencyDigest,
                       String lockState, int lockVersion, long minUnits, long maxUnits, String routingDigest) {
    }

    public record Impact(Source source, List<Shot> affectedShots, String scopeDigest, long spentActualUnits,
                         long estimatedIncrementalMinUnits, long estimatedIncrementalMaxUnits,
                         LocalDateTime projectedCompletionAt, Map<String, LocalDateTime> latestStartAt,
                         Boolean deadlineBreach, int maxDirectBulkReshootShots, boolean representativeRequired) {
    }

    public record Approval(boolean representativeApproved, Long sessionId, Integer targetVersion,
                           String dependencyDigest, String scopeDigest) {
    }

    public record Money(long spentActualUnits, long reservedUnits, long frozenCount) {
    }

    public Money totals(long project) {
        long spent = 0;
        long reserved = 0;
        long frozen = 0;
        for (var row : ledger.totals(project, null)) {
            var data = json.object(row);
            if ("SETTLED".equals(data.path("status").asText())) {
                spent += data.path("actualUnits").asLong();
            } else if (!"RELEASED".equals(data.path("status").asText())) {
                reserved += data.path("quotedUnits").asLong();
                if ("FROZEN_UNKNOWN_CHARGE".equals(data.path("status").asText())) {
                    frozen += data.path("entries").asLong();
                }
            }
        }
        return new Money(spent, reserved, frozen);
    }

    private DirectorPolicy policy(long project) {
        return policies.selectOne(Wrappers.<DirectorPolicy>lambdaQuery().eq(DirectorPolicy::getProjectId, project));
    }

    public void configure(long project, int limit) {
        if (limit < 1 || limit > 100) {
            throw SupervisionException.invalid("直接重拍上限应为 1 至 100 镜");
        }
        var value = policy(project);
        if (value == null) {
            value = new DirectorPolicy();
            value.setProjectId(project);
        }
        value.setMaxDirectBulkReshootShots(limit);
        value.setUpdatedAt(LocalDateTime.now());
        policies.insertOrUpdate(value);
    }

    @Transactional(readOnly = true)
    public Impact preview(long project, Source source) {
        return evaluate(project, source);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Impact commitScope(long project, Source source, String digest) {
        charges.lockDispatch();
        var impact = evaluate(project, source);
        if (!impact.scopeDigest().equals(digest)) {
            throw ApprovalDependencyDigestService.stale();
        }
        if (impact.representativeRequired()) {
            freezes.register(project, source.sourceKind(), source.sourceId(),
                    impact.affectedShots().stream().map(Shot::shotId).toList());
        }
        return impact;
    }

    // 影响面取血缘与当前出场关系的并集。声线和锚点同时检查签收证据中实际绑定的引用。
    public Impact evaluate(long project, Source source) {
        var run = runs.selectById(source.runId());
        if (run == null || run.getProjectId() != project) {
            throw SupervisionException.notFound("运行不存在");
        }
        epochs.check(run, source.runEpoch());
        String kind = source.sourceKind();
        long id = source.sourceId();
        String dependency = null;
        Object sourceRevision = null;
        Set<Long> speakers = new HashSet<>();
        DirectorDirectiveEntity directive = null;
        Set<Long> selected = new HashSet<>();
        if ("directive".equals(kind)) {
            directive = directives.selectById(id);
            if (directive == null || directive.getProjectId() != project || !"DRY_RUN_READY".equals(directive.getStatus())) {
                throw SupervisionException.notFound("请重新预览导演手令");
            }
            for (var match : json.read(directive.getMatchedTargetsJson(), JsonNode.class)) {
                selected.add(match.path("shotId").asLong());
            }
        } else if ("voice".equals(kind)) {
            var voice = voices.selectById(id);
            if (voice == null || voice.getProjectId() != project) {
                throw SupervisionException.notFound("声线不存在");
            }
            sourceRevision = voice;
            lineage.affectedShots(project, TargetKinds.ASSET, voice.getCharacterAssetId())
                    .forEach(shot -> speakers.add(shot.getId()));
            dependency = "voices";
        } else if ("anchor".equals(kind)) {
            var anchor = anchors.selectById(id);
            if (anchor == null || anchor.getProjectId() != project) {
                throw SupervisionException.notFound("锚点不存在");
            }
            sourceRevision = anchor;
            dependency = "anchors";
        } else if (!"global".equals(kind) || id != project) {
            ownership.validateExistingTargetOwnership(project, kind, id);
            if (TargetKinds.ASSET.equals(kind) || TargetKinds.ASSET_ITEM.equals(kind)) {
                sourceRevision = evidence.target(project, kind, id).dependencyDigest();
            }
        }
        var items = dependency == null && directive == null ? lineage.affectedShots(project, kind, id)
                : lineage.affectedShots(project, "global", project);
        var plans = new HashMap<Long, ShotTierRoutingPlanEntity>();
        routes.selectList(Wrappers.<ShotTierRoutingPlanEntity>lambdaQuery()
                .eq(ShotTierRoutingPlanEntity::getProjectId, project)).forEach(p -> plans.put(p.getShotId(), p));
        var affected = new ArrayList<Shot>();
        long base = budgets.snapshot(project).videoUnitCost();
        for (var shot : items) {
            if (directive != null && !selected.contains(shot.getId())) {
                continue;
            }
            var proof = evidence.target(project, TargetKinds.SHOT, shot.getId());
            if (dependency != null && !speakers.contains(shot.getId())) {
                var node = json.read(proof.snapshot(), JsonNode.class).path("dependencies");
                var refs = "voices".equals(dependency) ? node.path("sound").path(dependency) : node.path(dependency);
                if (refs.findValues("id").stream().noneMatch(v -> v.asLong() == id)) {
                    continue;
                }
            }
            var state = governance.getSnapshot(project, TargetKinds.SHOT, shot.getId());
            var plan = plans.get(shot.getId());
            long upper = base;
            long lower = base;
            if (plan != null && plan.getEstimatedComputeUnits() != null) {
                long estimate = plan.getEstimatedComputeUnits().setScale(0, RoundingMode.CEILING).longValueExact();
                int branches = plan.getTournamentBranchCount() == null ? 1 : Math.max(1, plan.getTournamentBranchCount());
                lower = Math.min(base, Math.ceilDiv(estimate, branches));
                upper = Math.max(base, estimate);
            }
            affected.add(new Shot(shot.getId(), shot.getShotNumber(), proof.targetVersion(), proof.dependencyDigest(),
                    state.state(), state.version(), lower, upper, plan == null ? null : plan.getRoutingDigest()));
        }
        Forecast schedule = run.getScheduleJson() == null ? null : epochs.forecast(project, run.getId());
        int max = freezes.limit(project);
        String scope = json.hash(Arrays.asList(source, affected, sourceRevision,
                directive == null ? null : directive.getPatchActionsJson()));
        return new Impact(source, affected, scope, totals(project).spentActualUnits(),
                affected.stream().mapToLong(Shot::minUnits).sum(), affected.stream().mapToLong(Shot::maxUnits).sum(),
                schedule == null ? null : schedule.completion(), schedule == null ? Map.of() : schedule.latestStartAt(),
                schedule == null ? null : schedule.breach(), max, affected.size() > max);
    }

    private Source source(RepresentativeTrial trial) {
        return new Source(trial.getSourceKind(), trial.getSourceId(), trial.getRunId(), trial.getRunEpoch());
    }

    public static SupervisionException required() {
        return new SupervisionException(409, "REPRESENTATIVE_REQUIRED", "请先试制并确认代表镜", Map.of());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = RunEpochService.Held.class)
    public Impact approve(long project, Approval input, long actor) {
        charges.lockDispatch();
        if (!input.representativeApproved() || input.sessionId() == null) {
            throw required();
        }
        var trial = trials.selectOne(Wrappers.<RepresentativeTrial>lambdaQuery()
                .eq(RepresentativeTrial::getProjectId, project).eq(RepresentativeTrial::getSessionId, input.sessionId())
                .eq(RepresentativeTrial::getStatus, "SELECTED"));
        if (trial == null) {
            throw required();
        }
        epochs.requireOpen(epochs.lock(project, trial.getRunId(), trial.getRunEpoch()));
        var locked = trials.selectOne(Wrappers.<RepresentativeTrial>lambdaQuery()
                .eq(RepresentativeTrial::getId, trial.getId()).last("FOR UPDATE"));
        if (!trial.equals(locked)) {
            throw ApprovalDependencyDigestService.stale();
        }
        governance.lockTargetsForUpdate(project, List.of(new TargetGovernanceService.TargetKey(TargetKinds.SHOT, trial.getShotId())));
        var impact = evaluate(project, source(trial));
        if (!trial.getScopeDigest().equals(impact.scopeDigest()) || !impact.scopeDigest().equals(input.scopeDigest())
                || !trial.getTargetVersion().equals(input.targetVersion())
                || !trial.getDependencyDigest().equals(input.dependencyDigest())) {
            throw ApprovalDependencyDigestService.stale();
        }
        trial.setStatus("APPROVED");
        trial.setApprovedBy(actor);
        trials.updateById(trial);
        audit.append(project, trial.getId(), "REPRESENTATIVE_APPROVED", actor, trial.getTargetVersion());
        return impact;
    }

    // 标脏是已生效的变更。派单时从当前标脏来源判定拆单范围，试算无需创建冻结记录。
    private List<ReshootFreeze> restricted(long project, List<Long> ids) {
        var blocked = new ArrayList<>(freezes.intersecting(project, ids));
        var dirty = new LinkedHashMap<TargetGovernanceService.TargetKey, List<Long>>();
        for (var state : governance.listByProject(project, TargetKinds.SHOT, "DIRTY")) {
            if (state.dirtySourceId() != null && state.dirtySourceKind() != null) {
                var key = new TargetGovernanceService.TargetKey(state.dirtySourceKind(), state.dirtySourceId());
                dirty.computeIfAbsent(key, k -> new ArrayList<>()).add(state.targetId());
            }
        }
        int limit = freezes.limit(project);
        dirty.forEach((key, targets) -> {
            if (targets.size() > limit && !Collections.disjoint(ids, targets)) {
                var block = new ReshootFreeze();
                block.setSourceKind(key.targetKind());
                block.setSourceId(key.targetId());
                block.setShotIdsJson(json.write(targets));
                blocked.add(block);
            }
        });
        return blocked;
    }

    public void requireDirective(long project, long id, List<Long> ids) {
        boolean large = ids.size() > freezes.limit(project);
        var blocked = restricted(project, ids);
        if (!large && blocked.isEmpty()) {
            return;
        }
        guard.requireOpen();
        var approvals = approvals(project, null, null);
        if (large && !approved(project, "directive", id, ids, approvals)) {
            throw required();
        }
        requireCoverage(project, ids, blocked, approvals);
    }

    public void requireBulk(ProjectGenerationScope scope) {
        requireBulk(scope.projectId(), scope.productionRunId(), scope.runEpoch(), scope.targetIds(), scope.regenerate());
    }

    public void requireProduction(long project, Long run, Long epoch, List<Long> ids) {
        boolean existing = ids.size() > freezes.limit(project) && shots.selectByIds(ids).stream()
                .anyMatch(shot -> shot.getGeneratedVideoUrl() != null || shot.getVideoUrl() != null);
        requireBulk(project, run, epoch, ids, existing);
    }

    private void requireBulk(long project, Long run, Long epoch, List<Long> ids, boolean regenerate) {
        var blocked = restricted(project, ids);
        boolean large = regenerate && ids.size() > freezes.limit(project);
        if (!large && blocked.isEmpty()) {
            if (regenerate && (run != null || epoch != null) && !executable(project, run, epoch)) {
                throw RunEpochService.stale();
            }
            return;
        }
        guard.requireOpen();
        if (run == null || epoch == null) {
            throw required();
        }
        var approvals = approvals(project, run, epoch);
        requireCoverage(project, ids, blocked, approvals);
        if (large && !approved(project, null, null, ids, approvals)) {
            throw required();
        }
    }

    private boolean executable(long project, Long runId, Long epoch) {
        if (runId == null || epoch == null) {
            return false;
        }
        var run = runs.selectById(runId);
        return run != null && run.getProjectId() == project && "RUNNING".equals(run.getStatus())
                && RunEpochService.epoch(run) == epoch
                && (run.getScheduleJson() == null || !epochs.forecast(project, runId).breach());
    }

    private void requireCoverage(long project, List<Long> ids, List<ReshootFreeze> blocked,
                                 List<RepresentativeTrial> approvals) {
        for (var block : blocked) {
            var targets = new HashSet<>(Arrays.asList(json.read(block.getShotIdsJson(), Long[].class)));
            var intersection = ids.stream().filter(targets::contains).toList();
            if (!approved(project, block.getSourceKind(), block.getSourceId(), intersection, approvals)) {
                throw required();
            }
        }
    }

    private List<RepresentativeTrial> approvals(long project, Long run, Long epoch) {
        return trials.selectList(Wrappers.<RepresentativeTrial>lambdaQuery()
                .eq(RepresentativeTrial::getProjectId, project)
                .eq(run != null, RepresentativeTrial::getRunId, run)
                .eq(epoch != null, RepresentativeTrial::getRunEpoch, epoch)
                .eq(RepresentativeTrial::getStatus, "APPROVED")
                .isNotNull(RepresentativeTrial::getApprovedBy).orderByDesc(RepresentativeTrial::getId));
    }

    private boolean approved(long project, String kind, Long id, List<Long> requested,
                             List<RepresentativeTrial> approvals) {
        for (var trial : approvals) {
            if (kind != null && (!kind.equals(trial.getSourceKind()) || !id.equals(trial.getSourceId()))) {
                continue;
            }
            if (kind == null && "directive".equals(trial.getSourceKind())) {
                continue;
            }
            var run = runs.selectById(trial.getRunId());
            if (run == null || run.getProjectId() != project || !"RUNNING".equals(run.getStatus())
                    || RunEpochService.epoch(run) != trial.getRunEpoch()) {
                continue;
            }
            var current = evaluate(project, source(trial));
            if (trial.getScopeDigest().equals(current.scopeDigest()) && !Boolean.TRUE.equals(current.deadlineBreach())
                    && current.affectedShots().stream().map(Shot::shotId).toList().containsAll(requested)) {
                return true;
            }
        }
        return false;
    }
}

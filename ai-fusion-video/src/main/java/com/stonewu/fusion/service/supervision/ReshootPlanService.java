package com.stonewu.fusion.service.supervision;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.entity.supervision.director.DirectorPolicy;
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
    private final StoryboardItemMapper shots;
    private final DirectorDirectiveMapper directives;
    private final DirectorPolicyMapper policies;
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

    private int limit(long project) {
        var configured = policy(project);
        return configured == null ? 3 : configured.getMaxDirectBulkReshootShots();
    }

    // 影响面取血缘与当前出场关系的并集。声线和锚点同时检查签收证据中实际绑定的引用。
    public Impact preview(long project, Source source) {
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
        long base = budgets.getBudgetStatus(project).videoUnitCost();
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
        int max = limit(project);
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

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Impact approve(long project, Approval input, long actor) {
        if (!input.representativeApproved() || input.sessionId() == null) {
            throw required();
        }
        var trial = trials.selectOne(Wrappers.<RepresentativeTrial>lambdaQuery()
                .eq(RepresentativeTrial::getProjectId, project).eq(RepresentativeTrial::getSessionId, input.sessionId())
                .eq(RepresentativeTrial::getStatus, "SELECTED").last("FOR UPDATE"));
        if (trial == null) {
            throw required();
        }
        epochs.requireOpen(epochs.lock(project, trial.getRunId(), trial.getRunEpoch()));
        governance.lockTargetsForUpdate(project, List.of(new TargetGovernanceService.TargetKey(TargetKinds.SHOT, trial.getShotId())));
        var impact = preview(project, source(trial));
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

    public void requireDirective(long project, long id, List<Long> shots) {
        if (shots.size() <= limit(project)) {
            return;
        }
        var approvals = trials.selectList(Wrappers.<RepresentativeTrial>lambdaQuery()
                .eq(RepresentativeTrial::getProjectId, project).eq(RepresentativeTrial::getSourceKind, "directive")
                .eq(RepresentativeTrial::getSourceId, id).eq(RepresentativeTrial::getStatus, "APPROVED")
                .isNotNull(RepresentativeTrial::getApprovedBy).orderByDesc(RepresentativeTrial::getId));
        for (var trial : approvals) {
            var run = runs.selectById(trial.getRunId());
            if (run == null || !"RUNNING".equals(run.getStatus()) || RunEpochService.epoch(run) != trial.getRunEpoch()) {
                continue;
            }
            var current = preview(project, source(trial));
            if (current.scopeDigest().equals(trial.getScopeDigest()) && !Boolean.TRUE.equals(current.deadlineBreach())
                    && current.affectedShots().stream().map(Shot::shotId).sorted().toList().equals(shots)) {
                return;
            }
        }
        throw required();
    }

    public void requireBulk(ProjectGenerationScope scope) {
        if (scope.regenerate()) {
            requireBulk(scope.projectId(), scope.productionRunId(), scope.runEpoch(), scope.targetIds());
        }
    }

    public void requireProduction(long project, Long run, Long epoch, List<Long> ids) {
        if (ids.size() > limit(project) && shots.selectByIds(ids).stream()
                .anyMatch(s -> s.getGeneratedVideoUrl() != null || s.getVideoUrl() != null)) {
            requireBulk(project, run, epoch, ids);
        }
    }

    private void requireBulk(long project, Long run, Long epoch, List<Long> ids) {
        if (ids.size() <= limit(project)) {
            return;
        }
        guard.requireOpen();
        if (run == null || epoch == null) {
            throw required();
        }
        var candidates = trials.selectList(Wrappers.<RepresentativeTrial>lambdaQuery()
                .eq(RepresentativeTrial::getProjectId, project)
                .eq(RepresentativeTrial::getRunId, run)
                .eq(RepresentativeTrial::getRunEpoch, epoch)
                .eq(RepresentativeTrial::getStatus, "APPROVED").isNotNull(RepresentativeTrial::getApprovedBy));
        for (var trial : candidates) {
            if ("directive".equals(trial.getSourceKind())) {
                continue;
            }
            var impact = preview(project, source(trial));
            if (trial.getScopeDigest().equals(impact.scopeDigest())
                    && impact.affectedShots().stream().map(Shot::shotId).toList().containsAll(ids)) {
                return;
            }
        }
        throw required();
    }
}

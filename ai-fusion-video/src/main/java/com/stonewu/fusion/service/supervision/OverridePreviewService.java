package com.stonewu.fusion.service.supervision;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.entity.supervision.DeliverySignoff;
import com.stonewu.fusion.entity.supervision.ComplianceDecision;
import com.stonewu.fusion.mapper.supervision.ComplianceDecisionMapper;
import com.stonewu.fusion.entity.supervision.DeliverySnapshot;
import com.stonewu.fusion.entity.supervision.phase3b.ShotTierRoutingPlanEntity;
import com.stonewu.fusion.mapper.supervision.DeliverySignoffMapper;
import com.stonewu.fusion.mapper.supervision.DeliverySnapshotMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.ShotTierRoutingPlanMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bOwnershipValidator;
import com.stonewu.fusion.service.supervision.runtime.PrincipalScope;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.*;

@Service
@RequiredArgsConstructor
public class OverridePreviewService {
    private final ChargeLedgerService charges;
    private final ImpactLineageService lineage;
    private final DecisionInboxService decisions;
    private final TargetGovernanceService governance;
    private final ApprovalDependencyDigestService proof;
    private final Phase2bOwnershipValidator ownership;
    private final DeliverySnapshotMapper snapshots;
    private final DeliverySignoffMapper signs;
    private final ComplianceDecisionMapper compliance;
    private final BudgetObservabilityService budgets;
    private final DirectorDeskService desk;
    private final ShotTierRoutingPlanMapper routes;
    private final CanvasJson json;

    public record Target(String targetKind, long targetId, int targetVersion, Long decisionId, Integer decisionVersion) {
    }

    public record Confirmation(Target target, String previewDigest) {
    }

    public record Shot(long shotId, int version, String dependencyDigest, long units) {
    }

    public record Preview(List<Shot> affectedShots, List<String> invalidatedSignatures, long incrementalUnits,
                          LocalDateTime projectedCompletionAt, String dependencyDigest, String previewDigest) {
    }

    @Transactional(readOnly = true)
    public Preview preview(long project, Target target) {
        String kind = TargetKinds.normalize(target.targetKind());
        ownership.validateExistingTargetOwnership(project, kind, target.targetId());
        var evidence = proof.target(project, kind, target.targetId());
        if (target.targetVersion() != evidence.targetVersion()) {
            throw ApprovalDependencyDigestService.stale();
        }
        var signatures = new TreeSet<String>();
        var affected = new ArrayList<Shot>();
        var ids = new HashSet<Long>();
        var states = new TreeMap<String, Integer>();
        var base = budgets.snapshot(project).videoUnitCost();
        var prices = new HashMap<Long, Long>();
        for (var route : routes.selectList(Wrappers.<ShotTierRoutingPlanEntity>lambdaQuery()
                .eq(ShotTierRoutingPlanEntity::getProjectId, project))) {
            if (route.getEstimatedComputeUnits() != null) {
                prices.put(route.getShotId(), route.getEstimatedComputeUnits().setScale(0, RoundingMode.CEILING).longValueExact());
            }
        }
        bindLock(project, kind, target.targetId(), states, signatures);
        for (var item : lineage.affectedShots(project, kind, target.targetId())) {
            long id = item.getId();
            ids.add(id);
            bindLock(project, TargetKinds.SHOT, id, states, signatures);
            var shot = proof.target(project, TargetKinds.SHOT, id);
            affected.add(new Shot(id, shot.targetVersion(), shot.dependencyDigest(), prices.getOrDefault(id, (long) base)));
        }
        affected.sort(Comparator.comparingLong(Shot::shotId));
        for (var snapshot : snapshots.selectList(Wrappers.<DeliverySnapshot>lambdaQuery()
                .eq(DeliverySnapshot::getProjectId, project).in(DeliverySnapshot::getStatus, "FROZEN", "DELIVERED"))) {
            var targets = json.read(snapshot.getShotTargetsJson(), JsonNode.class).path("targets");
            if (targets.findValues("shotId").stream().noneMatch(t -> ids.contains(t.asLong()))) {
                continue;
            }
            for (var approval : compliance.selectList(Wrappers.<ComplianceDecision>lambdaQuery()
                    .eq(ComplianceDecision::getDeliverySnapshotId, snapshot.getId())
                    .eq(ComplianceDecision::getDecision, "APPROVE"))) {
                signatures.add("合规签署 #" + approval.getId() + " · " + approval.getRoleCode());
            }
            for (var sign : signs.selectList(Wrappers.<DeliverySignoff>lambdaQuery()
                    .eq(DeliverySignoff::getDeliverySnapshotId, snapshot.getId()))) {
                signatures.add("交付快照 #" + snapshot.getId() + " · " + sign.getRoleCode() + " #" + sign.getId());
            }
        }
        var progress = desk.progress(project, null);
        var digest = json.hash(Arrays.asList(project, target, evidence.dependencyDigest(), states, affected, signatures,
                progress.runId(), progress.runEpoch(), progress.latestStartAt()));
        return new Preview(affected, List.copyOf(signatures), affected.stream().mapToLong(Shot::units).sum(),
                progress.projectedCompletionAt(), evidence.dependencyDigest(), digest);
    }

    private void bindLock(long project, String kind, long id, Map<String, Integer> states, Set<String> signs) {
        var state = governance.getSnapshot(project, kind, id);
        states.put(kind + ":" + id, state.version());
        if (state.lockedBy() != null) {
            signs.add(kind + " #" + id + " · 锁稿 v" + state.version() + " · " + state.lockedBy());
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public DecisionInboxService.DecisionView confirm(long project, Confirmation input, long actor) {
        charges.lockDispatch();
        SupervisionApproval.requireManager(PrincipalScope.current() == null);
        var target = input.target();
        var first = preview(project, target);
        var keys = new ArrayList<TargetGovernanceService.TargetKey>();
        keys.add(new TargetGovernanceService.TargetKey(target.targetKind(), target.targetId()));
        first.affectedShots().forEach(s -> keys.add(new TargetGovernanceService.TargetKey(TargetKinds.SHOT, s.shotId())));
        governance.lockTargetsForUpdate(project, keys.stream().distinct().toList());
        if (!preview(project, target).previewDigest().equals(input.previewDigest())) {
            throw ApprovalDependencyDigestService.stale();
        }
        Long id = target.decisionId();
        Integer version = target.decisionVersion();
        if (id == null) {
            var request = new DecisionInboxService.SubmitDecisionRequest("EXCEPTION_ESCALATION", "LOCKED_OVERRIDE",
                    "画框微创 · 单次覆写", null, target.targetKind(), target.targetId(), List.of(),
                    Map.of("previewDigest", input.previewDigest()), "DIRECTOR", null, false);
            var row = decisions.submit(project, request, actor);
            id = row.id();
            version = row.version();
        } else {
            var row = decisions.lockDecision(project, id);
            if (!"LOCKED_OVERRIDE".equals(row.getCategory()) || !target.targetKind().equals(row.getTargetKind())
                    || !Objects.equals(row.getTargetId(), target.targetId()) || !Objects.equals(version, row.getVersion())
                    || row.getTargetIdsJson() != null && json.read(row.getTargetIdsJson(), JsonNode.class).size() > 0) {
                throw ApprovalDependencyDigestService.stale();
            }
        }
        return decisions.confirmRedline(project, id, version, actor);
    }
}

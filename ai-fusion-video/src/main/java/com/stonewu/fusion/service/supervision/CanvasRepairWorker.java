package com.stonewu.fusion.service.supervision;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.supervision.DeliverySnapshot;
import com.stonewu.fusion.entity.supervision.phase4a.SubShotSurgeryPlanEntity;
import com.stonewu.fusion.mapper.supervision.DeliverySnapshotMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.RepairPinpointAnnotationMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.SubShotSurgeryPlanMapper;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.supervision.phase2b.ProductionRunRuntimeService;
import com.stonewu.fusion.service.supervision.runtime.ExecutionPrincipal;
import com.stonewu.fusion.service.supervision.runtime.PrincipalScope;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionalEventListener;

@Slf4j
@Service
@RequiredArgsConstructor
public class CanvasRepairWorker {
    private final RepairPinpointAnnotationMapper annotations;
    private final SubShotSurgeryPlanMapper plans;
    private final DeliverySnapshotMapper snapshots;
    private final ProductionRunRuntimeService runs;
    private final SupervisionPrincipalResolver principals;
    private final BoundedSelfHealService repair;
    private final CanvasHotSplice splice;

    public record Order(long project, long episode, long shot, int version, long duration, long annotation, long plan,
                        CanvasActor actor, ExecutionPrincipal principal, RenderAuthorization.Permit permit) {
    }

    @TransactionalEventListener
    public void submitted(Order order) {
        Thread.startVirtualThread(() -> {
            try {
                PrincipalScope.runWith(order.principal(), null, () -> {
                    process(order);
                    return null;
                });
            } catch (RuntimeException failure) {
                log.warn("画框返修未完成 plan={} type={}", order.plan(), failure.getClass().getSimpleName());
                record(order, "REVIEW_REQUIRED", null);
            }
        });
    }

    private void process(Order order) {
        long project = order.project();
        var principal = principals.require(project, true);
        SupervisionApproval.requireManager(principals.canForceRelease(project, principal));
        var source = annotations.selectById(order.annotation());
        if (source == null || source.getProjectId() != project || source.getTargetId() != order.shot()
                || snapshots.exists(Wrappers.<DeliverySnapshot>lambdaQuery().eq(DeliverySnapshot::getProjectId, project)
                .eq(DeliverySnapshot::getEpisodeId, order.episode()).in(DeliverySnapshot::getStatus, "FROZEN", "DELIVERED"))) {
            throw ApprovalDependencyDigestService.stale();
        }
        var run = runs.createOrGetRun(project, new ProductionRunRuntimeService.CreateOrGetRunRequest(
                "canvas-" + order.episode(), "episode:" + order.episode(), null, null), principal.userId());
        var region = new BoundedSelfHealService.Region(source.getRegionX().doubleValue(), source.getRegionY().doubleValue(),
                source.getRegionWidth().doubleValue(), source.getRegionHeight().doubleValue());
        long time = source.getFrameTimestampMs();
        for (int attempt = 1; attempt <= BoundedSelfHealService.MAX_ATTEMPTS; attempt++) {
            var request = new BoundedSelfHealService.Request("canvas:" + order.annotation() + ":" + attempt,
                    run.id(), run.runEpoch(), order.shot(), order.version(), source.getDirectorComment(),
                    Math.max(0, time - 100), Math.min(order.duration(), time + 350), region, 0,
                    List.of("A_CORE", "B_TRANSITION"));
            var result = repair.repair(project, request, order.actor(), order.permit());
            if ("PROMOTED".equals(result.getStatus())) {
                var output = splice.render(project, order.episode(), order.shot(), result.getMediaId(), order.actor());
                record(order, "SPLICED", output.mediaId());
                return;
            }
            if (!"RETRY_ALLOWED".equals(result.getStatus())) {
                break;
            }
        }
        record(order, "REVIEW_REQUIRED", null);
    }

    private void record(Order order, String status, String media) {
        plans.update(null, Wrappers.<SubShotSurgeryPlanEntity>lambdaUpdate()
                .eq(SubShotSurgeryPlanEntity::getProjectId, order.project())
                .eq(SubShotSurgeryPlanEntity::getShotId, order.shot())
                .eq(SubShotSurgeryPlanEntity::getId, order.plan())
                .eq(SubShotSurgeryPlanEntity::getStatus, "PLANNED")
                .set(SubShotSurgeryPlanEntity::getStatus, status)
                .set(SubShotSurgeryPlanEntity::getSplicedOutputMediaId, media));
    }
}

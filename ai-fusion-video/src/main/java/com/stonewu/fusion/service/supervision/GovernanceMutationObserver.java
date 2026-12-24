package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.service.canvas.model.CanvasValueType;
import com.stonewu.fusion.service.resource.ResourceMutationObserver;
import com.stonewu.fusion.service.resource.model.ResourceChange;
import com.stonewu.fusion.service.resource.model.ResourceCommand;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.service.resource.model.ResourceMutation;
import com.stonewu.fusion.service.resource.model.ResourceOperation;
import com.stonewu.fusion.service.resource.model.ResourcePatchCommand;
import lombok.RequiredArgsConstructor;
import com.stonewu.fusion.service.supervision.TargetGovernanceService.TargetKey;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static com.stonewu.fusion.service.canvas.model.CanvasValueType.ASSET;
import static com.stonewu.fusion.service.canvas.model.CanvasValueType.ASSET_ITEM;
import static com.stonewu.fusion.service.canvas.model.CanvasValueType.SCRIPT;
import static com.stonewu.fusion.service.canvas.model.CanvasValueType.SCRIPT_EPISODE;
import static com.stonewu.fusion.service.canvas.model.CanvasValueType.SCRIPT_SCENE;
import static com.stonewu.fusion.service.canvas.model.CanvasValueType.SHOT;
import static com.stonewu.fusion.service.canvas.model.CanvasValueType.STORYBOARD;
import static com.stonewu.fusion.service.canvas.model.CanvasValueType.STORYBOARD_EPISODE;
import static com.stonewu.fusion.service.canvas.model.CanvasValueType.STORYBOARD_SCENE;

/**
 * 接入 ResourceCommandService 事务链路的监督拦截器：
 * 1. 写入前/提交前拦截他方持有的有效目标写入租约（LEASE_CONFLICT）
 * 2. 拦截未经授权的已锁稿目标覆写（LOCKED_OVERWRITE_FORBIDDEN）
 * 3. 当上游剧本场次或资产发生变更时，沿血缘自动级联标脏受波及下游镜头/成品
 */
@Component
@RequiredArgsConstructor
public class GovernanceMutationObserver implements ResourceMutationObserver {
    private static final Set<CanvasValueType> GOVERNED_TYPES = Set.of(
            SCRIPT, SCRIPT_EPISODE, SCRIPT_SCENE,
            ASSET, ASSET_ITEM,
            STORYBOARD, STORYBOARD_EPISODE, STORYBOARD_SCENE, SHOT);

    private static final Set<CanvasValueType> UPSTREAM_CASCADE_TYPES = Set.of(
            SCRIPT_SCENE, ASSET, ASSET_ITEM);

    private static final Set<String> NON_CONTENT_FIELDS = Set.of(
            "version", "updateTime", "items", "scenes", "episodes", "children");

    private final TargetLeaseService leaseService;
    private final TargetGovernanceService governanceService;
    private final ImpactLineageService lineageService;

    @Override
    public void validateAndApply(ResourceMutation mutation, ResourceCommandContext context) {
        if (mutation == null || mutation.changes() == null || mutation.changes().isEmpty()) {
            return;
        }
        SupervisionRequestContext.Scope scope = SupervisionRequestContext.current();
        Long actorId = context == null || context.actor() == null ? null : context.actor().userId();
        boolean trustedWriteback = scope.trustedSystemWriteback()
                && context != null
                && "system".equals(context.origin());

        // 同一命令可变更多个上游对象，预先合并下游，避免按命令顺序交错加锁。
        Map<Long, List<TargetKey>> targets = new TreeMap<>();
        for (ResourceChange change : mutation.changes()) {
            if (change.projectId() == null || !GOVERNED_TYPES.contains(change.resourceType())
                    || isPurelyParentVersionBump(change)) {
                continue;
            }
            var keys = targets.computeIfAbsent(change.projectId(), ignored -> new ArrayList<>());
            String kind = TargetKinds.from(change.resourceType());
            if (!trustedWriteback) {
                keys.add(new TargetKey(kind, change.resourceId()));
            }
            if (UPSTREAM_CASCADE_TYPES.contains(change.resourceType()) && !change.changedFields().isEmpty()) {
                for (var next : lineageService.downstream(change.projectId(), kind, change.resourceId())) {
                    keys.add(new TargetKey(next.kind(), next.id()));
                }
            }
        }
        targets.forEach(governanceService::lockTargetsForUpdate);

        for (ResourceChange change : mutation.changes()) {
            if (change.projectId() == null || !GOVERNED_TYPES.contains(change.resourceType())) {
                continue;
            }
            if (isPurelyParentVersionBump(change)) {
                continue;
            }
            String kind = TargetKinds.from(change.resourceType());
            long targetId = change.resourceId();

            if (!trustedWriteback) {
                // 1. 并发租约冲突校验
                leaseService.requireWriteAllowed(change.projectId(), kind, targetId, scope.holderId());

                // 2. 锁稿基线覆写保护校验
                governanceService.requireWritable(
                        change.projectId(),
                        kind,
                        targetId,
                        false,
                        false,
                        scope.overrideToken(),
                        scope.humanOverride());
            }

            // 3. 上游场次/资产发生实质变更时自动触发下游血缘级联标脏（包含已授权的异步生成回填）
            if (UPSTREAM_CASCADE_TYPES.contains(change.resourceType()) && !change.changedFields().isEmpty()) {
                String reason = "上游 " + kind + " #" + targetId + " 字段变更（"
                        + String.join(", ", change.changedFields()) + "）";
                // 已通过写入校验且上游实质变更，原有下游签收也必须失效。
                lineageService.propagateDirty(change.projectId(), kind, targetId, reason, actorId, true);
            }
        }
    }

    @Override
    public void before(ResourceCommand command, ResourceCommandContext context) {
        if (command instanceof ResourcePatchCommand patch && patch.operation() == ResourceOperation.PATCH) {
            if (patch.resourceType() == SHOT && patch.patch() != null && patch.patch().has("videoLockReason")) {
                // 人类单镜解锁动作由 EditorEditPolicy 与业务层统一审计
                return;
            }
        }
    }

    private boolean isPurelyParentVersionBump(ResourceChange change) {
        if (change.changedFields() == null || change.changedFields().isEmpty()) {
            return true;
        }
        return NON_CONTENT_FIELDS.containsAll(change.changedFields());
    }
}

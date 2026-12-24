package com.stonewu.fusion.service.supervision;

import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.repository.resource.ResourceReadRepository;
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
import java.util.HashMap;
import java.util.HashSet;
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
    private final ResourceReadRepository resources;

    @Override
    public void validateAndApply(ResourceMutation mutation, ResourceCommandContext context) {
        if (mutation == null || mutation.changes() == null || mutation.changes().isEmpty()) {
            return;
        }
        SupervisionRequestContext.Scope scope = SupervisionRequestContext.current();
        boolean trustedWriteback = scope.trustedSystemWriteback() && "system".equals(context.origin());
        Map<Long, List<ResourceChange>> projects = new TreeMap<>();
        Set<Long> removedProjects = new HashSet<>();
        for (ResourceChange change : mutation.changes()) {
            if (change.deleted() && change.resourceType() == CanvasValueType.PROJECT) {
                removedProjects.add(change.resourceId());
            }
            if (change.projectId() != null && GOVERNED_TYPES.contains(change.resourceType())
                    && (change.deleted() || !isPurelyParentVersionBump(change))) {
                projects.computeIfAbsent(change.projectId(), ignored -> new ArrayList<>()).add(change);
            }
        }
        Map<Long, JsonNode> before = mutation.changes().stream().anyMatch(c -> c.deleted() && c.resourceType() == SHOT)
                ? mutation.previousShots() : Map.of();
        projects.forEach((project, changes) -> applyProject(project, changes, before, removedProjects.contains(project),
                trustedWriteback, context, scope));
    }

    private void applyProject(Long project, List<ResourceChange> changes, Map<Long, JsonNode> before,
                              boolean projectDeleted, boolean trustedWriteback, ResourceCommandContext context,
                              SupervisionRequestContext.Scope scope) {
        Set<TargetKey> targets = new HashSet<>();
        Map<TargetKey, Boolean> deleted = new HashMap<>();
        for (var change : changes) {
            TargetKey key = target(change);
            if (change.deleted()) {
                boolean locked = change.resourceType() == SHOT && before.get(change.resourceId()).path("videoLocked").asBoolean();
                deleted.put(key, locked);
                targets.add(key);
            } else if (!trustedWriteback) {
                targets.add(key);
            }
        }

        Map<TargetKey, List<ImpactLineageService.NodeKey>> cascades = new HashMap<>();
        for (var change : changes) {
            if (projectDeleted || !UPSTREAM_CASCADE_TYPES.contains(change.resourceType())) {
                continue;
            }
            var key = target(change);
            var downstream = lineageService.downstream(project, key.targetKind(), key.targetId()).stream()
                    .filter(next -> !deleted.containsKey(new TargetKey(next.kind(), next.id())))
                    .filter(next -> !resources.historical(CanvasValueType.fromCode(next.kind()), next.id()).deleted())
                    .toList();
            cascades.put(key, downstream);
            downstream.forEach(next -> targets.add(new TargetKey(next.kind(), next.id())));
        }
        governanceService.lockMutationTargets(project, targets, deleted);

        for (var change : changes) {
            var key = target(change);
            if (change.deleted()) {
                leaseService.requireDeletionAllowed(project, key, context.actor());
            } else if (!trustedWriteback) {
                leaseService.requireWriteAllowed(project, key.targetKind(), key.targetId(), scope.holderId());
                governanceService.requireWritable(project, key.targetKind(), key.targetId(),
                        false, false, scope.overrideToken(), scope.humanOverride());
            }
            if (cascades.containsKey(key)) {
                String reason = "上游 " + key.targetKind() + " #" + key.targetId() + " 字段变更（"
                        + String.join(", ", change.changedFields()) + "）";
                lineageService.markDownstream(project, key.targetKind(), key.targetId(), reason,
                        context.actor().userId(), true, cascades.get(key));
            }
        }
    }

    private TargetKey target(ResourceChange change) {
        return new TargetKey(TargetKinds.from(change.resourceType()), change.resourceId());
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

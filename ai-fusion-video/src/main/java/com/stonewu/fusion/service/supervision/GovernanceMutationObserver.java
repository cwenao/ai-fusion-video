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
import com.stonewu.fusion.service.resource.model.ResourceBindMediaCommand;
import com.stonewu.fusion.service.resource.model.ResourceBatchWriteCommand;
import com.stonewu.fusion.service.resource.model.StoryboardBatchPatchCommand;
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
            SCRIPT_SCENE, ASSET, ASSET_ITEM, SHOT);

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
        Map<Long, JsonNode> before = mutation.changes().stream().anyMatch(c -> c.resourceType() == SHOT)
                ? mutation.previousShots() : Map.of();
        Map<TargetKey, Integer> versions = new HashMap<>();
        if (scope.overrideToken() != null) {
            collectVersions(mutation.previousValues(), versions);
        }
        projects.forEach((project, changes) -> applyProject(project, changes, before, versions, removedProjects.contains(project),
                trustedWriteback, context, scope));
    }

    private void applyProject(Long project, List<ResourceChange> changes, Map<Long, JsonNode> before,
                              Map<TargetKey, Integer> versions, boolean projectDeleted, boolean trustedWriteback, ResourceCommandContext context,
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
            if (projectDeleted || !UPSTREAM_CASCADE_TYPES.contains(change.resourceType())
                    || (change.resourceType() == SHOT && !contentChanged(change, before.get(change.resourceId())))) {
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
                governanceService.requireMutationWritable(project, key.targetKind(), key.targetId(),
                        scope.overrideToken(), scope.humanOverride(), versions.get(key));
            }
            if (cascades.containsKey(key)) {
                String reason = "上游 " + key.targetKind() + " #" + key.targetId() + " 字段变更（"
                        + String.join(", ", change.changedFields()) + "）";
                lineageService.markDownstream(project, key.targetKind(), key.targetId(), reason,
                        context.actor().userId(), true, cascades.get(key));
            }
        }
    }

    // 资源事务已写入新版本。覆写票必须绑定本次实际加锁读取的旧版本，批量命令取第一次变更。
    private void collectVersions(JsonNode previous, Map<TargetKey, Integer> versions) {
        for (var op : previous.path("operations")) {
            collectVersions(op, versions);
        }
        for (var row : previous.path("resources")) {
            var header = row.required("header");
            String kind = header.required("resourceType").asText();
            if (TargetKinds.ALL.contains(kind)) {
                versions.putIfAbsent(new TargetKey(kind, header.required("resourceId").asLong()),
                        header.required("version").asInt());
            }
        }
    }

    private boolean contentChanged(ResourceChange change, JsonNode previous) {
        if (change.deleted() || previous == null) {
            return true;
        }
        var current = resources.raw(SHOT, change.resourceId(), false);
        var review = Set.of("videoLocked", "videoReviewStatus", "videoLockReason", "structure");
        return change.changedFields().stream().anyMatch(field -> !review.contains(field)
                && !previous.path(field).equals(current.path(field)));
    }

    private TargetKey target(ResourceChange change) {
        return new TargetKey(TargetKinds.from(change.resourceType()), change.resourceId());
    }

    @Override
    public void before(ResourceCommand command, ResourceCommandContext context, Long projectId) {
        if (projectId == null) {
            return;
        }
        // 资源处理器随后会锁项目和业务行。先取得治理闭包，避免与导演批量签收反向等待。
        Set<TargetKey> keys = new HashSet<>();
        if (command instanceof StoryboardBatchPatchCommand batch) {
            batch.entries().forEach(entry -> keys.add(new TargetKey(entry.resourceType().code(), entry.resourceId())));
        } else if (command instanceof ResourceBatchWriteCommand batch && batch.resourceType() == SHOT) {
            batch.entries().forEach(entry -> collectShot(entry, keys));
        } else if (command.resourceType() == SHOT && (command.operation() == ResourceOperation.PATCH
                || command.operation() == ResourceOperation.BIND_MEDIA)) {
            collectShot(command, keys);
        } else if (command.operation() == ResourceOperation.RESTORE
                || (Set.of(STORYBOARD, STORYBOARD_EPISODE, STORYBOARD_SCENE, SHOT, CanvasValueType.PROJECT)
                .contains(command.resourceType()) && Set.of(ResourceOperation.DELETE, ResourceOperation.BATCH_DELETE,
                ResourceOperation.MANAGE_STORYBOARD_CHILDREN).contains(command.operation()))) {
            governanceService.lockExistingStructure(projectId);
        }
        if (!keys.isEmpty()) {
            for (var key : List.copyOf(keys)) {
                if (TargetKinds.SHOT.equals(key.targetKind())) {
                    lineageService.downstream(projectId, key.targetKind(), key.targetId()).stream()
                            .filter(next -> !resources.historical(CanvasValueType.fromCode(next.kind()), next.id()).deleted())
                            .forEach(next -> keys.add(new TargetKey(next.kind(), next.id())));
                }
            }
            governanceService.lockTargetsForUpdate(projectId, List.copyOf(keys));
        }
    }

    private void collectShot(ResourceCommand command, Set<TargetKey> keys) {
        if (command instanceof ResourcePatchCommand patch) {
            keys.add(new TargetKey(TargetKinds.SHOT, patch.resourceId()));
        } else if (command instanceof ResourceBindMediaCommand media) {
            keys.add(new TargetKey(TargetKinds.SHOT, media.resourceId()));
        }
    }

    private boolean isPurelyParentVersionBump(ResourceChange change) {
        if (change.changedFields() == null || change.changedFields().isEmpty()) {
            return true;
        }
        return NON_CONTENT_FIELDS.containsAll(change.changedFields());
    }
}

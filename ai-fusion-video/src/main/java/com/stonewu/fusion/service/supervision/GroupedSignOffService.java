package com.stonewu.fusion.service.supervision;

import org.springframework.beans.factory.annotation.Autowired;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.PartialSignOffService.TargetItemRef;
import com.stonewu.fusion.service.supervision.TargetGovernanceService.TargetKey;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bOwnershipValidator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;

@Service
@RequiredArgsConstructor
public class GroupedSignOffService {
    @Autowired
    private DeliverySnapshotService delivery;

    private final StoryboardItemMapper shots;
    private final Phase2bOwnershipValidator ownership;
    private final TargetGovernanceService governance;
    private final TargetLeaseService leases;
    private final ApprovalDependencyDigestService evidence;
    private final PartialSignOffService signOff;
    private final PlatformTransactionManager transactions;
    private final CanvasJson json;

    public DeliverySnapshotService.Ticket signDelivery(long project, long episode,
                                                       DeliverySnapshotService.Ticket expected, long actor) {
        return delivery.sign(project, episode, expected, null, actor);
    }

    public record Member(Long targetId, String shotNumber, Integer targetVersion, String dependencyDigest,
                         String lockState, int lockVersion) {
    }

    public record Group(String groupKey, List<Member> shots) {
    }

    public record Request(List<Group> groups, boolean lockApproved) {
    }

    public record Difference(Member expected, Member current, String reason) {
    }

    public record Result(String groupKey, String status, List<Member> shots, List<Difference> conflicts) {
    }

    private String upstream(StoryboardItem shot, ApprovalDependencyDigestService.Evidence value) {
        var node = json.read(value.snapshot(), JsonNode.class).path("dependencies");
        return json.hash(Arrays.asList(shot.getStoryboardEpisodeId(), shot.getStoryboardSceneId(),
                shot.getSceneAssetItemId(), node.path("frame").path(4), node.path("script"), node.path("scriptIr"),
                node.path("scene"), node.path("world"), node.path("variants"), node.path("anchors"),
                node.path("sound").path("voices"), node.path("sound").path("acoustics")));
    }

    private Member member(long project, StoryboardItem shot, ApprovalDependencyDigestService.Evidence proof) {
        var state = governance.getSnapshot(project, TargetKinds.SHOT, shot.getId());
        return new Member(shot.getId(), shot.getShotNumber(), proof.targetVersion(), proof.dependencyDigest(),
                state.state(), state.version());
    }

    @Transactional(readOnly = true)
    public List<Group> preview(long project, long episode) {
        ownership.validateExistingTargetOwnership(project, TargetKinds.STORYBOARD_EPISODE, episode);
        var groups = new LinkedHashMap<String, List<Member>>();
        for (var shot : shots.episodeShots(episode)) {
            if (!evidence.hasVerifiedSources(project, shot.getId())) {
                continue;
            }
            var proof = evidence.target(project, TargetKinds.SHOT, shot.getId());
            var item = member(project, shot, proof);
            if (!TargetGovernanceState.parse(item.lockState()).isProtected()) {
                groups.computeIfAbsent(upstream(shot, proof), k -> new ArrayList<>()).add(item);
            }
        }
        return groups.entrySet().stream().map(e -> new Group(boundary(e.getKey(), e.getValue()), e.getValue())).toList();
    }

    private String boundary(String dependency, List<Member> members) {
        return json.hash(List.of(dependency, members.stream().map(Member::targetId).sorted().toList()));
    }

    // 每次提交只锁预览中导演确认的成员。冲突保留原组和双方依据，绝不重分组后继续签。
    public List<Result> submit(long project, Request request, long actor) {
        if (request.groups() == null || request.groups().isEmpty()) {
            throw SupervisionException.invalid("请选择待签收分组");
        }
        var tx = new TransactionTemplate(transactions);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        var results = new ArrayList<Result>();
        for (var group : request.groups()) {
            try {
                results.add(tx.execute(status -> {
                    var result = commit(project, group, request.lockApproved(), actor);
                    if (!result.conflicts().isEmpty()) {
                        status.setRollbackOnly();
                    }
                    return result;
                }));
            } catch (SupervisionException conflict) {
                if (conflict.getCode() >= 500) {
                    throw conflict;
                }
                var target = conflict.getDetails().get("targetId");
                var member = group.shots().stream().filter(m -> m != null && Objects.equals(String.valueOf(m.targetId()), target))
                        .findFirst().orElse(null);
                results.add(reopen(group, member, conflict.getErrorCode()));
            }
        }
        return results;
    }

    private Result reopen(Group group, Member member, String reason) {
        return new Result(group == null ? null : group.groupKey(), "REOPENED",
                group == null || group.shots() == null ? List.of() : group.shots(),
                List.of(new Difference(member, null, reason)));
    }

    private Result commit(long project, Group group, boolean lock, long actor) {
        if (group == null || group.groupKey() == null || group.groupKey().isBlank()
                || group.shots() == null || group.shots().isEmpty()) {
            return reopen(group, null, "INVALID_GROUP");
        }
        var ids = new HashSet<Long>();
        var keys = new ArrayList<TargetKey>();
        for (var input : group.shots()) {
            if (input == null || input.targetId() == null || input.targetId() <= 0) {
                return reopen(group, input, "INVALID_MEMBER");
            }
            if (!ids.add(input.targetId())) {
                return reopen(group, input, "DUPLICATE_MEMBER");
            }
            if (ownership.findOwnedShot(project, input.targetId()) == null) {
                return reopen(group, input, "RESOURCE_NOT_FOUND");
            }
            keys.add(new TargetKey(TargetKinds.SHOT, input.targetId()));
        }
        governance.lockTargetsForUpdate(project, keys);
        var changes = new ArrayList<Difference>();
        var approvals = new ArrayList<TargetItemRef>();
        for (var input : group.shots()) {
            long id = input.targetId();
            var shot = shots.selectById(id);
            var proof = evidence.target(project, TargetKinds.SHOT, id);
            var current = member(project, shot, proof);
            if (!current.equals(input) || TargetGovernanceState.parse(current.lockState()).isProtected()
                    || !group.groupKey().equals(boundary(upstream(shot, proof), group.shots())) || !evidence.hasVerifiedSources(project, id)) {
                changes.add(new Difference(input, current, "SOURCE_OR_DEPENDENCY_CHANGED"));
            }
            leases.requireWriteAllowed(project, TargetKinds.SHOT, id, SupervisionRequestContext.current().holderId());
            approvals.add(new TargetItemRef(TargetKinds.SHOT, id, null, input.targetVersion(), input.dependencyDigest()));
        }
        if (!changes.isEmpty()) {
            return new Result(group.groupKey(), "REOPENED", group.shots(), changes);
        }
        signOff.batchSignOff(project, new PartialSignOffService.BatchSignOffRequest(approvals, List.of(), lock), actor);
        return new Result(group.groupKey(), "SIGNED", group.shots(), List.of());
    }
}

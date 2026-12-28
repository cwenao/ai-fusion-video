package com.stonewu.fusion.service.supervision.phase5b;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.project.Project;
import com.stonewu.fusion.entity.supervision.TargetGovernanceEntity;
import com.stonewu.fusion.mapper.project.ProjectMapper;
import com.stonewu.fusion.mapper.supervision.TargetGovernanceMapper;
import com.stonewu.fusion.repository.canvas.CanvasAccessRepository;
import com.stonewu.fusion.service.canvas.CanvasAccessPolicy;
import com.stonewu.fusion.service.canvas.model.CanvasResourceReference;
import com.stonewu.fusion.service.canvas.model.CanvasValueType;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.supervision.SupervisionRequestContext;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetGovernanceState;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bOwnershipValidator;
import com.stonewu.fusion.service.supervision.TargetLeaseService;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import lombok.RequiredArgsConstructor;
import com.stonewu.fusion.service.supervision.TargetGovernanceService.TargetKey;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.function.Function;

import static com.stonewu.fusion.dto.supervision.phase5b.Phase5b.*;

@Component
@RequiredArgsConstructor
public class Phase5bOwnershipHelper {
    private final ChargeLedgerService charges;
    private final ProjectMapper projects;
    private final CanvasAccessPolicy access;
    private final CanvasAccessRepository references;
    private final TargetGovernanceMapper governance;
    private final TargetLeaseService leases;
    private final TargetGovernanceService states;
    private final Phase2bOwnershipValidator boards;
    private final PlatformTransactionManager transactions;

    record Key(long project, String kind, long target) {
    }

    record StudioOwner(int ownerType, long ownerId) {
        StudioOwner {
            if ((ownerType != 1 && ownerType != 2) || ownerId <= 0) {
                throw denied();
            }
        }
    }

    StudioOwner ownerOf(long project) {
        Project row = projects.selectById(id(project));
        if (row == null || row.getOwnerType() == null || row.getOwnerId() == null) {
            throw denied();
        }
        return new StudioOwner(row.getOwnerType(), row.getOwnerId());
    }

    StudioOwner requireStudio(long source, long target, CanvasActor actor) {
        access.requireProjectEditor(id(target), actor);
        StudioOwner owner = ownerOf(target);
        if (source != target) {
            access.requireProject(id(source), actor);
            if (!owner.equals(ownerOf(source))) {
                throw denied();
            }
        }
        return owner;
    }

    void writable(Key key, TargetGovernanceEntity row) {
        if (TargetGovernanceState.parse(row.getState()).isProtected()) {
            throw humanRequired();
        }
        states.requireWritable(key.project(), key.kind(), key.target(), false, false, null, false);
    }

    void requireAction(Map<Key, TargetGovernanceEntity> rows, String action) {
        var protectedKeys = rows.entrySet().stream()
                .filter(e -> TargetGovernanceState.parse(e.getValue().getState()).isProtected())
                .map(Map.Entry::getKey).toList();
        if (protectedKeys.isEmpty() && SupervisionRequestContext.current().overrideToken() != null) {
            throw humanRequired();
        }
        for (Key key : protectedKeys) {
            states.requireActionApproval(key.project(), new TargetGovernanceService.TargetKey(key.kind(), key.target()),
                    true, "当前分集、场次或镜头已锁稿，请先解锁或提供一次性破锁授权", action);
        }
    }

    Set<Key> protectedTargets(long project, Collection<Long> ids) {
        return governance.selectList(Wrappers.<TargetGovernanceEntity>lambdaQuery()
                        .select(TargetGovernanceEntity::getTargetKind, TargetGovernanceEntity::getTargetId)
                        .eq(TargetGovernanceEntity::getProjectId, project)
                        .in(TargetGovernanceEntity::getTargetId, ids)
                        .in(TargetGovernanceEntity::getState, List.of("LOCKED", "APPROVED")))
                .stream().map(row -> new Key(project, row.getTargetKind(), row.getTargetId())).collect(Collectors.toSet());
    }

    void requireLease(Key key) {
        leases.requireWriteAllowed(key.project(), key.kind(), key.target(), SupervisionRequestContext.current().holderId());
    }

    private Collection<Key> withParents(Collection<Key> keys) {
        var expanded = new ArrayList<>(keys);
        for (Key key : keys) {
            if (TargetKinds.SHOT.equals(key.kind())) {
                var shot = boards.findOwnedShot(key.project(), key.target());
                if (shot == null || shot.getStoryboardSceneId() == null || shot.getStoryboardEpisodeId() == null) {
                    throw denied();
                }
                var scene = boards.findOwnedStoryboardScene(key.project(), shot.getStoryboardSceneId());
                if (scene == null || !shot.getStoryboardEpisodeId().equals(scene.getEpisodeId())) {
                    throw denied();
                }
                expanded.add(new Key(key.project(), TargetKinds.STORYBOARD_SCENE, scene.getId()));
                expanded.add(new Key(key.project(), TargetKinds.STORYBOARD_EPISODE, scene.getEpisodeId()));
            } else if (TargetKinds.STORYBOARD_SCENE.equals(key.kind())) {
                var scene = boards.findOwnedStoryboardScene(key.project(), key.target());
                if (scene == null) {
                    throw denied();
                }
                expanded.add(new Key(key.project(), TargetKinds.STORYBOARD_EPISODE, scene.getEpisodeId()));
            }
        }
        return expanded;
    }

    private void verifyTarget(Key key) {
        var ref = new CanvasResourceReference(CanvasValueType.fromCode(key.kind()), key.target(), null);
        if (!references.referenceBelongsToProject(ref, key.project())) {
            throw denied();
        }
    }

    <T> T locked(Collection<Key> keys, Function<Map<Key, TargetGovernanceEntity>, T> action) {
        MediaIoBoundary.requireOutsideTransaction();
        var ordered = withParents(keys).stream().distinct().sorted(Comparator.comparingLong(Key::project)
                .thenComparing(key -> new TargetKey(key.kind(), key.target()), TargetKey.ORDER)).toList();
        // 必须在冷启动前拒绝不存在的绑定，防止为外部传入的空目标留下治理行。
        ordered.forEach(this::verifyTarget);
        var init = new TransactionTemplate(transactions);
        init.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        init.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        // 单键提交。INSERT IGNORE 命中已有唯一键也会加锁，不能持锁再向相邻间隙插入下一个冷目标。
        for (Key key : ordered) {
            init.executeWithoutResult(status -> governance.insertIgnoreIfAbsent(
                    key.project(), key.kind(), key.target()));
        }
        var tx = new TransactionTemplate(transactions);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return tx.execute(status -> {
            charges.lockDispatch();
            var rows = new LinkedHashMap<Key, TargetGovernanceEntity>();
            for (Key key : ordered) {
                rows.put(key, governance.selectForUpdate(key.project(), key.kind(), key.target()));
            }
            for (long project : ordered.stream().map(Key::project).distinct().toList()) {
                if (projects.lockActive(project) == null) {
                    throw denied();
                }
            }
            if (!rows.keySet().containsAll(withParents(keys))) {
                throw conflict("镜头所属场次已变更，请刷新后重试");
            }
            for (Key key : ordered) {
                verifyTarget(key);
                requireLease(key);
            }
            ordered.stream().filter(key -> TargetKinds.SHOT.equals(key.kind()))
                    .forEach(key -> boards.lockOwnedShot(key.project(), key.target()));
            return action.apply(rows);
        });
    }
}

package com.stonewu.fusion.service.supervision.phase5b;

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
import com.stonewu.fusion.service.supervision.TargetGovernanceState;
import com.stonewu.fusion.service.supervision.TargetLeaseService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;

import static com.stonewu.fusion.dto.supervision.phase5b.Phase5b.*;

@Component
@RequiredArgsConstructor
public class Phase5bOwnershipHelper {
    private final ProjectMapper projects;
    private final CanvasAccessPolicy access;
    private final CanvasAccessRepository references;
    private final TargetGovernanceMapper governance;
    private final TargetLeaseService leases;
    private final PlatformTransactionManager transactions;

    record Key(long project, String kind, long target) {
    }

    Long personalOwner(long project) {
        Project row = projects.selectById(project);
        if (row == null) {
            throw denied();
        }
        // ownerType=2 的 ownerId 属于团队编号空间，不能作为用户编号。
        return Integer.valueOf(1).equals(row.getOwnerType()) ? row.getOwnerId() : null;
    }

    long requireStudio(long source, long target, CanvasActor actor) {
        Long owner = personalOwner(id(source));
        if (owner == null || !owner.equals(personalOwner(id(target)))) {
            throw denied();
        }
        access.requireProjectEditor(target, actor);
        access.requireProject(source, actor);
        return owner;
    }

    void writable(Key key, TargetGovernanceEntity row) {
        if (TargetGovernanceState.parse(row.getState()).isProtected()) {
            throw conflict("目标已签收，请选择未锁定的目标");
        }
        requireLease(key);
    }

    void requireLease(Key key) {
        leases.requireWriteAllowed(key.project(), key.kind(), key.target(), SupervisionRequestContext.current().holderId());
    }

    private void verifyTarget(Key key) {
        var ref = new CanvasResourceReference(CanvasValueType.fromCode(key.kind()), key.target(), null);
        if (!references.referenceBelongsToProject(ref, key.project())) {
            throw denied();
        }
    }

    <T> T locked(Collection<Key> keys, Function<Map<Key, TargetGovernanceEntity>, T> action) {
        MediaIoBoundary.requireOutsideTransaction();
        var ordered = keys.stream().distinct().sorted(Comparator.comparingLong(Key::project)
                .thenComparing(Key::kind).thenComparingLong(Key::target)).toList();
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
            var rows = new LinkedHashMap<Key, TargetGovernanceEntity>();
            for (long project : ordered.stream().map(Key::project).distinct().toList()) {
                if (projects.lockActive(project) == null) {
                    throw denied();
                }
            }
            for (Key key : ordered) {
                verifyTarget(key);
                rows.put(key, governance.selectForUpdate(key.project(), key.kind(), key.target()));
            }
            return action.apply(rows);
        });
    }
}

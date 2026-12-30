package com.stonewu.fusion.service.supervision;

import org.springframework.transaction.annotation.Propagation;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.supervision.TargetLeaseEntity;
import com.stonewu.fusion.mapper.supervision.TargetLeaseMapper;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.supervision.runtime.ExecutionPrincipal;
import com.stonewu.fusion.service.supervision.runtime.PrincipalScope;
import com.stonewu.fusion.service.supervision.runtime.LeaseGrantReceipt;
import com.stonewu.fusion.service.supervision.runtime.LeasePublicSummary;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.stonewu.fusion.service.supervision.TargetGovernanceService.TargetKey;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 能力一：目标级 TTL 写入租约管理（数据库行级排他锁防并发双重持锁、严格持有者校验）
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TargetLeaseService {
    public static final int DEFAULT_TTL_SECONDS = 300;
    public static final int MAX_TTL_SECONDS = 3600;

    private final SupervisionPrincipalResolver principals;
    private final TargetLeaseMapper leaseMapper;
    private final TargetGovernanceService governanceService;

    public record LeaseTarget(String targetKind, Long targetId) {
        public LeaseTarget {
            targetKind = TargetKinds.normalize(targetKind);
            if (targetId == null || targetId <= 0) {
                throw SupervisionException.invalid("租约目标 ID 必须为正整数");
            }
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public List<LeaseGrantReceipt> acquire(Long projectId, List<LeaseTarget> targets, String holderId,
                                           String dispatchId, Integer ttlSeconds, String purpose) {
        if (targets == null || targets.isEmpty()) {
            throw SupervisionException.invalid("至少需要指定一个租约目标");
        }
        if (holderId == null || holderId.isBlank()) {
            throw SupervisionException.invalid("holderId 不能为空");
        }
        var principal = principals.require(projectId, true);
        String normalizedHolder = holderId.trim();
        int ttl = normalizeTtl(ttlSeconds);
        List<LeaseGrantReceipt> acquired = new ArrayList<>();

        // 按固定顺序加锁，避免多目标并发抢锁产生死锁
        List<LeaseTarget> ordered = targets.stream()
                .distinct()
                .sorted(Comparator.comparing(t -> new TargetKey(t.targetKind(), t.targetId()), TargetKey.ORDER))
                .toList();

        for (LeaseTarget target : ordered) {
            // 通过目标治理行 SELECT ... FOR UPDATE 串行化同一目标的并发租约抢占
            governanceService.lockRowForUpdate(projectId, target.targetKind(), target.targetId());
            LocalDateTime now = leaseMapper.databaseTime();
            LocalDateTime expiresAt = now.plusSeconds(ttl);
            expireStaleLeases(projectId, target.targetKind(), target.targetId(), now);
            List<TargetLeaseEntity> actives = findActiveLeases(projectId, target.targetKind(), target.targetId(), now);
            TargetLeaseEntity mine = null;
            for (TargetLeaseEntity lease : actives) {
                requireHolder(lease, principal, normalizedHolder, SupervisionRequestContext.current().leaseTokens());
                mine = lease;
            }
            if (mine != null) {
                mine.setExpiresAt(expiresAt);
                if (dispatchId != null && !dispatchId.isBlank()) {
                    mine.setDispatchId(dispatchId);
                }
                if (purpose != null && !purpose.isBlank()) {
                    mine.setPurpose(purpose);
                }
                leaseMapper.updateById(mine);
                acquired.add(grant(mine, now, principal));
            } else {
                TargetLeaseEntity created = TargetLeaseEntity.builder()
                        .principalKey(principal.key())
                        .projectId(projectId)
                        .targetKind(target.targetKind())
                        .targetId(target.targetId())
                        .leaseToken("lse-" + UUID.randomUUID().toString().replace("-", ""))
                        .holderId(normalizedHolder)
                        .dispatchId(dispatchId)
                        .purpose(purpose)
                        .acquiredAt(now)
                        .expiresAt(expiresAt)
                        .activeFlag(1)
                        .build();
                leaseMapper.insert(created);
                acquired.add(grant(created, now, principal));
            }
        }
        return acquired;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public LeaseGrantReceipt renew(Long projectId, String leaseToken, String holderId, Integer ttlSeconds) {
        var principal = principals.require(projectId, true);
        var lease = lockActive(projectId, null, leaseToken);
        requireHolder(lease, principal, holderId, List.of(leaseToken));
        var now = leaseMapper.databaseTime();
        lease.setExpiresAt(now.plusSeconds(normalizeTtl(ttlSeconds)));
        leaseMapper.updateById(lease);
        return grant(lease, now, principal);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public LeasePublicSummary release(Long projectId, String leaseToken, String holderId) {
        var principal = principals.require(projectId, true);
        var lease = lockActive(projectId, null, leaseToken);
        requireHolder(lease, principal, holderId, List.of(leaseToken));
        return deactivate(lease, principal);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public LeasePublicSummary forceRelease(Long projectId, Long leaseId) {
        var principal = principals.require(projectId, true);
        SupervisionApproval.requireManager(principals.canForceRelease(projectId, principal));
        if (leaseId == null || leaseId <= 0) {
            throw SupervisionException.invalid("请指定要释放的租约");
        }
        var lease = lockActive(projectId, leaseId, null);
        lease.setExpiresAt(leaseMapper.databaseTime().withNano(0));
        var summary = deactivate(lease, principal);
        log.info("管理员强制释放租约 projectId={} leaseId={} userId={} targetKey={}",
                projectId, leaseId, principal.userId(), summary.targetKey());
        return summary;
    }

    private TargetLeaseEntity lockActive(Long projectId, Long id, String token) {
        var lease = lockOwnedRow(projectId, id, token);
        if (lease.getActiveFlag() != 1 || !lease.getExpiresAt().isAfter(leaseMapper.databaseTime())) {
            throw SupervisionException.notFound("租约已失效");
        }
        return lease;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void abort(long project, String token, String holder) {
        var principal = principals.require(project, true);
        var lease = lockOwnedRow(project, null, token);
        requireHolder(lease, principal, holder, List.of(token));
        if (lease.getActiveFlag() == 1) {
            deactivate(lease, principal);
        }
    }

    public LocalDateTime databaseTime() {
        return leaseMapper.databaseTime();
    }

    private TargetLeaseEntity lockOwnedRow(Long projectId, Long id, String token) {
        if (id == null && (token == null || token.isBlank())) {
            throw SupervisionException.invalid("请提供租约令牌");
        }
        var lease = leaseMapper.selectOne(Wrappers.<TargetLeaseEntity>lambdaQuery()
                .eq(TargetLeaseEntity::getProjectId, projectId)
                .eq(id != null, TargetLeaseEntity::getId, id)
                .eq(id == null, TargetLeaseEntity::getLeaseToken, token));
        if (lease == null) {
            throw SupervisionException.notFound("租约不存在");
        }
        governanceService.lockRowForUpdate(projectId, lease.getTargetKind(), lease.getTargetId());
        return leaseMapper.selectOne(Wrappers.<TargetLeaseEntity>lambdaQuery()
                .eq(TargetLeaseEntity::getId, lease.getId()).last("FOR UPDATE"));
    }

    private LeasePublicSummary deactivate(TargetLeaseEntity lease, ExecutionPrincipal principal) {
        var now = leaseMapper.databaseTime();
        lease.setActiveFlag(0);
        lease.setReleasedAt(now);
        leaseMapper.updateById(lease);
        return summary(lease, now, principal, false);
    }

    public List<LeasePublicSummary> listActive(Long projectId, String targetKind, Long targetId) {
        var principal = principals.require(projectId, false);
        boolean canForce = principals.canForceRelease(projectId, principal);
        LocalDateTime now = leaseMapper.databaseTime();
        var query = Wrappers.<TargetLeaseEntity>lambdaQuery()
                .eq(TargetLeaseEntity::getProjectId, projectId)
                .eq(TargetLeaseEntity::getActiveFlag, 1)
                .gt(TargetLeaseEntity::getExpiresAt, now);
        if (targetKind != null && !targetKind.isBlank()) {
            query.eq(TargetLeaseEntity::getTargetKind, TargetKinds.normalize(targetKind));
        }
        if (targetId != null) {
            query.eq(TargetLeaseEntity::getTargetId, targetId);
        }
        query.orderByDesc(TargetLeaseEntity::getAcquiredAt);
        return leaseMapper.selectList(query).stream().map(item -> summary(item, now, principal, canForce)).toList();
    }

    public void requireActiveOwner(long project, String kind, long target) {
        var scope = SupervisionRequestContext.current();
        var active = findActiveLeases(project, kind, target, leaseMapper.databaseTime());
        if (active.isEmpty()) {
            throw new SupervisionException(409, "LEASE_CONFLICT", "请重新领取目标租约", Map.of("targetId", target));
        }
        for (var lease : active) {
            requireHolder(lease, principals.require(project, true), scope.holderId(), scope.leaseTokens());
        }
    }

    public void requireWriteAllowed(Long projectId, String targetKind, Long targetId, String holderId) {
        String normalized = TargetKinds.normalize(targetKind);
        LocalDateTime now = leaseMapper.databaseTime();
        List<TargetLeaseEntity> actives = findActiveLeases(projectId, normalized, targetId, now);
        for (TargetLeaseEntity lease : actives) {
            requireHolder(lease, principals.require(projectId, true), holderId,
                    SupervisionRequestContext.current().leaseTokens());
        }
    }

    /** 项目删除已移除项目成员，使用本次已鉴权命令的身份核对租约，保留 MCP 凭证的独立作用域。 */
    void requireDeletionAllowed(Long projectId, TargetKey key, CanvasActor actor) {
        var scope = SupervisionRequestContext.current();
        for (var lease : findActiveLeases(projectId, key.targetKind(), key.targetId(), leaseMapper.databaseTime())) {
            var principal = PrincipalScope.current() == null
                    ? new ExecutionPrincipal(actor.userId(), actor.teamId(), null)
                    : principals.require(projectId, true);
            requireHolder(lease, principal, scope.holderId(), scope.leaseTokens());
        }
    }

    /** 提交时用原令牌证明持有权，只把本次已核验的租约编号交给渲染作业。 */
    List<Long> renderLeases(long project, String kind, long id, ExecutionPrincipal principal, String holder) {
        var active = findActiveLeases(project, kind, id, leaseMapper.databaseTime());
        for (var lease : active) {
            requireHolder(lease, principal, holder, SupervisionRequestContext.current().leaseTokens());
        }
        return active.stream().map(TargetLeaseEntity::getId).sorted().toList();
    }

    void verifyRenderLeases(long project, String kind, long id, ExecutionPrincipal principal,
                            String holder, List<Long> expected) {
        var active = leaseMapper.selectList(Wrappers.<TargetLeaseEntity>lambdaQuery()
                .eq(TargetLeaseEntity::getProjectId, project).eq(TargetLeaseEntity::getTargetKind, kind)
                .eq(TargetLeaseEntity::getTargetId, id).eq(TargetLeaseEntity::getActiveFlag, 1)
                .gt(TargetLeaseEntity::getExpiresAt, leaseMapper.databaseTime())
                .orderByAsc(TargetLeaseEntity::getId).last("FOR UPDATE"));
        if (!active.stream().map(TargetLeaseEntity::getId).toList().equals(expected)
                || active.stream().anyMatch(lease -> !principal.key().equals(lease.getPrincipalKey())
                || !lease.getHolderId().equals(holder))) {
            throw new SupervisionException(409, "LEASE_CONFLICT", "分集租约已变化，请重新提交渲染", Map.of("targetId", id));
        }
    }

    private void requireHolder(TargetLeaseEntity lease, ExecutionPrincipal principal, String holderId, List<String> tokens) {
        if (!principal.key().equals(lease.getPrincipalKey()) || holderId == null
                || !holderId.trim().equals(lease.getHolderId()) || !tokens.contains(lease.getLeaseToken())) {
            throw SupervisionException.leaseConflict(lease.getTargetKind(), lease.getTargetId(),
                    lease.getHolderId(), lease.getDispatchId(), lease.getExpiresAt().toString());
        }
    }

    private void expireStaleLeases(Long projectId, String targetKind, Long targetId, LocalDateTime now) {
        leaseMapper.update(null, Wrappers.<TargetLeaseEntity>lambdaUpdate()
                .eq(TargetLeaseEntity::getProjectId, projectId)
                .eq(TargetLeaseEntity::getTargetKind, targetKind)
                .eq(TargetLeaseEntity::getTargetId, targetId)
                .eq(TargetLeaseEntity::getActiveFlag, 1)
                .le(TargetLeaseEntity::getExpiresAt, now)
                .set(TargetLeaseEntity::getActiveFlag, 0)
                .set(TargetLeaseEntity::getReleasedAt, now));
    }

    private List<TargetLeaseEntity> findActiveLeases(Long projectId, String targetKind, Long targetId, LocalDateTime now) {
        return leaseMapper.selectList(Wrappers.<TargetLeaseEntity>lambdaQuery()
                .eq(TargetLeaseEntity::getProjectId, projectId)
                .eq(TargetLeaseEntity::getTargetKind, targetKind)
                .eq(TargetLeaseEntity::getTargetId, targetId)
                .eq(TargetLeaseEntity::getActiveFlag, 1)
                .gt(TargetLeaseEntity::getExpiresAt, now));
    }

    private int normalizeTtl(Integer ttlSeconds) {
        if (ttlSeconds == null || ttlSeconds <= 0) {
            return DEFAULT_TTL_SECONDS;
        }
        return Math.min(ttlSeconds, MAX_TTL_SECONDS);
    }

    private LeaseGrantReceipt grant(TargetLeaseEntity entity, LocalDateTime now, ExecutionPrincipal principal) {
        return new LeaseGrantReceipt(summary(entity, now, principal, false), entity.getLeaseToken());
    }

    private LeasePublicSummary summary(TargetLeaseEntity entity, LocalDateTime now,
                                       ExecutionPrincipal principal, boolean canForce) {
        boolean active = entity.getActiveFlag() == 1 && entity.getExpiresAt().isAfter(now);
        String status = active ? "ACTIVE" : entity.getActiveFlag() == 0 ? "RELEASED" : "EXPIRED";
        return new LeasePublicSummary(entity.getId(), entity.getProjectId(),
                CanonicalTargetKey.format(entity.getTargetKind(), entity.getTargetId()),
                entity.getTargetKind(), entity.getTargetId(), entity.getHolderId(), entity.getDispatchId(),
                entity.getPurpose(), entity.getAcquiredAt(), entity.getExpiresAt(), active, status,
                principal.key().equals(entity.getPrincipalKey()), canForce && active);
    }
}

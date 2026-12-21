package com.stonewu.fusion.service.supervision;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.supervision.TargetLeaseEntity;
import com.stonewu.fusion.mapper.supervision.TargetLeaseMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * 能力一：目标级 TTL 写入租约管理（数据库行级排他锁防并发双重持锁、严格持有者校验）
 */
@Service
@RequiredArgsConstructor
public class TargetLeaseService {
    public static final int DEFAULT_TTL_SECONDS = 300;
    public static final int MAX_TTL_SECONDS = 3600;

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

    public record LeaseView(
            String leaseToken,
            Long projectId,
            String targetKind,
            Long targetId,
            String holderId,
            String dispatchId,
            String purpose,
            LocalDateTime acquiredAt,
            LocalDateTime expiresAt,
            boolean active) {
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public List<LeaseView> acquire(Long projectId, List<LeaseTarget> targets, String holderId,
                                   String dispatchId, Integer ttlSeconds, String purpose) {
        if (targets == null || targets.isEmpty()) {
            throw SupervisionException.invalid("至少需要指定一个租约目标");
        }
        if (holderId == null || holderId.isBlank()) {
            throw SupervisionException.invalid("holderId 不能为空");
        }
        String normalizedHolder = holderId.trim();
        int ttl = normalizeTtl(ttlSeconds);
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime expiresAt = now.plusSeconds(ttl);
        List<LeaseView> acquired = new ArrayList<>();

        // 按固定顺序加锁，避免多目标并发抢锁产生死锁
        List<LeaseTarget> ordered = targets.stream()
                .distinct()
                .sorted(Comparator.comparing(LeaseTarget::targetKind).thenComparing(LeaseTarget::targetId))
                .toList();

        for (LeaseTarget target : ordered) {
            // 通过目标治理行 SELECT ... FOR UPDATE 串行化同一目标的并发租约抢占
            governanceService.lockRowForUpdate(projectId, target.targetKind(), target.targetId());
            expireStaleLeases(projectId, target.targetKind(), target.targetId(), now);
            List<TargetLeaseEntity> actives = findActiveLeases(projectId, target.targetKind(), target.targetId(), now);
            TargetLeaseEntity mine = null;
            for (TargetLeaseEntity lease : actives) {
                if (!normalizedHolder.equals(lease.getHolderId())) {
                    throw SupervisionException.leaseConflict(
                            target.targetKind(),
                            target.targetId(),
                            lease.getHolderId(),
                            lease.getDispatchId(),
                            lease.getExpiresAt().toString());
                }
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
                acquired.add(toView(mine, now));
            } else {
                TargetLeaseEntity created = TargetLeaseEntity.builder()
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
                acquired.add(toView(created, now));
            }
        }
        return acquired;
    }

    @Transactional(rollbackFor = Exception.class)
    public LeaseView renew(Long projectId, String leaseToken, String holderId, Integer ttlSeconds) {
        if (leaseToken == null || leaseToken.isBlank()) {
            throw SupervisionException.invalid("leaseToken 不能为空");
        }
        if (holderId == null || holderId.isBlank()) {
            throw SupervisionException.invalid("续期租约必须提供 holderId");
        }
        TargetLeaseEntity lease = leaseMapper.selectOne(Wrappers.<TargetLeaseEntity>lambdaQuery()
                .eq(TargetLeaseEntity::getProjectId, projectId)
                .eq(TargetLeaseEntity::getLeaseToken, leaseToken.trim()));
        if (lease == null) {
            throw SupervisionException.notFound("租约不存在或已过期");
        }
        governanceService.lockRowForUpdate(projectId, lease.getTargetKind(), lease.getTargetId());
        lease = leaseMapper.selectById(lease.getId());
        LocalDateTime now = LocalDateTime.now();
        if (lease == null || lease.getActiveFlag() == null || lease.getActiveFlag() != 1
                || lease.getExpiresAt().isBefore(now)) {
            throw SupervisionException.notFound("租约不存在或已过期");
        }
        if (!holderId.trim().equals(lease.getHolderId())) {
            throw SupervisionException.leaseConflict(
                    lease.getTargetKind(),
                    lease.getTargetId(),
                    lease.getHolderId(),
                    lease.getDispatchId(),
                    lease.getExpiresAt().toString());
        }
        lease.setExpiresAt(now.plusSeconds(normalizeTtl(ttlSeconds)));
        leaseMapper.updateById(lease);
        return toView(lease, now);
    }

    @Transactional(rollbackFor = Exception.class)
    public LeaseView release(Long projectId, String leaseToken, String holderId, boolean force) {
        if (leaseToken == null || leaseToken.isBlank()) {
            throw SupervisionException.invalid("leaseToken 不能为空");
        }
        if (!force && (holderId == null || holderId.isBlank())) {
            throw SupervisionException.invalid("非强制释放租约必须提供 holderId");
        }
        TargetLeaseEntity lease = leaseMapper.selectOne(Wrappers.<TargetLeaseEntity>lambdaQuery()
                .eq(TargetLeaseEntity::getProjectId, projectId)
                .eq(TargetLeaseEntity::getLeaseToken, leaseToken.trim()));
        if (lease == null) {
            throw SupervisionException.notFound("租约不存在");
        }
        governanceService.lockRowForUpdate(projectId, lease.getTargetKind(), lease.getTargetId());
        lease = leaseMapper.selectById(lease.getId());
        if (lease == null) {
            throw SupervisionException.notFound("租约不存在");
        }
        if (!force && !holderId.trim().equals(lease.getHolderId())) {
            throw SupervisionException.leaseConflict(
                    lease.getTargetKind(),
                    lease.getTargetId(),
                    lease.getHolderId(),
                    lease.getDispatchId(),
                    lease.getExpiresAt().toString());
        }
        LocalDateTime now = LocalDateTime.now();
        lease.setActiveFlag(0);
        lease.setReleasedAt(now);
        leaseMapper.updateById(lease);
        return toView(lease, now);
    }

    public List<LeaseView> listActive(Long projectId, String targetKind, Long targetId) {
        LocalDateTime now = LocalDateTime.now();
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
        return leaseMapper.selectList(query).stream().map(item -> toView(item, now)).toList();
    }

    public void requireWriteAllowed(Long projectId, String targetKind, Long targetId, String holderId) {
        String normalized = TargetKinds.normalize(targetKind);
        LocalDateTime now = LocalDateTime.now();
        List<TargetLeaseEntity> actives = findActiveLeases(projectId, normalized, targetId, now);
        for (TargetLeaseEntity lease : actives) {
            if (holderId == null || holderId.isBlank() || !holderId.trim().equals(lease.getHolderId())) {
                throw SupervisionException.leaseConflict(
                        normalized,
                        targetId,
                        lease.getHolderId(),
                        lease.getDispatchId(),
                        lease.getExpiresAt().toString());
            }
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

    private LeaseView toView(TargetLeaseEntity entity, LocalDateTime now) {
        boolean active = entity.getActiveFlag() != null
                && entity.getActiveFlag() == 1
                && entity.getExpiresAt() != null
                && entity.getExpiresAt().isAfter(now);
        return new LeaseView(
                entity.getLeaseToken(),
                entity.getProjectId(),
                entity.getTargetKind(),
                entity.getTargetId(),
                entity.getHolderId(),
                entity.getDispatchId(),
                entity.getPurpose(),
                entity.getAcquiredAt(),
                entity.getExpiresAt(),
                active);
    }
}

package com.stonewu.fusion.service.supervision;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.stonewu.fusion.entity.supervision.OverrideAuthorizationEntity;
import com.stonewu.fusion.entity.supervision.TargetGovernanceEntity;
import com.stonewu.fusion.mapper.supervision.OverrideAuthorizationMapper;
import com.stonewu.fusion.mapper.supervision.TargetGovernanceMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * 能力一：目标状态机、锁稿基线、乐观锁版本校验与已锁定成品覆写保护
 */
@Service
@RequiredArgsConstructor
public class TargetGovernanceService {
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };

    private final TargetGovernanceMapper governanceMapper;
    private final OverrideAuthorizationMapper overrideMapper;
    private final CanvasJson json;

    public record TargetKey(String targetKind, Long targetId) {
        public TargetKey {
            targetKind = TargetKinds.normalize(targetKind);
            if (targetId == null || targetId <= 0) {
                throw SupervisionException.invalid("目标 ID 必须为正整数");
            }
        }
    }

    public record GovernanceSnapshot(
            Long id,
            Long projectId,
            String targetKind,
            Long targetId,
            String state,
            int version,
            Long lockedBy,
            LocalDateTime lockedAt,
            String lockReason,
            String dirtyReason,
            String dirtySourceKind,
            Long dirtySourceId,
            int revisionCount,
            int consecutiveReworks,
            List<String> lastDefectTags,
            String lastReviewNote,
            String lastReviewTimecode,
            LocalDateTime updateTime) {
    }

    public GovernanceSnapshot getSnapshot(Long projectId, String targetKind, Long targetId) {
        String normalized = TargetKinds.normalize(targetKind);
        TargetGovernanceEntity entity = find(projectId, normalized, targetId);
        if (entity == null) {
            return new GovernanceSnapshot(
                    null, projectId, normalized, targetId, TargetGovernanceState.DRAFT.name(),
                    0, null, null, null, null, null, null, 0, 0, List.of(), null, null, null);
        }
        return toSnapshot(entity);
    }

    public List<GovernanceSnapshot> listByProject(Long projectId, String targetKind, String state) {
        var query = Wrappers.<TargetGovernanceEntity>lambdaQuery()
                .eq(TargetGovernanceEntity::getProjectId, projectId);
        if (targetKind != null && !targetKind.isBlank()) {
            query.eq(TargetGovernanceEntity::getTargetKind, TargetKinds.normalize(targetKind));
        }
        if (state != null && !state.isBlank()) {
            query.eq(TargetGovernanceEntity::getState, TargetGovernanceState.parse(state).name());
        }
        query.orderByDesc(TargetGovernanceEntity::getUpdateTime);
        return governanceMapper.selectList(query).stream().map(this::toSnapshot).toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public TargetGovernanceEntity getOrCreate(Long projectId, String targetKind, Long targetId) {
        String normalized = TargetKinds.normalize(targetKind);
        TargetGovernanceEntity existing = find(projectId, normalized, targetId);
        if (existing != null) {
            return existing;
        }
        LocalDateTime now = LocalDateTime.now();
        TargetGovernanceEntity created = TargetGovernanceEntity.builder()
                .projectId(projectId)
                .targetKind(normalized)
                .targetId(targetId)
                .state(TargetGovernanceState.DRAFT.name())
                .version(0)
                .revisionCount(0)
                .consecutiveReworks(0)
                .createTime(now)
                .updateTime(now)
                .build();
        governanceMapper.insert(created);
        return created;
    }

    @Transactional(rollbackFor = Exception.class)
    public GovernanceSnapshot transition(Long projectId, String targetKind, Long targetId,
                                         Integer expectedVersion, TargetGovernanceState nextState,
                                         Long actorId, String reason, String overrideToken,
                                         boolean humanAction) {
        String normalized = TargetKinds.normalize(targetKind);
        TargetGovernanceEntity entity = getOrCreate(projectId, normalized, targetId);
        int currentVersion = entity.getVersion() == null ? 0 : entity.getVersion();
        if (expectedVersion != null && !expectedVersion.equals(currentVersion)) {
            throw SupervisionException.versionConflict(normalized, targetId, expectedVersion, currentVersion);
        }
        TargetGovernanceState currentState = TargetGovernanceState.parse(entity.getState());
        if (!currentState.canTransitionTo(nextState)) {
            throw SupervisionException.invalid("不允许从状态 " + currentState + " 流转到 " + nextState);
        }
        if (currentState.isProtected() && !humanAction && nextState != TargetGovernanceState.LOCKED) {
            consumeOverrideOrThrow(projectId, normalized, targetId, currentState.name(), overrideToken);
        }
        LocalDateTime now = LocalDateTime.now();
        entity.setState(nextState.name());
        entity.setVersion(currentVersion + 1);
        entity.setUpdateTime(now);
        if (nextState == TargetGovernanceState.LOCKED || nextState == TargetGovernanceState.APPROVED) {
            entity.setLockedBy(actorId);
            entity.setLockedAt(now);
            entity.setLockReason(reason);
            entity.setDirtyReason(null);
            entity.setDirtySourceKind(null);
            entity.setDirtySourceId(null);
            entity.setConsecutiveReworks(0);
        } else if (nextState == TargetGovernanceState.DRAFT || nextState == TargetGovernanceState.IN_REVIEW) {
            if (currentState == TargetGovernanceState.LOCKED && humanAction) {
                entity.setLockReason(reason);
            }
            if (nextState == TargetGovernanceState.IN_REVIEW) {
                entity.setDirtyReason(null);
                entity.setDirtySourceKind(null);
                entity.setDirtySourceId(null);
            }
        }
        updateWithVersionCheck(entity, currentVersion);
        return toSnapshot(entity);
    }

    @Transactional(rollbackFor = Exception.class)
    public GovernanceSnapshot markDirty(Long projectId, String targetKind, Long targetId,
                                        String sourceKind, Long sourceId, String reason) {
        String normalized = TargetKinds.normalize(targetKind);
        TargetGovernanceEntity entity = getOrCreate(projectId, normalized, targetId);
        int currentVersion = entity.getVersion() == null ? 0 : entity.getVersion();
        entity.setState(TargetGovernanceState.DIRTY.name());
        entity.setDirtyReason(reason);
        entity.setDirtySourceKind(TargetKinds.normalize(sourceKind));
        entity.setDirtySourceId(sourceId);
        entity.setVersion(currentVersion + 1);
        entity.setUpdateTime(LocalDateTime.now());
        updateWithVersionCheck(entity, currentVersion);
        return toSnapshot(entity);
    }

    @Transactional(rollbackFor = Exception.class)
    public GovernanceSnapshot recordPrecheckOutcome(Long projectId, String targetKind, Long targetId,
                                                    boolean passed, List<String> defectCodes, String note) {
        String normalized = TargetKinds.normalize(targetKind);
        TargetGovernanceEntity entity = getOrCreate(projectId, normalized, targetId);
        int currentVersion = entity.getVersion() == null ? 0 : entity.getVersion();
        entity.setRevisionCount((entity.getRevisionCount() == null ? 0 : entity.getRevisionCount()) + 1);
        if (passed) {
            entity.setState(TargetGovernanceState.IN_REVIEW.name());
            entity.setLastDefectTagsJson(json.write(List.of()));
            entity.setLastReviewNote(note);
            entity.setDirtyReason(null);
            entity.setDirtySourceKind(null);
            entity.setDirtySourceId(null);
        } else {
            entity.setState(TargetGovernanceState.PRECHECK_FAILED.name());
            entity.setConsecutiveReworks((entity.getConsecutiveReworks() == null ? 0 : entity.getConsecutiveReworks()) + 1);
            entity.setLastDefectTagsJson(json.write(defectCodes == null ? List.of() : defectCodes));
            entity.setLastReviewNote(note);
        }
        entity.setVersion(currentVersion + 1);
        entity.setUpdateTime(LocalDateTime.now());
        updateWithVersionCheck(entity, currentVersion);
        return toSnapshot(entity);
    }

    @Transactional(rollbackFor = Exception.class)
    public GovernanceSnapshot recordReviewDecision(Long projectId, String targetKind, Long targetId,
                                                   TargetGovernanceState state, List<String> defectTags,
                                                   String timecode, String note, Long actorId) {
        String normalized = TargetKinds.normalize(targetKind);
        TargetGovernanceEntity entity = getOrCreate(projectId, normalized, targetId);
        int currentVersion = entity.getVersion() == null ? 0 : entity.getVersion();
        LocalDateTime now = LocalDateTime.now();
        entity.setState(state.name());
        entity.setVersion(currentVersion + 1);
        entity.setRevisionCount((entity.getRevisionCount() == null ? 0 : entity.getRevisionCount()) + 1);
        entity.setLastReviewNote(note);
        entity.setLastReviewTimecode(timecode);
        if (state == TargetGovernanceState.APPROVED || state == TargetGovernanceState.LOCKED) {
            entity.setLockedBy(actorId);
            entity.setLockedAt(now);
            entity.setLockReason(note);
            entity.setConsecutiveReworks(0);
            entity.setLastDefectTagsJson(json.write(List.of()));
            entity.setDirtyReason(null);
            entity.setDirtySourceKind(null);
            entity.setDirtySourceId(null);
        } else if (state == TargetGovernanceState.REJECTED) {
            entity.setConsecutiveReworks((entity.getConsecutiveReworks() == null ? 0 : entity.getConsecutiveReworks()) + 1);
            entity.setLastDefectTagsJson(json.write(defectTags == null ? List.of() : defectTags));
        }
        entity.setUpdateTime(now);
        updateWithVersionCheck(entity, currentVersion);
        return toSnapshot(entity);
    }

    @Transactional(rollbackFor = Exception.class)
    public OverrideAuthorizationEntity issueOverrideAuthorization(Long projectId, Long decisionId,
                                                                  String targetKind, Long targetId,
                                                                  String grantMode, Long grantedBy,
                                                                  String reason, int ttlMinutes) {
        String normalized = TargetKinds.normalize(targetKind);
        String mode = "UNLOCK".equalsIgnoreCase(grantMode) ? "UNLOCK" : "SINGLE_USE";
        LocalDateTime now = LocalDateTime.now();
        String token = "ovr-" + UUID.randomUUID().toString().replace("-", "");
        OverrideAuthorizationEntity auth = OverrideAuthorizationEntity.builder()
                .authToken(token)
                .projectId(projectId)
                .decisionId(decisionId)
                .targetKind(normalized)
                .targetId(targetId)
                .grantMode(mode)
                .grantedBy(grantedBy)
                .reason(reason)
                .remainingUses("UNLOCK".equals(mode) ? 100 : 1)
                .expiresAt(now.plusMinutes(Math.max(5, ttlMinutes)))
                .createTime(now)
                .build();
        overrideMapper.insert(auth);
        if ("UNLOCK".equals(mode)) {
            TargetGovernanceEntity existing = find(projectId, normalized, targetId);
            if (existing != null && TargetGovernanceState.parse(existing.getState()).isProtected()) {
                int currentVersion = existing.getVersion() == null ? 0 : existing.getVersion();
                existing.setState(TargetGovernanceState.DRAFT.name());
                existing.setLockReason("已由人类决策台解锁：" + (reason == null ? "" : reason));
                existing.setVersion(currentVersion + 1);
                existing.setUpdateTime(now);
                updateWithVersionCheck(existing, currentVersion);
            }
        }
        return auth;
    }

    /**
     * 覆写保护：检查目标是否处于 LOCKED / APPROVED 状态，或被要求对已有定稿媒体执行重生成。
     */
    @Transactional(rollbackFor = Exception.class)
    public void requireWritable(Long projectId, String targetKind, Long targetId,
                                boolean hasFinalizedMedia, boolean regenerateRequested,
                                String overrideToken, boolean humanOverride) {
        if (humanOverride) {
            return;
        }
        String normalized = TargetKinds.normalize(targetKind);
        TargetGovernanceEntity existing = find(projectId, normalized, targetId);
        TargetGovernanceState state = existing == null
                ? TargetGovernanceState.DRAFT
                : TargetGovernanceState.parse(existing.getState());
        boolean protectedByState = state.isProtected();
        boolean protectedByFinalMedia = hasFinalizedMedia && regenerateRequested
                && (state == TargetGovernanceState.LOCKED || state == TargetGovernanceState.APPROVED);
        if (!protectedByState && !protectedByFinalMedia) {
            return;
        }
        consumeOverrideOrThrow(projectId, normalized, targetId, state.name(), overrideToken);
    }

    private void consumeOverrideOrThrow(Long projectId, String targetKind, Long targetId,
                                        String state, String overrideToken) {
        if (overrideToken == null || overrideToken.isBlank()) {
            throw SupervisionException.lockedOverwrite(targetKind, targetId, state);
        }
        OverrideAuthorizationEntity auth = overrideMapper.selectOne(
                Wrappers.<OverrideAuthorizationEntity>lambdaQuery()
                        .eq(OverrideAuthorizationEntity::getAuthToken, overrideToken.trim()));
        LocalDateTime now = LocalDateTime.now();
        if (auth == null
                || !projectId.equals(auth.getProjectId())
                || !targetKind.equals(auth.getTargetKind())
                || !targetId.equals(auth.getTargetId())
                || (auth.getExpiresAt() != null && auth.getExpiresAt().isBefore(now))
                || auth.getRemainingUses() == null
                || auth.getRemainingUses() <= 0) {
            throw SupervisionException.lockedOverwrite(targetKind, targetId, state);
        }
        int nextUses = auth.getRemainingUses() - 1;
        int updated = overrideMapper.update(null,
                Wrappers.<OverrideAuthorizationEntity>lambdaUpdate()
                        .eq(OverrideAuthorizationEntity::getId, auth.getId())
                        .eq(OverrideAuthorizationEntity::getRemainingUses, auth.getRemainingUses())
                        .set(OverrideAuthorizationEntity::getRemainingUses, nextUses)
                        .set(OverrideAuthorizationEntity::getConsumedAt, now));
        if (updated == 0) {
            throw SupervisionException.lockedOverwrite(targetKind, targetId, state);
        }
    }

    private void updateWithVersionCheck(TargetGovernanceEntity entity, int expectedVersion) {
        int updated = governanceMapper.update(entity,
                Wrappers.<TargetGovernanceEntity>lambdaUpdate()
                        .eq(TargetGovernanceEntity::getId, entity.getId())
                        .eq(TargetGovernanceEntity::getVersion, expectedVersion));
        if (updated == 0) {
            TargetGovernanceEntity latest = governanceMapper.selectById(entity.getId());
            int actual = latest == null || latest.getVersion() == null ? expectedVersion : latest.getVersion();
            throw SupervisionException.versionConflict(entity.getTargetKind(), entity.getTargetId(), expectedVersion, actual);
        }
    }

    private TargetGovernanceEntity find(Long projectId, String targetKind, Long targetId) {
        return governanceMapper.selectOne(Wrappers.<TargetGovernanceEntity>lambdaQuery()
                .eq(TargetGovernanceEntity::getProjectId, projectId)
                .eq(TargetGovernanceEntity::getTargetKind, targetKind)
                .eq(TargetGovernanceEntity::getTargetId, targetId));
    }

    private GovernanceSnapshot toSnapshot(TargetGovernanceEntity entity) {
        List<String> tags = List.of();
        if (entity.getLastDefectTagsJson() != null && !entity.getLastDefectTagsJson().isBlank()) {
            tags = json.read(entity.getLastDefectTagsJson(), STRING_LIST);
        }
        return new GovernanceSnapshot(
                entity.getId(),
                entity.getProjectId(),
                entity.getTargetKind(),
                entity.getTargetId(),
                entity.getState(),
                entity.getVersion() == null ? 0 : entity.getVersion(),
                entity.getLockedBy(),
                entity.getLockedAt(),
                entity.getLockReason(),
                entity.getDirtyReason(),
                entity.getDirtySourceKind(),
                entity.getDirtySourceId(),
                entity.getRevisionCount() == null ? 0 : entity.getRevisionCount(),
                entity.getConsecutiveReworks() == null ? 0 : entity.getConsecutiveReworks(),
                tags,
                entity.getLastReviewNote(),
                entity.getLastReviewTimecode(),
                entity.getUpdateTime());
    }
}

package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.service.supervision.runtime.ExecutionPrincipal;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import com.stonewu.fusion.service.supervision.runtime.PrincipalScope;
import java.util.Set;
import com.fasterxml.jackson.core.type.TypeReference;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.OverrideAuthorizationEntity;
import com.stonewu.fusion.entity.supervision.TargetGovernanceEntity;
import com.stonewu.fusion.mapper.supervision.OverrideAuthorizationMapper;
import com.stonewu.fusion.mapper.supervision.TargetGovernanceMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bOwnershipValidator;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 能力一：目标状态机、锁稿基线、乐观锁版本校验与已锁定成品覆写保护
 */
@Service
public class TargetGovernanceService {
    static final Set<String> OVERRIDE_ACTIONS = Set.of("CANVAS_REDLINE", "ATTENTION_TRIAGE",
            "GOVERNANCE_TRANSITION", "DECISION_REVIEW", "TARGET_WRITE");

    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };

    @Autowired
    @Lazy
    private ApprovalDependencyDigestService dependencies;
    @Autowired
    @Lazy
    private SupervisionPrincipalResolver principals;
    @Autowired
    private DirectorAuditLog audit;
    private final TargetGovernanceMapper governanceMapper;
    private final OverrideAuthorizationMapper overrideMapper;
    private final StoryboardMutationGateway gateway;
    private final Phase2bOwnershipValidator ownership;
    private final CanvasJson json;
    private final TransactionTemplate seedTransaction;

    public TargetGovernanceService(TargetGovernanceMapper governanceMapper,
                                   OverrideAuthorizationMapper overrideMapper,
                                   StoryboardMutationGateway gateway,
                                   Phase2bOwnershipValidator ownership,
                                   PlatformTransactionManager transactions,
                                   CanvasJson json) {
        this.seedTransaction = new TransactionTemplate(transactions);
        seedTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        seedTransaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.governanceMapper = governanceMapper;
        this.overrideMapper = overrideMapper;
        this.gateway = gateway;
        this.ownership = ownership;
        this.json = json;
    }

    public record TargetKey(String targetKind, Long targetId) {
        /** 同一项目内的唯一治理锁序。展示键中的数字不能用字符串排序。 */
        public static final Comparator<TargetKey> ORDER =
                Comparator.comparing(TargetKey::targetKind).thenComparingLong(TargetKey::targetId);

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

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public TargetGovernanceEntity getOrCreate(Long projectId, String targetKind, Long targetId) {
        return lockRowForUpdate(projectId, targetKind, targetId);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public TargetGovernanceEntity lockRowForUpdate(Long projectId, String targetKind, Long targetId) {
        String normalized = ownership.validateTargetOwnership(projectId, targetKind, targetId);
        if (find(projectId, normalized, targetId) == null) {
            Integer isolation = TransactionSynchronizationManager.getCurrentTransactionIsolationLevel();
            if (Integer.valueOf(TransactionDefinition.ISOLATION_READ_COMMITTED).equals(isolation)) {
                governanceMapper.insertIgnoreIfAbsent(projectId, normalized, targetId);
            } else {
                // 外层默认隔离或可重复读事务无法被 REQUIRED 降级。仅补行独立提交，实际锁和写入仍归外层。
                seedTransaction.executeWithoutResult(status -> {
                    // 外层旧快照可能看不到本事务此前已经补齐并锁住的行，必须先做当前已提交读。
                    if (find(projectId, normalized, targetId) == null) {
                        governanceMapper.insertIgnoreIfAbsent(projectId, normalized, targetId);
                    }
                });
            }
        }
        TargetGovernanceEntity locked = governanceMapper.selectForUpdate(projectId, normalized, targetId);
        if (locked == null) {
            throw SupervisionException.notFound("目标治理记录不存在，请刷新后重试");
        }
        return locked;
    }

    /** 清树、恢复可能跨场次。只锁现有治理行，删除不得为历史目标补行。 */
    void lockExistingStructure(Long project) {
        governanceMapper.selectList(Wrappers.<TargetGovernanceEntity>lambdaQuery()
                .select(TargetGovernanceEntity::getTargetKind, TargetGovernanceEntity::getTargetId)
                .eq(TargetGovernanceEntity::getProjectId, project)).stream()
                .map(row -> new TargetKey(row.getTargetKind(), row.getTargetId()))
                .sorted(TargetKey.ORDER).forEach(key -> governanceMapper.selectForUpdate(
                        project, key.targetKind(), key.targetId()));
    }

    /** 调用方必须先锁定完整治理目标集合。 */
    public StoryboardItem lockShotForUpdate(Long projectId, Long shotId) {
        return ownership.lockOwnedShot(projectId, shotId);
    }

    /** 整批先锁规范目标键，再按数值 ID 锁镜头，避免按请求顺序交错写入。 */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public void lockTargetsForUpdate(Long projectId, List<TargetKey> targets) {
        lockMutationTargets(projectId, targets, Map.of());
    }

    /** 只接收已授权资源命令的实际删除集，值表示删除前的底片锁。删除和存活目标共享同一锁序。 */
    void lockMutationTargets(Long projectId, Collection<TargetKey> targets, Map<TargetKey, Boolean> deleted) {
        for (TargetKey key : targets.stream().distinct().sorted(TargetKey.ORDER).toList()) {
            if (deleted.containsKey(key)) {
                checkDeletion(projectId, key, deleted.get(key));
            } else {
                lockRowForUpdate(projectId, key.targetKind(), key.targetId());
            }
        }
        targets.stream().filter(key -> TargetKinds.SHOT.equals(key.targetKind()) && !deleted.containsKey(key))
                .map(TargetKey::targetId).distinct().sorted().forEach(id -> ownership.lockOwnedShot(projectId, id));
    }

    private void checkDeletion(Long projectId, TargetKey key, boolean videoLocked) {
        // 处理器已锁定并软删除业务行。只锁已有治理行，既不冷建也不再回写已删除镜头。
        var row = governanceMapper.selectForUpdate(projectId, key.targetKind(), key.targetId());
        var scope = SupervisionRequestContext.current();
        boolean protectedState = row != null && TargetGovernanceState.parse(row.getState()).isProtected();
        if (!scope.humanOverride() && (protectedState || videoLocked)) {
            consumeGrant(projectId, key.targetKind(), key.targetId(),
                    protectedState ? row.getState() : TargetGovernanceState.LOCKED.name(), scope.overrideToken());
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public GovernanceSnapshot transitionFromSite(Long projectId, String kind, Long id, Integer version,
                                                 TargetGovernanceState state, Long actor, String reason,
                                                 String token, boolean manager) {
        if (SupervisionRequestContext.current().overrideToken() != null) {
            var locked = lockRowForUpdate(projectId, kind, id);
            if (!TargetGovernanceState.parse(locked.getState()).isProtected()) {
                throw SupervisionException.lockedOverwrite(kind, id, locked.getState());
            }
            requireActionApproval(projectId, new TargetKey(kind, id), true,
                    "请重新申请目标状态覆写", "GOVERNANCE_TRANSITION");
        }
        return transition(projectId, kind, id, version, state, actor, reason, token, manager);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public GovernanceSnapshot transition(Long projectId, String targetKind, Long targetId,
                                         Integer expectedVersion, TargetGovernanceState nextState,
                                         Long actorId, String reason, String overrideToken,
                                         boolean humanAction) {
        if (nextState.isProtected()) {
            SupervisionApproval.requireManager(humanAction);
        }
        String normalized = TargetKinds.normalize(targetKind);
        TargetGovernanceEntity entity = lockRowForUpdate(projectId, normalized, targetId);
        int currentVersion = entity.getVersion() == null ? 0 : entity.getVersion();
        if (expectedVersion != null && !expectedVersion.equals(currentVersion)) {
            throw SupervisionException.versionConflict(normalized, targetId, expectedVersion, currentVersion);
        }
        TargetGovernanceState currentState = TargetGovernanceState.parse(entity.getState());
        if (!currentState.canTransitionTo(nextState)) {
            throw SupervisionException.invalid("不允许从状态 " + currentState + " 流转到 " + nextState);
        }
        if (currentState.isProtected() && !humanAction) {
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
        syncShotVideoLock(projectId, normalized, targetId, nextState == TargetGovernanceState.LOCKED);
        return toSnapshot(entity);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public GovernanceSnapshot markDirty(Long projectId, String targetKind, Long targetId,
                                        String sourceKind, Long sourceId, String reason,
                                        boolean canInvalidateProtected) {
        String normalized = TargetKinds.normalize(targetKind);
        TargetGovernanceEntity entity = lockRowForUpdate(projectId, normalized, targetId);
        if (TargetGovernanceState.parse(entity.getState()).isProtected()) {
            SupervisionApproval.requireManager(canInvalidateProtected);
        }
        int currentVersion = entity.getVersion() == null ? 0 : entity.getVersion();
        entity.setState(TargetGovernanceState.DIRTY.name());
        entity.setDirtyReason(reason);
        entity.setDirtySourceKind(TargetKinds.normalize(sourceKind));
        entity.setDirtySourceId(sourceId);
        entity.setVersion(currentVersion + 1);
        entity.setUpdateTime(LocalDateTime.now());
        updateWithVersionCheck(entity, currentVersion);
        syncShotVideoLock(projectId, normalized, targetId, false);
        return toSnapshot(entity);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public GovernanceSnapshot recordPrecheckOutcome(Long projectId, String targetKind, Long targetId,
                                                    boolean passed, List<String> defectCodes, String note) {
        String normalized = TargetKinds.normalize(targetKind);
        TargetGovernanceEntity entity = lockRowForUpdate(projectId, normalized, targetId);
        // 复检可以留下技术报告，但不撤销已完成的签收或锁稿。
        if (TargetGovernanceState.parse(entity.getState()).isProtected()) {
            return toSnapshot(entity);
        }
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

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public GovernanceSnapshot recordReviewDecision(Long projectId, String targetKind, Long targetId,
                                                   TargetGovernanceState state, List<String> defectTags,
                                                   String timecode, String note, Long actorId) {
        String normalized = TargetKinds.normalize(targetKind);
        TargetGovernanceEntity entity = lockRowForUpdate(projectId, normalized, targetId);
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
        if (TargetKinds.SHOT.equals(normalized)) {
            var shot = ownership.lockOwnedShot(projectId, targetId);
            boolean approved = state == TargetGovernanceState.APPROVED || state == TargetGovernanceState.LOCKED;
            gateway.revise(projectId, targetId, shot.getVersion(), Map.of(
                    "video_review_status", approved ? "APPROVED" : "PENDING",
                    "video_locked", state == TargetGovernanceState.LOCKED), actorId);
        }
        return toSnapshot(entity);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public OverrideAuthorizationEntity issueOverrideAuthorization(Long projectId, Long decisionId,
                                                                  String targetKind, Long targetId,
                                                                  String grantMode, Long grantedBy,
                                                                  String reason, int ttlMinutes) {
        return issueOverrideAuthorizations(projectId, decisionId, targetKind, List.of(targetId),
                grantMode, grantedBy, reason, ttlMinutes).getFirst();
    }

    /**
     * 为批量决策单签发同一批次共享覆写令牌：每个目标独立记录剩余消费次数，不可越界用于未授权目标。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public List<OverrideAuthorizationEntity> issueOverrideAuthorizations(Long projectId, Long decisionId,
                                                                         String targetKind, List<Long> targetIds,
                                                                         String grantMode, Long grantedBy,
                                                                         String reason, int ttlMinutes) {
        return issueBoundAuthorizations(projectId, decisionId, targetKind, targetIds, grantMode,
                grantedBy, reason, ttlMinutes, null);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public List<OverrideAuthorizationEntity> issueBoundAuthorizations(Long projectId, Long decisionId,
            String targetKind, List<Long> targetIds, String grantMode, Long grantedBy, String reason,
            int ttlMinutes, String allowedAction) {
        SupervisionApproval.requireManager(PrincipalScope.current() == null);
        String action = allowedAction == null ? "TARGET_WRITE" : allowedAction;
        if (!OVERRIDE_ACTIONS.contains(action)) {
            throw SupervisionException.invalid("请选择允许覆写的操作");
        }
        if (grantedBy == null || grantedBy <= 0) {
            throw SupervisionException.invalid("请确认授权人身份");
        }
        if (decisionId == null && allowedAction != null) {
            throw SupervisionException.invalid("指定动作的授权需要绑定审批单");
        }
        if (decisionId != null) {
            var principal = principals.require(projectId, true);
            SupervisionApproval.requireManager(principal.userId() == grantedBy && principals.canForceRelease(projectId, principal));
        }
        if (targetIds == null || targetIds.isEmpty()) {
            throw SupervisionException.invalid("签发覆写授权至少需要一个目标");
        }
        String normalized = TargetKinds.normalize(targetKind);
        String mode = "UNLOCK".equalsIgnoreCase(grantMode) ? "UNLOCK" : "SINGLE_USE";
        // 授权表时间列精度为秒，向下截断避免数据库舍入延长有效期。
        LocalDateTime now = LocalDateTime.now().withNano(0);
        String sharedToken = "ovr-" + UUID.randomUUID().toString().replace("-", "");
        List<TargetKey> targets = targetIds.stream().map(id -> new TargetKey(normalized, id)).distinct().toList();
        if ("UNLOCK".equals(mode) || decisionId != null) {
            lockTargetsForUpdate(projectId, targets);
        } else {
            targets.forEach(key -> ownership.validateTargetOwnership(projectId, normalized, key.targetId()));
        }
        List<OverrideAuthorizationEntity> created = new ArrayList<>();

        for (TargetKey target : targets) {
            Long targetId = target.targetId();
            OverrideAuthorizationEntity auth = OverrideAuthorizationEntity.builder()
                    .authToken(json.hash(sharedToken))
                    .projectId(projectId)
                    .decisionId(decisionId)
                    .targetKind(normalized)
                    .targetId(targetId)
                    .grantMode(mode)
                    .approverPrincipal(grantedBy)
                    .allowedAction(action)
                    .targetVersion(decisionId == null ? null : dependencies.target(projectId, normalized, targetId).targetVersion())
                    .lockVersion(getSnapshot(projectId, normalized, targetId).version())
                    .grantedBy(grantedBy)
                    .reason(reason)
                    .remainingUses("UNLOCK".equals(mode) ? 0 : 1)
                    .expiresAt(now.plusMinutes(Math.clamp(ttlMinutes, 1, 15)))
                    .createTime(now)
                    .build();
            overrideMapper.insert(auth);
            auth.setAuthToken(sharedToken);
            created.add(auth);
            audit.append(projectId, auth.getId(), "ISSUE_" + mode, grantedBy, auth.getLockVersion());

            if ("UNLOCK".equals(mode)) {
                TargetGovernanceEntity existing = lockRowForUpdate(projectId, normalized, targetId);
                if (TargetGovernanceState.parse(existing.getState()).isProtected()) {
                    int currentVersion = existing.getVersion() == null ? 0 : existing.getVersion();
                    existing.setState(TargetGovernanceState.DRAFT.name());
                    existing.setLockReason("已由人类决策台解锁：" + (reason == null ? "" : reason));
                    existing.setVersion(currentVersion + 1);
                    existing.setUpdateTime(now);
                    updateWithVersionCheck(existing, currentVersion);
                }
                syncShotVideoLock(projectId, normalized, targetId, false);
            }
        }
        return created;
    }

    /**
     * 无副作用校验目标是否可写（不消费单次覆写令牌），用于参数/跨项目归属校验之前的前置预检。
     */
    public void verifyWritableWithoutConsume(Long projectId, String targetKind, Long targetId,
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
        requireValidOverrideRow(projectId, normalized, targetId, state.name(), overrideToken, null);
    }

    /**
     * 覆写保护：检查目标是否处于 LOCKED / APPROVED 状态，或被要求对已有定稿媒体执行重生成；
     * 若携带有效覆写令牌，原子消费 1 次使用额度。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public void requireWritable(Long projectId, String targetKind, Long targetId,
                                boolean hasFinalizedMedia, boolean regenerateRequested,
                                String overrideToken, boolean humanOverride) {
        requireMutationWritable(projectId, targetKind, targetId, overrideToken, humanOverride, null);
    }

    void requireMutationWritable(Long projectId, String targetKind, Long targetId, String overrideToken,
                                 boolean humanOverride, Integer previousVersion) {
        TargetGovernanceEntity locked = lockRowForUpdate(projectId, targetKind, targetId);
        TargetGovernanceState state = TargetGovernanceState.parse(locked.getState());
        if (humanOverride || !state.isProtected()) {
            return;
        }
        String normalized = locked.getTargetKind();
        consumeGrant(projectId, normalized, targetId, state.name(), overrideToken, previousVersion);
        syncShotVideoLock(projectId, normalized, targetId, false);
    }

    /**
     * 当领域子表自身处于锁稿基线（如世界状态 EXIT.locked=1）而核心治理行尚未切换为 LOCKED 时，
     * 显式校验并原子消费目标级覆写令牌，严禁绕过令牌覆写锁定基线。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public void consumeOverrideAuthorization(Long projectId, String targetKind, Long targetId,
                                             String stateLabel, String overrideToken) {
        String normalized = TargetKinds.normalize(targetKind);
        lockRowForUpdate(projectId, normalized, targetId);
        String label = (stateLabel == null || stateLabel.isBlank()) ? TargetGovernanceState.LOCKED.name() : stateLabel;
        consumeOverrideOrThrow(projectId, normalized, targetId, label, overrideToken);
    }

    // 动作序列、剧本与画框处方只授权本次写入，不解除原片锁定。预检只验票，回填时同事务消费。
    public void requireSingleUseApproval(Long project, TargetKey key, boolean consume, String message) {
        requireActionApproval(project, key, consume, message, "TARGET_WRITE");
    }

    public void requireActionApproval(Long project, TargetKey key, boolean consume, String message, String action) {
        String token = SupervisionRequestContext.current().overrideToken();
        if (token == null || !token.matches("ovr-[0-9a-f]{32}")) {
            throw new SupervisionException(403, "HUMAN_APPROVAL_REQUIRED", message, Map.of());
        }
        var now = LocalDateTime.now();
        var auth = overrideMapper.selectOne(Wrappers.<OverrideAuthorizationEntity>lambdaQuery()
                .eq(OverrideAuthorizationEntity::getProjectId, project)
                .eq(OverrideAuthorizationEntity::getTargetKind, key.targetKind())
                .eq(OverrideAuthorizationEntity::getTargetId, key.targetId())
                .eq(OverrideAuthorizationEntity::getAuthToken, json.hash(token))
                .eq(OverrideAuthorizationEntity::getGrantMode, "SINGLE_USE")
                .isNotNull(OverrideAuthorizationEntity::getGrantedBy)
                .gt(OverrideAuthorizationEntity::getExpiresAt, now)
                .eq(OverrideAuthorizationEntity::getRemainingUses, 1));
        if (auth == null) {
            throw new SupervisionException(403, "HUMAN_APPROVAL_REQUIRED", message, Map.of());
        }
        verifyBinding(auth, action, null);
        if (consume && !TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("覆写必须与目标一起提交");
        }
        if (consume && overrideMapper.update(null, Wrappers.<OverrideAuthorizationEntity>lambdaUpdate()
                .eq(OverrideAuthorizationEntity::getId, auth.getId())
                .eq(OverrideAuthorizationEntity::getRemainingUses, 1)
                .gt(OverrideAuthorizationEntity::getExpiresAt, LocalDateTime.now())
                .set(OverrideAuthorizationEntity::getRemainingUses, 0)
                .set(OverrideAuthorizationEntity::getConsumedAt, now)) != 1) {
            throw new SupervisionException(403, "HUMAN_APPROVAL_REQUIRED", message, Map.of());
        }
        if (consume) {
            audit.append(project, auth.getId(), "CONSUME_" + action, auth.getApproverPrincipal(), auth.getLockVersion());
        }
    }

    private void verifyBinding(OverrideAuthorizationEntity grant, String action, Integer previousVersion) {
        verifyBinding(grant, action, previousVersion, null);
    }

    private void verifyBinding(OverrideAuthorizationEntity grant, String action, Integer previousVersion,
                               ExecutionPrincipal renderCaller) {
        if (grant.getApproverPrincipal() == null || grant.getApproverPrincipal() <= 0
                || !grant.getApproverPrincipal().equals(grant.getGrantedBy()) || grant.getLockVersion() == null
                || grant.getDecisionId() != null && grant.getTargetVersion() == null) {
            throw ApprovalDependencyDigestService.stale();
        }
        long project = grant.getProjectId();
        if (grant.getDecisionId() != null) {
            SupervisionApproval.requireManager((renderCaller == null ? PrincipalScope.current() == null
                    : renderCaller.credentialId() == null) && action.equals(grant.getAllowedAction()));
            var caller = renderCaller == null ? principals.require(project, true) : renderCaller;
            SupervisionApproval.requireManager(caller.userId() == grant.getApproverPrincipal()
                    && principals.canForceRelease(project, caller));
            int approvedInput = previousVersion == null
                    ? dependencies.target(project, grant.getTargetKind(), grant.getTargetId()).targetVersion()
                    : previousVersion;
            if (grant.getTargetVersion() != approvedInput) {
                throw ApprovalDependencyDigestService.stale();
            }
        }
        if (getSnapshot(project, grant.getTargetKind(), grant.getTargetId()).version() != grant.getLockVersion()) {
            throw ApprovalDependencyDigestService.stale();
        }
    }

    private OverrideAuthorizationEntity requireValidOverrideRow(Long projectId, String targetKind, Long targetId,
                                                                String state, String overrideToken, Integer previousVersion) {
        if (overrideToken == null || overrideToken.isBlank()) {
            throw SupervisionException.lockedOverwrite(targetKind, targetId, state);
        }
        OverrideAuthorizationEntity auth = overrideMapper.selectOne(
                Wrappers.<OverrideAuthorizationEntity>lambdaQuery()
                        .eq(OverrideAuthorizationEntity::getAuthToken, json.hash(overrideToken.trim()))
                        .eq(OverrideAuthorizationEntity::getProjectId, projectId)
                        .eq(OverrideAuthorizationEntity::getTargetKind, targetKind)
                        .eq(OverrideAuthorizationEntity::getTargetId, targetId));
        return validateGrant(auth, targetKind, targetId, state, previousVersion, null);
    }

    Long renderGrant(long project, String kind, long id, String state, String token) {
        return requireValidOverrideRow(project, kind, id, state, token, null).getId();
    }

    void consumeRenderGrant(long project, String kind, long id, String state, long grantId, ExecutionPrincipal caller) {
        var grant = overrideMapper.selectOne(Wrappers.<OverrideAuthorizationEntity>lambdaQuery()
                .eq(OverrideAuthorizationEntity::getProjectId, project)
                .eq(OverrideAuthorizationEntity::getTargetKind, kind)
                .eq(OverrideAuthorizationEntity::getTargetId, id)
                .eq(OverrideAuthorizationEntity::getId, grantId)
                .eq(OverrideAuthorizationEntity::getGrantMode, "SINGLE_USE")
                .eq(OverrideAuthorizationEntity::getAllowedAction, "TARGET_WRITE").last("FOR UPDATE"));
        consumeValidatedGrant(project, kind, id, state, validateGrant(grant, kind, id, state, null, caller));
    }

    private OverrideAuthorizationEntity validateGrant(OverrideAuthorizationEntity auth, String targetKind,
            Long targetId, String state, Integer previousVersion, ExecutionPrincipal renderCaller) {
        LocalDateTime now = LocalDateTime.now();
        if (auth == null
                || auth.getExpiresAt() == null || !auth.getExpiresAt().isAfter(now)
                || auth.getRemainingUses() == null
                || auth.getRemainingUses() <= 0) {
            throw SupervisionException.lockedOverwrite(targetKind, targetId, state);
        }
        verifyBinding(auth, "TARGET_WRITE", previousVersion, renderCaller);
        return auth;
    }

    /** 渲染前后的保护态。管理员只可覆盖开始时已知的锁，不能越过渲染中新签收的版本。 */
    public record RenderLock(boolean videoLocked, TargetGovernanceState state, int version) {
        boolean needsGrant(boolean humanOverride) {
            return !humanOverride && (videoLocked || state.isProtected());
        }

        void checkCurrent(Long shotId, RenderLock current) {
            if ((!videoLocked && current.videoLocked)
                    || (current.state.isProtected() && (state != current.state || version != current.version))) {
                throw SupervisionException.lockedOverwrite(TargetKinds.SHOT, shotId, current.state.name());
            }
        }
    }

    public RenderLock verifyRender(Long projectId, StoryboardItem shot, String token, boolean humanOverride) {
        var snapshot = getSnapshot(projectId, TargetKinds.SHOT, shot.getId());
        var lock = new RenderLock(Boolean.TRUE.equals(shot.getVideoLocked()),
                TargetGovernanceState.parse(snapshot.state()), snapshot.version());
        if (lock.needsGrant(humanOverride)) {
            requireValidOverrideRow(projectId, TargetKinds.SHOT, shot.getId(), lock.state().name(), token, null);
        }
        return lock;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public StoryboardItem lockForRender(Long projectId, Long shotId, RenderLock original, String token,
                                        boolean humanOverride) {
        var row = lockRowForUpdate(projectId, TargetKinds.SHOT, shotId);
        StoryboardItem shot = ownership.lockOwnedShot(projectId, shotId);
        var current = new RenderLock(Boolean.TRUE.equals(shot.getVideoLocked()),
                TargetGovernanceState.parse(row.getState()), row.getVersion());
        original.checkCurrent(shotId, current);
        if (current.needsGrant(humanOverride)) {
            consumeGrant(projectId, TargetKinds.SHOT, shotId, current.state().name(), token);
        }
        return shot;
    }

    private void consumeOverrideOrThrow(Long projectId, String targetKind, Long targetId,
                                        String state, String overrideToken) {
        consumeGrant(projectId, targetKind, targetId, state, overrideToken);
        // 保留治理锁，单次授权只放行此次底片改写。
        syncShotVideoLock(projectId, targetKind, targetId, false);
    }

    private void consumeGrant(Long projectId, String targetKind, Long targetId,
                              String state, String overrideToken) {
        consumeGrant(projectId, targetKind, targetId, state, overrideToken, null);
    }

    private void consumeGrant(Long projectId, String targetKind, Long targetId,
                              String state, String overrideToken, Integer previousVersion) {
        OverrideAuthorizationEntity auth = requireValidOverrideRow(projectId, targetKind, targetId, state,
                overrideToken, previousVersion);
        consumeValidatedGrant(projectId, targetKind, targetId, state, auth);
    }

    private void consumeValidatedGrant(Long projectId, String targetKind, Long targetId,
                                       String state, OverrideAuthorizationEntity auth) {
        LocalDateTime now = LocalDateTime.now();
        int nextUses = auth.getRemainingUses() - 1;
        int updated = overrideMapper.update(null,
                Wrappers.<OverrideAuthorizationEntity>lambdaUpdate()
                        .eq(OverrideAuthorizationEntity::getId, auth.getId())
                        .eq(OverrideAuthorizationEntity::getRemainingUses, auth.getRemainingUses())
                        .gt(OverrideAuthorizationEntity::getExpiresAt, LocalDateTime.now())
                        .set(OverrideAuthorizationEntity::getRemainingUses, nextUses)
                        .set(OverrideAuthorizationEntity::getConsumedAt, now));
        if (updated == 0) {
            throw SupervisionException.lockedOverwrite(targetKind, targetId, state);
        }
        audit.append(projectId, auth.getId(), "CONSUME_TARGET_WRITE", auth.getApproverPrincipal(), auth.getLockVersion());
    }

    private void syncShotVideoLock(Long projectId, String targetKind, Long targetId, boolean locked) {
        if (!TargetKinds.SHOT.equals(targetKind)) {
            return;
        }
        StoryboardItem shot = ownership.lockOwnedShot(projectId, targetId);
        if (locked == Boolean.TRUE.equals(shot.getVideoLocked())
                && (!locked || "APPROVED".equals(shot.getVideoReviewStatus()))) {
            return;
        }
        gateway.revise(projectId, targetId, shot.getVersion(), locked
                ? Map.of("video_locked", true, "video_review_status", "APPROVED")
                : Map.of("video_locked", false), null);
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

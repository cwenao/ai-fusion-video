package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.service.supervision.runtime.ExecutionPrincipal;
import com.stonewu.fusion.service.supervision.runtime.PrincipalScope;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;

/** 仅同步母版至时间线时需要分集写入许可。任务中不保存覆写或租约令牌。 */
@Service
@RequiredArgsConstructor
public class RenderAuthorization {
    private final TargetGovernanceService governance;
    private final TargetLeaseService leases;
    private final SupervisionPrincipalResolver principals;

    public record Permit(String targetKind, long targetId, String holderId, boolean humanAction,
                         int lockVersion, String state, Long grantId, List<Long> leaseIds) {
    }

    private String requestValue(String body, String header) {
        return StringUtils.hasText(body) ? body.strip() : header;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Permit prepare(long project, String kind, long id, ExecutionPrincipal principal,
                          String holder, String token, boolean humanAction) {
        var scope = SupervisionRequestContext.current();
        String effectiveHolder = requestValue(holder, scope.holderId());
        String presentedGrant = requestValue(token, scope.overrideToken());
        boolean manager = humanAction || scope.humanOverride();
        if (manager) {
            SupervisionApproval.requireManager(PrincipalScope.current() == null
                    && principals.canForceRelease(project, principal));
        }
        var row = governance.lockRowForUpdate(project, kind, id);
        var active = leases.renderLeases(project, kind, id, principal, effectiveHolder);
        Long grantId = null;
        if (TargetGovernanceState.parse(row.getState()).isProtected()
                && (!manager || StringUtils.hasText(presentedGrant))) {
            grantId = governance.renderGrant(project, kind, id, row.getState(), presentedGrant);
        }
        return new Permit(kind, id, effectiveHolder == null ? null : effectiveHolder.strip(), manager,
                row.getVersion(), row.getState(), grantId, active);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void confirm(long project, String kind, long id, ExecutionPrincipal principal, Permit permit) {
        if (permit == null || !kind.equals(permit.targetKind()) || id != permit.targetId()) {
            throw ApprovalDependencyDigestService.stale();
        }
        if (permit.humanAction()) {
            SupervisionApproval.requireManager(principals.canForceRelease(project, principal));
        }
        var row = governance.lockRowForUpdate(project, kind, id);
        if (row.getVersion() != permit.lockVersion() || !row.getState().equals(permit.state())) {
            throw ApprovalDependencyDigestService.stale();
        }
        leases.verifyRenderLeases(project, kind, id, principal, permit.holderId(), permit.leaseIds());
        if (permit.grantId() != null) {
            governance.consumeRenderGrant(project, kind, id, row.getState(), permit.grantId(), principal);
        } else if (TargetGovernanceState.parse(row.getState()).isProtected() && !permit.humanAction()) {
            throw SupervisionException.lockedOverwrite(kind, id, row.getState());
        }
    }
}

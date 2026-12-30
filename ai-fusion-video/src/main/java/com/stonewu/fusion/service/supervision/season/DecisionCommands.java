package com.stonewu.fusion.service.supervision.season;

import com.stonewu.fusion.security.SecurityUtils;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.service.canvas.model.CanvasException;
import com.stonewu.fusion.service.supervision.*;
import com.stonewu.fusion.service.supervision.DecisionInboxService.DecideRequest;
import com.stonewu.fusion.service.supervision.DecisionInboxService.SubmitDecisionRequest;
import com.stonewu.fusion.service.supervision.runtime.PrincipalScope;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.*;

@Service
@RequiredArgsConstructor
public class DecisionCommands {
    private final DecisionInboxService inbox;
    private final ApprovalDependencyDigestService dependencies;
    private final PlatformTransactionManager transactions;

    public record Scope(long id, Integer expectedVersion, Integer targetVersion, String dependencyDigest) {
    }

    public record Batch(String action, List<Scope> scopeIds, String note, String category,
                        String targetKind, String title, Long runId) {
    }

    private void validate(Batch batch) {
        if (batch.scopeIds() == null || batch.scopeIds().isEmpty() || batch.scopeIds().size() > 50) {
            throw SupervisionException.invalid("请选择 1 至 50 项");
        }
        var seen = new HashSet<Long>();
        for (var scope : batch.scopeIds()) {
            if (scope == null || scope.id() <= 0 || !seen.add(scope.id()) || scope.targetVersion() == null
                    || scope.dependencyDigest() == null || scope.dependencyDigest().isBlank()) {
                throw SupervisionException.invalid("请核对每项的编号、版本和证据摘要");
            }
        }
    }

    // 每项独立提交，过期项的创建、旧单替换与关联写入全部回滚。
    public List<Map<String, Object>> submit(long project, Batch batch) {
        validate(batch);
        var binding = PrincipalScope.current();
        boolean agent = binding != null;
        long actor = agent ? binding.principal().userId() : SecurityUtils.requireCurrentUserId();
        if (agent) {
            SupervisionApproval.requireManager(batch.action() == null || "REQUEST_REVIEW".equals(batch.action())
                    || "freezeDelivery".equals(batch.action()));
        }
        var tx = new TransactionTemplate(transactions);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        List<Map<String, Object>> results = new ArrayList<>();
        for (var scope : batch.scopeIds()) {
            var result = new LinkedHashMap<String, Object>();
            result.put("id", Long.toString(scope.id()));
            try {
                var decision = tx.execute(status -> {
                    if (!agent) {
                        if (scope.expectedVersion() == null) {
                            throw SupervisionException.invalid("请提供决策版本");
                        }
                        return inbox.decide(project, scope.id(), new DecideRequest(batch.action(), batch.note(), List.of(),
                                null, null, null, scope.expectedVersion(), null, null, scope.targetVersion(),
                                scope.dependencyDigest()), actor);
                    }
                    var pending = "freezeDelivery".equals(batch.action())
                            ? inbox.requestFreeze(project, scope.id(), batch.runId(), actor)
                            : inbox.submit(project, new SubmitDecisionRequest("MILESTONE_LOCK", batch.category(),
                                    batch.title(), batch.note(), batch.targetKind(), scope.id(), null, Map.of(),
                                    "AGENT", null, false), actor);
                    // submit 持有目标锁。请求比较目标证据，真人裁决比较决策单的完整签署范围。
                    if ("freezeDelivery".equals(batch.action())) {
                        var proof = pending.evidence();
                        new ApprovalDependencyDigestService.Evidence(ApprovalScope.EPISODE_CUT,
                                (Integer) proof.get("targetVersion"), (String) proof.get("dependencyDigest"), null)
                                .require(scope.targetVersion(), scope.dependencyDigest());
                    } else {
                        dependencies.target(project, batch.targetKind(), scope.id())
                                .require(scope.targetVersion(), scope.dependencyDigest());
                    }
                    return pending;
                });
                result.put("status", decision.status());
                result.put("decisionId", decision.id().toString());
                result.put("version", decision.version());
            } catch (SupervisionException conflict) {
                result.put("status", conflict.getErrorCode());
                result.put("differences", conflict.getDetails());
            } catch (CanvasException conflict) {
                result.put("status", conflict.getErrorCode().name());
                result.put("differences", conflict.getDetails());
            } catch (BusinessException rejected) {
                result.put("status", "ACTION_REJECTED");
                result.put("code", rejected.getCode());
            }
            results.add(result);
        }
        return results;
    }
}

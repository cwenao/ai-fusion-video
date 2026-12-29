package com.stonewu.fusion.service.supervision;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.supervision.DecisionInboxEntity;
import com.stonewu.fusion.entity.supervision.director.CritiqueRule;
import com.stonewu.fusion.mapper.supervision.DecisionInboxMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.*;

@Service
@RequiredArgsConstructor
public class ContinuityDecisionService {
    private final DecisionInboxMapper inbox;
    private final ObjectProvider<DecisionInboxService> decisions;
    private final ChargeLedgerService charges;
    private final CanvasJson json;

    record Conflict(long project, List<CritiqueRule> rules, List<Long> shots) {
    }

    // 编译抛错使调用事务回滚。释放调度锁后独立落卡，不能在原事务内挂起持锁连接。
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMPLETION, fallbackExecution = true)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void afterCompilation(Conflict conflict) {
        charges.lockDispatch();
        conflict(conflict, null);
    }

    void conflict(Conflict conflict, Long actor) {
        var rules = conflict.rules();
        var evidence = Map.<String, Object>of("rules", rules, "impactShotIds", conflict.shots(),
                "ruleIds", rules.stream().map(CritiqueRule::getId).toList(),
                "conflictGroupKey", rules.getFirst().getConflictGroupKey());
        submit(conflict.project(), "规则冲突待裁决", "请核对正反例并停用互斥规则", evidence, actor);
    }

    public void submit(long project, String title, String summary, Map<String, Object> evidence, Long actor) {
        String key = json.hash(evidence);
        var pending = inbox.selectList(Wrappers.<DecisionInboxEntity>lambdaQuery()
                .eq(DecisionInboxEntity::getProjectId, project).eq(DecisionInboxEntity::getStatus, "PENDING")
                .eq(DecisionInboxEntity::getTitle, title));
        for (var row : pending) {
            if (key.equals(json.object(json.read(row.getEvidenceJson(), Map.class)).path("continuityDigest").asText())) {
                return;
            }
        }
        var data = new LinkedHashMap<>(evidence);
        data.put("continuityDigest", key);
        data.put("risk", "HIGH");
        data.put("riskType", evidence.containsKey("ruleIds") ? "CRITIQUE_CONFLICT" : "GOLDEN_DRIFT");
        decisions.getObject().submit(project, new DecisionInboxService.SubmitDecisionRequest(
                "EXCEPTION_ESCALATION", "REWORK_LIMIT", title, summary, null, null, List.of(),
                data, "SYSTEM", null, false), actor);
    }
}

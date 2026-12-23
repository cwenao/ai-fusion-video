package com.stonewu.fusion.service.supervision.phase5a;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.dto.supervision.phase5a.Phase5aContracts.*;
import com.stonewu.fusion.entity.supervision.phase5a.*;
import com.stonewu.fusion.mapper.supervision.phase2b.ProductionRunMapper;
import com.stonewu.fusion.mapper.supervision.phase5a.*;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.supervision.DecisionInboxService;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.phase2b.ProductionRunRuntimeService;
import com.stonewu.fusion.service.supervision.phase4b.AgentWorkbenchAndWorldContinuityService;
import com.stonewu.fusion.service.supervision.phase4b.Phase4bOwnershipHelper;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Set;

import static com.stonewu.fusion.service.supervision.phase5a.Phase5aOwnershipHelper.*;

@Service
@RequiredArgsConstructor
public class DeltaReviewAndProviderGatewayService {
    private final ProductionRunMapper runs;
    private final RunDeltaReviewPacketMapper packets;
    private final EpisodeScriptIrMapper scripts;
    private final ActionSequenceStripMapper strips;
    private final Phase4bOwnershipHelper ownership;
    private final ProductionRunRuntimeService runtime;
    private final ReviewEvidenceCompiler evidence;
    private final DecisionInboxService decisions;
    private final ProviderHealthWindow gateway;
    private final ProviderRetryDispatcher dispatcher;

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public RunDeltaReviewPacketEntity compileDeltaReview(Long project, Review req, Long actor, boolean human) {
        check(req.roundNo() != null && req.roundNo() >= 0 && req.roundNo() <= 5, "复审轮次应为 0 到 5");
        check(req.reviewVerdict() != null && Set.of("PENDING", "PASSED", "REJECTED").contains(req.reviewVerdict()),
                "请选择有效的评审结论");
        text(req.pinnedReviewerSessionId(), 128, "评审会话");
        text(req.stageCode(), 48, "工序");
        check(ProductionRunRuntimeService.STANDARD_STAGES.stream().anyMatch(s -> s.code().equals(req.stageCode()))
                || AgentWorkbenchAndWorldContinuityService.STAGE_CURATED_TOOLS.containsKey(req.stageCode()), "工序无效");
        check(req.runId() != null && req.runId() > 0 && (req.workbenchSessionId() == null
                || req.workbenchSessionId() > 0), "请核对生产运行和工作台会话编号");
        ownership.requireOwnedProductionRun(project, req.runId());
        if (req.workbenchSessionId() != null) {
            var session = ownership.requireOwnedSession(project, req.workbenchSessionId());
            check(session.getRunId() == null || session.getRunId().equals(req.runId()), "工作台会话与生产运行不匹配");
        }
        boolean reset = Boolean.TRUE.equals(req.resetReviewer());
        if (reset && !human) {
            throw new SupervisionException(403, "HUMAN_APPROVAL_REQUIRED", "请由项目管理员确认重置评审会话", Map.of());
        }
        var run = runs.selectByIdForUpdate(req.runId());
        String reviewer = req.pinnedReviewerSessionId();
        if (!reviewer.equals(run.getReviewerSessionId())) {
            if (run.getReviewerSessionId() != null && !reset) {
                throw conflict("REVIEWER_SESSION_CONFLICT", "本次生产已绑定评审会话，请复用原会话");
            }
            runtime.bindReviewer(project, req.runId(), new ProductionRunRuntimeService.BindReviewerRequest(
                    reviewer, reset, "增量复审会话绑定"), human);
        }
        var history = packets.selectList(Wrappers.<RunDeltaReviewPacketEntity>lambdaQuery()
                .eq(RunDeltaReviewPacketEntity::getProjectId, project)
                .eq(RunDeltaReviewPacketEntity::getRunId, req.runId())
                .eq(RunDeltaReviewPacketEntity::getStageCode, req.stageCode())
                .orderByAsc(RunDeltaReviewPacketEntity::getRoundNo));
        boolean settling = req.roundNo() == history.size() - 1 && "PENDING".equals(history.getLast().getReviewVerdict())
                && !"PENDING".equals(req.reviewVerdict());
        if (!settling && req.roundNo() != history.size()) {
            throw conflict("REVIEW_ROUND_CONFLICT", "请按顺序提交复审，已提交的轮次不能覆盖");
        }
        var row = new RunDeltaReviewPacketEntity();
        row.setProjectId(project);
        row.setRunId(req.runId());
        row.setWorkbenchSessionId(req.workbenchSessionId());
        row.setStageCode(req.stageCode());
        row.setRoundNo(req.roundNo());
        row.setPinnedReviewerSessionId(reviewer);
        row.setCreatedAt(LocalDateTime.now());
        row.setUpdatedAt(row.getCreatedAt());
        var compiled = evidence.compile(project, req.targetKeys(), history.subList(0, req.roundNo()), row);
        check(!"PASSED".equals(req.reviewVerdict()) || compiled.unresolvedBlockers().isEmpty(),
                "仍有未解决的阻塞项，请处理后再通过复审");
        boolean escalate = req.roundNo() == 5 && "REJECTED".equals(req.reviewVerdict());
        row.setReviewVerdict(escalate ? "ESCALATED_TO_HUMAN" : req.reviewVerdict());
        if (settling) {
            var pending = history.getLast();
            if (!pending.getCurrentSnapshotSha256().equals(row.getCurrentSnapshotSha256())
                    || !pending.getPinnedReviewerSessionId().equals(reviewer)) {
                throw conflict("REVIEW_SNAPSHOT_CHANGED", "送审内容或会话已变化，请生成新一轮复审包");
            }
            pending.setReviewVerdict(row.getReviewVerdict());
            pending.setUpdatedAt(row.getUpdatedAt());
            packets.updateById(pending);
            row = pending;
        } else {
            packets.insert(row);
        }
        if (escalate) {
            decisions.submit(project, new DecisionInboxService.SubmitDecisionRequest(
                    "EXCEPTION_ESCALATION", "REWORK_LIMIT", "第五次修订仍未通过",
                    "请审核复审证据，决定下一步处理方式", null, null, null,
                    Map.of("runId", req.runId(), "stageCode", req.stageCode(), "packetId", row.getId(),
                            "snapshot", row.getCurrentSnapshotSha256()), "REVIEWER", null, false), actor);
        }
        return row;
    }

    public Health executeOrRecord(Long project, Gateway req, CanvasActor actor) {
        MediaIoBoundary.requireOutsideTransaction();
        var result = gateway.record(project, req, actor.userId());
        if (req.retryModelId() == null || result.retryAfterMs() == 0) {
            return result;
        }
        String taskId = dispatcher.dispatch(result, req, actor);
        return new Health(result.audit(), result.rateLimitedRatio(), result.safetyFalsePositiveRatio(),
                result.retryAfterMs(), taskId);
    }

    @Transactional(readOnly = true)
    public Overview overview(Long project) {
        return new Overview(scripts.selectList(Wrappers.<EpisodeScriptIrEntity>lambdaQuery()
                .eq(EpisodeScriptIrEntity::getProjectId, project).orderByDesc(EpisodeScriptIrEntity::getUpdatedAt)
                .last("LIMIT 40")), strips.selectList(Wrappers.<ActionSequenceStripEntity>lambdaQuery()
                .eq(ActionSequenceStripEntity::getProjectId, project).orderByDesc(ActionSequenceStripEntity::getUpdatedAt)
                .last("LIMIT 40")), packets.selectList(Wrappers.<RunDeltaReviewPacketEntity>lambdaQuery()
                .eq(RunDeltaReviewPacketEntity::getProjectId, project).orderByDesc(RunDeltaReviewPacketEntity::getId)
                .last("LIMIT 20")), gateway.latest(project));
    }
}

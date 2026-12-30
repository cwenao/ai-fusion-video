package com.stonewu.fusion.service.supervision.phase2b;

import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.kernel.RunEpochService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.supervision.phase2b.ProductionRunEntity;
import com.stonewu.fusion.entity.supervision.phase2b.ProductionStageStateEntity;
import com.stonewu.fusion.mapper.supervision.phase2b.ProductionRunMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.ProductionStageStateMapper;
import com.stonewu.fusion.service.supervision.DecisionInboxService;
import com.stonewu.fusion.service.supervision.SupervisionException;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 模块 2B-2（运行时部分）：原生 Production Run 编排台账与 11 道标准工序状态机
 * - 强约束同一 Run 跨工序与返修串行复用唯一评审会话锁 reviewerSessionId，非法更换直接拦截 REVIEWER_SESSION_MISMATCH；
 * - 强约束单道工序修订轮次 revisionRound (0..5)，第 5 次修订仍未过审自动挂起并升级 DecisionInboxService 等人类裁定；
 * - 全部状态流转通过 InnoDB 行锁防并发竞态，并在同一事务内写入 Event Outbox。
 */
@Service
@RequiredArgsConstructor
public class ProductionRunRuntimeService {
    public static final int MAX_REVISION_ROUNDS = 5;
    public static final Set<String> ACTIONS = Set.of(
            "START", "SUBMIT_REVIEW", "APPROVE", "REQUEST_REVISION", "FORCE_RELEASE");

    public record StageDefinition(int order, String code, String name) {
    }

    public static final List<StageDefinition> STANDARD_STAGES = List.of(
            new StageDefinition(1, "STORY_SYNOPSIS", "故事梗概"),
            new StageDefinition(2, "EPISODE_SCRIPT", "分集剧本"),
            new StageDefinition(3, "SCENE_BREAKDOWN", "场次拆解"),
            new StageDefinition(4, "ASSET_DESIGN", "资产设定"),
            new StageDefinition(5, "ASSET_LOOKDEV", "资产定妆出图"),
            new StageDefinition(6, "STORYBOARD_PLAN", "分镜拆镜规划"),
            new StageDefinition(7, "PROMPT_ENGINEERING", "视频提示词精修"),
            new StageDefinition(8, "KEYFRAME_ANCHOR", "首尾帧锚点生成"),
            new StageDefinition(9, "VIDEO_GENERATION", "分镜视频生成"),
            new StageDefinition(10, "ROUGH_CUT_TIMELINE", "粗剪与音画对齐"),
            new StageDefinition(11, "FINAL_REVIEW_DELIVERY", "终审定稿交付"));

    private final RunEpochService epochs;
    private final ChargeLedgerService charges;
    private final ProductionRunMapper runMapper;
    private final ProductionStageStateMapper stageMapper;
    private final DecisionInboxService decisionInboxService;
    private final Phase2bOwnershipValidator ownershipValidator;
    private final ReactiveEventOutboxService eventOutboxService;

    public record CreateOrGetRunRequest(
            String runCode,
            String episodeRange,
            String directorAgentId,
            String reviewerSessionId,
            Boolean draft) {
        public CreateOrGetRunRequest(String code, String range, String director, String reviewer) {
            this(code, range, director, reviewer, false);
        }
    }

    public record BindReviewerRequest(
            String reviewerSessionId,
            boolean forceRebind,
            String reason) {
    }

    public record AdvanceStageRequest(
            String stageCode,
            String action,
            String reviewerSessionId,
            String note, Long runEpoch) {
        public AdvanceStageRequest(String stage, String action, String reviewer, String note) {
            this(stage, action, reviewer, note, null);
        }
    }

    public record StageStateView(
            Long id,
            int stageOrder,
            String stageCode,
            String stageName,
            String status,
            int revisionRound,
            int maxRevisionRounds,
            String lastReviewerSessionId,
            Long lastDecisionId,
            String lastNote,
            LocalDateTime startedAt,
            LocalDateTime completedAt,
            int version) {
    }

    public record ProductionRunView(
            Long id,
            Long projectId,
            String runCode,
            String episodeRange,
            String directorAgentId,
            String reviewerSessionId,
            LocalDateTime reviewerBoundAt,
            String currentStageCode,
            String status,
            int version,
            LocalDateTime createTime,
            LocalDateTime updateTime,
            List<StageStateView> stages, long runEpoch, Long snapshotId, Long budgetPoolId) {
    }

    @Transactional(rollbackFor = Exception.class)
    public ProductionRunView createOrGetRun(Long projectId, CreateOrGetRunRequest req, Long actorId) {
        if (req == null || req.runCode() == null || req.runCode().isBlank()) {
            throw SupervisionException.invalid("生产批次编码 runCode 不能为空");
        }
        String code = req.runCode().trim();
        ProductionRunEntity existing = runMapper.selectOne(Wrappers.<ProductionRunEntity>lambdaQuery()
                .eq(ProductionRunEntity::getProjectId, projectId)
                .eq(ProductionRunEntity::getRunCode, code));
        if (existing != null) {
            return buildRunView(existing);
        }

        LocalDateTime now = LocalDateTime.now();
        String initialReviewer = (req.reviewerSessionId() == null || req.reviewerSessionId().isBlank())
                ? null
                : req.reviewerSessionId().trim();
        ProductionRunEntity created = ProductionRunEntity.builder()
                .budgetPoolId(epochs.preparePool(projectId))
                .projectId(projectId)
                .runCode(code)
                .episodeRange(req.episodeRange() == null ? "E01" : req.episodeRange().trim())
                .directorAgentId(req.directorAgentId() == null ? null : req.directorAgentId().trim())
                .reviewerSessionId(initialReviewer)
                .reviewerBoundAt(initialReviewer == null ? null : now)
                .currentStageCode(STANDARD_STAGES.getFirst().code())
                .status(Boolean.TRUE.equals(req.draft()) ? "DRAFT" : "RUNNING")
                .runEpoch(1L)
                .version(0)
                .createdBy(actorId)
                .createTime(now)
                .updateTime(now)
                .build();
        try {
            runMapper.insert(created);
        } catch (DuplicateKeyException duplicate) {
            ProductionRunEntity raced = runMapper.selectOne(Wrappers.<ProductionRunEntity>lambdaQuery()
                    .eq(ProductionRunEntity::getProjectId, projectId)
                    .eq(ProductionRunEntity::getRunCode, code));
            if (raced != null) {
                return buildRunView(raced);
            }
            throw duplicate;
        }

        boolean start = !Boolean.TRUE.equals(req.draft());
        for (StageDefinition def : STANDARD_STAGES) {
            stageMapper.insert(ProductionStageStateEntity.builder()
                    .runId(created.getId())
                    .projectId(projectId)
                    .stageOrder(def.order())
                    .stageCode(def.code())
                    .stageName(def.name())
                    .status(start && def.order() == 1 ? "IN_PROGRESS" : "PENDING")
                    .revisionRound(0)
                    .maxRevisionRounds(MAX_REVISION_ROUNDS)
                    .startedAt(start && def.order() == 1 ? now : null)
                    .version(0)
                    .updateTime(now)
                    .build());
        }

        epochs.freeze(created, null);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("runId", created.getId());
        payload.put("runCode", created.getRunCode());
        payload.put("stageCode", created.getCurrentStageCode());
        payload.put("status", created.getStatus());
        payload.put("reviewerSessionId", created.getReviewerSessionId());
        eventOutboxService.publishEvent(projectId, created.getId(), Phase2bEventTypes.RUN_STAGE_UPDATED,
                "productionRun", created.getId(), payload);

        return buildRunView(created);
    }

    /**
     * 绑定唯一复用评审会话锁：
     * 一旦绑定后，非管理员显式 forceRebind 时若传入不同 reviewerSessionId，直接拦截 REVIEWER_SESSION_MISMATCH。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public ProductionRunView bindReviewer(Long projectId, Long runId, BindReviewerRequest req,
                                          boolean humanOverrideAllowed) {
        if (req == null || req.reviewerSessionId() == null || req.reviewerSessionId().isBlank()) {
            throw SupervisionException.invalid("评审会话标识 reviewerSessionId 不能为空");
        }
        charges.lockDispatch();
        epochs.preparePool(projectId);
        ProductionRunEntity run = runMapper.selectByIdForUpdate(runId);
        if (run == null) {
            throw SupervisionException.notFound("Production Run 不存在");
        }
        ownershipValidator.requireProjectMatch(projectId, run.getProjectId(), "Production Run", runId);

        String requestedSession = req.reviewerSessionId().trim();
        String existingSession = run.getReviewerSessionId();
        if (existingSession != null && !existingSession.isBlank() && !existingSession.equals(requestedSession)) {
            if (!req.forceRebind() || !humanOverrideAllowed) {
                throw new SupervisionException(409, "REVIEWER_SESSION_MISMATCH",
                        "当前 Production Run 已锁定唯一评审会话，禁止非法更换评审会话",
                        Map.of("runId", String.valueOf(runId),
                                "lockedReviewerSessionId", existingSession,
                                "attemptedReviewerSessionId", requestedSession));
            }
        }
        LocalDateTime now = LocalDateTime.now();
        run.setReviewerSessionId(requestedSession);
        run.setReviewerBoundAt(now);
        run.setVersion((run.getVersion() == null ? 0 : run.getVersion()) + 1);
        run.setUpdateTime(now);
        epochs.freeze(run, null);
        return buildRunView(run);
    }

    /**
     * 推进 11 道标准工序状态机与修订轮次：
     * - 送审与评审动作强制校验 reviewerSessionId 一致性（REVIEWER_SESSION_MISMATCH）；
     * - REQUEST_REVISION 时递增 revisionRound，达到 5 次仍未过关自动挂起 Run 并向 DecisionInboxService 提交升级单。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class, noRollbackFor = RunEpochService.Held.class)
    public ProductionRunView advanceStage(Long projectId, Long runId, AdvanceStageRequest req,
                                          Long actorId, boolean humanAction) {
        if (req == null || req.stageCode() == null || req.stageCode().isBlank()) {
            throw SupervisionException.invalid("工序编码 stageCode 不能为空");
        }
        String action = req.action() == null ? "" : req.action().trim().toUpperCase();
        if (!ACTIONS.contains(action)) {
            throw SupervisionException.invalid("不支持的工序推进动作: " + req.action());
        }

        String stageCode = req.stageCode().trim().toUpperCase();
        if ("FORCE_RELEASE".equals(action) || "APPROVE".equals(action)
                && STANDARD_STAGES.getLast().code().equals(stageCode)) {
            charges.lockForRelease(projectId);
        }
        charges.lockDispatch();
        epochs.preparePool(projectId);
        ProductionRunEntity run = runMapper.selectByIdForUpdate(runId);
        if (run == null) {
            throw SupervisionException.notFound("Production Run 不存在");
        }
        ownershipValidator.requireProjectMatch(projectId, run.getProjectId(), "Production Run", runId);

        // 历史人工升级单只有负责人能放行，旧界面未携带代次。显式代次仍必须匹配。
        if (req.runEpoch() != null || !humanAction || !"FORCE_RELEASE".equals(action)
                || !"PAUSED_ESCALATED".equals(run.getStatus())) {
            epochs.check(run, req.runEpoch());
        }
        if (Set.of("PAUSED", "COMPLETED", "DRAFT", "READY").contains(run.getStatus())) {
            throw RunEpochService.stale();
        }
        epochs.checkSchedule(run);
        ProductionStageStateEntity stage = stageMapper.selectByRunAndStageForUpdate(runId, stageCode);
        if (stage == null) {
            throw SupervisionException.invalid("工序编码不属于标准 11 道工序: " + stageCode);
        }

        // 唯一评审会话锁校验
        String providedReviewer = (req.reviewerSessionId() == null || req.reviewerSessionId().isBlank())
                ? null
                : req.reviewerSessionId().trim();
        if (providedReviewer != null) {
            if (run.getReviewerSessionId() == null || run.getReviewerSessionId().isBlank()) {
                run.setReviewerSessionId(providedReviewer);
                run.setReviewerBoundAt(LocalDateTime.now());
            } else if (!run.getReviewerSessionId().equals(providedReviewer)) {
                throw new SupervisionException(409, "REVIEWER_SESSION_MISMATCH",
                        "检测到非法更换评审会话，同一 Run 跨工序与返修必须串行复用唯一评审会话",
                        Map.of("runId", String.valueOf(runId),
                                "stageCode", stageCode,
                                "lockedReviewerSessionId", run.getReviewerSessionId(),
                                "attemptedReviewerSessionId", providedReviewer));
            }
        } else if (("SUBMIT_REVIEW".equals(action) || "REQUEST_REVISION".equals(action) || "APPROVE".equals(action))
                && (run.getReviewerSessionId() == null || run.getReviewerSessionId().isBlank())) {
            throw SupervisionException.invalid("送审或裁定前必须先绑定唯一评审会话 reviewerSessionId");
        }

        if ("PAUSED_ESCALATED".equals(run.getStatus()) && !"FORCE_RELEASE".equals(action)) {
            throw new SupervisionException(409, "RUN_ESCALATED_PAUSED",
                    "当前 Production Run 已因连续修订超限挂起，等待人类裁定放行",
                    Map.of("runId", String.valueOf(runId), "stageCode", stageCode));
        }

        LocalDateTime now = LocalDateTime.now();
        String eventType = Phase2bEventTypes.RUN_STAGE_UPDATED;
        Long escalatedDecisionId = null;

        switch (action) {
            case "START" -> {
                stage.setStatus("IN_PROGRESS");
                if (stage.getStartedAt() == null) {
                    stage.setStartedAt(now);
                }
                run.setCurrentStageCode(stageCode);
                run.setStatus("RUNNING");
            }
            case "SUBMIT_REVIEW" -> {
                stage.setStatus("IN_REVIEW");
                run.setStatus("PENDING_REVIEW");
                if (stage.getStartedAt() == null) {
                    stage.setStartedAt(now);
                }
                stage.setLastReviewerSessionId(run.getReviewerSessionId());
                run.setCurrentStageCode(stageCode);
                eventType = Phase2bEventTypes.REVIEW_REQUESTED;
            }
            case "REQUEST_REVISION" -> {
                int currentRound = stage.getRevisionRound() == null ? 0 : stage.getRevisionRound();
                int maxRounds = stage.getMaxRevisionRounds() == null ? MAX_REVISION_ROUNDS : stage.getMaxRevisionRounds();
                int nextRound = currentRound + 1;
                stage.setLastReviewerSessionId(run.getReviewerSessionId());
                if (nextRound >= maxRounds) {
                    stage.setRevisionRound(maxRounds);
                    stage.setStatus("ESCALATED");
                    run.setRunEpoch(RunEpochService.epoch(run) + 1);
                    run.setStatus("PAUSED_ESCALATED");
                    DecisionInboxService.DecisionView decision = decisionInboxService.submit(
                            projectId,
                            new DecisionInboxService.SubmitDecisionRequest(
                                    "EXCEPTION_ESCALATION",
                                    "REWORK_LIMIT",
                                    "工序修订达上限升级：" + run.getRunCode() + " / " + stage.getStageName(),
                                    "工序 " + stage.getStageName() + "（" + stageCode + "）已完成第 " + nextRound
                                            + " 轮修订仍未通过评审，已自动挂起等待人类决策放行或重定方向。备注："
                                            + (req.note() == null ? "" : req.note().trim()),
                                    null,
                                    null,
                                    null,
                                    Map.of("runId", run.getId(),
                                            "runCode", run.getRunCode(),
                                            "stageCode", stageCode,
                                            "revisionRound", nextRound,
                                            "reviewerSessionId", run.getReviewerSessionId()),
                                    "PRODUCTION_RUN_RUNTIME",
                                    null,
                                    false),
                            actorId);
                    escalatedDecisionId = decision.id();
                    stage.setLastDecisionId(escalatedDecisionId);
                } else {
                    run.setStatus("RUNNING");
                    stage.setRevisionRound(nextRound);
                    stage.setStatus("IN_PROGRESS");
                }
            }
            case "APPROVE", "FORCE_RELEASE" -> {
                if ("FORCE_RELEASE".equals(action) && !humanAction) {
                    throw new SupervisionException(403, "ACCESS_DENIED",
                            "仅人类项目负责人可执行超限升级后的强制放行", Map.of("runId", String.valueOf(runId)));
                }
                stage.setStatus("APPROVED");
                stage.setCompletedAt(now);
                stage.setLastReviewerSessionId(run.getReviewerSessionId());
                if (stage.getStageOrder() >= STANDARD_STAGES.size()) {
                    run.setStatus("COMPLETED");
                    run.setCurrentStageCode(stageCode);
                } else {
                    StageDefinition nextDef = STANDARD_STAGES.get(stage.getStageOrder());
                    run.setStatus("RUNNING");
                    run.setCurrentStageCode(nextDef.code());
                    ProductionStageStateEntity nextStage = stageMapper.selectByRunAndStageForUpdate(
                            runId, nextDef.code());
                    if (nextStage != null && "PENDING".equals(nextStage.getStatus())) {
                        nextStage.setStatus("IN_PROGRESS");
                        nextStage.setStartedAt(now);
                        nextStage.setVersion((nextStage.getVersion() == null ? 0 : nextStage.getVersion()) + 1);
                        nextStage.setUpdateTime(now);
                        stageMapper.updateById(nextStage);
                    }
                }
                if ("FORCE_RELEASE".equals(action)) {
                    eventType = Phase2bEventTypes.DECISION_RESOLVED;
                }
            }
            default -> throw SupervisionException.invalid("不支持的工序动作: " + action);
        }

        stage.setLastNote(req.note());
        stage.setVersion((stage.getVersion() == null ? 0 : stage.getVersion()) + 1);
        stage.setUpdateTime(now);
        stageMapper.updateById(stage);

        run.setVersion((run.getVersion() == null ? 0 : run.getVersion()) + 1);
        run.setUpdateTime(now);
        epochs.freeze(run, null);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("runId", run.getId());
        payload.put("runCode", run.getRunCode());
        payload.put("stageCode", stageCode);
        payload.put("stageName", stage.getStageName());
        payload.put("action", action);
        payload.put("stageStatus", stage.getStatus());
        payload.put("revisionRound", stage.getRevisionRound());
        payload.put("runStatus", run.getStatus());
        payload.put("currentStageCode", run.getCurrentStageCode());
        payload.put("reviewerSessionId", run.getReviewerSessionId());
        if (escalatedDecisionId != null) {
            payload.put("escalatedDecisionId", escalatedDecisionId);
        }
        eventOutboxService.publishEvent(projectId, run.getId(), eventType, "productionRun", run.getId(), payload);

        return buildRunView(run);
    }

    public List<ProductionRunView> listRuns(Long projectId) {
        List<ProductionRunEntity> runs = runMapper.selectList(Wrappers.<ProductionRunEntity>lambdaQuery()
                .eq(ProductionRunEntity::getProjectId, projectId)
                .orderByDesc(ProductionRunEntity::getUpdateTime)
                .orderByDesc(ProductionRunEntity::getId));
        List<ProductionRunView> views = new ArrayList<>(runs.size());
        for (ProductionRunEntity run : runs) {
            views.add(buildRunView(run));
        }
        return views;
    }

    public ProductionRunView getRun(Long projectId, Long runId) {
        ProductionRunEntity run = runMapper.selectById(runId);
        if (run == null) {
            throw SupervisionException.notFound("Production Run 不存在");
        }
        ownershipValidator.requireProjectMatch(projectId, run.getProjectId(), "Production Run", runId);
        return buildRunView(run);
    }

    private ProductionRunView buildRunView(ProductionRunEntity run) {
        List<ProductionStageStateEntity> stages = stageMapper.selectList(
                Wrappers.<ProductionStageStateEntity>lambdaQuery()
                        .eq(ProductionStageStateEntity::getRunId, run.getId())
                        .orderByAsc(ProductionStageStateEntity::getStageOrder));
        List<StageStateView> stageViews = stages.stream()
                .map(s -> new StageStateView(
                        s.getId(),
                        s.getStageOrder() == null ? 0 : s.getStageOrder(),
                        s.getStageCode(),
                        s.getStageName(),
                        s.getStatus(),
                        s.getRevisionRound() == null ? 0 : s.getRevisionRound(),
                        s.getMaxRevisionRounds() == null ? MAX_REVISION_ROUNDS : s.getMaxRevisionRounds(),
                        s.getLastReviewerSessionId(),
                        s.getLastDecisionId(),
                        s.getLastNote(),
                        s.getStartedAt(),
                        s.getCompletedAt(),
                        s.getVersion() == null ? 0 : s.getVersion()))
                .toList();
        return new ProductionRunView(
                run.getId(),
                run.getProjectId(),
                run.getRunCode(),
                run.getEpisodeRange(),
                run.getDirectorAgentId(),
                run.getReviewerSessionId(),
                run.getReviewerBoundAt(),
                run.getCurrentStageCode(),
                run.getStatus(),
                run.getVersion() == null ? 0 : run.getVersion(),
                run.getCreateTime(),
                run.getUpdateTime(),
                stageViews, RunEpochService.epoch(run), run.getSnapshotId(), run.getBudgetPoolId());
    }
}

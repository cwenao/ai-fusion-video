package com.stonewu.fusion.service.mcp;

import com.stonewu.fusion.mapper.supervision.TargetLeaseMapper;
import com.stonewu.fusion.service.supervision.kernel.EpisodeBudgets;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.entity.supervision.kernel.AgentHandover;
import com.stonewu.fusion.entity.supervision.kernel.GenerationSnapshotProjection;
import com.stonewu.fusion.entity.supervision.phase4b.AgentWorkbenchSessionEntity;
import com.stonewu.fusion.mapper.generation.AudioTaskMapper;
import com.stonewu.fusion.mapper.supervision.ProjectBudgetMapper;
import com.stonewu.fusion.mapper.supervision.kernel.AgentHandoverMapper;
import com.stonewu.fusion.mapper.supervision.kernel.GenerationSnapshotProjectionMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.ProductionRunMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.SeasonEpisodeDagNodeMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.AgentWorkbenchSessionMapper;
import com.stonewu.fusion.repository.ai.AgentRunRepository;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.generation.ProjectGenerationScope;
import com.stonewu.fusion.service.generation.ProjectMediaPipeline;
import com.stonewu.fusion.service.generation.job.GenerationJobRepository;
import com.stonewu.fusion.service.mcp.McpProjectCredentials.ProjectGrant;
import com.stonewu.fusion.service.supervision.OverrideRedaction;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.kernel.RunEpochService;

import lombok.RequiredArgsConstructor;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import static com.stonewu.fusion.service.mcp.McpProjectValues.id;

@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.project-mcp.enabled", havingValue = "true")
class McpHandoverService {
    private static final Map<String, String> STAGES = Map.of("SCRIPT", "SCRIPT", "STORYBOARD", "SHOT_PLAN",
            "ART", "ASSET_ANCHOR", "QC", "SURGICAL_REPAIR", "EDIT", "MASTER_RELEASE",
            "PRODUCER", "VIDEO_SUBMIT", "PROMPTER", "VIDEO_PROMPT");
    private final AgentHandoverMapper tickets;
    private final ChargeLedgerService charges;
    private final RunEpochService epochs;
    private final ProductionRunMapper runs;
    private final AgentRunRepository agents;
    private final AudioTaskMapper audio;
    private final GenerationJobRepository jobs;
    private final ProjectBudgetMapper budgets;
    private final EpisodeBudgets wallets;
    private final TargetLeaseMapper clock;
    private final SeasonEpisodeDagNodeMapper nodes;
    private final AgentWorkbenchSessionMapper workbenches;
    private final GenerationSnapshotProjectionMapper snapshots;
    private final CanvasJson json;

    @Scheduled(fixedDelay = 60000)
    public void expire() {
        tickets.update(Wrappers.<AgentHandover>lambdaUpdate().in(AgentHandover::getStatus, "OPEN", "ACCEPTED")
                .le(AgentHandover::getExpiresAt, clock.databaseTime()).set(AgentHandover::getStatus, "EXPIRED"));
    }

    // 角色来自服务端工作台，并且必须覆盖交接的实际目标。请求中的 role 不能授予权限。
    private boolean role(ProjectGrant grant, String role, String task, Long run) {
        var live = workbenches.handoverIds(grant.projectId(), grant.principal().key());
        if (live.isEmpty()) {
            return false;
        }
        var sessions = workbenches.selectList(Wrappers.<AgentWorkbenchSessionEntity>lambdaQuery()
                .eq(AgentWorkbenchSessionEntity::getProjectId, grant.projectId())
                .eq(AgentWorkbenchSessionEntity::getPrincipalKey, grant.principal().key())
                .in(AgentWorkbenchSessionEntity::getId, live)
                .eq(AgentWorkbenchSessionEntity::getStageCode, STAGES.get(role))
                .and(q -> q.isNull(AgentWorkbenchSessionEntity::getRunId).or()
                        .eq(AgentWorkbenchSessionEntity::getRunId, run)));
        if (sessions.isEmpty()) {
            return false;
        }
        var targets = sessions.stream().map(AgentWorkbenchSessionEntity::getScopeTargetKey).toList();
        if (task.matches(ProjectGenerationScope.RUN_ID_PATTERN)) {
            var agent = agents.findRun(task);
            if (agent == null || !Objects.equals(agent.getProjectId(), grant.projectId())) {
                return false;
            }
            var scope = ProjectGenerationScope.fromRun(agent, json);
            String kind = scope.pipeline() == ProjectMediaPipeline.ASSET ? "ASSET_ITEM:" : "SHOT:";
            return scope.targetIds().stream().allMatch(id -> targets.contains(kind + id));
        }
        return snapshots.selectList(Wrappers.<GenerationSnapshotProjection>lambdaQuery()
                .eq(GenerationSnapshotProjection::getProjectId, grant.projectId())
                .eq(GenerationSnapshotProjection::getJobId, task)
                .eq(GenerationSnapshotProjection::getProductionRunId, run)
                .eq(GenerationSnapshotProjection::getStage, "GENERATION")).stream()
                .anyMatch(row -> targets.contains(row.getTargetKind() + ":" + row.getTargetId()));
    }

    boolean delegated(ProjectGrant grant, String task, Long run, Long epoch) {
        if (run == null) {
            return false;
        }
        var production = runs.selectById(run);
        if (production == null || production.getProjectId() != grant.projectId()
                || !Objects.equals(epoch, RunEpochService.epoch(production))) {
            return false;
        }
        return tickets.selectList(Wrappers.<AgentHandover>lambdaQuery()
                .eq(AgentHandover::getProjectId, grant.projectId()).eq(AgentHandover::getTaskRef, task)
                .eq(AgentHandover::getProductionRunId, run).eq(AgentHandover::getRunEpoch, epoch)
                .eq(AgentHandover::getAcceptedByPrincipalKey, grant.principal().key())
                .eq(AgentHandover::getStatus, "ACCEPTED").gt(AgentHandover::getExpiresAt, clock.databaseTime()))
                .stream().anyMatch(ticket -> role(grant, ticket.getToRole(), ticket.getTaskRef(), ticket.getProductionRunId()));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = RunEpochService.Held.class)
    public ObjectNode execute(ProjectGrant grant, ObjectNode args) {
        charges.lockDispatch();
        String action = args.path("action").asText();
        if ("CREATE".equals(action)) {
            return create(grant, args);
        }
        var query = Wrappers.<AgentHandover>lambdaQuery().eq(AgentHandover::getProjectId, grant.projectId())
                .eq(AgentHandover::getHandoverCode, args.path("handoverCode").asText());
        var ticket = tickets.selectOne(query);
        if (ticket == null) {
            throw McpProjectFailure.denied();
        }
        if ("ACCEPT".equals(action)) {
            budgets.selectByProjectIdForUpdate(grant.projectId());
            epochs.requireOpen(epochs.lock(grant.projectId(), ticket.getProductionRunId(), ticket.getRunEpoch()));
        }
        ticket = tickets.selectOne(query.last("FOR UPDATE"));
        String caller = grant.principal().key();
        boolean owner = caller.equals(ticket.getFromPrincipalKey());
        boolean recipient = !owner && role(grant, ticket.getToRole(), ticket.getTaskRef(), ticket.getProductionRunId())
                && (ticket.getToPrincipalKey() == null || caller.equals(ticket.getToPrincipalKey()))
                && (ticket.getAcceptedByPrincipalKey() == null || caller.equals(ticket.getAcceptedByPrincipalKey()));
        var now = clock.databaseTime();
        if (!ticket.getExpiresAt().isAfter(now) && !"CANCELLED".equals(ticket.getStatus())) {
            ticket.setStatus("EXPIRED");
        }
        if ("GET".equals(action) && (owner || recipient)) {
            return json.object(ticket);
        }
        if ("CANCEL".equals(action) && owner && List.of("OPEN", "ACCEPTED").contains(ticket.getStatus())) {
            ticket.setStatus("CANCELLED");
        } else if ("ACCEPT".equals(action) && recipient && "OPEN".equals(ticket.getStatus())) {
            ticket.setStatus("ACCEPTED");
            ticket.setAcceptedByPrincipalKey(caller);
            ticket.setAcceptedAt(now);
            ticket.setReceiptDigest(json.hash(List.of(ticket.getHandoverCode(), ticket.getTaskRef(),
                    ticket.getSummaryDigest(), ticket.getEvidenceVersion(), ticket.getRunEpoch(), caller)));
        } else {
            throw McpProjectFailure.denied();
        }
        tickets.updateById(ticket);
        return json.object(ticket);
    }

    private ObjectNode create(ProjectGrant grant, ObjectNode args) {
        long project = grant.projectId();
        long run = id(args, "runId");
        long epoch = args.path("runEpoch").asLong();
        long evidence = args.path("evidenceVersion").asLong(-1);
        String task = args.path("taskRef").asText();
        String to = args.path("toRole").asText();
        String from = args.path("fromRole").asText("SUBMITTER");
        String summary = args.path("summary").asText();
        String digest = McpProjectCredentials.digest(summary);
        if (!summary.equals(OverrideRedaction.clean(summary)) || !STAGES.containsKey(to) || task.isBlank() || evidence < 0 || summary.isBlank()
                || !digest.equals(args.path("summaryDigest").asText())) {
            throw McpProjectFailure.invalid("handover", "请核对任务、角色、证据版本与交接摘要");
        }
        budgets.ensurePool(project);
        var pool = budgets.selectByProjectIdForUpdate(project);
        epochs.requireOpen(epochs.lock(project, run, epoch));
        if (!"SUBMITTER".equals(from) && (!STAGES.containsKey(from) || !role(grant, from, task, run)) || !owns(grant, task, run, epoch)) {
            throw McpProjectFailure.denied();
        }
        var ticket = new AgentHandover();
        ticket.setHandoverCode(UUID.randomUUID().toString());
        ticket.setProjectId(project);
        ticket.setFromPrincipalKey(grant.principal().key());
        ticket.setFromRole(from);
        ticket.setToPrincipalKey(args.path("toPrincipalKey").asText(null));
        ticket.setToRole(to);
        ticket.setTaskRef(task);
        ticket.setProductionRunId(run);
        ticket.setRunEpoch(epoch);
        if (args.hasNonNull("dagNodeId")) {
            var node = nodes.selectByIdForUpdate(id(args, "dagNodeId"));
            if (node == null || node.getProjectId() != project || !"RUNNING".equals(node.getStatus())
                    || !Objects.equals(node.getLinkedRunId(), run) || !Objects.equals(node.getClaimedRunEpoch(), epoch)
                    || !ticket.getFromPrincipalKey().equals(node.getClaimedPrincipalKey())
                    || !Objects.equals(node.getClaimAttempt(), args.path("attempt").asLong())
                    || !Objects.equals(node.getLeaseEpoch(), args.path("leaseEpoch").asLong())
                    || !Objects.equals(node.getClaimedLeaseToken(), args.path("leaseToken").asText())
                    || !node.getClaimExpiresAt().isAfter(clock.databaseTime())) {
                throw McpProjectFailure.denied();
            }
            ticket.setDagNodeId(node.getId());
            ticket.setLeaseEpoch(node.getLeaseEpoch());
        }
        ticket.setEvidenceVersion(evidence);
        ticket.setSummary(summary);
        ticket.setSummaryDigest(digest);
        ticket.setRemainingBudgetUnits(Math.max(0L, (long) pool.getMaxComputeUnits() - pool.getConsumedUnits() - wallets.spent(project)));
        ticket.setExpiresAt(clock.databaseTime().plusSeconds(args.path("ttlSeconds").asLong(900)));
        ticket.setStatus("OPEN");
        tickets.insert(ticket);
        return json.object(ticket);
    }

    private boolean owns(ProjectGrant grant, String task, long run, long epoch) {
        if (task.matches(ProjectGenerationScope.RUN_ID_PATTERN)) {
            var agent = agents.findRun(task);
            if (agent == null || !Objects.equals(agent.getProjectId(), grant.projectId()) || agent.getParentRunId() != null) {
                return false;
            }
            var scope = ProjectGenerationScope.fromRun(agent, json);
            return scope != null && Objects.equals(scope.productionRunId(), run) && Objects.equals(scope.runEpoch(), epoch)
                    && grant.principal().key().equals(scope.principalKey());
        }
        var entry = charges.find(task);
        if (entry == null || entry.getProjectId() != grant.projectId()
                || !Objects.equals(entry.getRunId(), run) || !Objects.equals(entry.getRunEpoch(), epoch)) {
            return false;
        }
        if ("AUDIO".equals(entry.getModality())) {
            var voice = audio.selectById(task);
            return voice != null && grant.credentialId().equals(voice.getMcpCredentialId());
        }
        return grant.credentialId().equals(jobs.get(task).input().path("mcpCredentialId").asText());
    }
}

package com.stonewu.fusion.service.supervision.season;

import com.stonewu.fusion.service.supervision.BoundedSelfHealService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.DecisionInboxEntity;
import com.stonewu.fusion.entity.supervision.EpisodeBudgetBucket;
import com.stonewu.fusion.mapper.supervision.EpisodeBudgetBucketMapper;
import com.stonewu.fusion.entity.supervision.phase3b.SeasonBatchRunEntity;
import com.stonewu.fusion.entity.supervision.phase3b.SeasonEpisodeDagNodeEntity;
import com.stonewu.fusion.mapper.supervision.DecisionInboxMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.ProductionRunMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.SeasonBatchRunMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.SeasonEpisodeDagNodeMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.ApprovalDependencyDigestService;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.kernel.RunEpochService;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
import com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService;
import com.stonewu.fusion.service.supervision.phase3b.Phase3bOwnershipHelper;
import com.stonewu.fusion.service.supervision.DecisionInboxService;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.runtime.PrincipalScope;
import org.springframework.beans.factory.ObjectProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

import static com.stonewu.fusion.service.supervision.phase3b.SeasonBatchDagAndCircuitBreakerService.*;

@Service
@RequiredArgsConstructor
public class SeasonQueue {
    private static final TypeReference<List<Long>> IDS = new TypeReference<>() {
    };
    private final SeasonBatchRunMapper batches;
    private final SeasonEpisodeDagNodeMapper nodes;
    private final ProductionRunMapper runs;
    private final EpisodeBudgetBucketMapper wallets;
    private final DecisionInboxMapper decisions;
    private final ReactiveEventOutboxService events;
    private final SeasonChanges changes;
    private final Phase3bOwnershipHelper ownership;
    private final CanvasJson json;
    private final ObjectProvider<DecisionInboxService> inbox;
    private final ChargeLedgerService charges;
    private final RunEpochService epochs;
    private final ObjectProvider<SeasonProvider> provider;

    public record Claim(SeasonBatchRunEntity batch, SeasonEpisodeDagNodeEntity node) {
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Claim claim() {
        var batch = batches.takeBatch();
        if (batch == null) {
            return null;
        }
        var run = runs.selectByIdForUpdate(batch.getProductionRunId());
        if (!"RUNNING".equals(run.getStatus())) {
            return null;
        }
        var context = json.read(batch.getIntentJson(), SeasonIntent.Context.class);
        var spent = wallets.selectList(Wrappers.<EpisodeBudgetBucket>lambdaQuery()
                .eq(EpisodeBudgetBucket::getProjectId, batch.getProjectId())
                .in(EpisodeBudgetBucket::getEpisodeNumber, context.episodeDigests().keySet()))
                .stream().mapToLong(EpisodeBudgetBucket::getConsumedUnits).sum();
        if (spent != batch.getConsumedUnits()) {
            batch.setConsumedUnits(Math.toIntExact(spent));
            batches.updateById(batch);
        }
        if (batch.getDeadlineEpoch() <= batches.databaseSeconds() || batch.getConsumedUnits() >= batch.getBudgetCapUnits()) {
            transition(batch, "LIMIT_REACHED");
            return null;
        }
        var candidate = nodes.takeNode(batch.getId());
        if (candidate == null) {
            return null;
        }
        if ("RUNNING".equals(candidate.getStatus()) || "STALE".equals(candidate.getStatus())) {
            emit(batch, candidate, "STALE", Map.of());
            if (candidate.getFailureCount() != null && candidate.getFailureCount() >= BoundedSelfHealService.MAX_ATTEMPTS) {
                candidate.setStatus("FAILED");
                nodes.updateById(candidate);
                emit(batch, candidate, "FAILED", Map.of("error", "LEASE_EXHAUSTED"));
                transition(batch, "FAILED");
                return null;
            }
        }
        nodes.claim(candidate.getId(), RunEpochService.epoch(run));
        var claimed = nodes.selectById(candidate.getId());
        if (!"WAITING_PROVIDER".equals(candidate.getStatus())) {
            emit(batch, claimed, "RUNNING", Map.of("fencingToken", claimed.getFencingToken()));
        }
        return new Claim(batch, claimed);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public boolean renew(Claim claim) {
        lock(claim.batch().getId());
        return nodes.heartbeat(claim.node()) == 1;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void checkpoint(Claim claim, ObjectNode progress) {
        var node = claim.node();
        lock(node.getBatchId());
        if (nodes.heartbeat(node) != 1 || nodes.update(Wrappers.<SeasonEpisodeDagNodeEntity>lambdaUpdate()
                .eq(SeasonEpisodeDagNodeEntity::getId, node.getId())
                .eq(SeasonEpisodeDagNodeEntity::getStatus, "RUNNING")
                .eq(SeasonEpisodeDagNodeEntity::getFencingToken, node.getFencingToken())
                .eq(SeasonEpisodeDagNodeEntity::getClaimedRunEpoch, node.getClaimedRunEpoch())
                .set(SeasonEpisodeDagNodeEntity::getProgressJson, json.write(progress))) != 1) {
            throw RunEpochService.stale();
        }
    }

    private SeasonBatchRunEntity lock(long batchId) {
        var batch = batches.selectByIdForUpdate(batchId);
        runs.selectByIdForUpdate(batch.getProductionRunId());
        return batch;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public boolean commit(Claim claim, SeasonChunks.Result result) {
        if (STAGE_ANIMATIC_GATE.equals(claim.node().getStageCode()) && result.complete()) {
            charges.lockDispatch();
        }
        var batch = lock(claim.batch().getId());
        var node = claim.node();
        var current = nodes.selectByIdForUpdate(node.getId());
        if (!Objects.equals(node.getFencingToken(), current.getFencingToken()) || nodes.heartbeat(node) != 1) {
            return false;
        }
        boolean failed = result.error() != null;
        boolean retry = failed && result.retryable() && node.getFailureCount() < BoundedSelfHealService.MAX_ATTEMPTS;
        boolean gate = !failed && result.complete() && Set.of(STAGE_BIBLE_LOCK, STAGE_ANIMATIC_GATE).contains(node.getStageCode());
        var progress = result.progress();
        var evidence = new LinkedHashMap<String, Object>();
        String state;
        Long decisionId = null;
        if (failed) {
            state = "FAILED";
            evidence.put("error", result.error());
            evidence.put("retryable", retry);
            evidence.put("shotId", result.shotId());
        } else if (progress.has("pending")) {
            state = "WAITING_PROVIDER";
        } else if (!result.complete()) {
            state = "READY";
            evidence.put("offset", progress.required("offset").intValue());
        } else {
            String digest = json.hash(progress.required("artifacts"));
            if (progress.get("artifacts").isEmpty()) {
                throw SupervisionException.invalid("请核验镜头产物");
            }
            evidence.put("artifactDigest", digest);
            var advisories = progress.required("artifacts").findValuesAsText("advisory");
            if (!advisories.isEmpty()) {
                evidence.put("advisories", advisories);
            }
            if (gate) {
                state = "WAITING_HUMAN";
                decisionId = review(batch, node, progress, evidence);
            } else {
                state = "SUCCEEDED";
            }
        }
        boolean awaiting = "WAITING_PROVIDER".equals(state);
        if (nodes.finish(node, state, json.write(progress), retry || awaiting, decisionId) != 1) {
            throw RunEpochService.stale();
        }
        if (awaiting) {
            return true;
        }
        emit(batch, node, state, evidence);
        if ("SUCCEEDED".equals(state)) {
            advance(batch);
        } else if (failed && !retry) {
            transition(batch, "FAILED");
        }
        return true;
    }

    private long review(SeasonBatchRunEntity batch, SeasonEpisodeDagNodeEntity node, ObjectNode progress,
                        Map<String, Object> evidence) {
        var context = json.read(batch.getIntentJson(), SeasonIntent.Context.class);
        var proof = json.object(Map.of("node", node.getId(), "epoch", node.getClaimedRunEpoch(),
                "planHash", batch.getPlanHash(), "artifacts", progress.get("artifacts"),
                "source", source(node, context)));
        var display = json.object(Map.of("batchId", batch.getId(), "runId", batch.getProductionRunId(),
                "artifacts", progress.get("artifacts")));
        if (STAGE_ANIMATIC_GATE.equals(node.getStageCode())) {
            var group = PrincipalScope.runWith(context.principal(), null, () -> inbox.getObject().groupReviews(
                    batch.getProjectId(), batch.getProductionRunId(), node.getEpisodeId(),
                    context.principal().userId(), progress.required("review")));
            progress.put("animaticDecision", group.at("/children/1/decisionId").longValue());
            proof.set("group", group);
            display.set("group", group);
            evidence.put("group", group);
        }
        var now = LocalDateTime.now();
        var decision = DecisionInboxEntity.builder().projectId(batch.getProjectId()).decisionType("MILESTONE_LOCK")
                .category("SEASON_REVIEW").title(node.getEpisodeNumber() == 0 ? "审核季初五镜定调" : "审核第 " + node.getEpisodeNumber() + " 集有声预演")
                .status("PENDING").targetKind("SEASON_NODE").targetId(node.getId()).version(0)
                .targetVersion(Math.toIntExact(node.getFencingToken())).approvalScope("EPISODE_CUT")
                .evidenceSnapshotJson(json.write(proof)).dependencyDigest(json.hash(proof))
                .evidenceJson(json.write(display))
                .requestedBy(context.principal().userId()).requesterRole("AGENT").createTime(now).updateTime(now).build();
        decisions.insert(decision);
        evidence.put("decisionId", decision.getId().toString());
        evidence.put("targetVersion", decision.getTargetVersion());
        evidence.put("dependencyDigest", decision.getDependencyDigest());
        evidence.put("decisionVersion", 0);
        events.publishEvent(batch.getProjectId(), batch.getProductionRunId(), Phase2bEventTypes.REVIEW_REQUESTED,
                "decision", decision.getId(), evidence);
        return decision.getId();
    }

    void requireCurrentEpisode(long project, long episode, SeasonIntent.Context context) {
        var ep = ownership.findOwnedStoryboardEpisode(project, episode);
        if (ep == null) {
            throw ApprovalDependencyDigestService.stale();
        }
        verifiedShots(project, ep, context);
    }

    private List<StoryboardItem> verifiedShots(long project, StoryboardEpisode ep, SeasonIntent.Context context) {
        var shots = ownership.findProjectStoryboardItemsByEpisode(project, ep.getId());
        if (!json.hash(List.of(ep, shots)).equals(context.episodeDigests().get(ep.getEpisodeNumber()))) {
            throw ApprovalDependencyDigestService.stale();
        }
        return shots;
    }

    private String source(SeasonEpisodeDagNodeEntity node, SeasonIntent.Context context) {
        var source = new ArrayList<Object>();
        for (var ep : ownership.findProjectStoryboardEpisodes(node.getProjectId())) {
            if (node.getEpisodeNumber() == 0 || ep.getId().equals(node.getEpisodeId())) {
                source.add(verifiedShots(node.getProjectId(), ep, context));
            }
        }
        return json.hash(source);
    }

    // 在决策行加锁之前按批次、运行、节点顺序取得锁。外部回调与站内命令走相同入口。
    public void lockReview(DecisionInboxEntity row) {
        var node = nodes.selectById(row.getTargetId());
        if (node == null || !node.getProjectId().equals(row.getProjectId())) {
            throw ApprovalDependencyDigestService.stale();
        }
        lock(node.getBatchId());
        nodes.selectBatchNodesForUpdate(node.getBatchId());
        if (STAGE_ANIMATIC_GATE.equals(node.getStageCode()) && "PENDING".equals(row.getStatus())) {
            provider.getObject().lockRoutes(row.getProjectId(),
                    json.read(row.getEvidenceSnapshotJson(), JsonNode.class).required("artifacts"));
        }
    }

    public String resolve(DecisionInboxEntity row, String action) {
        var node = nodes.selectById(row.getTargetId());
        var batch = batches.selectById(node.getBatchId());
        var run = runs.selectById(batch.getProductionRunId());
        var snapshot = json.read(row.getEvidenceSnapshotJson(), JsonNode.class);
        var context = json.read(batch.getIntentJson(), SeasonIntent.Context.class);
        boolean resume = "RESUME".equals(action);
        if (!row.getId().equals(node.getDecisionId()) || !"WAITING_HUMAN".equals(node.getStatus())
                || !(resume ? "PAUSED" : "RUNNING").equals(batch.getStatus()) || !"RUNNING".equals(run.getStatus())
                || RunEpochService.epoch(run) != snapshot.get("epoch").longValue()
                || !row.getDependencyDigest().equals(json.hash(snapshot))
                || !source(node, context).equals(snapshot.get("source").asText())
                || !snapshot.get("artifacts").equals(json.read(node.getProgressJson(), JsonNode.class).get("artifacts"))) {
            throw ApprovalDependencyDigestService.stale();
        }
        switch (action) {
            case "PAUSE", "RESUME" -> {
                if (!resume) {
                    nodes.update(Wrappers.<SeasonEpisodeDagNodeEntity>lambdaUpdate()
                            .eq(SeasonEpisodeDagNodeEntity::getBatchId, batch.getId())
                            .eq(SeasonEpisodeDagNodeEntity::getStatus, "RUNNING")
                            .set(SeasonEpisodeDagNodeEntity::getStatus, "READY"));
                }
                var evidence = json.read(row.getEvidenceJson(), ObjectNode.class);
                evidence.put("paused", !resume);
                row.setEvidenceJson(json.write(evidence));
                transition(batch, resume ? "RUNNING" : "PAUSED");
                emit(batch, node, "WAITING_HUMAN", Map.of("decisionId", row.getId().toString(),
                        "decisionVersion", row.getVersion() + 1, "targetVersion", row.getTargetVersion(),
                        "dependencyDigest", row.getDependencyDigest()));
                return "PENDING";
            }
            case "APPROVE_AND_LOCK", "REJECT_WITH_INSTRUCTIONS" -> {
                boolean approved = "APPROVE_AND_LOCK".equals(action);
                node.setStatus(approved ? "SUCCEEDED" : "REJECTED");
                nodes.updateById(node);
                emit(batch, node, node.getStatus(), Map.of("decisionId", row.getId().toString()));
                if (approved) {
                    if (STAGE_ANIMATIC_GATE.equals(node.getStageCode())) {
                        // 初始运行早于分档。保留历史版本，合审与新的路由快照在同一事务生效。
                        run.setVersion(Math.incrementExact(run.getVersion()));
                        run.setUpdateTime(LocalDateTime.now());
                        epochs.freeze(run, null);
                    }
                    advance(batch);
                } else {
                    transition(batch, "REJECTED");
                }
                return approved ? "APPROVED_LOCKED" : "REJECTED";
            }
            default -> throw SupervisionException.invalid("请选择审核动作");
        }
    }

    private void advance(SeasonBatchRunEntity batch) {
        var graph = nodes.selectBatchNodesForUpdate(batch.getId());
        Set<Long> done = new HashSet<>();
        for (var n : graph) {
            if ("SUCCEEDED".equals(n.getStatus())) {
                done.add(n.getId());
            }
        }
        if (done.size() == graph.size()) {
            transition(batch, "COMPLETED");
            return;
        }
        for (var n : graph) {
            if ("PENDING".equals(n.getStatus()) && done.containsAll(json.read(n.getDependsOnNodeIdsJson(), IDS))) {
                n.setStatus("READY");
                nodes.updateById(n);
                emit(batch, n, "READY", Map.of());
            }
        }
    }

    private void transition(SeasonBatchRunEntity batch, String state) {
        batch.setStatus(state);
        batch.setVersion(batch.getVersion() + 1);
        batches.updateById(batch);
        changes.emit(batch, Map.of("status", state, "runId", batch.getProductionRunId().toString()));
    }

    private void emit(SeasonBatchRunEntity batch, SeasonEpisodeDagNodeEntity node, String state, Map<String, Object> details) {
        var payload = new LinkedHashMap<>(details);
        payload.put("nodeId", node.getId().toString());
        payload.put("episode", node.getEpisodeNumber());
        payload.put("stage", node.getStageCode());
        payload.put("status", state);
        changes.emit(batch, payload);
    }
}

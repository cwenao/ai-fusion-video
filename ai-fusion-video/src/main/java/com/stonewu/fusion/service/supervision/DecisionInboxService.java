package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.mapper.supervision.phase2a.TimelineManifestMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.TableReadSessionMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.ProductionRunMapper;
import com.stonewu.fusion.service.supervision.phase4a.VocalProsodyAndAcousticService;
import com.stonewu.fusion.service.supervision.phase4a.Phase4aOwnershipHelper;
import com.stonewu.fusion.service.system.UserService;
import com.stonewu.fusion.security.SecurityUtils;
import com.stonewu.fusion.service.supervision.season.SeasonQueue;
import com.stonewu.fusion.service.canvas.model.CanvasErrorCode;
import com.stonewu.fusion.service.canvas.model.CanvasException;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.service.supervision.runtime.PrincipalScope;
import org.springframework.beans.factory.ObjectProvider;
import com.stonewu.fusion.entity.supervision.director.RepresentativeTrial;
import com.stonewu.fusion.mapper.supervision.director.RepresentativeTrialMapper;
import com.stonewu.fusion.service.supervision.phase2b.VariantTournamentService;
import org.springframework.context.annotation.Lazy;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.entity.supervision.DecisionInboxEntity;
import com.stonewu.fusion.entity.supervision.OverrideAuthorizationEntity;
import com.stonewu.fusion.entity.supervision.phase2b.BudgetPoolAllocationEntity;
import com.stonewu.fusion.mapper.supervision.DecisionInboxMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.BudgetPoolAllocationMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
import com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService;
import com.stonewu.fusion.service.supervision.TargetGovernanceService.TargetKey;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.beans.factory.annotation.Autowired;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Map;
import java.util.Set;

/**
 * 能力三：面向人类的“里程碑与例外决策台”（Decision Inbox Cockpit）
 */
@Service
public class DecisionInboxService {
    @Autowired
    private HealthReviewBoundary health;

    @Autowired
    private ObjectProvider<DeliverySnapshotService> delivery;
    @Autowired
    private ObjectProvider<SeasonQueue> seasons;

    @Autowired
    private ApprovalDependencyDigestService dependencies;
    @Autowired
    private TimelineManifestMapper manifests;
    @Autowired
    private TableReadSessionMapper tableReads;
    @Autowired
    private ProductionRunMapper reviewRuns;
    @Autowired
    private Phase4aOwnershipHelper reviewOwnership;
    @Autowired
    private ChargeLedgerService charges;
    @Autowired
    private ObjectProvider<VocalProsodyAndAcousticService> vocals;
    @Autowired
    private ObjectProvider<UserService> users;

    public static final Set<String> DECISION_TYPES = Set.of("MILESTONE_LOCK", "EXCEPTION_ESCALATION");
    public static final Set<String> CATEGORIES = Set.of(
            "SYNOPSIS", "EPISODE_SCRIPT", "ASSET_LOOKDEV", "EPISODE_CUT",
            // === BEGIN PHASE 2A ===
            "ANIMATIC_PRE_VIZ",
            // === END PHASE 2A ===
            "REWORK_LIMIT", "LOCKED_OVERRIDE", "BUDGET_EXCEEDED");
    @Autowired
    @Lazy
    private VariantTournamentService tournaments;
    @Autowired
    private RepresentativeTrialMapper trials;

    public static final Set<String> ACTIONS = Set.of("FREEZEDELIVERY", "APPROVE_SCHEDULE", "SELECT_WINNER",
            "APPROVE_AND_LOCK", "REJECT_WITH_INSTRUCTIONS", "GRANT_OVERRIDE", "UNLOCK", "APPROVE_BUDGET_TOPUP");
    private static final TypeReference<List<Long>> LONG_LIST = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final DecisionInboxMapper decisionMapper;
    private final TargetGovernanceService governanceService;
    private final DeterministicGateService gateService;
    private final MediaPrecheckService precheckService;
    private final AestheticMemoryService aestheticMemoryService;
    private final BudgetObservabilityService budgetService;
    private final CanvasJson json;
    private final ReactiveEventOutboxService eventOutboxService;
    private final BudgetPoolAllocationMapper budgetPoolMapper;

    @Autowired
    public DecisionInboxService(
            DecisionInboxMapper decisionMapper,
            TargetGovernanceService governanceService,
            DeterministicGateService gateService,
            MediaPrecheckService precheckService,
            AestheticMemoryService aestheticMemoryService,
            BudgetObservabilityService budgetService,
            CanvasJson json,
            ObjectProvider<ReactiveEventOutboxService> eventOutboxProvider,
            ObjectProvider<BudgetPoolAllocationMapper> budgetPoolMapperProvider) {
        this.decisionMapper = decisionMapper;
        this.governanceService = governanceService;
        this.gateService = gateService;
        this.precheckService = precheckService;
        this.aestheticMemoryService = aestheticMemoryService;
        this.budgetService = budgetService;
        this.json = json;
        this.eventOutboxService = eventOutboxProvider == null ? null : eventOutboxProvider.getIfAvailable();
        this.budgetPoolMapper = budgetPoolMapperProvider == null ? null : budgetPoolMapperProvider.getIfAvailable();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public DecisionView requestFreeze(long project, long episode, Long run, long actor) {
        charges.lockDispatch();
        var proof = delivery.getObject().previewFreeze(project, episode, run);
        var now = LocalDateTime.now();
        var evidence = new LinkedHashMap<String, Object>();
        evidence.put("episodeId", episode);
        evidence.put("runId", run);
        var row = DecisionInboxEntity.builder().projectId(project).decisionType("MILESTONE_LOCK")
                .category("FREEZE_DELIVERY").title("冻结交付版本").status("PENDING")
                .targetKind(TargetKinds.STORYBOARD_EPISODE).targetId(episode)
                .targetVersion(proof.targetVersion()).dependencyDigest(proof.dependencyDigest())
                .approvalScope(proof.scope().name()).evidenceJson(json.write(evidence))
                .requestedBy(actor).requesterRole(PrincipalScope.current() == null ? "USER" : "AGENT")
                .version(0).createTime(now).updateTime(now).build();
        var pending = pendingMilestones(row);
        if (!pending.isEmpty() && proof.matches(pending.getLast().getTargetVersion(), pending.getLast().getDependencyDigest())) {
            var current = pending.getLast();
            cancelOlder(pending.subList(0, pending.size() - 1), current);
            return toView(current);
        }
        decisionMapper.insert(row);
        cancelOlder(pending, row);
        return toView(row);
    }

    private void requireProof(DecisionInboxEntity row, DecideRequest request) {
        if (row.getTargetVersion() == null || row.getDependencyDigest() == null) {
            throw ApprovalDependencyDigestService.stale();
        }
        var proof = new ApprovalDependencyDigestService.Evidence(ApprovalScope.valueOf(row.getApprovalScope()),
                row.getTargetVersion(), row.getDependencyDigest(), null);
        proof.require(request.targetVersion(), request.dependencyDigest());
        if (!row.getVersion().equals(request.expectedVersion())) {
            throw new SupervisionException(409, "APPROVAL_EVIDENCE_STALE", "决策版本已变化，请刷新",
                    Map.of("currentVersion", row.getVersion(), "currentDigest", row.getDependencyDigest()));
        }
    }

    public record SubmitDecisionRequest(
            String decisionType,
            String category,
            String title,
            String summary,
            String targetKind,
            Long targetId,
            List<Long> targetIds,
            Map<String, Object> evidence,
            String requesterRole,
            Integer requestedBudgetUnits,
            boolean enforceGateCheck) {
    }

    public record DecideRequest(
            String action,
            String note,
            List<String> defectTags,
            String grantMode,
            Integer overrideTtlMinutes,
            Integer approvedBudgetUnits,
            Integer expectedVersion,
            String allowedAction, Long winnerCandidateId, Integer targetVersion, String dependencyDigest) {
        public DecideRequest(String action, String note, List<String> tags, String mode,
                             Integer ttl, Integer units, Integer version, String allowedAction, Long winner) {
            this(action, note, tags, mode, ttl, units, version, allowedAction, winner, null, null);
        }

        public DecideRequest(String action, String note, List<String> tags, String mode,
                             Integer ttl, Integer units, Integer version) {
            this(action, note, tags, mode, ttl, units, version, null, null);
        }
    }

    public record DecisionView(
            Long id,
            Long projectId,
            String decisionType,
            String category,
            String title,
            String summary,
            String status,
            String targetKind,
            Long targetId,
            List<Long> targetIds,
            Map<String, Object> evidence,
            Long requestedBy,
            String requesterRole,
            Integer requestedBudgetUnits,
            String decisionAction,
            String decisionNote,
            Long decidedBy,
            LocalDateTime decidedAt,
            String overrideGrantId,
            Map<String, String> overrideGrantIdsByTarget,
            int version,
            LocalDateTime createTime,
            LocalDateTime updateTime) {
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public DecisionView submit(Long projectId, SubmitDecisionRequest req, Long actorId) {
        charges.lockDispatch();
        return submit(projectId, req, actorId, null);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public DecisionView requestReview(long project, long runId, boolean audio, long objectId, int version, long actor) {
        charges.lockDispatch();
        var run = reviewRuns.selectByIdForUpdate(runId);
        if (run == null || run.getProjectId() != project) {
            throw SupervisionException.notFound("生产批次不存在");
        }
        var manifest = audio ? null : manifests.selectForUpdateById(project, objectId);
        if (!audio && (manifest == null || manifest.getAnimaticMediaId() == null)) {
            throw SupervisionException.invalid("请先渲染预演");
        }
        boolean scene = !audio && manifest.getSceneId() != null;
        String kind = audio ? reviewOwnership.requireOwnedEpisodeAndResolveTargetKind(project, objectId)
                : scene ? TargetKinds.STORYBOARD_SCENE : TargetKinds.STORYBOARD_EPISODE;
        long target = audio ? objectId : scene ? manifest.getSceneId() : manifest.getEpisodeId();
        reviewOwnership.requireControlledWriteAllowed(project, kind, target, false, false, null, null, false);
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("runId", runId);
        if (!audio) {
            evidence.put("manifestId", objectId);
            evidence.put("animaticMediaId", manifest.getAnimaticMediaId());
        }
        var request = new SubmitDecisionRequest("MILESTONE_LOCK", audio ? "TABLE_READ" : "ANIMATIC_PRE_VIZ",
                audio ? "请确认听审节奏" : "请审阅预演并锁稿", null, kind, target, List.of(target), evidence,
                "AGENT", null, false);
        var result = submit(project, request, actor, runId);
        int current = (Integer) result.evidence().get("targetVersion");
        if (current != version) {
            throw SupervisionException.versionConflict(request.category(), objectId, version, current);
        }
        if (!audio) {
            manifest.setAnimaticDecisionId(result.id());
            manifest.setAnimaticApproved(0);
            manifests.updateById(manifest);
        }
        return result;
    }

    private DecisionView submit(Long projectId, SubmitDecisionRequest req, Long actorId, Long reviewRun) {
        String type = req.decisionType() == null ? "" : req.decisionType().trim().toUpperCase();
        if (!DECISION_TYPES.contains(type)) {
            throw SupervisionException.invalid("不支持的决策事项类型: " + req.decisionType());
        }
        String category = req.category() == null ? "" : req.category().trim().toUpperCase();
        if (!CATEGORIES.contains(category) && !(reviewRun != null && "TABLE_READ".equals(category))) {
            throw SupervisionException.invalid("不支持的决策细类: " + req.category());
        }
        if (req.title() == null || req.title().isBlank()) {
            throw SupervisionException.invalid("决策事项标题不能为空");
        }
        String normalizedKind = (req.targetKind() == null || req.targetKind().isBlank())
                ? null
                : TargetKinds.normalize(req.targetKind());

        if (req.enforceGateCheck() && "MILESTONE_LOCK".equals(type)) {
            gateService.enforceOrThrow(projectId, null, "EPISODE_CUT".equals(category));
        }

        Map<String, Object> enrichedEvidence = new LinkedHashMap<>();
        if (req.evidence() != null) {
            enrichedEvidence.putAll(req.evidence());
        }
        if (normalizedKind != null && req.targetId() != null) {
            MediaPrecheckService.PrecheckReport precheck = precheckService.getLatest(
                    projectId, normalizedKind, req.targetId());
            if (precheck != null) {
                enrichedEvidence.putIfAbsent("latestPrecheck", precheck);
            }
            TargetGovernanceService.GovernanceSnapshot gov = governanceService.getSnapshot(
                    projectId, normalizedKind, req.targetId());
            enrichedEvidence.putIfAbsent("targetGovernance", gov);
        }
        if ("MILESTONE_LOCK".equals(type)) {
            DeterministicGateService.GateReport gateReport = gateService.evaluate(projectId, null, false);
            enrichedEvidence.putIfAbsent("gatePassed", gateReport.passed());
            enrichedEvidence.putIfAbsent("gateMetrics", gateReport.metrics());
            enrichedEvidence.putIfAbsent("gateBlockerCount", gateReport.blockers().size());
        }

        LocalDateTime now = LocalDateTime.now();
        DecisionInboxEntity entity = DecisionInboxEntity.builder()
                .projectId(projectId)
                .reviewRunId(reviewRun)
                .decisionType(type)
                .category(category)
                .title(req.title().trim())
                .summary(req.summary())
                .status("PENDING")
                .targetKind(normalizedKind)
                .targetId(req.targetId())
                .targetIdsJson(req.targetIds() == null ? null : json.write(req.targetIds()))
                .evidenceJson(json.write(enrichedEvidence))
                .requestedBy(actorId)
                .requesterRole(req.requesterRole() == null || req.requesterRole().isBlank()
                        ? "AGENT"
                        : req.requesterRole().trim())
                .requestedBudgetUnits(req.requestedBudgetUnits())
                .version(0)
                .createTime(now)
                .updateTime(now)
                .build();
        dependencies.bind(entity, collectTargetIds(entity));
        var pending = pendingMilestones(entity);
        decisionMapper.insert(entity);
        cancelOlder(pending, entity);
        return toView(entity);
    }

    // 同目标治理行已锁定，按主键升序处理完全相同的一组旧单。
    private List<DecisionInboxEntity> pendingMilestones(DecisionInboxEntity next) {
        if (!"MILESTONE_LOCK".equals(next.getDecisionType()) || next.getTargetKind() == null) {
            return List.of();
        }
        var ids = collectTargetIds(next);
        var query = Wrappers.<DecisionInboxEntity>lambdaQuery()
                .eq(DecisionInboxEntity::getProjectId, next.getProjectId())
                .eq(DecisionInboxEntity::getDecisionType, next.getDecisionType())
                .eq(DecisionInboxEntity::getCategory, next.getCategory())
                .eq(DecisionInboxEntity::getTargetKind, next.getTargetKind())
                .eq(next.getTargetId() != null, DecisionInboxEntity::getTargetId, next.getTargetId())
                .eq(DecisionInboxEntity::getStatus, "PENDING")
                .orderByAsc(DecisionInboxEntity::getId).last("FOR UPDATE");
        return decisionMapper.selectList(query).stream()
                .filter(row -> ids.equals(collectTargetIds(row))).toList();
    }

    private void cancelOlder(List<DecisionInboxEntity> pending, DecisionInboxEntity replacement) {
        for (var row : pending) {
            row.setStatus("CANCELLED");
            row.setDecisionNote("已由审批单 #" + replacement.getId() + " 替代");
            row.setVersion(row.getVersion() + 1);
            row.setUpdateTime(LocalDateTime.now());
            decisionMapper.updateById(row);
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Long requestSelection(long project, VariantTournamentService.TournamentSessionView session, long actor) {
        charges.lockDispatch();
        var now = LocalDateTime.now();
        var row = DecisionInboxEntity.builder().projectId(project).decisionType("EXCEPTION_ESCALATION")
                .category("TOURNAMENT_SELECTION").title("代表镜选优").status("PENDING").targetKind(TargetKinds.SHOT)
                .targetId(session.targetId()).requestedBy(actor).requesterRole("SYSTEM").version(0)
                .createTime(now).updateTime(now).evidenceJson(json.write(Map.of("sessionId", session.id(),
                        "candidateIds", session.candidates().stream().map(VariantTournamentService.CandidateView::id).toList())))
                .build();
        dependencies.bind(row, List.of(session.targetId()));
        decisionMapper.insert(row);
        return row.getId();
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public boolean approvedAnimatic(Long projectId, Long decisionId, Long manifestId, String mediaId) {
        return approvedAnimatic(projectId, decisionId, manifestId, mediaId, null);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public boolean approvedAnimatic(Long projectId, Long decisionId, Long manifestId, String mediaId, String run) {
        return approvedAnimatic(projectId, decisionId, manifestId, mediaId, run, null);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public boolean approvedAnimatic(Long projectId, Long decisionId, Long manifestId, String mediaId, String run, Long subject) {
        var entity = requireEntity(projectId, decisionId);
        if (!"APPROVED_LOCKED".equals(entity.getStatus()) || !"ANIMATIC_PRE_VIZ".equals(entity.getCategory())
                || !ApprovalScope.EPISODE_CUT.name().equals(entity.getApprovalScope())
                || entity.getTargetVersion() == null || entity.getDependencyDigest() == null
                || entity.getEvidenceSnapshotJson() == null || entity.getEvidenceJson() == null) {
            return false;
        }
        var proof = json.read(entity.getEvidenceJson(), MAP_TYPE);
        if (!String.valueOf(manifestId).equals(String.valueOf(proof.get("manifestId")))
                || mediaId == null || !mediaId.equals(proof.get("animaticMediaId"))) {
            return false;
        }
        try {
            return dependencies.current(entity, collectTargetIds(entity), run, subject);
        } catch (CanvasException missing) {
            if (missing.getErrorCode() == CanvasErrorCode.RESOURCE_DELETED) {
                return false;
            }
            throw missing;
        } catch (SupervisionException drift) {
            if ("APPROVAL_EVIDENCE_STALE".equals(drift.getErrorCode())) {
                return false;
            }
            throw drift;
        }
    }

    public List<DecisionView> list(Long projectId, String status, String decisionType) {
        var query = Wrappers.<DecisionInboxEntity>lambdaQuery()
                .eq(DecisionInboxEntity::getProjectId, projectId);
        if (status != null && !status.isBlank() && !"ALL".equalsIgnoreCase(status)) {
            query.eq(DecisionInboxEntity::getStatus, status.trim().toUpperCase());
        }
        if (decisionType != null && !decisionType.isBlank() && !"ALL".equalsIgnoreCase(decisionType)) {
            query.eq(DecisionInboxEntity::getDecisionType, decisionType.trim().toUpperCase());
        }
        query.orderByDesc(DecisionInboxEntity::getCreateTime).orderByDesc(DecisionInboxEntity::getId);
        return decisionMapper.selectList(query).stream().map(row -> {
            row.setOverrideGrantId(null);
            return toView(row);
        }).toList();
    }

    public DecisionView get(Long projectId, Long decisionId) {
        DecisionInboxEntity entity = requireEntity(projectId, decisionId);
        entity.setOverrideGrantId(null);
        return toView(entity);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public DecisionView decide(Long projectId, Long decisionId, DecideRequest req, Long actorId) {
        charges.lockDispatch();
        if ("CANVAS_REDLINE".equalsIgnoreCase(req.allowedAction())) {
            throw new SupervisionException(409, "PREVIEW_REQUIRED", "请先试算画框修改的影响", Map.of());
        }
        return resolve(projectId, decisionId, req, actorId, false);
    }

    DecisionView confirmRedline(long project, long decision, int version, long actor) {
        return resolve(project, decision, new DecideRequest("GRANT_OVERRIDE", "确认画框影响", List.of(),
                "SINGLE_USE", 5, null, version, "CANVAS_REDLINE", null), actor, false);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public DecisionView decideFromOrca(Long projectId, Long decisionId, DecideRequest req, Long actorId) {
        charges.lockDispatch();
        return resolve(projectId, decisionId, req, actorId, true);
    }

    // 合审的两个子单仅可随摘要绑定的父单一起裁决，不能从单项入口独立签收。
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public JsonNode groupReviews(long project, long run, long episode, long actor, JsonNode renders) {
        long manifestId = renders.required("manifestId").longValue();
        var manifest = manifests.selectForUpdateById(project, manifestId);
        if (manifest == null || !Objects.equals(manifest.getEpisodeId(), episode)
                || !renders.required("animatic").asText().equals(manifest.getAnimaticMediaId())) {
            throw ApprovalDependencyDigestService.stale();
        }
        var table = tableReads.selectForUpdate(project, episode);
        if (table == null || !renders.required("audio").asText().equals(table.getRenderedAudioMediaId())) {
            throw ApprovalDependencyDigestService.stale();
        }
        var reading = requestReview(project, run, true, episode, renders.required("readingVersion").intValue(), actor);
        var animatic = requestReview(project, run, false, manifestId, renders.required("manifestVersion").intValue(), actor);
        var group = json.object(Map.of("renders", renders, "episodeId", episode, "runId", run));
        var children = group.putArray("children");
        for (var ticket : List.of(reading, animatic)) {
            var child = requireEntity(project, ticket.id());
            child.setStatus("GROUPED");
            decisionMapper.updateById(child);
            children.addObject().put("decisionId", child.getId()).put("category", child.getCategory())
                    .put("version", child.getVersion()).put("targetVersion", child.getTargetVersion())
                    .put("dependencyDigest", child.getDependencyDigest());
        }
        return group;
    }

    private void resolveGroup(DecisionInboxEntity parent, String action, Long actor, boolean external, String note) {
        var snapshot = json.read(parent.getEvidenceSnapshotJson(), JsonNode.class);
        var group = snapshot.path("group");
        if (group.isMissingNode() || !Set.of("APPROVE_AND_LOCK", "REJECT_WITH_INSTRUCTIONS").contains(action)) {
            return;
        }
        var project = parent.getProjectId();
        for (var proof : group.required("children")) {
            long id = proof.required("decisionId").longValue();
            var child = requireEntity(project, id);
            if (!"GROUPED".equals(child.getStatus()) || !proof.required("category").asText().equals(child.getCategory())
                    || !Objects.equals(child.getTargetId(), group.required("episodeId").longValue())
                    || !Objects.equals(child.getReviewRunId(), group.required("runId").longValue())) {
                throw ApprovalDependencyDigestService.stale();
            }
            var command = new DecideRequest(action, note, List.of(), null, null, null, proof.required("version").intValue(),
                    null, null, proof.required("targetVersion").intValue(), proof.required("dependencyDigest").asText());
            resolve(project, id, command, actor, external, true);
        }
    }

    private DecisionView resolve(Long projectId, Long decisionId, DecideRequest req, Long actorId, boolean external) {
        return resolve(projectId, decisionId, req, actorId, external, false);
    }

    private DecisionView resolve(Long projectId, Long decisionId, DecideRequest req, Long actorId, boolean external,
                                 boolean grouped) {
        SupervisionApproval.requireManager(PrincipalScope.current() == null);
        if ("APPROVE_AND_LOCK".equalsIgnoreCase(req.action() == null ? "" : req.action().strip())
                || "freezeDelivery".equalsIgnoreCase(req.action() == null ? "" : req.action().strip())) {
            health.requireApproval(projectId, actorId);
        }
        DecisionInboxEntity entity = lockDecision(projectId, decisionId);
        if ("SNAPSHOT_SIGNOFF".equals(entity.getDecisionType())) {
            throw SupervisionException.invalid("请在交付快照中按角色签署");
        }
        if ("CANCELLED".equals(entity.getStatus())) {
            throw ApprovalDependencyDigestService.stale();
        }
        if (!(grouped ? "GROUPED" : "PENDING").equals(entity.getStatus())) {
            throw new SupervisionException(409, "ALREADY_DECIDED", "该决策已处理，请刷新",
                    Map.of("status", entity.getStatus(), "version", entity.getVersion()));
        }
        if ("SEASON_REVIEW".equals(entity.getCategory())) {
            SupervisionApproval.requireManager(external || actorId.equals(SecurityUtils.requireCurrentUserId()));
            requireProof(entity, req);
            String action = req.action() == null ? "" : req.action().trim().toUpperCase();
            var outcome = seasons.getObject().resolve(entity, action);
            resolveGroup(entity, action, actorId, external, req.note());
            return complete(projectId, entity, actorId, outcome, action, req.note(), null, entity.getVersion(),
                    collectTargetIds(entity));
        }
        boolean freeze = "FREEZE_DELIVERY".equals(entity.getCategory());
        if (freeze || entity.getReviewRunId() != null || req.dependencyDigest() != null || req.targetVersion() != null) {
            requireProof(entity, req);
        }
        int currentVersion = entity.getVersion() == null ? 0 : entity.getVersion();
        if (req.expectedVersion() != null && !req.expectedVersion().equals(currentVersion)) {
            throw SupervisionException.versionConflict("decision", decisionId, req.expectedVersion(), currentVersion);
        }
        String action = req.action() == null ? "" : req.action().trim().toUpperCase();
        if (!ACTIONS.contains(action) || freeze != "FREEZEDELIVERY".equals(action)) {
            throw SupervisionException.invalid("不支持的裁决动作: " + req.action());
        }

        if ("SELECT_WINNER".equals(action) != "TOURNAMENT_SELECTION".equals(entity.getCategory())
                || "APPROVE_SCHEDULE".equals(action) != "SCHEDULE_DEADLINE_BREACH".equals(entity.getCategory())) {
            throw ApprovalDependencyDigestService.stale();
        }
        List<Long> affectedIds = collectTargetIds(entity);
        if ("APPROVE_BUDGET_TOPUP".equals(action) != "BUDGET_EXCEEDED".equals(entity.getCategory())
                && !"REJECT_WITH_INSTRUCTIONS".equals(action)) {
            throw ApprovalDependencyDigestService.stale();
        }
        if (affectedIds.isEmpty() && "APPROVE_AND_LOCK".equals(action)) {
            throw ApprovalDependencyDigestService.stale();
        }
        boolean audio = "TABLE_READ".equals(entity.getCategory());
        if (entity.getReviewRunId() != null) {
            SupervisionApproval.requireManager(users.getObject().isAdmin(actorId)
                    && (external || actorId.equals(SecurityUtils.requireCurrentUserId())));
            if (!Set.of("APPROVE_AND_LOCK", "REJECT_WITH_INSTRUCTIONS").contains(action)) {
                throw ApprovalDependencyDigestService.stale();
            }
            if (!audio) {
                long manifestId = json.read(entity.getEvidenceJson(), JsonNode.class).required("manifestId").asLong();
                var manifest = manifests.selectForUpdateById(projectId, manifestId);
                if (manifest == null || !decisionId.equals(manifest.getAnimaticDecisionId())) {
                    throw ApprovalDependencyDigestService.stale();
                }
                if ("APPROVE_AND_LOCK".equals(action)) {
                    manifest.setAnimaticApproved(1);
                    manifests.updateById(manifest);
                }
            }
        }
        if (!freeze) {
            dependencies.verify(entity, affectedIds);
        }
        boolean review = "APPROVE_AND_LOCK".equals(action) || "REJECT_WITH_INSTRUCTIONS".equals(action);
        if (external && ("GRANT_OVERRIDE".equals(action) || "UNLOCK".equals(action))) {
            throw new SupervisionException(403, "RETURN_TO_SITE", "请回站申请覆写", Map.of());
        }
        if (review && !"BUDGET_EXCEEDED".equals(entity.getCategory())) {
            for (var id : affectedIds) {
                var state = governanceService.getSnapshot(projectId, entity.getTargetKind(), id);
                if (TargetGovernanceState.parse(state.state()).isProtected()) {
                    if (external) {
                        throw new SupervisionException(403, "RETURN_TO_SITE", "目标已锁稿，请回站处理",
                                Map.of("deepLink", "/projects/" + projectId + "/supervision?task=decide&decisionId=" + decisionId));
                    }
                    if ("REJECT_WITH_INSTRUCTIONS".equals(action)
                            || SupervisionRequestContext.current().overrideToken() != null) {
                        governanceService.requireActionApproval(projectId,
                                new TargetGovernanceService.TargetKey(entity.getTargetKind(), id),
                                true, "请先申请该目标的复审授权", "DECISION_REVIEW");
                    }
                }
            }
        }
        String nextStatus;
        String overrideGrantId = null;
        String note = req.note() == null ? "" : req.note().trim();

        switch (action) {
            case "FREEZEDELIVERY" -> {
                var proof = json.object(json.read(entity.getEvidenceJson(), JsonNode.class));
                Long run = proof.hasNonNull("runId") ? proof.get("runId").longValue() : null;
                var service = delivery.getObject();
                service.previewFreeze(projectId, entity.getTargetId(), run)
                        .require(req.targetVersion(), req.dependencyDigest());
                var ticket = service.freeze(projectId, entity.getTargetId(), run, null);
                if (!ticket.snapshotDigest().equals(req.dependencyDigest())) {
                    throw ApprovalDependencyDigestService.stale();
                }
                proof.put("deliverySnapshotId", ticket.deliverySnapshotId());
                proof.put("snapshotDigest", ticket.snapshotDigest());
                entity.setEvidenceJson(json.write(proof));
                nextStatus = "FROZEN";
            }
            case "APPROVE_SCHEDULE" -> nextStatus = "SCHEDULE_APPROVED";
            case "SELECT_WINNER" -> {
                var proof = json.read(entity.getEvidenceJson(), JsonNode.class);
                long sessionId = proof.path("sessionId").asLong();
                var session = tournaments.getSession(projectId, sessionId);
                if (req.winnerCandidateId() == null || !session.targetId().equals(entity.getTargetId())
                        || !session.candidates().stream().map(VariantTournamentService.CandidateView::id).toList()
                        .equals(json.read(proof.path("candidateIds").toString(), LONG_LIST))) {
                    throw ApprovalDependencyDigestService.stale();
                }
                tournaments.resolveTrial(projectId, sessionId, new VariantTournamentService.ResolveTournamentRequest(
                        req.winnerCandidateId(), List.of(), note), actorId);
                if (trials.update(null, Wrappers.<RepresentativeTrial>lambdaUpdate()
                        .eq(RepresentativeTrial::getProjectId, projectId)
                        .eq(RepresentativeTrial::getSessionId, sessionId)
                        .eq(RepresentativeTrial::getDecisionId, decisionId)
                        .eq(RepresentativeTrial::getStatus, "READY").set(RepresentativeTrial::getStatus, "SELECTED")) != 1) {
                    throw ApprovalDependencyDigestService.stale();
                }
                nextStatus = "SELECTED";
            }
            case "APPROVE_AND_LOCK" -> {
                nextStatus = "APPROVED_LOCKED";
                if (audio) {
                    vocals.getObject().approveOrGetTableRead(projectId,
                            new VocalProsodyAndAcousticService.TableReadActionRequest(entity.getTargetId(),
                                    "APPROVE", note, null, null), actorId, true);
                } else if (entity.getTargetKind() != null) {
                    for (Long targetId : affectedIds) {
                        governanceService.transition(
                                projectId, entity.getTargetKind(), targetId,
                                governanceService.getSnapshot(projectId, entity.getTargetKind(), targetId).version(),
                                TargetGovernanceState.LOCKED, actorId,
                                note.isBlank() ? "决策台批准并锁稿：" + entity.getTitle() : note,
                                null, true);
                        aestheticMemoryService.recordExemplar(
                                projectId, entity.getTargetKind(), targetId,
                                "里程碑锁稿：" + entity.getTitle(),
                                note.isBlank() ? entity.getSummary() : note,
                                null, actorId);
                    }
                }
            }
            case "REJECT_WITH_INSTRUCTIONS" -> {
                nextStatus = "REJECTED";
                List<String> tags = DefectTag.normalizeTags(req.defectTags());
                if (entity.getTargetKind() != null && !"BUDGET_EXCEEDED".equals(entity.getCategory())) {
                    for (Long targetId : affectedIds) {
                        governanceService.recordReviewDecision(
                                projectId, entity.getTargetKind(), targetId,
                                TargetGovernanceState.REJECTED, tags, null,
                                note.isBlank() ? "决策台打回整改" : note, actorId);
                    }
                }
                aestheticMemoryService.recordRejectionFeedback(
                        projectId, entity.getTargetKind(), entity.getTargetId(), tags, note, actorId);
            }
            case "GRANT_OVERRIDE", "UNLOCK" -> {
                nextStatus = "OVERRIDE_GRANTED";
                if (entity.getTargetKind() == null || affectedIds.isEmpty()) {
                    throw SupervisionException.invalid("签发覆写或解锁授权必须绑定明确的目标对象");
                }
                String mode = "UNLOCK".equals(action) || "UNLOCK".equalsIgnoreCase(req.grantMode())
                        ? "UNLOCK"
                        : "SINGLE_USE";
                int ttlMinutes = req.overrideTtlMinutes() == null ? 15 : req.overrideTtlMinutes();
                List<OverrideAuthorizationEntity> authorizations = governanceService.issueBoundAuthorizations(
                        projectId, decisionId, entity.getTargetKind(), affectedIds, mode, actorId,
                        note.isBlank() ? "决策台批准覆写授权" : note, ttlMinutes, req.allowedAction());
                if ("SINGLE_USE".equals(mode) && !authorizations.isEmpty()) {
                    overrideGrantId = authorizations.getFirst().getAuthToken();
                }
            }
            case "APPROVE_BUDGET_TOPUP" -> {
                nextStatus = "BUDGET_APPROVED";
                int units = req.approvedBudgetUnits() != null && req.approvedBudgetUnits() > 0
                        ? req.approvedBudgetUnits()
                        : (entity.getRequestedBudgetUnits() == null ? 500 : entity.getRequestedBudgetUnits());
                BudgetObservabilityService.BudgetStatus preTopUpBudget = budgetService.getBudgetStatus(projectId);
                budgetService.approveTopUp(projectId, units, actorId,
                        note.isBlank() ? "决策台批准追加算力额度" : note);
                syncBudgetPoolQuotaTopUp(projectId, entity, units, preTopUpBudget.maxComputeUnits());
            }
            default -> throw SupervisionException.invalid("不支持的裁决动作: " + action);
        }

        return complete(projectId, entity, actorId, nextStatus, action, note, overrideGrantId, currentVersion, affectedIds);
    }

    private DecisionView complete(Long projectId, DecisionInboxEntity entity, Long actorId, String nextStatus,
                                  String action, String note, String overrideGrantId, int currentVersion,
                                  List<Long> affectedIds) {
        var decisionId = entity.getId();
        LocalDateTime now = LocalDateTime.now();
        entity.setStatus(nextStatus);
        entity.setDecisionAction(action);
        entity.setDecisionNote(note);
        entity.setDecidedBy(actorId);
        entity.setDecidedAt(now);
        entity.setOverrideGrantId(null);
        entity.setVersion(currentVersion + 1);
        entity.setUpdateTime(now);
        int updated = decisionMapper.update(entity, Wrappers.<DecisionInboxEntity>lambdaUpdate()
                .eq(DecisionInboxEntity::getId, entity.getId())
                .eq(DecisionInboxEntity::getVersion, currentVersion));
        if (updated == 0) {
            throw SupervisionException.versionConflict("decision", decisionId, currentVersion, currentVersion + 1);
        }

        // 跨阶段闭环 B：人类完成拍板后在同一事务发布 DECISION_RESOLVED，零轮询唤醒下游 Agent
        if (eventOutboxService != null) {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("projectId", projectId);
            payload.put("runId", entity.getReviewRunId());
            payload.put("targetVersion", entity.getTargetVersion());
            payload.put("decisionId", entity.getId());
            payload.put("decisionType", entity.getDecisionType());
            payload.put("category", entity.getCategory());
            payload.put("title", entity.getTitle());
            payload.put("status", nextStatus);
            payload.put("action", action);
            payload.put("targetKind", entity.getTargetKind());
            payload.put("targetId", entity.getTargetId());
            payload.put("targetIds", affectedIds);
            payload.put("decisionNote", note);
            payload.put("decidedBy", actorId);
            payload.put("hasOverrideGrant", overrideGrantId != null && !overrideGrantId.isBlank());
            eventOutboxService.publishEvent(
                    projectId, entity.getReviewRunId(), Phase2bEventTypes.DECISION_RESOLVED, "decision", entity.getId(), payload);
        }

        entity.setOverrideGrantId(overrideGrantId);
        return toView(entity);
    }

    /**
     * 决策台批准提额后同步回写双预算池配额（行锁原子更新），打通超限升级 -> 批准提额 -> 立即恢复可用闭环。
     */
    private void syncBudgetPoolQuotaTopUp(Long projectId, DecisionInboxEntity entity,
                                          int topUpUnits, int preTopUpMaxComputeUnits) {
        if (budgetPoolMapper == null || topUpUnits <= 0) {
            return;
        }
        Map<String, Object> evidence = (entity.getEvidenceJson() == null || entity.getEvidenceJson().isBlank())
                ? Map.of()
                : json.read(entity.getEvidenceJson(), MAP_TYPE);
        String rawPoolHint = null;
        if (evidence != null) {
            if (evidence.get("poolType") != null) {
                rawPoolHint = String.valueOf(evidence.get("poolType"));
            } else if (evidence.get("operationType") != null) {
                rawPoolHint = String.valueOf(evidence.get("operationType"));
            }
        }
        String normalizedHint = rawPoolHint == null ? "" : rawPoolHint.trim().toUpperCase();
        boolean isExploration = "EXPLORATION_POOL".equals(normalizedHint) || "EXPLORATION".equals(normalizedHint);
        boolean isProduction = "PRODUCTION_POOL".equals(normalizedHint) || "PRODUCTION".equals(normalizedHint);

        BudgetPoolAllocationEntity locked = budgetPoolMapper.selectByProjectIdForUpdate(projectId);
        if (locked == null && (isExploration || isProduction)) {
            int baseTotal = Math.max(100, preTopUpMaxComputeUnits);
            int baseExp = Math.max(100, (int) Math.round(baseTotal * 0.3));
            int baseProd = Math.max(100, baseTotal - baseExp);
            budgetPoolMapper.insertIgnoreIfAbsent(projectId, baseExp, baseProd);
            locked = budgetPoolMapper.selectByProjectIdForUpdate(projectId);
        }
        if (locked == null) {
            return;
        }
        int curExp = locked.getExplorationQuota() == null ? 0 : locked.getExplorationQuota();
        int curProd = locked.getProductionQuota() == null ? 0 : locked.getProductionQuota();
        if (isExploration) {
            locked.setExplorationQuota(curExp + topUpUnits);
        } else if (isProduction) {
            locked.setProductionQuota(curProd + topUpUnits);
        } else {
            int expAdd = (int) Math.round(topUpUnits * 0.3);
            int prodAdd = topUpUnits - expAdd;
            locked.setExplorationQuota(curExp + expAdd);
            locked.setProductionQuota(curProd + prodAdd);
        }
        locked.setVersion((locked.getVersion() == null ? 0 : locked.getVersion()) + 1);
        locked.setUpdateTime(LocalDateTime.now());
        budgetPoolMapper.updateById(locked);
    }

    public DecisionInboxEntity lockDecision(long project, long id) {
        var before = requireEntity(project, id);
        if ("FREEZE_DELIVERY".equals(before.getCategory())) {
            charges.lockForRelease(project);
        }
        if ("BUDGET_EXCEEDED".equals(before.getCategory())) {
            dependencies.lockBudget(project);
        }
        if (before.getReviewRunId() != null) {
            reviewRuns.selectByIdForUpdate(before.getReviewRunId());
        }
        if ("ANIMATIC_PRE_VIZ".equals(before.getCategory())) {
            var manifest = json.read(before.getEvidenceJson(), JsonNode.class).path("manifestId");
            if (manifest.isIntegralNumber()) {
                manifests.selectForUpdateById(project, manifest.asLong());
            }
        }
        if ("SCHEDULE_DEADLINE_BREACH".equals(before.getCategory())) {
            reviewRuns.selectByIdForUpdate(json.read(before.getEvidenceJson(), JsonNode.class).required("runId").asLong());
        }
        if ("SEASON_REVIEW".equals(before.getCategory())) {
            seasons.getObject().lockReview(before);
            var group = json.read(before.getEvidenceSnapshotJson(), JsonNode.class).path("group");
            if (group.isObject()) {
                manifests.selectForUpdateById(project, group.at("/renders/manifestId").longValue());
                tableReads.selectForUpdate(project, group.required("episodeId").longValue());
                for (var child : group.required("children")) {
                    var target = requireEntity(project, child.required("decisionId").longValue());
                    if (!Set.of("TABLE_READ", "ANIMATIC_PRE_VIZ").contains(target.getCategory())) {
                        throw ApprovalDependencyDigestService.stale();
                    }
                    lockDecision(project, target.getId());
                }
            }
        } else if ("SNAPSHOT_SIGNOFF".equals(before.getDecisionType())) {
            delivery.getObject().lockSignoff(project, before.getTargetId());
        } else {
            dependencies.lockTargets(before, collectTargetIds(before));
        }
        var row = decisionMapper.selectOne(Wrappers.<DecisionInboxEntity>lambdaQuery()
                .eq(DecisionInboxEntity::getProjectId, project).eq(DecisionInboxEntity::getId, id).last("FOR UPDATE"));
        if (row == null) {
            throw SupervisionException.notFound("决策事项不存在");
        }
        return row;
    }

    private DecisionInboxEntity requireEntity(Long projectId, Long decisionId) {
        DecisionInboxEntity entity = decisionMapper.selectById(decisionId);
        if (entity == null || !projectId.equals(entity.getProjectId())) {
            throw SupervisionException.notFound("决策事项不存在");
        }
        return entity;
    }

    private List<Long> collectTargetIds(DecisionInboxEntity entity) {
        if (entity.getTargetIdsJson() != null && !entity.getTargetIdsJson().isBlank()) {
            List<Long> parsed = json.read(entity.getTargetIdsJson(), LONG_LIST);
            if (parsed != null && !parsed.isEmpty()) {
                if (entity.getTargetId() != null && !parsed.contains(entity.getTargetId())) {
                    throw SupervisionException.invalid("目标清单缺少主目标");
                }
                return parsed.stream().distinct().sorted().toList();
            }
        }
        if (entity.getTargetId() != null) {
            return List.of(entity.getTargetId());
        }
        return List.of();
    }

    private DecisionView toView(DecisionInboxEntity entity) {
        List<Long> targetIds = collectTargetIds(entity);
        Map<String, Object> evidence = (entity.getEvidenceJson() == null || entity.getEvidenceJson().isBlank())
                ? Map.of()
                : json.read(entity.getEvidenceJson(), MAP_TYPE);
        evidence = new LinkedHashMap<>(evidence);
        evidence.put("targetVersion", entity.getTargetVersion());
        evidence.put("approvalScope", entity.getApprovalScope());
        evidence.put("dependencyDigest", entity.getDependencyDigest());
        Map<String, String> overrideGrantIdsByTarget = new LinkedHashMap<>();
        if (entity.getOverrideGrantId() != null && !entity.getOverrideGrantId().isBlank()) {
            for (Long tid : targetIds) {
                overrideGrantIdsByTarget.put(String.valueOf(tid), entity.getOverrideGrantId());
            }
        }
        return new DecisionView(
                entity.getId(),
                entity.getProjectId(),
                entity.getDecisionType(),
                entity.getCategory(),
                entity.getTitle(),
                entity.getSummary(),
                entity.getStatus(),
                entity.getTargetKind(),
                entity.getTargetId(),
                targetIds,
                evidence,
                entity.getRequestedBy(),
                entity.getRequesterRole(),
                entity.getRequestedBudgetUnits(),
                entity.getDecisionAction(),
                entity.getDecisionNote(),
                entity.getDecidedBy(),
                entity.getDecidedAt(),
                entity.getOverrideGrantId(),
                overrideGrantIdsByTarget,
                entity.getVersion() == null ? 0 : entity.getVersion(),
                entity.getCreateTime(),
                entity.getUpdateTime());
    }
}

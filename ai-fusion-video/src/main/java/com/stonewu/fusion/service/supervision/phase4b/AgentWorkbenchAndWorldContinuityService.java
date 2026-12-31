package com.stonewu.fusion.service.supervision.phase4b;

import java.nio.charset.StandardCharsets;
import com.stonewu.fusion.service.supervision.WorkbenchEvidence;
import com.stonewu.fusion.service.supervision.AnimaticInitialization;
import com.stonewu.fusion.service.supervision.ApprovalDependencyDigestService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.core.type.TypeReference;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.AestheticMemoryEntity;
import com.stonewu.fusion.entity.supervision.phase2a.BibleCharacterVariantEntity;
import com.stonewu.fusion.entity.supervision.phase2b.ShotRecipeEntity;
import com.stonewu.fusion.entity.supervision.phase3b.AutonomyGovernancePolicyEntity;
import com.stonewu.fusion.entity.supervision.phase4a.ShotReferencePackEntity;
import com.stonewu.fusion.entity.supervision.phase4a.TableReadSessionEntity;
import com.stonewu.fusion.entity.supervision.phase4b.AgentWorkbenchSessionEntity;
import com.stonewu.fusion.entity.supervision.phase4b.DeadEndMemoryEntity;
import com.stonewu.fusion.entity.supervision.phase4b.GoldenDriftAuditEntity;
import com.stonewu.fusion.entity.supervision.phase4b.WorldStateSnapshotEntity;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.supervision.AestheticMemoryMapper;
import com.stonewu.fusion.mapper.supervision.TargetGovernanceMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.BibleCharacterVariantMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.ShotRecipeMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.AutonomyGovernancePolicyMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.ShotReferencePackMapper;
import com.stonewu.fusion.mapper.supervision.phase4a.TableReadSessionMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.AgentWorkbenchSessionMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.DeadEndMemoryMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.GoldenDriftAuditMapper;
import com.stonewu.fusion.mapper.supervision.phase4b.WorldStateSnapshotMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.supervision.CanonicalTargetKey;
import com.stonewu.fusion.service.supervision.ContinuityDecisionService;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.SupervisionApproval;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.SupervisionPrincipalResolver;
import com.stonewu.fusion.service.supervision.SupervisionRequestContext;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.TargetLeaseService;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
import com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService;
import com.stonewu.fusion.service.supervision.runtime.LeaseGrantReceipt;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.stream.Stream;
import javax.imageio.ImageIO;

/**
 * Phase 4B 能力 4：工序态精简 MCP 工作台协议、跨集世界状态确定性结算机、
 * 初代黄金基准防漂移雷达与死胡同避坑记忆库。
 */
@Service
public class AgentWorkbenchAndWorldContinuityService {
    @Autowired
    private WorkbenchEvidence stageEvidence;

    private final CharacterDrift characterDrift;

    @Autowired
    private ChargeLedgerService charges;

    @Autowired
    private ContinuityDecisionService decisions;

    @Autowired
    private ApprovalDependencyDigestService dependencies;

    public static final Map<String, List<String>> STAGE_CURATED_TOOLS = Map.of(
            "SCRIPT", List.of(
                    "fusion_script_create",
                    "fusion_script_batch_create",
                    "fusion_narrative_gate_commit",
                    "fusion_script_ir_compile_and_gate",
                    "fusion_script_ir_lock_and_derive",
                    "fusion_script_list",
                    "fusion_script_get",
                    "fusion_script_update",
                    "fusion_narrative_contract_upsert",
                    "fusion_narrative_beat_upsert",
                    "fusion_foreshadow_ledger_upsert",
                    "fusion_epistemic_state_upsert",
                    "fusion_narrative_gate_evaluate"),
            "ASSET_ANCHOR", List.of(
                    "fusion_anchor_matrix_upsert",
                    "fusion_asset_create",
                    "fusion_asset_batch_create",
                    "fusion_asset_image_batch_generate",
                    "fusion_studio_ip_vault_fork",
                    "fusion_season_canon_handover",
                    "fusion_asset_list",
                    "fusion_asset_get",
                    "fusion_asset_image_generate",
                    "fusion_bible_variant_upsert",
                    "fusion_bible_scene_rig_upsert",
                    "fusion_voice_cast_upsert",
                    "fusion_tournament_create",
                    "fusion_tournament_resolve"),
            "SHOT_PLAN", List.of(
                    "fusion_world_state_delta_apply",
                    "fusion_storyboard_create",
                    "fusion_storyboard_batch_create",
                    "fusion_storyboard_frame_generate",
                    "fusion_action_sequence_upsert_and_gate",
                    "fusion_action_hitstop_render",
                    "fusion_storyboard_list",
                    "fusion_storyboard_get",
                    "fusion_storyboard_update",
                    "fusion_shot_plan_validate",
                    "fusion_stage_blocking_upsert",
                    "fusion_stage_blocking_validate_scene",
                    "fusion_stage_keyframe_pair_compose",
                    "fusion_world_state_continuity_gate"),
            "VIDEO_PROMPT", List.of(
                    "fusion_performance_dialogue_route",
                    "fusion_view_aware_ref_pack_compile",
                    "fusion_animatic_request",
                    "fusion_animatic_render",
                    "fusion_table_read_request",
                    "fusion_table_read_render",
                    "fusion_dialogue_tts_submit",
                    "fusion_phase5a_overview_get",
                    "fusion_run_delta_review_compile",
                    "fusion_context_pack_get",
                    "fusion_shot_recipe_recommend",
                    "fusion_video_prompt_compile",
                    "fusion_video_prompt_completeness_gate",
                    "fusion_shot_tier_classify_and_route",
                    "fusion_dead_end_memory_record_or_list"),
            "VIDEO_SUBMIT", List.of(
                    "fusion_storyboard_video_batch_generate",
                    "fusion_provider_gateway_execute_or_record",
                    "fusion_phase5b_overview_get",
                    "fusion_run_delta_review_compile",
                    "fusion_storyboard_video_generate",
                    "fusion_storyboard_video_get",
                    "fusion_shot_route_report_outcome",
                    "fusion_shot_b_tier_25d_render",
                    "fusion_vlm_critic_evaluate",
                    "fusion_media_precheck_run",
                    "fusion_autonomy_gate_evaluate"),
            "SURGICAL_REPAIR", List.of(
                    "fusion_self_heal",
                    "fusion_critique_rule_query",
                    "fusion_critique_rule_draft",
                    "fusion_attention_triage_build",
                    "fusion_canvas_redline_to_prescription",
                    "fusion_repair_annotate_and_compile",
                    "fusion_repair_prescription_list",
                    "fusion_repair_prescription_ack",
                    "fusion_storyboard_retake_inspect",
                    "fusion_storyboard_retake_plan",
                    "fusion_timeline_hot_swap_shot",
                    "fusion_dead_end_memory_record_or_list"),
            "MASTER_RELEASE", List.of(
                    "fusion_studio_ip_vault_promote",
                    "fusion_performance_lipsync_verify",
                    "fusion_soundscape_mix_plan_upsert",
                    "fusion_episode_master_render",
                    "fusion_golden_drift_evaluate",
                    "fusion_release_safe_zone_precheck",
                    "fusion_release_bundle_package",
                    "fusion_retention_telemetry_ingest",
                    "fusion_retention_attribution_analyze",
                    "fusion_retention_playbook_recommendations"));

    private static final Map<String, List<String>> STAGE_GATES = Map.of(
            "SCRIPT", List.of("NARRATIVE_CONTRACT_READY", "EPISTEMIC_NO_LEAK"),
            "ASSET_ANCHOR", List.of("CHARACTER_VARIANT_BOUND", "SCENE_RIG_READY"),
            "SHOT_PLAN", List.of("PACING_WINDOW_VALID", "STAGE_AXIS_180_PASS", "WORLD_STATE_CONTINUITY_PASS"),
            "VIDEO_PROMPT", List.of("PROMPT_8DIM_COMPLETE", "DEAD_END_CHECKED"),
            "VIDEO_SUBMIT", List.of("PRECHECK_PASSED", "VLM_CRITIC_EVALUATED"),
            "SURGICAL_REPAIR", List.of("PRESCRIPTION_VERIFIED", "TIMELINE_PATCH_APPLIED"),
            "MASTER_RELEASE", List.of("GOLDEN_DRIFT_SAFE", "SAFE_ZONE_PRECHECK_PASS", "COMPLIANCE_CLEAN"));

    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, Integer>> INT_MAP_TYPE = new TypeReference<>() {
    };
    private static final String DEFAULT_MANDATORY_GATES =
            "[\"SYNOPSIS\",\"EPISODE_SCRIPT\",\"ASSET_LOOKDEV\",\"ANIMATIC_PRE_VIZ\",\"EPISODE_CUT\"]";

    private final AgentWorkbenchSessionMapper sessionMapper;
    private final WorldStateSnapshotMapper worldStateMapper;
    @Autowired
    private AnimaticInitialization initialization;
    private final GoldenDriftAuditMapper goldenDriftMapper;
    private final DeadEndMemoryMapper deadEndMapper;
    private final AutonomyGovernancePolicyMapper autonomyPolicyMapper;
    private final BibleCharacterVariantMapper bibleVariantMapper;
    private final ShotRecipeMapper shotRecipeMapper;
    private final AestheticMemoryMapper aestheticMemoryMapper;
    private final StoryboardItemMapper storyboardItemMapper;
    private final ShotReferencePackMapper shotRefPackMapper;
    private final TableReadSessionMapper tableReadSessionMapper;
    private final ReleasePackagerAndRetentionFlywheelService releaseRetentionService;
    private final SupervisionPrincipalResolver principals;
    private final TargetLeaseService leaseService;
    private final TargetGovernanceService governanceService;
    private final TargetGovernanceMapper governanceMapper;
    private final ReactiveEventOutboxService eventOutboxService;
    private final Phase4bOwnershipHelper ownershipHelper;
    private final Phase2aManagedMediaHelper mediaHelper;
    private final Phase4bSafeZoneAndRetentionHelper safeZoneHelper;
    private final PlatformTransactionManager transactionManager;
    private final CanvasJson json;

    @Autowired
    public AgentWorkbenchAndWorldContinuityService(
            AgentWorkbenchSessionMapper sessionMapper,
            WorldStateSnapshotMapper worldStateMapper,
            GoldenDriftAuditMapper goldenDriftMapper,
            DeadEndMemoryMapper deadEndMapper,
            ObjectProvider<AutonomyGovernancePolicyMapper> autonomyPolicyMapperProvider,
            ObjectProvider<BibleCharacterVariantMapper> bibleVariantMapperProvider,
            ObjectProvider<ShotRecipeMapper> shotRecipeMapperProvider,
            ObjectProvider<AestheticMemoryMapper> aestheticMemoryMapperProvider,
            CharacterDrift characterDrift,
            ObjectProvider<StoryboardItemMapper> storyboardItemMapperProvider,
            ObjectProvider<ShotReferencePackMapper> shotRefPackMapperProvider,
            ObjectProvider<TableReadSessionMapper> tableReadSessionMapperProvider,
            ObjectProvider<ReleasePackagerAndRetentionFlywheelService> releaseRetentionServiceProvider,
            SupervisionPrincipalResolver principals,
            TargetLeaseService leaseService,
            TargetGovernanceService governanceService,
            ObjectProvider<TargetGovernanceMapper> governanceMapperProvider,
            ReactiveEventOutboxService eventOutboxService,
            Phase4bOwnershipHelper ownershipHelper,
            Phase2aManagedMediaHelper mediaHelper,
            Phase4bSafeZoneAndRetentionHelper safeZoneHelper,
            PlatformTransactionManager transactionManager,
            CanvasJson json) {
        this.sessionMapper = sessionMapper;
        this.worldStateMapper = worldStateMapper;
        this.goldenDriftMapper = goldenDriftMapper;
        this.deadEndMapper = deadEndMapper;
        this.autonomyPolicyMapper = getIfAvailable(autonomyPolicyMapperProvider);
        this.bibleVariantMapper = getIfAvailable(bibleVariantMapperProvider);
        this.shotRecipeMapper = getIfAvailable(shotRecipeMapperProvider);
        this.aestheticMemoryMapper = getIfAvailable(aestheticMemoryMapperProvider);
        this.characterDrift = characterDrift;
        this.storyboardItemMapper = getIfAvailable(storyboardItemMapperProvider);
        this.shotRefPackMapper = getIfAvailable(shotRefPackMapperProvider);
        this.tableReadSessionMapper = getIfAvailable(tableReadSessionMapperProvider);
        this.releaseRetentionService = getIfAvailable(releaseRetentionServiceProvider);
        this.principals = principals;
        this.leaseService = leaseService;
        this.governanceService = governanceService;
        this.governanceMapper = getIfAvailable(governanceMapperProvider);
        this.eventOutboxService = eventOutboxService;
        this.ownershipHelper = ownershipHelper;
        this.mediaHelper = mediaHelper;
        this.safeZoneHelper = safeZoneHelper;
        this.transactionManager = transactionManager;
        this.json = json;
    }

    public record CheckoutRequest(
            Long runId,
            String stageCode,
            String scopeTargetKey,
            String holderId,
            String dispatchId,
            Integer episodeNo,
            Integer tokenBudget,
            Integer leaseTtlSeconds,
            Integer maxBytes,
            Integer maxEstimatedTokens) {
        public CheckoutRequest(Long runId, String stageCode, String scopeTargetKey, String holderId, String dispatchId,
                               Integer episodeNo, Integer tokenBudget, Integer leaseTtlSeconds) {
            this(runId, stageCode, scopeTargetKey, holderId, dispatchId, episodeNo, tokenBudget, leaseTtlSeconds, null, null);
        }
    }

    public record CommitRequest(
            Long sessionId,
            String holderId,
            List<String> completedGateCodes,
            Boolean abort,
            String commitNote,
            List<String> leaseTokens) {
    }

    public record CheckoutReceipt(@JsonUnwrapped WorkbenchSessionView session, List<String> leaseTokens) {
    }

    public record WorkbenchSessionView(
            Long id,
            Long projectId,
            Long runId,
            String stageCode,
            String scopeTargetKey,
            String holderId,
            List<Long> leaseIds,
            List<String> curatedToolNames,
            List<String> gateChecklist,
            int tokenBudget,
            Map<String, Object> compressedContext,
            String sessionStatus,
            LocalDateTime checkedOutAt,
            LocalDateTime committedAt,
            LocalDateTime updatedAt) {
    }

    public record WorldStateDeltaRequest(
            Integer episodeNo,
            String entityKey,
            String entryLocationSceneCode,
            Long entryActiveVariantId,
            String entryInjuryStateTag,
            List<String> entryProps,
            String entryTimelineMarker,
            Long variantSwitch,
            String injuryUpdate,
            List<String> propAcquire,
            List<String> propLose,
            String locationMove,
            Map<String, Integer> relationshipDelta,
            String timelineMarker,
            Boolean lockExitSnapshot,
            String holderId,
            String dispatchId,
            String overrideToken) {
        public WorldStateDeltaRequest(
                Integer episodeNo,
                String entityKey,
                String entryLocationSceneCode,
                Long entryActiveVariantId,
                String entryInjuryStateTag,
                List<String> entryProps,
                String entryTimelineMarker,
                Long variantSwitch,
                String injuryUpdate,
                List<String> propAcquire,
                List<String> propLose,
                String locationMove,
                Map<String, Integer> relationshipDelta,
                String timelineMarker,
                Boolean lockExitSnapshot) {
            this(episodeNo, entityKey, entryLocationSceneCode, entryActiveVariantId,
                    entryInjuryStateTag, entryProps, entryTimelineMarker, variantSwitch,
                    injuryUpdate, propAcquire, propLose, locationMove, relationshipDelta,
                    timelineMarker, lockExitSnapshot, null, null, null);
        }
    }

    public record WorldStateSnapshotView(
            Long id,
            Long projectId,
            int episodeNo,
            String boundaryType,
            String entityKey,
            String locationSceneCode,
            Long activeVariantId,
            String injuryStateTag,
            List<String> propInventory,
            Map<String, Integer> relationshipTension,
            String timelineMarker,
            String stateHash,
            boolean locked,
            LocalDateTime updatedAt) {
    }

    public record ContinuityViolation(
            String entityKey,
            String violationCode,
            String detail,
            String exitValue,
            String entryValue) {
    }

    public record ContinuityGateResult(
            Long projectId,
            int fromEpisodeNo,
            int toEpisodeNo,
            boolean passed,
            int checkedEntities,
            List<ContinuityViolation> violations) {
    }

    public record EvaluateGoldenDriftRequest(
            Integer episodeNo,
            Integer baselineEpisodeNo,
            String baselineMediaId,
            String candidateMediaId,
            Double identityFeatureDrift,
            List<String> dialogueLines,
            List<String> forbiddenPhrases,
            Double circuitTripThreshold,
            Boolean haltAutopilotOnTrip, Long episodeId, Long characterId) {
        public EvaluateGoldenDriftRequest(Integer episodeNo, Integer baselineEpisodeNo, String baselineMediaId,
                                          String candidateMediaId, Double identityFeatureDrift, List<String> dialogueLines,
                                          List<String> forbiddenPhrases, Double circuitTripThreshold, Boolean haltAutopilotOnTrip) {
            this(episodeNo, baselineEpisodeNo, baselineMediaId, candidateMediaId, identityFeatureDrift, dialogueLines,
                    forbiddenPhrases, circuitTripThreshold, haltAutopilotOnTrip, null, null);
        }
    }

    public record GoldenDriftAuditView(
            Long id,
            Long projectId,
            int episodeNo,
            int baselineEpisodeNo,
            double paletteHistogramDrift,
            double identityFeatureDrift,
            double personaSpeechDrift,
            double compositeDriftScore,
            String alertLevel,
            boolean autopilotHalted,
            Map<String, Object> diagnosis,
            LocalDateTime updatedAt) {
    }

    public record DeadEndMemoryRequest(
            String action,
            String scopeTargetKey,
            String stageCode,
            String signatureHash,
            String failedMutationSummary,
            String rejectionCode,
            String avoidanceDirective,
            Boolean activeOnly) {
    }

    public record DeadEndMemoryView(
            Long id,
            Long projectId,
            String scopeTargetKey,
            String stageCode,
            String signatureHash,
            String failedMutationSummary,
            String rejectionCode,
            String avoidanceDirective,
            int hitCount,
            boolean active,
            LocalDateTime updatedAt) {
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public CheckoutReceipt checkoutWorkbench(Long projectId, CheckoutRequest req, Long actorId) {
        if (req == null) {
            throw SupervisionException.invalid("工作台检出参数不能为空");
        }
        String stageCode = normalizeStageCode(req.stageCode());
        if (req.holderId() == null || req.holderId().isBlank()) {
            throw SupervisionException.invalid("holderId 不能为空");
        }
        String holderId = req.holderId().trim();
        CanonicalTargetKey.DirtyTargetRef ref = ownershipHelper.validateCanonicalTargetOwnership(
                projectId, req.scopeTargetKey());
        String canonicalKey = ref.canonicalKey();
        if (req.runId() != null) {
            ownershipHelper.requireOwnedProductionRun(projectId, req.runId());
        }

        var principal = principals.require(projectId, true);
        List<Long> leaseIds = new ArrayList<>();
        List<String> leaseTokens = new ArrayList<>();
        if (ownershipHelper.isCoreGovernanceKind(ref.targetKind())) {
            List<LeaseGrantReceipt> leases = leaseService.acquire(
                    projectId,
                    List.of(new TargetLeaseService.LeaseTarget(ref.targetKind(), ref.targetId())),
                    holderId,
                    req.dispatchId(),
                    req.leaseTtlSeconds() == null ? TargetLeaseService.DEFAULT_TTL_SECONDS : req.leaseTtlSeconds(),
                    "PHASE4B_WORKBENCH_" + stageCode);
            for (LeaseGrantReceipt lease : leases) {
                leaseIds.add(lease.lease().leaseId());
                leaseTokens.add(lease.leaseToken());
            }
        }

        List<String> curatedTools = STAGE_CURATED_TOOLS.get(stageCode);
        List<String> gateChecklist = STAGE_GATES.get(stageCode);
        int tokenBudget = req.tokenBudget() == null ? 2400 : Math.max(400, Math.min(16000, req.tokenBudget()));
        int bytes = req.maxBytes() == null ? tokenBudget * 4 : Math.min(req.maxBytes(), tokenBudget * 4);
        int tokens = req.maxEstimatedTokens() == null ? tokenBudget : Math.min(req.maxEstimatedTokens(), tokenBudget);
        if (bytes < 128 || tokens < 64) {
            throw SupervisionException.invalid("上下文至少需要 128 字节和 64 个预估令牌");
        }
        var compressedContext = boundContext(buildCompressedContext(projectId, stageCode, canonicalKey,
                req.episodeNo(), tokenBudget), bytes, tokens);

        LocalDateTime now = leaseService.databaseTime();
        AgentWorkbenchSessionEntity entity = AgentWorkbenchSessionEntity.builder()
                .projectId(projectId)
                .runId(req.runId())
                .stageCode(stageCode)
                .scopeTargetKey(canonicalKey)
                .holderId(holderId)
                .principalKey(principal.key())
                .leaseIdsJson(json.write(leaseIds))
                .leaseTokensJson(json.write(leaseTokens))
                .curatedToolNamesJson(json.write(curatedTools))
                .gateChecklistJson(json.write(gateChecklist))
                .tokenBudget(tokenBudget)
                .compressedContextJson(json.write(compressedContext))
                .sessionStatus("ACTIVE")
                .checkedOutAt(now)
                .updatedAt(now)
                .build();
        sessionMapper.insert(entity);
        return new CheckoutReceipt(toSessionView(entity), leaseTokens);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public WorkbenchSessionView commitWorkbenchStage(Long projectId, CommitRequest req, Long actorId) {
        if (req == null || req.sessionId() == null || req.sessionId() <= 0) {
            throw SupervisionException.invalid("sessionId 必须为正整数");
        }
        if (req.holderId() == null || req.holderId().isBlank()) {
            throw SupervisionException.invalid("holderId 不能为空");
        }
        String holderId = req.holderId().trim();
        AgentWorkbenchSessionEntity pre = ownershipHelper.requireOwnedSession(projectId, req.sessionId());
        // 全局锁序：afv_target_governance 最先 -> 工作台会话行锁
        CanonicalTargetKey.DirtyTargetRef ref = CanonicalTargetKey.parse(pre.getScopeTargetKey());
        if (ownershipHelper.isCoreGovernanceKind(ref.targetKind())) {
            governanceService.lockRowForUpdate(projectId, ref.targetKind(), ref.targetId());
        }
        AgentWorkbenchSessionEntity entity = sessionMapper.selectByIdForUpdate(pre.getId());
        if (entity == null) {
            throw SupervisionException.notFound("工作台会话 #" + req.sessionId() + " 不存在");
        }
        if (!principals.require(projectId, true).key().equals(entity.getPrincipalKey())
                || !holderId.equals(entity.getHolderId())) {
            throw new SupervisionException(409, "HOLDER_MISMATCH",
                    "仅工作台持锁者可提交或中止该会话",
                    Map.of("sessionId", String.valueOf(entity.getId()), "expectedHolder", entity.getHolderId()));
        }

        boolean abort = Boolean.TRUE.equals(req.abort());
        if (abort && "ABORTED".equals(entity.getSessionStatus())) {
            return toSessionView(entity);
        }
        if (!"ACTIVE".equals(entity.getSessionStatus())) {
            throw SupervisionException.invalid("工作台会话已结束，当前状态为 " + entity.getSessionStatus());
        }
        if (!abort) {
            if (!sessionMapper.live(entity.getId())) {
                throw SupervisionException.notFound("工作台租约已失效");
            }
            stageEvidence.verify(entity, ref, STAGE_GATES.get(entity.getStageCode()));
        }

        List<String> tokens = readStringList(entity.getLeaseTokensJson());
        if (!tokens.isEmpty() && (!abort || req.leaseTokens() != null) && !tokens.equals(req.leaseTokens())) {
            throw new SupervisionException(409, "LEASE_CONFLICT", "请使用检出时的租约提交", Map.of());
        }
        for (String token : tokens) {
            if (abort) {
                leaseService.abort(projectId, token, holderId);
            } else {
                leaseService.release(projectId, token, holderId);
            }
        }

        LocalDateTime now = leaseService.databaseTime();
        entity.setSessionStatus(abort ? "ABORTED" : "COMMITTED");
        entity.setCommittedAt(now);
        entity.setUpdatedAt(now);
        sessionMapper.updateById(entity);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sessionId", entity.getId());
        payload.put("stageCode", entity.getStageCode());
        payload.put("scopeTargetKey", entity.getScopeTargetKey());
        payload.put("holderId", holderId);
        payload.put("sessionStatus", entity.getSessionStatus());
        payload.put("releasedLeaseCount", tokens.size());
        payload.put("commitNote", req.commitNote() == null ? "" : req.commitNote().trim());
        payload.put("actorId", actorId);
        eventOutboxService.publishEvent(
                projectId, entity.getRunId(), Phase2bEventTypes.WORKBENCH_STAGE_COMMITTED,
                "workbenchSession", entity.getId(), payload);

        return toSessionView(entity);
    }

    public List<WorkbenchSessionView> listWorkbenchSessions(Long projectId, String holderId, String status) {
        if (holderId.isBlank()) {
            throw SupervisionException.invalid("请指定执行者");
        }
        String holder = holderId.trim();
        var query = Wrappers.<AgentWorkbenchSessionEntity>lambdaQuery()
                .eq(AgentWorkbenchSessionEntity::getProjectId, projectId)
                .eq(AgentWorkbenchSessionEntity::getPrincipalKey, principals.require(projectId, false).key())
                .eq(AgentWorkbenchSessionEntity::getHolderId, holder);
        if (status != null && !status.isBlank() && !"ALL".equalsIgnoreCase(status)) {
            query.eq(AgentWorkbenchSessionEntity::getSessionStatus, status.trim().toUpperCase(Locale.ROOT));
        }
        query.orderByDesc(AgentWorkbenchSessionEntity::getCheckedOutAt)
                .orderByDesc(AgentWorkbenchSessionEntity::getId);
        return sessionMapper.selectList(query).stream()
                .filter(session -> holder.equals(session.getHolderId()))
                .map(this::toSessionView).toList();
    }

    public WorldStateSnapshotView applyWorldStateDelta(Long projectId, WorldStateDeltaRequest req, Long actorId) {
        return applyWorldStateDelta(projectId, req, actorId, false);
    }

    public WorldStateSnapshotView applyWorldStateDelta(Long projectId, WorldStateDeltaRequest req,
                                                       Long actorId, boolean humanAction) {
        if (req == null || req.episodeNo() == null || req.episodeNo() <= 0) {
            throw SupervisionException.invalid("episodeNo 必须为正整数");
        }
        if (Boolean.TRUE.equals(req.lockExitSnapshot())) {
            SupervisionApproval.requireManager(humanAction);
        }
        CanonicalTargetKey.DirtyTargetRef ref = ownershipHelper.validateCanonicalTargetOwnership(
                projectId, req.entityKey());
        String entityKey = ref.canonicalKey();
        int episodeNo = req.episodeNo();
        validateOptionalOwnedVariant(projectId, req.entryActiveVariantId(), "entryActiveVariantId");
        validateOptionalOwnedVariant(projectId, req.variantSwitch(), "variantSwitch");
        var entryProps = normalizeSortedList(req.entryProps());
        var acquired = normalizeSortedList(req.propAcquire());
        var lost = normalizeSortedList(req.propLose());
        Stream.of(entryProps, acquired, lost).flatMap(List::stream).distinct()
                .filter(prop -> prop.startsWith("ASSET:"))
                .forEach(prop -> ownershipHelper.validateCanonicalTargetOwnership(projectId, prop));

        String effHolderId = (req.holderId() != null && !req.holderId().isBlank())
                ? req.holderId().trim()
                : SupervisionRequestContext.current().holderId();
        String effOverrideToken = (req.overrideToken() != null && !req.overrideToken().isBlank())
                ? req.overrideToken().trim()
                : SupervisionRequestContext.current().overrideToken();
        boolean isCoreKind = ownershipHelper.isCoreGovernanceKind(ref.targetKind());

        // 先建立治理行，快照必须在判定首次写入之后才可创建。
        if (isCoreKind && governanceMapper != null) {
            governanceMapper.insertIgnoreIfAbsent(projectId, ref.targetKind(), ref.targetId());
        }
        String emptyHash = computeWorldStateHash(
                entityKey, null, null, "HEALTHY", List.of(), Map.of(), null);

        return runInTransaction(() -> {
            // 全局锁序 1：核心目标治理行最先 -> 租约校验
            if (isCoreKind) {
                governanceService.lockRowForUpdate(projectId, ref.targetKind(), ref.targetId());
                leaseService.requireWriteAllowed(projectId, ref.targetKind(), ref.targetId(), effHolderId);
            }

            boolean initial = TargetKinds.STORYBOARD_EPISODE.equals(ref.targetKind())
                    && entryOnly(req, entryProps) && initialization.lock(projectId, ref.targetId(), episodeNo, effHolderId)
                    && emptyEpisode(projectId, episodeNo, entityKey);
            worldStateMapper.insertIgnoreIfAbsent(projectId, episodeNo, "ENTRY", entityKey, emptyHash);
            if (!initial) {
                worldStateMapper.insertIgnoreIfAbsent(projectId, episodeNo, "EXIT", entityKey, emptyHash);
            }
            // 全局锁序 2：按 ENTRY -> EXIT 顺序锁定快照行
            WorldStateSnapshotEntity entry = worldStateMapper.selectForUpdate(
                    projectId, episodeNo, "ENTRY", entityKey);
            WorldStateSnapshotEntity exit = worldStateMapper.selectForUpdate(
                    projectId, episodeNo, "EXIT", entityKey);
            if (entry == null || !initial && exit == null) {
                throw SupervisionException.notFound("世界状态快照初始化失败: " + entityKey);
            }

            // 锁稿保护：既有 EXIT 已锁定时禁止覆写（409），除非人类审批或原子消费有效 overrideToken
            boolean exitLocked = exit != null && Integer.valueOf(1).equals(exit.getLocked());
            if (exitLocked) {
                if (!humanAction) {
                    if (!isCoreKind || effOverrideToken == null || effOverrideToken.isBlank()) {
                        throw SupervisionException.lockedOverwrite(
                                ref.targetKind(), ref.targetId(), "WORLD_STATE_EXIT_LOCKED");
                    }
                    governanceService.consumeOverrideAuthorization(
                            projectId, ref.targetKind(), ref.targetId(),
                            "WORLD_STATE_EXIT_LOCKED", effOverrideToken);
                }
            } else if (isCoreKind && !initial) {
                governanceService.requireWritable(
                        projectId, ref.targetKind(), ref.targetId(),
                        false, false, effOverrideToken, humanAction);
            }

            if (req.entryLocationSceneCode() != null || req.entryActiveVariantId() != null
                    || req.entryInjuryStateTag() != null || req.entryProps() != null
                    || req.entryTimelineMarker() != null) {
                if (req.entryLocationSceneCode() != null) {
                    entry.setLocationSceneCode(trimOrNull(req.entryLocationSceneCode()));
                }
                if (req.entryActiveVariantId() != null) {
                    entry.setActiveVariantId(req.entryActiveVariantId());
                }
                if (req.entryInjuryStateTag() != null) {
                    entry.setInjuryStateTag(normalizeInjuryTag(req.entryInjuryStateTag()));
                }
                if (req.entryProps() != null) {
                    entry.setPropInventoryJson(json.write(entryProps));
                }
                if (req.entryTimelineMarker() != null) {
                    entry.setTimelineMarker(trimOrNull(req.entryTimelineMarker()));
                }
                entry.setStateHash(computeWorldStateHash(
                        entityKey,
                        entry.getLocationSceneCode(),
                        entry.getActiveVariantId(),
                        normalizeInjuryTag(entry.getInjuryStateTag()),
                        readSortedStringList(entry.getPropInventoryJson()),
                        readSortedIntMap(entry.getRelationshipTensionJson()),
                        entry.getTimelineMarker()));
                entry.setUpdatedAt(LocalDateTime.now());
                worldStateMapper.updateById(entry);
                if (initial) {
                    return toSnapshotView(entry);
                }
            } else if (entry.getLocationSceneCode() == null && entry.getActiveVariantId() == null
                    && entry.getInjuryStateTag() == null && episodeNo > 1) {
                WorldStateSnapshotEntity prevExit = worldStateMapper.selectOne(
                        Wrappers.<WorldStateSnapshotEntity>lambdaQuery()
                                .eq(WorldStateSnapshotEntity::getProjectId, projectId)
                                .eq(WorldStateSnapshotEntity::getEpisodeNo, episodeNo - 1)
                                .eq(WorldStateSnapshotEntity::getBoundaryType, "EXIT")
                                .eq(WorldStateSnapshotEntity::getEntityKey, entityKey));
                if (prevExit != null) {
                    entry.setLocationSceneCode(prevExit.getLocationSceneCode());
                    entry.setActiveVariantId(prevExit.getActiveVariantId());
                    entry.setInjuryStateTag(prevExit.getInjuryStateTag());
                    entry.setPropInventoryJson(prevExit.getPropInventoryJson());
                    entry.setRelationshipTensionJson(prevExit.getRelationshipTensionJson());
                    entry.setTimelineMarker(prevExit.getTimelineMarker());
                    entry.setStateHash(prevExit.getStateHash());
                    entry.setUpdatedAt(LocalDateTime.now());
                    worldStateMapper.updateById(entry);
                }
            }

            // 基于 ENTRY 确定性计算 EXIT
            String nextLocation = req.locationMove() != null && !req.locationMove().isBlank()
                    ? req.locationMove().trim()
                    : entry.getLocationSceneCode();
            Long nextVariant = req.variantSwitch() != null ? req.variantSwitch() : entry.getActiveVariantId();
            String nextInjury = req.injuryUpdate() != null && !req.injuryUpdate().isBlank()
                    ? normalizeInjuryTag(req.injuryUpdate())
                    : normalizeInjuryTag(entry.getInjuryStateTag());
            TreeSet<String> nextProps = new TreeSet<>(readSortedStringList(entry.getPropInventoryJson()));
            nextProps.addAll(acquired);
            nextProps.removeAll(lost);
            TreeMap<String, Integer> nextTension = new TreeMap<>(readSortedIntMap(entry.getRelationshipTensionJson()));
            if (req.relationshipDelta() != null) {
                for (Map.Entry<String, Integer> delta : req.relationshipDelta().entrySet()) {
                    if (delta.getKey() == null || delta.getKey().isBlank() || delta.getValue() == null) {
                        continue;
                    }
                    int updated = nextTension.getOrDefault(delta.getKey().trim(), 0) + delta.getValue();
                    nextTension.put(delta.getKey().trim(), Math.max(-100, Math.min(100, updated)));
                }
            }
            String nextTimeline = req.timelineMarker() != null && !req.timelineMarker().isBlank()
                    ? req.timelineMarker().trim()
                    : entry.getTimelineMarker();

            List<String> propList = new ArrayList<>(nextProps);
            String exitHash = computeWorldStateHash(
                    entityKey, nextLocation, nextVariant, nextInjury, propList, nextTension, nextTimeline);

            exit.setLocationSceneCode(nextLocation);
            exit.setActiveVariantId(nextVariant);
            exit.setInjuryStateTag(nextInjury);
            exit.setPropInventoryJson(json.write(propList));
            exit.setRelationshipTensionJson(json.write(nextTension));
            exit.setTimelineMarker(nextTimeline);
            exit.setStateHash(exitHash);
            exit.setLocked(Boolean.TRUE.equals(req.lockExitSnapshot()) ? 1 : exit.getLocked());
            exit.setUpdatedAt(LocalDateTime.now());
            worldStateMapper.updateById(exit);
            return toSnapshotView(exit);
        });
    }

    private boolean entryOnly(WorldStateDeltaRequest req, List<String> entryProps) {
        return (trimOrNull(req.entryLocationSceneCode()) != null || req.entryActiveVariantId() != null
                || trimOrNull(req.entryInjuryStateTag()) != null || trimOrNull(req.entryTimelineMarker()) != null
                || !entryProps.isEmpty())
                && req.variantSwitch() == null && req.injuryUpdate() == null && req.locationMove() == null
                && req.timelineMarker() == null && !Boolean.TRUE.equals(req.lockExitSnapshot())
                && (req.propAcquire() == null || req.propAcquire().isEmpty())
                && (req.propLose() == null || req.propLose().isEmpty())
                && (req.relationshipDelta() == null || req.relationshipDelta().isEmpty());
    }

    private boolean emptyEpisode(long project, int number, String entityKey) {
        var rows = worldStateMapper.selectList(Wrappers.<WorldStateSnapshotEntity>lambdaQuery()
                .eq(WorldStateSnapshotEntity::getProjectId, project).eq(WorldStateSnapshotEntity::getEpisodeNo, number)
                .orderByAsc(WorldStateSnapshotEntity::getBoundaryType).last("FOR UPDATE"));
        return rows.stream().allMatch(row -> "ENTRY".equals(row.getBoundaryType()) && entityKey.equals(row.getEntityKey())
                && Integer.valueOf(0).equals(row.getLocked()) && row.getActiveVariantId() == null
                && trimOrNull(row.getLocationSceneCode()) == null && trimOrNull(row.getInjuryStateTag()) == null
                && trimOrNull(row.getTimelineMarker()) == null && readSortedStringList(row.getPropInventoryJson()).isEmpty()
                && readSortedIntMap(row.getRelationshipTensionJson()).isEmpty());
    }

    public ContinuityGateResult evaluateWorldStateContinuityGate(Long projectId, int fromEpisodeNo, int toEpisodeNo) {
        if (fromEpisodeNo <= 0 || toEpisodeNo <= fromEpisodeNo) {
            throw SupervisionException.invalid("连续性 Gate 需要满足 0 < fromEpisodeNo < toEpisodeNo");
        }
        List<WorldStateSnapshotEntity> exits = worldStateMapper.selectList(
                Wrappers.<WorldStateSnapshotEntity>lambdaQuery()
                        .eq(WorldStateSnapshotEntity::getProjectId, projectId)
                        .eq(WorldStateSnapshotEntity::getEpisodeNo, fromEpisodeNo)
                        .eq(WorldStateSnapshotEntity::getBoundaryType, "EXIT")
                        .orderByAsc(WorldStateSnapshotEntity::getEntityKey));
        List<WorldStateSnapshotEntity> entries = worldStateMapper.selectList(
                Wrappers.<WorldStateSnapshotEntity>lambdaQuery()
                        .eq(WorldStateSnapshotEntity::getProjectId, projectId)
                        .eq(WorldStateSnapshotEntity::getEpisodeNo, toEpisodeNo)
                        .eq(WorldStateSnapshotEntity::getBoundaryType, "ENTRY")
                        .orderByAsc(WorldStateSnapshotEntity::getEntityKey));
        Map<String, WorldStateSnapshotEntity> entryByKey = new LinkedHashMap<>();
        for (WorldStateSnapshotEntity e : entries) {
            entryByKey.put(e.getEntityKey(), e);
        }

        List<ContinuityViolation> violations = new ArrayList<>();
        for (WorldStateSnapshotEntity exit : exits) {
            String key = exit.getEntityKey();
            WorldStateSnapshotEntity entry = entryByKey.get(key);
            if (entry == null) {
                violations.add(new ContinuityViolation(
                        key, "MISSING_ENTRY_SNAPSHOT",
                        "第 " + toEpisodeNo + " 集缺少实体入场世界状态快照",
                        exit.getStateHash(), null));
                continue;
            }
            int beforeCount = violations.size();
            List<String> exitProps = readSortedStringList(exit.getPropInventoryJson());
            List<String> entryProps = readSortedStringList(entry.getPropInventoryJson());
            for (String prop : entryProps) {
                if (!exitProps.contains(prop)) {
                    violations.add(new ContinuityViolation(
                            key, "PROP_RESURRECTED",
                            "上集已遗失或未持有的道具「" + prop + "」在本集无交代复活",
                            String.join(",", exitProps), String.join(",", entryProps)));
                }
            }
            String exitInjury = normalizeInjuryTag(exit.getInjuryStateTag());
            String entryInjury = normalizeInjuryTag(entry.getInjuryStateTag());
            if (!"HEALTHY".equals(exitInjury) && "HEALTHY".equals(entryInjury)) {
                violations.add(new ContinuityViolation(
                        key, "INJURY_RESET",
                        "上集负伤状态「" + exitInjury + "」在本集无交代痊愈",
                        exitInjury, entryInjury));
            }
            if (!Objects.equals(trimOrNull(exit.getLocationSceneCode()), trimOrNull(entry.getLocationSceneCode()))) {
                violations.add(new ContinuityViolation(
                        key, "LOCATION_TELEPORT",
                        "跨集场次空间位置不一致，存在空间瞬移穿帮",
                        exit.getLocationSceneCode(), entry.getLocationSceneCode()));
            }
            if (!Objects.equals(exit.getActiveVariantId(), entry.getActiveVariantId())) {
                violations.add(new ContinuityViolation(
                        key, "VARIANT_MISMATCH",
                        "跨集角色外观变体 ID 不一致",
                        String.valueOf(exit.getActiveVariantId()), String.valueOf(entry.getActiveVariantId())));
            }
            if (violations.size() == beforeCount && !Objects.equals(exit.getStateHash(), entry.getStateHash())) {
                violations.add(new ContinuityViolation(
                        key, "STATE_HASH_MISMATCH",
                        "跨集世界状态指纹不一致（关系张力或时间标记发生未交代跳变）",
                        exit.getStateHash(), entry.getStateHash()));
            }
        }
        return new ContinuityGateResult(
                projectId, fromEpisodeNo, toEpisodeNo, violations.isEmpty(), exits.size(), violations);
    }

    public List<WorldStateSnapshotView> listWorldStateSnapshots(Long projectId, Integer episodeNo) {
        var query = Wrappers.<WorldStateSnapshotEntity>lambdaQuery()
                .eq(WorldStateSnapshotEntity::getProjectId, projectId);
        if (episodeNo != null) {
            query.eq(WorldStateSnapshotEntity::getEpisodeNo, episodeNo);
        }
        query.orderByAsc(WorldStateSnapshotEntity::getEpisodeNo)
                .orderByAsc(WorldStateSnapshotEntity::getBoundaryType)
                .orderByAsc(WorldStateSnapshotEntity::getEntityKey);
        return worldStateMapper.selectList(query).stream().map(this::toSnapshotView).toList();
    }

    /**
     * 严禁在方法外层加 @Transactional：Java2D 与 FFmpeg 帧提取全部在事务外执行，仅最终写库走短事务。
     */
    public GoldenDriftAuditView evaluateGoldenDrift(Long projectId, EvaluateGoldenDriftRequest req,
                                                    CanvasActor actor) {
        if (req == null || req.episodeNo() == null || req.episodeNo() <= 0) {
            throw SupervisionException.invalid("episodeNo 必须为正整数");
        }
        MediaIoBoundary.requireOutsideTransaction();
        int episodeNo = req.episodeNo();
        int baselineEp = req.baselineEpisodeNo() == null || req.baselineEpisodeNo() <= 0
                ? 1
                : req.baselineEpisodeNo();
        double tripThreshold = 0.55;
        if (req.circuitTripThreshold() != null) {
            tripThreshold = Phase4bSafeZoneAndRetentionHelper.requireFinite(
                    req.circuitTripThreshold(), "circuitTripThreshold");
            if (tripThreshold < 0.1 || tripThreshold > 1.0) {
                throw SupervisionException.invalid("circuitTripThreshold 必须在 [0.1, 1.0] 范围内");
            }
        }
        double warnThreshold = Math.min(0.30, tripThreshold * 0.65);

        boolean mediaEvaluated = false;
        double paletteDrift = 0.0;
        Map<String, Object> diagnosis = new LinkedHashMap<>();

        String baselineMediaId = ownershipHelper.validateOptionalMedia(projectId, req.baselineMediaId());
        String candidateMediaId = ownershipHelper.validateOptionalMedia(projectId, req.candidateMediaId());
        if (baselineMediaId != null && candidateMediaId != null) {
            paletteDrift = compare(projectId, baselineMediaId, candidateMediaId, actor, diagnosis);
            mediaEvaluated = true;
        }

        double identityDrift = 0;
        if (req.identityFeatureDrift() != null) {
            identityDrift = Phase4bSafeZoneAndRetentionHelper.requireFinite(
                    req.identityFeatureDrift(), "identityFeatureDrift");
            if (identityDrift < 0.0 || identityDrift > 1.0) {
                throw SupervisionException.invalid("identityFeatureDrift 必须在 [0.0, 1.0] 范围内");
            }
        }
        var measured = new LinkedHashMap<List<String>, Double>();
        var audits = characterDrift.inspect(projectId, episodeNo, req.episodeId(), req.characterId(), (base, candidate) ->
                measured.computeIfAbsent(List.of(base, candidate), key ->
                        compare(projectId, base, candidate, actor, new LinkedHashMap<>())));
        diagnosis.put("characterAudits", audits);
        diagnosis.put("episodeId", req.episodeId());
        diagnosis.put("mediaEvaluated", mediaEvaluated || !measured.isEmpty());
        boolean hardRisk = audits.stream().anyMatch(a -> !a.risks().isEmpty());
        double personaDrift = computePersonaSpeechDrift(req.dialogueLines(), req.forbiddenPhrases(), diagnosis);
        double composite = Phase4bSafeZoneAndRetentionHelper.clamp01(
                0.45 * paletteDrift + 0.35 * identityDrift + 0.20 * personaDrift);
        double suppliedPalette = paletteDrift;
        for (var audit : audits) {
            double visual = audit.identityDrift() == null ? 0 : audit.identityDrift();
            double color = audit.paletteDrift() == null ? 0 : audit.paletteDrift();
            identityDrift = Math.max(identityDrift, visual);
            paletteDrift = Math.max(paletteDrift, color);
            composite = Math.max(composite, Math.max(audit.composite(), 0.45 * (mediaEvaluated ? suppliedPalette : color)
                    + 0.35 * visual + 0.20 * personaDrift));
        }

        String alertLevel;
        boolean haltAutopilot = false;
        if (hardRisk || composite >= tripThreshold) {
            alertLevel = "CIRCUIT_TRIP";
            // 仅评分超阈允许选择告警不停驾，泄密、换声和道具错位不可豁免。
            haltAutopilot = hardRisk || !Boolean.FALSE.equals(req.haltAutopilotOnTrip());
        } else if (composite >= warnThreshold) {
            alertLevel = "WARN";
        } else {
            alertLevel = "HEALTHY";
        }
        diagnosis.put("tripThreshold", tripThreshold);
        diagnosis.put("warnThreshold", Phase4bSafeZoneAndRetentionHelper.round4(warnThreshold));
        diagnosis.put("baselineMediaId", baselineMediaId);
        diagnosis.put("candidateMediaId", candidateMediaId);

        final double finalPalette = paletteDrift;
        final double finalIdentity = identityDrift;
        final double finalPersona = personaDrift;
        final double finalComposite = composite;
        final String finalAlert = alertLevel;
        final boolean finalHalt = haltAutopilot;
        final Long actorId = actor == null ? null : actor.userId();

        // 事务外预初始化审计行与自治策略行，杜绝加锁事务内嵌套 REQUIRES_NEW
        goldenDriftMapper.insertIgnoreIfAbsent(projectId, episodeNo, baselineEp);
        if ("CIRCUIT_TRIP".equals(finalAlert) && finalHalt && autonomyPolicyMapper != null) {
            autonomyPolicyMapper.insertIgnoreIfAbsent(projectId, DEFAULT_MANDATORY_GATES);
        }

        return runInTransaction(() -> {
            charges.lockDispatch();
            GoldenDriftAuditEntity locked = goldenDriftMapper.selectForUpdate(projectId, episodeNo);
            if (baselineMediaId == null && locked.getDiagnosisJson() != null) {
                var previous = readMap(locked.getDiagnosisJson());
                for (String key : List.of("baselineMediaId", "baselineHistogram", "sourceAuditId")) {
                    if (previous.containsKey(key)) {
                        diagnosis.put(key, previous.get(key));
                    }
                }
            }
            locked.setBaselineEpisodeNo(baselineEp);
            locked.setPaletteHistogramDrift(Phase4bSafeZoneAndRetentionHelper.bd4(finalPalette));
            locked.setIdentityFeatureDrift(Phase4bSafeZoneAndRetentionHelper.bd4(finalIdentity));
            locked.setPersonaSpeechDrift(Phase4bSafeZoneAndRetentionHelper.bd4(finalPersona));
            locked.setCompositeDriftScore(Phase4bSafeZoneAndRetentionHelper.bd4(finalComposite));
            locked.setAlertLevel(finalAlert);
            locked.setAutopilotHalted(finalHalt ? 1 : 0);
            locked.setDiagnosisJson(json.write(diagnosis));
            locked.setUpdatedAt(LocalDateTime.now());
            goldenDriftMapper.updateById(locked);

            if ("CIRCUIT_TRIP".equals(finalAlert)) {
                if (finalHalt && autonomyPolicyMapper != null) {
                    AutonomyGovernancePolicyEntity policy =
                            autonomyPolicyMapper.selectByProjectForUpdate(projectId);
                    if (policy != null && !Objects.equals(policy.getEnabled(), 0)) {
                        policy.setEnabled(0);
                        policy.setPolicyVersion((policy.getPolicyVersion() == null ? 1 : policy.getPolicyVersion()) + 1);
                        policy.setUpdateTime(LocalDateTime.now());
                        autonomyPolicyMapper.updateById(policy);
                    }
                }
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("episodeNo", episodeNo);
                payload.put("baselineEpisodeNo", baselineEp);
                payload.put("paletteHistogramDrift", Phase4bSafeZoneAndRetentionHelper.round4(finalPalette));
                payload.put("identityFeatureDrift", Phase4bSafeZoneAndRetentionHelper.round4(finalIdentity));
                payload.put("personaSpeechDrift", Phase4bSafeZoneAndRetentionHelper.round4(finalPersona));
                payload.put("compositeDriftScore", Phase4bSafeZoneAndRetentionHelper.round4(finalComposite));
                payload.put("autopilotHalted", finalHalt);
                payload.put("characterAudits", audits);
                decisions.submit(projectId, "分集连续性高风险", "请核对角色知情权、声线和道具后重新质检", payload, actorId);
                payload.put("actorId", actorId);
                eventOutboxService.publishEvent(
                        projectId, null, Phase2bEventTypes.GOLDEN_DRIFT_CIRCUIT_TRIPPED,
                        "goldenDriftAudit", locked.getId(), payload);
            }
            return toDriftView(locked);
        });
    }

    public List<GoldenDriftAuditView> listGoldenDriftAudits(Long projectId) {
        return goldenDriftMapper.selectList(Wrappers.<GoldenDriftAuditEntity>lambdaQuery()
                        .eq(GoldenDriftAuditEntity::getProjectId, projectId)
                        .orderByAsc(GoldenDriftAuditEntity::getEpisodeNo))
                .stream().map(this::toDriftView).toList();
    }

    public DeadEndMemoryView recordDeadEndMemory(Long projectId, DeadEndMemoryRequest req) {
        if (req == null) {
            throw SupervisionException.invalid("死胡同记忆参数不能为空");
        }
        CanonicalTargetKey.DirtyTargetRef ref = ownershipHelper.validateCanonicalTargetOwnership(
                projectId, req.scopeTargetKey());
        String scopeKey = ref.canonicalKey();
        String stageCode = normalizeStageCode(req.stageCode());
        if (req.failedMutationSummary() == null || req.failedMutationSummary().isBlank()) {
            throw SupervisionException.invalid("failedMutationSummary 不能为空");
        }
        if (req.rejectionCode() == null || req.rejectionCode().isBlank()) {
            throw SupervisionException.invalid("rejectionCode 不能为空");
        }
        if (req.avoidanceDirective() == null || req.avoidanceDirective().isBlank()) {
            throw SupervisionException.invalid("avoidanceDirective 不能为空");
        }
        String summary = req.failedMutationSummary().trim();
        String rejectionCode = req.rejectionCode().trim().toUpperCase(Locale.ROOT);
        String directive = req.avoidanceDirective().trim();
        String sigHash = (req.signatureHash() != null && !req.signatureHash().isBlank())
                ? req.signatureHash().trim().toLowerCase(Locale.ROOT)
                : Phase4bSafeZoneAndRetentionHelper.sha256Hex(
                        stageCode + "|" + rejectionCode + "|" + summary.toLowerCase(Locale.ROOT));

        // 事务外预初始化死胡同记录行，杜绝加锁事务内嵌套 REQUIRES_NEW
        deadEndMapper.insertIgnoreIfAbsent(projectId, scopeKey, stageCode, sigHash, summary, rejectionCode, directive);
        return runInTransaction(() -> {
            DeadEndMemoryEntity locked = deadEndMapper.selectForUpdate(projectId, scopeKey, sigHash);
            locked.setStageCode(stageCode);
            locked.setFailedMutationSummary(summary);
            locked.setRejectionCode(rejectionCode);
            locked.setAvoidanceDirective(directive);
            locked.setHitCount((locked.getHitCount() == null ? 0 : locked.getHitCount()) + 1);
            locked.setActive(1);
            locked.setUpdatedAt(LocalDateTime.now());
            deadEndMapper.updateById(locked);
            return toDeadEndView(locked);
        });
    }

    public List<DeadEndMemoryView> listDeadEndMemories(Long projectId, String scopeTargetKey,
                                                       String stageCode, boolean activeOnly) {
        var query = Wrappers.<DeadEndMemoryEntity>lambdaQuery()
                .eq(DeadEndMemoryEntity::getProjectId, projectId);
        if (scopeTargetKey != null && !scopeTargetKey.isBlank()) {
            query.eq(DeadEndMemoryEntity::getScopeTargetKey, ownershipHelper.formatCanonicalKey(scopeTargetKey));
        }
        if (stageCode != null && !stageCode.isBlank()) {
            query.eq(DeadEndMemoryEntity::getStageCode, normalizeStageCode(stageCode));
        }
        if (activeOnly) {
            query.eq(DeadEndMemoryEntity::getActive, 1);
        }
        query.orderByDesc(DeadEndMemoryEntity::getHitCount)
                .orderByDesc(DeadEndMemoryEntity::getUpdatedAt);
        return deadEndMapper.selectList(query).stream().map(this::toDeadEndView).toList();
    }

    private Map<String, Object> buildCompressedContext(Long projectId, String stageCode,
                                                       String scopeTargetKey, Integer episodeNo,
                                                       int tokenBudget) {
        Map<String, Object> ctx = new LinkedHashMap<>();
        ctx.put("stageCode", stageCode);
        ctx.put("scopeTargetKey", scopeTargetKey);
        ctx.put("tokenBudget", tokenBudget);

        List<String> avoidances = new ArrayList<>();
        for (DeadEndMemoryEntity mem : deadEndMapper.selectList(
                Wrappers.<DeadEndMemoryEntity>lambdaQuery()
                        .eq(DeadEndMemoryEntity::getProjectId, projectId)
                        .eq(DeadEndMemoryEntity::getActive, 1)
                        .orderByDesc(DeadEndMemoryEntity::getHitCount)
                        .last("LIMIT 12"))) {
            if (scopeTargetKey.equals(mem.getScopeTargetKey()) || stageCode.equals(mem.getStageCode())) {
                avoidances.add("[" + mem.getRejectionCode() + " x" + mem.getHitCount() + "] "
                        + mem.getAvoidanceDirective());
            }
        }
        ctx.put("deadEndAvoidances", avoidances);

        List<Map<String, Object>> entryStates = new ArrayList<>();
        var stateQuery = Wrappers.<WorldStateSnapshotEntity>lambdaQuery()
                .eq(WorldStateSnapshotEntity::getProjectId, projectId)
                .eq(WorldStateSnapshotEntity::getBoundaryType, "ENTRY");
        if (episodeNo != null && episodeNo > 0) {
            stateQuery.eq(WorldStateSnapshotEntity::getEpisodeNo, episodeNo);
        }
        stateQuery.orderByDesc(WorldStateSnapshotEntity::getEpisodeNo).last("LIMIT 10");
        for (WorldStateSnapshotEntity snap : worldStateMapper.selectList(stateQuery)) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("episodeNo", snap.getEpisodeNo());
            item.put("entityKey", snap.getEntityKey());
            item.put("location", snap.getLocationSceneCode());
            item.put("injury", snap.getInjuryStateTag());
            item.put("props", readSortedStringList(snap.getPropInventoryJson()));
            entryStates.add(item);
        }
        ctx.put("worldStateEntry", entryStates);

        List<String> bibleSummaries = new ArrayList<>();
        if (bibleVariantMapper != null) {
            for (BibleCharacterVariantEntity v : bibleVariantMapper.selectList(
                    Wrappers.<BibleCharacterVariantEntity>lambdaQuery()
                            .eq(BibleCharacterVariantEntity::getProjectId, projectId)
                            .eq(BibleCharacterVariantEntity::getActive, 1)
                            .last("LIMIT 6"))) {
                bibleSummaries.add(v.getVariantCode() + ":" + v.getVariantName());
            }
        }
        ctx.put("bibleVariants", bibleSummaries);

        List<String> recipeSummaries = new ArrayList<>();
        if (shotRecipeMapper != null) {
            for (ShotRecipeEntity r : shotRecipeMapper.selectList(
                    Wrappers.<ShotRecipeEntity>lambdaQuery()
                            .eq(ShotRecipeEntity::getProjectId, projectId)
                            .eq(ShotRecipeEntity::getActive, 1)
                            .orderByDesc(ShotRecipeEntity::getWinRateScore)
                            .last("LIMIT 5"))) {
                recipeSummaries.add(r.getTitle() + "(" + r.getFramingScale() + ")");
            }
        }
        ctx.put("topRecipes", recipeSummaries);

        List<String> aestheticRules = new ArrayList<>();
        if (aestheticMemoryMapper != null) {
            for (AestheticMemoryEntity m : aestheticMemoryMapper.selectList(
                    Wrappers.<AestheticMemoryEntity>lambdaQuery()
                            .eq(AestheticMemoryEntity::getProjectId, projectId)
                            .eq(AestheticMemoryEntity::getActive, 1)
                            .last("LIMIT 5"))) {
                aestheticRules.add(m.getTitle());
            }
        }
        ctx.put("aestheticHighlights", aestheticRules);

        // 闭环 I：自动聚合注入 Phase 4A 机位感知参考包、前置 Table Read 审批与时长摘要、Phase 4B 防流失策略建议
        CanonicalTargetKey.DirtyTargetRef scopeRef = CanonicalTargetKey.parse(scopeTargetKey);
        Long resolvedEpisodeId = null;
        if (TargetKinds.SHOT.equals(scopeRef.targetKind())) {
            if (storyboardItemMapper != null) {
                StoryboardItem shot = storyboardItemMapper.selectById(scopeRef.targetId());
                if (shot != null) {
                    resolvedEpisodeId = shot.getStoryboardEpisodeId();
                }
            }
            if (shotRefPackMapper != null) {
                ShotReferencePackEntity refPack = shotRefPackMapper.selectOne(
                        Wrappers.<ShotReferencePackEntity>lambdaQuery()
                                .eq(ShotReferencePackEntity::getProjectId, projectId)
                                .eq(ShotReferencePackEntity::getShotId, scopeRef.targetId())
                                .last("LIMIT 1"));
                if (refPack != null) {
                    Map<String, Object> rp = new LinkedHashMap<>();
                    rp.put("shotId", refPack.getShotId());
                    rp.put("cameraAzimuthDeg", refPack.getCameraAzimuthDeg());
                    rp.put("shotScaleCode", refPack.getShotScaleCode());
                    rp.put("readinessPassed", Integer.valueOf(1).equals(refPack.getReadinessPassed()));
                    rp.put("photobashedHeadPlateMediaId", refPack.getPhotobashedHeadPlateMediaId());
                    rp.put("photobashedTailPlateMediaId", refPack.getPhotobashedTailPlateMediaId());
                    rp.put("selectedSlotBindings", refPack.getSelectedSlotBindingsJson() == null
                            ? List.of()
                            : json.read(refPack.getSelectedSlotBindingsJson(), MAP_TYPE_LIST));
                    ctx.put("viewAwareRefPack", rp);
                }
            }
        } else if (TargetKinds.STORYBOARD_EPISODE.equals(scopeRef.targetKind())
                || TargetKinds.SCRIPT_EPISODE.equals(scopeRef.targetKind())) {
            resolvedEpisodeId = scopeRef.targetId();
        }

        if (tableReadSessionMapper != null) {
            var trQuery = Wrappers.<TableReadSessionEntity>lambdaQuery()
                    .eq(TableReadSessionEntity::getProjectId, projectId);
            if (resolvedEpisodeId != null) {
                trQuery.eq(TableReadSessionEntity::getEpisodeId, resolvedEpisodeId);
            }
            trQuery.orderByDesc(TableReadSessionEntity::getUpdatedAt).last("LIMIT 1");
            TableReadSessionEntity tr = tableReadSessionMapper.selectOne(trQuery);
            if (tr != null) {
                Map<String, Object> trSummary = new LinkedHashMap<>();
                trSummary.put("episodeId", tr.getEpisodeId());
                trSummary.put("lineCount", tr.getLineCount());
                trSummary.put("totalDurationMs", tr.getTotalDurationMs());
                trSummary.put("overlapInterruptCount", tr.getOverlapInterruptCount());
                trSummary.put("emotionMismatchCount", tr.getEmotionMismatchCount());
                trSummary.put("gatePassed", Integer.valueOf(1).equals(tr.getGatePassed()));
                trSummary.put("humanApproved", dependencies.approved(tr));
                trSummary.put("renderedAudioMediaId", tr.getRenderedAudioMediaId());
                ctx.put("tableReadReadiness", trSummary);
            }
        }

        if (releaseRetentionService != null) {
            ReleasePackagerAndRetentionFlywheelService.PlaybookRecommendationView playbook =
                    releaseRetentionService.getRetentionPlaybookRecommendations(projectId, resolvedEpisodeId);
            if (playbook.totalAnalyzedShots() == 0 && resolvedEpisodeId != null) {
                playbook = releaseRetentionService.getRetentionPlaybookRecommendations(projectId, null);
            }
            if (playbook.totalAnalyzedShots() > 0) {
                Map<String, Object> pb = new LinkedHashMap<>();
                pb.put("totalAnalyzedShots", playbook.totalAnalyzedShots());
                pb.put("viralHookCount", playbook.viralHookCount());
                pb.put("dropOffSpikeCount", playbook.dropOffSpikeCount());
                pb.put("dragZoneCount", playbook.dragZoneCount());
                pb.put("recommendations", playbook.recommendations().stream().limit(5).toList());
                ctx.put("retentionPlaybook", pb);
            }
        }

        return ctx;
    }

    // 以 UTF-8 字节数 / 2 向上取整估算 Token。最后一次复验包含裁剪标记和摘要本身。
    Map<String, Object> boundContext(Map<String, Object> ctx, int maxBytes, int maxEstimatedTokens) {
        int limit = Math.min(maxBytes, Math.multiplyExact(maxEstimatedTokens, 2));
        var result = new LinkedHashMap<>(ctx);
        result.put("truncated", false);
        result.put("trimmedForTokenBudget", false);
        var omitted = new ArrayList<String>();
        for (String key : List.of("aestheticHighlights", "topRecipes", "bibleVariants", "retentionPlaybook",
                "worldStateEntry", "viewAwareRefPack", "deadEndAvoidances", "tableReadReadiness", "scopeTargetKey")) {
            if (json.write(result).getBytes(StandardCharsets.UTF_8).length <= limit) {
                return result;
            }
            if (result.remove(key) != null) {
                result.put("truncated", true);
                result.put("trimmedForTokenBudget", true);
                omitted.add(key);
                result.put("remainingSummary", omitted);
            }
        }
        if (json.write(result).getBytes(StandardCharsets.UTF_8).length > limit) {
            result.clear();
            result.put("truncated", true);
            result.put("trimmedForTokenBudget", true);
            result.put("remainingSummary", ctx.size());
            if (json.write(result).getBytes(StandardCharsets.UTF_8).length > limit) {
                throw SupervisionException.invalid("上下文预算不足，请提高预算");
            }
        }
        return result;
    }

    private static final TypeReference<List<Map<String, Object>>> MAP_TYPE_LIST = new TypeReference<>() {
    };

    private void validateOptionalOwnedVariant(Long projectId, Long variantId, String fieldName) {
        if (variantId == null) {
            return;
        }
        if (variantId <= 0) {
            throw SupervisionException.invalid(fieldName + " 必须为正整数");
        }
        if (bibleVariantMapper == null) {
            return;
        }
        BibleCharacterVariantEntity variant = bibleVariantMapper.selectById(variantId);
        if (variant == null) {
            throw SupervisionException.notFound(fieldName + " 对应的角色变体不存在: " + variantId);
        }
        ownershipHelper.requireProjectMatch(projectId, variant.getProjectId(), "角色变体", variantId);
    }

    private BufferedImage loadStillOrVideoFrame(Path file, Path subDir) throws IOException {
        try {
            BufferedImage direct = ImageIO.read(file.toFile());
            if (direct != null) {
                return direct;
            }
        } catch (IOException ignored) {
            // 非图片容器时回退 FFprobe/FFmpeg 抽取视频关键帧
        }
        Files.createDirectories(subDir);
        Phase2aManagedMediaHelper.ProbeSummary probe = mediaHelper.probeFile(file);
        double duration = probe.durationSec() > 0 ? probe.durationSec() : 1.0;
        return safeZoneHelper.extractKeyframesFromVideo(file, duration, 1, subDir).getFirst().image();
    }

    private double compare(long projectId, String baselineMediaId, String candidateMediaId,
                           CanvasActor actor, Map<String, Object> diagnosis) {
        MediaIoBoundary.requireOutsideTransaction();
        Path workDir = null;
        Path baseTemp = null;
        Path candTemp = null;
        try {
            workDir = Files.createTempDirectory("afv-p4b-drift-");
            baseTemp = mediaHelper.copyManagedMediaToTemp(projectId, baselineMediaId, actor, "afv-p4b-base-", ".bin");
            candTemp = mediaHelper.copyManagedMediaToTemp(projectId, candidateMediaId, actor, "afv-p4b-cand-", ".bin");
            BufferedImage baseImg = loadStillOrVideoFrame(baseTemp, workDir.resolve("base"));
            BufferedImage candImg = loadStillOrVideoFrame(candTemp, workDir.resolve("cand"));
            Phase4bSafeZoneAndRetentionHelper.PaletteDriftMetrics metrics =
                    safeZoneHelper.computePaletteHistogramDrift(baseImg, candImg);
            diagnosis.put("rgbL1Distance", metrics.rgbL1Distance());
            diagnosis.put("lumaWasserstein", metrics.lumaWasserstein());
            diagnosis.put("saturationL1Distance", metrics.saturationL1Distance());
            return metrics.paletteHistogramDrift();
        } catch (IOException ex) {
            throw new SupervisionException(422, "DRIFT_MEDIA_IO_ERROR",
                    "黄金基准帧对比失败: " + ex.getMessage(), Map.of());
        } finally {
            mediaHelper.deleteQuietly(baseTemp);
            mediaHelper.deleteQuietly(candTemp);
            deleteDirectoryQuietly(workDir);
        }
    }

    public void requireEpisodeContinuity(long project, long episode, CanvasActor actor) {
        var row = ownershipHelper.requireOwnedStoryboardEpisode(project, episode);
        var result = evaluateGoldenDrift(project, new EvaluateGoldenDriftRequest(row.getEpisodeNumber(),
                1, null, null, null, List.of(), List.of(), null, true, episode, null), actor);
        if (result.autopilotHalted()) {
            throw new SupervisionException(409, "GOLDEN_DRIFT_BLOCKED", "本集连续性检查未通过，请先处理待决事项",
                    Map.of("episodeId", episode, "auditId", result.id()));
        }
    }

    private double computePersonaSpeechDrift(List<String> dialogueLines, List<String> forbiddenPhrases,
                                             Map<String, Object> diagnosis) {
        if (dialogueLines == null || dialogueLines.isEmpty()
                || forbiddenPhrases == null || forbiddenPhrases.isEmpty()) {
            diagnosis.put("personaViolations", List.of());
            return 0.0;
        }
        List<String> violations = new ArrayList<>();
        int violatedLines = 0;
        int totalLines = 0;
        for (String line : dialogueLines) {
            if (line == null || line.isBlank()) {
                continue;
            }
            totalLines++;
            boolean hit = false;
            for (String phrase : forbiddenPhrases) {
                if (phrase != null && !phrase.isBlank() && line.contains(phrase.trim())) {
                    violations.add(phrase.trim());
                    hit = true;
                }
            }
            if (hit) {
                violatedLines++;
            }
        }
        diagnosis.put("personaViolations", violations);
        return totalLines == 0 ? 0.0 : Phase4bSafeZoneAndRetentionHelper.clamp01((double) violatedLines / totalLines);
    }

    private <T> T runInTransaction(Supplier<T> action) {
        if (transactionManager == null) {
            return action.get();
        }
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return template.execute(status -> action.get());
    }

    private String computeWorldStateHash(String entityKey, String location, Long variantId,
                                         String injuryTag, List<String> props,
                                         Map<String, Integer> tension, String timelineMarker) {
        Map<String, Object> canonical = new TreeMap<>();
        canonical.put("entityKey", entityKey);
        canonical.put("locationSceneCode", trimOrNull(location));
        canonical.put("activeVariantId", variantId);
        canonical.put("injuryStateTag", normalizeInjuryTag(injuryTag));
        canonical.put("propInventory", normalizeSortedList(props));
        canonical.put("relationshipTension", new TreeMap<>(tension == null ? Map.of() : tension));
        canonical.put("timelineMarker", trimOrNull(timelineMarker));
        return Phase4bSafeZoneAndRetentionHelper.sha256Hex(json.write(canonical));
    }

    private String normalizeStageCode(String raw) {
        if (raw == null || raw.isBlank()) {
            throw SupervisionException.invalid("stageCode 不能为空");
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (!STAGE_CURATED_TOOLS.containsKey(upper)) {
            throw SupervisionException.invalid("不支持的工序编码 stageCode: " + raw);
        }
        return upper;
    }

    private String normalizeInjuryTag(String raw) {
        if (raw == null || raw.isBlank()) {
            return "HEALTHY";
        }
        return raw.trim().toUpperCase(Locale.ROOT);
    }

    private String trimOrNull(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return raw.trim();
    }

    private List<String> normalizeSortedList(List<String> input) {
        if (input == null || input.isEmpty()) {
            return List.of();
        }
        TreeSet<String> sorted = new TreeSet<>();
        for (String item : input) {
            if (item != null && !item.isBlank()) {
                sorted.add(CanonicalTargetKey.normalizeProp(item));
            }
        }
        return new ArrayList<>(sorted);
    }

    private List<String> readStringList(String rawJson) {
        if (rawJson == null || rawJson.isBlank()) {
            return List.of();
        }
        List<String> parsed = json.read(rawJson, STRING_LIST);
        return parsed == null ? List.of() : parsed;
    }

    private List<String> readSortedStringList(String rawJson) {
        return normalizeSortedList(readStringList(rawJson));
    }

    private Map<String, Integer> readSortedIntMap(String rawJson) {
        if (rawJson == null || rawJson.isBlank()) {
            return Map.of();
        }
        Map<String, Integer> parsed = json.read(rawJson, INT_MAP_TYPE);
        return parsed == null ? Map.of() : new TreeMap<>(parsed);
    }

    private Map<String, Object> readMap(String rawJson) {
        if (rawJson == null || rawJson.isBlank()) {
            return Map.of();
        }
        Map<String, Object> parsed = json.read(rawJson, MAP_TYPE);
        return parsed == null ? Map.of() : parsed;
    }

    private void deleteDirectoryQuietly(Path dir) {
        if (dir == null || !Files.exists(dir)) {
            return;
        }
        try (Stream<Path> stream = Files.walk(dir)) {
            stream.sorted(Collections.reverseOrder()).forEach(mediaHelper::deleteQuietly);
        } catch (IOException ignored) {
            // 临时目录清理不影响主流程
        }
    }

    private WorkbenchSessionView toSessionView(AgentWorkbenchSessionEntity entity) {
        return new WorkbenchSessionView(
                entity.getId(),
                entity.getProjectId(),
                entity.getRunId(),
                entity.getStageCode(),
                entity.getScopeTargetKey(),
                entity.getHolderId(),
                json.read(entity.getLeaseIdsJson(), new TypeReference<List<Long>>() {
                }),
                readStringList(entity.getCuratedToolNamesJson()),
                readStringList(entity.getGateChecklistJson()),
                entity.getTokenBudget() == null ? 2400 : entity.getTokenBudget(),
                readMap(entity.getCompressedContextJson()),
                entity.getSessionStatus(),
                entity.getCheckedOutAt(),
                entity.getCommittedAt(),
                entity.getUpdatedAt());
    }

    private WorldStateSnapshotView toSnapshotView(WorldStateSnapshotEntity entity) {
        return new WorldStateSnapshotView(
                entity.getId(),
                entity.getProjectId(),
                entity.getEpisodeNo() == null ? 0 : entity.getEpisodeNo(),
                entity.getBoundaryType(),
                entity.getEntityKey(),
                entity.getLocationSceneCode(),
                entity.getActiveVariantId(),
                normalizeInjuryTag(entity.getInjuryStateTag()),
                readSortedStringList(entity.getPropInventoryJson()),
                readSortedIntMap(entity.getRelationshipTensionJson()),
                entity.getTimelineMarker(),
                entity.getStateHash(),
                Integer.valueOf(1).equals(entity.getLocked()),
                entity.getUpdatedAt());
    }

    private GoldenDriftAuditView toDriftView(GoldenDriftAuditEntity entity) {
        return new GoldenDriftAuditView(
                entity.getId(),
                entity.getProjectId(),
                entity.getEpisodeNo() == null ? 0 : entity.getEpisodeNo(),
                entity.getBaselineEpisodeNo() == null ? 1 : entity.getBaselineEpisodeNo(),
                entity.getPaletteHistogramDrift() == null ? 0.0 : entity.getPaletteHistogramDrift().doubleValue(),
                entity.getIdentityFeatureDrift() == null ? 0.0 : entity.getIdentityFeatureDrift().doubleValue(),
                entity.getPersonaSpeechDrift() == null ? 0.0 : entity.getPersonaSpeechDrift().doubleValue(),
                entity.getCompositeDriftScore() == null ? 0.0 : entity.getCompositeDriftScore().doubleValue(),
                entity.getAlertLevel(),
                Integer.valueOf(1).equals(entity.getAutopilotHalted()),
                readMap(entity.getDiagnosisJson()),
                entity.getUpdatedAt());
    }

    private DeadEndMemoryView toDeadEndView(DeadEndMemoryEntity entity) {
        return new DeadEndMemoryView(
                entity.getId(),
                entity.getProjectId(),
                entity.getScopeTargetKey(),
                entity.getStageCode(),
                entity.getSignatureHash(),
                entity.getFailedMutationSummary(),
                entity.getRejectionCode(),
                entity.getAvoidanceDirective(),
                entity.getHitCount() == null ? 0 : entity.getHitCount(),
                Integer.valueOf(1).equals(entity.getActive()),
                entity.getUpdatedAt());
    }

    private static <T> T getIfAvailable(ObjectProvider<T> provider) {
        return provider == null ? null : provider.getIfAvailable();
    }
}

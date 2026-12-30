package com.stonewu.fusion.service.supervision.phase3b;

import com.stonewu.fusion.service.supervision.kernel.EpisodeBudgets;
import java.util.TreeMap;
import com.stonewu.fusion.service.supervision.runtime.ExecutionPrincipal;
import com.stonewu.fusion.service.supervision.kernel.RunEpochService;
import java.util.Objects;
import java.util.UUID;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.stonewu.fusion.entity.asset.AssetItem;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.phase2a.BibleCharacterVariantEntity;
import com.stonewu.fusion.entity.supervision.phase2a.BibleSceneRigEntity;
import com.stonewu.fusion.entity.supervision.phase3b.CrossEpisodeCircuitEventEntity;
import com.stonewu.fusion.entity.supervision.phase3b.SeasonBatchRunEntity;
import com.stonewu.fusion.entity.supervision.phase3b.SeasonDryRunReportEntity;
import com.stonewu.fusion.entity.supervision.phase3b.SeasonEpisodeDagNodeEntity;
import com.stonewu.fusion.mapper.asset.AssetItemMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.BibleCharacterVariantMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.BibleSceneRigMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.CrossEpisodeCircuitEventMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.SeasonBatchRunMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.SeasonDryRunReportMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.SeasonEpisodeDagNodeMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.BudgetObservabilityService;
import com.stonewu.fusion.service.supervision.CanonicalTargetKey;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetGovernanceState;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
import com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService;
import com.stonewu.fusion.service.supervision.phase2b.VariantTournamentService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 模块 3B-3：整季多集并行制片 DAG、零算力试算沙盒与跨集血缘实时熔断器。
 * 并发与死锁防护铁律：所有写操作全局严格遵循单一确定性加锁顺序：
 * afv_target_governance -> afv_season_batch_run (id ASC) -> afv_season_episode_dag_node (id ASC) -> afv_cross_episode_circuit_event。
 */
@Service
public class SeasonBatchDagAndCircuitBreakerService {
    public static final String STAGE_BIBLE_LOCK = "SEASON_BIBLE_LOCK";
    public static final String STAGE_SCRIPT_STORYBOARD = "EP_SCRIPT_STORYBOARD";
    public static final String STAGE_ANIMATIC_GATE = "EP_ANIMATIC_GATE";
    public static final String STAGE_VIDEO_GENERATION = "EP_VIDEO_GENERATION";
    public static final String STAGE_TIMELINE_SCREENING = "EP_TIMELINE_SCREENING";

    private static final List<String> EPISODE_STAGES = List.of(
            STAGE_SCRIPT_STORYBOARD, STAGE_ANIMATIC_GATE, STAGE_VIDEO_GENERATION, STAGE_TIMELINE_SCREENING);
    private static final Map<String, Integer> STAGE_ORDER = Map.of(
            STAGE_BIBLE_LOCK, 0,
            STAGE_SCRIPT_STORYBOARD, 1,
            STAGE_ANIMATIC_GATE, 2,
            STAGE_VIDEO_GENERATION, 3,
            STAGE_TIMELINE_SCREENING, 4);
    private static final Set<String> VALID_COMPLETE_STATUSES = Set.of("SUCCEEDED", "FAILED", "WAITING_HUMAN");
    private static final Set<String> FREEZABLE_NODE_STATUSES = Set.of("PENDING", "READY", "RUNNING");
    private static final int DEFAULT_UNSCRIPTED_SHOTS_PER_EP = 12;

    private static final TypeReference<List<Integer>> INT_LIST = new TypeReference<>() {
    };
    private static final TypeReference<List<Long>> LONG_LIST = new TypeReference<>() {
    };
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };
    private static final TypeReference<List<HumanStopPoint>> STOP_POINT_LIST = new TypeReference<>() {
    };

    @Autowired
    private RunEpochService epochs;
    @Autowired
    private ChargeLedgerService charges;
    @Autowired
    private EpisodeBudgets wallets;

    private final SeasonBatchRunMapper batchMapper;
    private final SeasonEpisodeDagNodeMapper nodeMapper;
    private final CrossEpisodeCircuitEventMapper circuitMapper;
    private final SeasonDryRunReportMapper dryRunMapper;
    private final ModelTierCapabilityRouterService routerService;
    private final AutonomyPolicyAndScreeningService autonomyService;
    private final BudgetObservabilityService budgetService;
    private final VariantTournamentService tournamentService;
    private final TargetGovernanceService governanceService;
    private final ReactiveEventOutboxService eventOutboxService;
    private final Phase3bOwnershipHelper ownershipHelper;
    private final AssetItemMapper assetItemMapper;
    private final BibleSceneRigMapper sceneRigMapper;
    private final BibleCharacterVariantMapper characterVariantMapper;
    private final CanvasJson json;

    @Autowired
    public SeasonBatchDagAndCircuitBreakerService(
            SeasonBatchRunMapper batchMapper,
            SeasonEpisodeDagNodeMapper nodeMapper,
            CrossEpisodeCircuitEventMapper circuitMapper,
            SeasonDryRunReportMapper dryRunMapper,
            ModelTierCapabilityRouterService routerService,
            AutonomyPolicyAndScreeningService autonomyService,
            BudgetObservabilityService budgetService,
            ObjectProvider<VariantTournamentService> tournamentServiceProvider,
            TargetGovernanceService governanceService,
            ReactiveEventOutboxService eventOutboxService,
            Phase3bOwnershipHelper ownershipHelper,
            ObjectProvider<AssetItemMapper> assetItemMapperProvider,
            ObjectProvider<BibleSceneRigMapper> sceneRigMapperProvider,
            ObjectProvider<BibleCharacterVariantMapper> characterVariantMapperProvider,
            CanvasJson json) {
        this.batchMapper = batchMapper;
        this.nodeMapper = nodeMapper;
        this.circuitMapper = circuitMapper;
        this.dryRunMapper = dryRunMapper;
        this.routerService = routerService;
        this.autonomyService = autonomyService;
        this.budgetService = budgetService;
        this.tournamentService = tournamentServiceProvider == null
                ? null : tournamentServiceProvider.getIfAvailable();
        this.governanceService = governanceService;
        this.eventOutboxService = eventOutboxService;
        this.ownershipHelper = ownershipHelper;
        this.assetItemMapper = assetItemMapperProvider == null ? null : assetItemMapperProvider.getIfAvailable();
        this.sceneRigMapper = sceneRigMapperProvider == null ? null : sceneRigMapperProvider.getIfAvailable();
        this.characterVariantMapper = characterVariantMapperProvider == null
                ? null : characterVariantMapperProvider.getIfAvailable();
        this.json = json;
    }

    public SeasonBatchDagAndCircuitBreakerService(
            SeasonBatchRunMapper batchMapper,
            SeasonEpisodeDagNodeMapper nodeMapper,
            CrossEpisodeCircuitEventMapper circuitMapper,
            SeasonDryRunReportMapper dryRunMapper,
            ModelTierCapabilityRouterService routerService,
            AutonomyPolicyAndScreeningService autonomyService,
            BudgetObservabilityService budgetService,
            ObjectProvider<VariantTournamentService> tournamentServiceProvider,
            TargetGovernanceService governanceService,
            ReactiveEventOutboxService eventOutboxService,
            Phase3bOwnershipHelper ownershipHelper,
            CanvasJson json) {
        this(batchMapper, nodeMapper, circuitMapper, dryRunMapper, routerService, autonomyService, budgetService,
                tournamentServiceProvider, governanceService, eventOutboxService, ownershipHelper,
                null, null, null, json);
    }

    public record DryRunRequest(
            List<Integer> episodeNumbers) {
    }

    public record HumanStopPoint(
            int episodeNumber,
            String gateCode,
            String description) {
    }

    public record DryRunReportView(
            Long id,
            Long projectId,
            List<Integer> episodeNumbers,
            int totalEpisodes,
            int totalShots,
            int sTierShots,
            int aTierShots,
            int bTierShots,
            int estimatedUnitsMin,
            int estimatedUnitsExpected,
            int estimatedUnitsMax,
            int availableBudgetUnits,
            Integer explorationRemainingUnits,
            Integer productionRemainingUnits,
            boolean budgetSufficient,
            List<HumanStopPoint> humanStopPoints,
            List<String> readinessWarnings,
            LocalDateTime createdAt) {
    }

    public record CreateBatchRequest(
            String batchCode,
            String title,
            List<Integer> episodeNumbers,
            Integer maxParallelEpisodes,
            Integer budgetCapUnits,
            String autonomyProfileMode,
            Map<String, List<Long>> episodeSharedAssetIds,
            Integer estimatedUnitsPerVideoStage) {
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Map<Integer, Integer> redistribute(long project, long batchId, Map<Integer, Integer> limits) {
        var pool = wallets.lockProject(project);
        var batch = batchMapper.selectByIdForUpdate(batchId);
        if (batch == null || batch.getProjectId() != project) {
            throw SupervisionException.notFound("未找到整季批次");
        }
        if (!"RUNNING".equals(batch.getStatus()) || batch.getBudgetCapUnits() == null
                || batch.getBudgetCapUnits() <= 0 || !limits.keySet().equals(Set.copyOf(parseIntList(batch.getEpisodeNumbersJson())))
                || limits.values().stream().anyMatch(n -> n == null || n < 0)) {
            throw SupervisionException.invalid("请为运行中批次的每一集填写非负额度");
        }
        if (limits.values().stream().mapToLong(Integer::longValue).sum() > batch.getBudgetCapUnits()) {
            throw EpisodeBudgets.exceeded();
        }
        wallets.allocateLocked(pool, limits);
        return limits;
    }

    public record DagNodeView(
            Long id,
            Long batchId,
            Long projectId,
            int episodeNumber,
            Long episodeId,
            String stageCode,
            String roleQueue,
            Long leaseEpoch,
            LocalDateTime heartbeatAt,
            List<Long> dependsOnNodeIds,
            List<Long> sharedAssetIds,
            List<String> sharedTargetRefs,
            String claimedByWorker,
            Long linkedRunId,
            String status,
            int estimatedUnits,
            int actualUnits,
            String freezeReason,
            LocalDateTime updatedAt) {
    }

    public record CircuitEventView(
            Long id,
            Long projectId,
            Long batchId,
            int sourceEpisodeNumber,
            String dirtyTargetKind,
            Long dirtyTargetId,
            List<Integer> affectedEpisodeNumbers,
            List<Long> frozenNodeIds,
            int preventedWasteUnits,
            String status,
            String reason,
            LocalDateTime trippedAt,
            LocalDateTime recoveredAt) {
    }

    public record SeasonBatchView(
            Long id,
            Long projectId,
            String batchCode,
            String title,
            List<Integer> episodeNumbers,
            int maxParallelEpisodes,
            Integer budgetCapUnits,
            int consumedUnits,
            String autonomyProfileMode,
            String status,
            int activeCircuitBreaks,
            int version,
            LocalDateTime createTime,
            LocalDateTime updateTime,
            List<DagNodeView> nodes,
            List<CircuitEventView> circuitEvents) {
    }

    public record ClaimNodeResult(
            boolean claimed,
            String skipReason,
            DagNodeView node, Long attempt, String leaseToken, Long runEpoch, LocalDateTime expiresAt, Long leaseEpoch) {
        private ClaimNodeResult(boolean claimed, String reason, DagNodeView node) {
            this(claimed, reason, node, null, null, null, null, null);
        }
    }

    public record CompleteNodeRequest(
            String status,
            Integer actualUnits,
            Long linkedRunId,
            String workerId, Long attempt, String leaseToken, Long runEpoch, Long leaseEpoch) {
        public CompleteNodeRequest(String status, Integer actualUnits, Long linkedRunId, String workerId,
                                   Long attempt, String leaseToken, Long runEpoch) {
            this(status, actualUnits, linkedRunId, workerId, attempt, leaseToken, runEpoch, attempt);
        }
    }

    public record TripCircuitRequest(
            Integer sourceEpisodeNumber,
            String dirtyTargetKind,
            Long dirtyTargetId,
            String reason,
            Boolean markTargetDirty) {
    }

    public record RecoverCircuitRequest(
            Long circuitEventId,
            String reason) {
    }

    /**
     * 开工前零算力试算沙盒：全程零扣费、零副作用写入业务账本，仅输出算力区间、必审停靠点与风险告警。
     */
    @Transactional(rollbackFor = Exception.class)
    public DryRunReportView simulateDryRun(Long projectId, DryRunRequest req) {
        List<Integer> episodes = normalizeEpisodeNumbers(req == null ? null : req.episodeNumbers());
        List<StoryboardEpisode> projectEpisodes = ownershipHelper.findProjectStoryboardEpisodes(projectId);
        Map<Integer, StoryboardEpisode> byNumber = new HashMap<>();
        for (StoryboardEpisode ep : projectEpisodes) {
            if (ep.getEpisodeNumber() != null) {
                byNumber.putIfAbsent(ep.getEpisodeNumber(), ep);
            }
        }

        AutonomyPolicyAndScreeningService.PolicyView policy = autonomyService.getPolicy(projectId);
        var profiles = routerService.listProfiles(projectId);
        double sUnit = findAvgUnitPerShot(profiles, "H3_FLAGSHIP", 3.5, 3.0);
        double aUnit = findAvgUnitPerShot(profiles, "H3_STANDARD", 3.5, 1.0);
        double bUnit = findAvgUnitPerShot(profiles, "PARALLAX_25D_FFMPEG", 3.5, 1.0);

        int totalShots = 0;
        int sShots = 0;
        int aShots = 0;
        int bShots = 0;
        List<HumanStopPoint> stopPoints = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        stopPoints.add(new HumanStopPoint(0, "BIBLE_LOCK", "全季剧集圣经与角色变体定妆锁稿（解锁多集并行扇出）"));

        for (int epNum : episodes) {
            StoryboardEpisode ep = byNumber.get(epNum);
            List<StoryboardItem> items = ep == null
                    ? List.of()
                    : ownershipHelper.findProjectStoryboardItemsByEpisode(projectId, ep.getId());
            if (items.isEmpty()) {
                totalShots += DEFAULT_UNSCRIPTED_SHOTS_PER_EP;
                sShots += 2;
                aShots += 6;
                bShots += 4;
                warnings.add("第 " + epNum + " 集尚未拆镜，已按漫剧标准密度（12 镜：2 S / 6 A / 4 B）估算");
            } else {
                totalShots += items.size();
                for (int i = 0; i < items.size(); i++) {
                    StoryboardItem item = items.get(i);
                    boolean hasDlg = item.getDialogue() != null && !item.getDialogue().isBlank();
                    String content = item.getContent() == null ? "" : item.getContent().toLowerCase(Locale.ROOT);
                    if (i < 2 || content.contains("高潮") || content.contains("打斗") || content.contains("爆发")) {
                        sShots++;
                    } else if (!hasDlg && (content.contains("空镜") || content.contains("道具") || content.contains("特写"))) {
                        bShots++;
                    } else {
                        aShots++;
                    }
                }
            }
            for (String gate : policy.mandatoryHumanGates()) {
                if (!"BIBLE_LOCK".equals(gate)) {
                    stopPoints.add(new HumanStopPoint(epNum, gate, "第 " + epNum + " 集必审停靠点：" + gate));
                }
            }
            if (policy.sTierRequireHuman()) {
                stopPoints.add(new HumanStopPoint(epNum, "S_TIER_PICK", "第 " + epNum + " 集 S 级旗舰镜头赛马选优"));
            }
        }

        double expectedRaw = sShots * sUnit + aShots * aUnit + bShots * bUnit;
        int estMin = Math.max(0, (int) Math.floor(expectedRaw * 0.72));
        int estExpected = Math.max(0, (int) Math.round(expectedRaw));
        int estMax = Math.max(estExpected, (int) Math.ceil(expectedRaw * 1.35));

        BudgetObservabilityService.BudgetStatus budget = budgetService.getBudgetStatus(projectId);
        int availableUnits = Math.max(0, budget.remainingUnits());
        Integer expRemain = null;
        Integer prodRemain = null;
        if (tournamentService != null) {
            var pools = tournamentService.getBudgetPoolStatus(projectId);
            expRemain = pools.explorationRemaining();
            prodRemain = pools.productionRemaining();
        }
        boolean sufficient = availableUnits >= estExpected;
        if (!sufficient) {
            warnings.add("可用预算 " + availableUnits + " 低于预期消耗 " + estExpected
                    + "，建议先行提额或启用 B 级 2.5D 静帧微动降本");
        }

        SeasonDryRunReportEntity entity = SeasonDryRunReportEntity.builder()
                .projectId(projectId)
                .episodeNumbersJson(json.write(episodes))
                .totalEpisodes(episodes.size())
                .totalShots(totalShots)
                .sTierShots(sShots)
                .aTierShots(aShots)
                .bTierShots(bShots)
                .estimatedUnitsMin(estMin)
                .estimatedUnitsExpected(estExpected)
                .estimatedUnitsMax(estMax)
                .availableBudgetUnits(availableUnits)
                .budgetSufficient(sufficient ? 1 : 0)
                .humanStopPointsJson(json.write(stopPoints))
                .readinessWarningsJson(json.write(warnings))
                .createdAt(LocalDateTime.now())
                .build();
        dryRunMapper.insert(entity);

        return new DryRunReportView(
                entity.getId(), projectId, episodes, episodes.size(), totalShots,
                sShots, aShots, bShots, estMin, estExpected, estMax,
                availableUnits, expRemain, prodRemain, sufficient,
                stopPoints, warnings, entity.getCreatedAt());
    }

    public List<DryRunReportView> listDryRunReports(Long projectId, int limit) {
        return dryRunMapper.selectList(Wrappers.<SeasonDryRunReportEntity>lambdaQuery()
                        .eq(SeasonDryRunReportEntity::getProjectId, projectId)
                        .orderByDesc(SeasonDryRunReportEntity::getId)
                        .last("LIMIT " + Math.min(Math.max(limit, 1), 20)))
                .stream()
                .map(e -> new DryRunReportView(
                        e.getId(),
                        e.getProjectId(),
                        parseIntList(e.getEpisodeNumbersJson()),
                        safeInt(e.getTotalEpisodes()),
                        safeInt(e.getTotalShots()),
                        safeInt(e.getSTierShots()),
                        safeInt(e.getATierShots()),
                        safeInt(e.getBTierShots()),
                        safeInt(e.getEstimatedUnitsMin()),
                        safeInt(e.getEstimatedUnitsExpected()),
                        safeInt(e.getEstimatedUnitsMax()),
                        safeInt(e.getAvailableBudgetUnits()),
                        null, null,
                        e.getBudgetSufficient() != null && e.getBudgetSufficient() == 1,
                        e.getHumanStopPointsJson() == null ? List.of() : json.read(e.getHumanStopPointsJson(), STOP_POINT_LIST),
                        parseStringList(e.getReadinessWarningsJson()),
                        e.getCreatedAt()))
                .toList();
    }

    /**
     * 创建并启动整季多集并行制片 DAG 批次：
     * SEASON_BIBLE_LOCK 为全季根节点；解锁后各集并行扇出，且第 N+1 集 EP_VIDEO_GENERATION 显式依赖第 N 集 EP_SCRIPT_STORYBOARD。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public SeasonBatchView createAndStartBatch(Long projectId, CreateBatchRequest req) {
        if (req == null || req.batchCode() == null || req.batchCode().isBlank()) {
            throw SupervisionException.invalid("batchCode 不能为空");
        }
        String batchCode = req.batchCode().trim();
        List<Integer> episodes = normalizeEpisodeNumbers(req.episodeNumbers());
        int maxParallel = req.maxParallelEpisodes() == null ? 3 : Math.min(Math.max(req.maxParallelEpisodes(), 1), 10);
        int videoEstUnits = req.estimatedUnitsPerVideoStage() == null
                ? 240 : Math.max(0, req.estimatedUnitsPerVideoStage());
        String autonomyMode = (req.autonomyProfileMode() == null || req.autonomyProfileMode().isBlank())
                ? autonomyService.getPolicy(projectId).profileMode()
                : req.autonomyProfileMode().trim().toUpperCase(Locale.ROOT);
        if (!AutonomyPolicyAndScreeningService.VALID_PROFILE_MODES.contains(autonomyMode)) {
            throw SupervisionException.invalid("不支持的自动驾驶模式: " + autonomyMode);
        }

        // 校验所有外部传入的共享资产归属当前项目
        Map<Integer, List<Long>> explicitShared = new HashMap<>();
        if (req.episodeSharedAssetIds() != null) {
            for (Map.Entry<String, List<Long>> entry : req.episodeSharedAssetIds().entrySet()) {
                int epNum;
                try {
                    epNum = Integer.parseInt(entry.getKey().trim());
                } catch (NumberFormatException ex) {
                    throw SupervisionException.invalid("episodeSharedAssetIds 集号键无效: " + entry.getKey());
                }
                List<Long> assetIds = entry.getValue() == null ? List.of() : entry.getValue();
                ownershipHelper.verifyAssetListOwnership(projectId, assetIds, "共享资产");
                explicitShared.put(epNum, assetIds.stream().distinct().toList());
            }
        }

        Map<Integer, StoryboardEpisode> epByNum = new HashMap<>();
        for (StoryboardEpisode ep : ownershipHelper.findProjectStoryboardEpisodes(projectId)) {
            if (ep.getEpisodeNumber() != null) {
                epByNum.putIfAbsent(ep.getEpisodeNumber(), ep);
            }
        }

        LocalDateTime now = LocalDateTime.now();
        if (req.budgetCapUnits() != null && req.budgetCapUnits() < 0) {
            throw SupervisionException.invalid("整季预算不能为负数");
        }
        if (req.budgetCapUnits() != null && req.budgetCapUnits() > 0) {
            var allocations = new TreeMap<Integer, Integer>();
            int each = req.budgetCapUnits() / episodes.size();
            int remainder = req.budgetCapUnits() % episodes.size();
            for (var episode : episodes) {
                allocations.put(episode, each + (remainder-- > 0 ? 1 : 0));
            }
            wallets.allocate(projectId, allocations);
        }
        SeasonBatchRunEntity batch = SeasonBatchRunEntity.builder()
                .projectId(projectId)
                .batchCode(batchCode)
                .title((req.title() == null || req.title().isBlank()) ? "整季批次 " + batchCode : req.title().trim())
                .episodeNumbersJson(json.write(episodes))
                .maxParallelEpisodes(maxParallel)
                .budgetCapUnits(req.budgetCapUnits())
                .consumedUnits(0)
                .autonomyProfileMode(autonomyMode)
                .status("RUNNING")
                .activeCircuitBreaks(0)
                .version(0)
                .createTime(now)
                .updateTime(now)
                .build();
        try {
            batchMapper.insert(batch);
        } catch (DuplicateKeyException dup) {
            throw SupervisionException.invalid("batchCode 已存在: " + batchCode);
        }

        // 全季根节点
        SeasonEpisodeDagNodeEntity root = SeasonEpisodeDagNodeEntity.builder()
                .batchId(batch.getId())
                .projectId(projectId)
                .episodeNumber(0)
                .stageCode(STAGE_BIBLE_LOCK).roleQueue(queue(STAGE_BIBLE_LOCK))
                .dependsOnNodeIdsJson(json.write(List.of()))
                .sharedAssetIdsJson(json.write(List.of()))
                .status("READY")
                .estimatedUnits(0)
                .actualUnits(0)
                .updatedAt(now)
                .build();
        nodeMapper.insert(root);

        Map<Integer, Map<String, SeasonEpisodeDagNodeEntity>> createdByEp = new LinkedHashMap<>();
        // 第一遍创建全部节点以获得自增 ID
        for (int epNum : episodes) {
            StoryboardEpisode ep = epByNum.get(epNum);
            List<String> sharedTargetRefs = resolveSharedTargetRefsForEpisode(
                    projectId, ep, explicitShared.get(epNum));
            Map<String, SeasonEpisodeDagNodeEntity> stageMap = new LinkedHashMap<>();
            for (String stage : EPISODE_STAGES) {
                int estUnits = switch (stage) {
                    case STAGE_VIDEO_GENERATION -> videoEstUnits;
                    case STAGE_ANIMATIC_GATE -> 15;
                    case STAGE_TIMELINE_SCREENING -> 10;
                    default -> 20;
                };
                SeasonEpisodeDagNodeEntity node = SeasonEpisodeDagNodeEntity.builder()
                        .batchId(batch.getId())
                        .projectId(projectId)
                        .episodeNumber(epNum)
                        .episodeId(ep == null ? null : ep.getId())
                        .stageCode(stage).roleQueue(queue(stage))
                        .dependsOnNodeIdsJson(json.write(List.of()))
                        .sharedAssetIdsJson(json.write(sharedTargetRefs))
                        .status("PENDING")
                        .estimatedUnits(estUnits)
                        .actualUnits(0)
                        .updatedAt(now)
                        .build();
                nodeMapper.insert(node);
                stageMap.put(stage, node);
            }
            createdByEp.put(epNum, stageMap);
        }

        // 第二遍填充 DAG 拓扑依赖（含跨集衔接依赖：E[i].EP_VIDEO_GENERATION 依赖 E[i-1].EP_SCRIPT_STORYBOARD）
        for (int i = 0; i < episodes.size(); i++) {
            int epNum = episodes.get(i);
            Map<String, SeasonEpisodeDagNodeEntity> cur = createdByEp.get(epNum);
            updateDeps(cur.get(STAGE_SCRIPT_STORYBOARD), List.of(root.getId()));
            updateDeps(cur.get(STAGE_ANIMATIC_GATE), List.of(cur.get(STAGE_SCRIPT_STORYBOARD).getId()));

            List<Long> videoDeps = new ArrayList<>();
            videoDeps.add(cur.get(STAGE_ANIMATIC_GATE).getId());
            if (i > 0) {
                int prevEpNum = episodes.get(i - 1);
                videoDeps.add(createdByEp.get(prevEpNum).get(STAGE_SCRIPT_STORYBOARD).getId());
            }
            updateDeps(cur.get(STAGE_VIDEO_GENERATION), videoDeps);
            updateDeps(cur.get(STAGE_TIMELINE_SCREENING), List.of(cur.get(STAGE_VIDEO_GENERATION).getId()));
        }

        return getBatch(projectId, batch.getId());
    }

    /**
     * 并发安全的 DAG 节点领活：
     * 确定性加锁 batch_run -> batch_nodes，严格保证多 Worker 零重复分配且活跃并行集数 <= max_parallel_episodes。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class, noRollbackFor = RunEpochService.Held.class)
    public ClaimNodeResult claimNextReadyNode(Long projectId, Long batchId, String workerId,
                                               ExecutionPrincipal principal, Long runId, Long expectedEpoch) {
        charges.lockDispatch();
        return claimNextReadyNode(projectId, batchId, workerId, principal, runId, expectedEpoch, null);
    }

    private void requireLease(SeasonEpisodeDagNodeEntity target, ExecutionPrincipal principal, CompleteNodeRequest req) {
        LocalDateTime now = LocalDateTime.now();
        if (!Objects.equals(req.runEpoch(), target.getClaimedRunEpoch())) {
            throw RunEpochService.stale();
        }
        if (!"RUNNING".equals(target.getStatus()) || !principal.key().equals(target.getClaimedPrincipalKey())
                || !Objects.equals(target.getClaimAttempt(), req.attempt())
                || !Objects.equals(target.getClaimedLeaseToken(), req.leaseToken())
                || !Objects.equals(target.getLeaseEpoch() == null ? target.getClaimAttempt() : target.getLeaseEpoch(),
                        req.leaseEpoch() == null ? req.attempt() : req.leaseEpoch())
                || !target.getClaimExpiresAt().isAfter(now)) {
            throw new SupervisionException(409, "STALE_ATTEMPT_SUPERSEDED", "认领已失效，请重新领取",
                    Map.of("retryable", false, "nextAction", "RECHECKOUT"));
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = RunEpochService.Held.class)
    public ClaimNodeResult renew(long project, long batchId, long nodeId, ExecutionPrincipal principal,
                                 CompleteNodeRequest proof, String roleQueue) {
        charges.lockDispatch();
        var batch = batchMapper.selectByIdForUpdate(batchId);
        if (batch != null && batch.getPlanHash() != null) {
            throw SupervisionException.invalid("自主编排节点由后台推进");
        }
        lockRun(project, proof.linkedRunId(), proof.runEpoch());
        if (batch == null || batch.getProjectId() != project || proof.leaseEpoch() == null) {
            throw RunEpochService.stale();
        }
        checkEpoch(batch, proof.linkedRunId(), proof.runEpoch());
        var node = nodeMapper.selectBatchNodesForUpdate(batchId).stream().filter(n -> n.getId() == nodeId)
                .findFirst().orElseThrow(RunEpochService::stale);
        requireLease(node, principal, proof);
        if (roleQueue != null && !roleQueue.equals(role(node)) || !node.getClaimedByWorker().equals(proof.workerId())) {
            throw RunEpochService.stale();
        }
        var now = LocalDateTime.now();
        node.setHeartbeatAt(now);
        node.setClaimExpiresAt(now.plusMinutes(5));
        node.setUpdatedAt(now);
        nodeMapper.updateById(node);
        return new ClaimNodeResult(true, null, toNodeView(node), node.getClaimAttempt(), node.getClaimedLeaseToken(),
                node.getClaimedRunEpoch(), node.getClaimExpiresAt(), node.getLeaseEpoch());
    }

    private static String queue(String stage) {
        return switch (stage) {
            case STAGE_BIBLE_LOCK -> "SCRIPT";
            case STAGE_SCRIPT_STORYBOARD -> "STORYBOARD";
            case STAGE_ANIMATIC_GATE -> "QC";
            case STAGE_VIDEO_GENERATION -> "ART";
            case STAGE_TIMELINE_SCREENING -> "EDIT";
            default -> throw SupervisionException.invalid("排产工序无效");
        };
    }

    private static String role(SeasonEpisodeDagNodeEntity node) {
        // .25 之前创建的节点尚未分配队列。
        return node.getRoleQueue() == null ? queue(node.getStageCode()) : node.getRoleQueue();
    }

    private void lockRun(long project, Long run, Long epoch) {
        if (run != null) {
            epochs.requireOpen(epochs.lock(project, run, epoch));
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = RunEpochService.Held.class)
    public ClaimNodeResult claimNextReadyNode(Long projectId, Long batchId, String workerId,
                                              ExecutionPrincipal principal, Long runId, Long expectedEpoch,
                                              String roleQueue) {
        charges.lockDispatch();
        if (workerId == null || workerId.isBlank()) {
            throw SupervisionException.invalid("workerId 不能为空");
        }
        String trimmedWorker = workerId.trim();
        SeasonBatchRunEntity batch = batchMapper.selectByIdForUpdate(batchId);
        if (batch != null && batch.getPlanHash() != null) {
            throw SupervisionException.invalid("自主编排节点由后台推进");
        }
        lockRun(projectId, runId, expectedEpoch);
        if (batch == null) {
            throw SupervisionException.notFound("整季批次 #" + batchId + " 不存在");
        }
        ownershipHelper.requireProjectMatch(projectId, batch.getProjectId(), "整季批次", batchId);

        if (batch.getProductionRunId() == null && runId != null) {
            if (nodeMapper.selectCount(Wrappers.<SeasonEpisodeDagNodeEntity>lambdaQuery()
                    .eq(SeasonEpisodeDagNodeEntity::getBatchId, batchId)
                    .isNotNull(SeasonEpisodeDagNodeEntity::getClaimAttempt)) != 0) {
                throw RunEpochService.stale();
            }
            batch.setProductionRunId(runId);
            batchMapper.updateById(batch);
        }
        long epoch = checkEpoch(batch, runId, expectedEpoch);
        LocalDateTime now = LocalDateTime.now();
        if ("COMPLETED".equals(batch.getStatus()) || "CANCELLED".equals(batch.getStatus())) {
            return new ClaimNodeResult(false, "BATCH_" + batch.getStatus(), null);
        }
        if (batch.getBudgetCapUnits() != null && batch.getBudgetCapUnits() > 0
                && safeInt(batch.getConsumedUnits()) >= batch.getBudgetCapUnits()) {
            return new ClaimNodeResult(false, "BATCH_BUDGET_CAP_REACHED", null);
        }

        List<SeasonEpisodeDagNodeEntity> nodes = nodeMapper.selectBatchNodesForUpdate(batchId);
        Set<Integer> runningEpisodes = new HashSet<>();
        for (SeasonEpisodeDagNodeEntity n : nodes) {
            if ("RUNNING".equals(n.getStatus()) && (n.getClaimExpiresAt() == null
                    || !n.getClaimExpiresAt().isAfter(now) || !Objects.equals(n.getClaimedRunEpoch(), epoch))) {
                n.setStatus("READY");
                nodeMapper.updateById(n);
            }
            if ("RUNNING".equals(n.getStatus()) && n.getEpisodeNumber() != null && n.getEpisodeNumber() > 0) {
                runningEpisodes.add(n.getEpisodeNumber());
            }
        }
        int maxParallel = Math.max(1, safeInt(batch.getMaxParallelEpisodes(), 3));

        List<SeasonEpisodeDagNodeEntity> readyCandidates = nodes.stream()
                .filter(n -> "READY".equals(n.getStatus()))
                .filter(n -> roleQueue == null || roleQueue.equals(role(n)))
                .sorted(Comparator.comparingInt((SeasonEpisodeDagNodeEntity n) -> safeInt(n.getEpisodeNumber()))
                        .thenComparingInt(n -> STAGE_ORDER.getOrDefault(n.getStageCode(), 99))
                        .thenComparingLong(SeasonEpisodeDagNodeEntity::getId))
                .toList();

        if (readyCandidates.isEmpty()) {
            return new ClaimNodeResult(false, "NO_READY_NODE", null);
        }

        for (SeasonEpisodeDagNodeEntity candidate : readyCandidates) {
            int epNum = safeInt(candidate.getEpisodeNumber());
            boolean occupiesNewEpisodeSlot = epNum > 0 && !runningEpisodes.contains(epNum);
            if (occupiesNewEpisodeSlot && runningEpisodes.size() >= maxParallel) {
                continue;
            }
            candidate.setStatus("RUNNING");
            candidate.setClaimedByWorker(trimmedWorker);
            candidate.setLinkedRunId(runId);
            candidate.setClaimedPrincipalKey(principal.key());
            candidate.setClaimedLeaseToken(UUID.randomUUID().toString());
            candidate.setClaimedRunEpoch(epoch);
            candidate.setClaimAttempt(candidate.getClaimAttempt() == null ? 1L : Math.incrementExact(candidate.getClaimAttempt()));
            candidate.setLeaseEpoch(candidate.getLeaseEpoch() == null ? candidate.getClaimAttempt()
                    : Math.incrementExact(candidate.getLeaseEpoch()));
            candidate.setRoleQueue(role(candidate));
            candidate.setHeartbeatAt(now);
            candidate.setClaimExpiresAt(now.plusMinutes(5));
            candidate.setUpdatedAt(LocalDateTime.now());
            nodeMapper.updateById(candidate);
            return new ClaimNodeResult(true, null, toNodeView(candidate), candidate.getClaimAttempt(),
                    candidate.getClaimedLeaseToken(), epoch, candidate.getClaimExpiresAt(), candidate.getLeaseEpoch());
        }

        return new ClaimNodeResult(false, "MAX_PARALLEL_EPISODES_REACHED", null);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class, noRollbackFor = RunEpochService.Held.class)
    public SeasonBatchView completeDagNode(Long projectId, Long batchId, Long nodeId, CompleteNodeRequest req,
                                            ExecutionPrincipal principal) {
        charges.lockDispatch();
        if (req == null) {
            throw SupervisionException.invalid("节点完成参数不能为空");
        }
        String nextStatus = (req.status() == null || req.status().isBlank())
                ? "SUCCEEDED"
                : req.status().trim().toUpperCase(Locale.ROOT);
        if (!VALID_COMPLETE_STATUSES.contains(nextStatus)) {
            throw SupervisionException.invalid("不支持的节点完结状态: " + nextStatus);
        }
        int actualUnits = req.actualUnits() == null ? 0 : Math.max(0, req.actualUnits());
        if (req.linkedRunId() != null) {
            ownershipHelper.requireOwnedProductionRun(projectId, req.linkedRunId());
        }

        SeasonBatchRunEntity batch = batchMapper.selectByIdForUpdate(batchId);
        if (batch != null && batch.getPlanHash() != null) {
            throw SupervisionException.invalid("自主编排节点由后台推进");
        }
        lockRun(projectId, req.linkedRunId(), req.runEpoch());
        if (batch == null) {
            throw SupervisionException.notFound("整季批次 #" + batchId + " 不存在");
        }
        ownershipHelper.requireProjectMatch(projectId, batch.getProjectId(), "整季批次", batchId);

        List<SeasonEpisodeDagNodeEntity> nodes = nodeMapper.selectBatchNodesForUpdate(batchId);
        SeasonEpisodeDagNodeEntity target = nodes.stream()
                .filter(n -> nodeId.equals(n.getId()))
                .findFirst()
                .orElseThrow(() -> SupervisionException.notFound("DAG 节点 #" + nodeId + " 不属于当前批次"));
        if ("FROZEN_CIRCUIT_BREAK".equals(target.getStatus())) {
            throw new SupervisionException(409, "NODE_FROZEN_CIRCUIT_BREAK",
                    "节点 #" + nodeId + " 已被跨集熔断冻结，请先恢复上游脏资产并解冻",
                    Map.of("nodeId", String.valueOf(nodeId), "batchId", String.valueOf(batchId)));
        }

        checkEpoch(batch, req.linkedRunId(), req.runEpoch());
        requireLease(target, principal, req);
        LocalDateTime now = LocalDateTime.now();
        int previousActual = safeInt(target.getActualUnits());
        target.setStatus(nextStatus);
        target.setActualUnits(actualUnits);
        if (req.linkedRunId() != null) {
            target.setLinkedRunId(req.linkedRunId());
        }
        target.setUpdatedAt(now);
        nodeMapper.updateById(target);

        int delta = actualUnits - previousActual;
        batch.setConsumedUnits(Math.max(0, safeInt(batch.getConsumedUnits()) + delta));

        if ("SUCCEEDED".equals(nextStatus)) {
            Map<Long, String> statusById = new HashMap<>();
            for (SeasonEpisodeDagNodeEntity n : nodes) {
                statusById.put(n.getId(), n.getStatus());
            }
            for (SeasonEpisodeDagNodeEntity n : nodes) {
                if (!"PENDING".equals(n.getStatus())) {
                    continue;
                }
                List<Long> deps = parseLongList(n.getDependsOnNodeIdsJson());
                if (deps.stream().allMatch(id -> "SUCCEEDED".equals(statusById.get(id)))) {
                    n.setStatus("READY");
                    n.setUpdatedAt(now);
                    nodeMapper.updateById(n);
                }
            }
        }

        boolean allSucceeded = nodes.stream().allMatch(n -> "SUCCEEDED".equals(n.getStatus()));
        if (allSucceeded) {
            batch.setStatus("COMPLETED");
        } else if ("WAITING_HUMAN".equals(nextStatus) && safeInt(batch.getActiveCircuitBreaks()) == 0) {
            batch.setStatus("PAUSED_HUMAN_GATE");
        }
        batch.setVersion(safeInt(batch.getVersion()) + 1);
        batch.setUpdateTime(now);
        batchMapper.updateById(batch);

        return buildBatchView(batch, nodes, listCircuitEvents(projectId, batchId));
    }

    /**
     * 跨集血缘实时熔断器：
     * 全局锁序 afv_target_governance -> afv_season_batch_run (id ASC) -> afv_season_episode_dag_node (id ASC) -> afv_cross_episode_circuit_event。
     * 按规范化带类型键 (targetKind, targetId) 精确匹配，杜绝跨表主键碰撞；
     * 同 (batchId, dirtyTargetKind, dirtyTargetId) 已处于 TRIPPED 时保持幂等，不重复建单、不二次累加计数或重发 Outbox。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public CircuitEventView tripCircuitBreaker(Long projectId, Long batchId, TripCircuitRequest req, Long actorId) {
        return tripCircuitBreaker(projectId, batchId, req, actorId, false);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public CircuitEventView tripCircuitBreaker(Long projectId, Long batchId, TripCircuitRequest req, Long actorId,
                                                boolean humanAction) {
        if (req == null || req.dirtyTargetId() == null) {
            throw SupervisionException.invalid("dirtyTargetId 不能为空");
        }
        String dirtyKind = ownershipHelper.validateTargetOwnership(
                projectId, req.dirtyTargetKind(), req.dirtyTargetId());
        String dirtyCanonicalKey = CanonicalTargetKey.format(dirtyKind, req.dirtyTargetId());
        int sourceEp = req.sourceEpisodeNumber() == null ? 0 : req.sourceEpisodeNumber();
        String reason = (req.reason() == null || req.reason().isBlank())
                ? "第 " + sourceEp + " 集触发上游资产 " + dirtyKind + " #" + req.dirtyTargetId() + " 变更标脏"
                : req.reason().trim();

        // 先无锁预检批次存在性与项目归属，再严格按全局锁序先锁 afv_target_governance
        ownershipHelper.requireOwnedBatch(projectId, batchId);
        if (req.markTargetDirty() == null || Boolean.TRUE.equals(req.markTargetDirty())) {
            governanceService.markDirty(projectId, dirtyKind, req.dirtyTargetId(), dirtyKind, req.dirtyTargetId(),
                    reason, humanAction);
        }

        // 确定性锁序：batch -> nodes -> circuit_event
        SeasonBatchRunEntity batch = batchMapper.selectByIdForUpdate(batchId);
        if (batch == null) {
            throw SupervisionException.notFound("整季批次 #" + batchId + " 不存在");
        }
        ownershipHelper.requireProjectMatch(projectId, batch.getProjectId(), "整季批次", batchId);

        List<SeasonEpisodeDagNodeEntity> nodes = nodeMapper.selectBatchNodesForUpdate(batchId);
        CrossEpisodeCircuitEventEntity existingActive = findActiveCircuitEventForUpdate(
                projectId, batchId, dirtyKind, req.dirtyTargetId());
        LocalDateTime now = LocalDateTime.now();

        Set<Integer> affectedEpisodes = new TreeSet<>();
        List<Long> frozenNodeIds = new ArrayList<>();
        int preventedWaste = 0;

        for (SeasonEpisodeDagNodeEntity node : nodes) {
            int epNum = safeInt(node.getEpisodeNumber());
            if (epNum == 0 || epNum == sourceEp) {
                continue;
            }
            if (!FREEZABLE_NODE_STATUSES.contains(node.getStatus())) {
                continue;
            }
            Set<String> sharedRefs = parseSharedTargetRefs(node.getSharedAssetIdsJson());
            if (!sharedRefs.contains(dirtyCanonicalKey)) {
                continue;
            }
            node.setStatus("FROZEN_CIRCUIT_BREAK");
            node.setFreezeReason(truncate(reason, 480));
            node.setUpdatedAt(now);
            nodeMapper.updateById(node);

            affectedEpisodes.add(epNum);
            frozenNodeIds.add(node.getId());
            preventedWaste += Math.max(0, safeInt(node.getEstimatedUnits()));
        }

        if (existingActive != null) {
            if (!frozenNodeIds.isEmpty()) {
                mergeFrozenIntoExistingCircuitEvent(existingActive, affectedEpisodes, frozenNodeIds, preventedWaste);
                batch.setStatus("CIRCUIT_BROKEN");
                batch.setVersion(safeInt(batch.getVersion()) + 1);
                batch.setUpdateTime(now);
                batchMapper.updateById(batch);
            }
            return toCircuitView(existingActive);
        }

        CrossEpisodeCircuitEventEntity event = CrossEpisodeCircuitEventEntity.builder()
                .projectId(projectId)
                .batchId(batchId)
                .sourceEpisodeNumber(sourceEp)
                .dirtyTargetKind(dirtyKind)
                .dirtyTargetId(req.dirtyTargetId())
                .affectedEpisodeNumbersJson(json.write(new ArrayList<>(affectedEpisodes)))
                .frozenNodeIdsJson(json.write(frozenNodeIds))
                .preventedWasteUnits(preventedWaste)
                .status("TRIPPED")
                .reason(truncate(reason, 980))
                .trippedAt(now)
                .build();
        circuitMapper.insert(event);

        batch.setActiveCircuitBreaks(safeInt(batch.getActiveCircuitBreaks()) + 1);
        batch.setStatus("CIRCUIT_BROKEN");
        batch.setVersion(safeInt(batch.getVersion()) + 1);
        batch.setUpdateTime(now);
        batchMapper.updateById(batch);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("circuitEventId", event.getId());
        payload.put("batchId", batchId);
        payload.put("sourceEpisodeNumber", sourceEp);
        payload.put("dirtyTargetKind", dirtyKind);
        payload.put("dirtyTargetId", req.dirtyTargetId());
        payload.put("affectedEpisodeNumbers", new ArrayList<>(affectedEpisodes));
        payload.put("frozenNodeIds", frozenNodeIds);
        payload.put("preventedWasteUnits", preventedWaste);
        payload.put("reason", reason);
        eventOutboxService.publishEvent(
                projectId, null, Phase2bEventTypes.CROSS_EPISODE_CIRCUIT_TRIPPED,
                "seasonBatch", batchId, payload);

        return toCircuitView(event);
    }

    /**
     * 跨阶段闭环 G 自动熔断入口：供 ImpactLineageService.propagateDirty 在同一事务内调用。
     * 调用方已按全局锁序锁定 afv_target_governance；此处严格按 batch (id ASC) -> batch DAG nodes (id ASC) -> circuit_event 加锁。
     * 覆盖 RUNNING 与 CIRCUIT_BROKEN 活跃批次，且仅按规范化带类型引用键精确比对，杜绝跨表主键碰撞与重复事件发布。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public List<CircuitEventView> autoTripCircuitsForDirtyAssets(Long projectId,
                                                                 String dirtyTargetKind,
                                                                 Long dirtyTargetId,
                                                                 Set<CanonicalTargetKey.DirtyTargetRef> matchedTargets,
                                                                 String reason) {
        if (projectId == null || dirtyTargetId == null || matchedTargets == null || matchedTargets.isEmpty()) {
            return List.of();
        }
        String normalizedDirtyKind = CanonicalTargetKey.normalizeKind(dirtyTargetKind);
        Set<String> matchedCanonicalKeys = new LinkedHashSet<>();
        for (CanonicalTargetKey.DirtyTargetRef ref : matchedTargets) {
            if (ref != null) {
                matchedCanonicalKeys.add(ref.canonicalKey());
            }
        }
        if (matchedCanonicalKeys.isEmpty()) {
            return List.of();
        }
        List<SeasonBatchRunEntity> activeBatches = batchMapper.selectList(
                Wrappers.<SeasonBatchRunEntity>lambdaQuery()
                        .eq(SeasonBatchRunEntity::getProjectId, projectId)
                        .in(SeasonBatchRunEntity::getStatus, List.of("RUNNING", "CIRCUIT_BROKEN"))
                        .orderByAsc(SeasonBatchRunEntity::getId));
        if (activeBatches == null || activeBatches.isEmpty()) {
            return List.of();
        }
        String safeReason = (reason == null || reason.isBlank())
                ? "上游共享资产 " + normalizedDirtyKind + " #" + dirtyTargetId + " 标脏触发自动跨集熔断"
                : reason.trim();
        LocalDateTime now = LocalDateTime.now();
        List<CircuitEventView> trippedEvents = new ArrayList<>();

        for (SeasonBatchRunEntity candidate : activeBatches) {
            SeasonBatchRunEntity batch = batchMapper.selectByIdForUpdate(candidate.getId());
            if (batch == null || (!"RUNNING".equals(batch.getStatus()) && !"CIRCUIT_BROKEN".equals(batch.getStatus()))) {
                continue;
            }
            List<SeasonEpisodeDagNodeEntity> nodes = nodeMapper.selectBatchNodesForUpdate(batch.getId());
            CrossEpisodeCircuitEventEntity existingActive = findActiveCircuitEventForUpdate(
                    projectId, batch.getId(), normalizedDirtyKind, dirtyTargetId);

            Set<Integer> affectedEpisodes = new TreeSet<>();
            List<Long> frozenNodeIds = new ArrayList<>();
            int preventedWaste = 0;

            for (SeasonEpisodeDagNodeEntity node : nodes) {
                int epNum = safeInt(node.getEpisodeNumber());
                if (epNum == 0 || !FREEZABLE_NODE_STATUSES.contains(node.getStatus())) {
                    continue;
                }
                Set<String> sharedRefs = parseSharedTargetRefs(node.getSharedAssetIdsJson());
                boolean hitsDirty = sharedRefs.stream().anyMatch(matchedCanonicalKeys::contains);
                if (!hitsDirty) {
                    continue;
                }
                node.setStatus("FROZEN_CIRCUIT_BREAK");
                node.setFreezeReason(truncate(safeReason, 480));
                node.setUpdatedAt(now);
                nodeMapper.updateById(node);

                affectedEpisodes.add(epNum);
                frozenNodeIds.add(node.getId());
                preventedWaste += Math.max(0, safeInt(node.getEstimatedUnits()));
            }

            if (existingActive != null) {
                if (!frozenNodeIds.isEmpty()) {
                    mergeFrozenIntoExistingCircuitEvent(
                            existingActive, affectedEpisodes, frozenNodeIds, preventedWaste);
                    batch.setStatus("CIRCUIT_BROKEN");
                    batch.setVersion(safeInt(batch.getVersion()) + 1);
                    batch.setUpdateTime(now);
                    batchMapper.updateById(batch);
                }
                continue;
            }

            if (frozenNodeIds.isEmpty()) {
                continue;
            }

            CrossEpisodeCircuitEventEntity event = CrossEpisodeCircuitEventEntity.builder()
                    .projectId(projectId)
                    .batchId(batch.getId())
                    .sourceEpisodeNumber(0)
                    .dirtyTargetKind(normalizedDirtyKind)
                    .dirtyTargetId(dirtyTargetId)
                    .affectedEpisodeNumbersJson(json.write(new ArrayList<>(affectedEpisodes)))
                    .frozenNodeIdsJson(json.write(frozenNodeIds))
                    .preventedWasteUnits(preventedWaste)
                    .status("TRIPPED")
                    .reason(truncate(safeReason, 980))
                    .trippedAt(now)
                    .build();
            circuitMapper.insert(event);

            batch.setActiveCircuitBreaks(safeInt(batch.getActiveCircuitBreaks()) + 1);
            batch.setStatus("CIRCUIT_BROKEN");
            batch.setVersion(safeInt(batch.getVersion()) + 1);
            batch.setUpdateTime(now);
            batchMapper.updateById(batch);

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("circuitEventId", event.getId());
            payload.put("batchId", batch.getId());
            payload.put("sourceEpisodeNumber", 0);
            payload.put("dirtyTargetKind", normalizedDirtyKind);
            payload.put("dirtyTargetId", dirtyTargetId);
            payload.put("affectedEpisodeNumbers", new ArrayList<>(affectedEpisodes));
            payload.put("frozenNodeIds", frozenNodeIds);
            payload.put("preventedWasteUnits", preventedWaste);
            payload.put("autoTriggeredByLineage", true);
            payload.put("reason", safeReason);
            eventOutboxService.publishEvent(
                    projectId, null, Phase2bEventTypes.CROSS_EPISODE_CIRCUIT_TRIPPED,
                    "seasonBatch", batch.getId(), payload);

            trippedEvents.add(toCircuitView(event));
        }
        return trippedEvents;
    }

    private CrossEpisodeCircuitEventEntity findActiveCircuitEventForUpdate(Long projectId, Long batchId,
                                                                           String dirtyTargetKind, Long dirtyTargetId) {
        CrossEpisodeCircuitEventEntity found = circuitMapper.selectOne(
                Wrappers.<CrossEpisodeCircuitEventEntity>lambdaQuery()
                        .eq(CrossEpisodeCircuitEventEntity::getProjectId, projectId)
                        .eq(CrossEpisodeCircuitEventEntity::getBatchId, batchId)
                        .eq(CrossEpisodeCircuitEventEntity::getDirtyTargetKind, dirtyTargetKind)
                        .eq(CrossEpisodeCircuitEventEntity::getDirtyTargetId, dirtyTargetId)
                        .eq(CrossEpisodeCircuitEventEntity::getStatus, "TRIPPED")
                        .orderByAsc(CrossEpisodeCircuitEventEntity::getId)
                        .last("LIMIT 1"));
        if (found == null) {
            return null;
        }
        CrossEpisodeCircuitEventEntity locked = circuitMapper.selectByIdForUpdate(found.getId());
        if (locked != null && "TRIPPED".equals(locked.getStatus())) {
            return locked;
        }
        return null;
    }

    private void mergeFrozenIntoExistingCircuitEvent(CrossEpisodeCircuitEventEntity existingActive,
                                                     Set<Integer> newEpisodes,
                                                     List<Long> newFrozenNodeIds,
                                                     int addedPreventedWaste) {
        TreeSet<Integer> mergedEpisodes = new TreeSet<>(parseIntList(existingActive.getAffectedEpisodeNumbersJson()));
        mergedEpisodes.addAll(newEpisodes);
        Set<Long> mergedNodes = new LinkedHashSet<>(parseLongList(existingActive.getFrozenNodeIdsJson()));
        mergedNodes.addAll(newFrozenNodeIds);
        existingActive.setAffectedEpisodeNumbersJson(json.write(new ArrayList<>(mergedEpisodes)));
        existingActive.setFrozenNodeIdsJson(json.write(new ArrayList<>(mergedNodes)));
        existingActive.setPreventedWasteUnits(
                safeInt(existingActive.getPreventedWasteUnits()) + Math.max(0, addedPreventedWaste));
        circuitMapper.updateById(existingActive);
    }

    /**
     * 跨集血缘熔断解冻恢复：
     * 校验上游脏资产已脱离 DIRTY 状态后，精准将受冻结节点按依赖拓扑恢复为 READY / PENDING。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public CircuitEventView recoverCircuitBreaker(Long projectId, Long batchId, RecoverCircuitRequest req,
                                                  Long actorId) {
        if (req == null || req.circuitEventId() == null) {
            throw SupervisionException.invalid("circuitEventId 不能为空");
        }
        // 确定性锁序：batch -> nodes -> circuit_event
        SeasonBatchRunEntity batch = batchMapper.selectByIdForUpdate(batchId);
        if (batch == null) {
            throw SupervisionException.notFound("整季批次 #" + batchId + " 不存在");
        }
        ownershipHelper.requireProjectMatch(projectId, batch.getProjectId(), "整季批次", batchId);

        List<SeasonEpisodeDagNodeEntity> nodes = nodeMapper.selectBatchNodesForUpdate(batchId);
        CrossEpisodeCircuitEventEntity event = circuitMapper.selectByIdForUpdate(req.circuitEventId());
        if (event == null) {
            throw SupervisionException.notFound("跨集熔断事件 #" + req.circuitEventId() + " 不存在");
        }
        ownershipHelper.requireProjectMatch(projectId, event.getProjectId(), "跨集熔断事件", req.circuitEventId());
        if (!batchId.equals(event.getBatchId())) {
            throw SupervisionException.invalid("熔断事件不属于指定批次");
        }
        if ("RECOVERED".equals(event.getStatus())) {
            return toCircuitView(event);
        }

        TargetGovernanceService.GovernanceSnapshot govSnap = governanceService.getSnapshot(
                projectId, event.getDirtyTargetKind(), event.getDirtyTargetId());
        if (TargetGovernanceState.DIRTY.name().equals(govSnap.state())) {
            throw new SupervisionException(409, "CIRCUIT_TARGET_STILL_DIRTY",
                    "上游资产 " + event.getDirtyTargetKind() + " #" + event.getDirtyTargetId()
                            + " 仍处于 DIRTY 状态，请先重新定妆签收恢复清洁后再解冻熔断",
                    Map.of("circuitEventId", String.valueOf(event.getId()),
                            "dirtyTargetId", String.valueOf(event.getDirtyTargetId())));
        }

        Map<Long, String> statusById = new HashMap<>();
        for (SeasonEpisodeDagNodeEntity n : nodes) {
            statusById.put(n.getId(), n.getStatus());
        }
        Set<Long> frozenIds = new LinkedHashSet<>(parseLongList(event.getFrozenNodeIdsJson()));
        LocalDateTime now = LocalDateTime.now();
        List<Long> recoveredIds = new ArrayList<>();

        for (SeasonEpisodeDagNodeEntity node : nodes) {
            if (!frozenIds.contains(node.getId()) || !"FROZEN_CIRCUIT_BREAK".equals(node.getStatus())) {
                continue;
            }
            List<Long> deps = parseLongList(node.getDependsOnNodeIdsJson());
            String nextState = deps.stream().allMatch(id -> "SUCCEEDED".equals(statusById.get(id)))
                    ? "READY" : "PENDING";
            node.setStatus(nextState);
            node.setFreezeReason(null);
            node.setUpdatedAt(now);
            nodeMapper.updateById(node);
            statusById.put(node.getId(), nextState);
            recoveredIds.add(node.getId());
        }

        event.setStatus("RECOVERED");
        event.setRecoveredAt(now);
        circuitMapper.updateById(event);

        int remainingBreaks = Math.max(0, safeInt(batch.getActiveCircuitBreaks()) - 1);
        batch.setActiveCircuitBreaks(remainingBreaks);
        if (remainingBreaks == 0 && "CIRCUIT_BROKEN".equals(batch.getStatus())) {
            boolean allDone = nodes.stream().allMatch(n -> "SUCCEEDED".equals(n.getStatus()));
            batch.setStatus(allDone ? "COMPLETED" : "RUNNING");
        }
        batch.setVersion(safeInt(batch.getVersion()) + 1);
        batch.setUpdateTime(now);
        batchMapper.updateById(batch);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("circuitEventId", event.getId());
        payload.put("batchId", batchId);
        payload.put("dirtyTargetKind", event.getDirtyTargetKind());
        payload.put("dirtyTargetId", event.getDirtyTargetId());
        payload.put("recoveredNodeIds", recoveredIds);
        payload.put("reason", req.reason() == null ? "上游资产已恢复清洁并解冻" : req.reason().trim());
        eventOutboxService.publishEvent(
                projectId, null, Phase2bEventTypes.CROSS_EPISODE_CIRCUIT_RECOVERED,
                "seasonBatch", batchId, payload);

        return toCircuitView(event);
    }

    public List<SeasonBatchView> listBatches(Long projectId) {
        List<SeasonBatchRunEntity> batches = batchMapper.selectList(
                Wrappers.<SeasonBatchRunEntity>lambdaQuery()
                        .eq(SeasonBatchRunEntity::getProjectId, projectId)
                        .orderByDesc(SeasonBatchRunEntity::getId));
        return batches.stream().map(b -> buildBatchView(
                b,
                nodeMapper.selectList(Wrappers.<SeasonEpisodeDagNodeEntity>lambdaQuery()
                        .eq(SeasonEpisodeDagNodeEntity::getBatchId, b.getId())
                        .orderByAsc(SeasonEpisodeDagNodeEntity::getEpisodeNumber)
                        .orderByAsc(SeasonEpisodeDagNodeEntity::getId)),
                listCircuitEvents(projectId, b.getId()))).toList();
    }

    public SeasonBatchView getBatch(Long projectId, Long batchId) {
        SeasonBatchRunEntity batch = ownershipHelper.requireOwnedBatch(projectId, batchId);
        List<SeasonEpisodeDagNodeEntity> nodes = nodeMapper.selectList(
                Wrappers.<SeasonEpisodeDagNodeEntity>lambdaQuery()
                        .eq(SeasonEpisodeDagNodeEntity::getBatchId, batchId)
                        .orderByAsc(SeasonEpisodeDagNodeEntity::getEpisodeNumber)
                        .orderByAsc(SeasonEpisodeDagNodeEntity::getId));
        return buildBatchView(batch, nodes, listCircuitEvents(projectId, batchId));
    }

    private List<CircuitEventView> listCircuitEvents(Long projectId, Long batchId) {
        return circuitMapper.selectList(Wrappers.<CrossEpisodeCircuitEventEntity>lambdaQuery()
                        .eq(CrossEpisodeCircuitEventEntity::getProjectId, projectId)
                        .eq(CrossEpisodeCircuitEventEntity::getBatchId, batchId)
                        .orderByDesc(CrossEpisodeCircuitEventEntity::getId))
                .stream()
                .map(this::toCircuitView)
                .toList();
    }

    private List<String> resolveSharedTargetRefsForEpisode(Long projectId, StoryboardEpisode ep,
                                                           List<Long> explicitAssetIds) {
        Set<String> refs = new LinkedHashSet<>();
        Set<Long> parentCharacterAssetIds = new LinkedHashSet<>();
        if (explicitAssetIds != null) {
            for (Long assetId : explicitAssetIds) {
                if (assetId != null && assetId > 0) {
                    refs.add(CanonicalTargetKey.format(TargetKinds.ASSET, assetId));
                }
            }
        }
        if (ep == null) {
            return new ArrayList<>(refs);
        }
        List<StoryboardItem> shots = ownershipHelper.findProjectStoryboardItemsByEpisode(projectId, ep.getId());
        Set<Long> sceneIds = new LinkedHashSet<>();
        for (StoryboardItem s : shots) {
            if (s.getStoryboardSceneId() != null && s.getStoryboardSceneId() > 0) {
                sceneIds.add(s.getStoryboardSceneId());
                refs.add(CanonicalTargetKey.format(TargetKinds.STORYBOARD_SCENE, s.getStoryboardSceneId()));
            }
            if (s.getSceneAssetItemId() != null && s.getSceneAssetItemId() > 0) {
                addAssetItemAndParentRef(projectId, s.getSceneAssetItemId(), refs, null);
            }
            for (Long charItemId : parseSafeLongList(s.getCharacterIds())) {
                addAssetItemAndParentRef(projectId, charItemId, refs, parentCharacterAssetIds);
            }
            for (Long propItemId : parseSafeLongList(s.getPropIds())) {
                addAssetItemAndParentRef(projectId, propItemId, refs, null);
            }
        }
        if (sceneRigMapper != null && !sceneIds.isEmpty()) {
            List<BibleSceneRigEntity> rigs = sceneRigMapper.selectList(
                    Wrappers.<BibleSceneRigEntity>lambdaQuery()
                            .eq(BibleSceneRigEntity::getProjectId, projectId)
                            .in(BibleSceneRigEntity::getSceneId, sceneIds));
            for (BibleSceneRigEntity rig : rigs) {
                if (rig.getId() != null && rig.getId() > 0) {
                    refs.add(CanonicalTargetKey.format(CanonicalTargetKey.SCENE_RIG, rig.getId()));
                }
                for (Long propAssetId : parseSafeLongList(rig.getPresentPropAssetIdsJson())) {
                    ownershipHelper.verifyOptionalAssetOwnership(projectId, propAssetId, "场景道具资产");
                    refs.add(CanonicalTargetKey.format(TargetKinds.ASSET, propAssetId));
                }
            }
        }
        if (characterVariantMapper != null && ep.getEpisodeNumber() != null && !parentCharacterAssetIds.isEmpty()) {
            int epNum = ep.getEpisodeNumber();
            List<BibleCharacterVariantEntity> variants = characterVariantMapper.selectList(
                    Wrappers.<BibleCharacterVariantEntity>lambdaQuery()
                            .eq(BibleCharacterVariantEntity::getProjectId, projectId)
                            .eq(BibleCharacterVariantEntity::getActive, 1)
                            .in(BibleCharacterVariantEntity::getCharacterAssetId, parentCharacterAssetIds));
            for (BibleCharacterVariantEntity variant : variants) {
                int fromEp = variant.getFromEpisode() == null ? 1 : variant.getFromEpisode();
                int toEp = variant.getToEpisode() == null ? Integer.MAX_VALUE : variant.getToEpisode();
                if (variant.getId() != null && epNum >= fromEp && epNum <= toEp) {
                    refs.add(CanonicalTargetKey.format(CanonicalTargetKey.CHARACTER_VARIANT, variant.getId()));
                }
            }
        }
        return new ArrayList<>(refs);
    }

    private void addAssetItemAndParentRef(Long projectId, Long assetItemId,
                                          Set<String> refs, Set<Long> parentCollector) {
        if (assetItemId == null || assetItemId <= 0) {
            return;
        }
        ownershipHelper.validateTargetOwnership(projectId, TargetKinds.ASSET_ITEM, assetItemId);
        refs.add(CanonicalTargetKey.format(TargetKinds.ASSET_ITEM, assetItemId));
        if (assetItemMapper == null) {
            return;
        }
        AssetItem item = assetItemMapper.selectById(assetItemId);
        if (item != null && item.getAssetId() != null && item.getAssetId() > 0) {
            ownershipHelper.verifyOptionalAssetOwnership(projectId, item.getAssetId(), "子资产所属主资产");
            refs.add(CanonicalTargetKey.format(TargetKinds.ASSET, item.getAssetId()));
            if (parentCollector != null) {
                parentCollector.add(item.getAssetId());
            }
        }
    }

    private List<Long> parseSafeLongList(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        try {
            List<Long> ids = json.read(raw, LONG_LIST);
            if (ids == null) {
                return List.of();
            }
            return ids.stream().filter(id -> id != null && id > 0).toList();
        } catch (RuntimeException ignored) {
            return List.of();
        }
    }

    private void updateDeps(SeasonEpisodeDagNodeEntity node, List<Long> depIds) {
        node.setDependsOnNodeIdsJson(json.write(depIds));
        nodeMapper.updateById(node);
    }

    private double findAvgUnitPerShot(List<ModelTierCapabilityRouterService.ModelProfileView> profiles,
                                      String modelCode, double avgDurationSec, double branches) {
        return profiles.stream()
                .filter(p -> modelCode.equalsIgnoreCase(p.modelCode()))
                .mapToDouble(p -> p.costUnitsPerSec().doubleValue() * avgDurationSec * branches)
                .findFirst()
                .orElse("H3_FLAGSHIP".equals(modelCode) ? 115.5 : ("H3_STANDARD".equals(modelCode) ? 21.0 : 1.4));
    }

    private List<Integer> normalizeEpisodeNumbers(List<Integer> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of(1, 2, 3);
        }
        TreeSet<Integer> sorted = new TreeSet<>();
        for (Integer ep : raw) {
            if (ep == null || ep <= 0) {
                throw SupervisionException.invalid("分集序号必须为正整数");
            }
            sorted.add(ep);
        }
        if (sorted.size() > 100) {
            throw SupervisionException.invalid("单次整季批次最多支持 100 集");
        }
        return new ArrayList<>(sorted);
    }

    private SeasonBatchView buildBatchView(SeasonBatchRunEntity b,
                                           List<SeasonEpisodeDagNodeEntity> nodes,
                                           List<CircuitEventView> circuits) {
        return new SeasonBatchView(
                b.getId(),
                b.getProjectId(),
                b.getBatchCode(),
                b.getTitle(),
                parseIntList(b.getEpisodeNumbersJson()),
                safeInt(b.getMaxParallelEpisodes(), 3),
                b.getBudgetCapUnits(),
                safeInt(b.getConsumedUnits()),
                b.getAutonomyProfileMode(),
                b.getStatus(),
                safeInt(b.getActiveCircuitBreaks()),
                safeInt(b.getVersion()),
                b.getCreateTime(),
                b.getUpdateTime(),
                nodes.stream().map(this::toNodeView).toList(),
                circuits);
    }

    private DagNodeView toNodeView(SeasonEpisodeDagNodeEntity n) {
        Set<String> refs = parseSharedTargetRefs(n.getSharedAssetIdsJson());
        List<Long> assetOnlyIds = new ArrayList<>();
        for (String refKey : refs) {
            CanonicalTargetKey.DirtyTargetRef parsed = CanonicalTargetKey.parse(refKey);
            if (TargetKinds.ASSET.equals(parsed.targetKind())) {
                assetOnlyIds.add(parsed.targetId());
            }
        }
        return new DagNodeView(
                n.getId(),
                n.getBatchId(),
                n.getProjectId(),
                safeInt(n.getEpisodeNumber()),
                n.getEpisodeId(),
                n.getStageCode(), role(n), n.getLeaseEpoch(), n.getHeartbeatAt(),
                parseLongList(n.getDependsOnNodeIdsJson()),
                assetOnlyIds,
                new ArrayList<>(refs),
                n.getClaimedByWorker(),
                n.getLinkedRunId(),
                n.getStatus(),
                safeInt(n.getEstimatedUnits()),
                safeInt(n.getActualUnits()),
                n.getFreezeReason(),
                n.getUpdatedAt());
    }

    private Set<String> parseSharedTargetRefs(String raw) {
        if (raw == null || raw.isBlank()) {
            return Set.of();
        }
        List<String> list = json.read(raw, STRING_LIST);
        if (list == null || list.isEmpty()) {
            return Set.of();
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String entry : list) {
            CanonicalTargetKey.DirtyTargetRef parsed = CanonicalTargetKey.parse(entry);
            normalized.add(parsed.canonicalKey());
        }
        return normalized;
    }

    private CircuitEventView toCircuitView(CrossEpisodeCircuitEventEntity e) {
        return new CircuitEventView(
                e.getId(),
                e.getProjectId(),
                e.getBatchId(),
                safeInt(e.getSourceEpisodeNumber()),
                e.getDirtyTargetKind(),
                e.getDirtyTargetId(),
                parseIntList(e.getAffectedEpisodeNumbersJson()),
                parseLongList(e.getFrozenNodeIdsJson()),
                safeInt(e.getPreventedWasteUnits()),
                e.getStatus(),
                e.getReason(),
                e.getTrippedAt(),
                e.getRecoveredAt());
    }

    private List<Integer> parseIntList(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<Integer> list = json.read(raw, INT_LIST);
        return list == null ? List.of() : list;
    }

    private List<Long> parseLongList(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<Long> list = json.read(raw, LONG_LIST);
        return list == null ? List.of() : list;
    }

    private List<String> parseStringList(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<String> list = json.read(raw, STRING_LIST);
        return list == null ? List.of() : list;
    }

    private int safeInt(Integer v) {
        return v == null ? 0 : v;
    }

    private int safeInt(Integer v, int defaultVal) {
        return v == null ? defaultVal : v;
    }

    private String truncate(String s, int maxLen) {
        if (s == null) {
            return null;
        }
        return s.length() <= maxLen ? s : s.substring(0, maxLen);
    }

    private long checkEpoch(SeasonBatchRunEntity batch, Long runId, Long expected) {
        if (!Objects.equals(batch.getProductionRunId(), runId)) {
            throw RunEpochService.stale();
        }
        if (runId == null) {
            if (expected != null && expected != 1L) {
                throw RunEpochService.stale();
            }
            return 1L;
        }
        return expected == null ? 1L : expected;
    }
}

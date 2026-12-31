package com.stonewu.fusion.service.supervision.phase3a;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.entity.asset.Asset;
import com.stonewu.fusion.entity.script.ScriptEpisode;
import com.stonewu.fusion.entity.script.ScriptSceneItem;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.phase3a.EpistemicFactStateEntity;
import com.stonewu.fusion.entity.supervision.phase3a.NarrativeBeatNodeEntity;
import com.stonewu.fusion.entity.supervision.phase3a.NarrativeEpisodeContractEntity;
import com.stonewu.fusion.entity.supervision.phase3a.NarrativeForeshadowLedgerEntity;
import com.stonewu.fusion.mapper.supervision.phase3a.EpistemicFactStateMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.NarrativeBeatNodeMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.NarrativeEpisodeContractMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.NarrativeForeshadowLedgerMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.AnimaticInitialization;
import com.stonewu.fusion.service.supervision.SupervisionRequestContext;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
import com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService;
import com.stonewu.fusion.service.supervision.TargetGovernanceService.TargetKey;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 模块 3A-1：可执行漫剧叙事图谱、钩子爽点契约与跨集知情权防穿越引擎。
 */
@Service
public class NarrativeBeatEpistemicService {
    private static final Set<String> VALID_BEAT_TYPES = Set.of(
            "OPENING_3S_HOOK",
            "INCITING_SPARK",
            "CONFLICT_ESCALATION",
            "REVERSAL_PAYOFF",
            "INFO_REVEAL",
            "EMOTIONAL_BREATH",
            "CLIFFHANGER_CUT");
    private static final Set<String> TURN_BEAT_TYPES = Set.of(
            "OPENING_3S_HOOK",
            "CONFLICT_ESCALATION",
            "REVERSAL_PAYOFF",
            "INFO_REVEAL",
            "CLIFFHANGER_CUT");
    private static final Set<String> VALID_FORESHADOW_STATUSES = Set.of(
            "PLANTED", "REINFORCED", "PAID_OFF", "WAIVED");
    private static final Set<String> VALID_KNOWLEDGE_MODES = Set.of(
            "UNKNOWN", "SUSPECTS", "KNOWS_TRUTH", "MISLED");
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };
    private static final TypeReference<List<Long>> LONG_LIST = new TypeReference<>() {
    };
    private static final TypeReference<List<EmotionalArcNode>> ARC_LIST = new TypeReference<>() {
    };
    private static final TypeReference<List<NarrativeGateIssue>> ISSUE_LIST = new TypeReference<>() {
    };

    private final NarrativeEpisodeContractMapper contractMapper;
    @Autowired
    private AnimaticInitialization initialization;
    private final NarrativeBeatNodeMapper beatMapper;
    private final NarrativeForeshadowLedgerMapper foreshadowMapper;
    private final EpistemicFactStateMapper epistemicMapper;
    private final Phase3aOwnershipHelper ownership;
    private final CanvasJson json;
    private final ReactiveEventOutboxService eventOutboxService;

    @Autowired
    public NarrativeBeatEpistemicService(
            NarrativeEpisodeContractMapper contractMapper,
            NarrativeBeatNodeMapper beatMapper,
            NarrativeForeshadowLedgerMapper foreshadowMapper,
            EpistemicFactStateMapper epistemicMapper,
            Phase3aOwnershipHelper ownership,
            CanvasJson json,
            ObjectProvider<ReactiveEventOutboxService> eventOutboxProvider) {
        this.contractMapper = contractMapper;
        this.beatMapper = beatMapper;
        this.foreshadowMapper = foreshadowMapper;
        this.epistemicMapper = epistemicMapper;
        this.ownership = ownership;
        this.json = json;
        this.eventOutboxService = eventOutboxProvider == null ? null : eventOutboxProvider.getIfAvailable();
    }

    public NarrativeBeatEpistemicService(
            NarrativeEpisodeContractMapper contractMapper,
            NarrativeBeatNodeMapper beatMapper,
            NarrativeForeshadowLedgerMapper foreshadowMapper,
            EpistemicFactStateMapper epistemicMapper,
            Phase3aOwnershipHelper ownership,
            CanvasJson json) {
        this(contractMapper, beatMapper, foreshadowMapper, epistemicMapper, ownership, json, null);
    }

    public record EmotionalArcNode(double atSec, int tensionScore, String label) {
    }

    public record EpisodeContractUpsertRequest(
            Integer episodeNumber,
            Long episodeId,
            String openingHookType,
            Double openingHookDeadlineSec,
            Double targetDurationSec,
            Double maxBeatGapSec,
            Double maxPureDialogueRunSec,
            String cliffhangerType,
            Integer cliffhangerPayoffEpisode,
            Boolean isFinale,
            List<EmotionalArcNode> emotionalArc,
            Integer expectedVersion) {
    }

    public record EpisodeContractView(
            Long id,
            Long projectId,
            int episodeNumber,
            Long episodeId,
            String openingHookType,
            double openingHookDeadlineSec,
            double targetDurationSec,
            double maxBeatGapSec,
            double maxPureDialogueRunSec,
            String cliffhangerType,
            Integer cliffhangerPayoffEpisode,
            boolean isFinale,
            List<EmotionalArcNode> emotionalArc,
            int retentionReadinessScore,
            boolean gatePassed,
            List<NarrativeGateIssue> lastGateIssues,
            int version,
            LocalDateTime updateTime) {
    }

    public record BeatNodeUpsertRequest(
            Integer episodeNumber,
            Long sceneId,
            Integer beatOrder,
            String beatType,
            Double startEstSec,
            Double durationEstSec,
            Integer dialogueChars,
            Integer actionDensityScore,
            Integer tensionScore,
            String summary,
            List<String> referencedFactCodes,
            List<Long> linkedShotIds,
            List<Long> actorAssetIds,
            Integer expectedVersion) {
    }

    public record BeatNodeView(
            Long id,
            Long projectId,
            int episodeNumber,
            Long sceneId,
            int beatOrder,
            String beatType,
            double startEstSec,
            double durationEstSec,
            int dialogueChars,
            int actionDensityScore,
            int tensionScore,
            String summary,
            List<String> referencedFactCodes,
            List<Long> linkedShotIds,
            List<Long> actorAssetIds,
            int version,
            LocalDateTime updateTime) {
    }

    public record ForeshadowUpsertRequest(
            String threadCode,
            String title,
            String description,
            Integer plantedEpisode,
            Long plantedBeatId,
            Integer expectedPayoffEpisode,
            Integer actualPayoffEpisode,
            Long actualPayoffBeatId,
            Long clueAssetId,
            String status,
            Integer expectedVersion) {
    }

    public record ForeshadowView(
            Long id,
            Long projectId,
            String threadCode,
            String title,
            String description,
            int plantedEpisode,
            Long plantedBeatId,
            int expectedPayoffEpisode,
            Integer actualPayoffEpisode,
            Long actualPayoffBeatId,
            Long clueAssetId,
            String status,
            int version,
            LocalDateTime updateTime) {
    }

    public record EpistemicStateUpsertRequest(
            String factCode,
            String factStatement,
            List<String> leakKeywords,
            Long characterAssetId,
            Integer knownFromEpisode,
            Integer knownFromBeatOrder,
            String knowledgeMode,
            String notes,
            Integer expectedVersion) {
    }

    public record EpistemicStateView(
            Long id,
            Long projectId,
            String factCode,
            String factStatement,
            List<String> leakKeywords,
            Long characterAssetId,
            String characterName,
            int knownFromEpisode,
            int knownFromBeatOrder,
            String knowledgeMode,
            String notes,
            int version,
            LocalDateTime updateTime) {
    }

    public record NarrativeGateIssue(
            String code,
            String severity,
            Integer episodeNumber,
            Integer beatOrder,
            Long beatId,
            Long characterAssetId,
            String factOrThreadCode,
            String message,
            String prescription) {
    }

    public record NarrativeGateReport(
            Long projectId,
            int episodeNumber,
            boolean gatePassed,
            int retentionReadinessScore,
            int openingHookScore,
            double dialogueActionRatio,
            double totalEstimatedDurationSec,
            int beatCount,
            int leakCount,
            int overdueForeshadowCount,
            List<NarrativeGateIssue> issues) {
    }

    public record HeartbeatPoint(
            int episodeNumber,
            int beatOrder,
            double startSec,
            double durationSec,
            int tensionScore,
            int actionDensityScore,
            String beatType) {
    }

    public record EpisodeHeartbeatSummary(
            int episodeNumber,
            int beatCount,
            int openingHookScore,
            int retentionReadinessScore,
            boolean gatePassed,
            double dialogueActionRatio,
            double totalEstimatedDurationSec,
            String cliffhangerType,
            int issueCount,
            List<HeartbeatPoint> points) {
    }

    public record SeasonHeartbeatMap(
            Long projectId,
            int totalEpisodes,
            int passedEpisodes,
            List<EpisodeHeartbeatSummary> episodes,
            List<ForeshadowView> openForeshadows,
            List<ForeshadowView> overdueForeshadows) {
    }

    public record NarrativeFactBrief(
            String factCode,
            String knowledgeMode,
            String statement,
            List<String> forbiddenLeakKeywords) {
    }

    public record CharacterEpistemicBrief(
            Long characterAssetId,
            String characterName,
            List<NarrativeFactBrief> knownFacts,
            List<NarrativeFactBrief> forbiddenSecretFacts) {
    }

    public record NarrativeContextSlice(
            Long projectId,
            int episodeNumber,
            int beatOrder,
            int tokenBudgetChars,
            int estimatedChars,
            boolean truncated,
            List<CharacterEpistemicBrief> characters,
            List<String> activeForeshadowSummaries) {
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public EpisodeContractView upsertEpisodeContract(Long projectId, EpisodeContractUpsertRequest req,
                                                     Long actorId, boolean humanAction) {
        ownership.requireProjectId(projectId);
        if (req == null || req.episodeNumber() == null || req.episodeNumber() <= 0) {
            throw SupervisionException.invalid("episodeNumber 必须为正整数");
        }
        ownership.verifyOptionalEpisodeOwnership(projectId, req.episodeId());
        EpisodeContractView before = getEpisodeContract(projectId, req.episodeNumber());
        Long previousId = before == null ? null : before.episodeId();
        List<TargetKey> targets = new ArrayList<>();
        for (Long id : Arrays.asList(previousId, req.episodeId())) {
            if (id != null) {
                targets.add(new TargetKey(ownership.resolveEpisodeTargetKind(projectId, id), id));
            }
        }
        boolean initial = before == null && targets.size() == 1
                && TargetKinds.STORYBOARD_EPISODE.equals(targets.getFirst().targetKind())
                && initialization.lock(projectId, req.episodeId(), req.episodeNumber(), SupervisionRequestContext.current().holderId())
                && !contractMapper.exists(Wrappers.<NarrativeEpisodeContractEntity>lambdaQuery()
                        .eq(NarrativeEpisodeContractEntity::getProjectId, projectId)
                        .eq(NarrativeEpisodeContractEntity::getEpisodeId, req.episodeId()));
        if (!initial) {
            for (var key : targets.stream().distinct().sorted(TargetKey.ORDER).toList()) {
                ownership.requireControlledWriteAllowed(projectId, key.targetKind(), key.targetId(),
                        false, false, null, null, humanAction);
            }
        }
        double deadline = boundedDouble(req.openingHookDeadlineSec(), 3.0, 0.5, 30.0, "openingHookDeadlineSec");
        double targetDur = boundedDouble(req.targetDurationSec(), 120.0, 15.0, 3600.0, "targetDurationSec");
        double maxGap = boundedDouble(req.maxBeatGapSec(), 35.0, 5.0, 300.0, "maxBeatGapSec");
        double maxDialogue = boundedDouble(req.maxPureDialogueRunSec(), 20.0, 3.0, 180.0, "maxPureDialogueRunSec");
        String hookType = nonBlankOrDefault(req.openingHookType(), "ACTION_HOOK");
        int isFinale = Boolean.TRUE.equals(req.isFinale()) ? 1 : 0;
        String arcJson = req.emotionalArc() == null ? "[]" : json.write(req.emotionalArc());
        LocalDateTime now = LocalDateTime.now();

        NarrativeEpisodeContractEntity existing = contractMapper.selectForUpdate(projectId, req.episodeNumber());
        if (existing == null) {
            NarrativeEpisodeContractEntity created = NarrativeEpisodeContractEntity.builder()
                    .projectId(projectId)
                    .episodeNumber(req.episodeNumber())
                    .episodeId(req.episodeId())
                    .openingHookType(hookType)
                    .openingHookDeadlineSec(dec(deadline, 2))
                    .targetDurationSec(dec(targetDur, 2))
                    .maxBeatGapSec(dec(maxGap, 2))
                    .maxPureDialogueRunSec(dec(maxDialogue, 2))
                    .cliffhangerType(trimOrNull(req.cliffhangerType()))
                    .cliffhangerPayoffEpisode(req.cliffhangerPayoffEpisode())
                    .isFinale(isFinale)
                    .emotionalArcJson(arcJson)
                    .retentionReadinessScore(0)
                    .gatePassed(0)
                    .lastGateIssuesJson("[]")
                    .version(0)
                    .updatedBy(actorId)
                    .createTime(now)
                    .updateTime(now)
                    .build();
            try {
                contractMapper.insert(created);
                return toContractView(created);
            } catch (DuplicateKeyException raced) {
                existing = contractMapper.selectForUpdate(projectId, req.episodeNumber());
                if (existing == null) {
                    throw raced;
                }
            }
        }
        if (initial) {
            throw SupervisionException.lockedOverwrite(TargetKinds.STORYBOARD_EPISODE, req.episodeId(), "LOCKED");
        }
        if (!Objects.equals(existing.getEpisodeId(), previousId) && !Objects.equals(existing.getEpisodeId(), req.episodeId())) {
            throw new SupervisionException(409, "EPISODE_CHANGED", "合约所属分集已改变，请刷新后重试", Map.of());
        }
        int currentVersion = orZero(existing.getVersion());
        if (req.expectedVersion() != null && !req.expectedVersion().equals(currentVersion)) {
            throw SupervisionException.versionConflict("narrativeContract", existing.getId(),
                    req.expectedVersion(), currentVersion);
        }
        existing.setEpisodeId(req.episodeId());
        existing.setOpeningHookType(hookType);
        existing.setOpeningHookDeadlineSec(dec(deadline, 2));
        existing.setTargetDurationSec(dec(targetDur, 2));
        existing.setMaxBeatGapSec(dec(maxGap, 2));
        existing.setMaxPureDialogueRunSec(dec(maxDialogue, 2));
        existing.setCliffhangerType(trimOrNull(req.cliffhangerType()));
        existing.setCliffhangerPayoffEpisode(req.cliffhangerPayoffEpisode());
        existing.setIsFinale(isFinale);
        existing.setEmotionalArcJson(arcJson);
        existing.setVersion(currentVersion + 1);
        existing.setUpdatedBy(actorId);
        existing.setUpdateTime(now);
        contractMapper.updateById(existing);
        return toContractView(existing);
    }

    public List<EpisodeContractView> listEpisodeContracts(Long projectId) {
        ownership.requireProjectId(projectId);
        return contractMapper.selectList(Wrappers.<NarrativeEpisodeContractEntity>lambdaQuery()
                        .eq(NarrativeEpisodeContractEntity::getProjectId, projectId)
                        .orderByAsc(NarrativeEpisodeContractEntity::getEpisodeNumber))
                .stream()
                .map(this::toContractView)
                .toList();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public BeatNodeView upsertBeatNode(Long projectId, BeatNodeUpsertRequest req, Long actorId) {
        ownership.requireProjectId(projectId);
        if (req == null || req.episodeNumber() == null || req.episodeNumber() <= 0) {
            throw SupervisionException.invalid("episodeNumber 必须为正整数");
        }
        if (req.beatOrder() == null || req.beatOrder() <= 0) {
            throw SupervisionException.invalid("beatOrder 必须为正整数");
        }
        String beatType = normalizeEnum(req.beatType(), VALID_BEAT_TYPES, "beatType");
        if (req.summary() == null || req.summary().isBlank()) {
            throw SupervisionException.invalid("节拍摘要 summary 不能为空");
        }
        ownership.verifyOptionalSceneOwnership(projectId, req.sceneId());
        List<Long> shotIds = sanitizeIds(req.linkedShotIds());
        for (Long shotId : shotIds) {
            ownership.verifyOptionalShotOwnership(projectId, shotId);
        }
        List<Long> actorAssetIds = sanitizeIds(req.actorAssetIds());
        for (Long assetId : actorAssetIds) {
            ownership.verifyOptionalAssetOwnership(projectId, assetId, "characterAsset");
        }
        List<String> factCodes = sanitizeStrings(req.referencedFactCodes());
        double startSec = boundedDouble(req.startEstSec(), 0.0, 0.0, 7200.0, "startEstSec");
        double durationSec = boundedDouble(req.durationEstSec(), 5.0, 0.2, 600.0, "durationEstSec");
        int dialogueChars = Math.max(0, req.dialogueChars() == null ? 0 : req.dialogueChars());
        int actionDensity = boundedInt(req.actionDensityScore(), 50, 0, 100);
        int tension = boundedInt(req.tensionScore(), 50, 0, 100);
        LocalDateTime now = LocalDateTime.now();

        // 节拍请求只带集号，先定位绑定分集，再按治理行、合约、节拍的顺序加锁。
        var binding = contractMapper.selectOne(Wrappers.<NarrativeEpisodeContractEntity>lambdaQuery()
                .select(NarrativeEpisodeContractEntity::getEpisodeId)
                .eq(NarrativeEpisodeContractEntity::getProjectId, projectId)
                .eq(NarrativeEpisodeContractEntity::getEpisodeNumber, req.episodeNumber()));
        if (binding != null && binding.getEpisodeId() != null) {
            long episode = binding.getEpisodeId();
            lockNarrativeWrite(projectId, ownership.resolveEpisodeTargetKind(projectId, episode),
                    episode, req.episodeNumber(), null);
        }
        NarrativeBeatNodeEntity existing = beatMapper.selectForUpdate(
                projectId, req.episodeNumber(), req.beatOrder());
        if (existing == null) {
            NarrativeBeatNodeEntity created = NarrativeBeatNodeEntity.builder()
                    .projectId(projectId)
                    .episodeNumber(req.episodeNumber())
                    .sceneId(req.sceneId())
                    .beatOrder(req.beatOrder())
                    .beatType(beatType)
                    .startEstSec(dec(startSec, 2))
                    .durationEstSec(dec(durationSec, 2))
                    .dialogueChars(dialogueChars)
                    .actionDensityScore(actionDensity)
                    .tensionScore(tension)
                    .summary(req.summary().trim())
                    .referencedFactCodesJson(json.write(factCodes))
                    .linkedShotIdsJson(json.write(shotIds))
                    .actorAssetIdsJson(json.write(actorAssetIds))
                    .version(0)
                    .updatedBy(actorId)
                    .createTime(now)
                    .updateTime(now)
                    .build();
            try {
                beatMapper.insert(created);
                return toBeatView(created);
            } catch (DuplicateKeyException raced) {
                existing = beatMapper.selectForUpdate(projectId, req.episodeNumber(), req.beatOrder());
                if (existing == null) {
                    throw raced;
                }
            }
        }
        int currentVersion = orZero(existing.getVersion());
        if (req.expectedVersion() != null && !req.expectedVersion().equals(currentVersion)) {
            throw SupervisionException.versionConflict("narrativeBeat", existing.getId(),
                    req.expectedVersion(), currentVersion);
        }
        existing.setSceneId(req.sceneId());
        existing.setBeatType(beatType);
        existing.setStartEstSec(dec(startSec, 2));
        existing.setDurationEstSec(dec(durationSec, 2));
        existing.setDialogueChars(dialogueChars);
        existing.setActionDensityScore(actionDensity);
        existing.setTensionScore(tension);
        existing.setSummary(req.summary().trim());
        existing.setReferencedFactCodesJson(json.write(factCodes));
        existing.setLinkedShotIdsJson(json.write(shotIds));
        existing.setActorAssetIdsJson(json.write(actorAssetIds));
        existing.setVersion(currentVersion + 1);
        existing.setUpdatedBy(actorId);
        existing.setUpdateTime(now);
        beatMapper.updateById(existing);
        return toBeatView(existing);
    }

    public List<BeatNodeView> listBeatNodes(Long projectId, Integer episodeNumber) {
        ownership.requireProjectId(projectId);
        var query = Wrappers.<NarrativeBeatNodeEntity>lambdaQuery()
                .eq(NarrativeBeatNodeEntity::getProjectId, projectId);
        if (episodeNumber != null) {
            query.eq(NarrativeBeatNodeEntity::getEpisodeNumber, episodeNumber);
        }
        query.orderByAsc(NarrativeBeatNodeEntity::getEpisodeNumber)
                .orderByAsc(NarrativeBeatNodeEntity::getBeatOrder);
        return beatMapper.selectList(query).stream().map(this::toBeatView).toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public ForeshadowView upsertForeshadow(Long projectId, ForeshadowUpsertRequest req, Long actorId) {
        ownership.requireProjectId(projectId);
        if (req == null || req.threadCode() == null || req.threadCode().isBlank()) {
            throw SupervisionException.invalid("threadCode 不能为空");
        }
        if (req.title() == null || req.title().isBlank()) {
            throw SupervisionException.invalid("伏笔标题 title 不能为空");
        }
        if (req.plantedEpisode() == null || req.plantedEpisode() <= 0) {
            throw SupervisionException.invalid("plantedEpisode 必须为正整数");
        }
        if (req.expectedPayoffEpisode() == null || req.expectedPayoffEpisode() < req.plantedEpisode()) {
            throw SupervisionException.invalid("expectedPayoffEpisode 必须大于等于 plantedEpisode");
        }
        String status = req.status() == null || req.status().isBlank()
                ? "PLANTED"
                : normalizeEnum(req.status(), VALID_FORESHADOW_STATUSES, "status");
        ownership.verifyOptionalBeatOwnership(projectId, req.plantedBeatId());
        ownership.verifyOptionalBeatOwnership(projectId, req.actualPayoffBeatId());
        ownership.verifyOptionalAssetOwnership(projectId, req.clueAssetId(), "clueAsset");
        String code = req.threadCode().trim();
        LocalDateTime now = LocalDateTime.now();

        NarrativeForeshadowLedgerEntity existing = foreshadowMapper.selectForUpdate(projectId, code);
        if (existing == null) {
            NarrativeForeshadowLedgerEntity created = NarrativeForeshadowLedgerEntity.builder()
                    .projectId(projectId)
                    .threadCode(code)
                    .title(req.title().trim())
                    .description(trimOrNull(req.description()))
                    .plantedEpisode(req.plantedEpisode())
                    .plantedBeatId(req.plantedBeatId())
                    .expectedPayoffEpisode(req.expectedPayoffEpisode())
                    .actualPayoffEpisode(req.actualPayoffEpisode())
                    .actualPayoffBeatId(req.actualPayoffBeatId())
                    .clueAssetId(req.clueAssetId())
                    .status(status)
                    .version(0)
                    .updatedBy(actorId)
                    .createTime(now)
                    .updateTime(now)
                    .build();
            try {
                foreshadowMapper.insert(created);
                return toForeshadowView(created);
            } catch (DuplicateKeyException raced) {
                existing = foreshadowMapper.selectForUpdate(projectId, code);
                if (existing == null) {
                    throw raced;
                }
            }
        }
        int currentVersion = orZero(existing.getVersion());
        if (req.expectedVersion() != null && !req.expectedVersion().equals(currentVersion)) {
            throw SupervisionException.versionConflict("narrativeForeshadow", existing.getId(),
                    req.expectedVersion(), currentVersion);
        }
        existing.setTitle(req.title().trim());
        existing.setDescription(trimOrNull(req.description()));
        existing.setPlantedEpisode(req.plantedEpisode());
        existing.setPlantedBeatId(req.plantedBeatId());
        existing.setExpectedPayoffEpisode(req.expectedPayoffEpisode());
        existing.setActualPayoffEpisode(req.actualPayoffEpisode());
        existing.setActualPayoffBeatId(req.actualPayoffBeatId());
        existing.setClueAssetId(req.clueAssetId());
        existing.setStatus(status);
        existing.setVersion(currentVersion + 1);
        existing.setUpdatedBy(actorId);
        existing.setUpdateTime(now);
        foreshadowMapper.updateById(existing);
        return toForeshadowView(existing);
    }

    public List<ForeshadowView> listForeshadows(Long projectId, String status) {
        ownership.requireProjectId(projectId);
        var query = Wrappers.<NarrativeForeshadowLedgerEntity>lambdaQuery()
                .eq(NarrativeForeshadowLedgerEntity::getProjectId, projectId);
        if (status != null && !status.isBlank() && !"ALL".equalsIgnoreCase(status)) {
            query.eq(NarrativeForeshadowLedgerEntity::getStatus,
                    normalizeEnum(status, VALID_FORESHADOW_STATUSES, "status"));
        }
        query.orderByAsc(NarrativeForeshadowLedgerEntity::getExpectedPayoffEpisode)
                .orderByAsc(NarrativeForeshadowLedgerEntity::getId);
        return foreshadowMapper.selectList(query).stream().map(this::toForeshadowView).toList();
    }

    @Transactional(rollbackFor = Exception.class)
    public EpistemicStateView upsertEpistemicState(Long projectId, EpistemicStateUpsertRequest req, Long actorId) {
        ownership.requireProjectId(projectId);
        if (req == null || req.factCode() == null || req.factCode().isBlank()) {
            throw SupervisionException.invalid("factCode 不能为空");
        }
        if (req.factStatement() == null || req.factStatement().isBlank()) {
            throw SupervisionException.invalid("factStatement 不能为空");
        }
        ownership.verifyRequiredAssetOwnership(projectId, req.characterAssetId(), "characterAsset");
        String mode = normalizeEnum(req.knowledgeMode(), VALID_KNOWLEDGE_MODES, "knowledgeMode");
        int knownFromEp = "UNKNOWN".equals(mode)
                ? 9999
                : Math.max(1, req.knownFromEpisode() == null ? 1 : req.knownFromEpisode());
        int knownFromBeat = "UNKNOWN".equals(mode)
                ? 9999
                : Math.max(0, req.knownFromBeatOrder() == null ? 0 : req.knownFromBeatOrder());
        String factCode = req.factCode().trim();
        List<String> keywords = sanitizeStrings(req.leakKeywords());
        LocalDateTime now = LocalDateTime.now();

        EpistemicFactStateEntity existing = epistemicMapper.selectForUpdate(
                projectId, factCode, req.characterAssetId());
        if (existing == null) {
            EpistemicFactStateEntity created = EpistemicFactStateEntity.builder()
                    .projectId(projectId)
                    .factCode(factCode)
                    .factStatement(req.factStatement().trim())
                    .leakKeywordsJson(json.write(keywords))
                    .characterAssetId(req.characterAssetId())
                    .knownFromEpisode(knownFromEp)
                    .knownFromBeatOrder(knownFromBeat)
                    .knowledgeMode(mode)
                    .notes(trimOrNull(req.notes()))
                    .version(0)
                    .updatedBy(actorId)
                    .createTime(now)
                    .updateTime(now)
                    .build();
            try {
                epistemicMapper.insert(created);
                return toEpistemicView(created, buildCharacterNameMap(projectId));
            } catch (DuplicateKeyException raced) {
                existing = epistemicMapper.selectForUpdate(projectId, factCode, req.characterAssetId());
                if (existing == null) {
                    throw raced;
                }
            }
        }
        int currentVersion = orZero(existing.getVersion());
        if (req.expectedVersion() != null && !req.expectedVersion().equals(currentVersion)) {
            throw SupervisionException.versionConflict("epistemicState", existing.getId(),
                    req.expectedVersion(), currentVersion);
        }
        existing.setFactStatement(req.factStatement().trim());
        existing.setLeakKeywordsJson(json.write(keywords));
        existing.setKnownFromEpisode(knownFromEp);
        existing.setKnownFromBeatOrder(knownFromBeat);
        existing.setKnowledgeMode(mode);
        existing.setNotes(trimOrNull(req.notes()));
        existing.setVersion(currentVersion + 1);
        existing.setUpdatedBy(actorId);
        existing.setUpdateTime(now);
        epistemicMapper.updateById(existing);
        return toEpistemicView(existing, buildCharacterNameMap(projectId));
    }

    public List<EpistemicStateView> listEpistemicStates(Long projectId, Long characterAssetId, String factCode) {
        ownership.requireProjectId(projectId);
        if (characterAssetId != null) {
            ownership.verifyOptionalAssetOwnership(projectId, characterAssetId, "characterAsset");
        }
        var query = Wrappers.<EpistemicFactStateEntity>lambdaQuery()
                .eq(EpistemicFactStateEntity::getProjectId, projectId);
        if (characterAssetId != null) {
            query.eq(EpistemicFactStateEntity::getCharacterAssetId, characterAssetId);
        }
        if (factCode != null && !factCode.isBlank()) {
            query.eq(EpistemicFactStateEntity::getFactCode, factCode.trim());
        }
        query.orderByAsc(EpistemicFactStateEntity::getFactCode)
                .orderByAsc(EpistemicFactStateEntity::getCharacterAssetId);
        Map<Long, String> names = buildCharacterNameMap(projectId);
        return epistemicMapper.selectList(query).stream()
                .map(entity -> toEpistemicView(entity, names))
                .toList();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public NarrativeGateReport commitGate(long project, long episode, int number, int version) {
        var kind = ownership.resolveEpisodeTargetKind(project, episode);
        boolean sameEpisode = TargetKinds.STORYBOARD_EPISODE.equals(kind)
                ? ownership.findProjectStoryboardEpisodes(project, number).stream().anyMatch(row -> row.getId() == episode)
                : ownership.findProjectScriptEpisodes(project, number).stream().anyMatch(row -> row.getId() == episode);
        if (!sameEpisode) {
            throw SupervisionException.invalid("请核对目标集次");
        }
        lockNarrativeWrite(project, kind, episode, number, version);
        return evaluateNarrativeGate(project, number, true);
    }

    private void lockNarrativeWrite(long project, String kind, long episode, int number, Integer version) {
        boolean initial = TargetKinds.STORYBOARD_EPISODE.equals(kind)
                && initialization.lock(project, episode, number, SupervisionRequestContext.current().holderId());
        if (!initial) {
            ownership.requireControlledWriteAllowed(project, kind, episode, false, false, null, null, false);
        }
        var contract = contractMapper.selectForUpdate(project, number);
        if (contract == null || !Long.valueOf(episode).equals(contract.getEpisodeId())) {
            throw SupervisionException.invalid("请核对集次与绑定的叙事契约");
        }
        if (version != null && !version.equals(contract.getVersion())) {
            throw SupervisionException.versionConflict("narrativeContract", contract.getId(), version, contract.getVersion());
        }
        if (initial && Integer.valueOf(1).equals(contract.getGatePassed())) {
            throw SupervisionException.lockedOverwrite(TargetKinds.STORYBOARD_EPISODE, episode, "LOCKED");
        }
    }

    public NarrativeGateReport evaluateNarrativeGate(Long projectId, int episodeNumber) {
        return evaluateNarrativeGate(projectId, episodeNumber, false);
    }

    @Transactional(rollbackFor = Exception.class)
    public NarrativeGateReport evaluateNarrativeGate(Long projectId, int episodeNumber, boolean persistResult) {
        ownership.requireProjectId(projectId);
        if (episodeNumber <= 0) {
            throw SupervisionException.invalid("episodeNumber 必须为正整数");
        }
        NarrativeEpisodeContractEntity contract = contractMapper.selectOne(
                Wrappers.<NarrativeEpisodeContractEntity>lambdaQuery()
                        .eq(NarrativeEpisodeContractEntity::getProjectId, projectId)
                        .eq(NarrativeEpisodeContractEntity::getEpisodeNumber, episodeNumber));
        List<NarrativeBeatNodeEntity> beats = beatMapper.selectList(
                Wrappers.<NarrativeBeatNodeEntity>lambdaQuery()
                        .eq(NarrativeBeatNodeEntity::getProjectId, projectId)
                        .eq(NarrativeBeatNodeEntity::getEpisodeNumber, episodeNumber)
                        .orderByAsc(NarrativeBeatNodeEntity::getBeatOrder));
        List<NarrativeForeshadowLedgerEntity> foreshadows = foreshadowMapper.selectList(
                Wrappers.<NarrativeForeshadowLedgerEntity>lambdaQuery()
                        .eq(NarrativeForeshadowLedgerEntity::getProjectId, projectId));
        List<EpistemicFactStateEntity> epistemicStates = epistemicMapper.selectList(
                Wrappers.<EpistemicFactStateEntity>lambdaQuery()
                        .eq(EpistemicFactStateEntity::getProjectId, projectId));

        double hookDeadline = contract == null ? 3.0 : toDouble(contract.getOpeningHookDeadlineSec(), 3.0);
        double maxBeatGap = contract == null ? 35.0 : toDouble(contract.getMaxBeatGapSec(), 35.0);
        double maxDialogueRun = contract == null ? 20.0 : toDouble(contract.getMaxPureDialogueRunSec(), 20.0);
        boolean isFinale = contract != null && Integer.valueOf(1).equals(contract.getIsFinale());

        Map<Long, String> charNames = buildCharacterNameMap(projectId);
        Map<String, Long> charNameToId = new HashMap<>();
        for (Map.Entry<Long, String> entry : charNames.entrySet()) {
            if (entry.getValue() != null && !entry.getValue().isBlank()) {
                charNameToId.put(entry.getValue().trim().toLowerCase(Locale.ROOT), entry.getKey());
            }
        }
        Map<String, List<EpistemicFactStateEntity>> factsByCode = new LinkedHashMap<>();
        for (EpistemicFactStateEntity state : epistemicStates) {
            factsByCode.computeIfAbsent(state.getFactCode(), ignored -> new ArrayList<>()).add(state);
        }

        List<NarrativeGateIssue> issues = new ArrayList<>();
        int openingHookScore = evaluateOpeningHook(episodeNumber, beats, hookDeadline, issues);
        evaluateTalkingHeadCollapse(episodeNumber, beats, maxDialogueRun, issues);
        evaluateBeatTurnGaps(episodeNumber, beats, maxBeatGap, issues);
        evaluateCliffhanger(episodeNumber, beats, isFinale, issues);
        int leakCount = evaluateEpistemicContinuity(
                projectId, episodeNumber, beats, epistemicStates, factsByCode, charNames, charNameToId, issues);
        int overdueCount = evaluateOverdueForeshadows(episodeNumber, foreshadows, issues);

        int totalDialogueChars = 0;
        double totalActionWeighted = 0.0;
        double totalDur = 0.0;
        for (NarrativeBeatNodeEntity beat : beats) {
            double d = toDouble(beat.getDurationEstSec(), 0.0);
            totalDur += d;
            totalDialogueChars += orZero(beat.getDialogueChars());
            totalActionWeighted += orZero(beat.getActionDensityScore()) * Math.max(1.0, d);
        }
        double avgAction = totalDur <= 0.0 ? 1.0 : Math.max(1.0, totalActionWeighted / totalDur);
        double dialogueActionRatio = round2(totalDialogueChars / avgAction);

        int score = 100;
        Set<String> penalizedCodes = new HashSet<>();
        for (NarrativeGateIssue issue : issues) {
            if ("ERROR".equals(issue.severity())) {
                int deduction = switch (issue.code()) {
                    case "MISSING_OPENING_3S_HOOK" -> 25;
                    case "EPISTEMIC_KNOWLEDGE_LEAK" -> 30;
                    case "TALKING_HEAD_PACING_COLLAPSE" -> 18;
                    case "BEAT_TURN_GAP_TOO_WIDE" -> 15;
                    case "MISSING_EPISODE_CLIFFHANGER" -> 15;
                    case "OVERDUE_FORESHADOW_THREAD" -> 12;
                    default -> 10;
                };
                if (penalizedCodes.add(issue.code() + ":" + issue.factOrThreadCode())) {
                    score -= deduction;
                } else {
                    score -= Math.min(5, deduction / 3);
                }
            }
        }
        score = Math.max(0, Math.min(100, score));
        boolean passed = issues.stream().noneMatch(i -> "ERROR".equals(i.severity()));

        if (persistResult && contract != null) {
            contractMapper.update(Wrappers.<NarrativeEpisodeContractEntity>lambdaUpdate()
                    .eq(NarrativeEpisodeContractEntity::getId, contract.getId())
                    .eq(NarrativeEpisodeContractEntity::getProjectId, projectId)
                    .set(NarrativeEpisodeContractEntity::getRetentionReadinessScore, score)
                    .set(NarrativeEpisodeContractEntity::getGatePassed, passed ? 1 : 0)
                    .set(NarrativeEpisodeContractEntity::getLastGateIssuesJson, json.write(issues))
                    .set(NarrativeEpisodeContractEntity::getUpdateTime, LocalDateTime.now()));
        }
        if (persistResult && leakCount > 0 && eventOutboxService != null) {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("episodeNumber", episodeNumber);
            payload.put("leakCount", leakCount);
            payload.put("retentionReadinessScore", score);
            payload.put("issues", issues.stream()
                    .filter(i -> "EPISTEMIC_KNOWLEDGE_LEAK".equals(i.code()))
                    .map(NarrativeGateIssue::message)
                    .toList());
            eventOutboxService.publishEvent(
                    projectId,
                    null,
                    Phase2bEventTypes.NARRATIVE_EPISTEMIC_BLOCKED,
                    "scriptEpisode",
                    contract == null ? (long) episodeNumber : (contract.getEpisodeId() == null ? contract.getId() : contract.getEpisodeId()),
                    payload);
        }

        return new NarrativeGateReport(
                projectId,
                episodeNumber,
                passed,
                score,
                openingHookScore,
                dialogueActionRatio,
                round2(totalDur),
                beats.size(),
                leakCount,
                overdueCount,
                issues);
    }

    public SeasonHeartbeatMap getSeasonHeartbeatMap(Long projectId) {
        ownership.requireProjectId(projectId);
        List<NarrativeEpisodeContractEntity> contracts = contractMapper.selectList(
                Wrappers.<NarrativeEpisodeContractEntity>lambdaQuery()
                        .eq(NarrativeEpisodeContractEntity::getProjectId, projectId)
                        .orderByAsc(NarrativeEpisodeContractEntity::getEpisodeNumber));
        List<NarrativeBeatNodeEntity> allBeats = beatMapper.selectList(
                Wrappers.<NarrativeBeatNodeEntity>lambdaQuery()
                        .eq(NarrativeBeatNodeEntity::getProjectId, projectId)
                        .orderByAsc(NarrativeBeatNodeEntity::getEpisodeNumber)
                        .orderByAsc(NarrativeBeatNodeEntity::getBeatOrder));
        Set<Integer> episodeNumbers = new LinkedHashSet<>();
        Map<Integer, NarrativeEpisodeContractEntity> contractMap = new HashMap<>();
        for (NarrativeEpisodeContractEntity c : contracts) {
            episodeNumbers.add(c.getEpisodeNumber());
            contractMap.put(c.getEpisodeNumber(), c);
        }
        Map<Integer, List<NarrativeBeatNodeEntity>> beatsByEp = new LinkedHashMap<>();
        for (NarrativeBeatNodeEntity b : allBeats) {
            episodeNumbers.add(b.getEpisodeNumber());
            beatsByEp.computeIfAbsent(b.getEpisodeNumber(), ignored -> new ArrayList<>()).add(b);
        }
        List<Integer> sortedEps = new ArrayList<>(episodeNumbers);
        sortedEps.sort(Comparator.naturalOrder());

        List<EpisodeHeartbeatSummary> summaries = new ArrayList<>();
        int passedCount = 0;
        for (Integer ep : sortedEps) {
            NarrativeGateReport report = evaluateNarrativeGate(projectId, ep, false);
            if (report.gatePassed()) {
                passedCount++;
            }
            List<HeartbeatPoint> pts = beatsByEp.getOrDefault(ep, List.of()).stream()
                    .map(b -> new HeartbeatPoint(
                            b.getEpisodeNumber(),
                            b.getBeatOrder(),
                            toDouble(b.getStartEstSec(), 0.0),
                            toDouble(b.getDurationEstSec(), 0.0),
                            orZero(b.getTensionScore()),
                            orZero(b.getActionDensityScore()),
                            b.getBeatType()))
                    .toList();
            NarrativeEpisodeContractEntity c = contractMap.get(ep);
            summaries.add(new EpisodeHeartbeatSummary(
                    ep,
                    pts.size(),
                    report.openingHookScore(),
                    report.retentionReadinessScore(),
                    report.gatePassed(),
                    report.dialogueActionRatio(),
                    report.totalEstimatedDurationSec(),
                    c == null ? null : c.getCliffhangerType(),
                    report.issues().size(),
                    pts));
        }

        int maxEp = sortedEps.isEmpty() ? 1 : sortedEps.getLast();
        List<ForeshadowView> allForeshadows = listForeshadows(projectId, "ALL");
        List<ForeshadowView> open = allForeshadows.stream()
                .filter(f -> "PLANTED".equals(f.status()) || "REINFORCED".equals(f.status()))
                .toList();
        List<ForeshadowView> overdue = open.stream()
                .filter(f -> maxEp > f.expectedPayoffEpisode())
                .toList();

        return new SeasonHeartbeatMap(projectId, summaries.size(), passedCount, summaries, open, overdue);
    }

    public NarrativeContextSlice getNarrativeContextSlice(Long projectId, int episodeNumber, int beatOrder,
                                                          List<Long> characterAssetIds, Integer tokenBudgetChars) {
        ownership.requireProjectId(projectId);
        int budget = tokenBudgetChars == null ? 3200 : Math.max(300, Math.min(40000, tokenBudgetChars));
        List<Long> targets = sanitizeIds(characterAssetIds);
        for (Long id : targets) {
            ownership.verifyOptionalAssetOwnership(projectId, id, "characterAsset");
        }
        Map<Long, String> charNames = buildCharacterNameMap(projectId);
        var stateQuery = Wrappers.<EpistemicFactStateEntity>lambdaQuery()
                .eq(EpistemicFactStateEntity::getProjectId, projectId);
        if (!targets.isEmpty()) {
            stateQuery.in(EpistemicFactStateEntity::getCharacterAssetId, targets);
        }
        List<EpistemicFactStateEntity> states = epistemicMapper.selectList(stateQuery);
        Map<Long, List<EpistemicFactStateEntity>> byChar = new LinkedHashMap<>();
        for (EpistemicFactStateEntity s : states) {
            byChar.computeIfAbsent(s.getCharacterAssetId(), ignored -> new ArrayList<>()).add(s);
        }

        List<CharacterEpistemicBrief> charBriefs = new ArrayList<>();
        int usedChars = 0;
        boolean truncated = false;
        for (Map.Entry<Long, List<EpistemicFactStateEntity>> entry : byChar.entrySet()) {
            List<NarrativeFactBrief> known = new ArrayList<>();
            List<NarrativeFactBrief> forbidden = new ArrayList<>();
            for (EpistemicFactStateEntity s : entry.getValue()) {
                boolean unlocked = isKnownAt(s, episodeNumber, beatOrder);
                List<String> kw = readStringList(s.getLeakKeywordsJson());
                NarrativeFactBrief brief = new NarrativeFactBrief(
                        s.getFactCode(), s.getKnowledgeMode(), s.getFactStatement(), kw);
                int itemCost = brief.factCode().length() + brief.statement().length() + String.join(",", kw).length() + 32;
                if (usedChars + itemCost > budget) {
                    truncated = true;
                    break;
                }
                usedChars += itemCost;
                if (unlocked && !"UNKNOWN".equals(s.getKnowledgeMode())) {
                    known.add(brief);
                } else {
                    forbidden.add(brief);
                }
            }
            charBriefs.add(new CharacterEpistemicBrief(
                    entry.getKey(),
                    charNames.getOrDefault(entry.getKey(), "角色#" + entry.getKey()),
                    known,
                    forbidden));
            if (truncated) {
                break;
            }
        }

        List<String> activeThreads = new ArrayList<>();
        for (ForeshadowView f : listForeshadows(projectId, "ALL")) {
            if (!"PLANTED".equals(f.status()) && !"REINFORCED".equals(f.status())) {
                continue;
            }
            if (f.plantedEpisode() > episodeNumber) {
                continue;
            }
            String line = String.format(Locale.ROOT, "[%s] %s (埋于E%d, 预计回收E%d, 状态:%s)",
                    f.threadCode(), f.title(), f.plantedEpisode(), f.expectedPayoffEpisode(), f.status());
            if (usedChars + line.length() > budget) {
                truncated = true;
                break;
            }
            usedChars += line.length();
            activeThreads.add(line);
        }

        return new NarrativeContextSlice(
                projectId, episodeNumber, beatOrder, budget, usedChars, truncated, charBriefs, activeThreads);
    }

    public EpisodeContractView getEpisodeContract(Long projectId, int episodeNumber) {
        ownership.requireProjectId(projectId);
        NarrativeEpisodeContractEntity entity = contractMapper.selectOne(
                Wrappers.<NarrativeEpisodeContractEntity>lambdaQuery()
                        .eq(NarrativeEpisodeContractEntity::getProjectId, projectId)
                        .eq(NarrativeEpisodeContractEntity::getEpisodeNumber, episodeNumber)
                        .last("LIMIT 1"));
        return entity == null ? null : toContractView(entity);
    }

    public int getEpisodePeakTension(Long projectId, int episodeNumber) {
        ownership.requireProjectId(projectId);
        List<NarrativeBeatNodeEntity> beats = beatMapper.selectList(
                Wrappers.<NarrativeBeatNodeEntity>lambdaQuery()
                        .eq(NarrativeBeatNodeEntity::getProjectId, projectId)
                        .eq(NarrativeBeatNodeEntity::getEpisodeNumber, episodeNumber));
        int peak = 0;
        for (NarrativeBeatNodeEntity b : beats) {
            peak = Math.max(peak, orZero(b.getTensionScore()));
        }
        return peak;
    }

    public List<String> findBeatTypesForShot(Long projectId, Long shotId) {
        ownership.requireProjectId(projectId);
        if (shotId == null || shotId <= 0) {
            return List.of();
        }
        List<NarrativeBeatNodeEntity> beats = beatMapper.selectList(
                Wrappers.<NarrativeBeatNodeEntity>lambdaQuery()
                        .eq(NarrativeBeatNodeEntity::getProjectId, projectId)
                        .orderByAsc(NarrativeBeatNodeEntity::getEpisodeNumber)
                        .orderByAsc(NarrativeBeatNodeEntity::getBeatOrder));
        Set<String> matched = new LinkedHashSet<>();
        for (NarrativeBeatNodeEntity beat : beats) {
            List<Long> shotIds = readLongList(beat.getLinkedShotIdsJson());
            if (shotIds.contains(shotId) && beat.getBeatType() != null && !beat.getBeatType().isBlank()) {
                matched.add(beat.getBeatType());
            }
        }
        return new ArrayList<>(matched);
    }

    public Map<Long, List<String>> findBeatTypesByShotIds(Long projectId, List<Long> shotIds) {
        ownership.requireProjectId(projectId);
        if (shotIds == null || shotIds.isEmpty()) {
            return Map.of();
        }
        Set<Long> targetSet = new LinkedHashSet<>(shotIds);
        List<NarrativeBeatNodeEntity> beats = beatMapper.selectList(
                Wrappers.<NarrativeBeatNodeEntity>lambdaQuery()
                        .eq(NarrativeBeatNodeEntity::getProjectId, projectId)
                        .orderByAsc(NarrativeBeatNodeEntity::getEpisodeNumber)
                        .orderByAsc(NarrativeBeatNodeEntity::getBeatOrder));
        Map<Long, Set<String>> result = new LinkedHashMap<>();
        for (NarrativeBeatNodeEntity beat : beats) {
            if (beat.getBeatType() == null || beat.getBeatType().isBlank()) {
                continue;
            }
            for (Long sid : readLongList(beat.getLinkedShotIdsJson())) {
                if (targetSet.contains(sid)) {
                    result.computeIfAbsent(sid, ignored -> new LinkedHashSet<>()).add(beat.getBeatType());
                }
            }
        }
        Map<Long, List<String>> immutable = new LinkedHashMap<>();
        for (Map.Entry<Long, Set<String>> entry : result.entrySet()) {
            immutable.put(entry.getKey(), new ArrayList<>(entry.getValue()));
        }
        return immutable;
    }

    private int evaluateOpeningHook(int ep, List<NarrativeBeatNodeEntity> beats,
                                    double hookDeadline, List<NarrativeGateIssue> issues) {
        if (beats.isEmpty()) {
            issues.add(new NarrativeGateIssue(
                    "MISSING_OPENING_3S_HOOK", "ERROR", ep, null, null, null, "OPENING_HOOK",
                    "第" + ep + "集缺少任何叙事节拍，无法形成黄金前3秒开场钩子",
                    "请补充 beatOrder=1、beatType=OPENING_3S_HOOK、startEstSec<=3.0 且高动作/高张力的开场节拍"));
            return 0;
        }
        NarrativeBeatNodeEntity first = beats.getFirst();
        double start = toDouble(first.getStartEstSec(), 0.0);
        int action = orZero(first.getActionDensityScore());
        int tension = orZero(first.getTensionScore());
        boolean isHookType = "OPENING_3S_HOOK".equals(first.getBeatType());
        boolean strongEnough = action >= 50 || tension >= 60;
        int hookScore = Math.min(100, (int) Math.round(
                (isHookType ? 40 : 10)
                        + (start <= hookDeadline ? 25 : 0)
                        + Math.min(35, (action + tension) / 4.0)));
        if (!isHookType || start > hookDeadline || !strongEnough) {
            issues.add(new NarrativeGateIssue(
                    "MISSING_OPENING_3S_HOOK", "ERROR", ep, first.getBeatOrder(), first.getId(), null, "OPENING_HOOK",
                    String.format(Locale.ROOT,
                            "开场钩子未达标（type=%s, start=%.1fs, deadline=%.1fs, action=%d, tension=%d）",
                            first.getBeatType(), start, hookDeadline, action, tension),
                    "将首拍设为 OPENING_3S_HOOK 并在 " + hookDeadline + "s 内切入强冲突动作或反常视觉悬念"));
        }
        return hookScore;
    }

    private void evaluateTalkingHeadCollapse(int ep, List<NarrativeBeatNodeEntity> beats,
                                             double maxDialogueRun, List<NarrativeGateIssue> issues) {
        double runDuration = 0.0;
        int runDialogueChars = 0;
        NarrativeBeatNodeEntity runStart = null;
        for (NarrativeBeatNodeEntity beat : beats) {
            boolean isTurn = TURN_BEAT_TYPES.contains(beat.getBeatType());
            int action = orZero(beat.getActionDensityScore());
            int dlg = orZero(beat.getDialogueChars());
            if (!isTurn && action < 35 && dlg > 0) {
                if (runStart == null) {
                    runStart = beat;
                }
                runDuration += toDouble(beat.getDurationEstSec(), 0.0);
                runDialogueChars += dlg;
            } else {
                flushTalkingHeadRun(ep, runStart, runDuration, runDialogueChars, maxDialogueRun, issues);
                runStart = null;
                runDuration = 0.0;
                runDialogueChars = 0;
            }
        }
        flushTalkingHeadRun(ep, runStart, runDuration, runDialogueChars, maxDialogueRun, issues);
    }

    private void flushTalkingHeadRun(int ep, NarrativeBeatNodeEntity runStart, double runDuration,
                                     int runDialogueChars, double maxDialogueRun, List<NarrativeGateIssue> issues) {
        if (runStart != null && runDuration > maxDialogueRun) {
            issues.add(new NarrativeGateIssue(
                    "TALKING_HEAD_PACING_COLLAPSE", "ERROR", ep, runStart.getBeatOrder(), runStart.getId(), null,
                    "DIALOGUE_RUN",
                    String.format(Locale.ROOT,
                            "自第 %d 拍起出现 %.1fs 连续低动作站桩对白（对白 %d 字，上限 %.1fs）",
                            runStart.getBeatOrder(), runDuration, runDialogueChars, maxDialogueRun),
                    "建议将长对白拆解为边动作边交锋的微转折（插切特写道具/环境压迫/信息揭示节拍，提升 actionDensityScore>=45）"));
        }
    }

    private void evaluateBeatTurnGaps(int ep, List<NarrativeBeatNodeEntity> beats,
                                      double maxBeatGap, List<NarrativeGateIssue> issues) {
        if (beats.isEmpty()) {
            return;
        }
        Double prevTurnEnd = null;
        for (NarrativeBeatNodeEntity beat : beats) {
            boolean isHighTurn = TURN_BEAT_TYPES.contains(beat.getBeatType()) && orZero(beat.getTensionScore()) >= 60;
            double start = toDouble(beat.getStartEstSec(), 0.0);
            double end = start + toDouble(beat.getDurationEstSec(), 0.0);
            if (isHighTurn) {
                if (prevTurnEnd != null && start - prevTurnEnd > maxBeatGap) {
                    issues.add(new NarrativeGateIssue(
                            "BEAT_TURN_GAP_TOO_WIDE", "ERROR", ep, beat.getBeatOrder(), beat.getId(), null,
                            "TURN_GAP",
                            String.format(Locale.ROOT,
                                    "第 %d 拍前高张力转折空窗达 %.1fs（阈值 %.1fs）",
                                    beat.getBeatOrder(), start - prevTurnEnd, maxBeatGap),
                            "在两段转折之间补插冲突升级、情报揭示或小反转节拍以保持留存心电图起伏"));
                }
                prevTurnEnd = end;
            }
        }
    }

    private void evaluateCliffhanger(int ep, List<NarrativeBeatNodeEntity> beats,
                                     boolean isFinale, List<NarrativeGateIssue> issues) {
        if (isFinale || beats.isEmpty()) {
            return;
        }
        NarrativeBeatNodeEntity last = beats.getLast();
        if (!"CLIFFHANGER_CUT".equals(last.getBeatType()) || orZero(last.getTensionScore()) < 60) {
            issues.add(new NarrativeGateIssue(
                    "MISSING_EPISODE_CLIFFHANGER", "ERROR", ep, last.getBeatOrder(), last.getId(), null,
                    "CLIFFHANGER",
                    String.format(Locale.ROOT,
                            "非完结集末拍缺少高张力断章钩子（type=%s, tension=%d）",
                            last.getBeatType(), orZero(last.getTensionScore())),
                    "将末拍调整为 CLIFFHANGER_CUT 并保持张力评分 >= 60，指引下一集兑现"));
        }
    }

    private int evaluateEpistemicContinuity(Long projectId,
                                            int episodeNumber,
                                            List<NarrativeBeatNodeEntity> beats,
                                            List<EpistemicFactStateEntity> epistemicStates,
                                            Map<String, List<EpistemicFactStateEntity>> factsByCode,
                                            Map<Long, String> charNames,
                                            Map<String, Long> charNameToId,
                                            List<NarrativeGateIssue> issues) {
        if (epistemicStates.isEmpty()) {
            return 0;
        }
        int leakCount = 0;
        Set<String> reportedKeys = new HashSet<>();

        // 1. 节拍显式引用事实 & 摘要关键词扫描
        for (NarrativeBeatNodeEntity beat : beats) {
            List<Long> beatActors = resolveBeatActorAssetIds(projectId, beat);
            List<String> refCodes = readStringList(beat.getReferencedFactCodesJson());
            for (String factCode : refCodes) {
                List<EpistemicFactStateEntity> states = factsByCode.getOrDefault(factCode, List.of());
                for (EpistemicFactStateEntity state : states) {
                    if (!beatActors.isEmpty() && !beatActors.contains(state.getCharacterAssetId())) {
                        continue;
                    }
                    if (isLeakedAt(state, episodeNumber, beat.getBeatOrder())) {
                        String dedup = "REF:" + beat.getId() + ":" + state.getCharacterAssetId() + ":" + factCode;
                        if (reportedKeys.add(dedup)) {
                            leakCount++;
                            issues.add(leakIssue(episodeNumber, beat.getBeatOrder(), beat.getId(),
                                    state, charNames.get(state.getCharacterAssetId()),
                                    "节拍显式引用了角色尚未获知的秘密事实"));
                        }
                    }
                }
            }
            String summaryLower = beat.getSummary() == null ? "" : beat.getSummary().toLowerCase(Locale.ROOT);
            for (EpistemicFactStateEntity state : epistemicStates) {
                if (!beatActors.contains(state.getCharacterAssetId())) {
                    continue;
                }
                if (!isLeakedAt(state, episodeNumber, beat.getBeatOrder())) {
                    continue;
                }
                String matchedKw = findMatchedKeyword(summaryLower, readStringList(state.getLeakKeywordsJson()));
                if (matchedKw != null) {
                    String dedup = "SUM:" + beat.getId() + ":" + state.getCharacterAssetId() + ":" + state.getFactCode();
                    if (reportedKeys.add(dedup)) {
                        leakCount++;
                        issues.add(leakIssue(episodeNumber, beat.getBeatOrder(), beat.getId(),
                                state, charNames.get(state.getCharacterAssetId()),
                                "节拍摘要命中未获知秘密关键词「" + matchedKw + "」"));
                    }
                }
            }
        }

        // 2. 扫描严格锁定在当前 projectId 的 Script.id 下的剧本场次台词
        List<ScriptEpisode> scriptEps = ownership.findProjectScriptEpisodes(projectId, episodeNumber);
        if (!scriptEps.isEmpty()) {
            List<Long> epIds = scriptEps.stream().map(ScriptEpisode::getId).toList();
            List<ScriptSceneItem> scenes = ownership.findProjectScriptScenes(projectId, epIds);
            int maxBeatOrder = beats.isEmpty() ? 0 : beats.getLast().getBeatOrder();
            for (ScriptSceneItem scene : scenes) {
                if (scene.getDialogues() == null || scene.getDialogues().isBlank()) {
                    continue;
                }
                JsonNode dlgArr = json.read(scene.getDialogues(), JsonNode.class);
                if (dlgArr == null || !dlgArr.isArray()) {
                    continue;
                }
                for (JsonNode item : dlgArr) {
                    String line = item.path("content").asText("");
                    if (line.isBlank()) {
                        continue;
                    }
                    Long speakerAssetId = parseOptionalId(item.get("character_asset_id"));
                    if (speakerAssetId == null) {
                        String speakerName = item.path("character_name").asText("").trim().toLowerCase(Locale.ROOT);
                        speakerAssetId = charNameToId.get(speakerName);
                    }
                    if (speakerAssetId == null) {
                        continue;
                    }
                    String lineLower = line.toLowerCase(Locale.ROOT);
                    for (EpistemicFactStateEntity state : epistemicStates) {
                        if (!speakerAssetId.equals(state.getCharacterAssetId())) {
                            continue;
                        }
                        if (!isLeakedAt(state, episodeNumber, maxBeatOrder)) {
                            continue;
                        }
                        String matchedKw = findMatchedKeyword(lineLower, readStringList(state.getLeakKeywordsJson()));
                        if (matchedKw != null) {
                            String dedup = "SCR:" + scene.getId() + ":" + speakerAssetId + ":" + state.getFactCode();
                            if (reportedKeys.add(dedup)) {
                                leakCount++;
                                issues.add(leakIssue(episodeNumber, maxBeatOrder, null,
                                        state, charNames.get(speakerAssetId),
                                        "剧本场次 " + scene.getSceneNumber() + " 台词命中未获知关键词「" + matchedKw + "」"));
                            }
                        }
                    }
                }
            }
        }

        // 3. 扫描严格锁定在当前 projectId 的 Storyboard.id 下的分镜镜头台词
        List<StoryboardEpisode> sbEpisodes = ownership.findProjectStoryboardEpisodes(projectId, episodeNumber);
        if (!sbEpisodes.isEmpty()) {
            int maxBeatOrder = beats.isEmpty() ? 0 : beats.getLast().getBeatOrder();
            for (StoryboardEpisode sbEp : sbEpisodes) {
                List<StoryboardItem> shots = ownership.findProjectShotsByEpisode(projectId, sbEp.getId());
                for (StoryboardItem shot : shots) {
                    if (shot.getDialogue() == null || shot.getDialogue().isBlank()) {
                        continue;
                    }
                    String dlgLower = shot.getDialogue().toLowerCase(Locale.ROOT);
                    List<Long> shotCharAssets = new ArrayList<>();
                    if (shot.getCharacterIds() != null && !shot.getCharacterIds().isBlank()) {
                        for (Long itemId : readLongList(shot.getCharacterIds())) {
                            Long parentId = ownership.resolveAssetIdFromAssetItem(projectId, itemId);
                            if (parentId != null) {
                                shotCharAssets.add(parentId);
                            }
                        }
                    }
                    for (EpistemicFactStateEntity state : epistemicStates) {
                        if (!shotCharAssets.isEmpty() && !shotCharAssets.contains(state.getCharacterAssetId())) {
                            continue;
                        }
                        if (!isLeakedAt(state, episodeNumber, maxBeatOrder)) {
                            continue;
                        }
                        String matchedKw = findMatchedKeyword(dlgLower, readStringList(state.getLeakKeywordsJson()));
                        if (matchedKw != null) {
                            String dedup = "SHOT:" + shot.getId() + ":" + state.getCharacterAssetId() + ":" + state.getFactCode();
                            if (reportedKeys.add(dedup)) {
                                leakCount++;
                                issues.add(leakIssue(episodeNumber, maxBeatOrder, null,
                                        state, charNames.get(state.getCharacterAssetId()),
                                        "分镜镜头 #" + shot.getId() + " 台词命中未获知关键词「" + matchedKw + "」"));
                            }
                        }
                    }
                }
            }
        }

        return leakCount;
    }

    private int evaluateOverdueForeshadows(int episodeNumber, List<NarrativeForeshadowLedgerEntity> foreshadows,
                                           List<NarrativeGateIssue> issues) {
        int overdue = 0;
        for (NarrativeForeshadowLedgerEntity f : foreshadows) {
            boolean open = "PLANTED".equals(f.getStatus()) || "REINFORCED".equals(f.getStatus());
            if (open && episodeNumber > orZero(f.getExpectedPayoffEpisode())) {
                overdue++;
                issues.add(new NarrativeGateIssue(
                        "OVERDUE_FORESHADOW_THREAD", "ERROR", episodeNumber, null, null, f.getClueAssetId(),
                        f.getThreadCode(),
                        String.format(Locale.ROOT, "伏笔「%s」(%s) 预计在第%d集回收，至第%d集仍为 %s",
                                f.getTitle(), f.getThreadCode(), f.getExpectedPayoffEpisode(),
                                episodeNumber, f.getStatus()),
                        "请在本集新增回收节拍并更新伏笔状态为 PAID_OFF，或调整 expectedPayoffEpisode/WAIVED"));
            }
        }
        return overdue;
    }

    private List<Long> resolveBeatActorAssetIds(Long projectId, NarrativeBeatNodeEntity beat) {
        Set<Long> ids = new LinkedHashSet<>(readLongList(beat.getActorAssetIdsJson()));
        List<Long> shotIds = readLongList(beat.getLinkedShotIdsJson());
        for (Long shotId : shotIds) {
            StoryboardItem shot = ownership.requireOwnedShotIfPresent(projectId, shotId);
            if (shot != null && shot.getCharacterIds() != null && !shot.getCharacterIds().isBlank()) {
                for (Long charItemId : readLongList(shot.getCharacterIds())) {
                    Long parentAssetId = ownership.resolveAssetIdFromAssetItem(projectId, charItemId);
                    if (parentAssetId != null) {
                        ids.add(parentAssetId);
                    }
                }
            }
        }
        return new ArrayList<>(ids);
    }

    private boolean isKnownAt(EpistemicFactStateEntity state, int episodeNumber, int beatOrder) {
        if ("UNKNOWN".equals(state.getKnowledgeMode())) {
            return false;
        }
        int knownEp = state.getKnownFromEpisode() == null ? 9999 : state.getKnownFromEpisode();
        int knownBeat = state.getKnownFromBeatOrder() == null ? 0 : state.getKnownFromBeatOrder();
        if (episodeNumber > knownEp) {
            return true;
        }
        return episodeNumber == knownEp && beatOrder >= knownBeat;
    }

    private boolean isLeakedAt(EpistemicFactStateEntity state, int episodeNumber, int beatOrder) {
        if ("UNKNOWN".equals(state.getKnowledgeMode())) {
            return true;
        }
        if ("MISLED".equals(state.getKnowledgeMode()) || "SUSPECTS".equals(state.getKnowledgeMode())) {
            return false;
        }
        return !isKnownAt(state, episodeNumber, beatOrder);
    }

    private NarrativeGateIssue leakIssue(int ep, Integer beatOrder, Long beatId,
                                         EpistemicFactStateEntity state, String charName, String reason) {
        String label = charName == null ? ("角色#" + state.getCharacterAssetId()) : charName;
        return new NarrativeGateIssue(
                "EPISTEMIC_KNOWLEDGE_LEAK", "ERROR", ep, beatOrder, beatId, state.getCharacterAssetId(),
                state.getFactCode(),
                String.format(Locale.ROOT,
                        "知情权穿帮：%s 在 E%d/B%s %s（fact=%s, 知晓节点=E%d/B%d, 模式=%s）",
                        label, ep, beatOrder == null ? "?" : beatOrder, reason,
                        state.getFactCode(), state.getKnownFromEpisode(), state.getKnownFromBeatOrder(),
                        state.getKnowledgeMode()),
                "改写台词或将该角色的事实揭示节点提前，或补充误导态 MISLED 表达猜测");
    }

    private String findMatchedKeyword(String lowerText, List<String> keywords) {
        if (lowerText == null || lowerText.isBlank() || keywords.isEmpty()) {
            return null;
        }
        for (String kw : keywords) {
            if (kw != null && !kw.isBlank() && lowerText.contains(kw.trim().toLowerCase(Locale.ROOT))) {
                return kw.trim();
            }
        }
        return null;
    }

    private Map<Long, String> buildCharacterNameMap(Long projectId) {
        Map<Long, String> map = new LinkedHashMap<>();
        for (Asset asset : ownership.findProjectAssets(projectId, "character")) {
            if (asset.getId() != null) {
                map.put(asset.getId(), asset.getName());
            }
        }
        return map;
    }

    private EpisodeContractView toContractView(NarrativeEpisodeContractEntity e) {
        List<EmotionalArcNode> arc = e.getEmotionalArcJson() == null || e.getEmotionalArcJson().isBlank()
                ? List.of() : json.read(e.getEmotionalArcJson(), ARC_LIST);
        List<NarrativeGateIssue> issues = e.getLastGateIssuesJson() == null || e.getLastGateIssuesJson().isBlank()
                ? List.of() : json.read(e.getLastGateIssuesJson(), ISSUE_LIST);
        return new EpisodeContractView(
                e.getId(),
                e.getProjectId(),
                e.getEpisodeNumber(),
                e.getEpisodeId(),
                e.getOpeningHookType(),
                toDouble(e.getOpeningHookDeadlineSec(), 3.0),
                toDouble(e.getTargetDurationSec(), 120.0),
                toDouble(e.getMaxBeatGapSec(), 35.0),
                toDouble(e.getMaxPureDialogueRunSec(), 20.0),
                e.getCliffhangerType(),
                e.getCliffhangerPayoffEpisode(),
                Integer.valueOf(1).equals(e.getIsFinale()),
                arc == null ? List.of() : arc,
                orZero(e.getRetentionReadinessScore()),
                Integer.valueOf(1).equals(e.getGatePassed()),
                issues == null ? List.of() : issues,
                orZero(e.getVersion()),
                e.getUpdateTime());
    }

    private BeatNodeView toBeatView(NarrativeBeatNodeEntity e) {
        return new BeatNodeView(
                e.getId(),
                e.getProjectId(),
                e.getEpisodeNumber(),
                e.getSceneId(),
                e.getBeatOrder(),
                e.getBeatType(),
                toDouble(e.getStartEstSec(), 0.0),
                toDouble(e.getDurationEstSec(), 0.0),
                orZero(e.getDialogueChars()),
                orZero(e.getActionDensityScore()),
                orZero(e.getTensionScore()),
                e.getSummary(),
                readStringList(e.getReferencedFactCodesJson()),
                readLongList(e.getLinkedShotIdsJson()),
                readLongList(e.getActorAssetIdsJson()),
                orZero(e.getVersion()),
                e.getUpdateTime());
    }

    private ForeshadowView toForeshadowView(NarrativeForeshadowLedgerEntity e) {
        return new ForeshadowView(
                e.getId(),
                e.getProjectId(),
                e.getThreadCode(),
                e.getTitle(),
                e.getDescription(),
                orZero(e.getPlantedEpisode()),
                e.getPlantedBeatId(),
                orZero(e.getExpectedPayoffEpisode()),
                e.getActualPayoffEpisode(),
                e.getActualPayoffBeatId(),
                e.getClueAssetId(),
                e.getStatus(),
                orZero(e.getVersion()),
                e.getUpdateTime());
    }

    private EpistemicStateView toEpistemicView(EpistemicFactStateEntity e, Map<Long, String> charNames) {
        return new EpistemicStateView(
                e.getId(),
                e.getProjectId(),
                e.getFactCode(),
                e.getFactStatement(),
                readStringList(e.getLeakKeywordsJson()),
                e.getCharacterAssetId(),
                charNames.get(e.getCharacterAssetId()),
                e.getKnownFromEpisode() == null ? 9999 : e.getKnownFromEpisode(),
                e.getKnownFromBeatOrder() == null ? 9999 : e.getKnownFromBeatOrder(),
                e.getKnowledgeMode(),
                e.getNotes(),
                orZero(e.getVersion()),
                e.getUpdateTime());
    }

    private List<String> readStringList(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<String> parsed = json.read(raw, STRING_LIST);
        return parsed == null ? List.of() : parsed;
    }

    private List<Long> readLongList(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<Long> parsed = json.read(raw, LONG_LIST);
        return parsed == null ? List.of() : parsed;
    }

    private List<String> sanitizeStrings(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        Set<String> set = new LinkedHashSet<>();
        for (String s : raw) {
            if (s != null && !s.isBlank()) {
                set.add(s.trim());
            }
        }
        return new ArrayList<>(set);
    }

    private List<Long> sanitizeIds(List<Long> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        Set<Long> set = new LinkedHashSet<>();
        for (Long id : raw) {
            if (id != null && id > 0) {
                set.add(id);
            }
        }
        return new ArrayList<>(set);
    }

    private Long parseOptionalId(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isNumber()) {
            long val = node.longValue();
            return val > 0 ? val : null;
        }
        String text = node.asText("").trim();
        if (text.isEmpty()) {
            return null;
        }
        try {
            long val = Long.parseLong(text);
            return val > 0 ? val : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private String normalizeEnum(String raw, Set<String> allowed, String field) {
        if (raw == null || raw.isBlank()) {
            throw SupervisionException.invalid(field + " 不能为空");
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (!allowed.contains(upper)) {
            throw SupervisionException.invalid(field + " 取值无效: " + raw);
        }
        return upper;
    }

    private String nonBlankOrDefault(String raw, String defaultVal) {
        return raw == null || raw.isBlank() ? defaultVal : raw.trim().toUpperCase(Locale.ROOT);
    }

    private String trimOrNull(String raw) {
        return raw == null || raw.isBlank() ? null : raw.trim();
    }

    private int boundedInt(Integer value, int defaultVal, int min, int max) {
        int v = value == null ? defaultVal : value;
        return Math.max(min, Math.min(max, v));
    }

    private double boundedDouble(Double value, double defaultVal, double min, double max, String field) {
        double v = value == null ? defaultVal : value;
        if (!Double.isFinite(v) || v < min || v > max) {
            throw SupervisionException.invalid(field + " 超出有效范围 [" + min + ", " + max + "]");
        }
        return v;
    }

    private BigDecimal dec(double value, int scale) {
        return BigDecimal.valueOf(value).setScale(scale, RoundingMode.HALF_UP);
    }

    private double toDouble(BigDecimal value, double fallback) {
        return value == null ? fallback : value.doubleValue();
    }

    private double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private int orZero(Integer value) {
        return value == null ? 0 : value;
    }
}

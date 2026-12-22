package com.stonewu.fusion.service.supervision.phase2b;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.stonewu.fusion.entity.supervision.phase2b.TargetTrajectoryStepEntity;
import com.stonewu.fusion.mapper.supervision.phase2b.TargetTrajectoryStepMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.TargetKinds;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 模块 2B-3（前半）：全链路创作修订轨迹账本（v0 -> vN）与一键演化 Diff 对比服务
 */
@Service
@RequiredArgsConstructor
public class TrajectoryLedgerService {
    public static final Set<String> REPAIR_LEVELS = Set.of("INITIAL", "L1", "L2", "L3");
    public static final Set<String> VERDICT_STATUSES = Set.of(
            "PENDING", "ONE_SHOT_APPROVED", "APPROVED", "REJECTED", "DIRTY");

    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final TargetTrajectoryStepMapper stepMapper;
    private final Phase2bOwnershipValidator ownershipValidator;
    private final CanvasJson json;

    public record RecordStepRequest(
            Integer episodeNumber,
            String targetKind,
            Long targetId,
            BigDecimal durationSec,
            Integer actionBeatCount,
            Map<String, Object> promptDimensions,
            String promptText,
            List<String> refMediaIds,
            String modelCode,
            Map<String, Object> modelParams,
            BigDecimal precheckScore,
            BigDecimal gateScore,
            String repairLevel,
            Integer computeUnitsCost,
            String verdictStatus,
            Long recipeId) {
    }

    public record TrajectoryStepView(
            Long id,
            Long projectId,
            Integer episodeNumber,
            String targetKind,
            Long targetId,
            int versionNo,
            BigDecimal durationSec,
            Integer actionBeatCount,
            Map<String, Object> promptDimensions,
            String promptText,
            String promptDiffSummary,
            List<String> refMediaIds,
            String modelCode,
            Map<String, Object> modelParams,
            BigDecimal precheckScore,
            BigDecimal gateScore,
            String repairLevel,
            int computeUnitsCost,
            String verdictStatus,
            Long recipeId,
            LocalDateTime createTime) {
    }

    public record DimensionDelta(
            String dimension,
            Object previousValue,
            Object currentValue) {
    }

    public record StepTransitionDiff(
            int fromVersion,
            int toVersion,
            BigDecimal durationDeltaSec,
            Integer actionBeatDelta,
            List<DimensionDelta> changedPromptDimensions,
            boolean promptTextChanged,
            boolean refMediaChanged,
            boolean modelParamsChanged,
            BigDecimal precheckScoreDelta,
            BigDecimal gateScoreDelta,
            String repairLevel,
            int stepComputeCost,
            String verdictStatus,
            String summary) {
    }

    public record TargetTrajectoryDiffView(
            Long projectId,
            String targetKind,
            Long targetId,
            int totalVersions,
            int totalComputeUnitsCost,
            String latestVerdictStatus,
            String stuckDiagnosis,
            List<TrajectoryStepView> steps,
            List<StepTransitionDiff> transitions) {
    }

    @CacheEvict(value = "phase2bFlywheelMetrics", key = "#projectId")
    @Transactional(rollbackFor = Exception.class)
    public TrajectoryStepView recordStep(Long projectId, RecordStepRequest req, Long actorId) {
        if (req == null) {
            throw SupervisionException.invalid("轨迹记录参数不能为空");
        }
        String normalizedKind = ownershipValidator.validateTargetOwnership(projectId, req.targetKind(), req.targetId());
        ownershipValidator.validateMediaList(projectId, req.refMediaIds());

        String repairLevel = (req.repairLevel() == null || req.repairLevel().isBlank())
                ? "INITIAL"
                : req.repairLevel().trim().toUpperCase();
        if (!REPAIR_LEVELS.contains(repairLevel)) {
            throw SupervisionException.invalid("不支持的返修级别: " + repairLevel + "（仅支持 INITIAL/L1/L2/L3）");
        }
        String verdict = (req.verdictStatus() == null || req.verdictStatus().isBlank())
                ? "PENDING"
                : req.verdictStatus().trim().toUpperCase();
        if (!VERDICT_STATUSES.contains(verdict)) {
            throw SupervisionException.invalid("不支持的裁定状态: " + verdict);
        }

        TargetTrajectoryStepEntity previous = stepMapper.selectOne(Wrappers.<TargetTrajectoryStepEntity>lambdaQuery()
                .eq(TargetTrajectoryStepEntity::getProjectId, projectId)
                .eq(TargetTrajectoryStepEntity::getTargetKind, normalizedKind)
                .eq(TargetTrajectoryStepEntity::getTargetId, req.targetId())
                .orderByDesc(TargetTrajectoryStepEntity::getVersionNo)
                .last("LIMIT 1"));

        int nextVersion = previous == null ? 0 : (previous.getVersionNo() + 1);
        Map<String, Object> currDims = req.promptDimensions() == null ? Map.of() : req.promptDimensions();
        Map<String, Object> currParams = req.modelParams() == null ? Map.of() : req.modelParams();
        List<String> currRefs = req.refMediaIds() == null ? List.of() : req.refMediaIds();

        String diffSummary = previous == null
                ? "初始版本 v0（" + repairLevel + "）"
                : computeDiffSummary(toView(previous), req.durationSec(), req.actionBeatCount(),
                currDims, req.promptText(), currRefs, currParams, repairLevel);

        TargetTrajectoryStepEntity entity = TargetTrajectoryStepEntity.builder()
                .projectId(projectId)
                .episodeNumber(req.episodeNumber())
                .targetKind(normalizedKind)
                .targetId(req.targetId())
                .versionNo(nextVersion)
                .durationSec(req.durationSec())
                .actionBeatCount(req.actionBeatCount())
                .promptDimensionsJson(json.write(currDims))
                .promptText(req.promptText())
                .promptDiffSummary(diffSummary)
                .refMediaIdsJson(json.write(currRefs))
                .modelCode(req.modelCode())
                .modelParamsJson(json.write(currParams))
                .precheckScore(req.precheckScore())
                .gateScore(req.gateScore())
                .repairLevel(repairLevel)
                .computeUnitsCost(req.computeUnitsCost() == null ? 0 : Math.max(0, req.computeUnitsCost()))
                .verdictStatus(verdict)
                .recipeId(req.recipeId())
                .actorId(actorId)
                .createTime(LocalDateTime.now())
                .build();
        stepMapper.insert(entity);
        return toView(entity);
    }

    public TargetTrajectoryDiffView getTrajectoryDiff(Long projectId, String targetKind, Long targetId) {
        String normalizedKind = ownershipValidator.validateTargetOwnership(projectId, targetKind, targetId);
        List<TargetTrajectoryStepEntity> rows = stepMapper.selectList(
                Wrappers.<TargetTrajectoryStepEntity>lambdaQuery()
                        .eq(TargetTrajectoryStepEntity::getProjectId, projectId)
                        .eq(TargetTrajectoryStepEntity::getTargetKind, normalizedKind)
                        .eq(TargetTrajectoryStepEntity::getTargetId, targetId)
                        .orderByAsc(TargetTrajectoryStepEntity::getVersionNo));
        List<TrajectoryStepView> steps = rows.stream().map(this::toView).toList();
        List<StepTransitionDiff> transitions = new ArrayList<>();
        int totalCost = 0;
        for (int i = 0; i < steps.size(); i++) {
            TrajectoryStepView curr = steps.get(i);
            totalCost += curr.computeUnitsCost();
            if (i > 0) {
                transitions.add(buildTransition(steps.get(i - 1), curr));
            }
        }
        String latestVerdict = steps.isEmpty() ? "NONE" : steps.getLast().verdictStatus();
        String diagnosis = buildStuckDiagnosis(steps);
        return new TargetTrajectoryDiffView(
                projectId,
                normalizedKind,
                targetId,
                steps.size(),
                totalCost,
                latestVerdict,
                diagnosis,
                steps,
                transitions);
    }

    public List<TrajectoryStepView> listRecentProjectSteps(Long projectId, Integer episodeNumber, int limit) {
        var query = Wrappers.<TargetTrajectoryStepEntity>lambdaQuery()
                .eq(TargetTrajectoryStepEntity::getProjectId, projectId);
        if (episodeNumber != null) {
            query.eq(TargetTrajectoryStepEntity::getEpisodeNumber, episodeNumber);
        }
        query.orderByDesc(TargetTrajectoryStepEntity::getCreateTime)
                .orderByDesc(TargetTrajectoryStepEntity::getId)
                .last("LIMIT " + Math.min(Math.max(limit, 1), 200));
        return stepMapper.selectList(query).stream().map(this::toView).toList();
    }

    public TargetTrajectoryStepEntity requireOwnedStep(Long projectId, Long stepId) {
        TargetTrajectoryStepEntity step = stepMapper.selectById(stepId);
        if (step == null) {
            throw SupervisionException.notFound("轨迹步骤不存在");
        }
        ownershipValidator.requireProjectMatch(projectId, step.getProjectId(), "轨迹步骤", stepId);
        return step;
    }

    private StepTransitionDiff buildTransition(TrajectoryStepView prev, TrajectoryStepView curr) {
        BigDecimal durDelta = (prev.durationSec() != null && curr.durationSec() != null)
                ? curr.durationSec().subtract(prev.durationSec())
                : null;
        Integer beatDelta = (prev.actionBeatCount() != null && curr.actionBeatCount() != null)
                ? (curr.actionBeatCount() - prev.actionBeatCount())
                : null;
        List<DimensionDelta> dimDeltas = diffDimensions(prev.promptDimensions(), curr.promptDimensions());
        boolean promptChanged = !Objects.equals(prev.promptText(), curr.promptText());
        boolean refsChanged = !Objects.equals(prev.refMediaIds(), curr.refMediaIds());
        boolean paramsChanged = !Objects.equals(prev.modelParams(), curr.modelParams())
                || !Objects.equals(prev.modelCode(), curr.modelCode());
        BigDecimal precheckDelta = (prev.precheckScore() != null && curr.precheckScore() != null)
                ? curr.precheckScore().subtract(prev.precheckScore())
                : null;
        BigDecimal gateDelta = (prev.gateScore() != null && curr.gateScore() != null)
                ? curr.gateScore().subtract(prev.gateScore())
                : null;
        return new StepTransitionDiff(
                prev.versionNo(),
                curr.versionNo(),
                durDelta,
                beatDelta,
                dimDeltas,
                promptChanged,
                refsChanged,
                paramsChanged,
                precheckDelta,
                gateDelta,
                curr.repairLevel(),
                curr.computeUnitsCost(),
                curr.verdictStatus(),
                curr.promptDiffSummary());
    }

    private String computeDiffSummary(TrajectoryStepView prev, BigDecimal currDuration, Integer currBeats,
                                      Map<String, Object> currDims, String currPrompt,
                                      List<String> currRefs, Map<String, Object> currParams, String repairLevel) {
        List<String> parts = new ArrayList<>();
        if (!Objects.equals(prev.durationSec(), currDuration)) {
            parts.add("时长 " + prev.durationSec() + "s -> " + currDuration + "s");
        }
        if (!Objects.equals(prev.actionBeatCount(), currBeats)) {
            parts.add("动作节拍 " + prev.actionBeatCount() + " -> " + currBeats);
        }
        List<DimensionDelta> dimDeltas = diffDimensions(prev.promptDimensions(), currDims);
        if (!dimDeltas.isEmpty()) {
            List<String> names = dimDeltas.stream().map(DimensionDelta::dimension).toList();
            parts.add("变更槽位[" + String.join(",", names) + "]");
        }
        if (!Objects.equals(prev.promptText(), currPrompt)) {
            parts.add("提示词正文已更新");
        }
        if (!Objects.equals(prev.refMediaIds(), currRefs)) {
            parts.add("参考图绑定变更(" + prev.refMediaIds().size() + "->" + currRefs.size() + ")");
        }
        if (!Objects.equals(prev.modelParams(), currParams)) {
            parts.add("模型参数已调整");
        }
        if (parts.isEmpty()) {
            parts.add("参数与提示词无实质变化（同参数重试）");
        }
        return "[" + repairLevel + "] " + String.join("；", parts);
    }

    private List<DimensionDelta> diffDimensions(Map<String, Object> prev, Map<String, Object> curr) {
        Set<String> keys = new LinkedHashSet<>();
        if (prev != null) {
            keys.addAll(prev.keySet());
        }
        if (curr != null) {
            keys.addAll(curr.keySet());
        }
        List<DimensionDelta> deltas = new ArrayList<>();
        for (String key : keys) {
            Object oldVal = prev == null ? null : prev.get(key);
            Object newVal = curr == null ? null : curr.get(key);
            if (!Objects.equals(oldVal, newVal)) {
                deltas.add(new DimensionDelta(key, oldVal, newVal));
            }
        }
        return deltas;
    }

    private String buildStuckDiagnosis(List<TrajectoryStepView> steps) {
        if (steps.isEmpty()) {
            return "暂无演化轨迹记录";
        }
        long rejectedCount = steps.stream().filter(s -> "REJECTED".equals(s.verdictStatus())).count();
        TrajectoryStepView last = steps.getLast();
        if (rejectedCount >= 3) {
            boolean highBeats = last.actionBeatCount() != null && last.actionBeatCount() >= 3;
            boolean longDuration = last.durationSec() != null && last.durationSec().doubleValue() > 6.5;
            if (highBeats || longDuration) {
                return "连续 " + rejectedCount + " 轮未过审，且单镜动作节拍偏多或时长偏长，建议立即执行 L3 拆镜降载。";
            }
            return "连续 " + rejectedCount + " 轮未过审，建议切换 L2 锁锚点微创契约或引入高胜率 ShotRecipe 骨架。";
        }
        if ("ONE_SHOT_APPROVED".equals(last.verdictStatus())) {
            return "一次过审标杆镜头，建议直接蒸馏沉淀为高胜率 ShotRecipe 配方。";
        }
        return "当前累计 " + steps.size() + " 个版本，最新状态：" + last.verdictStatus();
    }

    TrajectoryStepView toView(TargetTrajectoryStepEntity entity) {
        Map<String, Object> dims = entity.getPromptDimensionsJson() == null || entity.getPromptDimensionsJson().isBlank()
                ? Map.of()
                : json.read(entity.getPromptDimensionsJson(), MAP_TYPE);
        List<String> refs = entity.getRefMediaIdsJson() == null || entity.getRefMediaIdsJson().isBlank()
                ? List.of()
                : json.read(entity.getRefMediaIdsJson(), STRING_LIST);
        Map<String, Object> params = entity.getModelParamsJson() == null || entity.getModelParamsJson().isBlank()
                ? Map.of()
                : json.read(entity.getModelParamsJson(), MAP_TYPE);
        return new TrajectoryStepView(
                entity.getId(),
                entity.getProjectId(),
                entity.getEpisodeNumber(),
                entity.getTargetKind(),
                entity.getTargetId(),
                entity.getVersionNo() == null ? 0 : entity.getVersionNo(),
                entity.getDurationSec(),
                entity.getActionBeatCount(),
                dims == null ? Map.of() : dims,
                entity.getPromptText(),
                entity.getPromptDiffSummary(),
                refs == null ? List.of() : refs,
                entity.getModelCode(),
                params == null ? Map.of() : params,
                entity.getPrecheckScore(),
                entity.getGateScore(),
                entity.getRepairLevel(),
                entity.getComputeUnitsCost() == null ? 0 : entity.getComputeUnitsCost(),
                entity.getVerdictStatus(),
                entity.getRecipeId(),
                entity.getCreateTime());
    }
}

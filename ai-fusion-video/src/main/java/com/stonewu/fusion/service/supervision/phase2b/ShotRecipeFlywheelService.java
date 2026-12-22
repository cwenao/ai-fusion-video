package com.stonewu.fusion.service.supervision.phase2b;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.stonewu.fusion.entity.supervision.phase2b.RepairPrescriptionEntity;
import com.stonewu.fusion.entity.supervision.phase2b.ShotRecipeEntity;
import com.stonewu.fusion.entity.supervision.phase2b.TargetTrajectoryStepEntity;
import com.stonewu.fusion.mapper.supervision.phase2b.RepairPrescriptionMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.ShotRecipeMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.TargetTrajectoryStepMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.SupervisionException;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 模块 2B-3（后半）：高胜率镜头配方（Shot Recipe）蒸馏、Top-K 智能召回、优胜劣汰升降权与飞轮复利指标看板
 */
@Service
@RequiredArgsConstructor
public class ShotRecipeFlywheelService {
    public static final Set<String> SCOPES = Set.of("PROJECT", "GLOBAL");
    public static final List<String> PROMPT_SLOT_KEYS = List.of(
            "subjectIdentity", "costumeAppearance", "sceneLighting", "framingAxis",
            "cameraMotion", "atomicActionArc", "emotionExpression", "continuityAnchor");

    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final ShotRecipeMapper recipeMapper;
    private final TargetTrajectoryStepMapper trajectoryMapper;
    private final RepairPrescriptionMapper prescriptionMapper;
    private final Phase2bOwnershipValidator ownershipValidator;
    private final CanvasJson json;

    public record DistillRecipeRequest(
            String scope,
            String title,
            String genreStyleTag,
            String sceneCategory,
            String framingScale,
            String cameraMotion,
            BigDecimal optimalDurationMinSec,
            BigDecimal optimalDurationMaxSec,
            String continuityLinkMode,
            Map<String, Object> promptSlotSkeleton,
            List<String> refBindingPattern,
            List<String> negativeGuardTerms,
            Map<String, Object> modelParams,
            String sourceTargetKind,
            Long sourceTargetId,
            Long sourceStepId) {
    }

    public record RecommendRecipeRequest(
            String genreStyleTag,
            String sceneCategory,
            String framingScale,
            String cameraMotion,
            BigDecimal targetDurationSec,
            boolean includeGlobal,
            Integer topK) {
    }

    public record RecipeFeedbackRequest(
            Long recipeId,
            boolean approved,
            String note) {
    }

    public record ShotRecipeView(
            Long id,
            Long projectId,
            String scope,
            String title,
            String genreStyleTag,
            String sceneCategory,
            String framingScale,
            String cameraMotion,
            BigDecimal optimalDurationMinSec,
            BigDecimal optimalDurationMaxSec,
            String continuityLinkMode,
            Map<String, Object> promptSlotSkeleton,
            List<String> refBindingPattern,
            List<String> negativeGuardTerms,
            Map<String, Object> modelParams,
            String sourceTargetKind,
            Long sourceTargetId,
            Long sourceStepId,
            int reuseCount,
            int approvedCount,
            int rejectedCount,
            BigDecimal winRateScore,
            double matchScore,
            boolean active,
            LocalDateTime createTime,
            LocalDateTime updateTime) {
    }

    public record EpisodeFlywheelPoint(
            int episodeNumber,
            int totalTargets,
            int approvedTargets,
            int oneShotApprovedTargets,
            double oneShotApprovalRatePct,
            int totalComputeUnits,
            double avgCostPerApprovedShot) {
    }

    public record FlywheelMetricsView(
            Long projectId,
            int activeRecipeCount,
            double overallOneShotApprovalRatePct,
            double avgCostPerApprovedShot,
            Map<String, Integer> repairLevelDistribution,
            Map<String, Double> repairLevelRatioPct,
            List<EpisodeFlywheelPoint> episodeTrend,
            List<ShotRecipeView> topRecipes) {
    }

    @CacheEvict(value = "phase2bFlywheelMetrics", key = "#projectId")
    @Transactional(rollbackFor = Exception.class)
    public ShotRecipeView distillRecipe(Long projectId, DistillRecipeRequest req, Long actorId) {
        if (req == null) {
            throw SupervisionException.invalid("镜头配方蒸馏参数不能为空");
        }
        String scope = (req.scope() == null || req.scope().isBlank()) ? "PROJECT" : req.scope().trim().toUpperCase();
        if (!SCOPES.contains(scope)) {
            throw SupervisionException.invalid("不支持的配方范围: " + scope + "（仅支持 PROJECT/GLOBAL）");
        }
        if (req.title() == null || req.title().isBlank()) {
            throw SupervisionException.invalid("配方标题不能为空");
        }
        if (req.genreStyleTag() == null || req.genreStyleTag().isBlank()
                || req.sceneCategory() == null || req.sceneCategory().isBlank()
                || req.framingScale() == null || req.framingScale().isBlank()
                || req.cameraMotion() == null || req.cameraMotion().isBlank()) {
            throw SupervisionException.invalid("题材画风、场次类型、景别与运镜原语均不能为空");
        }

        String normalizedSourceKind = null;
        if (req.sourceTargetKind() != null && !req.sourceTargetKind().isBlank() && req.sourceTargetId() != null) {
            normalizedSourceKind = ownershipValidator.validateTargetOwnership(
                    projectId, req.sourceTargetKind(), req.sourceTargetId());
        }

        TargetTrajectoryStepEntity sourceStep = null;
        if (req.sourceStepId() != null) {
            sourceStep = trajectoryMapper.selectById(req.sourceStepId());
            if (sourceStep == null) {
                throw SupervisionException.notFound("蒸馏来源轨迹步骤不存在");
            }
            ownershipValidator.requireProjectMatch(projectId, sourceStep.getProjectId(), "轨迹步骤", req.sourceStepId());
        }

        BigDecimal minDur = req.optimalDurationMinSec() != null
                ? req.optimalDurationMinSec()
                : (sourceStep != null && sourceStep.getDurationSec() != null
                ? sourceStep.getDurationSec().subtract(BigDecimal.valueOf(0.5)).max(BigDecimal.ONE)
                : BigDecimal.valueOf(3.0));
        BigDecimal maxDur = req.optimalDurationMaxSec() != null
                ? req.optimalDurationMaxSec()
                : (sourceStep != null && sourceStep.getDurationSec() != null
                ? sourceStep.getDurationSec().add(BigDecimal.valueOf(1.0))
                : BigDecimal.valueOf(5.5));
        if (minDur.compareTo(BigDecimal.ZERO) <= 0 || maxDur.compareTo(minDur) < 0) {
            throw SupervisionException.invalid("黄金时长区间不合法（需满足 0 < minSec <= maxSec）");
        }

        Map<String, Object> skeleton = buildEightDimSkeleton(req.promptSlotSkeleton(), sourceStep);
        List<String> refPattern = (req.refBindingPattern() == null || req.refBindingPattern().isEmpty())
                ? List.of("角色变体基准三视图", "上镜尾帧连续性锚点")
                : req.refBindingPattern();
        List<String> negativeGuards = (req.negativeGuardTerms() == null || req.negativeGuardTerms().isEmpty())
                ? List.of("facial morphing", "deformed hands", "abrupt jump cut")
                : req.negativeGuardTerms();
        Map<String, Object> modelParams = req.modelParams() == null ? Map.of() : req.modelParams();

        LocalDateTime now = LocalDateTime.now();
        // 初始 1 次标杆认证，采用拉普拉斯平滑 (approved + 2) / (approved + rejected + 3) = 3/4 = 0.7500
        BigDecimal initialScore = calculateSmoothedWinRate(1, 0);
        ShotRecipeEntity entity = ShotRecipeEntity.builder()
                .projectId(projectId)
                .scope(scope)
                .title(req.title().trim())
                .genreStyleTag(req.genreStyleTag().trim())
                .sceneCategory(req.sceneCategory().trim())
                .framingScale(req.framingScale().trim())
                .cameraMotion(req.cameraMotion().trim())
                .optimalDurationMinSec(minDur.setScale(2, RoundingMode.HALF_UP))
                .optimalDurationMaxSec(maxDur.setScale(2, RoundingMode.HALF_UP))
                .continuityLinkMode(req.continuityLinkMode() == null ? "LAST_FRAME_BRIDGE" : req.continuityLinkMode().trim())
                .promptSlotSkeletonJson(json.write(skeleton))
                .refBindingPatternJson(json.write(refPattern))
                .negativeGuardTermsJson(json.write(negativeGuards))
                .modelParamsJson(json.write(modelParams))
                .sourceTargetKind(normalizedSourceKind)
                .sourceTargetId(req.sourceTargetId())
                .sourceStepId(req.sourceStepId())
                .reuseCount(0)
                .approvedCount(1)
                .rejectedCount(0)
                .winRateScore(initialScore)
                .active(1)
                .createdBy(actorId)
                .createTime(now)
                .updateTime(now)
                .build();
        recipeMapper.insert(entity);
        return toView(entity, 1.0);
    }

    public List<ShotRecipeView> recommendRecipes(Long projectId, RecommendRecipeRequest req) {
        int topK = (req == null || req.topK() == null) ? 5 : Math.min(Math.max(req.topK(), 1), 20);
        boolean includeGlobal = req == null || req.includeGlobal();
        List<ShotRecipeEntity> candidates = recipeMapper.selectList(Wrappers.<ShotRecipeEntity>lambdaQuery()
                .eq(ShotRecipeEntity::getActive, 1)
                .and(wrapper -> {
                    wrapper.eq(ShotRecipeEntity::getProjectId, projectId);
                    if (includeGlobal) {
                        wrapper.or().eq(ShotRecipeEntity::getScope, "GLOBAL");
                    }
                }));

        List<ShotRecipeView> scored = new ArrayList<>(candidates.size());
        for (ShotRecipeEntity recipe : candidates) {
            double score = computeMatchScore(recipe, projectId, req);
            scored.add(toView(recipe, Math.round(score * 1000.0) / 1000.0));
        }
        scored.sort(Comparator.comparingDouble(ShotRecipeView::matchScore).reversed()
                .thenComparing(ShotRecipeView::winRateScore, Comparator.reverseOrder())
                .thenComparing(ShotRecipeView::id, Comparator.reverseOrder()));
        return scored.size() > topK ? scored.subList(0, topK) : scored;
    }

    /**
     * 记录配方复用后的过审/打回反馈，采用行锁原子更新胜率评分（优胜劣汰闭环）。
     */
    @CacheEvict(value = "phase2bFlywheelMetrics", key = "#projectId")
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public ShotRecipeView recordFeedback(Long projectId, RecipeFeedbackRequest req) {
        if (req == null || req.recipeId() == null) {
            throw SupervisionException.invalid("recipeId 不能为空");
        }
        ShotRecipeEntity locked = recipeMapper.selectByIdForUpdate(req.recipeId());
        if (locked == null) {
            throw SupervisionException.notFound("镜头配方不存在");
        }
        if (!"GLOBAL".equals(locked.getScope())) {
            ownershipValidator.requireProjectMatch(projectId, locked.getProjectId(), "镜头配方", req.recipeId());
        }
        int reuse = (locked.getReuseCount() == null ? 0 : locked.getReuseCount()) + 1;
        int approved = (locked.getApprovedCount() == null ? 0 : locked.getApprovedCount()) + (req.approved() ? 1 : 0);
        int rejected = (locked.getRejectedCount() == null ? 0 : locked.getRejectedCount()) + (req.approved() ? 0 : 1);
        BigDecimal newScore = calculateSmoothedWinRate(approved, rejected);

        locked.setReuseCount(reuse);
        locked.setApprovedCount(approved);
        locked.setRejectedCount(rejected);
        locked.setWinRateScore(newScore);
        // 若连续被打回且平滑胜率跌破 0.30 且复用超过 5 次，自动降权停用
        if (reuse >= 5 && newScore.doubleValue() < 0.30) {
            locked.setActive(0);
        }
        locked.setUpdateTime(LocalDateTime.now());
        recipeMapper.updateById(locked);
        return toView(locked, newScore.doubleValue());
    }

    @Cacheable(value = "phase2bFlywheelMetrics", key = "#projectId")
    public FlywheelMetricsView getFlywheelMetrics(Long projectId) {
        List<TargetTrajectoryStepEntity> allSteps = trajectoryMapper.selectList(
                Wrappers.<TargetTrajectoryStepEntity>lambdaQuery()
                        .eq(TargetTrajectoryStepEntity::getProjectId, projectId)
                        .orderByAsc(TargetTrajectoryStepEntity::getEpisodeNumber)
                        .orderByAsc(TargetTrajectoryStepEntity::getVersionNo));

        // 按分集分组聚合每个目标的最终状态与总算力
        Map<Integer, Map<String, List<TargetTrajectoryStepEntity>>> byEpisodeAndTarget = new TreeMap<>();
        Map<String, Integer> repairDist = new LinkedHashMap<>();
        repairDist.put("L1", 0);
        repairDist.put("L2", 0);
        repairDist.put("L3", 0);

        for (TargetTrajectoryStepEntity step : allSteps) {
            int ep = step.getEpisodeNumber() == null ? 1 : step.getEpisodeNumber();
            String key = step.getTargetKind() + "#" + step.getTargetId();
            byEpisodeAndTarget
                    .computeIfAbsent(ep, ignored -> new LinkedHashMap<>())
                    .computeIfAbsent(key, ignored -> new ArrayList<>())
                    .add(step);
            if (step.getRepairLevel() != null && repairDist.containsKey(step.getRepairLevel())) {
                repairDist.merge(step.getRepairLevel(), 1, Integer::sum);
            }
        }

        // 结合微创返修处方统计 L1/L2/L3 分布（若轨迹中未记录处方，则补充处方统计）
        List<RepairPrescriptionEntity> prescriptions = prescriptionMapper.selectList(
                Wrappers.<RepairPrescriptionEntity>lambdaQuery()
                        .eq(RepairPrescriptionEntity::getProjectId, projectId));
        if (repairDist.values().stream().mapToInt(Integer::intValue).sum() == 0 && !prescriptions.isEmpty()) {
            for (RepairPrescriptionEntity p : prescriptions) {
                if (SurgicalRepairRouterService.LEVEL_L1.equals(p.getRepairLevel())) {
                    repairDist.merge("L1", 1, Integer::sum);
                } else if (SurgicalRepairRouterService.LEVEL_L2.equals(p.getRepairLevel())) {
                    repairDist.merge("L2", 1, Integer::sum);
                } else if (SurgicalRepairRouterService.LEVEL_L3.equals(p.getRepairLevel())) {
                    repairDist.merge("L3", 1, Integer::sum);
                }
            }
        }

        int totalTargetsAll = 0;
        int totalApprovedAll = 0;
        int totalOneShotAll = 0;
        int totalCostAll = 0;
        List<EpisodeFlywheelPoint> trend = new ArrayList<>();

        for (Map.Entry<Integer, Map<String, List<TargetTrajectoryStepEntity>>> entry : byEpisodeAndTarget.entrySet()) {
            int ep = entry.getKey();
            Map<String, List<TargetTrajectoryStepEntity>> targets = entry.getValue();
            int epTargets = targets.size();
            int epApproved = 0;
            int epOneShot = 0;
            int epCost = 0;

            for (List<TargetTrajectoryStepEntity> targetSteps : targets.values()) {
                for (TargetTrajectoryStepEntity st : targetSteps) {
                    epCost += st.getComputeUnitsCost() == null ? 0 : st.getComputeUnitsCost();
                }
                TargetTrajectoryStepEntity first = targetSteps.getFirst();
                TargetTrajectoryStepEntity last = targetSteps.getLast();
                boolean isOneShot = "ONE_SHOT_APPROVED".equals(first.getVerdictStatus())
                        || (targetSteps.size() == 1 && "APPROVED".equals(first.getVerdictStatus()));
                boolean isApproved = isOneShot
                        || "APPROVED".equals(last.getVerdictStatus())
                        || "ONE_SHOT_APPROVED".equals(last.getVerdictStatus());
                if (isOneShot) {
                    epOneShot++;
                }
                if (isApproved) {
                    epApproved++;
                }
            }

            double oneShotPct = epTargets == 0 ? 0.0 : round1(epOneShot * 100.0 / epTargets);
            double avgCost = epApproved == 0 ? 0.0 : round1((double) epCost / epApproved);
            trend.add(new EpisodeFlywheelPoint(ep, epTargets, epApproved, epOneShot, oneShotPct, epCost, avgCost));

            totalTargetsAll += epTargets;
            totalApprovedAll += epApproved;
            totalOneShotAll += epOneShot;
            totalCostAll += epCost;
        }

        int repairTotal = repairDist.values().stream().mapToInt(Integer::intValue).sum();
        Map<String, Double> repairRatio = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> e : repairDist.entrySet()) {
            repairRatio.put(e.getKey(), repairTotal == 0 ? 0.0 : round1(e.getValue() * 100.0 / repairTotal));
        }

        List<ShotRecipeEntity> activeRecipes = recipeMapper.selectList(Wrappers.<ShotRecipeEntity>lambdaQuery()
                .eq(ShotRecipeEntity::getActive, 1)
                .and(w -> w.eq(ShotRecipeEntity::getProjectId, projectId).or().eq(ShotRecipeEntity::getScope, "GLOBAL"))
                .orderByDesc(ShotRecipeEntity::getWinRateScore)
                .orderByDesc(ShotRecipeEntity::getApprovedCount));
        List<ShotRecipeView> topRecipes = activeRecipes.stream()
                .limit(10)
                .map(r -> toView(r, r.getWinRateScore() == null ? 0.0 : r.getWinRateScore().doubleValue()))
                .toList();

        double overallOneShot = totalTargetsAll == 0 ? 0.0 : round1(totalOneShotAll * 100.0 / totalTargetsAll);
        double overallAvgCost = totalApprovedAll == 0 ? 0.0 : round1((double) totalCostAll / totalApprovedAll);

        return new FlywheelMetricsView(
                projectId,
                activeRecipes.size(),
                overallOneShot,
                overallAvgCost,
                repairDist,
                repairRatio,
                trend,
                topRecipes);
    }

    static BigDecimal calculateSmoothedWinRate(int approvedCount, int rejectedCount) {
        double numerator = approvedCount + 2.0;
        double denominator = approvedCount + rejectedCount + 3.0;
        return BigDecimal.valueOf(numerator / denominator).setScale(4, RoundingMode.HALF_UP);
    }

    private double computeMatchScore(ShotRecipeEntity recipe, Long projectId, RecommendRecipeRequest req) {
        double winRate = recipe.getWinRateScore() == null ? 0.5 : recipe.getWinRateScore().doubleValue();
        double score = winRate * 0.40;
        if (projectId.equals(recipe.getProjectId())) {
            score += 0.08;
        }
        if (req == null) {
            return score;
        }
        if (matchesLoose(recipe.getGenreStyleTag(), req.genreStyleTag())) {
            score += 0.14;
        }
        if (matchesLoose(recipe.getSceneCategory(), req.sceneCategory())) {
            score += 0.16;
        }
        if (matchesLoose(recipe.getFramingScale(), req.framingScale())) {
            score += 0.08;
        }
        if (matchesLoose(recipe.getCameraMotion(), req.cameraMotion())) {
            score += 0.08;
        }
        if (req.targetDurationSec() != null && recipe.getOptimalDurationMinSec() != null
                && recipe.getOptimalDurationMaxSec() != null) {
            double dur = req.targetDurationSec().doubleValue();
            double min = recipe.getOptimalDurationMinSec().doubleValue();
            double max = recipe.getOptimalDurationMaxSec().doubleValue();
            if (dur >= min && dur <= max) {
                score += 0.06;
            } else {
                double dist = dur < min ? (min - dur) : (dur - max);
                score += Math.max(0.0, 0.06 - dist * 0.02);
            }
        }
        return score;
    }

    private boolean matchesLoose(String recipeTag, String queryTag) {
        if (recipeTag == null || queryTag == null || queryTag.isBlank()) {
            return false;
        }
        String a = recipeTag.trim().toLowerCase(Locale.ROOT);
        String b = queryTag.trim().toLowerCase(Locale.ROOT);
        return a.equals(b) || a.contains(b) || b.contains(a);
    }

    private Map<String, Object> buildEightDimSkeleton(Map<String, Object> input,
                                                      TargetTrajectoryStepEntity sourceStep) {
        Map<String, Object> sourceDims = Map.of();
        if (sourceStep != null && sourceStep.getPromptDimensionsJson() != null
                && !sourceStep.getPromptDimensionsJson().isBlank()) {
            sourceDims = json.read(sourceStep.getPromptDimensionsJson(), MAP_TYPE);
        }
        Map<String, Object> skeleton = new LinkedHashMap<>();
        for (String key : PROMPT_SLOT_KEYS) {
            if (input != null && input.containsKey(key) && input.get(key) != null) {
                skeleton.put(key, input.get(key));
            } else if (sourceDims != null && sourceDims.containsKey(key) && sourceDims.get(key) != null) {
                skeleton.put(key, sourceDims.get(key));
            } else {
                skeleton.put(key, "{{" + key + "}}");
            }
        }
        if (input != null) {
            for (Map.Entry<String, Object> entry : input.entrySet()) {
                skeleton.putIfAbsent(entry.getKey(), entry.getValue());
            }
        }
        return skeleton;
    }

    private double round1(double val) {
        return Math.round(val * 10.0) / 10.0;
    }

    private ShotRecipeView toView(ShotRecipeEntity entity, double matchScore) {
        Map<String, Object> skeleton = entity.getPromptSlotSkeletonJson() == null
                ? Map.of()
                : json.read(entity.getPromptSlotSkeletonJson(), MAP_TYPE);
        List<String> refs = entity.getRefBindingPatternJson() == null || entity.getRefBindingPatternJson().isBlank()
                ? List.of()
                : json.read(entity.getRefBindingPatternJson(), STRING_LIST);
        List<String> negatives = entity.getNegativeGuardTermsJson() == null || entity.getNegativeGuardTermsJson().isBlank()
                ? List.of()
                : json.read(entity.getNegativeGuardTermsJson(), STRING_LIST);
        Map<String, Object> params = entity.getModelParamsJson() == null || entity.getModelParamsJson().isBlank()
                ? Map.of()
                : json.read(entity.getModelParamsJson(), MAP_TYPE);
        return new ShotRecipeView(
                entity.getId(),
                entity.getProjectId(),
                entity.getScope(),
                entity.getTitle(),
                entity.getGenreStyleTag(),
                entity.getSceneCategory(),
                entity.getFramingScale(),
                entity.getCameraMotion(),
                entity.getOptimalDurationMinSec(),
                entity.getOptimalDurationMaxSec(),
                entity.getContinuityLinkMode(),
                skeleton == null ? Map.of() : skeleton,
                refs == null ? List.of() : refs,
                negatives == null ? List.of() : negatives,
                params == null ? Map.of() : params,
                entity.getSourceTargetKind(),
                entity.getSourceTargetId(),
                entity.getSourceStepId(),
                entity.getReuseCount() == null ? 0 : entity.getReuseCount(),
                entity.getApprovedCount() == null ? 0 : entity.getApprovedCount(),
                entity.getRejectedCount() == null ? 0 : entity.getRejectedCount(),
                entity.getWinRateScore() == null ? BigDecimal.ZERO : entity.getWinRateScore(),
                matchScore,
                entity.getActive() != null && entity.getActive() == 1,
                entity.getCreateTime(),
                entity.getUpdateTime());
    }
}

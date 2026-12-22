package com.stonewu.fusion.service.supervision.phase2b;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.phase2a.PromptShotSpecEntity;
import com.stonewu.fusion.entity.supervision.phase2a.ShotPlanContinuityLinkEntity;
import com.stonewu.fusion.entity.supervision.phase2b.RepairPrescriptionEntity;
import com.stonewu.fusion.entity.supervision.phase2b.ShotRecipeEntity;
import com.stonewu.fusion.entity.supervision.phase2b.TargetTrajectoryStepEntity;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.PromptShotSpecMapper;
import com.stonewu.fusion.mapper.supervision.phase2a.ShotPlanContinuityLinkMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.RepairPrescriptionMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.ShotRecipeMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.TargetTrajectoryStepMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.TargetKinds;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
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
    private final PromptShotSpecMapper promptSpecMapper;
    private final ShotPlanContinuityLinkMapper continuityLinkMapper;
    private final StoryboardItemMapper storyboardItemMapper;

    @Autowired
    public ShotRecipeFlywheelService(
            ShotRecipeMapper recipeMapper,
            TargetTrajectoryStepMapper trajectoryMapper,
            RepairPrescriptionMapper prescriptionMapper,
            Phase2bOwnershipValidator ownershipValidator,
            CanvasJson json,
            ObjectProvider<PromptShotSpecMapper> promptSpecMapperProvider,
            ObjectProvider<ShotPlanContinuityLinkMapper> continuityLinkMapperProvider,
            ObjectProvider<StoryboardItemMapper> storyboardItemMapperProvider) {
        this.recipeMapper = recipeMapper;
        this.trajectoryMapper = trajectoryMapper;
        this.prescriptionMapper = prescriptionMapper;
        this.ownershipValidator = ownershipValidator;
        this.json = json;
        this.promptSpecMapper = promptSpecMapperProvider == null ? null : promptSpecMapperProvider.getIfAvailable();
        this.continuityLinkMapper = continuityLinkMapperProvider == null
                ? null : continuityLinkMapperProvider.getIfAvailable();
        this.storyboardItemMapper = storyboardItemMapperProvider == null
                ? null : storyboardItemMapperProvider.getIfAvailable();
    }

    public ShotRecipeFlywheelService(
            ShotRecipeMapper recipeMapper,
            TargetTrajectoryStepMapper trajectoryMapper,
            RepairPrescriptionMapper prescriptionMapper,
            Phase2bOwnershipValidator ownershipValidator,
            CanvasJson json) {
        this(recipeMapper, trajectoryMapper, prescriptionMapper, ownershipValidator, json, null, null, null);
    }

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

        PromptShotSpecEntity sourceSpec = null;
        ShotPlanContinuityLinkEntity sourceLink = null;
        if (TargetKinds.SHOT.equals(normalizedSourceKind) && req.sourceTargetId() != null) {
            sourceSpec = findShotPromptSpec(projectId, req.sourceTargetId());
            sourceLink = findShotContinuityLink(projectId, req.sourceTargetId());
        }

        BigDecimal minDur = req.optimalDurationMinSec() != null
                ? req.optimalDurationMinSec()
                : deriveMinDuration(sourceSpec, sourceStep);
        BigDecimal maxDur = req.optimalDurationMaxSec() != null
                ? req.optimalDurationMaxSec()
                : deriveMaxDuration(sourceSpec, sourceStep);
        if (minDur.compareTo(BigDecimal.ZERO) <= 0 || maxDur.compareTo(minDur) < 0) {
            throw SupervisionException.invalid("黄金时长区间不合法（需满足 0 < minSec <= maxSec）");
        }

        Map<String, Object> skeleton = buildEightDimSkeleton(req.promptSlotSkeleton(), sourceStep, sourceSpec);
        List<String> refPattern = resolveRefBindingPattern(req.refBindingPattern(), sourceSpec);
        List<String> negativeGuards = resolveNegativeGuards(req.negativeGuardTerms(), sourceSpec);
        String resolvedContinuityMode = resolveContinuityMode(req.continuityLinkMode(), sourceLink);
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
                .continuityLinkMode(resolvedContinuityMode)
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

    /**
     * 按 ID 读取单条配方（校验项目或 GLOBAL 可见性），供 Phase 2A 提示词编译器显式引用 recipeId。
     */
    public ShotRecipeView getRecipe(Long projectId, Long recipeId) {
        if (recipeId == null || recipeId <= 0) {
            throw SupervisionException.invalid("recipeId 必须为正整数");
        }
        ShotRecipeEntity entity = recipeMapper.selectById(recipeId);
        if (entity == null || entity.getActive() == null || entity.getActive() != 1) {
            throw SupervisionException.notFound("镜头配方不存在或已停用");
        }
        if (!"GLOBAL".equals(entity.getScope())) {
            ownershipValidator.requireProjectMatch(projectId, entity.getProjectId(), "镜头配方", recipeId);
        }
        double score = entity.getWinRateScore() == null ? 0.75 : entity.getWinRateScore().doubleValue();
        return toView(entity, score);
    }

    /**
     * 跨阶段协同闭环 D：当已编译 8 维 PromptShotSpec 的镜头在签收或赛马胜出时，
     * 自动读取其真实 8 维槽位与连续接力契约蒸馏写入 ShotRecipe（若已蒸馏同镜头则原子提升胜率）。
     */
    @CacheEvict(value = "phase2bFlywheelMetrics", key = "#projectId")
    @Transactional(rollbackFor = Exception.class)
    public ShotRecipeView autoDistillFromShotSpecIfEligible(Long projectId, Long shotId, String titlePrefix,
                                                            String triggerSource, String extraNote, Long actorId) {
        if (projectId == null || shotId == null || shotId <= 0) {
            return null;
        }
        PromptShotSpecEntity spec = findShotPromptSpec(projectId, shotId);
        if (spec == null) {
            return null;
        }
        int score = spec.getCompletenessScore() == null ? 0 : spec.getCompletenessScore();
        boolean eligible = (spec.getGatePassed() != null && spec.getGatePassed() == 1) || score >= 80;
        if (!eligible) {
            return null;
        }

        // 若该镜头已沉淀过活跃配方，直接给予一次正向过审强化，避免重复刷出同源配方
        ShotRecipeEntity existing = recipeMapper.selectOne(Wrappers.<ShotRecipeEntity>lambdaQuery()
                .eq(ShotRecipeEntity::getProjectId, projectId)
                .eq(ShotRecipeEntity::getSourceTargetKind, TargetKinds.SHOT)
                .eq(ShotRecipeEntity::getSourceTargetId, shotId)
                .eq(ShotRecipeEntity::getActive, 1)
                .orderByDesc(ShotRecipeEntity::getId)
                .last("LIMIT 1"));
        if (existing != null) {
            return recordFeedback(projectId, new RecipeFeedbackRequest(
                    existing.getId(), true, "自动闭环强化（" + triggerSource + "）"));
        }

        StoryboardItem shot = storyboardItemMapper == null ? null : storyboardItemMapper.selectById(shotId);
        ShotPlanContinuityLinkEntity link = findShotContinuityLink(projectId, shotId);

        String shotLabel = (shot != null && shot.getShotNumber() != null && !shot.getShotNumber().isBlank())
                ? "镜头 " + shot.getShotNumber() : "镜头 #" + shotId;
        String title = (titlePrefix == null || titlePrefix.isBlank())
                ? "自动蒸馏配方：" + shotLabel : titlePrefix.trim();
        String genreTag = spec.getModelProfile() == null || spec.getModelProfile().isBlank()
                ? "CINEMATIC_H3" : spec.getModelProfile().trim();
        String sceneCategory = deriveSceneCategory(spec, shot);
        String framingScale = deriveFramingScale(spec, shot);
        String cameraMotion = deriveCameraMotion(spec, shot);
        BigDecimal minDur = deriveMinDuration(spec, null);
        BigDecimal maxDur = deriveMaxDuration(spec, null);

        Map<String, Object> modelParams = new LinkedHashMap<>();
        modelParams.put("modelProfile", genreTag);
        modelParams.put("triggerSource", triggerSource == null ? "AUTO_SYNERGY" : triggerSource);
        modelParams.put("completenessScore", score);
        if (extraNote != null && !extraNote.isBlank()) {
            modelParams.put("benchmarkNote", extraNote.length() > 300 ? extraNote.substring(0, 300) : extraNote);
        }

        return distillRecipe(projectId, new DistillRecipeRequest(
                "PROJECT",
                title,
                genreTag,
                sceneCategory,
                framingScale,
                cameraMotion,
                minDur,
                maxDur,
                resolveContinuityMode(null, link),
                null,
                null,
                null,
                modelParams,
                TargetKinds.SHOT,
                shotId,
                null), actorId);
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
                                                      TargetTrajectoryStepEntity sourceStep,
                                                      PromptShotSpecEntity sourceSpec) {
        Map<String, Object> sourceDims = new LinkedHashMap<>();
        if (sourceSpec != null) {
            putIfPresent(sourceDims, "subjectIdentity", sourceSpec.getSubjectVariantAnchors());
            putIfPresent(sourceDims, "costumeAppearance", sourceSpec.getSubjectVariantAnchors());
            putIfPresent(sourceDims, "sceneLighting", sourceSpec.getSceneLightingAnchor());
            putIfPresent(sourceDims, "framingAxis", sourceSpec.getFramingAndAxis());
            putIfPresent(sourceDims, "cameraMotion", sourceSpec.getCameraMovement());
            putIfPresent(sourceDims, "atomicActionArc", sourceSpec.getAtomicActionArc());
            putIfPresent(sourceDims, "emotionExpression", sourceSpec.getInitialFrameState());
            putIfPresent(sourceDims, "continuityAnchor", sourceSpec.getEndFrameHandoffState());
        }
        if (sourceStep != null && sourceStep.getPromptDimensionsJson() != null
                && !sourceStep.getPromptDimensionsJson().isBlank()) {
            Map<String, Object> stepDims = json.read(sourceStep.getPromptDimensionsJson(), MAP_TYPE);
            if (stepDims != null) {
                for (Map.Entry<String, Object> entry : stepDims.entrySet()) {
                    if (entry.getValue() != null) {
                        sourceDims.putIfAbsent(entry.getKey(), entry.getValue());
                    }
                }
            }
        }
        Map<String, Object> skeleton = new LinkedHashMap<>();
        for (String key : PROMPT_SLOT_KEYS) {
            if (input != null && input.containsKey(key) && input.get(key) != null) {
                skeleton.put(key, input.get(key));
            } else if (sourceDims.containsKey(key) && sourceDims.get(key) != null) {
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

    private PromptShotSpecEntity findShotPromptSpec(Long projectId, Long shotId) {
        if (promptSpecMapper == null || projectId == null || shotId == null) {
            return null;
        }
        return promptSpecMapper.selectOne(Wrappers.<PromptShotSpecEntity>lambdaQuery()
                .eq(PromptShotSpecEntity::getProjectId, projectId)
                .eq(PromptShotSpecEntity::getShotId, shotId)
                .last("LIMIT 1"));
    }

    private ShotPlanContinuityLinkEntity findShotContinuityLink(Long projectId, Long shotId) {
        if (continuityLinkMapper == null || projectId == null || shotId == null) {
            return null;
        }
        ShotPlanContinuityLinkEntity incoming = continuityLinkMapper.selectOne(
                Wrappers.<ShotPlanContinuityLinkEntity>lambdaQuery()
                        .eq(ShotPlanContinuityLinkEntity::getProjectId, projectId)
                        .eq(ShotPlanContinuityLinkEntity::getToShotId, shotId)
                        .orderByDesc(ShotPlanContinuityLinkEntity::getId)
                        .last("LIMIT 1"));
        if (incoming != null) {
            return incoming;
        }
        return continuityLinkMapper.selectOne(Wrappers.<ShotPlanContinuityLinkEntity>lambdaQuery()
                .eq(ShotPlanContinuityLinkEntity::getProjectId, projectId)
                .eq(ShotPlanContinuityLinkEntity::getFromShotId, shotId)
                .orderByDesc(ShotPlanContinuityLinkEntity::getId)
                .last("LIMIT 1"));
    }

    private BigDecimal deriveMinDuration(PromptShotSpecEntity spec, TargetTrajectoryStepEntity step) {
        if (spec != null && spec.getTargetDurationSec() != null) {
            return spec.getTargetDurationSec().subtract(BigDecimal.valueOf(0.5)).max(BigDecimal.valueOf(1.5));
        }
        if (step != null && step.getDurationSec() != null) {
            return step.getDurationSec().subtract(BigDecimal.valueOf(0.5)).max(BigDecimal.ONE);
        }
        return BigDecimal.valueOf(2.5);
    }

    private BigDecimal deriveMaxDuration(PromptShotSpecEntity spec, TargetTrajectoryStepEntity step) {
        if (spec != null && spec.getTargetDurationSec() != null) {
            return spec.getTargetDurationSec().add(BigDecimal.valueOf(0.8)).min(BigDecimal.valueOf(6.0));
        }
        if (step != null && step.getDurationSec() != null) {
            return step.getDurationSec().add(BigDecimal.valueOf(1.0));
        }
        return BigDecimal.valueOf(5.0);
    }

    private List<String> resolveRefBindingPattern(List<String> provided, PromptShotSpecEntity spec) {
        if (provided != null && !provided.isEmpty()) {
            return provided;
        }
        if (spec != null && spec.getReferenceMediaIdsJson() != null && !spec.getReferenceMediaIdsJson().isBlank()) {
            List<String> mediaIds = json.read(spec.getReferenceMediaIdsJson(), STRING_LIST);
            if (mediaIds != null && !mediaIds.isEmpty()) {
                List<String> derived = new ArrayList<>();
                derived.add("角色变体定妆锚点(" + mediaIds.size() + "张参考图)");
                derived.add("邻镜尾帧连续性接力锚点");
                return derived;
            }
        }
        return List.of("角色变体基准三视图", "上镜尾帧连续性锚点");
    }

    private List<String> resolveNegativeGuards(List<String> provided, PromptShotSpecEntity spec) {
        if (provided != null && !provided.isEmpty()) {
            return provided;
        }
        if (spec != null && spec.getStyleAndNegativeGuards() != null && !spec.getStyleAndNegativeGuards().isBlank()) {
            String[] parts = spec.getStyleAndNegativeGuards().split("[；;、,，\\n]+");
            List<String> extracted = new ArrayList<>();
            for (String part : parts) {
                String trimmed = part.trim();
                if (trimmed.length() >= 3 && extracted.size() < 8) {
                    extracted.add(trimmed);
                }
            }
            if (!extracted.isEmpty()) {
                return extracted;
            }
        }
        return List.of("facial morphing", "deformed hands", "abrupt jump cut");
    }

    private String resolveContinuityMode(String provided, ShotPlanContinuityLinkEntity link) {
        if (provided != null && !provided.isBlank()) {
            return provided.trim();
        }
        if (link != null && link.getTransitionLinkMode() != null && !link.getTransitionLinkMode().isBlank()) {
            return link.getTransitionLinkMode().trim();
        }
        return "TAIL_TO_HEAD_FRAME";
    }

    private String deriveSceneCategory(PromptShotSpecEntity spec, StoryboardItem shot) {
        String light = spec.getSceneLightingAnchor() == null ? "" : spec.getSceneLightingAnchor();
        if (light.contains("夜") || light.contains("雨") || light.contains("冷")) {
            return "NIGHT_ATMOSPHERIC";
        }
        if (shot != null && shot.getDialogue() != null && !shot.getDialogue().isBlank()) {
            return "DIALOGUE_DRAMA";
        }
        return "ACTION_CONFRONTATION";
    }

    private String deriveFramingScale(PromptShotSpecEntity spec, StoryboardItem shot) {
        if (shot != null && shot.getShotType() != null && !shot.getShotType().isBlank()) {
            return shot.getShotType().trim();
        }
        String framing = spec.getFramingAndAxis() == null ? "" : spec.getFramingAndAxis().trim();
        if (!framing.isBlank()) {
            return framing.length() > 32 ? framing.substring(0, 32) : framing;
        }
        return "MCU";
    }

    private String deriveCameraMotion(PromptShotSpecEntity spec, StoryboardItem shot) {
        if (spec.getCameraMovement() != null && !spec.getCameraMovement().isBlank()) {
            String cam = spec.getCameraMovement().trim();
            return cam.length() > 48 ? cam.substring(0, 48) : cam;
        }
        if (shot != null && shot.getCameraMovement() != null && !shot.getCameraMovement().isBlank()) {
            return shot.getCameraMovement().trim();
        }
        return "SLOW_PUSH_IN";
    }

    private void putIfPresent(Map<String, Object> target, String key, String value) {
        if (value != null && !value.isBlank()) {
            target.put(key, value.trim());
        }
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

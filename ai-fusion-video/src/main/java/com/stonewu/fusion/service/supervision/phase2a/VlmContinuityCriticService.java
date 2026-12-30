package com.stonewu.fusion.service.supervision.phase2a;

import com.stonewu.fusion.service.supervision.DeliveryQuality;
import org.springframework.beans.factory.annotation.Value;
import com.stonewu.fusion.service.supervision.MediaPrecheckService;
import com.stonewu.fusion.service.supervision.RecheckEvidence;
import com.stonewu.fusion.service.supervision.ShotExecutionCompiler;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import lombok.extern.slf4j.Slf4j;
import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.supervision.ArtifactPurpose;
import com.stonewu.fusion.service.supervision.ApprovalDependencyDigestService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.stonewu.fusion.entity.supervision.phase2a.VlmCriticReportEntity;
import com.stonewu.fusion.mapper.supervision.phase2a.VlmCriticReportMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.media.model.MediaResource;
import com.stonewu.fusion.service.supervision.AestheticMemoryService;
import com.stonewu.fusion.service.supervision.DecisionInboxService;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.TargetGovernanceService;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bOwnershipValidator;
import com.stonewu.fusion.service.supervision.phase2b.ReactiveEventOutboxService;
import com.stonewu.fusion.service.supervision.phase3b.AutonomyPolicyAndScreeningService;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.LinkedHashSet;
import java.util.Objects;
import com.stonewu.fusion.service.supervision.ModalityCheckPlan;
import com.stonewu.fusion.service.supervision.phase2a.MultimodalVisionProvider.*;
import java.util.Map;

/**
 * 模块 2A-2：平台内置多模态视觉连续性预审官。
 * 严格遵循 I/O 边界：FFmpeg 抽帧/拼装宫格/尾帧提取、托管媒体入库与视觉模型评审均在数据库事务外完成；
 * 仅在短事务内持行锁完成轮次计数、结果持久化、尾帧回填与超限升级决策台。
 */
@Slf4j
@Service
public class VlmContinuityCriticService {
    @Autowired
    private MediaPrecheckService precheck;

    @Autowired
    private RecheckEvidence history;

    @Autowired
    private ShotExecutionCompiler executionCompiler;

    @Autowired
    private ChargeLedgerService charges;

    @Autowired
    private ApprovalDependencyDigestService dependencies;

    @Value("${fusion.disable-heuristic-pass:true}")
    private boolean disableHeuristicPass = true;

    public static final String VERDICT_PASS = "PASS";
    public static final String VERDICT_SELF_HEAL = "SELF_HEAL_REQUIRED";
    public static final String VERDICT_ESCALATED = "ESCALATED_TO_HUMAN";
    public static final int DEFAULT_MAX_SELF_HEAL = 2;
    public static final int DEFAULT_MIN_OVERALL_SCORE = 80;
    public static final int DEFAULT_MIN_DIMENSION_SCORE = 70;

    private static final TypeReference<List<MultimodalVisionProvider.DefectFrame>> DEFECT_FRAME_LIST =
            new TypeReference<>() {
            };
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };
    private static final TypeReference<List<MultimodalVisionProvider.SlotRepairSuggestion>> REPAIR_LIST =
            new TypeReference<>() {
            };
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final VlmCriticReportMapper reportMapper;
    private final Phase2aManagedMediaHelper mediaHelper;
    private final VideoPromptCompilerService promptCompiler;
    private final StoryboardPacingPlannerService pacingPlanner;
    private final AestheticMemoryService aestheticMemoryService;
    private final TargetGovernanceService governanceService;
    private final DecisionInboxService decisionInboxService;
    private final OpenAiCompatibleVisionProvider remoteVisionProvider;
    private final LocalDeterministicVisionAnalyzer localVisionAnalyzer;
    private final PlatformTransactionManager transactionManager;
    private final ReactiveEventOutboxService eventOutboxService;
    private final Phase2bOwnershipValidator ownershipValidator;
    private final ObjectProvider<AutonomyPolicyAndScreeningService> autonomyServiceProvider;
    private final CanvasJson json;

    @Autowired
    public VlmContinuityCriticService(
            VlmCriticReportMapper reportMapper,
            Phase2aManagedMediaHelper mediaHelper,
            VideoPromptCompilerService promptCompiler,
            StoryboardPacingPlannerService pacingPlanner,
            AestheticMemoryService aestheticMemoryService,
            TargetGovernanceService governanceService,
            DecisionInboxService decisionInboxService,
            OpenAiCompatibleVisionProvider remoteVisionProvider,
            LocalDeterministicVisionAnalyzer localVisionAnalyzer,
            PlatformTransactionManager transactionManager,
            ObjectProvider<ReactiveEventOutboxService> eventOutboxProvider,
            ObjectProvider<Phase2bOwnershipValidator> ownershipValidatorProvider,
            ObjectProvider<AutonomyPolicyAndScreeningService> autonomyServiceProvider,
            CanvasJson json) {
        this.reportMapper = reportMapper;
        this.mediaHelper = mediaHelper;
        this.promptCompiler = promptCompiler;
        this.pacingPlanner = pacingPlanner;
        this.aestheticMemoryService = aestheticMemoryService;
        this.governanceService = governanceService;
        this.decisionInboxService = decisionInboxService;
        this.remoteVisionProvider = remoteVisionProvider;
        this.localVisionAnalyzer = localVisionAnalyzer;
        this.transactionManager = transactionManager;
        this.eventOutboxService = eventOutboxProvider == null ? null : eventOutboxProvider.getIfAvailable();
        this.ownershipValidator = ownershipValidatorProvider == null ? null : ownershipValidatorProvider.getIfAvailable();
        this.autonomyServiceProvider = autonomyServiceProvider;
        this.json = json;
    }

    public VlmContinuityCriticService(
            VlmCriticReportMapper reportMapper,
            Phase2aManagedMediaHelper mediaHelper,
            VideoPromptCompilerService promptCompiler,
            StoryboardPacingPlannerService pacingPlanner,
            AestheticMemoryService aestheticMemoryService,
            TargetGovernanceService governanceService,
            DecisionInboxService decisionInboxService,
            OpenAiCompatibleVisionProvider remoteVisionProvider,
            LocalDeterministicVisionAnalyzer localVisionAnalyzer,
            PlatformTransactionManager transactionManager,
            ObjectProvider<ReactiveEventOutboxService> eventOutboxProvider,
            ObjectProvider<Phase2bOwnershipValidator> ownershipValidatorProvider,
            CanvasJson json) {
        this(reportMapper, mediaHelper, promptCompiler, pacingPlanner, aestheticMemoryService,
                governanceService, decisionInboxService, remoteVisionProvider, localVisionAnalyzer,
                transactionManager, eventOutboxProvider, ownershipValidatorProvider, null, json);
    }

    public VlmContinuityCriticService(
            VlmCriticReportMapper reportMapper,
            Phase2aManagedMediaHelper mediaHelper,
            VideoPromptCompilerService promptCompiler,
            StoryboardPacingPlannerService pacingPlanner,
            AestheticMemoryService aestheticMemoryService,
            TargetGovernanceService governanceService,
            DecisionInboxService decisionInboxService,
            OpenAiCompatibleVisionProvider remoteVisionProvider,
            LocalDeterministicVisionAnalyzer localVisionAnalyzer,
            PlatformTransactionManager transactionManager,
            CanvasJson json) {
        this(reportMapper, mediaHelper, promptCompiler, pacingPlanner, aestheticMemoryService,
                governanceService, decisionInboxService, remoteVisionProvider, localVisionAnalyzer,
                transactionManager, null, null, json);
    }

    public record CriticEvaluateRequest(
            String targetKind,
            Long targetId,
            String mediaResourceId,
            String gridLayout,
            Integer maxSelfHealAttempts,
            Integer minOverallScore,
            Integer minDimensionScore,
            List<String> referenceMediaIds,
            Boolean autoEvaluateAutonomy,
            List<String> tasteTags,
            String shotTier,
            String milestoneCategory) {
        public CriticEvaluateRequest(
                String targetKind,
                Long targetId,
                String mediaResourceId,
                String gridLayout,
                Integer maxSelfHealAttempts,
                Integer minOverallScore,
                Integer minDimensionScore,
                List<String> referenceMediaIds) {
            this(targetKind, targetId, mediaResourceId, gridLayout, maxSelfHealAttempts,
                    minOverallScore, minDimensionScore, referenceMediaIds, null, null, null, null);
        }
    }

    public record CriticReportView(
            String evidenceGrade,
            String missingMandatoryChecksJson,
            Long id,
            Long projectId,
            String targetKind,
            Long targetId,
            String mediaResourceId,
            String contactSheetMediaId,
            String tailFrameMediaId,
            String providerMode,
            int attemptNo,
            int consecutiveFailures,
            int maxSelfHealAttempts,
            int overallScore,
            int characterConsistencyScore,
            int sceneLightingScore,
            int framingCameraScore,
            int actionCompletionScore,
            int motionAnatomyScore,
            String verdict,
            List<MultimodalVisionProvider.DefectFrame> defectFrames,
            List<String> violatedDimensions,
            List<MultimodalVisionProvider.SlotRepairSuggestion> slotRepairSuggestions,
            Map<String, Object> signalMetrics,
            Long decisionId,
            String summary,
            LocalDateTime createTime) {
    }

    public CriticReportView evaluate(Long projectId, CriticEvaluateRequest req, CanvasActor actor) {
        MediaIoBoundary.requireOutsideTransaction();
        if (req == null || req.targetId() == null || req.targetId() <= 0) {
            throw SupervisionException.invalid("评审目标 targetId 必须为正整数");
        }
        String normalizedKind = ownershipValidator != null
                ? ownershipValidator.validateTargetOwnership(projectId, req.targetKind(), req.targetId())
                : TargetKinds.normalize(req.targetKind());
        var reviewed = dependencies.evaluationInput(projectId, normalizedKind, req.targetId());
        String verifiedMediaId = mediaHelper.normalizeAndVerifyProjectMedia(projectId, req.mediaResourceId());
        List<String> verifiedRefIds = mediaHelper.verifyProjectMediaList(projectId, req.referenceMediaIds());

        var compiled = TargetKinds.SHOT.equals(normalizedKind)
                ? executionCompiler.compile(projectId, req.targetId(), false) : null;
        var references = new LinkedHashSet<>(verifiedRefIds);
        if (compiled != null) {
            references.addAll(compiled.images());
        }
        int maxSelfHeal = req.maxSelfHealAttempts() == null
                ? DEFAULT_MAX_SELF_HEAL
                : Math.max(1, Math.min(DEFAULT_MAX_SELF_HEAL, req.maxSelfHealAttempts()));
        int minOverall = req.minOverallScore() == null
                ? DEFAULT_MIN_OVERALL_SCORE
                : Math.max(50, Math.min(100, req.minOverallScore()));
        int minDim = req.minDimensionScore() == null
                ? DEFAULT_MIN_DIMENSION_SCORE
                : Math.max(40, Math.min(100, req.minDimensionScore()));
        boolean use3x2 = "3x2".equalsIgnoreCase(req.gridLayout());
        int cols = use3x2 ? 3 : 2;
        int rows = 2;
        int frameGoal = cols * rows;

        Path tempSource = null;
        Path tempContactSheet = null;
        Path tempTailFrame = null;
        List<Path> tempCleanup = new ArrayList<>();
        try {
            tempSource = mediaHelper.copyManagedMediaToTemp(projectId, verifiedMediaId, actor, "afv-vlm-src-", ".media");
            Phase2aManagedMediaHelper.ProbeSummary probe = mediaHelper.probeFile(tempSource);
            boolean isVideo = probe.hasVideo() && probe.durationSec() > 0.25;

            List<MultimodalVisionProvider.SampledFrame> sampledFrames = new ArrayList<>();
            if (isVideo) {
                for (int i = 0; i < frameGoal; i++) {
                    double ratio = frameGoal == 1 ? 0.5 : (double) i / (frameGoal - 1);
                    double ts = Math.max(0.0, Math.min(Math.max(0.0, probe.durationSec() - 0.05),
                            probe.durationSec() * (0.08 + 0.84 * ratio)));
                    Path frameFile = Files.createTempFile("afv-vlm-f" + i + "-", ".png");
                    tempCleanup.add(frameFile);
                    extractFrameAt(tempSource, ts, frameFile);
                    BufferedImage img = ImageIO.read(frameFile.toFile());
                    if (img != null) {
                        sampledFrames.add(new MultimodalVisionProvider.SampledFrame(i, round2(ts), img));
                    }
                }
                tempTailFrame = Files.createTempFile("afv-vlm-tail-", ".png");
                extractLastFrame(tempSource, probe.durationSec(), tempTailFrame);
            } else {
                BufferedImage img = ImageIO.read(tempSource.toFile());
                if (img == null) {
                    Path converted = Files.createTempFile("afv-vlm-img-", ".png");
                    tempCleanup.add(converted);
                    mediaHelper.runFfmpeg(List.of("-i", tempSource.toAbsolutePath().toString(),
                            "-vframes", "1", converted.toAbsolutePath().toString()), 30);
                    img = ImageIO.read(converted.toFile());
                }
                if (img != null) {
                    sampledFrames.add(new MultimodalVisionProvider.SampledFrame(0, 0.0, img));
                    tempTailFrame = Files.createTempFile("afv-vlm-tail-", ".png");
                    ImageIO.write(img, "png", tempTailFrame.toFile());
                }
            }

            tempContactSheet = Files.createTempFile("afv-vlm-sheet-", ".png");
            renderTimestampedContactSheet(sampledFrames, cols, rows, tempContactSheet);

            MediaResource sheetResource = mediaHelper.ingestGuide(
                    projectId, tempContactSheet,
                    "contact-sheet-" + normalizedKind + "-" + req.targetId() + ".png",
                    "image/png", "vlm-sheet", actor,
                    ArtifactPurpose.ANIMATIC_GUIDE_FRAME, MediaKind.IMAGE);
            String contactSheetMediaId = sheetResource.id();

            String tailFrameMediaId = null;
            if (tempTailFrame != null && Files.isRegularFile(tempTailFrame) && Files.size(tempTailFrame) > 0) {
                MediaResource tailResource = mediaHelper.ingestGuide(
                        projectId, tempTailFrame,
                        "tail-frame-" + normalizedKind + "-" + req.targetId() + ".png",
                        "image/png", "vlm-tail", actor,
                    ArtifactPurpose.ANIMATIC_GUIDE_FRAME, MediaKind.IMAGE);
                tailFrameMediaId = tailResource.id();
            }

            List<BufferedImage> refImages = loadReferenceImages(projectId, List.copyOf(references), actor, tempCleanup);
            VideoPromptCompilerService.PromptShotSpecView promptSpec = TargetKinds.SHOT.equals(normalizedKind)
                    ? promptCompiler.getPromptSpec(projectId, req.targetId()) : null;
            AestheticMemoryService.AestheticContext aesthetic = aestheticMemoryService.getProjectContext(projectId);
            List<String> avoidanceRules = aesthetic.avoidanceRules().stream()
                    .map(r -> r.getTitle() + "：" + r.getContent()).toList();

            var plan = ModalityCheckPlan.plan(isVideo, probe.hasAudio(), history.dialogue(projectId, normalizedKind, req.targetId()));
            var hard = precheck.screen(tempSource, projectId, plan, isVideo);
            var input = new VisionEvaluationInput(projectId, normalizedKind, req.targetId(), isVideo,
                    probe.durationSec(), probe.width(), probe.height(), tempContactSheet, sampledFrames,
                    refImages, promptSpec, avoidanceRules, null, List.of(), List.of(), plan, 0);
            var local = localVisionAnalyzer.evaluate(input);
            var evaluation = local;
            String version = remoteVisionProvider.evaluationVersion();
            if (hard.isEmpty() && remoteVisionProvider.isAvailable()) {
                try {
                    evaluation = deep(input, tempSource, probe.hasAudio(), compiled, actor, tempCleanup, false, false);
                } catch (IllegalStateException | IllegalArgumentException unavailable) {
                    log.warn("远程预审不可用，转人工检查 project={} type={}", projectId, unavailable.getClass().getSimpleName());
                }
            }
            var metrics = new LinkedHashMap<>(evaluation.signalMetrics());
            metrics.put("contactSheet", local.signalMetrics());
            metrics.put("deterministicDefects", hard);
            metrics.put("plan", plan);
            metrics.put("evalVersion", version);
            if (compiled != null) {
                metrics.put("compiledDigest", compiled.compiledDigest());
            }
            var violations = new ArrayList<>(evaluation.violatedDimensions());
            violations.addAll(hard);
            evaluation = withMetrics(evaluation, metrics, violations);

            String finalTailMediaId = tailFrameMediaId;
            return persistEvaluationTransaction(
                    projectId, normalizedKind, req.targetId(), verifiedMediaId,
                    contactSheetMediaId, finalTailMediaId, maxSelfHeal, minOverall, minDim,
                    evaluation, actor.userId(),
                    req.autoEvaluateAutonomy(), req.tasteTags(), req.shotTier(), req.milestoneCategory(), reviewed);
        } catch (IOException ioError) {
            throw SupervisionException.invalid("视觉连续性预审媒体处理失败: " + ioError.getMessage());
        } finally {
            mediaHelper.deleteQuietly(tempSource);
            mediaHelper.deleteQuietly(tempContactSheet);
            mediaHelper.deleteQuietly(tempTailFrame);
            for (Path p : tempCleanup) {
                mediaHelper.deleteQuietly(p);
            }
        }
    }

    public CriticReportView getLatest(Long projectId, String targetKind, Long targetId) {
        String normalized = ownershipValidator != null
                ? ownershipValidator.validateTargetOwnership(projectId, targetKind, targetId)
                : TargetKinds.normalize(targetKind);
        VlmCriticReportEntity entity = reportMapper.selectOne(
                Wrappers.<VlmCriticReportEntity>lambdaQuery()
                        .eq(VlmCriticReportEntity::getProjectId, projectId)
                        .eq(VlmCriticReportEntity::getTargetKind, normalized)
                        .eq(VlmCriticReportEntity::getTargetId, targetId)
                        .orderByDesc(VlmCriticReportEntity::getAttemptNo)
                        .orderByDesc(VlmCriticReportEntity::getId)
                        .last("LIMIT 1"));
        return entity == null ? null : toView(entity);
    }

    public List<CriticReportView> listReports(Long projectId, String targetKind, Long targetId, int limit) {
        var query = Wrappers.<VlmCriticReportEntity>lambdaQuery()
                .eq(VlmCriticReportEntity::getProjectId, projectId);
        if (targetKind != null && !targetKind.isBlank()) {
            String normalized = (targetId != null && ownershipValidator != null)
                    ? ownershipValidator.validateTargetOwnership(projectId, targetKind, targetId)
                    : TargetKinds.normalize(targetKind);
            query.eq(VlmCriticReportEntity::getTargetKind, normalized);
        }
        if (targetId != null) {
            query.eq(VlmCriticReportEntity::getTargetId, targetId);
        }
        query.orderByDesc(VlmCriticReportEntity::getCreateTime)
                .orderByDesc(VlmCriticReportEntity::getId)
                .last("LIMIT " + Math.max(1, Math.min(limit, 100)));
        return reportMapper.selectList(query).stream().map(this::toView).toList();
    }

    private CriticReportView persistEvaluationTransaction(
            Long projectId,
            String targetKind,
            Long targetId,
            String mediaResourceId,
            String contactSheetMediaId,
            String tailFrameMediaId,
            int maxSelfHeal,
            int minOverall,
            int minDim,
            MultimodalVisionProvider.VisionEvaluation eval,
            Long actorId,
            Boolean autoEvaluateAutonomy,
            List<String> requestTasteTags,
            String shotTier,
            String milestoneCategory, ApprovalDependencyDigestService.Evidence reviewed) {
        if (transactionManager == null) {
            return saveInCurrentTx(projectId, targetKind, targetId, mediaResourceId,
                    contactSheetMediaId, tailFrameMediaId, maxSelfHeal, minOverall, minDim, eval, actorId,
                    autoEvaluateAutonomy, requestTasteTags, shotTier, milestoneCategory, reviewed);
        }
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return tx.execute(status -> {
            charges.lockDispatch();
            return saveInCurrentTx(projectId, targetKind, targetId, mediaResourceId,
                    contactSheetMediaId, tailFrameMediaId, maxSelfHeal, minOverall, minDim, eval, actorId,
                    autoEvaluateAutonomy, requestTasteTags, shotTier, milestoneCategory, reviewed);
        });
    }

    private CriticReportView saveInCurrentTx(
            Long projectId,
            String targetKind,
            Long targetId,
            String mediaResourceId,
            String contactSheetMediaId,
            String tailFrameMediaId,
            int maxSelfHeal,
            int minOverall,
            int minDim,
            MultimodalVisionProvider.VisionEvaluation eval,
            Long actorId,
            Boolean autoEvaluateAutonomy,
            List<String> requestTasteTags,
            String shotTier,
            String milestoneCategory, ApprovalDependencyDigestService.Evidence reviewed) {
        // 先锁定治理行保证同一目标并发预审严格串行，再读取最新报告序号
        governanceService.lockTargetsForUpdate(projectId, List.of(
                new TargetGovernanceService.TargetKey(targetKind, targetId)));
        var beforeReport = dependencies.evaluationInput(projectId, targetKind, targetId);
        boolean unchanged = reviewed.matches(beforeReport.targetVersion(), beforeReport.dependencyDigest());
        if (!unchanged) {
            throw ApprovalDependencyDigestService.stale();
        }
        VlmCriticReportEntity previous = reportMapper.selectLatestForUpdate(projectId, targetKind, targetId);
        int nextAttempt = previous == null || previous.getAttemptNo() == null ? 1 : previous.getAttemptNo() + 1;
        int prevConsecutiveFail = previous == null || previous.getConsecutiveFailures() == null
                ? 0 : previous.getConsecutiveFailures();

        // 跨阶段闭环 F：应用人类审美校准标尺（负面禁忌红牌扣分告警，正向认可修正误杀低分）
        AutonomyPolicyAndScreeningService autonomyService = autonomyServiceProvider == null
                ? null : autonomyServiceProvider.getIfAvailable();
        Map<String, Object> mergedMetrics = new LinkedHashMap<>(eval.signalMetrics());
        mergedMetrics.put("evaluatedInputDigest", reviewed.dependencyDigest());
        mergedMetrics.put("evaluatedVersion", reviewed.targetVersion());
        int rawOverallScore = eval.overallScore();
        int effectiveOverallScore = rawOverallScore;
        int charScore = eval.characterConsistencyScore();
        int lightScore = eval.sceneLightingScore();
        int framingScore = eval.framingCameraScore();
        int actionScore = eval.actionCompletionScore();
        int motionScore = eval.motionAnatomyScore();
        String summaryText = eval.summary() == null ? "" : eval.summary();
        List<String> violated = new ArrayList<>(eval.violatedDimensions());
        List<String> matchedTasteTags = List.of();
        boolean tasteRedCard = false;

        if (autonomyService != null) {
            List<String> hintTags = new ArrayList<>();
            if (requestTasteTags != null) {
                hintTags.addAll(requestTasteTags);
            }
            for (String v : violated) {
                if (v != null && !v.isBlank()) {
                    hintTags.add(v);
                }
            }
            StringBuilder noteBuf = new StringBuilder(summaryText);
            for (var df : eval.defectFrames()) {
                if (df.detail() != null && !df.detail().isBlank()) {
                    noteBuf.append(' ').append(df.detail());
                }
            }
            AutonomyPolicyAndScreeningService.CalibrationEvaluation calibration =
                    autonomyService.applyTasteCalibration(
                            projectId, rawOverallScore, targetKind, targetId, hintTags, noteBuf.toString());
            if (!calibration.matchedAnchorIds().isEmpty()) {
                effectiveOverallScore = calibration.calibratedScore();
                matchedTasteTags = calibration.matchedTags();
                tasteRedCard = calibration.redCardTriggered();
                mergedMetrics.put("rawOverallScore", rawOverallScore);
                mergedMetrics.put("calibratedOverallScore", effectiveOverallScore);
                mergedMetrics.put("tasteCalibrationDelta", calibration.totalDelta());
                mergedMetrics.put("tasteRedCardTriggered", tasteRedCard);
                mergedMetrics.put("matchedTasteTags", matchedTasteTags);
                mergedMetrics.put("matchedTasteAnchorIds", calibration.matchedAnchorIds());

                if (tasteRedCard) {
                    if (!violated.contains("tasteCalibrationRedCard")) {
                        violated.add("tasteCalibrationRedCard");
                    }
                    String alert = "【审美校准告警】命中负面禁忌 " + matchedTasteTags
                            + "，评分由 " + rawOverallScore + " 调整为 " + effectiveOverallScore;
                    mergedMetrics.put("tasteCalibrationAlert", alert);
                    summaryText = summaryText.isBlank() ? alert : summaryText + " | " + alert;
                } else if (calibration.totalDelta() > 0) {
                    List<String> positiveDims = autonomyService.resolveMatchedPositiveDimensions(
                            projectId, calibration.matchedAnchorIds());
                    int boost = calibration.totalDelta();
                    if (positiveDims.contains("CHARACTER_FACE_TEXTURE")) {
                        charScore = Math.min(100, charScore + boost);
                    }
                    if (positiveDims.contains("LIGHTING_MOOD") || positiveDims.contains("COLOR_GRADING")) {
                        lightScore = Math.min(100, lightScore + boost);
                    }
                    if (positiveDims.contains("CAMERA_PACING")) {
                        framingScore = Math.min(100, framingScore + boost);
                    }
                    if (positiveDims.contains("MOTION_STYLE")) {
                        motionScore = Math.min(100, motionScore + boost);
                    }
                    // 移除因风格化误杀且校准后已达标的基础维度标记
                    if (charScore >= minDim) {
                        violated.remove("characterConsistency");
                    }
                    if (lightScore >= minDim) {
                        violated.remove("sceneLightingContinuity");
                    }
                    if (framingScore >= minDim) {
                        violated.remove("framingCameraAdherence");
                    }
                    if (motionScore >= minDim) {
                        violated.remove("motionAnatomyIntegrity");
                    }
                    String alert = "【审美校准修正】命中认可风格 " + matchedTasteTags
                            + "（+" + boost + "分），评分由 " + rawOverallScore + " 修正为 " + effectiveOverallScore;
                    mergedMetrics.put("tasteCalibrationAlert", alert);
                    summaryText = summaryText.isBlank() ? alert : summaryText + " | " + alert;
                } else if (calibration.totalDelta() < 0) {
                    String alert = "【审美校准扣分】命中负面样本 " + matchedTasteTags
                            + "（" + calibration.totalDelta() + "分），评分由 " + rawOverallScore
                            + " 调整为 " + effectiveOverallScore;
                    mergedMetrics.put("tasteCalibrationAlert", alert);
                    summaryText = summaryText.isBlank() ? alert : summaryText + " | " + alert;
                }
            }
        }

        checkDimThreshold("characterConsistency", charScore, minDim, violated);
        checkDimThreshold("sceneLightingContinuity", lightScore, minDim, violated);
        checkDimThreshold("framingCameraAdherence", framingScore, minDim, violated);
        checkDimThreshold("actionBeatCompletion", actionScore, minDim, violated);
        checkDimThreshold("motionAnatomyIntegrity", motionScore, minDim, violated);

        var plan = (ModalityCheckPlan) eval.signalMetrics().get("plan");
        String version = remoteVisionProvider.evaluationVersion();
        if (!version.equals(eval.signalMetrics().get("evalVersion"))) {
            throw ApprovalDependencyDigestService.stale();
        }
        if (TargetKinds.SHOT.equals(targetKind)) {
            executionCompiler.review(projectId, targetId, (String) eval.signalMetrics().get("compiledDigest"),
                    "REVIEW", eval.signalMetrics());
        }
        boolean remote = "REMOTE_VISION".equals(eval.providerMode());
        List<String> missing = remote ? json.read(json.write(eval.signalMetrics().get("missing")), STRING_LIST)
                : plan.required();
        boolean measured = remote && missing.isEmpty();
        boolean unverified = !measured && (disableHeuristicPass || !remote);
        var findings = new ArrayList<>(violated);
        for (var frame : eval.defectFrames()) {
            if (frame.code() != null) {
                findings.add(frame.code());
            }
        }
        var quality = DeliveryQuality.assess(findings);
        boolean aesthetic = quality == DeliveryQuality.SOFT_YELLOW_AESTHETIC
                && effectiveOverallScore >= 70 && lightScore >= 60 && framingScore >= 60;
        mergedMetrics.put("deliveryQuality", unverified && !quality.hard()
                ? DeliveryQuality.QC_UNVERIFIED_DEGRADED.name() : quality.name());
        boolean passed = !unverified && !tasteRedCard && !quality.hard()
                && (aesthetic || effectiveOverallScore >= minOverall && violated.isEmpty());
        int consecutiveFailures = passed ? 0 : prevConsecutiveFail + 1;

        boolean runAutonomy = autonomyService != null
                && (Boolean.TRUE.equals(autoEvaluateAutonomy)
                        || (autoEvaluateAutonomy == null && autonomyService.hasExplicitEnabledPolicy(projectId)));

        String verdict;
        Long decisionId = null;
        if (unverified && !quality.hard() && !tasteRedCard) {
            verdict = "QC_UNVERIFIED_DEGRADED";
        } else if (passed) {
            verdict = VERDICT_PASS;
            if (TargetKinds.SHOT.equals(targetKind) && tailFrameMediaId != null) {
                pacingPlanner.attachTailFrameToOutgoingLinks(projectId, targetId, tailFrameMediaId);
            }
        } else if (consecutiveFailures <= maxSelfHeal) {
            verdict = VERDICT_SELF_HEAL;
        } else {
            verdict = VERDICT_ESCALATED;
        }
        // 在绑定审批依据前先保存本次视觉评分，回填决策编号和审计摘要不改变视觉依据。
        history.project(VlmCriticReportEntity.builder().projectId(projectId).targetKind(targetKind).targetId(targetId)
                .attemptNo(nextAttempt).mediaResourceId(mediaResourceId).contactSheetMediaId(contactSheetMediaId)
                .signalMetricsJson(json.write(mergedMetrics)).violatedDimensionsJson(json.write(violated)).build(),
                plan, missing, passed);
        var projected = dependencies.evaluationInput(projectId, targetKind, targetId);
        mergedMetrics.put("evaluatedInputDigest", projected.dependencyDigest());
        VlmCriticReportEntity entity = VlmCriticReportEntity.builder()
                .evalVersion(version)
                .assetFamilyKey(TargetKinds.SHOT.equals(targetKind) ? executionCompiler.family(targetId) : null)
                .evidenceGrade(measured ? "REAL_VLM_AUDIO" : "HEURISTIC_DEGRADED")
                .missingMandatoryChecksJson(json.write(missing))
                .strataJson(json.write(eval.signalMetrics().getOrDefault("strata", Map.of())))
                .projectId(projectId)
                .targetKind(targetKind)
                .targetId(targetId)
                .mediaResourceId(mediaResourceId)
                .contactSheetMediaId(contactSheetMediaId)
                .tailFrameMediaId(tailFrameMediaId)
                .providerMode(eval.providerMode())
                .attemptNo(nextAttempt)
                .consecutiveFailures(consecutiveFailures)
                .maxSelfHealAttempts(maxSelfHeal)
                .overallScore(effectiveOverallScore)
                .characterConsistencyScore(charScore)
                .sceneLightingScore(lightScore)
                .framingCameraScore(framingScore)
                .actionCompletionScore(actionScore)
                .motionAnatomyScore(motionScore)
                .verdict(verdict)
                .defectFramesJson(json.write(eval.defectFrames()))
                .violatedDimensionsJson(json.write(violated))
                .slotRepairSuggestionsJson(json.write(eval.slotRepairSuggestions()))
                .signalMetricsJson(json.write(mergedMetrics))
                .decisionId(decisionId)
                .summary(summaryText)
                .actorId(actorId)
                .createTime(LocalDateTime.now())
                .build();
        reportMapper.insert(entity);
        if (!runAutonomy && "QC_UNVERIFIED_DEGRADED".equals(verdict)) {
            var review = new DecisionInboxService.SubmitDecisionRequest("EXCEPTION_ESCALATION", "EPISODE_CUT",
                    "音画证据待复核", "请核对缺失的必检项并审阅原片", targetKind, targetId, List.of(targetId),
                    Map.of("reportId", entity.getId(), "evidenceGrade", entity.getEvidenceGrade(),
                            "missingMandatoryChecks", missing), "VLM_CONTINUITY_CRITIC", null, false);
            decisionId = decisionInboxService.submit(projectId, review, actorId).id();
        }
        if (VERDICT_ESCALATED.equals(verdict)) {
            if (!runAutonomy) {
                Map<String, Object> evidence = new LinkedHashMap<>();
                evidence.put("mediaResourceId", mediaResourceId);
                evidence.put("contactSheetMediaId", contactSheetMediaId);
                evidence.put("tailFrameMediaId", tailFrameMediaId);
                evidence.put("overallScore", effectiveOverallScore);
                evidence.put("rawOverallScore", rawOverallScore);
                evidence.put("consecutiveFailures", consecutiveFailures);
                evidence.put("maxSelfHealAttempts", maxSelfHeal);
                evidence.put("violatedDimensions", violated);
                evidence.put("defectFrames", eval.defectFrames());
                evidence.put("slotRepairSuggestions", eval.slotRepairSuggestions());

                var decision = decisionInboxService.submit(
                        projectId,
                        new DecisionInboxService.SubmitDecisionRequest(
                                "EXCEPTION_ESCALATION",
                                "REWORK_LIMIT",
                                "多模态视觉预审连续未通过升级：" + targetKind + " #" + targetId,
                                "目标连续 " + consecutiveFailures + " 轮未通过视觉连续性预审（自愈上限 " + maxSelfHeal
                                        + " 轮，综合分 " + effectiveOverallScore + "，违规维度："
                                        + String.join(", ", violated) + "），需总导演裁定。",
                                targetKind,
                                targetId,
                                List.of(targetId),
                                evidence,
                                "VLM_CONTINUITY_CRITIC",
                                null,
                                false),
                        actorId);
                decisionId = decision.id();
            }
        }

        // 跨阶段闭环 F：若项目配置了生效的自动驾驶策略，无缝衔接评估并自动签收达标 A/B 镜头
        if (runAutonomy) {
            var assessed = dependencies.target(projectId, targetKind, targetId);
            AutonomyPolicyAndScreeningService.AutonomyDecisionView autonomyDecision =
                    autonomyService.evaluateAutonomyGate(
                            projectId,
                            new AutonomyPolicyAndScreeningService.EvaluateAutonomyRequest(
                                    null,
                                    targetKind,
                                    targetId,
                                    milestoneCategory,
                                    shotTier,
                                    rawOverallScore,
                                    violated.stream().noneMatch(v -> !"tasteCalibrationRedCard".equals(v)),
                                    violated.size(),
                                    0,
                                    matchedTasteTags,
                                    summaryText, reviewed.targetVersion(), assessed.dependencyDigest()),
                            actorId);
            mergedMetrics.put("autonomyAuditId", autonomyDecision.auditId());
            mergedMetrics.put("autonomyVerdict", autonomyDecision.verdict());
            mergedMetrics.put("autonomyAutoApproved", autonomyDecision.autoApproved());
            if (decisionId == null && autonomyDecision.decisionInboxId() != null) {
                decisionId = autonomyDecision.decisionInboxId();
            }
            String autonomyNote = "【自动驾驶】" + autonomyDecision.verdict();
            summaryText = summaryText.isBlank() ? autonomyNote : summaryText + " | " + autonomyNote;
        }

        if (decisionId != null || runAutonomy) {
            entity.setDecisionId(decisionId);
            entity.setSummary(summaryText);
            entity.setSignalMetricsJson(json.write(mergedMetrics));
            reportMapper.updateById(entity);
        }

        // 跨阶段闭环 B：在同一数据库事务内向 Event Outbox 发布视觉预审就绪或自愈事件
        if (eventOutboxService != null) {
            String eventType = passed
                    ? Phase2bEventTypes.GENERATION_COMPLETED
                    : Phase2bEventTypes.CRITIC_SELF_HEAL_REQUIRED;
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("stage", passed && measured ? "VLM_CRITIC_PASSED" : "VLM_CRITIC_REVIEW");
            payload.put("evidenceGrade", entity.getEvidenceGrade());
            payload.put("missingMandatoryChecks", missing);
            payload.put("requiresHumanReview", !measured || decisionId != null);
            payload.put("reportId", entity.getId());
            payload.put("targetKind", targetKind);
            payload.put("targetId", targetId);
            payload.put("mediaResourceId", mediaResourceId);
            payload.put("contactSheetMediaId", contactSheetMediaId);
            payload.put("tailFrameMediaId", tailFrameMediaId);
            payload.put("verdict", verdict);
            payload.put("attemptNo", nextAttempt);
            payload.put("consecutiveFailures", consecutiveFailures);
            payload.put("maxSelfHealAttempts", maxSelfHeal);
            payload.put("overallScore", effectiveOverallScore);
            payload.put("rawOverallScore", rawOverallScore);
            payload.put("tasteRedCardTriggered", tasteRedCard);
            payload.put("violatedDimensions", violated);
            payload.put("slotRepairSuggestions", eval.slotRepairSuggestions());
            if (decisionId != null) {
                payload.put("decisionId", decisionId);
            }
            eventOutboxService.publishEvent(projectId, null, eventType, targetKind, targetId, payload);
        }

        return toView(entity);
    }

    /** 候选不写线上预审表，不触发签收。前后镜只读抽样，单独返回两侧连续性。 */
    public MultimodalVisionProvider.VisionEvaluation inspectCandidate(long project, long shot, Path candidate,
            Path previous, Path next, String fault, long start, long end, String region, CanvasActor actor) throws IOException {
        var files = new ArrayList<Path>();
        try {
            var probe = mediaHelper.probeFile(candidate);
            if (!probe.hasAudio() || !remoteVisionProvider.isAvailable()) {
                throw new IllegalStateException("缺少候选音画证据");
            }
            var frames = new ArrayList<MultimodalVisionProvider.SampledFrame>();
            if (previous != null) {
                sample(previous, Math.max(0, mediaHelper.probeFile(previous).durationSec() - 0.15), frames, files);
            }
            for (double at : List.of(0.0, start / 1000.0, (start + end) / 2000.0,
                    Math.max(0, end / 1000.0 - 0.1), Math.max(0, probe.durationSec() - 0.15))) {
                sample(candidate, at, frames, files);
            }
            if (next != null) {
                sample(next, 0, frames, files);
            }
            var sheet = Files.createTempFile("review-", ".png");
            files.add(sheet);
            renderTimestampedContactSheet(frames, 3, (frames.size() + 2) / 3, sheet);
            var compiled = executionCompiler.compile(project, shot, false);
            var references = loadReferenceImages(project, compiled.images(), actor, files);
            String instruction = "复验故障 " + fault + "，时间 " + start + " 至 " + end + " 毫秒，区域 " + region
                    + "。返回 originalCheck、previous、next，逐项填 PASS、FAIL 或 UNKNOWN，并将画面字幕逐字填入 ocr，ocrConfidence 填 0 至 1 的识别置信度。";
            var directives = executionCompiler.directives(project, shot);
            if (!directives.equals(compiled.constraints().stream().filter(c -> c.ruleId() != null).toList())) {
                throw ApprovalDependencyDigestService.stale();
            }
            var result = deep(new VisionEvaluationInput(project,
                    TargetKinds.SHOT, shot, true, probe.durationSec(), probe.width(), probe.height(), sheet,
                    frames, references, null, List.of(instruction), null, List.of(), List.of(),
                    ModalityCheckPlan.plan(true, true, history.dialogue(project, TargetKinds.SHOT, shot)), 0),
                    candidate, true, compiled, actor, files, previous != null, next != null);
            executionCompiler.review(project, shot, compiled.compiledDigest(), "CANDIDATE", result.signalMetrics());
            return result;
        } finally {
            files.forEach(mediaHelper::deleteQuietly);
        }
    }

    private VisionEvaluation withMetrics(VisionEvaluation value, Map<String, Object> metrics, List<String> violations) {
        return new VisionEvaluation(value.providerMode(), value.overallScore(), value.characterConsistencyScore(),
                value.sceneLightingScore(), value.framingCameraScore(), value.actionCompletionScore(),
                value.motionAnatomyScore(), value.defectFrames(), violations, value.slotRepairSuggestions(), metrics,
                value.summary());
    }

    private Path wav(Path source, double offset, double length, List<Path> files) throws IOException {
        Path audio = Files.createTempFile("critic-", ".wav");
        files.add(audio);
        mediaHelper.runFfmpeg(List.of("-ss", Double.toString(offset), "-i", source.toString(), "-vn", "-ac", "1",
                "-ar", "16000", "-t", Double.toString(length), audio.toString()), 60);
        if (Files.size(audio) <= 80) {
            throw new IllegalStateException("音频窗口缺失");
        }
        return audio;
    }

    private VisionEvaluation deep(VisionEvaluationInput input, Path source, boolean audio,
                                  ShotExecutionCompiler.Compilation compiled, CanvasActor actor, List<Path> files,
                                  boolean hasPrevious, boolean hasNext) throws IOException {
        var samples = new ArrayList<Path>();
        if (compiled != null) {
            for (var voice : compiled.voices()) {
                if (voice.getSampleMediaId() != null) {
                    var original = mediaHelper.copyManagedMediaToTemp(input.projectId(), voice.getSampleMediaId(),
                            actor, "voice-", ".audio");
                    files.add(original);
                    samples.add(wav(original, 0, 15, files));
                }
            }
        }
        var windows = new ArrayList<VisionEvaluation>();
        var ranges = new ArrayList<Map<String, Object>>();
        for (double start = 0; ; start += 52) {
            double length = Math.min(60, input.durationSec() - start);
            boolean firstWindow = start == 0;
            boolean lastWindow = length >= input.durationSec() - start;
            var instructions = new ArrayList<>(input.aestheticAvoidanceRules());
            if (hasPrevious || hasNext) {
                instructions.add("前镜末帧在本窗首格 " + (firstWindow && hasPrevious)
                        + "，后镜首帧在本窗末格 " + (lastWindow && hasNext) + "。没有对应邻镜时填 UNKNOWN。");
            }
            Path sheet = input.contactSheetFile();
            var frames = input.frames();
            if (input.durationSec() > 60) {
                frames = new ArrayList<>();
                for (int i = 0; i < 12; i++) {
                    double time = (length - 0.15) * i / 11;
                    sample(source, start + time, frames, files);
                    frames.set(i, new SampledFrame(i, time, frames.get(i).image()));
                }
                if (firstWindow && hasPrevious) {
                    frames.addFirst(input.frames().getFirst());
                }
                if (lastWindow && hasNext) {
                    frames.add(input.frames().getLast());
                }
                sheet = Files.createTempFile("window-", ".png");
                files.add(sheet);
                renderTimestampedContactSheet(frames, 4, (frames.size() + 3) / 4, sheet);
            }
            var evaluation = remoteVisionProvider.evaluate(new VisionEvaluationInput(input.projectId(),
                    input.targetKind(), input.targetId(), input.isVideo(), length, input.width(), input.height(),
                    sheet, frames, input.referenceAnchorImages(), input.promptSpec(), instructions,
                    audio ? wav(source, start, length, files) : null, samples,
                    compiled == null ? List.of() : compiled.constraints(), input.plan(), start), actor.userId());
            windows.add(evaluation);
            ranges.add(Map.of("start", start, "end", start + length, "checks", evaluation.signalMetrics()));
            if (lastWindow) {
                break;
            }
        }
        var first = windows.getFirst();
        var metrics = new LinkedHashMap<>(first.signalMetrics());
        metrics.put("next", windows.getLast().signalMetrics().get("next"));
        var missing = new LinkedHashSet<String>();
        var checks = new ArrayList<Object>();
        for (var window : windows) {
            json.read(json.write(window.signalMetrics().get("missing")), STRING_LIST).forEach(missing::add);
            if (!Objects.equals(first.signalMetrics().get("strata"), window.signalMetrics().get("strata"))) {
                missing.add("INCONSISTENT_STRATA");
            }
            if (window.signalMetrics().get("tabooChecks") instanceof List<?> values) {
                checks.addAll(values);
            }
            if (!"PASS".equals(window.signalMetrics().get("originalCheck"))) {
                metrics.put("originalCheck", window.signalMetrics().get("originalCheck"));
            }
        }
        metrics.put("missing", List.copyOf(missing));
        metrics.put("tabooChecks", checks);
        metrics.put("windows", ranges);
        return new VisionEvaluation(first.providerMode(),
                windows.stream().mapToInt(VisionEvaluation::overallScore).min().orElseThrow(),
                windows.stream().mapToInt(VisionEvaluation::characterConsistencyScore).min().orElseThrow(),
                windows.stream().mapToInt(VisionEvaluation::sceneLightingScore).min().orElseThrow(),
                windows.stream().mapToInt(VisionEvaluation::framingCameraScore).min().orElseThrow(),
                windows.stream().mapToInt(VisionEvaluation::actionCompletionScore).min().orElseThrow(),
                windows.stream().mapToInt(VisionEvaluation::motionAnatomyScore).min().orElseThrow(),
                windows.stream().flatMap(w -> w.defectFrames().stream()).toList(),
                windows.stream().flatMap(w -> w.violatedDimensions().stream()).distinct().toList(),
                windows.stream().flatMap(w -> w.slotRepairSuggestions().stream()).toList(), metrics, first.summary());
    }

    private void sample(Path file, double at, List<MultimodalVisionProvider.SampledFrame> frames,
                        List<Path> files) throws IOException {
        var image = Files.createTempFile("review-", ".png");
        files.add(image);
        extractFrameAt(file, at, image);
        frames.add(new MultimodalVisionProvider.SampledFrame(frames.size(), at, ImageIO.read(image.toFile())));
    }

    private void extractFrameAt(Path videoFile, double tsSec, Path outPng) throws IOException {
        mediaHelper.runFfmpeg(List.of(
                "-ss", String.format(Locale.ROOT, "%.3f", tsSec),
                "-i", videoFile.toAbsolutePath().toString(),
                "-vframes", "1",
                "-vf", "scale=320:-2",
                outPng.toAbsolutePath().toString()), 30);
    }

    private void extractLastFrame(Path videoFile, double durationSec, Path outPng) throws IOException {
        double seekSec = Math.max(0.0, durationSec - 0.12);
        mediaHelper.runFfmpeg(List.of(
                "-ss", String.format(Locale.ROOT, "%.3f", seekSec),
                "-i", videoFile.toAbsolutePath().toString(),
                "-vframes", "1",
                outPng.toAbsolutePath().toString()), 30);
    }

    private void renderTimestampedContactSheet(List<MultimodalVisionProvider.SampledFrame> frames,
                                               int cols, int rows, Path outputPng) throws IOException {
        int cellW = 320;
        int cellH = 180;
        int canvasW = cols * cellW;
        int canvasH = rows * cellH;
        BufferedImage sheet = new BufferedImage(canvasW, canvasH, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = sheet.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setColor(new Color(18, 20, 24));
            g.fillRect(0, 0, canvasW, canvasH);
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 14));

            for (int i = 0; i < Math.min(frames.size(), cols * rows); i++) {
                int r = i / cols;
                int c = i % cols;
                int x = c * cellW;
                int y = r * cellH;
                MultimodalVisionProvider.SampledFrame sf = frames.get(i);
                g.drawImage(sf.image(), x, y, cellW, cellH, null);
                g.setColor(new Color(0, 0, 0, 170));
                g.fillRect(x + 6, y + 6, 118, 22);
                g.setColor(Color.WHITE);
                g.drawString(String.format(Locale.ROOT, "#%d  %.2fs", i + 1, sf.timestampSec()), x + 12, y + 22);
                g.setColor(new Color(255, 255, 255, 70));
                g.drawRect(x, y, cellW - 1, cellH - 1);
            }
        } finally {
            g.dispose();
        }
        ImageIO.write(sheet, "png", outputPng.toFile());
    }

    private List<BufferedImage> loadReferenceImages(Long projectId, List<String> refMediaIds,
                                                    CanvasActor actor, List<Path> tempCleanup) {
        if (refMediaIds == null || refMediaIds.isEmpty()) {
            return List.of();
        }
        List<BufferedImage> images = new ArrayList<>();
        for (String mediaId : refMediaIds) {
            try {
                Path refFile = mediaHelper.copyManagedMediaToTemp(projectId, mediaId, actor, "afv-vlm-ref-", ".img");
                tempCleanup.add(refFile);
                BufferedImage img = ImageIO.read(refFile.toFile());
                if (img == null) {
                    throw SupervisionException.invalid("请核对参考图格式");
                }
                images.add(img);
            } catch (IOException failure) {
                throw SupervisionException.invalid("参考图读取失败，请重新核对");
            }
        }
        return images;
    }

    private void checkDimThreshold(String dimName, int score, int threshold, List<String> violated) {
        if (score < threshold && !violated.contains(dimName)) {
            violated.add(dimName);
        }
    }

    private CriticReportView toView(VlmCriticReportEntity e) {
        List<MultimodalVisionProvider.DefectFrame> defects = (e.getDefectFramesJson() == null || e.getDefectFramesJson().isBlank())
                ? List.of() : json.read(e.getDefectFramesJson(), DEFECT_FRAME_LIST);
        List<String> violated = (e.getViolatedDimensionsJson() == null || e.getViolatedDimensionsJson().isBlank())
                ? List.of() : json.read(e.getViolatedDimensionsJson(), STRING_LIST);
        List<MultimodalVisionProvider.SlotRepairSuggestion> repairs =
                (e.getSlotRepairSuggestionsJson() == null || e.getSlotRepairSuggestionsJson().isBlank())
                        ? List.of() : json.read(e.getSlotRepairSuggestionsJson(), REPAIR_LIST);
        Map<String, Object> metrics = (e.getSignalMetricsJson() == null || e.getSignalMetricsJson().isBlank())
                ? Map.of() : json.read(e.getSignalMetricsJson(), MAP_TYPE);
        return new CriticReportView(
                e.getEvidenceGrade(), e.getMissingMandatoryChecksJson(),
                e.getId(),
                e.getProjectId(),
                e.getTargetKind(),
                e.getTargetId(),
                e.getMediaResourceId(),
                e.getContactSheetMediaId(),
                e.getTailFrameMediaId(),
                e.getProviderMode(),
                e.getAttemptNo() == null ? 1 : e.getAttemptNo(),
                e.getConsecutiveFailures() == null ? 0 : e.getConsecutiveFailures(),
                e.getMaxSelfHealAttempts() == null ? DEFAULT_MAX_SELF_HEAL : e.getMaxSelfHealAttempts(),
                e.getOverallScore() == null ? 0 : e.getOverallScore(),
                e.getCharacterConsistencyScore() == null ? 0 : e.getCharacterConsistencyScore(),
                e.getSceneLightingScore() == null ? 0 : e.getSceneLightingScore(),
                e.getFramingCameraScore() == null ? 0 : e.getFramingCameraScore(),
                e.getActionCompletionScore() == null ? 0 : e.getActionCompletionScore(),
                e.getMotionAnatomyScore() == null ? 0 : e.getMotionAnatomyScore(),
                e.getVerdict(),
                new ArrayList<>(defects),
                new ArrayList<>(violated),
                new ArrayList<>(repairs),
                new LinkedHashMap<>(metrics),
                e.getDecisionId(),
                e.getSummary(),
                e.getCreateTime());
    }

    private double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }
}

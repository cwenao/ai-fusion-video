package com.stonewu.fusion.service.supervision.phase2b;

import com.stonewu.fusion.service.supervision.HealthReviewBoundary;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.phase2b.RepairPinpointAnnotationEntity;
import com.stonewu.fusion.entity.supervision.phase2b.RepairPrescriptionEntity;
import com.stonewu.fusion.mapper.supervision.phase2b.RepairPinpointAnnotationMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.RepairPrescriptionMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.supervision.DefectTag;
import com.stonewu.fusion.service.supervision.ImpactLineageService;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 模块 2B-1（后半）：帧级时空锚点批注 + 导演意图编译器 + 三级微创返修路由服务
 * - L1_TIMELINE_AUDIO_TRIM：零视频生成算力，直接编译粗剪时间线与音画衔接微调补丁；
 * - L2_ANCHORED_CONTROLLED_REGEN：锁锚点防退化微创重修（锁定 seed、首尾帧锚点、冻结保留维度，仅开放问题维度与局部框选修复）；
 * - L3_UPSTREAM_LINEAGE_DIRTY：上游血缘打回拆镜或改设定，自动触发 ImpactLineageService.propagateDirty 级联标脏。
 */
@Service
public class SurgicalRepairRouterService {
    public List<String> localPrescriptions(String fault) {
        return switch (fault) {
            case "SUBTITLE_TYPO" -> List.of("RECOMPOSE_LOCKED_TEXT");
            case "LIPSYNC_DRIFT" -> List.of("LOCAL_AUDIO_SHIFT");
            case "PERFORMANCE_DYNAMICS" -> List.of();
            default -> throw SupervisionException.invalid("请选择可定位的缺陷类型");
        };
    }

    public static final String LEVEL_L1 = "L1_TIMELINE_AUDIO_TRIM";
    public static final String LEVEL_L2 = "L2_ANCHORED_CONTROLLED_REGEN";
    public static final String LEVEL_L3 = "L3_UPSTREAM_LINEAGE_DIRTY";
    public static final Set<String> LEVELS = Set.of(LEVEL_L1, LEVEL_L2, LEVEL_L3);
    public static final Set<String> ACK_STATUSES = Set.of("ACKNOWLEDGED", "APPLIED", "CANCELLED");

    private static final List<String> ALL_PROMPT_DIMENSIONS = List.of(
            "subjectIdentity", "costumeAppearance", "sceneLighting", "framingAxis",
            "cameraMotion", "atomicActionArc", "emotionExpression", "continuityAnchor");
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    @Autowired
    private HealthReviewBoundary health;
    private final RepairPinpointAnnotationMapper annotationMapper;
    private final RepairPrescriptionMapper prescriptionMapper;
    private final ImpactLineageService lineageService;
    private final Phase2bOwnershipValidator ownershipValidator;
    private final ReactiveEventOutboxService eventOutboxService;
    private final AnimaticAndTimelineService timelineService;
    private final CanvasJson json;

    @Autowired
    public SurgicalRepairRouterService(
            RepairPinpointAnnotationMapper annotationMapper,
            RepairPrescriptionMapper prescriptionMapper,
            ImpactLineageService lineageService,
            Phase2bOwnershipValidator ownershipValidator,
            ReactiveEventOutboxService eventOutboxService,
            ObjectProvider<AnimaticAndTimelineService> timelineServiceProvider,
            CanvasJson json) {
        this.annotationMapper = annotationMapper;
        this.prescriptionMapper = prescriptionMapper;
        this.lineageService = lineageService;
        this.ownershipValidator = ownershipValidator;
        this.eventOutboxService = eventOutboxService;
        this.timelineService = timelineServiceProvider == null ? null : timelineServiceProvider.getIfAvailable();
        this.json = json;
    }

    public SurgicalRepairRouterService(
            RepairPinpointAnnotationMapper annotationMapper,
            RepairPrescriptionMapper prescriptionMapper,
            ImpactLineageService lineageService,
            Phase2bOwnershipValidator ownershipValidator,
            ReactiveEventOutboxService eventOutboxService,
            CanvasJson json) {
        this(annotationMapper, prescriptionMapper, lineageService, ownershipValidator,
                eventOutboxService, null, json);
    }

    public record RegionBox(
            BigDecimal x,
            BigDecimal y,
            BigDecimal width,
            BigDecimal height) {
    }

    public record AnnotateAndCompileRequest(
            String targetKind,
            Long targetId,
            Long frameTimestampMs,
            RegionBox regionBox,
            String directorComment,
            List<String> defectTags,
            String mediaResourceId,
            String preferredLevel,
            String lockedSeed,
            String firstFrameAnchorMediaId,
            String lastFrameAnchorMediaId,
            String upstreamSourceKind,
            Long upstreamSourceId,
            Boolean autoApplyL1ToTimeline,
            Long timelineManifestId) {
        public AnnotateAndCompileRequest(
                String targetKind,
                Long targetId,
                Long frameTimestampMs,
                RegionBox regionBox,
                String directorComment,
                List<String> defectTags,
                String mediaResourceId,
                String preferredLevel,
                String lockedSeed,
                String firstFrameAnchorMediaId,
                String lastFrameAnchorMediaId,
                String upstreamSourceKind,
                Long upstreamSourceId) {
            this(targetKind, targetId, frameTimestampMs, regionBox, directorComment, defectTags,
                    mediaResourceId, preferredLevel, lockedSeed, firstFrameAnchorMediaId, lastFrameAnchorMediaId,
                    upstreamSourceKind, upstreamSourceId, false, null);
        }
    }

    public record AckPrescriptionRequest(
            String status,
            String ackNote) {
    }

    public record PrescriptionView(
            Long id,
            Long projectId,
            Long annotationId,
            String targetKind,
            Long targetId,
            Long frameTimestampMs,
            RegionBox regionBox,
            String directorComment,
            List<String> defectTags,
            String repairLevel,
            String status,
            String intentSummary,
            Map<String, Object> timelinePatch,
            Map<String, Object> lockContract,
            Map<String, Object> lineageImpact,
            int estimatedComputeUnits,
            Long acknowledgedBy,
            LocalDateTime acknowledgedAt,
            String ackNote,
            LocalDateTime createTime,
            LocalDateTime updateTime) {
    }

    @CacheEvict(value = "phase2bFlywheelMetrics", key = "#projectId")
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public PrescriptionView annotateAndCompile(Long projectId, AnnotateAndCompileRequest req, Long actorId) {
        return annotateAndCompile(projectId, req, actorId, false);
    }

    @CacheEvict(value = "phase2bFlywheelMetrics", key = "#projectId")
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public PrescriptionView annotateAndCompile(Long projectId, AnnotateAndCompileRequest req,
                                               Long actorId, boolean humanAction) {
        return annotateAndCompile(projectId, req, actorId, humanAction, humanAction);
    }

    @CacheEvict(value = "phase2bFlywheelMetrics", key = "#projectId")
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public PrescriptionView annotateAndCompile(Long projectId, AnnotateAndCompileRequest req,
                                               Long actorId, boolean humanAction, boolean canInvalidateProtected) {
        if (req == null) {
            throw SupervisionException.invalid("返修批注参数不能为空");
        }
        String normalizedKind = ownershipValidator.validateTargetOwnership(projectId, req.targetKind(), req.targetId());
        if (req.directorComment() == null || req.directorComment().isBlank()) {
            throw SupervisionException.invalid("导演审片反馈 directorComment 不能为空");
        }
        if (req.frameTimestampMs() != null && req.frameTimestampMs() < 0) {
            throw SupervisionException.invalid("问题帧时间戳 frameTimestampMs 不能为负数");
        }
        validateRegionBox(req.regionBox());

        String validatedMediaId = ownershipValidator.validateOptionalMediaReference(
                projectId, req.mediaResourceId(), null);
        String validatedFirstFrameId = ownershipValidator.validateOptionalMediaReference(
                projectId, req.firstFrameAnchorMediaId(), null);
        String validatedLastFrameId = ownershipValidator.validateOptionalMediaReference(
                projectId, req.lastFrameAnchorMediaId(), null);
        List<String> normalizedTags = normalizeTagsOrEmpty(req.defectTags());

        LocalDateTime now = LocalDateTime.now();
        RepairPinpointAnnotationEntity annotation = RepairPinpointAnnotationEntity.builder()
                .projectId(projectId)
                .targetKind(normalizedKind)
                .targetId(req.targetId())
                .frameTimestampMs(req.frameTimestampMs())
                .regionX(req.regionBox() == null ? null : scale4(req.regionBox().x()))
                .regionY(req.regionBox() == null ? null : scale4(req.regionBox().y()))
                .regionWidth(req.regionBox() == null ? null : scale4(req.regionBox().width()))
                .regionHeight(req.regionBox() == null ? null : scale4(req.regionBox().height()))
                .directorComment(req.directorComment().trim())
                .defectTagsJson(json.write(normalizedTags))
                .mediaResourceId(validatedMediaId)
                .createdBy(actorId)
                .createTime(now)
                .build();
        annotationMapper.insert(annotation);

        String repairLevel = classifyRepairLevel(req, normalizedTags);
        StoryboardItem shot = TargetKinds.SHOT.equals(normalizedKind)
                ? ownershipValidator.findOwnedShot(projectId, req.targetId())
                : null;

        Map<String, Object> timelinePatch = null;
        Map<String, Object> lockContract = null;
        Map<String, Object> lineageImpact = null;
        String intentSummary;
        int estimatedUnits;

        switch (repairLevel) {
            case LEVEL_L1 -> {
                timelinePatch = compileL1TimelinePatch(req.directorComment(), req.frameTimestampMs(), normalizedTags);
                intentSummary = "L1 零视频算力剪辑微调：" + summarizeIntent(req.directorComment(), normalizedTags);
                estimatedUnits = 0;
            }
            case LEVEL_L2 -> {
                lockContract = compileL2LockContract(
                        projectId, shot, req, validatedFirstFrameId, validatedLastFrameId, normalizedTags);
                intentSummary = "L2 锁锚点防退化微创重修：" + summarizeIntent(req.directorComment(), normalizedTags);
                estimatedUnits = 30;
            }
            case LEVEL_L3 -> {
                lineageImpact = compileL3LineageImpact(projectId, normalizedKind, req, shot, actorId, canInvalidateProtected);
                intentSummary = "L3 上游血缘打回拆镜/改设定：" + summarizeIntent(req.directorComment(), normalizedTags);
                estimatedUnits = 60;
            }
            default -> throw SupervisionException.invalid("不支持的返修路由级别: " + repairLevel);
        }

        RepairPrescriptionEntity prescription = RepairPrescriptionEntity.builder()
                .projectId(projectId)
                .annotationId(annotation.getId())
                .targetKind(normalizedKind)
                .targetId(req.targetId())
                .repairLevel(repairLevel)
                .status("ISSUED")
                .intentSummary(intentSummary)
                .timelinePatchJson(timelinePatch == null ? null : json.write(timelinePatch))
                .lockContractJson(lockContract == null ? null : json.write(lockContract))
                .lineageImpactJson(lineageImpact == null ? null : json.write(lineageImpact))
                .estimatedComputeUnits(estimatedUnits)
                .createdBy(actorId)
                .createTime(now)
                .updateTime(now)
                .build();
        if (timelinePatch != null && timelinePatch.get("subtitlePatch") != null) {
            health.observe(projectId, "SUBTITLE", timelinePatch.get("subtitlePatch"));
        }
        prescriptionMapper.insert(prescription);

        // 跨阶段闭环 C：若 L1 处方请求立即直通多轨粗剪时间线，则在同一事务更新 Manifest 并标记待重渲染
        if (LEVEL_L1.equals(repairLevel)
                && TargetKinds.SHOT.equals(normalizedKind)
                && Boolean.TRUE.equals(req.autoApplyL1ToTimeline())
                && timelineService != null) {
            applyPatchToTimelineAndMarkApplied(
                    projectId, prescription, timelinePatch, req.timelineManifestId(),
                    "L1 处方编译后自动直通声明式时间线并标记粗剪待重渲染", actorId, true, humanAction);
        }

        Map<String, Object> eventPayload = new LinkedHashMap<>();
        eventPayload.put("prescriptionId", prescription.getId());
        eventPayload.put("annotationId", annotation.getId());
        eventPayload.put("targetKind", normalizedKind);
        eventPayload.put("targetId", req.targetId());
        eventPayload.put("repairLevel", repairLevel);
        eventPayload.put("status", prescription.getStatus());
        eventPayload.put("estimatedComputeUnits", estimatedUnits);
        eventPayload.put("intentSummary", intentSummary);
        eventOutboxService.publishEvent(projectId, null, Phase2bEventTypes.REPAIR_PRESCRIPTION_ISSUED,
                "repairPrescription", prescription.getId(), eventPayload);

        return toView(prescription, annotation);
    }

    public List<PrescriptionView> listPrescriptions(Long projectId, String targetKind, Long targetId, String status) {
        var query = Wrappers.<RepairPrescriptionEntity>lambdaQuery()
                .eq(RepairPrescriptionEntity::getProjectId, projectId);
        if (targetKind != null && !targetKind.isBlank()) {
            query.eq(RepairPrescriptionEntity::getTargetKind, TargetKinds.normalize(targetKind));
        }
        if (targetId != null) {
            query.eq(RepairPrescriptionEntity::getTargetId, targetId);
        }
        if (status != null && !status.isBlank() && !"ALL".equalsIgnoreCase(status)) {
            query.eq(RepairPrescriptionEntity::getStatus, status.trim().toUpperCase());
        }
        query.orderByDesc(RepairPrescriptionEntity::getCreateTime).orderByDesc(RepairPrescriptionEntity::getId);
        List<RepairPrescriptionEntity> rows = prescriptionMapper.selectList(query);
        List<PrescriptionView> result = new ArrayList<>(rows.size());
        for (RepairPrescriptionEntity row : rows) {
            RepairPinpointAnnotationEntity ann = annotationMapper.selectById(row.getAnnotationId());
            result.add(toView(row, ann));
        }
        return result;
    }

    @Transactional(rollbackFor = Exception.class)
    public PrescriptionView acknowledgePrescription(Long projectId, Long prescriptionId,
                                                    AckPrescriptionRequest req, Long actorId) {
        return acknowledgePrescription(projectId, prescriptionId, req, actorId, false);
    }

    @Transactional(rollbackFor = Exception.class)
    public PrescriptionView acknowledgePrescription(Long projectId, Long prescriptionId,
                                                    AckPrescriptionRequest req, Long actorId,
                                                    boolean humanAction) {
        RepairPrescriptionEntity row = prescriptionMapper.selectById(prescriptionId);
        if (row == null) {
            throw SupervisionException.notFound("返修处方不存在");
        }
        ownershipValidator.requireProjectMatch(projectId, row.getProjectId(), "返修处方", prescriptionId);
        String nextStatus = (req == null || req.status() == null || req.status().isBlank())
                ? "ACKNOWLEDGED"
                : req.status().trim().toUpperCase();
        if (!ACK_STATUSES.contains(nextStatus)) {
            throw SupervisionException.invalid("不支持的处方回执状态: " + nextStatus);
        }
        // 跨阶段闭环 C：确认应用 L1 镜头处方时，若存在匹配的时间线清单则自动联动更新裁剪/J-L-Cut/字幕并标记待重渲染
        if ("APPLIED".equals(nextStatus)
                && LEVEL_L1.equals(row.getRepairLevel())
                && TargetKinds.SHOT.equals(row.getTargetKind())
                && timelineService != null) {
            Map<String, Object> patch = row.getTimelinePatchJson() == null || row.getTimelinePatchJson().isBlank()
                    ? new LinkedHashMap<>()
                    : new LinkedHashMap<>(json.read(row.getTimelinePatchJson(), MAP_TYPE));
            if (!Boolean.TRUE.equals(patch.get("timelineApplied"))) {
                applyPatchToTimelineAndMarkApplied(projectId, row, patch, null,
                        req == null ? null : req.ackNote(), actorId, false, humanAction);
                RepairPinpointAnnotationEntity ann = annotationMapper.selectById(row.getAnnotationId());
                return toView(row, ann);
            }
        }
        LocalDateTime now = LocalDateTime.now();
        row.setStatus(nextStatus);
        row.setAcknowledgedBy(actorId);
        row.setAcknowledgedAt(now);
        row.setAckNote(req == null ? null : req.ackNote());
        row.setUpdateTime(now);
        prescriptionMapper.updateById(row);
        RepairPinpointAnnotationEntity ann = annotationMapper.selectById(row.getAnnotationId());
        return toView(row, ann);
    }

    /**
     * 跨阶段闭环 C 一键应用接口：将 L1 剪辑层微创返修处方直接写入 Phase 2A 声明式多轨粗剪时间线 Manifest。
     */
    @Transactional(rollbackFor = Exception.class)
    public PrescriptionView applyL1PrescriptionToTimeline(Long projectId, Long prescriptionId,
                                                          Long manifestId, Long actorId) {
        return applyL1PrescriptionToTimeline(projectId, prescriptionId, manifestId, actorId, false);
    }

    @Transactional(rollbackFor = Exception.class)
    public PrescriptionView applyL1PrescriptionToTimeline(Long projectId, Long prescriptionId,
                                                          Long manifestId, Long actorId,
                                                          boolean humanAction) {
        if (timelineService == null) {
            throw SupervisionException.invalid("声明式多轨时间线服务未装配");
        }
        RepairPrescriptionEntity row = prescriptionMapper.selectById(prescriptionId);
        if (row == null) {
            throw SupervisionException.notFound("返修处方不存在");
        }
        ownershipValidator.requireProjectMatch(projectId, row.getProjectId(), "返修处方", prescriptionId);
        if (!LEVEL_L1.equals(row.getRepairLevel())) {
            throw SupervisionException.invalid("仅 L1_TIMELINE_AUDIO_TRIM 处方支持一键直通多轨粗剪时间线");
        }
        if (!TargetKinds.SHOT.equals(row.getTargetKind())) {
            throw SupervisionException.invalid("仅镜头（shot）级别的 L1 处方可应用至多轨粗剪时间线");
        }
        Map<String, Object> patch = row.getTimelinePatchJson() == null || row.getTimelinePatchJson().isBlank()
                ? new LinkedHashMap<>()
                : new LinkedHashMap<>(json.read(row.getTimelinePatchJson(), MAP_TYPE));
        applyPatchToTimelineAndMarkApplied(
                projectId, row, patch, manifestId, "已一键应用 L1 微创裁剪与音频桥接至多轨粗剪时间线", actorId, true, humanAction);
        RepairPinpointAnnotationEntity ann = annotationMapper.selectById(row.getAnnotationId());
        return toView(row, ann);
    }

    private void applyPatchToTimelineAndMarkApplied(Long projectId,
                                                    RepairPrescriptionEntity row,
                                                    Map<String, Object> patch,
                                                    Long manifestId,
                                                    String ackNote,
                                                    Long actorId,
                                                    boolean requireManifest,
                                                    boolean humanAction) {
        var applyReq = new AnimaticAndTimelineService.L1TimelinePatchRequest(
                manifestId,
                null,
                row.getTargetId(),
                row.getId(),
                readInt(patch, "trimInDeltaMs"),
                readInt(patch, "trimOutDeltaMs"),
                readDouble(patch, "playbackSpeedRatio"),
                readInt(patch, "jlCutAudioBridgeMs"),
                patch.get("subtitlePatch") == null ? null : String.valueOf(patch.get("subtitlePatch")));
        AnimaticAndTimelineService.L1TimelinePatchResult result = requireManifest
                ? timelineService.applyL1SurgicalPatch(projectId, applyReq, actorId, humanAction)
                : timelineService.applyL1SurgicalPatchIfManifestPresent(projectId, applyReq, actorId, humanAction);

        LocalDateTime now = LocalDateTime.now();
        if (result != null) {
            patch.put("timelineApplied", true);
            patch.put("appliedManifestId", result.manifestId());
            patch.put("appliedManifestVersion", result.manifestVersion());
            patch.put("appliedTrimInSec", result.appliedTrimInSec());
            patch.put("appliedTrimOutSec", result.appliedTrimOutSec());
            patch.put("appliedPlaybackRate", result.appliedPlaybackRate());
            patch.put("appliedJlCutLeadLagMs", result.appliedJlCutLeadLagMs());
            patch.put("subtitleUpdated", result.subtitleUpdated());
            patch.put("roughCutStale", result.roughCutStale());
            row.setTimelinePatchJson(json.write(patch));
        }
        row.setStatus("APPLIED");
        row.setAcknowledgedBy(actorId);
        row.setAcknowledgedAt(now);
        row.setAckNote(ackNote == null || ackNote.isBlank()
                ? (result == null ? "已确认执行 L1 处方" : "已联动更新时间线清单 #" + result.manifestId() + " 并标脏待重渲染")
                : ackNote.trim());
        row.setUpdateTime(now);
        prescriptionMapper.updateById(row);
    }

    private Integer readInt(Map<String, Object> map, String key) {
        Object val = map.get(key);
        if (val instanceof Number number) {
            return number.intValue();
        }
        return null;
    }

    private Double readDouble(Map<String, Object> map, String key) {
        Object val = map.get(key);
        if (val instanceof Number number) {
            return number.doubleValue();
        }
        return null;
    }

    String classifyRepairLevel(AnnotateAndCompileRequest req, List<String> tags) {
        if (req.preferredLevel() != null && !req.preferredLevel().isBlank()) {
            String normalized = req.preferredLevel().trim().toUpperCase();
            if (!LEVELS.contains(normalized)) {
                throw SupervisionException.invalid("不支持的返修路由级别: " + req.preferredLevel());
            }
            return normalized;
        }
        String text = req.directorComment().toLowerCase(Locale.ROOT);

        // L3：单镜动作塞太多需拆镜、时长过长、设定/角色服饰/场景基础设定偏差
        if (tags.contains(DefectTag.SCRIPT_DRIFT.name())
                || containsAny(text, "拆镜", "拆成两镜", "动作太多", "塞太多", "时长过长", "基础设定", "换设定", "上游", "重画立绘", "角色设定错")) {
            return LEVEL_L3;
        }
        // L1：节奏拖沓、首尾停顿、切点割裂、J/L-cut、字幕错字、配音卡点偏移（无画面局部框选时优先走 L1 零算力）
        boolean hasRegion = req.regionBox() != null;
        if (!hasRegion && (tags.contains(DefectTag.CAPTION_ERROR.name())
                || tags.contains(DefectTag.LIP_SYNC_MISMATCH.name())
                || containsAny(text, "节奏", "拖沓", "停顿", "留白", "切点", "割裂", "卡点", "配音", "字幕", "变速", "截短", "剪掉", "音频衔接", "j-cut", "l-cut"))) {
            return LEVEL_L1;
        }
        // L2：默认走锁锚点防退化微创重修
        return LEVEL_L2;
    }

    private Map<String, Object> compileL1TimelinePatch(String comment, Long frameTimestampMs, List<String> tags) {
        String lower = comment.toLowerCase(Locale.ROOT);
        int trimInDeltaMs = 0;
        int trimOutDeltaMs = 0;
        double playbackSpeedRatio = 1.0;
        int jlCutAudioBridgeMs = 0;
        String subtitlePatch = null;

        if (containsAny(lower, "开头", "首帧停顿", "入点", "前面太慢", "前段拖沓")) {
            trimInDeltaMs = frameTimestampMs != null && frameTimestampMs > 0
                    ? Math.min(frameTimestampMs.intValue(), 1200)
                    : 400;
        }
        if (containsAny(lower, "结尾", "尾段停顿", "出点", "后面多余", "拖尾", "收尾太长")) {
            trimOutDeltaMs = -450;
        }
        if (containsAny(lower, "拖沓", "太慢", "加快", "节奏慢")) {
            playbackSpeedRatio = 1.15;
            if (trimInDeltaMs == 0 && trimOutDeltaMs == 0) {
                trimOutDeltaMs = -300;
            }
        } else if (containsAny(lower, "太快", "放慢")) {
            playbackSpeedRatio = 0.90;
        }
        if (containsAny(lower, "切点", "割裂", "衔接", "j-cut", "l-cut", "配音", "卡点")
                || tags.contains(DefectTag.LIP_SYNC_MISMATCH.name())) {
            jlCutAudioBridgeMs = 280;
        }
        if (tags.contains(DefectTag.CAPTION_ERROR.name()) || containsAny(lower, "字幕", "错字")) {
            subtitlePatch = "按导演批注修订对应时间点字幕文本：" + comment.trim();
        }
        if (trimInDeltaMs == 0 && trimOutDeltaMs == 0 && playbackSpeedRatio == 1.0
                && jlCutAudioBridgeMs == 0 && subtitlePatch == null) {
            jlCutAudioBridgeMs = 240;
            trimOutDeltaMs = -250;
        }

        Map<String, Object> patch = new LinkedHashMap<>();
        patch.put("zeroVideoCompute", true);
        patch.put("trimInDeltaMs", trimInDeltaMs);
        patch.put("trimOutDeltaMs", trimOutDeltaMs);
        patch.put("playbackSpeedRatio", playbackSpeedRatio);
        patch.put("jlCutAudioBridgeMs", jlCutAudioBridgeMs);
        patch.put("subtitlePatch", subtitlePatch);
        patch.put("anchorFrameMs", frameTimestampMs);
        return patch;
    }

    private Map<String, Object> compileL2LockContract(Long projectId, StoryboardItem shot,
                                                      AnnotateAndCompileRequest req,
                                                      String firstFrameId, String lastFrameId,
                                                      List<String> tags) {
        String lower = req.directorComment().toLowerCase(Locale.ROOT);
        Set<String> editable = new LinkedHashSet<>();
        if (containsAny(lower, "动作", "幅度", "姿态", "位移", "挥手", "转身", "跑", "打")
                || tags.contains(DefectTag.ACTION_DISCONTINUITY.name())) {
            editable.add("atomicActionArc");
        }
        if (containsAny(lower, "手", "手指", "道具", "穿帮", "脸", "五官", "表情")
                || tags.contains(DefectTag.CHARACTER_COLLAPSE.name())) {
            editable.add("emotionExpression");
            editable.add("atomicActionArc");
        }
        if (containsAny(lower, "运镜", "推镜", "拉镜", "摇镜", "抖动")) {
            editable.add("cameraMotion");
        }
        if (containsAny(lower, "光影问题", "光影错", "光影崩", "光影不对", "色调偏", "过曝", "太暗", "太亮", "打光问题")
                || tags.contains(DefectTag.COMPOSITION_LIGHTING.name())) {
            editable.add("sceneLighting");
        }
        if (editable.isEmpty()) {
            editable.add("atomicActionArc");
        }

        List<String> preserved = new ArrayList<>();
        for (String dim : ALL_PROMPT_DIMENSIONS) {
            if (!editable.contains(dim)) {
                preserved.add(dim);
            }
        }

        String resolvedFirstAnchor = firstFrameId;
        if (resolvedFirstAnchor == null && shot != null && shot.getFirstFrameImageUrl() != null
                && MediaReference.managed(shot.getFirstFrameImageUrl())) {
            resolvedFirstAnchor = MediaReference.id(shot.getFirstFrameImageUrl());
        }
        String resolvedLastAnchor = lastFrameId;
        if (resolvedLastAnchor == null && shot != null && shot.getLastFrameImageUrl() != null
                && MediaReference.managed(shot.getLastFrameImageUrl())) {
            resolvedLastAnchor = MediaReference.id(shot.getLastFrameImageUrl());
        }
        String lockedSeed = (req.lockedSeed() != null && !req.lockedSeed().isBlank())
                ? req.lockedSeed().trim()
                : "lock-seed-" + projectId + "-" + req.targetId();

        List<String> negativeGuards = new ArrayList<>();
        negativeGuards.add("禁止篡改已达标的画风色温与机位景别");
        if (tags.contains(DefectTag.CHARACTER_COLLAPSE.name()) || containsAny(lower, "手", "穿帮", "五官")) {
            negativeGuards.add("extra fingers, deformed hands, facial morphing, prop clipping");
        }
        if (tags.contains(DefectTag.ACTION_DISCONTINUITY.name()) || containsAny(lower, "动作", "跳帧")) {
            negativeGuards.add("abrupt jump cut, teleporting limbs, broken motion trajectory");
        }
        if (req.regionBox() != null) {
            negativeGuards.add("仅局部修复框选区域，保持框外背景像素与主体外观稳定");
        }

        Map<String, Object> contract = new LinkedHashMap<>();
        contract.put("antiRegressionLockEnabled", true);
        contract.put("lockedSeed", lockedSeed);
        contract.put("firstFrameAnchorMediaId", resolvedFirstAnchor);
        contract.put("lastFrameAnchorMediaId", resolvedLastAnchor);
        contract.put("preservedPromptDimensions", preserved);
        contract.put("editablePromptDimensions", new ArrayList<>(editable));
        contract.put("negativeGuards", negativeGuards);
        contract.put("frameTimestampMs", req.frameTimestampMs());
        if (req.regionBox() != null) {
            contract.put("regionBox", Map.of(
                    "x", scale4(req.regionBox().x()),
                    "y", scale4(req.regionBox().y()),
                    "width", scale4(req.regionBox().width()),
                    "height", scale4(req.regionBox().height())));
            contract.put("regionRepairInstruction",
                    String.format("在时间点 %dms 针对归一化区域 (x=%.2f, y=%.2f, w=%.2f, h=%.2f) 执行微创重修：%s",
                            req.frameTimestampMs() == null ? 0L : req.frameTimestampMs(),
                            req.regionBox().x().doubleValue(),
                            req.regionBox().y().doubleValue(),
                            req.regionBox().width().doubleValue(),
                            req.regionBox().height().doubleValue(),
                            req.directorComment().trim()));
        } else {
            contract.put("regionRepairInstruction", "按冻结契约微创修订问题维度：" + req.directorComment().trim());
        }
        return contract;
    }

    private Map<String, Object> compileL3LineageImpact(Long projectId, String targetKind,
                                                       AnnotateAndCompileRequest req,
                                                       StoryboardItem shot, Long actorId, boolean canInvalidateProtected) {
        String sourceKind = targetKind;
        Long sourceId = req.targetId();
        if (req.upstreamSourceKind() != null && !req.upstreamSourceKind().isBlank() && req.upstreamSourceId() != null) {
            sourceKind = ownershipValidator.validateTargetOwnership(
                    projectId, req.upstreamSourceKind(), req.upstreamSourceId());
            sourceId = req.upstreamSourceId();
        } else if (TargetKinds.SHOT.equals(targetKind) && shot != null && shot.getStoryboardSceneId() != null) {
            sourceKind = TargetKinds.STORYBOARD_SCENE;
            sourceId = shot.getStoryboardSceneId();
        }

        String dirtyReason = "L3 微创返修打回上游拆镜/设定修订：" + req.directorComment().trim();
        ImpactLineageService.ImpactReport report = lineageService.propagateDirty(
                projectId, sourceKind, sourceId, dirtyReason, actorId, canInvalidateProtected);

        List<Map<String, Object>> affected = new ArrayList<>();
        for (var snap : report.markedDirtyTargets()) {
            affected.add(Map.of(
                    "targetKind", snap.targetKind(),
                    "targetId", snap.targetId(),
                    "state", snap.state(),
                    "dirtyReason", snap.dirtyReason() == null ? dirtyReason : snap.dirtyReason()));
        }

        Map<String, Object> impact = new LinkedHashMap<>();
        impact.put("dirtySourceKind", sourceKind);
        impact.put("dirtySourceId", sourceId);
        impact.put("affectedCount", affected.size());
        impact.put("affectedTargets", affected);
        impact.put("upstreamInstructions", buildUpstreamInstructions(req.directorComment(), sourceKind, sourceId));

        // ImpactLineageService.propagateDirty 已在同事务发布 LINEAGE_DIRTY_PROPAGATED，避免重复发送
        return impact;
    }

    private String buildUpstreamInstructions(String comment, String sourceKind, Long sourceId) {
        if (containsAny(comment.toLowerCase(Locale.ROOT), "拆镜", "动作太多", "塞太多", "时长过长")) {
            return "请对上游 " + sourceKind + " #" + sourceId
                    + " 执行分镜拆镜：将复合动作拆分为 2-3 个 3-5 秒原子动作镜头，并重写对应 H3 提示词。原反馈："
                    + comment.trim();
        }
        return "请修订上游 " + sourceKind + " #" + sourceId
                + " 的角色/场景基础设定并同步重跑受波及下游镜头。原反馈：" + comment.trim();
    }

    private void validateRegionBox(RegionBox box) {
        if (box == null) {
            return;
        }
        if (box.x() == null || box.y() == null || box.width() == null || box.height() == null) {
            throw SupervisionException.invalid("regionBox 必须同时提供 x、y、width、height 四个归一化坐标");
        }
        double x = box.x().doubleValue();
        double y = box.y().doubleValue();
        double w = box.width().doubleValue();
        double h = box.height().doubleValue();
        if (x < 0.0 || x > 1.0 || y < 0.0 || y > 1.0 || w <= 0.0 || w > 1.0 || h <= 0.0 || h > 1.0) {
            throw SupervisionException.invalid("regionBox 归一化坐标必须满足 x,y ∈ [0,1] 且 width,height ∈ (0,1]");
        }
        if (x + w > 1.0001 || y + h > 1.0001) {
            throw SupervisionException.invalid("regionBox 框选范围不能超出画面边界（x+width <= 1 且 y+height <= 1）");
        }
    }

    private List<String> normalizeTagsOrEmpty(List<String> tags) {
        if (tags == null || tags.isEmpty()) {
            return List.of();
        }
        return DefectTag.normalizeTags(tags);
    }

    private boolean containsAny(String text, String... keywords) {
        for (String kw : keywords) {
            if (text.contains(kw)) {
                return true;
            }
        }
        return false;
    }

    private String summarizeIntent(String comment, List<String> tags) {
        String prefix = tags.isEmpty() ? "" : ("[" + String.join(",", tags) + "] ");
        String trimmed = comment.trim();
        String snippet = trimmed.length() > 140 ? trimmed.substring(0, 140) : trimmed;
        return prefix + snippet;
    }

    private BigDecimal scale4(BigDecimal value) {
        return value.setScale(4, RoundingMode.HALF_UP);
    }

    private PrescriptionView toView(RepairPrescriptionEntity row, RepairPinpointAnnotationEntity ann) {
        RegionBox box = null;
        if (ann != null && ann.getRegionX() != null && ann.getRegionY() != null
                && ann.getRegionWidth() != null && ann.getRegionHeight() != null) {
            box = new RegionBox(ann.getRegionX(), ann.getRegionY(), ann.getRegionWidth(), ann.getRegionHeight());
        }
        List<String> tags = ann == null || ann.getDefectTagsJson() == null || ann.getDefectTagsJson().isBlank()
                ? List.of()
                : json.read(ann.getDefectTagsJson(), STRING_LIST);
        Map<String, Object> timelinePatch = row.getTimelinePatchJson() == null || row.getTimelinePatchJson().isBlank()
                ? null
                : json.read(row.getTimelinePatchJson(), MAP_TYPE);
        Map<String, Object> lockContract = row.getLockContractJson() == null || row.getLockContractJson().isBlank()
                ? null
                : json.read(row.getLockContractJson(), MAP_TYPE);
        Map<String, Object> lineageImpact = row.getLineageImpactJson() == null || row.getLineageImpactJson().isBlank()
                ? null
                : json.read(row.getLineageImpactJson(), MAP_TYPE);
        return new PrescriptionView(
                row.getId(),
                row.getProjectId(),
                row.getAnnotationId(),
                row.getTargetKind(),
                row.getTargetId(),
                ann == null ? null : ann.getFrameTimestampMs(),
                box,
                ann == null ? null : ann.getDirectorComment(),
                tags == null ? List.of() : tags,
                row.getRepairLevel(),
                row.getStatus(),
                row.getIntentSummary(),
                timelinePatch,
                lockContract,
                lineageImpact,
                row.getEstimatedComputeUnits() == null ? 0 : row.getEstimatedComputeUnits(),
                row.getAcknowledgedBy(),
                row.getAcknowledgedAt(),
                row.getAckNote(),
                row.getCreateTime(),
                row.getUpdateTime());
    }
}

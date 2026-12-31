package com.stonewu.fusion.service.supervision;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.entity.asset.AssetItem;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.entity.supervision.DecisionInboxEntity;
import com.stonewu.fusion.entity.supervision.MediaPrecheckEntity;
import com.stonewu.fusion.entity.supervision.TargetReviewEventEntity;
import com.stonewu.fusion.mapper.asset.AssetItemMapper;
import com.stonewu.fusion.mapper.storyboard.StoryboardItemMapper;
import com.stonewu.fusion.mapper.supervision.DecisionInboxMapper;
import com.stonewu.fusion.mapper.supervision.MediaPrecheckMapper;
import com.stonewu.fusion.mapper.supervision.TargetReviewEventMapper;
import com.stonewu.fusion.repository.media.MediaResourceRepository;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.MediaContentReader;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.media.MediaReference;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 能力二：成片入审前多模态/技术预检服务
 * 严格遵循数据库与 I/O 边界：FFprobe / FFmpeg 耗时分析在事务外执行，结果持久化在短事务中完成。
 * 外部入口仅允许对归属当前项目的托管媒体（mediaResourceId 或 media://...）执行预检，杜绝宿主机任意路径探测。
 */
@Service
public class MediaPrecheckService {
    @Autowired
    private ObjectProvider<L1ComplianceCheck> compliance;

    @Autowired
    private SubtitleOcrVerifier ocr;

    @Autowired
    private AsrTranscriptVerifier asr;

    @Autowired
    private RecheckEvidence history;

    @Autowired
    private ApprovalDependencyDigestService dependencies;

    private static final Pattern VOLUME = Pattern.compile("mean_volume: *(-?[0-9.]+) dB");
    private static final Pattern BLACK_DETECT = Pattern.compile(
            "black_start:([0-9.]+)\\s+black_end:([0-9.]+)\\s+black_duration:([0-9.]+)");
    private static final Pattern SILENCE_START = Pattern.compile("silence_start:\\s*([0-9.]+)");
    private static final Pattern SILENCE_END = Pattern.compile(
            "silence_end:\\s*([0-9.]+)\\s*\\|\\s*silence_duration:\\s*([0-9.]+)");
    private static final long MAX_MEDIA_BYTES = 512L * 1024 * 1024;
    private static final int REWORK_ESCALATION_THRESHOLD = 5;

    private final MediaPrecheckMapper precheckMapper;
    private final TargetGovernanceService governanceService;
    private final TargetReviewEventMapper reviewEventMapper;
    private final DecisionInboxMapper decisionMapper;
    private final MediaContentReader mediaContentReader;
    private final MediaResourceRepository mediaResources;
    private final StoryboardItemMapper storyboardItemMapper;
    private final AssetItemMapper assetItemMapper;
    private final PlatformTransactionManager transactionManager;
    private final ObjectMapper mapper;
    private final CanvasJson json;
    private final String ffmpegPath;
    private final String ffprobePath;

    @Autowired
    public MediaPrecheckService(
            MediaPrecheckMapper precheckMapper,
            TargetGovernanceService governanceService,
            TargetReviewEventMapper reviewEventMapper,
            DecisionInboxMapper decisionMapper,
            MediaContentReader mediaContentReader,
            ObjectProvider<MediaResourceRepository> mediaResourcesProvider,
            ObjectProvider<StoryboardItemMapper> storyboardItemMapperProvider,
            ObjectProvider<AssetItemMapper> assetItemMapperProvider,
            PlatformTransactionManager transactionManager,
            ObjectMapper mapper,
            CanvasJson json,
            @Value("${video.compose.ffmpeg-path:ffmpeg}") String ffmpegPath,
            @Value("${video.compose.ffprobe-path:ffprobe}") String ffprobePath) {
        this.precheckMapper = precheckMapper;
        this.governanceService = governanceService;
        this.reviewEventMapper = reviewEventMapper;
        this.decisionMapper = decisionMapper;
        this.mediaContentReader = mediaContentReader;
        this.mediaResources = mediaResourcesProvider == null ? null : mediaResourcesProvider.getIfAvailable();
        this.storyboardItemMapper = storyboardItemMapperProvider == null
                ? null : storyboardItemMapperProvider.getIfAvailable();
        this.assetItemMapper = assetItemMapperProvider == null
                ? null : assetItemMapperProvider.getIfAvailable();
        this.transactionManager = transactionManager;
        this.mapper = mapper;
        this.json = json;
        this.ffmpegPath = ffmpegPath;
        this.ffprobePath = ffprobePath;
    }

    MediaPrecheckService(
            MediaPrecheckMapper precheckMapper,
            TargetGovernanceService governanceService,
            TargetReviewEventMapper reviewEventMapper,
            DecisionInboxMapper decisionMapper,
            MediaContentReader mediaContentReader,
            PlatformTransactionManager transactionManager,
            ObjectMapper mapper,
            CanvasJson json,
            String ffmpegPath,
            String ffprobePath) {
        this.precheckMapper = precheckMapper;
        this.governanceService = governanceService;
        this.reviewEventMapper = reviewEventMapper;
        this.decisionMapper = decisionMapper;
        this.mediaContentReader = mediaContentReader;
        this.mediaResources = null;
        this.storyboardItemMapper = null;
        this.assetItemMapper = null;
        this.transactionManager = transactionManager;
        this.mapper = mapper;
        this.json = json;
        this.ffmpegPath = ffmpegPath;
        this.ffprobePath = ffprobePath;
    }

    public record Segment(double startSec, double endSec, double durationSec) {
    }

    public record PrecheckRequest(
            Long projectId,
            String targetKind,
            Long targetId,
            String mediaResourceId,
            String mediaUrl,
            Double expectedDurationSec,
            String expectedDialogue,
            String recognizedSubtitleText,
            boolean expectAudio,
            Long actorId) {
    }

    public record PrecheckReport(
            String evidenceGrade,
            String missingMandatoryChecksJson,
            Long id,
            Long projectId,
            String targetKind,
            Long targetId,
            String mediaResourceId,
            String mediaUrl,
            boolean passed,
            String status,
            Long durationMs,
            Integer width,
            Integer height,
            BigDecimal fps,
            boolean hasVideo,
            boolean hasAudio,
            List<Segment> blackSegments,
            List<Segment> silenceSegments,
            List<Double> keyframeTimestampsSec,
            Map<String, Object> subtitleAlignment,
            List<String> defectCodes,
            String governanceState,
            LocalDateTime createTime) {
    }

    /**
     * 对外安全预检入口：仅允许读取归属当前项目的托管媒体（mediaResourceId 或 media://...），经 MediaContentReader 鉴权。
     */
    public PrecheckReport runPrecheck(PrecheckRequest req, CanvasActor actor) {
        MediaIoBoundary.requireOutsideTransaction();
        if (actor == null) {
            throw SupervisionException.invalid("缺少执行身份，无法读取托管媒体");
        }
        String normalizedKind = TargetKinds.normalize(req.targetKind());
        String resolvedMediaId = resolveManagedMediaId(req, normalizedKind);
        if (resolvedMediaId == null || resolvedMediaId.isBlank()) {
            throw SupervisionException.invalid("缺少可预检的托管媒体编号（请提供 mediaResourceId 或绑定 media:// 媒体）");
        }
        if (mediaResources != null) {
            var row = mediaResources.get(resolvedMediaId, false);
            if (!Objects.equals(row.resource().projectId(), req.projectId())) {
                throw new SupervisionException(403, "ACCESS_DENIED", "托管媒体不属于当前项目，禁止跨项目预检",
                        Map.of("mediaResourceId", resolvedMediaId, "projectId", String.valueOf(req.projectId())));
            }
        }
        Path tempFile = null;
        try {
            tempFile = Files.createTempFile("afv-precheck-", ".media");
            mediaContentReader.copy(resolvedMediaId, actor, tempFile, MAX_MEDIA_BYTES);
            AnalysisOutcome analysis = analyzeMediaFile(tempFile, req);
            PrecheckRequest persistedReq = new PrecheckRequest(
                    req.projectId(),
                    normalizedKind,
                    req.targetId(),
                    resolvedMediaId,
                    req.mediaUrl() != null && !req.mediaUrl().isBlank()
                            ? req.mediaUrl()
                            : MediaReference.of(resolvedMediaId),
                    req.expectedDurationSec(),
                    req.expectedDialogue(),
                    req.recognizedSubtitleText(),
                    req.expectAudio(),
                    req.actorId());
            return persistOutcome(persistedReq, normalizedKind, analysis);
        } catch (IOException ioError) {
            throw SupervisionException.invalid("媒体技术预检执行失败: " + ioError.getMessage());
        } finally {
            if (tempFile != null) {
                try {
                    Files.deleteIfExists(tempFile);
                } catch (IOException ignored) {
                    // 清理临时文件失败不影响业务结果
                }
            }
        }
    }

    /**
     * 仅供包内单元测试直接分析测试临时视频样本，不对外暴露至 REST 或 MCP。
     */
    PrecheckReport runLocalFilePrecheck(PrecheckRequest req, Path localFile) {
        MediaIoBoundary.requireOutsideTransaction();
        String normalizedKind = TargetKinds.normalize(req.targetKind());
        if (localFile == null || !Files.isRegularFile(localFile)) {
            throw SupervisionException.invalid("测试媒体样本文件不存在");
        }
        try {
            AnalysisOutcome analysis = analyzeMediaFile(localFile, req);
            return persistOutcome(req, normalizedKind, analysis);
        } catch (IOException ioError) {
            throw SupervisionException.invalid("媒体技术预检执行失败: " + ioError.getMessage());
        }
    }

    String resolveManagedMediaId(PrecheckRequest req, String normalizedKind) {
        if (req.mediaResourceId() != null && !req.mediaResourceId().isBlank()) {
            String candidate = req.mediaResourceId().trim();
            if (MediaReference.managed(candidate)) {
                return MediaReference.id(candidate);
            }
            if (!candidate.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")) {
                throw SupervisionException.invalid("托管媒体编号格式无效");
            }
            return candidate;
        }
        if (req.mediaUrl() != null && !req.mediaUrl().isBlank()) {
            if (MediaReference.managed(req.mediaUrl().trim())) {
                return MediaReference.id(req.mediaUrl().trim());
            }
            throw SupervisionException.invalid("仅支持对项目托管媒体（media://... 或 mediaResourceId）执行预检");
        }
        String boundUrl = lookupBoundMediaUrl(normalizedKind, req.targetId());
        if (boundUrl != null && MediaReference.managed(boundUrl.trim())) {
            return MediaReference.id(boundUrl.trim());
        }
        return null;
    }

    private String lookupBoundMediaUrl(String normalizedKind, Long targetId) {
        if (targetId == null) {
            return null;
        }
        if (TargetKinds.SHOT.equals(normalizedKind) && storyboardItemMapper != null) {
            StoryboardItem shot = storyboardItemMapper.selectById(targetId);
            if (shot == null) {
                return null;
            }
            if (shot.getGeneratedVideoUrl() != null && !shot.getGeneratedVideoUrl().isBlank()) {
                return shot.getGeneratedVideoUrl();
            }
            return shot.getVideoUrl();
        }
        if (TargetKinds.ASSET_ITEM.equals(normalizedKind) && assetItemMapper != null) {
            AssetItem item = assetItemMapper.selectById(targetId);
            return item == null ? null : item.getImageUrl();
        }
        return null;
    }

    public PrecheckReport getLatest(Long projectId, String targetKind, Long targetId) {
        String normalized = TargetKinds.normalize(targetKind);
        MediaPrecheckEntity entity = precheckMapper.selectOne(
                Wrappers.<MediaPrecheckEntity>lambdaQuery()
                        .eq(MediaPrecheckEntity::getProjectId, projectId)
                        .eq(MediaPrecheckEntity::getTargetKind, normalized)
                        .eq(MediaPrecheckEntity::getTargetId, targetId)
                        .orderByDesc(MediaPrecheckEntity::getCreateTime)
                        .orderByDesc(MediaPrecheckEntity::getId)
                        .last("LIMIT 1"));
        if (entity == null) {
            return null;
        }
        return toReport(entity, null);
    }

    public List<PrecheckReport> listByProject(Long projectId, String targetKind, Long targetId, int limit) {
        var query = Wrappers.<MediaPrecheckEntity>lambdaQuery()
                .eq(MediaPrecheckEntity::getProjectId, projectId);
        if (targetKind != null && !targetKind.isBlank()) {
            query.eq(MediaPrecheckEntity::getTargetKind, TargetKinds.normalize(targetKind));
        }
        if (targetId != null) {
            query.eq(MediaPrecheckEntity::getTargetId, targetId);
        }
        query.orderByDesc(MediaPrecheckEntity::getCreateTime)
                .orderByDesc(MediaPrecheckEntity::getId)
                .last("LIMIT " + Math.min(Math.max(limit, 1), 100));
        return precheckMapper.selectList(query).stream().map(e -> toReport(e, null)).toList();
    }

    private record AnalysisOutcome(
            boolean passed,
            long durationMs,
            Integer width,
            Integer height,
            BigDecimal fps,
            boolean hasVideo,
            boolean hasAudio,
            List<Segment> blackSegments,
            List<Segment> silenceSegments,
            List<Double> keyframesSec,
            Map<String, Object> subtitleAlignment,
            List<String> defectCodes, Double meanVolumeDb) {
    }

    public List<String> screen(Path file, long project, ModalityCheckPlan plan, boolean video) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        var defects = new ArrayList<String>();
        if (video) {
            defects.addAll(analyzeMediaFile(file, new PrecheckRequest(project, null, null, null, null, null,
                    plan.dialogue(), null, plan.required().contains("AUDIO"), null)).defectCodes());
        } else if (plan.required().contains("AUDIO")) {
            defects.add("MISSING_AUDIO_TRACK");
        }
        for (var check : compliance) {
            defects.addAll(check.violations(project, plan.dialogue()));
        }
        return defects;
    }

    private AnalysisOutcome analyzeMediaFile(Path file, PrecheckRequest req) throws IOException {
        JsonNode probe = runFfprobe(file);
        JsonNode videoStream = null;
        boolean hasAudio = false;
        double durationSec = parseDouble(probe.path("format").path("duration").asText(""), 0.0);

        for (JsonNode stream : probe.path("streams")) {
            String codecType = stream.path("codec_type").asText("");
            if ("video".equals(codecType) && stream.path("disposition").path("attached_pic").asInt(0) == 0) {
                if (videoStream == null) {
                    videoStream = stream;
                }
            } else if ("audio".equals(codecType)) {
                hasAudio = true;
            }
            double streamDuration = parseDouble(stream.path("duration").asText(""), 0.0);
            if (streamDuration > durationSec) {
                durationSec = streamDuration;
            }
        }

        boolean hasVideo = videoStream != null;
        Integer width = hasVideo ? videoStream.path("width").asInt(0) : null;
        Integer height = hasVideo ? videoStream.path("height").asInt(0) : null;
        BigDecimal fps = hasVideo ? parseFrameRate(videoStream.path("avg_frame_rate").asText(""),
                videoStream.path("r_frame_rate").asText("")) : null;
        long durationMs = Math.max(0L, Math.round(durationSec * 1000.0));

        List<String> defects = new ArrayList<>();
        if (!hasVideo) {
            defects.add("MISSING_VIDEO_TRACK");
        }
        if (durationMs <= 0) {
            defects.add("INVALID_DURATION");
        }
        if (hasVideo && (width == null || height == null || width < 64 || height < 64)) {
            defects.add("INVALID_RESOLUTION");
        }
        if (hasVideo && (fps == null || fps.compareTo(BigDecimal.ZERO) <= 0)) {
            defects.add("INVALID_FPS");
        }

        Double meanVolumeDb = null;
        List<Segment> blackSegments = List.of();
        List<Segment> silenceSegments = List.of();
        if (hasVideo && durationMs > 0) {
            String filterLog = runAnomalyDetection(file, hasAudio);
            blackSegments = parseBlackSegments(filterLog);
            if (hasAudio) {
                silenceSegments = parseSilenceSegments(filterLog, durationSec);
                var level = VOLUME.matcher(filterLog);
                if (level.find()) {
                    meanVolumeDb = Double.parseDouble(level.group(1));
                } else {
                    defects.add("LOUDNESS_UNAVAILABLE");
                }
            }
        }

        double totalBlackSec = blackSegments.stream().mapToDouble(Segment::durationSec).sum();
        if (durationSec > 0 && (totalBlackSec / durationSec >= 0.40 || totalBlackSec >= 1.5)) {
            defects.add("BLACK_SCREEN_DETECTED");
        }

        boolean audioExpected = req.expectAudio() || (req.expectedDialogue() != null && !req.expectedDialogue().isBlank());
        if (audioExpected && !hasAudio) {
            defects.add("MISSING_AUDIO_TRACK");
        } else if (audioExpected && hasAudio && durationSec > 0) {
            double totalSilenceSec = silenceSegments.stream().mapToDouble(Segment::durationSec).sum();
            if (totalSilenceSec / durationSec >= 0.85) {
                defects.add("SILENCE_ANOMALY");
            }
        }

        List<Double> keyframes = sampleKeyframes(durationSec);
        Map<String, Object> subtitleAlignment = evaluateDurationAndSubtitles(
                durationSec, req.expectedDurationSec(), req.expectedDialogue(), req.recognizedSubtitleText(), defects);

        if (transactionManager != null && req.expectedDialogue() != null && !req.expectedDialogue().isBlank()) {
            for (var check : compliance) {
                defects.addAll(check.violations(req.projectId(), req.expectedDialogue()));
            }
            var region = new BoundedSelfHealService.Region(0.05, 0.65, 0.9, 0.3);
            var readings = new ArrayList<SubtitleOcrVerifier.Reading>();
            var text = new StringBuilder();
            double confidence = 1;
            String previous = "";
            for (double ratio : List.of(0.2, 0.5, 0.8)) {
                var reading = ocr.read(file, Math.round(durationMs * ratio), region);
                readings.add(reading);
                for (var check : compliance) {
                    defects.addAll(check.violations(req.projectId(), reading.text()));
                }
                confidence = Math.min(confidence, reading.confidence());
                String current = DeliveryQuality.normalize(reading.text());
                if (!current.equals(previous)) {
                    text.append(current);
                }
                previous = current;
            }
            var speech = asr.transcribe(file, 0, durationMs);
            var quality = DeliveryQuality.dialogue(req.expectedDialogue(), speech,
                    new SubtitleOcrVerifier.Reading(text.toString(), confidence));
            subtitleAlignment.put("asrVerified", speech.isPresent());
            subtitleAlignment.put("quality", quality.name());
            if (quality == DeliveryQuality.HARD_RED_IDENTITY_OR_VOICE_MISMATCH) {
                defects.add("ASR_MISMATCH");
            }
            subtitleAlignment.put("ocrReadings", readings);
            subtitleAlignment.put("ocrConfidence", confidence);
            subtitleAlignment.put("ocrText", text.toString());
            if (quality == DeliveryQuality.HARD_RED_SUBTITLE_DEFECT) {
                defects.add("SUBTITLE_OCR_MISMATCH");
            }
        }
        boolean passed = defects.isEmpty() && !DeliveryQuality.QC_UNVERIFIED_DEGRADED.name()
                .equals(subtitleAlignment.get("quality"));
        return new AnalysisOutcome(passed, durationMs, width, height, fps, hasVideo, hasAudio,
                blackSegments, silenceSegments, keyframes, subtitleAlignment, defects, meanVolumeDb);
    }

    private PrecheckReport persistOutcome(PrecheckRequest req, String normalizedKind, AnalysisOutcome analysis) {
        if (transactionManager == null) {
            return saveInCurrentContext(req, normalizedKind, analysis);
        }
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return tx.execute(status -> saveInCurrentContext(req, normalizedKind, analysis));
    }

    private PrecheckReport saveInCurrentContext(PrecheckRequest req, String normalizedKind, AnalysisOutcome analysis) {
        LocalDateTime now = LocalDateTime.now();
        String status = analysis.passed() ? "PRECHECK_PASSED" : analysis.defectCodes().isEmpty()
                ? "QC_UNVERIFIED_DEGRADED" : "PRECHECK_FAILED";
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("passed", analysis.passed());
        summary.put("status", status);
        summary.put("durationMs", analysis.durationMs());
        summary.put("width", analysis.width());
        summary.put("height", analysis.height());
        summary.put("fps", analysis.fps());
        summary.put("hasVideo", analysis.hasVideo());
        summary.put("hasAudio", analysis.hasAudio());
        summary.put("meanVolumeDb", analysis.meanVolumeDb());
        summary.put("blackSegmentCount", analysis.blackSegments().size());
        summary.put("silenceSegmentCount", analysis.silenceSegments().size());
        summary.put("keyframesSec", analysis.keyframesSec());
        summary.put("subtitleAlignment", analysis.subtitleAlignment());
        summary.put("defectCodes", analysis.defectCodes());

        var missing = new ArrayList<String>();
        summary.put("quality", analysis.defectCodes().isEmpty()
                ? analysis.subtitleAlignment().getOrDefault("quality", "UNKNOWN")
                : DeliveryQuality.assess(analysis.defectCodes()).name());
        if ((analysis.hasAudio() || req.expectAudio()) && !Boolean.TRUE.equals(analysis.subtitleAlignment().get("asrVerified"))) {
            missing.add("TRANSCRIPTION");
        }
        if (req.expectedDialogue() != null && !req.expectedDialogue().isBlank()
                && (!(analysis.subtitleAlignment().get("ocrConfidence") instanceof Number c) || c.doubleValue() < DeliveryQuality.OCR_CONFIDENCE)) {
            missing.add("SUBTITLE_OCR");
        }
        var grade = new RecheckEvidence.Grade(missing, true);
        MediaPrecheckEntity entity = MediaPrecheckEntity.builder()
                .evidenceGrade(grade.name())
                .missingMandatoryChecksJson(json.write(missing))
                .projectId(req.projectId())
                .targetKind(normalizedKind)
                .targetId(req.targetId())
                .mediaResourceId(req.mediaResourceId())
                .mediaUrl(req.mediaUrl())
                .passed(analysis.passed() ? 1 : 0)
                .status(status)
                .durationMs(analysis.durationMs())
                .width(analysis.width())
                .height(analysis.height())
                .fps(analysis.fps())
                .hasVideo(analysis.hasVideo() ? 1 : 0)
                .hasAudio(analysis.hasAudio() ? 1 : 0)
                .blackSegmentsJson(json.write(analysis.blackSegments()))
                .silenceSegmentsJson(json.write(analysis.silenceSegments()))
                .keyframesJson(json.write(analysis.keyframesSec()))
                .subtitleAlignmentJson(json.write(analysis.subtitleAlignment()))
                .defectCodesJson(json.write(analysis.defectCodes()))
                .summaryJson(json.write(summary))
                .createTime(now)
                .build();
        precheckMapper.insert(entity);
        if (transactionManager != null) {
            history.append(req.projectId(), normalizedKind, req.targetId(), req.mediaResourceId(), -1, "PRECHECK",
                    "VIDEO_AUDIO", "L1_DETERMINISTIC", null, grade, analysis.passed(), summary);
        }

        String note = analysis.passed()
                ? "技术预检通过，已自动进入待人工审片队列"
                : "技术预检拦截：" + String.join(", ", analysis.defectCodes());
        TargetGovernanceService.GovernanceSnapshot gov = governanceService.recordPrecheckOutcome(
                req.projectId(), normalizedKind, req.targetId(), analysis.passed(), analysis.defectCodes(), note);
        if (TargetGovernanceState.parse(gov.state()).isProtected()) {
            return toReport(entity, gov.state());
        }

        reviewEventMapper.insert(TargetReviewEventEntity.builder()
                .projectId(req.projectId())
                .targetKind(normalizedKind)
                .targetId(req.targetId())
                .revisionNo(gov.revisionCount())
                .decision(analysis.passed() ? "IN_REVIEW" : "PRECHECK_FAILED")
                .defectTagsJson(json.write(analysis.defectCodes()))
                .note(note)
                .mediaUrl(req.mediaUrl())
                .precheckId(entity.getId())
                .actorId(req.actorId())
                .createTime(now)
                .build());

        if (!analysis.passed() && gov.consecutiveReworks() > REWORK_ESCALATION_THRESHOLD) {
            upsertReworkEscalation(req.projectId(), normalizedKind, req.targetId(), gov.consecutiveReworks(),
                    analysis.defectCodes(), req.actorId());
        }

        return toReport(entity, gov.state());
    }

    private void upsertReworkEscalation(Long projectId, String targetKind, Long targetId, int reworks,
                                        List<String> defectCodes, Long actorId) {
        DecisionInboxEntity existing = decisionMapper.selectOne(
                Wrappers.<DecisionInboxEntity>lambdaQuery()
                        .eq(DecisionInboxEntity::getProjectId, projectId)
                        .eq(DecisionInboxEntity::getCategory, "REWORK_LIMIT")
                        .eq(DecisionInboxEntity::getTargetKind, targetKind)
                        .eq(DecisionInboxEntity::getTargetId, targetId)
                        .eq(DecisionInboxEntity::getStatus, "PENDING")
                        .last("LIMIT 1"));
        String evidence = json.write(Map.of(
                "consecutiveReworks", reworks,
                "defectCodes", defectCodes,
                "targetKind", targetKind,
                "targetId", String.valueOf(targetId)));
        String summary = targetKind + " #" + targetId + " 连续返修已达 " + reworks + " 次（阈值 "
                + REWORK_ESCALATION_THRESHOLD + " 次），需人类监督裁决。";
        LocalDateTime now = LocalDateTime.now();
        if (existing != null) {
            existing.setSummary(summary);
            existing.setEvidenceJson(evidence);
            existing.setVersion((existing.getVersion() == null ? 0 : existing.getVersion()) + 1);
            existing.setUpdateTime(now);
            dependencies.bind(existing, List.of(targetId));
            decisionMapper.updateById(existing);
            return;
        }
        var pending = DecisionInboxEntity.builder()
                .projectId(projectId)
                .decisionType("EXCEPTION_ESCALATION")
                .category("REWORK_LIMIT")
                .title("连续返修超限升级：" + targetKind + " #" + targetId)
                .summary(summary)
                .status("PENDING")
                .targetKind(targetKind)
                .targetId(targetId)
                .evidenceJson(evidence)
                .requestedBy(actorId)
                .requesterRole("MEDIA_PRECHECK")
                .version(0)
                .createTime(now)
                .updateTime(now)
                .build();
        dependencies.bind(pending, List.of(targetId));
        decisionMapper.insert(pending);
    }

    private Map<String, Object> evaluateDurationAndSubtitles(double actualSec, Double expectedDurationSec,
                                                             String expectedDialogue, String recognizedSubtitle,
                                                             List<String> defects) {
        Map<String, Object> alignment = new LinkedHashMap<>();
        alignment.put("actualDurationSec", Math.round(actualSec * 100.0) / 100.0);
        if (expectedDurationSec != null && expectedDurationSec > 0) {
            double deltaSec = Math.abs(actualSec - expectedDurationSec);
            double ratio = deltaSec / expectedDurationSec;
            alignment.put("expectedDurationSec", expectedDurationSec);
            alignment.put("durationDeltaSec", Math.round(deltaSec * 100.0) / 100.0);
            alignment.put("durationAligned", ratio <= 0.35 || deltaSec <= 2.0);
            if (ratio > 0.35 && deltaSec > 2.0) {
                defects.add("DURATION_MISMATCH");
            }
        }
        if (expectedDialogue != null && !expectedDialogue.isBlank()) {
            alignment.put("expectedDialogue", expectedDialogue.trim());
            if (recognizedSubtitle != null) {
                String normalizedExpected = normalizeText(expectedDialogue);
                String normalizedActual = normalizeText(recognizedSubtitle);
                double similarity = characterOverlap(normalizedExpected, normalizedActual);
                alignment.put("recognizedSubtitle", recognizedSubtitle.trim());
                alignment.put("subtitleOverlap", Math.round(similarity * 1000.0) / 1000.0);
                boolean aligned = similarity >= 0.6;
                alignment.put("subtitleAligned", aligned);
                if (!aligned) {
                    defects.add("SUBTITLE_ALIGNMENT_ERROR");
                }
            } else {
                alignment.put("subtitleAligned", true);
            }
        }
        return alignment;
    }

    private JsonNode runFfprobe(Path file) throws IOException {
        Path output = Files.createTempFile("afv-precheck-probe-", ".json");
        Process process = null;
        try {
            ProcessBuilder pb = new ProcessBuilder(
                    ffprobePath, "-v", "error", "-show_format", "-show_streams", "-of", "json",
                    file.toAbsolutePath().toString());
            pb.redirectOutput(output.toFile());
            pb.redirectError(ProcessBuilder.Redirect.DISCARD);
            process = pb.start();
            process.getOutputStream().close();
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                throw new IOException("ffprobe 预检超时");
            }
            if (process.exitValue() != 0) {
                throw new IOException("ffprobe 无法解析媒体流");
            }
            return mapper.readTree(Files.readString(output));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("ffprobe 预检被中断", interrupted);
        } finally {
            destroyQuietly(process);
            Files.deleteIfExists(output);
        }
    }

    private String runAnomalyDetection(Path file, boolean hasAudio) throws IOException {
        Path errLog = Files.createTempFile("afv-precheck-detect-", ".log");
        Process process = null;
        try {
            List<String> cmd = new ArrayList<>();
            cmd.add(ffmpegPath);
            cmd.add("-hide_banner");
            cmd.add("-nostdin");
            cmd.add("-i");
            cmd.add(file.toAbsolutePath().toString());
            cmd.add("-vf");
            cmd.add("blackdetect=d=0.4:pix_th=0.10");
            if (hasAudio) {
                cmd.add("-af");
                cmd.add("silencedetect=n=-50dB:d=0.6,volumedetect");
            }
            cmd.add("-f");
            cmd.add("null");
            cmd.add("-");
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
            pb.redirectError(errLog.toFile());
            process = pb.start();
            process.getOutputStream().close();
            if (!process.waitFor(45, TimeUnit.SECONDS)) {
                throw new IOException("ffmpeg 画面/音频异常预检超时");
            }
            if (process.exitValue() != 0) {
                throw new IOException("音画流解码异常");
            }
            return Files.readString(errLog);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("ffmpeg 异常预检被中断", interrupted);
        } finally {
            destroyQuietly(process);
            Files.deleteIfExists(errLog);
        }
    }

    private List<Segment> parseBlackSegments(String log) {
        List<Segment> segments = new ArrayList<>();
        Matcher matcher = BLACK_DETECT.matcher(log);
        while (matcher.find()) {
            double start = parseDouble(matcher.group(1), 0.0);
            double end = parseDouble(matcher.group(2), start);
            double dur = parseDouble(matcher.group(3), Math.max(0.0, end - start));
            segments.add(new Segment(round2(start), round2(end), round2(dur)));
        }
        return segments;
    }

    private List<Segment> parseSilenceSegments(String log, double totalDurationSec) {
        List<Segment> segments = new ArrayList<>();
        Double openStart = null;
        for (String line : log.split("\\R")) {
            Matcher startMatcher = SILENCE_START.matcher(line);
            if (startMatcher.find()) {
                openStart = parseDouble(startMatcher.group(1), 0.0);
                continue;
            }
            Matcher endMatcher = SILENCE_END.matcher(line);
            if (endMatcher.find()) {
                double end = parseDouble(endMatcher.group(1), 0.0);
                double dur = parseDouble(endMatcher.group(2), 0.0);
                double start = openStart != null ? openStart : Math.max(0.0, end - dur);
                segments.add(new Segment(round2(start), round2(end), round2(dur)));
                openStart = null;
            }
        }
        if (openStart != null && totalDurationSec > openStart) {
            segments.add(new Segment(round2(openStart), round2(totalDurationSec), round2(totalDurationSec - openStart)));
        }
        return segments;
    }

    private List<Double> sampleKeyframes(double durationSec) {
        if (durationSec <= 0) {
            return List.of();
        }
        return List.of(
                round2(durationSec * 0.1),
                round2(durationSec * 0.5),
                round2(durationSec * 0.9));
    }

    private BigDecimal parseFrameRate(String avgRate, String rRate) {
        String raw = (avgRate != null && !avgRate.isBlank() && !"0/0".equals(avgRate)) ? avgRate : rRate;
        if (raw == null || raw.isBlank() || "0/0".equals(raw)) {
            return null;
        }
        if (raw.contains("/")) {
            String[] parts = raw.split("/", 2);
            double num = parseDouble(parts[0], 0.0);
            double den = parseDouble(parts[1], 0.0);
            if (den <= 0 || num <= 0) {
                return null;
            }
            return BigDecimal.valueOf(num / den).setScale(3, RoundingMode.HALF_UP);
        }
        double val = parseDouble(raw, 0.0);
        return val > 0 ? BigDecimal.valueOf(val).setScale(3, RoundingMode.HALF_UP) : null;
    }

    private double parseDouble(String raw, double fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            double val = Double.parseDouble(raw.trim());
            return Double.isFinite(val) ? val : fallback;
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private String normalizeText(String text) {
        return text.replaceAll("[\\s\\p{P}]", "").toLowerCase();
    }

    private double characterOverlap(String expected, String actual) {
        if (expected.isEmpty()) {
            return 1.0;
        }
        if (actual.isEmpty()) {
            return 0.0;
        }
        int matched = 0;
        for (int i = 0; i < expected.length(); i++) {
            if (actual.indexOf(expected.charAt(i)) >= 0) {
                matched++;
            }
        }
        return (double) matched / expected.length();
    }

    private void destroyQuietly(Process process) {
        if (process != null && process.isAlive()) {
            process.destroyForcibly();
            try {
                process.waitFor(5, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private PrecheckReport toReport(MediaPrecheckEntity entity, String govState) {
        List<Segment> blacks = entity.getBlackSegmentsJson() == null ? List.of()
                : json.read(entity.getBlackSegmentsJson(), new TypeReference<>() {
                });
        List<Segment> silences = entity.getSilenceSegmentsJson() == null ? List.of()
                : json.read(entity.getSilenceSegmentsJson(), new TypeReference<>() {
                });
        List<Double> keyframes = entity.getKeyframesJson() == null ? List.of()
                : json.read(entity.getKeyframesJson(), new TypeReference<>() {
                });
        Map<String, Object> subtitle = entity.getSubtitleAlignmentJson() == null ? Map.of()
                : json.read(entity.getSubtitleAlignmentJson(), new TypeReference<>() {
                });
        List<String> defects = entity.getDefectCodesJson() == null ? List.of()
                : json.read(entity.getDefectCodesJson(), new TypeReference<>() {
                });
        return new PrecheckReport(
                entity.getEvidenceGrade(), entity.getMissingMandatoryChecksJson(),
                entity.getId(),
                entity.getProjectId(),
                entity.getTargetKind(),
                entity.getTargetId(),
                entity.getMediaResourceId(),
                entity.getMediaUrl(),
                entity.getPassed() != null && entity.getPassed() == 1,
                entity.getStatus(),
                entity.getDurationMs(),
                entity.getWidth(),
                entity.getHeight(),
                entity.getFps(),
                entity.getHasVideo() != null && entity.getHasVideo() == 1,
                entity.getHasAudio() != null && entity.getHasAudio() == 1,
                blacks,
                silences,
                keyframes,
                subtitle,
                defects,
                govState,
                entity.getCreateTime());
    }
}

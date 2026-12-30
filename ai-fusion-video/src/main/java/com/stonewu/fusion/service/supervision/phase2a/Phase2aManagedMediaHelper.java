package com.stonewu.fusion.service.supervision.phase2a;

import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.supervision.ArtifactPurpose;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.repository.media.MediaResourceRepository;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.MediaContentReader;
import com.stonewu.fusion.service.media.MediaIntakeService;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.media.model.MediaResource;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.service.supervision.SupervisionException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Phase 2A 托管媒体安全边界与 FFmpeg/FFprobe 通用执行助手。
 * 严格禁止接收或读取外部宿主机任意路径，所有读取均校验 mediaResourceId 归属当前 projectId，
 * 且全部文件与媒体 I/O 均在数据库事务外执行。
 */
@Component
public class Phase2aManagedMediaHelper {
    private static final Pattern UUID_PATTERN = Pattern.compile(
            "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$");
    private static final long MAX_MEDIA_BYTES = 512L * 1024 * 1024;

    private final MediaResourceRepository mediaResources;
    private final MediaContentReader mediaContentReader;
    private final MediaIntakeService mediaIntakeService;
    private final ObjectMapper objectMapper;
    private final String ffmpegPath;
    private final String ffprobePath;

    @Autowired
    public Phase2aManagedMediaHelper(
            ObjectProvider<MediaResourceRepository> mediaResourcesProvider,
            ObjectProvider<MediaContentReader> mediaContentReaderProvider,
            ObjectProvider<MediaIntakeService> mediaIntakeServiceProvider,
            ObjectMapper objectMapper,
            @Value("${video.compose.ffmpeg-path:ffmpeg}") String ffmpegPath,
            @Value("${video.compose.ffprobe-path:ffprobe}") String ffprobePath) {
        this.mediaResources = mediaResourcesProvider == null ? null : mediaResourcesProvider.getIfAvailable();
        this.mediaContentReader = mediaContentReaderProvider == null ? null : mediaContentReaderProvider.getIfAvailable();
        this.mediaIntakeService = mediaIntakeServiceProvider == null ? null : mediaIntakeServiceProvider.getIfAvailable();
        this.objectMapper = objectMapper;
        this.ffmpegPath = ffmpegPath;
        this.ffprobePath = ffprobePath;
    }

    public Phase2aManagedMediaHelper(
            MediaResourceRepository mediaResources,
            MediaContentReader mediaContentReader,
            MediaIntakeService mediaIntakeService,
            ObjectMapper objectMapper,
            String ffmpegPath,
            String ffprobePath) {
        this.mediaResources = mediaResources;
        this.mediaContentReader = mediaContentReader;
        this.mediaIntakeService = mediaIntakeService;
        this.objectMapper = objectMapper;
        this.ffmpegPath = ffmpegPath;
        this.ffprobePath = ffprobePath;
    }

    public record ProbeSummary(
            double durationSec,
            Integer width,
            Integer height,
            boolean hasVideo,
            boolean hasAudio,
            Integer sampleRate,
            Integer channels) {
    }

    public String getFfmpegPath() {
        return ffmpegPath;
    }

    public String getFfprobePath() {
        return ffprobePath;
    }

    public static String shotVideoReference(StoryboardItem shot) {
        String generated = shot.getGeneratedVideoUrl();
        return generated == null || generated.isBlank() ? shot.getVideoUrl() : generated;
    }

    /**
     * 解析并严格校验单个托管媒体归属于当前项目；任何宿主机路径或跨项目媒体一律拦截。
     */
    public String normalizeAndVerifyProjectMedia(Long projectId, String rawMediaRef) {
        if (projectId == null || projectId <= 0) {
            throw SupervisionException.invalid("项目编号无效");
        }
        String mediaId = extractManagedMediaId(rawMediaRef);
        if (mediaResources != null) {
            var row = mediaResources.get(mediaId, false);
            if (!Objects.equals(row.resource().projectId(), projectId)) {
                throw new SupervisionException(403, "ACCESS_DENIED",
                        "托管媒体不属于当前项目，禁止跨项目访问",
                        Map.of("mediaResourceId", mediaId, "projectId", String.valueOf(projectId)));
            }
        }
        return mediaId;
    }

    public String extractManagedMediaId(String rawMediaRef) {
        if (rawMediaRef == null || rawMediaRef.isBlank()) {
            throw SupervisionException.invalid("托管媒体编号不能为空");
        }
        String trimmed = rawMediaRef.trim();
        if (trimmed.contains("/") && !MediaReference.managed(trimmed)) {
            throw SupervisionException.invalid("禁止使用宿主机路径或非托管媒体地址，仅允许托管 mediaResourceId 或 media:// 引用");
        }
        String candidate = MediaReference.managed(trimmed) ? MediaReference.id(trimmed) : trimmed;
        if (candidate == null || !UUID_PATTERN.matcher(candidate).matches()) {
            throw SupervisionException.invalid("托管媒体编号格式无效: " + rawMediaRef);
        }
        return candidate;
    }

    public List<String> verifyProjectMediaList(Long projectId, List<String> rawRefs) {
        if (rawRefs == null || rawRefs.isEmpty()) {
            return List.of();
        }
        Set<String> verified = new LinkedHashSet<>();
        for (String raw : rawRefs) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            verified.add(normalizeAndVerifyProjectMedia(projectId, raw));
        }
        return new ArrayList<>(verified);
    }

    public Path copyManagedMediaToTemp(Long projectId, String rawMediaRef, CanvasActor actor,
                                       String prefix, String suffix) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        if (actor == null) {
            throw SupervisionException.invalid("缺少执行身份，无法读取托管媒体");
        }
        if (mediaContentReader == null) {
            throw SupervisionException.invalid("媒体读取组件未就绪");
        }
        String mediaId = normalizeAndVerifyProjectMedia(projectId, rawMediaRef);
        Path tempFile = Files.createTempFile(prefix, suffix);
        try {
            mediaContentReader.copy(mediaId, actor, tempFile, MAX_MEDIA_BYTES);
            return tempFile;
        } catch (IOException | RuntimeException ex) {
            deleteQuietly(tempFile);
            throw ex;
        }
    }

    public MediaResource ingestGuide(Long project, Path file, String name, String mime, String prefix,
                                    CanvasActor actor, ArtifactPurpose purpose, MediaKind kind) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        try (var input = Files.newInputStream(file)) {
            return mediaIntakeService.artifact(input, name, mime, prefix + "-" + UUID.randomUUID(),
                    project, ResourceCommandContext.user(actor, null), purpose, kind);
        }
    }

    public MediaResource ingestArtifact(Long projectId, Path file, String filename, String declaredMime,
                                        String requestPrefix, CanvasActor actor) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        if (actor == null) {
            throw SupervisionException.invalid("缺少执行身份，无法入库派生媒体");
        }
        if (mediaIntakeService == null) {
            throw SupervisionException.invalid("媒体入库组件未就绪");
        }
        String requestId = requestPrefix + "-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        return mediaIntakeService.result(
                file, filename, declaredMime, requestId, projectId, ResourceCommandContext.user(actor, null));
    }

    public ProbeSummary probeFile(Path file) throws IOException {
        return probe(file, 0);
    }

    public ProbeSummary probeMaster(Path file, int frames) throws IOException {
        return probe(file, frames);
    }

    private ProbeSummary probe(Path file, int frames) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        Path outFile = Files.createTempFile("afv-p2a-probe-", ".json");
        Process process = null;
        try {
            var command = new ArrayList<>(List.of(ffprobePath, "-v", "error", "-show_format", "-show_streams", "-of", "json"));
            if (frames > 0) {
                command.add("-count_frames");
            }
            command.add(file.toAbsolutePath().toString());
            ProcessBuilder pb = new ProcessBuilder(command);
            pb.redirectOutput(outFile.toFile());
            pb.redirectError(ProcessBuilder.Redirect.DISCARD);
            process = pb.start();
            process.getOutputStream().close();
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                throw new IOException("ffprobe 探测超时");
            }
            if (process.exitValue() != 0) {
                throw new IOException("ffprobe 解析媒体失败，exitCode=" + process.exitValue());
            }
            JsonNode root = objectMapper.readTree(Files.readString(outFile));
            double durationSec = parseDouble(root.path("format").path("duration").asText(""), 0.0);
            Integer width = null;
            Integer height = null;
            boolean hasVideo = false;
            boolean hasAudio = false;
            Integer sampleRate = null;
            Integer channels = null;
            for (JsonNode stream : root.path("streams")) {
                String type = stream.path("codec_type").asText("");
                double streamDur = parseDouble(stream.path("duration").asText(""), 0.0);
                if (streamDur > durationSec) {
                    durationSec = streamDur;
                }
                if ("video".equals(type) && stream.path("disposition").path("attached_pic").asInt(0) == 0) {
                    if (!hasVideo) {
                        if (frames > 0 && (stream.path("nb_read_frames").asInt() != frames
                                || !"24/1".equals(stream.path("avg_frame_rate").asText())
                                || Math.abs(streamDur - frames / 24.0) > 0.001)) {
                            throw new IOException("母版帧率或解码帧数不匹配，期望 " + frames + "，实测 "
                                    + stream.path("nb_read_frames") + "，帧率 " + stream.path("avg_frame_rate"));
                        }
                        hasVideo = true;
                        width = stream.path("width").asInt(0);
                        height = stream.path("height").asInt(0);
                    }
                } else if ("audio".equals(type)) {
                    if (!hasAudio) {
                        hasAudio = true;
                        int sr = stream.path("sample_rate").asInt(0);
                        int ch = stream.path("channels").asInt(0);
                        sampleRate = sr > 0 ? sr : null;
                        channels = ch > 0 ? ch : null;
                    }
                }
            }
            return new ProbeSummary(
                    Math.max(0.0, round3(durationSec)),
                    width,
                    height,
                    hasVideo,
                    hasAudio,
                    sampleRate,
                    channels);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("ffprobe 探测被中断", interrupted);
        } finally {
            destroyQuietly(process);
            deleteQuietly(outFile);
        }
    }

    public void runFfmpeg(List<String> args, int timeoutSeconds) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        List<String> cmd = new ArrayList<>();
        cmd.add(ffmpegPath);
        cmd.add("-hide_banner");
        cmd.add("-nostdin");
        cmd.add("-y");
        cmd.addAll(args);
        Path errLog = Files.createTempFile("afv-p2a-ffmpeg-", ".log");
        Process process = null;
        try {
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
            pb.redirectError(errLog.toFile());
            process = pb.start();
            process.getOutputStream().close();
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                throw new IOException("ffmpeg 执行超时（>" + timeoutSeconds + "s）");
            }
            if (process.exitValue() != 0) {
                String tail = Files.exists(errLog) ? Files.readString(errLog) : "";
                if (tail.length() > 600) {
                    tail = tail.substring(tail.length() - 600);
                }
                throw new IOException("ffmpeg 执行失败 exitCode=" + process.exitValue() + ": " + tail.trim());
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("ffmpeg 执行被中断", interrupted);
        } finally {
            destroyQuietly(process);
            deleteQuietly(errLog);
        }
    }

    public void deleteQuietly(Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // 临时文件清理失败不影响主流程
        }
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

    private double parseDouble(String raw, double defaultValue) {
        if (raw == null || raw.isBlank()) {
            return defaultValue;
        }
        try {
            double val = Double.parseDouble(raw.trim());
            return Double.isFinite(val) ? val : defaultValue;
        } catch (NumberFormatException ignored) {
            return defaultValue;
        }
    }

    private double round3(double value) {
        return Math.round(value * 1000.0) / 1000.0;
    }
}

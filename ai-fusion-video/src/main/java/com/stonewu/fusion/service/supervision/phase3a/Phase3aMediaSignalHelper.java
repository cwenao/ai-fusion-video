package com.stonewu.fusion.service.supervision.phase3a;

import com.stonewu.fusion.service.supervision.BoundedSelfHealService.Region;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Polygon;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Arc2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Phase 3A 事务外媒体信号分析与 Java2D 可视化渲染组件。
 * 严格约束：
 * 1. 所有 FFmpeg/FFprobe 均使用 {@link ProcessBuilder} 参数数组，绝不拼接 shell 或 drawtext 用户文本；
 * 2. 所有导图与漫剧动态字幕卡片均使用 Java2D {@link Graphics2D} 绘制为 PNG 后通过 overlay 合成；
 * 3. 所有外部进程与文件 I/O 入口显式调用 {@link MediaIoBoundary#requireOutsideTransaction()}。
 */
@Component
public class Phase3aMediaSignalHelper {
    private static final int PCM_SAMPLE_RATE = 16000;
    private static final int SAMPLES_PER_BIN = 1600; // 100ms
    private static final int VIDEO_ANALYSIS_W = 160;
    private static final int VIDEO_ANALYSIS_H = 90;
    private static final Pattern EBUR128_INTEGRATED = Pattern.compile(
            "I:\\s*(-?\\d+(?:\\.\\d+)?)\\s*LUFS");
    private static final Pattern EBUR128_TRUE_PEAK = Pattern.compile(
            "(?:Peak|True peak):\\s*(-?\\d+(?:\\.\\d+)?)\\s*dBFS", Pattern.CASE_INSENSITIVE);
    private final Phase2aManagedMediaHelper mediaHelper;

    public Phase3aMediaSignalHelper(Phase2aManagedMediaHelper mediaHelper) {
        this.mediaHelper = mediaHelper;
    }

    public record AudioEnvelope(
            List<Double> bins,
            int speechStartMs,
            int speechEndMs,
            int activeBinCount,
            double peakRms,
            int totalDurationMs) {
    }

    public record VideoMotionEnvelope(
            List<Double> bins,
            double meanMotion,
            double peakMotion) {
    }

    public record LoudnessMeasurement(
            double integratedLufs,
            double truePeakDb) {
    }

    public record StageGuideActor(
            Long assetId,
            String label,
            double x,
            double z,
            double facingDeg,
            double screenX,
            String screenSlot,
            String viewAngle,
            String depthRole,
            String heldPropHand,
            String propScreenSide,
            BufferedImage thumbnail) {
    }

    public record StageGuideSpec(
            double stageWidthM,
            double stageDepthM,
            double camX,
            double camZ,
            double lookAtX,
            double lookAtZ,
            double fovDeg,
            Double suggestedCamX,
            Double suggestedCamZ,
            Long axisAAssetId,
            Long axisBAssetId,
            boolean geometricPassed,
            List<StageGuideActor> actors,
            BufferedImage firstKeyframe,
            BufferedImage lastKeyframe,
            String shotHeader,
            String handednessClause) {
    }

    public AudioEnvelope analyzeAudioRmsEnvelope(Path audioFile) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        Path pcmFile = Files.createTempFile("afv-p3a-pcm-", ".s16le");
        try {
            mediaHelper.runFfmpeg(List.of(
                    "-i", audioFile.toAbsolutePath().toString(),
                    "-vn", "-ac", "1", "-ar", String.valueOf(PCM_SAMPLE_RATE),
                    "-f", "s16le", pcmFile.toAbsolutePath().toString()), 45);
            byte[] raw = Files.readAllBytes(pcmFile);
            return computeAudioEnvelopeFromPcm16le(raw);
        } finally {
            mediaHelper.deleteQuietly(pcmFile);
        }
    }

    public AudioEnvelope computeAudioEnvelopeFromPcm16le(byte[] pcmBytes) {
        int sampleCount = pcmBytes.length / 2;
        if (sampleCount == 0) {
            return new AudioEnvelope(List.of(), 0, 0, 0, 0.0, 0);
        }
        ByteBuffer buffer = ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN);
        List<Double> bins = new ArrayList<>();
        double peak = 0.0;
        for (int start = 0; start < sampleCount; start += SAMPLES_PER_BIN) {
            int end = Math.min(sampleCount, start + SAMPLES_PER_BIN);
            int count = end - start;
            double sumSq = 0.0;
            for (int i = start; i < end; i++) {
                double norm = buffer.getShort(i * 2) / 32768.0;
                sumSq += norm * norm;
            }
            double rms = Math.sqrt(sumSq / count);
            double rounded = round4(rms);
            bins.add(rounded);
            if (rounded > peak) {
                peak = rounded;
            }
        }
        double threshold = Math.max(0.015, peak * 0.12);
        int firstActive = -1;
        int lastActive = -1;
        int activeCount = 0;
        for (int i = 0; i < bins.size(); i++) {
            if (bins.get(i) >= threshold) {
                activeCount++;
                if (firstActive < 0) {
                    firstActive = i;
                }
                lastActive = i;
            }
        }
        int totalMs = (int) Math.round(sampleCount * 1000.0 / PCM_SAMPLE_RATE);
        int speechStartMs = firstActive < 0 ? 0 : firstActive * 100;
        int speechEndMs = lastActive < 0 ? 0 : Math.min(totalMs, (lastActive + 1) * 100);
        return new AudioEnvelope(bins, speechStartMs, speechEndMs, activeCount, round4(peak), totalMs);
    }

    public VideoMotionEnvelope analyzeLowerFaceMotionEnvelope(Path videoFile) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        Path rawFile = Files.createTempFile("afv-p3a-gray-", ".raw");
        try {
            String vf = String.format(Locale.ROOT, "fps=10,scale=%d:%d,format=gray",
                    VIDEO_ANALYSIS_W, VIDEO_ANALYSIS_H);
            mediaHelper.runFfmpeg(List.of(
                    "-i", videoFile.toAbsolutePath().toString(),
                    "-an", "-vf", vf,
                    "-f", "rawvideo", rawFile.toAbsolutePath().toString()), 60);
            byte[] raw = Files.readAllBytes(rawFile);
            return computeLowerFaceMotionFromGrayFrames(raw, VIDEO_ANALYSIS_W, VIDEO_ANALYSIS_H);
        } finally {
            mediaHelper.deleteQuietly(rawFile);
        }
    }

    public VideoMotionEnvelope computeLowerFaceMotionFromGrayFrames(byte[] raw, int width, int height) {
        int frameSize = width * height;
        int frameCount = frameSize == 0 ? 0 : raw.length / frameSize;
        if (frameCount < 2) {
            return new VideoMotionEnvelope(List.of(), 0.0, 0.0);
        }
        int x0 = (int) Math.floor(width * 0.35);
        int x1 = (int) Math.ceil(width * 0.65);
        int y0 = (int) Math.floor(height * 0.50);
        int y1 = (int) Math.ceil(height * 0.85);
        int roiPixels = Math.max(1, (x1 - x0) * (y1 - y0));
        List<Double> bins = new ArrayList<>();
        double sum = 0.0;
        double peak = 0.0;
        for (int f = 1; f < frameCount; f++) {
            int prevBase = (f - 1) * frameSize;
            int currBase = f * frameSize;
            double diffSum = 0.0;
            for (int y = y0; y < y1; y++) {
                int rowOffset = y * width;
                for (int x = x0; x < x1; x++) {
                    int p = raw[prevBase + rowOffset + x] & 0xFF;
                    int c = raw[currBase + rowOffset + x] & 0xFF;
                    diffSum += Math.abs(c - p) / 255.0;
                }
            }
            double motion = round4(diffSum / roiPixels);
            bins.add(motion);
            sum += motion;
            if (motion > peak) {
                peak = motion;
            }
        }
        return new VideoMotionEnvelope(bins, round4(sum / bins.size()), round4(peak));
    }

    public double computePearsonCorrelation(List<Double> a, List<Double> b) {
        int n = Math.min(a.size(), b.size());
        if (n < 2) {
            return 0.0;
        }
        double meanA = 0.0;
        double meanB = 0.0;
        for (int i = 0; i < n; i++) {
            meanA += a.get(i);
            meanB += b.get(i);
        }
        meanA /= n;
        meanB /= n;
        double cov = 0.0;
        double varA = 0.0;
        double varB = 0.0;
        for (int i = 0; i < n; i++) {
            double da = a.get(i) - meanA;
            double db = b.get(i) - meanB;
            cov += da * db;
            varA += da * da;
            varB += db * db;
        }
        double denom = Math.sqrt(varA * varB);
        if (denom < 1e-9) {
            return 0.0;
        }
        return Math.max(-1.0, Math.min(1.0, cov / denom));
    }

    public double computeActiveOverlap(List<Double> audioBins, List<Double> motionBins,
                                       double audioThreshold, double motionThreshold) {
        int n = Math.min(audioBins.size(), motionBins.size());
        if (n == 0) {
            return 0.0;
        }
        int hits = 0;
        int union = 0;
        for (int i = 0; i < n; i++) {
            boolean aOn = audioBins.get(i) >= audioThreshold;
            boolean mOn = motionBins.get(i) >= motionThreshold;
            if (aOn || mOn) {
                union++;
                if (aOn && mOn) {
                    hits++;
                }
            }
        }
        if (union == 0) {
            return 1.0;
        }
        return (double) hits / union;
    }

    public void synthesizeSoundscapeCueWav(String preset, double durationSec, Path outWav) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        double dur = Math.max(0.4, Math.min(60.0, durationSec));
        String normalized = preset == null ? "BGM_WARM_PAD" : preset.trim().toUpperCase(Locale.ROOT);
        String sourceFilter = switch (normalized) {
            case "BGM_TENSE_PULSE" -> String.format(Locale.ROOT,
                    "aevalsrc=0.18*sin(2*PI*110*t)+0.12*sin(2*PI*164.81*t)*abs(sin(2*PI*2*t))+0.08*sin(2*PI*220*t):s=48000:d=%.3f",
                    dur);
            case "SFX_IMPACT_HIT" -> String.format(Locale.ROOT,
                    "aevalsrc=0.65*sin(2*PI*(140*exp(-6*t)+42)*t)*exp(-4.5*t):s=48000:d=%.3f",
                    dur);
            case "SFX_WHOOSH_SWISH" -> String.format(Locale.ROOT,
                    "anoisesrc=c=pink:r=48000:d=%.3f:a=0.45,bandpass=f=900:width_type=h:w=1200,afade=t=in:st=0:d=%.3f,afade=t=out:st=%.3f:d=%.3f",
                    dur, Math.min(0.25, dur * 0.35), Math.max(0.0, dur * 0.55), Math.min(0.35, dur * 0.45));
            case "AMBIENCE_RAIN_ROOM" -> String.format(Locale.ROOT,
                    "anoisesrc=c=brown:r=48000:d=%.3f:a=0.14,lowpass=f=1800",
                    dur);
            case "BGM_WARM_PAD" -> String.format(Locale.ROOT,
                    "aevalsrc=0.16*sin(2*PI*220*t)+0.12*sin(2*PI*277.18*t)+0.10*sin(2*PI*329.63*t):s=48000:d=%.3f",
                    dur);
            default -> throw SupervisionException.invalid("不支持的声景合成预设: " + preset);
        };
        mediaHelper.runFfmpeg(List.of(
                "-f", "lavfi", "-i", sourceFilter,
                "-ac", "2", "-ar", "48000", "-c:a", "pcm_s16le",
                outWav.toAbsolutePath().toString()), 45);
    }

    public LoudnessMeasurement measureLoudnessEbur128(Path mediaFile) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        Path errLog = Files.createTempFile("afv-p3a-ebur128-", ".log");
        Process process = null;
        try {
            List<String> cmd = List.of(
                    mediaHelper.getFfmpegPath(),
                    "-hide_banner", "-nostdin",
                    "-i", mediaFile.toAbsolutePath().toString(),
                    "-af", "ebur128=peak=true",
                    "-f", "null", "-");
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
            pb.redirectError(errLog.toFile());
            process = pb.start();
            process.getOutputStream().close();
            if (!process.waitFor(60, TimeUnit.SECONDS)) {
                throw new IOException("ffmpeg ebur128 响度测量超时");
            }
            if (process.exitValue() != 0) {
                throw new IOException("母版音轨解码失败");
            }
            String log = Files.readString(errLog);
            return parseEbur128Output(log);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("ffmpeg ebur128 测量被中断", interrupted);
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
            }
            mediaHelper.deleteQuietly(errLog);
        }
    }

    public LoudnessMeasurement parseEbur128Output(String log) {
        int index = log == null ? -1 : log.lastIndexOf("Summary:");
        if (index < 0) {
            throw new IllegalArgumentException("缺少响度测量摘要");
        }
        String summary = log.substring(index);
        Matcher integrated = EBUR128_INTEGRATED.matcher(summary);
        Matcher peak = EBUR128_TRUE_PEAK.matcher(summary);
        if (!integrated.find() || !peak.find()) {
            throw new IllegalArgumentException("缺少有效综合响度或真峰值");
        }
        return new LoudnessMeasurement(Double.parseDouble(integrated.group(1)), Double.parseDouble(peak.group(1)));
    }

    public void renderStageGuideDualPng(StageGuideSpec spec, Path outPng) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        int width = 1280;
        int height = 720;
        BufferedImage canvas = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = canvas.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setColor(new Color(14, 18, 28));
            g.fillRect(0, 0, width, height);

            // 左侧：2.5D 舞台俯视网格与 180° 轴线 / 视锥
            int leftX = 32;
            int topY = 64;
            int mapSize = 576;
            g.setColor(new Color(22, 29, 44));
            g.fillRoundRect(leftX, topY, mapSize, mapSize, 14, 14);
            g.setColor(new Color(62, 78, 108));
            g.setStroke(new BasicStroke(1.5f));
            g.drawRoundRect(leftX, topY, mapSize, mapSize, 14, 14);

            double scaleX = (mapSize - 64.0) / Math.max(1.0, spec.stageWidthM());
            double scaleZ = (mapSize - 64.0) / Math.max(1.0, spec.stageDepthM());
            double scale = Math.min(scaleX, scaleZ);
            double originX = leftX + 32.0;
            double originY = topY + mapSize - 32.0;

            g.setColor(new Color(38, 49, 72));
            g.setStroke(new BasicStroke(1.0f));
            int maxMetersX = (int) Math.ceil(spec.stageWidthM());
            int maxMetersZ = (int) Math.ceil(spec.stageDepthM());
            for (int m = 0; m <= maxMetersX; m++) {
                int gx = (int) Math.round(originX + m * scale);
                g.drawLine(gx, (int) Math.round(originY - maxMetersZ * scale), gx, (int) Math.round(originY));
            }
            for (int m = 0; m <= maxMetersZ; m++) {
                int gy = (int) Math.round(originY - m * scale);
                g.drawLine((int) Math.round(originX), gy, (int) Math.round(originX + maxMetersX * scale), gy);
            }

            // 180° 主互动轴线 AB
            StageGuideActor actorA = findActor(spec.actors(), spec.axisAAssetId());
            StageGuideActor actorB = findActor(spec.actors(), spec.axisBAssetId());
            if (actorA != null && actorB != null) {
                int ax = (int) Math.round(originX + actorA.x() * scale);
                int ay = (int) Math.round(originY - actorA.z() * scale);
                int bx = (int) Math.round(originX + actorB.x() * scale);
                int by = (int) Math.round(originY - actorB.z() * scale);
                g.setColor(spec.geometricPassed() ? new Color(245, 188, 66) : new Color(240, 82, 82));
                g.setStroke(new BasicStroke(2.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND,
                        10f, new float[]{8f, 6f}, 0f));
                g.drawLine(ax, ay, bx, by);
            }

            // 摄像机视锥扇形
            double cx = originX + spec.camX() * scale;
            double cy = originY - spec.camZ() * scale;
            double lx = originX + spec.lookAtX() * scale;
            double ly = originY - spec.lookAtZ() * scale;
            double headingDeg = Math.toDegrees(Math.atan2(-(ly - cy), lx - cx));
            double coneLen = Math.max(90.0, Math.hypot(lx - cx, ly - cy) * 1.15);
            g.setColor(new Color(56, 189, 248, 48));
            g.fill(new Arc2D.Double(cx - coneLen, cy - coneLen, coneLen * 2, coneLen * 2,
                    headingDeg - spec.fovDeg() / 2.0, spec.fovDeg(), Arc2D.PIE));
            g.setColor(new Color(56, 189, 248, 190));
            g.setStroke(new BasicStroke(1.8f));
            g.draw(new Arc2D.Double(cx - coneLen, cy - coneLen, coneLen * 2, coneLen * 2,
                    headingDeg - spec.fovDeg() / 2.0, spec.fovDeg(), Arc2D.PIE));

            // 摄像机三角形标记
            drawTriangleMarker(g, (int) Math.round(cx), (int) Math.round(cy), new Color(56, 189, 248), "CAM");
            if (spec.suggestedCamX() != null && spec.suggestedCamZ() != null) {
                int sx = (int) Math.round(originX + spec.suggestedCamX() * scale);
                int sy = (int) Math.round(originY - spec.suggestedCamZ() * scale);
                drawTriangleMarker(g, sx, sy, new Color(52, 211, 153), "FIX");
            }

            // 舞台角色圆点、朝向箭头与持物侧点
            for (int i = 0; i < spec.actors().size(); i++) {
                StageGuideActor actor = spec.actors().get(i);
                int px = (int) Math.round(originX + actor.x() * scale);
                int py = (int) Math.round(originY - actor.z() * scale);
                Color color = actorPaletteColor(i);
                double rad = Math.toRadians(actor.facingDeg());
                double fx = Math.sin(rad);
                double fz = Math.cos(rad);
                int tipX = (int) Math.round(px + fx * 30);
                int tipY = (int) Math.round(py - fz * 30);
                g.setColor(color);
                g.setStroke(new BasicStroke(3.0f));
                g.drawLine(px, py, tipX, tipY);
                g.fillOval(px - 14, py - 14, 28, 28);
                g.setColor(Color.WHITE);
                g.setStroke(new BasicStroke(1.5f));
                g.drawOval(px - 14, py - 14, 28, 28);
                g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 12));
                g.drawString(safeText(actor.label(), "A" + (i + 1)), px + 18, py + 4);
                if ("RIGHT".equals(actor.heldPropHand()) || "LEFT".equals(actor.heldPropHand())) {
                    double sign = "RIGHT".equals(actor.heldPropHand()) ? 1.0 : -1.0;
                    double rx = fz * sign;
                    double rz = -fx * sign;
                    int hx = (int) Math.round(px + rx * 20);
                    int hy = (int) Math.round(py - rz * 20);
                    g.setColor(new Color(250, 204, 21));
                    g.fillOval(hx - 5, hy - 5, 10, 10);
                }
            }

            // 右侧：目标画幅 16:9 银幕左中右包络框与首尾关键帧缩略图
            int rightX = 640;
            int frameW = 608;
            int frameH = 342;
            g.setColor(new Color(20, 27, 40));
            g.fillRoundRect(rightX, topY, frameW, frameH, 12, 12);

            if (spec.firstKeyframe() != null) {
                g.drawImage(spec.firstKeyframe(), rightX, topY, frameW, frameH, null);
                g.setColor(new Color(10, 14, 24, 110));
                g.fillRect(rightX, topY, frameW, frameH);
            }

            // 三等分导轨线
            g.setColor(new Color(148, 163, 184, 90));
            g.setStroke(new BasicStroke(1.2f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER,
                    10f, new float[]{6f, 6f}, 0f));
            int third1 = rightX + (int) Math.round(frameW * 0.38);
            int third2 = rightX + (int) Math.round(frameW * 0.62);
            g.drawLine(third1, topY, third1, topY + frameH);
            g.drawLine(third2, topY, third2, topY + frameH);
            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 12));
            g.setColor(new Color(203, 213, 225));
            g.drawString("SCREEN_LEFT", rightX + 12, topY + 20);
            g.drawString("CENTER", third1 + 42, topY + 20);
            g.drawString("SCREEN_RIGHT", third2 + 12, topY + 20);

            List<StageGuideActor> depthSorted = new ArrayList<>(spec.actors());
            depthSorted.sort(Comparator.comparing(a -> "FOREGROUND_OCCLUDER_OTS".equals(a.depthRole()) ? 1 : 0));
            for (int i = 0; i < depthSorted.size(); i++) {
                StageGuideActor actor = depthSorted.get(i);
                int boxW = "FOREGROUND_OCCLUDER_OTS".equals(actor.depthRole()) ? 140 : 104;
                int boxH = "FOREGROUND_OCCLUDER_OTS".equals(actor.depthRole()) ? 240 : 185;
                int bx = rightX + (int) Math.round(actor.screenX() * frameW) - boxW / 2;
                bx = Math.max(rightX + 8, Math.min(rightX + frameW - boxW - 8, bx));
                int by = topY + frameH - boxH - 18;
                Color c = actorPaletteColor(i);
                g.setColor(new Color(c.getRed(), c.getGreen(), c.getBlue(), 60));
                g.fillRoundRect(bx, by, boxW, boxH, 10, 10);
                if (actor.thumbnail() != null) {
                    g.drawImage(actor.thumbnail(), bx + 6, by + 6, boxW - 12, boxH - 42, null);
                }
                g.setColor(c);
                g.setStroke(new BasicStroke("FOREGROUND_OCCLUDER_OTS".equals(actor.depthRole()) ? 3.0f : 2.0f));
                g.drawRoundRect(bx, by, boxW, boxH, 10, 10);
                g.setColor(Color.WHITE);
                g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 12));
                g.drawString(safeText(actor.label(), "Actor"), bx + 8, by + boxH - 20);
                g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 11));
                g.drawString(actor.viewAngle() + " " + actor.propScreenSide(), bx + 8, by + boxH - 6);
            }

            // 尾帧缩略对比卡
            int pairY = topY + frameH + 24;
            int cardW = 294;
            int cardH = 166;
            drawMiniKeyframeCard(g, rightX, pairY, cardW, cardH, "FIRST KEYFRAME", spec.firstKeyframe());
            drawMiniKeyframeCard(g, rightX + cardW + 20, pairY, cardW, cardH, "LAST KEYFRAME", spec.lastKeyframe());

            // 顶部标题与状态徽章
            g.setColor(Color.WHITE);
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 20));
            g.drawString(safeText(spec.shotHeader(), "2.5D STAGE BLOCKING GUIDE"), 32, 38);
            g.setColor(spec.geometricPassed() ? new Color(16, 185, 129) : new Color(239, 68, 68));
            g.fillRoundRect(width - 210, 16, 178, 30, 10, 10);
            g.setColor(Color.WHITE);
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 13));
            g.drawString(spec.geometricPassed() ? "180 AXIS: PASS" : "180 AXIS: CROSS", width - 190, 36);

            // 底部持物约束条
            g.setColor(new Color(30, 41, 59));
            g.fillRoundRect(32, height - 60, width - 64, 38, 10, 10);
            g.setColor(new Color(226, 232, 240));
            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 13));
            String guard = safeText(spec.handednessClause(), "Handedness verified.");
            if (guard.length() > 110) {
                guard = guard.substring(0, 110) + "...";
            }
            g.drawString(guard, 48, height - 36);
        } finally {
            g.dispose();
        }
        ImageIO.write(canvas, "png", outPng.toFile());
    }

    private record CaptionLayout(int fontSize, List<String> lines, int x, int y, int width, int height) {
    }

    private CaptionLayout captionLayout(Graphics2D g, int width, int height, String cleanText) {
        int padX = Math.max(10, width / 60);
        int maxWidth = width - 2 * (width / 16 + padX);
        int fontSize = Math.max(14, Math.min(width, height) / 22);
        FontMetrics fm;
        List<String> lines;
        int boxH;
        while (true) {
            g.setFont(new Font("Noto Sans CJK SC", Font.BOLD, fontSize));
            fm = g.getFontMetrics();
            lines = wrap(cleanText, fm, maxWidth);
            boxH = fm.getHeight() * lines.size() + fontSize;
            if (boxH <= height / 3) {
                break;
            }
            if (--fontSize < 12) {
                throw SupervisionException.invalid("字幕过长，请拆分为多条时间提示");
            }
        }
        int textW = lines.stream().mapToInt(fm::stringWidth).max().orElse(0);
        int boxW = Math.max(Math.min(220, width / 2), textW + padX * 2);
        int boxX = (width - boxW) / 2;
        int boxY = height - boxH - height / 12;
        return new CaptionLayout(fontSize, lines, boxX, boxY, boxW, boxH);
    }

    /** 与烧录共用排版，排除描边及其上方的角色徽标，保留全部折行。 */
    public Region captionRegion(int width, int height, String text) {
        var g = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB).createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            var box = captionLayout(g, width, height, text.strip());
            int inset = Math.max(4, box.fontSize() / 4);
            return new Region((box.x() + inset) / (double) width, (box.y() + inset) / (double) height,
                    (box.width() - 2 * inset) / (double) width, (box.height() - 2 * inset) / (double) height);
        } finally {
            g.dispose();
        }
    }

    public void renderSubtitleOverlayPng(int width, int height, String speaker, String text,
                                         String theme, int colorIndex, Path outPng) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        BufferedImage canvas = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = canvas.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            String normalizedTheme = theme == null ? "COMIC_CHARACTER_BADGE" : theme.trim().toUpperCase(Locale.ROOT);
            String cleanText = safeText(text, "");
            String cleanSpeaker = safeText(speaker, "");
            var layout = captionLayout(g, width, height, cleanText);
            int fontSize = layout.fontSize();
            var lines = layout.lines();
            var fm = g.getFontMetrics();
            int boxW = layout.width();
            int boxH = layout.height();
            int boxX = layout.x();
            int boxY = layout.y();

            if ("VERTICAL_DRAMA_HIGHLIGHT".equals(normalizedTheme)) {
                g.setColor(new Color(15, 23, 42, 215));
                g.fill(new RoundRectangle2D.Double(boxX, boxY, boxW, boxH, 14, 14));
                g.setColor(new Color(250, 204, 21, 240));
                g.setStroke(new BasicStroke(3.0f));
                g.draw(new RoundRectangle2D.Double(boxX, boxY, boxW, boxH, 14, 14));
                g.setColor(new Color(254, 240, 138));
            } else if ("CINEMATIC_CLEAN".equals(normalizedTheme)) {
                g.setColor(new Color(0, 0, 0, 150));
                g.fill(new RoundRectangle2D.Double(boxX, boxY, boxW, boxH, 10, 10));
                g.setColor(new Color(248, 250, 252));
            } else {
                // COMIC_CHARACTER_BADGE
                Color badgeColor = actorPaletteColor(colorIndex);
                g.setColor(new Color(15, 23, 42, 220));
                g.fill(new RoundRectangle2D.Double(boxX, boxY, boxW, boxH, 16, 16));
                g.setColor(badgeColor);
                g.setStroke(new BasicStroke(2.2f));
                g.draw(new RoundRectangle2D.Double(boxX, boxY, boxW, boxH, 16, 16));
                if (!cleanSpeaker.isBlank()) {
                    g.setFont(new Font("Noto Sans CJK SC", Font.BOLD, Math.max(13, fontSize - 8)));
                    FontMetrics bfm = g.getFontMetrics();
                    cleanSpeaker = wrap(cleanSpeaker, bfm, boxW - 54).getFirst();
                    int badgeW = bfm.stringWidth(cleanSpeaker) + 26;
                    int badgeH = Math.max(24, fontSize - 2);
                    int badgeY = Math.max(8, boxY - badgeH + 6);
                    g.setColor(badgeColor);
                    g.fill(new RoundRectangle2D.Double(boxX + 14, badgeY, badgeW, badgeH, 10, 10));
                    g.setColor(Color.WHITE);
                    g.drawString(cleanSpeaker, boxX + 27, badgeY + badgeH - 7);
                    g.setFont(new Font("Noto Sans CJK SC", Font.BOLD, fontSize));
                }
                g.setColor(Color.WHITE);
            }
            int baseline = boxY + fontSize / 2 + fm.getAscent();
            for (String line : lines) {
                g.drawString(line, (width - fm.stringWidth(line)) / 2, baseline);
                baseline += fm.getHeight();
            }
        } finally {
            g.dispose();
        }
        ImageIO.write(canvas, "png", outPng.toFile());
    }

    private List<String> wrap(String text, FontMetrics metrics, int width) {
        var lines = new ArrayList<String>();
        int start = 0;
        for (int i = 0; i < text.length();) {
            int next = text.offsetByCodePoints(i, 1);
            if (i > start && metrics.stringWidth(text.substring(start, next)) > width) {
                lines.add(text.substring(start, i));
                start = i;
            }
            i = next;
        }
        lines.add(text.substring(start));
        return lines;
    }

    private StageGuideActor findActor(List<StageGuideActor> actors, Long assetId) {
        if (assetId == null) {
            return null;
        }
        for (StageGuideActor actor : actors) {
            if (assetId.equals(actor.assetId())) {
                return actor;
            }
        }
        return null;
    }

    private void drawTriangleMarker(Graphics2D g, int x, int y, Color color, String label) {
        Polygon p = new Polygon(new int[]{x, x - 11, x + 11}, new int[]{y - 12, y + 10, y + 10}, 3);
        g.setColor(color);
        g.fillPolygon(p);
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(1.2f));
        g.drawPolygon(p);
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 11));
        g.drawString(label, x - 12, y + 24);
    }

    private void drawMiniKeyframeCard(Graphics2D g, int x, int y, int w, int h, String title, BufferedImage img) {
        g.setColor(new Color(22, 29, 44));
        g.fillRoundRect(x, y, w, h, 10, 10);
        if (img != null) {
            g.drawImage(img, x + 4, y + 24, w - 8, h - 28, null);
        } else {
            g.setColor(new Color(71, 85, 105));
            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 12));
            g.drawString("NO MEDIA BOUND", x + w / 2 - 52, y + h / 2 + 6);
        }
        g.setColor(new Color(71, 85, 105));
        g.setStroke(new BasicStroke(1.2f));
        g.drawRoundRect(x, y, w, h, 10, 10);
        g.setColor(new Color(226, 232, 240));
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 11));
        g.drawString(title, x + 10, y + 16);
    }

    private Color actorPaletteColor(int idx) {
        Color[] palette = new Color[]{
                new Color(59, 130, 246),
                new Color(236, 72, 153),
                new Color(16, 185, 129),
                new Color(245, 158, 11),
                new Color(168, 85, 247)
        };
        return palette[Math.abs(idx) % palette.length];
    }

    private String safeText(String value, String fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        return value.trim();
    }

    private double round4(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }

    private double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}

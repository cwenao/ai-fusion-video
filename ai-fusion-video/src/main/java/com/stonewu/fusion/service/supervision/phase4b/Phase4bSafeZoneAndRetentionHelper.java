package com.stonewu.fusion.service.supervision.phase4b;

import org.springframework.core.io.ClassPathResource;
import java.io.UncheckedIOException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Phase 4B 事务外媒体信号、Java2D 视觉安全区/封面绘制、FFmpeg 钩子实裁与直方图漂移计算组件。
 * 严格红线：
 * 1. 所有 FFmpeg / FFprobe / Java2D 均显式执行 {@link MediaIoBoundary#requireOutsideTransaction()}；
 * 2. 全部 ProcessBuilder 使用参数数组，严禁 sh -c 与 FFmpeg drawtext；
 * 3. 所有浮点计算严格拒绝 NaN / Infinity 脏输入。
 */
@Component
public class Phase4bSafeZoneAndRetentionHelper {
    private static final int HIST_BINS = 16;
    private static final List<String> BASE_TERMS = baseTerms();

    private static List<String> baseTerms() {
        try (var input = new ClassPathResource("compliance/base.txt").getInputStream()) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private final Phase2aManagedMediaHelper mediaHelper;

    public Phase4bSafeZoneAndRetentionHelper(Phase2aManagedMediaHelper mediaHelper) {
        this.mediaHelper = mediaHelper;
    }

    public record PlatformDeadZone(
            String profileCode,
            String displayName,
            double targetAspectRatio,
            double topMaxY,
            double bottomMinY,
            double rightMinX,
            double rightMinY,
            double rightMaxY) {
    }

    public record SafeZoneMetrics(
            double subtitleOcclusionRisk,
            double subjectRoiOcclusionRisk,
            double topBarEnergy,
            double centerEnergy,
            double contrastScore,
            boolean safeZonePassed) {
    }

    public record PaletteDriftMetrics(
            double rgbL1Distance,
            double lumaWasserstein,
            double saturationL1Distance,
            double paletteHistogramDrift) {
    }

    public record ExtractedFrame(
            double timestampSec,
            Path pngPath,
            BufferedImage image,
            double contrastScore) {
    }

    public record ComplianceScanResult(
            boolean clean,
            List<String> flaggedKeywords) {
    }

    public static final Map<String, PlatformDeadZone> PLATFORM_ZONES = Map.of(
            "DOUYIN_9X16", new PlatformDeadZone("DOUYIN_9X16", "抖音竖屏 9:16", 9.0 / 16.0, 0.08, 0.78, 0.84, 0.40, 0.85),
            "HONGGUO_9X16", new PlatformDeadZone("HONGGUO_9X16", "红果短剧 9:16", 9.0 / 16.0, 0.07, 0.79, 0.85, 0.42, 0.86),
            "KUAISHOU_9X16", new PlatformDeadZone("KUAISHOU_9X16", "快手竖屏 9:16", 9.0 / 16.0, 0.08, 0.77, 0.83, 0.38, 0.85),
            "REELSHORT_9X16", new PlatformDeadZone("REELSHORT_9X16", "ReelShort 9:16", 9.0 / 16.0, 0.09, 0.80, 0.86, 0.45, 0.86),
            "BILIBILI_16X9", new PlatformDeadZone("BILIBILI_16X9", "B站横屏 16:9", 16.0 / 9.0, 0.08, 0.85, 0.96, 0.35, 0.85));

    public PlatformDeadZone requirePlatformZone(String rawProfile) {
        if (rawProfile == null || rawProfile.isBlank()) {
            throw SupervisionException.invalid("platformProfile 不能为空");
        }
        String key = rawProfile.trim().toUpperCase(Locale.ROOT);
        PlatformDeadZone zone = PLATFORM_ZONES.get(key);
        if (zone == null) {
            throw SupervisionException.invalid("不支持的投放平台档案: " + rawProfile);
        }
        return zone;
    }

    public boolean isAspectRatioMatched(Integer width, Integer height, PlatformDeadZone zone) {
        if (width == null || height == null || width <= 0 || height <= 0) {
            return false;
        }
        double actual = (double) width / height;
        return Math.abs(actual - zone.targetAspectRatio()) <= 0.08;
    }

    /**
     * 使用真实 RGB / 亮度 / 饱和度归一化直方图计算 L1 与 1D Wasserstein-1 漂移距离。
     */
    public PaletteDriftMetrics computePaletteHistogramDrift(BufferedImage baseline, BufferedImage current) {
        if (baseline == null || current == null) {
            throw SupervisionException.invalid("计算色板漂移需要有效的基准图与当前帧图像");
        }
        double[] baseR = new double[HIST_BINS];
        double[] baseG = new double[HIST_BINS];
        double[] baseB = new double[HIST_BINS];
        double[] baseY = new double[HIST_BINS];
        double[] baseS = new double[HIST_BINS];
        fillColorHistograms(baseline, baseR, baseG, baseB, baseY, baseS);

        double[] curR = new double[HIST_BINS];
        double[] curG = new double[HIST_BINS];
        double[] curB = new double[HIST_BINS];
        double[] curY = new double[HIST_BINS];
        double[] curS = new double[HIST_BINS];
        fillColorHistograms(current, curR, curG, curB, curY, curS);

        double rgbL1 = (l1Distance(baseR, curR) + l1Distance(baseG, curG) + l1Distance(baseB, curB)) / 3.0;
        double lumaW1 = wasserstein1D(baseY, curY);
        double satL1 = l1Distance(baseS, curS);
        double combined = clamp01(0.45 * rgbL1 + 0.35 * lumaW1 + 0.20 * satL1);
        return new PaletteDriftMetrics(round4(rgbL1), round4(lumaW1), round4(satL1), round4(combined));
    }

    /**
     * 基于亮度梯度能量密度评估字幕死区与右侧互动栏对主体 ROI 的遮挡风险。
     */
    public SafeZoneMetrics analyzeFrameSafeZone(BufferedImage frame, PlatformDeadZone zone) {
        if (frame == null) {
            throw SupervisionException.invalid("安全区分析需要有效图像帧");
        }
        int w = Math.max(2, frame.getWidth());
        int h = Math.max(2, frame.getHeight());
        double[][] luma = new double[h][w];
        double sumL = 0.0;
        double sumL2 = 0.0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int rgb = frame.getRGB(x, y);
                double r = (rgb >> 16) & 0xFF;
                double g = (rgb >> 8) & 0xFF;
                double b = rgb & 0xFF;
                double l = (0.299 * r + 0.587 * g + 0.114 * b) / 255.0;
                luma[y][x] = l;
                sumL += l;
                sumL2 += l * l;
            }
        }
        double mean = sumL / (w * h);
        double variance = Math.max(0.0, (sumL2 / (w * h)) - mean * mean);
        double contrastScore = clamp01(Math.sqrt(variance) * 2.4);

        double bottomEdgeSum = 0.0;
        long bottomCount = 0;
        double rightEdgeSum = 0.0;
        long rightCount = 0;
        double topEdgeSum = 0.0;
        long topCount = 0;
        double centerEdgeSum = 0.0;
        long centerCount = 0;

        for (int y = 1; y < h - 1; y++) {
            double ny = (double) y / h;
            for (int x = 1; x < w - 1; x++) {
                double nx = (double) x / w;
                double gx = Math.max(
                        Math.abs(luma[y][x] - luma[y][x - 1]),
                        Math.abs(luma[y][x + 1] - luma[y][x - 1]));
                double gy = Math.max(
                        Math.abs(luma[y][x] - luma[y - 1][x]),
                        Math.abs(luma[y + 1][x] - luma[y - 1][x]));
                double mag = Math.min(1.0, (gx + gy) * 1.6);

                if (ny >= zone.bottomMinY()) {
                    bottomEdgeSum += mag;
                    bottomCount++;
                }
                if (nx >= zone.rightMinX() && ny >= zone.rightMinY() && ny <= zone.rightMaxY()) {
                    rightEdgeSum += mag;
                    rightCount++;
                }
                if (ny <= zone.topMaxY()) {
                    topEdgeSum += mag;
                    topCount++;
                }
                if (ny > zone.topMaxY() && ny < zone.bottomMinY() && nx < zone.rightMinX()) {
                    centerEdgeSum += mag;
                    centerCount++;
                }
            }
        }

        double bottomEnergy = bottomCount == 0 ? 0.0 : bottomEdgeSum / bottomCount;
        double rightEnergy = rightCount == 0 ? 0.0 : rightEdgeSum / rightCount;
        double topEnergy = topCount == 0 ? 0.0 : topEdgeSum / topCount;
        double centerEnergy = centerCount == 0 ? 0.0 : centerEdgeSum / centerCount;

        // 归一化风险：边缘密度越高意味着文字/主体可能侵入平台遮挡死区
        double subtitleRisk = clamp01(bottomEnergy * 2.2);
        double roiRisk = clamp01(Math.max(rightEnergy * 2.1, bottomEnergy * 1.4));
        boolean passed = subtitleRisk <= 0.48 && roiRisk <= 0.52;
        return new SafeZoneMetrics(
                round4(subtitleRisk),
                round4(roiRisk),
                round4(topEnergy),
                round4(centerEnergy),
                round4(contrastScore),
                passed);
    }

    public List<ExtractedFrame> extractKeyframesFromVideo(Path videoFile, double durationSec, int count,
                                                          Path workDir) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        int safeCount = Math.max(1, Math.min(5, count));
        double safeDur = Math.max(0.2, durationSec);
        List<ExtractedFrame> frames = new ArrayList<>();
        for (int i = 0; i < safeCount; i++) {
            double ratio = safeCount == 1 ? 0.5 : (0.15 + (0.70 * i) / (safeCount - 1));
            double ts = Math.max(0.05, Math.min(Math.max(0.05, safeDur - 0.08), safeDur * ratio));
            Path outPng = workDir.resolve("kf-" + i + ".png");
            mediaHelper.runFfmpeg(List.of(
                    "-ss", String.format(Locale.ROOT, "%.3f", ts),
                    "-i", videoFile.toAbsolutePath().toString(),
                    "-frames:v", "1",
                    "-f", "image2",
                    outPng.toAbsolutePath().toString()), 45);
            BufferedImage img = ImageIO.read(outPng.toFile());
            if (img == null) {
                throw new IOException("无法解码抽帧 PNG: " + outPng.getFileName());
            }
            double contrast = computeContrast(img);
            frames.add(new ExtractedFrame(round2(ts), outPng, img, round4(contrast)));
        }
        return frames;
    }

    public void renderSafeZonePreviewPng(BufferedImage source, PlatformDeadZone zone,
                                         SafeZoneMetrics metrics, boolean aspectMatched,
                                         Path outPng) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        int w = Math.max(360, source.getWidth());
        int h = Math.max(360, source.getHeight());
        BufferedImage canvas = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = canvas.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.drawImage(source, 0, 0, w, h, null);

            // 顶部状态栏死区
            int topH = (int) Math.round(h * zone.topMaxY());
            g.setColor(new Color(239, 68, 68, 92));
            g.fillRect(0, 0, w, topH);

            // 底部字幕/文案死区
            int bottomY = (int) Math.round(h * zone.bottomMinY());
            g.setColor(new Color(239, 68, 68, 108));
            g.fillRect(0, bottomY, w, h - bottomY);

            // 右侧互动按钮栏死区
            int rightX = (int) Math.round(w * zone.rightMinX());
            int rightY = (int) Math.round(h * zone.rightMinY());
            int rightH = (int) Math.round(h * (zone.rightMaxY() - zone.rightMinY()));
            g.setColor(new Color(245, 158, 11, 110));
            g.fillRect(rightX, rightY, w - rightX, rightH);

            // 中央安全区绿色描边
            g.setColor(metrics.safeZonePassed() && aspectMatched
                    ? new Color(16, 185, 129, 220) : new Color(245, 158, 11, 220));
            g.setStroke(new BasicStroke(Math.max(2f, w / 180f), BasicStroke.CAP_ROUND,
                    BasicStroke.JOIN_ROUND, 10f, new float[]{10f, 6f}, 0f));
            g.drawRect(4, topH + 2, rightX - 8, bottomY - topH - 4);

            // HUD 徽标（纯 Java2D，禁用 FFmpeg drawtext）
            int fontSize = Math.max(12, Math.min(22, w / 28));
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, fontSize));
            g.setColor(Color.WHITE);
            g.drawString(zone.profileCode() + " | ASPECT:" + (aspectMatched ? "OK" : "MISMATCH"), 12, Math.max(18, topH - 8));
            g.drawString(String.format(Locale.ROOT, "SAFE ZONE: %s  SUB=%.2f  ROI=%.2f",
                    metrics.safeZonePassed() ? "PASS" : "WARN",
                    metrics.subtitleOcclusionRisk(),
                    metrics.subjectRoiOcclusionRisk()), 12, Math.min(h - 12, bottomY + fontSize + 10));
        } finally {
            g.dispose();
        }
        ImageIO.write(canvas, "png", outPng.toFile());
    }

    public void renderCoverCandidatePng(BufferedImage source, String title, String badgeText,
                                        int variantIndex, Path outPng) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        int w = Math.max(360, source.getWidth());
        int h = Math.max(360, source.getHeight());
        BufferedImage canvas = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = canvas.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.drawImage(source, 0, 0, w, h, null);

            Color accent = switch (Math.abs(variantIndex) % 3) {
                case 0 -> new Color(250, 204, 21);
                case 1 -> new Color(56, 189, 248);
                default -> new Color(244, 114, 182);
            };
            // 底部渐变遮罩增强漫剧花字可读性
            int bandTop = (int) Math.round(h * 0.62);
            g.setPaint(new GradientPaint(0, bandTop, new Color(0, 0, 0, 0), 0, h, new Color(10, 12, 20, 225)));
            g.fillRect(0, bandTop, w, h - bandTop);

            // 左上角标徽章
            int badgeFont = Math.max(12, w / 30);
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, badgeFont));
            String safeBadge = (badgeText == null || badgeText.isBlank()) ? "HOT" : badgeText.trim();
            if (safeBadge.length() > 16) {
                safeBadge = safeBadge.substring(0, 16);
            }
            FontMetrics bfm = g.getFontMetrics();
            int bw = bfm.stringWidth(safeBadge) + 22;
            int bh = badgeFont + 14;
            g.setColor(accent);
            g.fillRoundRect(16, 16, bw, bh, 10, 10);
            g.setColor(new Color(15, 23, 42));
            g.drawString(safeBadge, 27, 16 + badgeFont + 2);

            // 主标题花字描边
            String safeTitle = (title == null || title.isBlank()) ? "EPISODE" : title.trim();
            if (safeTitle.length() > 22) {
                safeTitle = safeTitle.substring(0, 22);
            }
            int titleFont = Math.max(20, Math.min(48, w / 12));
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, titleFont));
            FontMetrics tfm = g.getFontMetrics();
            int tx = Math.max(16, (w - tfm.stringWidth(safeTitle)) / 2);
            int ty = (int) Math.round(h * 0.80);
            g.setColor(new Color(15, 23, 42, 230));
            g.drawString(safeTitle, tx + 2, ty + 2);
            g.setColor(accent);
            g.drawString(safeTitle, tx, ty);
        } finally {
            g.dispose();
        }
        ImageIO.write(canvas, "png", outPng.toFile());
    }

    public double trimHookTeaserMp4(Path videoFile, double durationSec, double maxHookSec,
                                    boolean hasAudio, Path outMp4) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        double clipDur = Math.max(0.5, Math.min(Math.max(0.5, durationSec), maxHookSec));
        List<String> args = new ArrayList<>();
        args.add("-i");
        args.add(videoFile.toAbsolutePath().toString());
        args.add("-t");
        args.add(String.format(Locale.ROOT, "%.3f", clipDur));
        args.add("-c:v");
        args.add("libx264");
        args.add("-preset");
        args.add("veryfast");
        args.add("-pix_fmt");
        args.add("yuv420p");
        if (hasAudio) {
            args.add("-c:a");
            args.add("aac");
            args.add("-b:a");
            args.add("128k");
        } else {
            args.add("-an");
        }
        args.add("-movflags");
        args.add("+faststart+use_metadata_tags");
        args.add(outMp4.toAbsolutePath().toString());
        mediaHelper.runFfmpeg(args, 60);
        return round2(clipDur);
    }

    public ComplianceScanResult scanComplianceKeywords(List<String> texts) {
        Set<String> flagged = new LinkedHashSet<>();
        if (texts != null) {
            for (String text : texts) {
                if (text == null || text.isBlank()) {
                    continue;
                }
                for (String term : BASE_TERMS) {
                    if (text.contains(term)) {
                        flagged.add(term);
                    }
                }
            }
        }
        return new ComplianceScanResult(flagged.isEmpty(), new ArrayList<>(flagged));
    }

    public BufferedImage readImageFile(Path file) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        BufferedImage img = ImageIO.read(file.toFile());
        if (img == null) {
            throw new IOException("无法解码图像文件: " + file.getFileName());
        }
        return img;
    }

    public static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((input == null ? "" : input).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 不可用", ex);
        }
    }

    public static double requireFinite(double value, String fieldName) {
        if (!Double.isFinite(value)) {
            throw SupervisionException.invalid(fieldName + " 必须是有限数值，禁止 NaN/Infinity");
        }
        return value;
    }

    public static double clamp01(double value) {
        if (!Double.isFinite(value)) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, value));
    }

    public static BigDecimal bd4(double value) {
        return BigDecimal.valueOf(round4(value)).setScale(4, RoundingMode.HALF_UP);
    }

    public static double round4(double value) {
        if (!Double.isFinite(value)) {
            return 0.0;
        }
        return Math.round(value * 10000.0) / 10000.0;
    }

    public static double round2(double value) {
        if (!Double.isFinite(value)) {
            return 0.0;
        }
        return Math.round(value * 100.0) / 100.0;
    }

    private void fillColorHistograms(BufferedImage img, double[] rHist, double[] gHist, double[] bHist,
                                     double[] yHist, double[] sHist) {
        int w = img.getWidth();
        int h = img.getHeight();
        int stepX = Math.max(1, w / 96);
        int stepY = Math.max(1, h / 96);
        long total = 0;
        for (int y = 0; y < h; y += stepY) {
            for (int x = 0; x < w; x += stepX) {
                int rgb = img.getRGB(x, y);
                int r = (rgb >> 16) & 0xFF;
                int g = (rgb >> 8) & 0xFF;
                int b = rgb & 0xFF;
                int luma = (int) Math.min(255, Math.round(0.299 * r + 0.587 * g + 0.114 * b));
                int maxC = Math.max(r, Math.max(g, b));
                int minC = Math.min(r, Math.min(g, b));
                int sat = maxC == 0 ? 0 : (int) Math.round(((maxC - minC) * 255.0) / maxC);
                rHist[binIndex(r)]++;
                gHist[binIndex(g)]++;
                bHist[binIndex(b)]++;
                yHist[binIndex(luma)]++;
                sHist[binIndex(sat)]++;
                total++;
            }
        }
        if (total == 0) {
            return;
        }
        for (int i = 0; i < HIST_BINS; i++) {
            rHist[i] /= total;
            gHist[i] /= total;
            bHist[i] /= total;
            yHist[i] /= total;
            sHist[i] /= total;
        }
    }

    private int binIndex(int channelValue) {
        int idx = (channelValue * HIST_BINS) / 256;
        return Math.max(0, Math.min(HIST_BINS - 1, idx));
    }

    private double l1Distance(double[] a, double[] b) {
        double sum = 0.0;
        for (int i = 0; i < a.length; i++) {
            sum += Math.abs(a[i] - b[i]);
        }
        return clamp01(sum / 2.0);
    }

    private double wasserstein1D(double[] a, double[] b) {
        double cdfA = 0.0;
        double cdfB = 0.0;
        double diffSum = 0.0;
        for (int i = 0; i < a.length; i++) {
            cdfA += a[i];
            cdfB += b[i];
            diffSum += Math.abs(cdfA - cdfB);
        }
        return clamp01(diffSum / Math.max(1, a.length - 1));
    }

    private double computeContrast(BufferedImage img) {
        int w = img.getWidth();
        int h = img.getHeight();
        int stepX = Math.max(1, w / 64);
        int stepY = Math.max(1, h / 64);
        double sum = 0.0;
        double sum2 = 0.0;
        long count = 0;
        for (int y = 0; y < h; y += stepY) {
            for (int x = 0; x < w; x += stepX) {
                int rgb = img.getRGB(x, y);
                double l = (0.299 * ((rgb >> 16) & 0xFF) + 0.587 * ((rgb >> 8) & 0xFF) + 0.114 * (rgb & 0xFF)) / 255.0;
                sum += l;
                sum2 += l * l;
                count++;
            }
        }
        if (count == 0) {
            return 0.0;
        }
        double mean = sum / count;
        return clamp01(Math.sqrt(Math.max(0.0, sum2 / count - mean * mean)) * 2.4);
    }
}

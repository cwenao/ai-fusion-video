package com.stonewu.fusion.service.supervision.phase4a;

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
import java.awt.Polygon;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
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

/**
 * Phase 4A 事务外真实媒体合成与声学 DSP 处理组件。
 * 严格约束：
 * 1. 所有外部进程与图像/音视频 I/O 入口强制调用 {@link MediaIoBoundary#requireOutsideTransaction()}；
 * 2. 全部 FFmpeg/FFprobe 调用使用 {@link ProcessBuilder} 参数数组，严禁 shell 拼接与 drawtext 滤镜；
 * 3. 所有拟声花字、分格边框、速度线、身高比例尺与防串脸锚定板均通过 Java2D 真实渲染为 PNG。
 */
@Component
public class Phase4aMediaCompositorHelper {
    private static final int PCM_SAMPLE_RATE = 16000;
    private static final int SAMPLES_PER_BIN = 1600; // 100ms
    private static final int PLATE_W = 1280;
    private static final int PLATE_H = 720;

    private final Phase2aManagedMediaHelper mediaHelper;

    public Phase4aMediaCompositorHelper(Phase2aManagedMediaHelper mediaHelper) {
        this.mediaHelper = mediaHelper;
    }

    public record LineupMemberRenderSpec(
            Long targetId,
            String label,
            double heightCm,
            String bodyRatioTag,
            BufferedImage image) {
    }

    public record PhotobashActorPlacement(
            String label,
            String slotKind,
            double heightCm,
            double screenXRatio,
            double depthScale,
            BufferedImage image) {
    }

    public record AntiBleedZone(
            String label,
            String slotKind,
            int x,
            int y,
            int width,
            int height) {
    }

    public record PhotobashPlateSpec(
            String plateKind,
            String shotHeader,
            String colorTempTag,
            BufferedImage backgroundImage,
            List<PhotobashActorPlacement> actors,
            BufferedImage propDetailImage,
            String propLabel) {
    }

    public record TimeRangeMs(long startMs, long endMs) {
    }

    public record SurgerySpliceSpec(
            Path sourceVideo,
            Phase2aManagedMediaHelper.ProbeSummary sourceProbe,
            List<TimeRangeMs> keepRanges,
            String strategy,
            Path bridgeClipFile,
            Path anchorFramePng,
            double speedFactor,
            int targetWidth,
            int targetHeight,
            int fps) {
    }

    public record ImpactFlashFrame(int startFrame, int endFrame, boolean invert) {
    }

    public record ShakeSegment(double startSec, double endSec, int amplitudePx, double frequencyHz) {
    }

    public record OnomatopoeiaItem(
            String text,
            double xRatio,
            double yRatio,
            int fontSize,
            double angleDeg,
            String colorHex) {
    }

    public record MangaFxOverlaySpec(
            String panelLayout,
            String speedlineStyle,
            List<OnomatopoeiaItem> onomatopoeiaItems) {
    }

    public record MangaFxRenderSpec(
            Path sourceVideo,
            Phase2aManagedMediaHelper.ProbeSummary sourceProbe,
            List<Path> partnerMediaFiles,
            List<Boolean> partnerIsVideo,
            String panelLayout,
            String speedlineStyle,
            List<ImpactFlashFrame> impactFlashes,
            List<ShakeSegment> shakeSegments,
            List<OnomatopoeiaItem> onomatopoeiaItems,
            String moodLutPreset,
            int width,
            int height,
            int fps) {
    }

    public record VocalAudioMetrics(
            double rmsDb,
            double peakDb,
            double dynamicRangeDb,
            double silenceRatio,
            int durationMs) {
    }

    public record VocalProcessSpec(
            String spacePreset,
            double reverbWetRatio,
            int highpassHz,
            int lowpassHz,
            double distanceAttenuationDb,
            double paceMultiplier,
            boolean forceInnerOsEthereal) {
    }

    public record TableReadClip(
            int lineIndex,
            Path audioFile,
            long startMs,
            long durationMs,
            Path optionalFrameImage) {
    }

    public void renderScaleLineupBoardPng(List<LineupMemberRenderSpec> members, String title, Path outPng)
            throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        if (members == null || members.isEmpty()) {
            throw SupervisionException.invalid("身高比例尺合成板至少需要 1 位角色");
        }
        double maxCm = 200.0;
        for (LineupMemberRenderSpec m : members) {
            if (!Double.isFinite(m.heightCm()) || m.heightCm() <= 0) {
                throw SupervisionException.invalid("角色身高必须为正有限数值");
            }
            maxCm = Math.max(maxCm, m.heightCm() + 25.0);
        }
        maxCm = Math.ceil(maxCm / 20.0) * 20.0;

        int width = Math.max(1280, 260 + members.size() * 240);
        int height = 760;
        int marginLeft = 92;
        int marginRight = 48;
        int marginTop = 86;
        int baselineY = height - 96;
        double chartH = baselineY - marginTop;
        double pxPerCm = chartH / maxCm;

        BufferedImage canvas = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = canvas.createGraphics();
        try {
            applyHints(g);
            GradientPaint bg = new GradientPaint(0, 0, new Color(18, 24, 38), 0, height, new Color(29, 39, 58));
            g.setPaint(bg);
            g.fillRect(0, 0, width, height);

            g.setColor(Color.WHITE);
            g.setFont(selectCjkFont(Font.BOLD, 24));
            g.drawString(safeText(title, "CHARACTER SCALE LINEUP BOARD"), marginLeft, 44);
            g.setColor(new Color(148, 163, 184));
            g.setFont(selectCjkFont(Font.PLAIN, 13));
            g.drawString("PROPORTIONAL HEIGHT CALIBRATION · 10CM GRID", marginLeft, 66);

            // 刻度网格
            for (int cm = 0; cm <= (int) maxCm; cm += 10) {
                int y = (int) Math.round(baselineY - cm * pxPerCm);
                boolean major = cm % 50 == 0;
                g.setColor(major ? new Color(148, 163, 184, 150) : new Color(71, 85, 105, 85));
                g.setStroke(new BasicStroke(major ? 1.8f : 1.0f));
                g.drawLine(marginLeft, y, width - marginRight, y);
                if (major || cm % 20 == 0) {
                    g.setColor(major ? new Color(226, 232, 240) : new Color(148, 163, 184));
                    g.setFont(new Font(Font.MONOSPACED, major ? Font.BOLD : Font.PLAIN, 12));
                    g.drawString(cm + "cm", 24, y + 4);
                }
            }

            // 基准地平线
            g.setColor(new Color(56, 189, 248));
            g.setStroke(new BasicStroke(3.0f));
            g.drawLine(marginLeft, baselineY, width - marginRight, baselineY);

            int usableW = width - marginLeft - marginRight;
            double slotW = usableW / (double) members.size();
            for (int i = 0; i < members.size(); i++) {
                LineupMemberRenderSpec m = members.get(i);
                int targetH = Math.max(40, (int) Math.round(m.heightCm() * pxPerCm));
                double centerX = marginLeft + slotW * (i + 0.5);
                int maxDrawW = Math.max(80, (int) Math.round(slotW * 0.72));
                int drawW;
                int drawH = targetH;
                if (m.image() != null && m.image().getWidth() > 0 && m.image().getHeight() > 0) {
                    double aspect = m.image().getWidth() / (double) m.image().getHeight();
                    drawW = (int) Math.round(drawH * aspect);
                    if (drawW > maxDrawW) {
                        drawW = maxDrawW;
                        drawH = Math.max(40, (int) Math.round(drawW / aspect));
                    }
                } else {
                    drawW = Math.min(maxDrawW, Math.max(70, targetH / 3));
                }
                int drawX = (int) Math.round(centerX - drawW / 2.0);
                int drawY = baselineY - drawH;

                // 顶部身高参照虚线
                int headLineY = baselineY - targetH;
                g.setColor(accentColor(i));
                g.setStroke(new BasicStroke(1.4f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER,
                        8f, new float[]{5f, 4f}, 0f));
                g.drawLine((int) Math.round(centerX - maxDrawW * 0.45), headLineY,
                        (int) Math.round(centerX + maxDrawW * 0.45), headLineY);

                // 阴影
                g.setColor(new Color(0, 0, 0, 95));
                g.fill(new Ellipse2D.Double(centerX - drawW * 0.42, baselineY - 8, drawW * 0.84, 16));

                if (m.image() != null) {
                    g.drawImage(m.image(), drawX, drawY, drawW, drawH, null);
                } else {
                    g.setColor(accentColor(i));
                    g.fillRoundRect(drawX, drawY, drawW, drawH, 16, 16);
                }
                g.setColor(new Color(accentColor(i).getRed(), accentColor(i).getGreen(), accentColor(i).getBlue(), 180));
                g.setStroke(new BasicStroke(1.6f));
                g.drawRect(drawX, drawY, drawW, drawH);

                // 标签与身高数字
                g.setColor(Color.WHITE);
                g.setFont(selectCjkFont(Font.BOLD, 15));
                String nameStr = safeText(m.label(), "Character " + (i + 1));
                int nw = g.getFontMetrics().stringWidth(nameStr);
                g.drawString(nameStr, (int) Math.round(centerX - nw / 2.0), baselineY + 26);

                String meta = String.format(Locale.ROOT, "%.1f cm%s", m.heightCm(),
                        (m.bodyRatioTag() == null || m.bodyRatioTag().isBlank()) ? "" : " · " + m.bodyRatioTag().trim());
                g.setColor(new Color(148, 210, 255));
                g.setFont(selectCjkFont(Font.PLAIN, 13));
                int mw = g.getFontMetrics().stringWidth(meta);
                g.drawString(meta, (int) Math.round(centerX - mw / 2.0), baselineY + 48);
            }
        } finally {
            g.dispose();
        }
        ImageIO.write(canvas, "png", outPng.toFile());
    }

    public List<AntiBleedZone> renderPhotobashedPlatePng(PhotobashPlateSpec spec, Path outPng) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        BufferedImage canvas = new BufferedImage(PLATE_W, PLATE_H, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = canvas.createGraphics();
        List<AntiBleedZone> zones = new ArrayList<>();
        try {
            applyHints(g);
            if (spec.backgroundImage() != null) {
                drawCover(g, spec.backgroundImage(), 0, 0, PLATE_W, PLATE_H);
            } else {
                GradientPaint gp = new GradientPaint(0, 0, new Color(18, 25, 42), 0, PLATE_H, new Color(34, 46, 68));
                g.setPaint(gp);
                g.fillRect(0, 0, PLATE_W, PLATE_H);
            }

            // 场次主色温融合叠层
            Color tint = resolveColorTempTint(spec.colorTempTag());
            if (tint != null) {
                g.setColor(tint);
                g.fillRect(0, 0, PLATE_W, PLATE_H);
            }

            // 底部压暗便于防串脸标注识别
            g.setColor(new Color(8, 12, 22, 60));
            g.fillRect(0, PLATE_H - 120, PLATE_W, 120);

            int baselineY = PLATE_H - 80;
            List<PhotobashActorPlacement> sorted = new ArrayList<>(spec.actors() == null ? List.of() : spec.actors());
            sorted.sort(Comparator.comparingDouble(PhotobashActorPlacement::depthScale));

            for (int i = 0; i < sorted.size(); i++) {
                PhotobashActorPlacement actor = sorted.get(i);
                double heightFactor = Math.max(0.65, Math.min(1.25, actor.heightCm() / 175.0));
                int drawH = (int) Math.round(360 * actor.depthScale() * heightFactor);
                drawH = Math.max(120, Math.min(520, drawH));
                int drawW;
                if (actor.image() != null && actor.image().getWidth() > 0 && actor.image().getHeight() > 0) {
                    double aspect = actor.image().getWidth() / (double) actor.image().getHeight();
                    drawW = (int) Math.round(drawH * aspect);
                    drawW = Math.max(100, Math.min(360, drawW));
                } else {
                    drawW = Math.max(120, drawH / 2);
                }
                int centerX = (int) Math.round(Math.max(0.12, Math.min(0.88, actor.screenXRatio())) * PLATE_W);
                int drawX = Math.max(24, Math.min(PLATE_W - drawW - 24, centerX - drawW / 2));
                int drawY = Math.max(64, baselineY - drawH);

                g.setColor(new Color(0, 0, 0, 100));
                g.fill(new Ellipse2D.Double(drawX + drawW * 0.1, baselineY - 12, drawW * 0.8, 22));

                if (actor.image() != null) {
                    g.drawImage(actor.image(), drawX, drawY, drawW, drawH, null);
                }
                Color boxColor = accentColor(i);
                g.setColor(boxColor);
                g.setStroke(new BasicStroke(2.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND,
                        8f, new float[]{8f, 5f}, 0f));
                g.drawRoundRect(drawX - 4, drawY - 4, drawW + 8, drawH + 8, 12, 12);

                String zoneTag = safeText(actor.label(), "ZONE_" + (i + 1)) + " [" + actor.slotKind() + "]";
                g.setFont(selectCjkFont(Font.BOLD, 13));
                int tagW = Math.min(drawW + 40, g.getFontMetrics().stringWidth(zoneTag) + 18);
                g.setColor(new Color(boxColor.getRed(), boxColor.getGreen(), boxColor.getBlue(), 220));
                g.fillRoundRect(drawX, Math.max(10, drawY - 30), tagW, 24, 6, 6);
                g.setColor(Color.WHITE);
                g.drawString(zoneTag, drawX + 9, Math.max(27, drawY - 13));

                zones.add(new AntiBleedZone(actor.label(), actor.slotKind(), drawX, drawY, drawW, drawH));
            }

            if (spec.propDetailImage() != null) {
                int pw = 160;
                int ph = 120;
                int px = PLATE_W - pw - 28;
                int py = 72;
                g.setColor(new Color(15, 23, 42, 210));
                g.fillRoundRect(px - 6, py - 24, pw + 12, ph + 32, 10, 10);
                g.drawImage(spec.propDetailImage(), px, py, pw, ph, null);
                g.setColor(new Color(250, 204, 21));
                g.setStroke(new BasicStroke(2.0f));
                g.drawRoundRect(px - 6, py - 24, pw + 12, ph + 32, 10, 10);
                g.setFont(selectCjkFont(Font.BOLD, 12));
                g.drawString("PROP: " + safeText(spec.propLabel(), "DETAIL"), px + 4, py - 7);
                zones.add(new AntiBleedZone(safeText(spec.propLabel(), "PROP"), "PROP_DETAIL", px, py, pw, ph));
            }

            // 顶部元数据条
            g.setColor(new Color(10, 15, 28, 210));
            g.fillRect(0, 0, PLATE_W, 50);
            g.setColor(Color.WHITE);
            g.setFont(selectCjkFont(Font.BOLD, 18));
            g.drawString(safeText(spec.plateKind(), "HEAD PLATE") + " · " + safeText(spec.shotHeader(), "SHOT"), 24, 32);
            if (spec.colorTempTag() != null && !spec.colorTempTag().isBlank()) {
                g.setColor(new Color(253, 224, 71));
                g.setFont(new Font(Font.MONOSPACED, Font.BOLD, 13));
                g.drawString("TEMP: " + spec.colorTempTag().trim(), PLATE_W - 220, 31);
            }

            // 底部防串脸说明
            g.setColor(new Color(203, 213, 225));
            g.setFont(selectCjkFont(Font.PLAIN, 13));
            g.drawString("ANTI-BLEED ZONE LOCKED · " + zones.size() + " REFERENCE SLOT(S) BOUND", 24, PLATE_H - 24);
        } finally {
            g.dispose();
        }
        ImageIO.write(canvas, "png", outPng.toFile());
        return zones;
    }

    public void extractFrameAtMsPng(Path videoFile, long timestampMs, Path outPng) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        long safeMs = Math.max(0L, timestampMs);
        String sec = formatSec(safeMs / 1000.0);
        mediaHelper.runFfmpeg(List.of(
                "-ss", sec,
                "-i", videoFile.toAbsolutePath().toString(),
                "-frames:v", "1",
                "-f", "image2",
                outPng.toAbsolutePath().toString()), 45);
        if (!Files.exists(outPng) || Files.size(outPng) == 0L) {
            mediaHelper.runFfmpeg(List.of(
                    "-sseof", "-0.12",
                    "-i", videoFile.toAbsolutePath().toString(),
                    "-frames:v", "1",
                    "-f", "image2",
                    outPng.toAbsolutePath().toString()), 45);
        }
        if (!Files.exists(outPng) || Files.size(outPng) == 0L) {
            throw new IOException("未能从源视频提取有效锚点帧");
        }
    }

    public void executeSubShotSurgerySplice(SurgerySpliceSpec spec, Path outMp4) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        if (spec.keepRanges() == null || spec.keepRanges().isEmpty()) {
            throw SupervisionException.invalid("至少需要一个保留区间 keepRanges");
        }
        int w = ensureEven(Math.max(160, spec.targetWidth()));
        int h = ensureEven(Math.max(120, spec.targetHeight()));
        int fps = Math.max(12, Math.min(60, spec.fps()));
        boolean srcHasAudio = spec.sourceProbe().hasAudio();
        String strategy = spec.strategy().toUpperCase(Locale.ROOT);

        List<Path> tempSegments = new ArrayList<>();
        try {
            double speed = clamp(spec.speedFactor(), 0.5, 2.0);
            for (int i = 0; i < spec.keepRanges().size(); i++) {
                TimeRangeMs range = spec.keepRanges().get(i);
                double startSec = range.startMs() / 1000.0;
                double durSec = Math.max(0.08, (range.endMs() - range.startMs()) / 1000.0);
                Path seg = Files.createTempFile("afv-p4a-seg-", ".mp4");
                tempSegments.add(seg);
                boolean applySpeed = "SPEED_RAMP_TRIM".equals(strategy) && Math.abs(speed - 1.0) > 0.02;
                double outDur = applySpeed ? durSec / speed : durSec;
                List<String> args = new ArrayList<>(List.of(
                        "-ss", formatSec(startSec),
                        "-t", formatSec(durSec),
                        "-i", spec.sourceVideo().toAbsolutePath().toString()));
                String vFilter = String.format(Locale.ROOT,
                        "scale=%d:%d:force_original_aspect_ratio=decrease,pad=%d:%d:(ow-iw)/2:(oh-ih)/2,setsar=1,fps=%d%s,format=yuv420p",
                        w, h, w, h, fps,
                        applySpeed ? String.format(Locale.ROOT, ",setpts=PTS/%.4f", speed) : "");
                if (srcHasAudio) {
                    args.addAll(List.of("-vf", vFilter));
                    if (applySpeed) {
                        args.addAll(List.of("-af", buildAtempoChain(speed)));
                    }
                    args.addAll(List.of(
                            "-ar", "48000", "-ac", "2",
                            "-c:v", "libx264", "-preset", "ultrafast", "-crf", "20",
                            "-c:a", "aac", "-b:a", "128k",
                            "-shortest", seg.toAbsolutePath().toString()));
                } else {
                    args.addAll(List.of(
                            "-f", "lavfi", "-t", formatSec(outDur),
                            "-i", "anullsrc=channel_layout=stereo:sample_rate=48000",
                            "-filter_complex", "[0:v]" + vFilter + "[vout]",
                            "-map", "[vout]", "-map", "1:a",
                            "-c:v", "libx264", "-preset", "ultrafast", "-crf", "20",
                            "-c:a", "aac", "-b:a", "128k",
                            "-shortest", seg.toAbsolutePath().toString()));
                }
                mediaHelper.runFfmpeg(args, 60);

                // 在保留段之间或末尾插入桥接片段
                boolean isLast = (i == spec.keepRanges().size() - 1);
                if ("MID_IMPACT_MASK_BRIDGE".equals(strategy) && !isLast) {
                    Path flashSeg = Files.createTempFile("afv-p4a-flash-", ".mp4");
                    tempSegments.add(flashSeg);
                    buildImpactMaskBridgeClip(spec.anchorFramePng(), w, h, fps, flashSeg);
                } else if ("TAIL_BRIDGE_GEN".equals(strategy) && isLast && spec.bridgeClipFile() != null) {
                    Path bridgeSeg = Files.createTempFile("afv-p4a-bridge-", ".mp4");
                    tempSegments.add(bridgeSeg);
                    normalizeClipForConcat(spec.bridgeClipFile(), w, h, fps, bridgeSeg);
                } else if ("MID_IMPACT_MASK_BRIDGE".equals(strategy) && isLast && spec.bridgeClipFile() != null) {
                    Path bridgeSeg = Files.createTempFile("afv-p4a-bridge-", ".mp4");
                    tempSegments.add(bridgeSeg);
                    normalizeClipForConcat(spec.bridgeClipFile(), w, h, fps, bridgeSeg);
                }
            }

            if (tempSegments.size() == 1 && "MID_IMPACT_MASK_BRIDGE".equals(strategy) && spec.anchorFramePng() != null) {
                Path flashSeg = Files.createTempFile("afv-p4a-flash-", ".mp4");
                tempSegments.add(flashSeg);
                buildImpactMaskBridgeClip(spec.anchorFramePng(), w, h, fps, flashSeg);
            }

            concatNormalizedMp4Segments(tempSegments, outMp4);
        } finally {
            for (Path seg : tempSegments) {
                mediaHelper.deleteQuietly(seg);
            }
        }
    }

    public void renderMangaFxOverlayPng(int width, int height, MangaFxOverlaySpec spec, Path outPng)
            throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        BufferedImage overlay = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = overlay.createGraphics();
        try {
            applyHints(g);
            String speedline = spec.speedlineStyle() == null ? "NONE" : spec.speedlineStyle().toUpperCase(Locale.ROOT);
            if ("RADIAL_FOCUS".equals(speedline)) {
                drawRadialFocusLines(g, width, height);
            } else if ("DIRECTIONAL_RUSH".equals(speedline)) {
                drawDirectionalRushLines(g, width, height);
            }

            String layout = spec.panelLayout() == null ? "FULL" : spec.panelLayout().toUpperCase(Locale.ROOT);
            drawPanelBorders(g, width, height, layout);

            if (spec.onomatopoeiaItems() != null) {
                for (OnomatopoeiaItem item : spec.onomatopoeiaItems()) {
                    if (item == null || item.text() == null || item.text().isBlank()) {
                        continue;
                    }
                    drawOnomatopoeiaText(g, width, height, item);
                }
            }
        } finally {
            g.dispose();
        }
        ImageIO.write(overlay, "png", outPng.toFile());
    }

    public void renderDiagonalMaskPng(int width, int height, Path outPng) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        BufferedImage mask = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D g = mask.createGraphics();
        try {
            g.setColor(Color.BLACK);
            g.fillRect(0, 0, width, height);
            g.setColor(Color.WHITE);
            Polygon rightHalf = new Polygon(
                    new int[]{(int) Math.round(width * 0.58), width, width, (int) Math.round(width * 0.42)},
                    new int[]{0, 0, height, height},
                    4);
            g.fillPolygon(rightHalf);
        } finally {
            g.dispose();
        }
        ImageIO.write(mask, "png", outPng.toFile());
    }

    public void renderMangaFxVideo(MangaFxRenderSpec spec, Path outMp4) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        int w = ensureEven(Math.max(320, spec.width()));
        int h = ensureEven(Math.max(180, spec.height()));
        int fps = Math.max(12, Math.min(60, spec.fps()));
        double durationSec = Math.max(0.5, spec.sourceProbe().durationSec());
        String layout = spec.panelLayout() == null ? "FULL" : spec.panelLayout().toUpperCase(Locale.ROOT);

        Path overlayPng = Files.createTempFile("afv-p4a-fx-overlay-", ".png");
        Path diagMaskPng = Files.createTempFile("afv-p4a-fx-mask-", ".png");
        try {
            renderMangaFxOverlayPng(w, h, new MangaFxOverlaySpec(
                    layout, spec.speedlineStyle(), spec.onomatopoeiaItems()), overlayPng);

            List<String> args = new ArrayList<>();
            args.addAll(List.of("-i", spec.sourceVideo().toAbsolutePath().toString()));
            int nextIdx = 1;
            int overlayIdx;
            int diagMaskIdx = -1;
            List<Integer> partnerIndices = new ArrayList<>();
            for (int i = 0; i < spec.partnerMediaFiles().size() && i < 2; i++) {
                boolean isVideo = i < spec.partnerIsVideo().size() && Boolean.TRUE.equals(spec.partnerIsVideo().get(i));
                if (isVideo) {
                    args.addAll(List.of("-i", spec.partnerMediaFiles().get(i).toAbsolutePath().toString()));
                } else {
                    args.addAll(List.of("-loop", "1", "-t", formatSec(durationSec),
                            "-i", spec.partnerMediaFiles().get(i).toAbsolutePath().toString()));
                }
                partnerIndices.add(nextIdx++);
            }
            if ("DUAL_DIAGONAL_CLASH".equals(layout) && !partnerIndices.isEmpty()) {
                renderDiagonalMaskPng(w, h, diagMaskPng);
                args.addAll(List.of("-i", diagMaskPng.toAbsolutePath().toString()));
                diagMaskIdx = nextIdx++;
            }
            args.addAll(List.of("-i", overlayPng.toAbsolutePath().toString()));
            overlayIdx = nextIdx;

            StringBuilder fc = new StringBuilder();
            String currentLabel;
            if ("TRIPLE_STEP_ZOOM".equals(layout)) {
                int panelW = ensureEven(w / 3);
                int pA = partnerIndices.isEmpty() ? -1 : partnerIndices.getFirst();
                int pB = partnerIndices.size() >= 2 ? partnerIndices.get(1) : pA;
                if (pA < 0) {
                    fc.append(String.format(Locale.ROOT,
                            "[0:v]split=3[s1][s2][s3];"
                                    + "[s1]scale=%d:%d:force_original_aspect_ratio=increase,crop=%d:%d,setsar=1,fps=%d[t1];"
                                    + "[s2]scale=%d:%d:force_original_aspect_ratio=increase,crop=%d:%d,setsar=1,fps=%d[t2];"
                                    + "[s3]scale=%d:%d:force_original_aspect_ratio=increase,crop=%d:%d,setsar=1,fps=%d[t3];"
                                    + "[t1][t2][t3]hstack=inputs=3,format=rgba[comp];",
                            panelW, h, panelW, h, fps,
                            panelW, h, panelW, h, fps,
                            w - panelW * 2, h, w - panelW * 2, h, fps));
                } else if (partnerIndices.size() < 2) {
                    fc.append(String.format(Locale.ROOT,
                            "[0:v]scale=%d:%d:force_original_aspect_ratio=increase,crop=%d:%d,setsar=1,fps=%d[t1];"
                                    + "[%d:v]split=2[pa1][pa2];"
                                    + "[pa1]scale=%d:%d:force_original_aspect_ratio=increase,crop=%d:%d,setsar=1,fps=%d[t2];"
                                    + "[pa2]scale=%d:%d:force_original_aspect_ratio=increase,crop=%d:%d,setsar=1,fps=%d[t3];"
                                    + "[t1][t2][t3]hstack=inputs=3,format=rgba[comp];",
                            panelW, h, panelW, h, fps,
                            pA,
                            panelW, h, panelW, h, fps,
                            w - panelW * 2, h, w - panelW * 2, h, fps));
                } else {
                    fc.append(String.format(Locale.ROOT,
                            "[0:v]scale=%d:%d:force_original_aspect_ratio=increase,crop=%d:%d,setsar=1,fps=%d[t1];"
                                    + "[%d:v]scale=%d:%d:force_original_aspect_ratio=increase,crop=%d:%d,setsar=1,fps=%d[t2];"
                                    + "[%d:v]scale=%d:%d:force_original_aspect_ratio=increase,crop=%d:%d,setsar=1,fps=%d[t3];"
                                    + "[t1][t2][t3]hstack=inputs=3,format=rgba[comp];",
                            panelW, h, panelW, h, fps,
                            pA, panelW, h, panelW, h, fps,
                            pB, w - panelW * 2, h, w - panelW * 2, h, fps));
                }
                currentLabel = "comp";
            } else {
                fc.append(String.format(Locale.ROOT,
                        "[0:v]scale=%d:%d:force_original_aspect_ratio=increase,crop=%d:%d,setsar=1,fps=%d,format=rgba[base];",
                        w, h, w, h, fps));
                currentLabel = "base";
                if ("DUAL_DIAGONAL_CLASH".equals(layout) && !partnerIndices.isEmpty() && diagMaskIdx >= 0) {
                    int p0 = partnerIndices.getFirst();
                    fc.append(String.format(Locale.ROOT,
                            "[%d:v]scale=%d:%d:force_original_aspect_ratio=increase,crop=%d:%d,setsar=1,fps=%d,format=rgba[p0];",
                            p0, w, h, w, h, fps));
                    fc.append(String.format(Locale.ROOT,
                            "[%d:v]scale=%d:%d,format=gray[msk];", diagMaskIdx, w, h));
                    fc.append("[p0][msk]alphamerge[p0m];");
                    fc.append("[base][p0m]overlay=0:0:shortest=1[comp];");
                    currentLabel = "comp";
                } else if ("INSET_REACTION_PIP".equals(layout) && !partnerIndices.isEmpty()) {
                    int pipW = ensureEven(w / 3);
                    int pipH = ensureEven(h / 3);
                    int p0 = partnerIndices.getFirst();
                    fc.append(String.format(Locale.ROOT,
                            "[%d:v]scale=%d:%d:force_original_aspect_ratio=increase,crop=%d:%d,setsar=1,fps=%d[pip];",
                            p0, pipW, pipH, pipW, pipH, fps));
                    fc.append(String.format(Locale.ROOT,
                            "[base][pip]overlay=%d:%d:shortest=1[comp];", w - pipW - 22, 22));
                    currentLabel = "comp";
                }
            }

            List<String> postFilters = new ArrayList<>();
            String lutFilter = buildMoodLutFilter(spec.moodLutPreset());
            if (lutFilter != null) {
                postFilters.add(lutFilter);
            }
            if (spec.impactFlashes() != null) {
                for (ImpactFlashFrame flash : spec.impactFlashes()) {
                    int s = Math.max(0, flash.startFrame());
                    int e = Math.max(s, Math.min(100000, flash.endFrame()));
                    String filter = flash.invert()
                            ? String.format(Locale.ROOT, "negate=enable='between(n,%d,%d)'", s, e)
                            : String.format(Locale.ROOT, "eq=contrast=2.2:saturation=0:enable='between(n,%d,%d)'", s, e);
                    postFilters.add(filter);
                }
            }
            if (spec.shakeSegments() != null && !spec.shakeSegments().isEmpty()) {
                ShakeSegment seg = spec.shakeSegments().getFirst();
                int amp = Math.max(2, Math.min(24, seg.amplitudePx()));
                double freq = clamp(seg.frequencyHz(), 5.0, 80.0);
                double st = Math.max(0.0, seg.startSec());
                double en = Math.max(st + 0.05, seg.endSec());
                int pad = amp + 4;
                postFilters.add(String.format(Locale.ROOT, "scale=%d:%d", w + pad * 2, h + pad * 2));
                postFilters.add(String.format(Locale.ROOT,
                        "crop=%d:%d:'if(between(t\\,%.3f\\,%.3f)\\,%d+trunc(sin(t*%.2f)*%d)\\,%d)':'if(between(t\\,%.3f\\,%.3f)\\,%d+trunc(cos(t*%.2f)*%d)\\,%d)'",
                        w, h, st, en, pad, freq, amp, pad, st, en, pad, freq * 0.87, amp, pad));
            }

            if (!postFilters.isEmpty()) {
                fc.append("[").append(currentLabel).append("]")
                        .append(String.join(",", postFilters))
                        .append("[styled];");
                currentLabel = "styled";
            }

            fc.append(String.format(Locale.ROOT,
                    "[%s][%d:v]overlay=0:0:eof_action=repeat,format=yuv420p[vout]",
                    currentLabel, overlayIdx));

            args.addAll(List.of("-filter_complex", fc.toString(), "-map", "[vout]"));
            if (spec.sourceProbe().hasAudio()) {
                args.addAll(List.of("-map", "0:a?", "-c:a", "aac", "-b:a", "128k"));
            }
            args.addAll(List.of(
                    "-t", formatSec(durationSec),
                    "-c:v", "libx264", "-preset", "ultrafast", "-crf", "20",
                    "-movflags", "+faststart",
                    outMp4.toAbsolutePath().toString()));
            mediaHelper.runFfmpeg(args, 90);
        } finally {
            mediaHelper.deleteQuietly(overlayPng);
            mediaHelper.deleteQuietly(diagMaskPng);
        }
    }

    public VocalAudioMetrics analyzeVocalAudioMetrics(Path audioFile) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        Path pcmFile = Files.createTempFile("afv-p4a-pcm-", ".s16le");
        try {
            mediaHelper.runFfmpeg(List.of(
                    "-i", audioFile.toAbsolutePath().toString(),
                    "-vn", "-ac", "1", "-ar", String.valueOf(PCM_SAMPLE_RATE),
                    "-f", "s16le", pcmFile.toAbsolutePath().toString()), 45);
            return computeVocalMetricsFromPcm16le(Files.readAllBytes(pcmFile));
        } finally {
            mediaHelper.deleteQuietly(pcmFile);
        }
    }

    public VocalAudioMetrics computeVocalMetricsFromPcm16le(byte[] pcmBytes) {
        int sampleCount = pcmBytes.length / 2;
        if (sampleCount == 0) {
            return new VocalAudioMetrics(-96.0, -96.0, 0.0, 1.0, 0);
        }
        ByteBuffer buf = ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN);
        double sumSq = 0.0;
        double peak = 0.0;
        int silentBins = 0;
        int totalBins = 0;
        for (int start = 0; start < sampleCount; start += SAMPLES_PER_BIN) {
            int end = Math.min(sampleCount, start + SAMPLES_PER_BIN);
            double binSumSq = 0.0;
            for (int i = start; i < end; i++) {
                double norm = buf.getShort(i * 2) / 32768.0;
                double abs = Math.abs(norm);
                sumSq += norm * norm;
                binSumSq += norm * norm;
                if (abs > peak) {
                    peak = abs;
                }
            }
            double binRms = Math.sqrt(binSumSq / Math.max(1, end - start));
            totalBins++;
            if (binRms < 0.01) {
                silentBins++;
            }
        }
        double rms = Math.sqrt(sumSq / sampleCount);
        double rmsDb = toDbfs(rms);
        double peakDb = toDbfs(peak);
        double dynRange = Math.max(0.0, round2(peakDb - rmsDb));
        double silenceRatio = totalBins == 0 ? 1.0 : round3((double) silentBins / totalBins);
        int durationMs = (int) Math.round(sampleCount * 1000.0 / PCM_SAMPLE_RATE);
        return new VocalAudioMetrics(round2(rmsDb), round2(peakDb), dynRange, silenceRatio, durationMs);
    }

    public void processVocalLineAudio(VocalProcessSpec spec, Path srcAudio, Path outWav) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        double pace = clamp(spec.paceMultiplier(), 0.75, 1.35);
        double wet = clamp(spec.reverbWetRatio(), 0.0, 1.0);
        int hp = Math.max(20, Math.min(4000, spec.highpassHz()));
        int lp = Math.max(hp + 200, Math.min(20000, spec.lowpassHz()));
        double gainDb = clamp(spec.distanceAttenuationDb(), -30.0, 12.0);
        String preset = spec.forceInnerOsEthereal()
                ? "INNER_OS_ETHEREAL"
                : (spec.spacePreset() == null ? "DRY_STUDIO" : spec.spacePreset().toUpperCase(Locale.ROOT));

        List<String> af = new ArrayList<>();
        if (Math.abs(pace - 1.0) > 0.01) {
            af.add(String.format(Locale.ROOT, "atempo=%.4f", pace));
        }
        switch (preset) {
            case "SMALL_ROOM" -> {
                double d1 = round2(Math.max(0.05, Math.min(0.45, 0.22 * (wet > 0 ? wet * 2.0 : 1.0))));
                double d2 = round2(Math.max(0.03, d1 * 0.55));
                af.add(String.format(Locale.ROOT, "aecho=0.8:0.7:35|70:%.2f|%.2f", d1, d2));
            }
            case "GRAND_HALL" -> {
                double factor = wet > 0 ? clamp(wet * 1.4, 0.3, 1.2) : 1.0;
                af.add(String.format(Locale.ROOT, "aecho=0.8:0.78:90|180|290:%.2f|%.2f|%.2f",
                        clamp(0.35 * factor, 0.05, 0.55),
                        clamp(0.24 * factor, 0.04, 0.45),
                        clamp(0.16 * factor, 0.03, 0.35)));
            }
            case "CAVE_ECHO" -> {
                double factor = wet > 0 ? clamp(wet * 1.5, 0.3, 1.3) : 1.0;
                af.add(String.format(Locale.ROOT, "aecho=0.8:0.84:160|320|480:%.2f|%.2f|%.2f",
                        clamp(0.45 * factor, 0.08, 0.60),
                        clamp(0.32 * factor, 0.06, 0.48),
                        clamp(0.20 * factor, 0.04, 0.36)));
            }
            case "INNER_OS_ETHEREAL" -> {
                hp = Math.max(hp, 180);
                lp = Math.min(lp, 6500);
                af.add("aecho=0.8:0.88:60|140|260:0.42|0.30|0.22");
            }
            case "TELEPATHY_BANDPASS" -> {
                hp = Math.max(hp, 350);
                lp = Math.min(lp, 3000);
                af.add("aecho=0.8:0.72:45|95:0.25|0.15");
            }
            case "OUTDOOR_OPEN" -> {
                hp = Math.max(hp, 120);
                lp = Math.min(lp, 12000);
            }
            default -> {
                // DRY_STUDIO
            }
        }
        af.add("highpass=f=" + hp);
        af.add("lowpass=f=" + lp);
        if (Math.abs(gainDb) > 0.05) {
            af.add(String.format(Locale.ROOT, "volume=%.2fdB", gainDb));
        }
        mediaHelper.runFfmpeg(List.of(
                "-i", srcAudio.toAbsolutePath().toString(),
                "-vn", "-af", String.join(",", af),
                "-ar", "48000", "-ac", "2", "-c:a", "pcm_s16le",
                outWav.toAbsolutePath().toString()), 45);
    }

    public void renderTableReadMix(List<TableReadClip> clips, Path outAudio, Path optionalOutVideo,
                                   int width, int height) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        if (clips == null || clips.isEmpty()) {
            throw SupervisionException.invalid("Table Read 渲染至少需要 1 条含音频的对白表演谱");
        }
        List<String> args = new ArrayList<>();
        StringBuilder fc = new StringBuilder();
        for (int i = 0; i < clips.size(); i++) {
            TableReadClip clip = clips.get(i);
            args.addAll(List.of("-i", clip.audioFile().toAbsolutePath().toString()));
            long delayMs = Math.max(0L, clip.startMs());
            fc.append(String.format(Locale.ROOT,
                    "[%d:a]aresample=48000,aformat=channel_layouts=stereo,adelay=%d|%d[a%d];",
                    i, delayMs, delayMs, i));
        }
        for (int i = 0; i < clips.size(); i++) {
            fc.append("[a").append(i).append("]");
        }
        if (clips.size() == 1) {
            fc.append("alimiter=limit=0.95[aout]");
        } else {
            fc.append(String.format(Locale.ROOT,
                    "amix=inputs=%d:duration=longest:dropout_transition=0:normalize=0,alimiter=limit=0.95[aout]",
                    clips.size()));
        }
        args.addAll(List.of(
                "-filter_complex", fc.toString(),
                "-map", "[aout]",
                "-c:a", "aac", "-b:a", "192k",
                outAudio.toAbsolutePath().toString()));
        mediaHelper.runFfmpeg(args, 90);

        if (optionalOutVideo != null) {
            Path frameClip = clips.stream()
                    .map(TableReadClip::optionalFrameImage)
                    .filter(p -> p != null && Files.exists(p))
                    .findFirst()
                    .orElse(null);
            if (frameClip != null) {
                int w = ensureEven(Math.max(320, width));
                int h = ensureEven(Math.max(180, height));
                mediaHelper.runFfmpeg(List.of(
                        "-loop", "1", "-i", frameClip.toAbsolutePath().toString(),
                        "-i", outAudio.toAbsolutePath().toString(),
                        "-vf", String.format(Locale.ROOT,
                                "scale=%d:%d:force_original_aspect_ratio=decrease,pad=%d:%d:(ow-iw)/2:(oh-ih)/2,setsar=1,format=yuv420p",
                                w, h, w, h),
                        "-c:v", "libx264", "-tune", "stillimage", "-preset", "ultrafast",
                        "-c:a", "copy", "-shortest", "-movflags", "+faststart",
                        optionalOutVideo.toAbsolutePath().toString()), 90);
            }
        }
    }

    private void buildImpactMaskBridgeClip(Path anchorFramePng, int w, int h, int fps, Path outMp4)
            throws IOException {
        Path tmpPng = null;
        try {
            Path inputPng = anchorFramePng;
            if (inputPng == null || !Files.exists(inputPng)) {
                tmpPng = Files.createTempFile("afv-p4a-impact-src-", ".png");
                BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
                Graphics2D g = img.createGraphics();
                try {
                    g.setColor(new Color(20, 20, 26));
                    g.fillRect(0, 0, w, h);
                    drawRadialFocusLines(g, w, h);
                } finally {
                    g.dispose();
                }
                ImageIO.write(img, "png", tmpPng.toFile());
                inputPng = tmpPng;
            }
            mediaHelper.runFfmpeg(List.of(
                    "-loop", "1", "-t", "0.35",
                    "-i", inputPng.toAbsolutePath().toString(),
                    "-f", "lavfi", "-t", "0.35",
                    "-i", "anullsrc=channel_layout=stereo:sample_rate=48000",
                    "-filter_complex", String.format(Locale.ROOT,
                            "[0:v]scale=%d:%d:force_original_aspect_ratio=increase,crop=%d:%d,setsar=1,fps=%d,"
                                    + "eq=contrast=2.4:saturation=0,negate=enable='between(n,0,2)',format=yuv420p[vout]",
                            w, h, w, h, fps),
                    "-map", "[vout]", "-map", "1:a",
                    "-c:v", "libx264", "-preset", "ultrafast", "-crf", "20",
                    "-c:a", "aac", "-b:a", "128k",
                    "-shortest", outMp4.toAbsolutePath().toString()), 45);
        } finally {
            mediaHelper.deleteQuietly(tmpPng);
        }
    }

    private void normalizeClipForConcat(Path clipFile, int w, int h, int fps, Path outMp4) throws IOException {
        Phase2aManagedMediaHelper.ProbeSummary probe = mediaHelper.probeFile(clipFile);
        double dur = Math.max(0.1, probe.durationSec());
        String vf = String.format(Locale.ROOT,
                "scale=%d:%d:force_original_aspect_ratio=decrease,pad=%d:%d:(ow-iw)/2:(oh-ih)/2,setsar=1,fps=%d,format=yuv420p",
                w, h, w, h, fps);
        if (probe.hasAudio()) {
            mediaHelper.runFfmpeg(List.of(
                    "-i", clipFile.toAbsolutePath().toString(),
                    "-vf", vf,
                    "-ar", "48000", "-ac", "2",
                    "-c:v", "libx264", "-preset", "ultrafast", "-crf", "20",
                    "-c:a", "aac", "-b:a", "128k",
                    outMp4.toAbsolutePath().toString()), 60);
        } else {
            mediaHelper.runFfmpeg(List.of(
                    "-i", clipFile.toAbsolutePath().toString(),
                    "-f", "lavfi", "-t", formatSec(dur),
                    "-i", "anullsrc=channel_layout=stereo:sample_rate=48000",
                    "-filter_complex", "[0:v]" + vf + "[vout]",
                    "-map", "[vout]", "-map", "1:a",
                    "-c:v", "libx264", "-preset", "ultrafast", "-crf", "20",
                    "-c:a", "aac", "-b:a", "128k",
                    "-shortest", outMp4.toAbsolutePath().toString()), 60);
        }
    }

    private void concatNormalizedMp4Segments(List<Path> segments, Path outMp4) throws IOException {
        Path listFile = Files.createTempFile("afv-p4a-concat-", ".txt");
        try {
            StringBuilder sb = new StringBuilder();
            for (Path seg : segments) {
                String escaped = seg.toAbsolutePath().toString().replace("'", "'\\''");
                sb.append("file '").append(escaped).append("'\n");
            }
            Files.writeString(listFile, sb.toString());
            mediaHelper.runFfmpeg(List.of(
                    "-f", "concat", "-safe", "0",
                    "-i", listFile.toAbsolutePath().toString(),
                    "-c:v", "libx264", "-preset", "ultrafast", "-crf", "20",
                    "-pix_fmt", "yuv420p",
                    "-c:a", "aac", "-b:a", "128k",
                    "-movflags", "+faststart",
                    outMp4.toAbsolutePath().toString()), 90);
        } finally {
            mediaHelper.deleteQuietly(listFile);
        }
    }

    private String buildMoodLutFilter(String preset) {
        if (preset == null) {
            return null;
        }
        return switch (preset.toUpperCase(Locale.ROOT)) {
            case "MEMORY_DESAT_COOL" -> "eq=saturation=0.35:contrast=1.08,colorbalance=bs=0.14:bm=0.08:rs=-0.08";
            case "AWAKEN_CRIMSON_CONTRAST" ->
                    "eq=contrast=1.28:saturation=1.35:brightness=-0.03,colorbalance=rm=0.16:rh=0.18:bm=-0.08";
            case "DREAM_SOFT_BLOOM" -> "gblur=sigma=1.2,eq=brightness=0.06:contrast=0.92:saturation=1.10";
            default -> null;
        };
    }

    private String buildAtempoChain(double speed) {
        return String.format(Locale.ROOT, "atempo=%.4f", clamp(speed, 0.5, 2.0));
    }

    private void drawRadialFocusLines(Graphics2D g, int w, int h) {
        double cx = w / 2.0;
        double cy = h / 2.0;
        double maxR = Math.hypot(cx, cy) * 1.1;
        double innerRx = w * 0.28;
        double innerRy = h * 0.28;
        int rays = 64;
        for (int i = 0; i < rays; i++) {
            double ang = (2.0 * Math.PI * i) / rays;
            double spread = (i % 3 == 0) ? 0.022 : 0.011;
            double rStart = 1.0 + (i % 4) * 0.08;
            int x1 = (int) Math.round(cx + Math.cos(ang) * innerRx * rStart);
            int y1 = (int) Math.round(cy + Math.sin(ang) * innerRy * rStart);
            int x2 = (int) Math.round(cx + Math.cos(ang - spread) * maxR);
            int y2 = (int) Math.round(cy + Math.sin(ang - spread) * maxR);
            int x3 = (int) Math.round(cx + Math.cos(ang + spread) * maxR);
            int y3 = (int) Math.round(cy + Math.sin(ang + spread) * maxR);
            g.setColor(i % 2 == 0 ? new Color(255, 255, 255, 190) : new Color(10, 10, 16, 175));
            g.fillPolygon(new Polygon(new int[]{x1, x2, x3}, new int[]{y1, y2, y3}, 3));
        }
    }

    private void drawDirectionalRushLines(Graphics2D g, int w, int h) {
        g.setStroke(new BasicStroke(3.0f));
        for (int i = 0; i < 36; i++) {
            int y = (int) Math.round((h / 36.0) * i);
            int len = 90 + (i % 5) * 45;
            boolean left = (i % 2 == 0);
            g.setColor(i % 3 == 0 ? new Color(255, 255, 255, 175) : new Color(15, 23, 42, 160));
            if (left) {
                g.drawLine(0, y, len, y + 6);
            } else {
                g.drawLine(w - len, y + 6, w, y);
            }
        }
    }

    private void drawPanelBorders(Graphics2D g, int w, int h, String layout) {
        if ("DUAL_DIAGONAL_CLASH".equals(layout)) {
            g.setColor(Color.BLACK);
            g.setStroke(new BasicStroke(16.0f));
            g.drawLine((int) Math.round(w * 0.58), 0, (int) Math.round(w * 0.42), h);
            g.setColor(Color.WHITE);
            g.setStroke(new BasicStroke(4.0f));
            g.drawLine((int) Math.round(w * 0.58), 0, (int) Math.round(w * 0.42), h);
            g.setColor(Color.BLACK);
            g.setStroke(new BasicStroke(10.0f));
            g.drawRect(5, 5, w - 10, h - 10);
        } else if ("TRIPLE_STEP_ZOOM".equals(layout)) {
            int pw = w / 3;
            g.setColor(Color.BLACK);
            g.setStroke(new BasicStroke(12.0f));
            g.drawLine(pw, 0, pw, h);
            g.drawLine(pw * 2, 0, pw * 2, h);
            g.drawRect(5, 5, w - 10, h - 10);
        } else if ("INSET_REACTION_PIP".equals(layout)) {
            int pipW = ensureEven(w / 3);
            int pipH = ensureEven(h / 3);
            int px = w - pipW - 22;
            int py = 22;
            g.setColor(Color.BLACK);
            g.setStroke(new BasicStroke(8.0f));
            g.drawRoundRect(px - 2, py - 2, pipW + 4, pipH + 4, 8, 8);
            g.setColor(Color.WHITE);
            g.setStroke(new BasicStroke(2.5f));
            g.drawRoundRect(px - 4, py - 4, pipW + 8, pipH + 8, 10, 10);
        }
    }

    private void drawOnomatopoeiaText(Graphics2D g, int w, int h, OnomatopoeiaItem item) {
        String text = item.text().trim();
        if (text.length() > 16) {
            text = text.substring(0, 16);
        }
        int fontSize = Math.max(24, Math.min(140, item.fontSize() > 0 ? item.fontSize() : 64));
        int x = (int) Math.round(clamp(item.xRatio(), 0.08, 0.92) * w);
        int y = (int) Math.round(clamp(item.yRatio(), 0.12, 0.90) * h);
        double angle = clamp(item.angleDeg(), -45.0, 45.0);
        Color fillColor = parseHexColor(item.colorHex(), new Color(250, 204, 21));

        AffineTransform prev = g.getTransform();
        try {
            g.translate(x, y);
            g.rotate(Math.toRadians(angle));
            Font font = selectCjkFont(Font.BOLD, fontSize);
            g.setFont(font);
            FontMetrics fm = g.getFontMetrics();
            int tw = fm.stringWidth(text);
            int tx = -tw / 2;
            int ty = fm.getAscent() / 2;

            Shape glyphShape = font.createGlyphVector(g.getFontRenderContext(), text).getOutline(tx, ty);
            // 偏移阴影
            g.translate(5, 5);
            g.setColor(new Color(0, 0, 0, 190));
            g.fill(glyphShape);
            g.translate(-5, -5);
            // 粗描边 + 填充
            g.setColor(new Color(15, 23, 42));
            g.setStroke(new BasicStroke(Math.max(5.0f, fontSize / 9.0f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(glyphShape);
            g.setColor(fillColor);
            g.fill(glyphShape);
        } finally {
            g.setTransform(prev);
        }
    }

    private void drawCover(Graphics2D g, BufferedImage img, int x, int y, int w, int h) {
        double srcRatio = img.getWidth() / (double) Math.max(1, img.getHeight());
        double dstRatio = w / (double) Math.max(1, h);
        int sx = 0;
        int sy = 0;
        int sw = img.getWidth();
        int sh = img.getHeight();
        if (srcRatio > dstRatio) {
            sw = (int) Math.round(sh * dstRatio);
            sx = (img.getWidth() - sw) / 2;
        } else {
            sh = (int) Math.round(sw / dstRatio);
            sy = (img.getHeight() - sh) / 2;
        }
        g.drawImage(img, x, y, x + w, y + h, sx, sy, sx + sw, sy + sh, null);
    }

    private Color resolveColorTempTint(String colorTempTag) {
        if (colorTempTag == null || colorTempTag.isBlank()) {
            return null;
        }
        String upper = colorTempTag.toUpperCase(Locale.ROOT);
        if (upper.contains("WARM") || upper.contains("3200") || upper.contains("GOLD") || upper.contains("SUNSET")) {
            return new Color(255, 168, 76, 36);
        }
        if (upper.contains("COOL") || upper.contains("6500") || upper.contains("NIGHT") || upper.contains("MOON")
                || upper.contains("RAIN") || upper.contains("BLUE")) {
            return new Color(56, 130, 220, 40);
        }
        if (upper.contains("CRIMSON") || upper.contains("BLOOD") || upper.contains("RED")) {
            return new Color(220, 38, 38, 38);
        }
        return null;
    }

    private Font selectCjkFont(int style, int size) {
        String[] candidates = {"PingFang SC", "Noto Sans CJK SC", "Microsoft YaHei", "Hiragino Sans GB", Font.SANS_SERIF};
        for (String name : candidates) {
            Font f = new Font(name, style, size);
            if (!"Dialog".equals(f.getFamily()) || Font.SANS_SERIF.equals(name)) {
                return f;
            }
        }
        return new Font(Font.SANS_SERIF, style, size);
    }

    private Color parseHexColor(String hex, Color fallback) {
        if (hex == null || hex.isBlank()) {
            return fallback;
        }
        String clean = hex.trim();
        if (clean.startsWith("#")) {
            clean = clean.substring(1);
        }
        if (!clean.matches("^[0-9a-fA-F]{6}$")) {
            return fallback;
        }
        return new Color(Integer.parseInt(clean, 16));
    }

    private Color accentColor(int idx) {
        Color[] palette = {
                new Color(56, 189, 248),
                new Color(244, 114, 182),
                new Color(52, 211, 153),
                new Color(251, 191, 36),
                new Color(167, 139, 250)
        };
        return palette[Math.abs(idx) % palette.length];
    }

    private void applyHints(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
    }

    private String safeText(String val, String fallback) {
        return (val == null || val.isBlank()) ? fallback : val.trim();
    }

    private double toDbfs(double amp) {
        if (amp <= 1e-5) {
            return -96.0;
        }
        return Math.max(-96.0, 20.0 * Math.log10(amp));
    }

    private int ensureEven(int value) {
        return value % 2 == 0 ? value : value + 1;
    }

    private String formatSec(double sec) {
        return String.format(Locale.ROOT, "%.3f", Math.max(0.0, sec));
    }

    private double clamp(double v, double min, double max) {
        if (!Double.isFinite(v)) {
            return min;
        }
        return Math.max(min, Math.min(max, v));
    }

    private double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private double round3(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }
}

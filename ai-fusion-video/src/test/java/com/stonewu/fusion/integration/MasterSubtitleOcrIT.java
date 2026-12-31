package com.stonewu.fusion.integration;

import com.stonewu.fusion.service.supervision.DeliveryQuality;
import com.stonewu.fusion.service.supervision.FrameSubtitleOcrVerifier;
import com.stonewu.fusion.service.supervision.phase3a.Phase3aMediaSignalHelper;
import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

class MasterSubtitleOcrIT {
    // 彩色天空、剪影建筑、斜向速度线和网点共同穿过半透明字幕底板，检验压缩后的真实识别。
    private Path texturedScene(Path temp) throws Exception {
        var canvas = new BufferedImage(1080, 1920, BufferedImage.TYPE_INT_RGB);
        var pen = canvas.createGraphics();
        try {
            pen.setPaint(new GradientPaint(0, 360, new Color(79, 48, 173), 1080, 1800, new Color(251, 148, 80)));
            pen.fillRect(0, 0, 1080, 1920);
            pen.setColor(new Color(255, 225, 143));
            pen.fillOval(500, 900, 540, 540);
            for (int x = 0; x < 1080; x += 70) {
                int top = 1200 + x * 11 % 480;
                pen.setColor(new Color(43, 41, 96));
                pen.fillRect(x, top, 60, 1920 - top);
                pen.setColor(new Color(122, 217, 246));
                for (int y = top + 12; y < 1920; y += 29) {
                    pen.fillRect(x + 9, y, 34, 8);
                }
            }
            pen.setColor(new Color(252, 185, 203, 135));
            for (int y = 800; y < 2400; y += 16) {
                pen.drawLine(0, y, 1080, y - 460);
                for (int x = 0; x < 1080; x += 18) {
                    pen.fillOval(x, y, 5, 5);
                }
            }
        } finally {
            pen.dispose();
        }
        var scene = temp.resolve("scene.png");
        ImageIO.write(canvas, "png", scene.toFile());
        return scene;
    }

    @Test
    void texturedBadgeAndMultilineSurviveH264ButClippingDoesNot(@TempDir Path temp) throws Exception {
        var painter = new Phase3aMediaSignalHelper(null);
        String ffmpeg = System.getProperty("test.ffmpeg.path", "ffmpeg");
        var reader = new FrameSubtitleOcrVerifier(ffmpeg, "tesseract", "chi_sim+eng");
        String line = "今天的天气很好我们一起去公园看花明天早上再一起去看日出";
        var region = painter.captionRegion(1080, 1920, line);
        Path scene = texturedScene(temp);
        Path overlay = temp.resolve("badge.png");
        Path video = temp.resolve("master.mp4");
        painter.renderSubtitleOverlayPng(1080, 1920, "林舟", line, "COMIC_CHARACTER_BADGE", 1, overlay);
        for (boolean clipped : List.of(false, true)) {
            String filter = clipped ? "[1:v]crop=iw:1660:0:0[cut];[0:v][cut]overlay" : "overlay";
            var encode = new ProcessBuilder(ffmpeg, "-nostdin", "-v", "error", "-y", "-loop", "1", "-i",
                    scene.toString(), "-i", overlay.toString(), "-filter_complex", filter,
                    "-c:v", "libx264", "-crf", "23", "-pix_fmt", "yuv420p", "-frames:v", "24", video.toString())
                    .inheritIO().start();
            assertThat(encode.waitFor(30, TimeUnit.SECONDS)).isTrue();
            assertThat(encode.exitValue()).isZero();
            var reading = reader.read(video, 500, region);
            System.out.println("纹理底板裁切 " + clipped + "，置信度 " + reading.confidence());
            if (!clipped) {
                assertThat(reading.confidence()).isGreaterThanOrEqualTo(.70);
                assertThat(DeliveryQuality.dialogue(line, Optional.of(line.replace("的", "地")), reading))
                        .as("同音字容错 %s", reading).isEqualTo(DeliveryQuality.PASS);
                assertThat(DeliveryQuality.dialogue(line, Optional.of("完全串台的错误台词"), reading))
                        .isEqualTo(DeliveryQuality.HARD_RED_IDENTITY_OR_VOICE_MISMATCH);
            }
            assertThat(DeliveryQuality.dialogue(line, Optional.of(line), reading)).as("纹理字幕 %s", reading)
                    .isEqualTo(clipped ? DeliveryQuality.HARD_RED_SUBTITLE_DEFECT : DeliveryQuality.PASS);
        }
    }

    @Test
    void actualBadgeAndWrappedChineseMustMatchEveryCharacter(@TempDir Path temp) throws Exception {
        var painter = new Phase3aMediaSignalHelper(null);
        String ffmpeg = System.getProperty("test.ffmpeg.path", "ffmpeg");
        var reader = new FrameSubtitleOcrVerifier(ffmpeg, "tesseract", "chi_sim+eng");
        String line = "今天的天气很好我们一起去公园看花明天早上再一起去看日出";
        var region = painter.captionRegion(1080, 1920, line);
        assertThat(region.h()).isGreaterThan(painter.captionRegion(1080, 1920, "早上好").h());
        var unavailable = new FrameSubtitleOcrVerifier(ffmpeg, "missing-ocr-engine", "chi_sim+eng");
        for (String actual : List.of(line, line.replace("明天", "昨天"), "")) {
            Path overlay = temp.resolve("badge.png");
            Path video = temp.resolve("master.mp4");
            painter.renderSubtitleOverlayPng(1080, 1920, "林舟", actual, "COMIC_CHARACTER_BADGE", 1, overlay);
            var encoder = new ProcessBuilder(ffmpeg, "-nostdin", "-v", "error", "-y", "-f", "lavfi", "-i",
                    "color=c=0x203040:s=1080x1920:r=24:d=1", "-i", overlay.toString(), "-filter_complex", "overlay",
                    "-c:v", "libx264", "-pix_fmt", "yuv420p", "-frames:v", "24", video.toString()).inheritIO().start();
            assertThat(encoder.waitFor(30, TimeUnit.SECONDS)).isTrue();
            assertThat(encoder.exitValue()).isZero();
            var reading = reader.read(video, 500, region);
            if (actual.equals(line)) {
                assertThat(DeliveryQuality.dialogue(line, Optional.of(line), unavailable.read(video, 500, region)))
                        .isEqualTo(DeliveryQuality.QC_UNVERIFIED_DEGRADED);
            }
            System.out.println("字幕样本字数 " + actual.length() + "，识别置信度 " + reading.confidence());
            if (!actual.isEmpty()) {
                assertThat(reading.text()).isEqualTo(actual);
            }
            assertThat(reading.confidence()).isNotNegative();
            assertThat(DeliveryQuality.dialogue(line, Optional.of(line), reading)).as("实测 %s", reading)
                    .isEqualTo(actual.equals(line) ? DeliveryQuality.PASS : DeliveryQuality.HARD_RED_SUBTITLE_DEFECT);
        }
    }
}

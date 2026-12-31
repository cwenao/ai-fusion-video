package com.stonewu.fusion.integration;

import com.stonewu.fusion.service.supervision.DeliveryQuality;
import com.stonewu.fusion.service.supervision.FrameSubtitleOcrVerifier;
import com.stonewu.fusion.service.supervision.phase3a.Phase3aMediaSignalHelper;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

class MasterSubtitleOcrIT {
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

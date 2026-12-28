package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.service.supervision.BoundedSelfHealService.Region;
import com.stonewu.fusion.service.supervision.SubtitleOcrVerifier.Verdict;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class SubtitleOcrVerifierTests {
    @Test
    void decodedFrameMustContainTheApprovedGlyphsInsideSafeArea(@TempDir Path temp) throws Exception {
        String ffmpeg = System.getProperty("test.ffmpeg.path", "ffmpeg");
        var verifier = new FrameSubtitleOcrVerifier(ffmpeg, "missing-ocr-engine", "eng");
        var safe = new Region(0.1, 0.7, 0.8, 0.2);
        var image = new BufferedImage(640, 400, BufferedImage.TYPE_INT_RGB);
        var pen = image.createGraphics();
        pen.drawImage(LocalCandidateRenderer.subtitle(512, 80, "HELLO"), 64, 280, null);
        pen.dispose();
        var png = temp.resolve("frame.png");
        ImageIO.write(image, "png", png.toFile());
        var mp4 = temp.resolve("caption.mp4");
        var encoder = new ProcessBuilder(ffmpeg, "-nostdin", "-v", "error", "-loop", "1", "-i", png.toString(),
                "-t", "1", "-pix_fmt", "yuv420p", mp4.toString()).inheritIO().start();
        assertThat(encoder.waitFor()).isZero();
        assertThat(verifier.verifyBurned(mp4, 500, safe, "HELLO")).isEqualTo(Verdict.PASS);
        assertThat(verifier.verifyBurned(mp4, 500, safe, "HEILO")).isEqualTo(Verdict.FAIL);
        assertThat(verifier.verifyBurned(mp4, 500, new Region(0, 0.7, 0.8, 0.2), "HELLO")).isEqualTo(Verdict.FAIL);
        assertThat(verifier.verifyBurned(mp4, 500, new Region(0.1, 0.2, 0.8, 0.2), "HELLO")).isEqualTo(Verdict.FAIL);
        assertThat(verifier.read(mp4, 500, safe).confidence()).isNegative();
    }
}

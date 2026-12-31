package com.stonewu.fusion.service.supervision;

import java.util.List;
import java.util.Optional;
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
    void tsvWithoutRecognizedWordsHasNoConfidence() {
        var blank = FrameSubtitleOcrVerifier.words(List.of("1\t1\t0\t0\t0\t0\t0\t0\t320\t180\t-1\t",
                "5\t1\t1\t1\t1\t1\t0\t0\t20\t20\t99\t "));
        assertThat(blank.text()).isEmpty();
        assertThat(blank.confidence()).isZero();
        var caption = FrameSubtitleOcrVerifier.words(List.of("5\t1\t1\t1\t1\t1\t0\t0\t20\t20\t90\t再见"));
        assertThat(caption.text()).isEqualTo("再见");
        assertThat(caption.confidence()).isEqualTo(0.9);
    }

    @Test
    void confidenceIsWeightedByCodePointsIncludingZeroScoreWords() {
        var reading = FrameSubtitleOcrVerifier.words(List.of(
                "5\t1\t1\t1\t1\t1\t0\t0\t20\t20\t96\t他走进了大门",
                "5\t1\t1\t1\t1\t2\t0\t0\t20\t20\t0\t𠮷"));
        assertThat(reading.text()).isEqualTo("他走进了大门𠮷");
        assertThat(reading.confidence()).isEqualTo(6 * .96 / 7);
        assertThat(DeliveryQuality.dialogue("她走进了大门𠮷", Optional.of("他走进了大门𠮷"), reading))
                .isEqualTo(DeliveryQuality.PASS);
    }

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

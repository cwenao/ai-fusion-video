package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.supervision.BoundedSelfHealService.Region;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Component
public class FrameSubtitleOcrVerifier implements SubtitleOcrVerifier {
    private final String ffmpeg;
    private final String engine;
    private final String language;

    public FrameSubtitleOcrVerifier(@Value("${video.compose.ffmpeg-path}") String ffmpeg,
                                    @Value("${app.supervision.ocr.command:tesseract}") String engine,
                                    @Value("${app.supervision.ocr.language:chi_sim+eng}") String language) {
        this.ffmpeg = ffmpeg;
        this.engine = engine;
        this.language = language;
    }

    private boolean safe(Region region) {
        return region.x() >= 0.05 && region.y() >= 0.05 && region.w() > 0 && region.h() > 0
                && region.x() + region.w() <= 0.950001 && region.y() + region.h() <= 0.950001;
    }

    private void run(List<String> command) throws IOException {
        Process process = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        try {
            if (!process.waitFor(20, TimeUnit.SECONDS) || process.exitValue() != 0) {
                throw new IOException("字幕识别不可用");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException(interrupted);
        } finally {
            process.destroyForcibly();
        }
    }

    private void crop(Path video, long atMs, Region r, Path frame) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        String filter = "crop=trunc(iw*" + r.w() + "):trunc(ih*" + r.h() + "):2*trunc(iw*" + r.x()
                + "/2):2*trunc(ih*" + r.y() + "/2):exact=1";
        run(List.of(ffmpeg, "-nostdin", "-y", "-ss", Double.toString(atMs / 1000.0), "-i", video.toString(),
                "-vf", filter, "-frames:v", "1", frame.toString()));
        if (Files.size(frame) == 0) {
            throw new IOException("未解码字幕帧");
        }
    }

    @Override
    public Verdict verifyBurned(Path video, long atMs, Region region, String expected) {
        if (!safe(region) || expected.isBlank()) {
            return Verdict.FAIL;
        }
        try {
            Path frame = Files.createTempFile("subtitle-", ".png");
            try {
                crop(video, atMs, region, frame);
                var actual = ImageIO.read(frame.toFile());
                var template = LocalCandidateRenderer.subtitle(actual.getWidth(), actual.getHeight(), expected);
                int union = 0, mismatch = 0;
                for (int y = 0; y < actual.getHeight(); y++) {
                    for (int x = 0; x < actual.getWidth(); x++) {
                        boolean ink = (template.getRGB(x, y) & 255) > 127;
                        boolean pixel = (actual.getRGB(x, y) & 255) > 127;
                        if (ink || pixel) {
                            union++;
                        }
                        if (ink != pixel) {
                            mismatch++;
                        }
                    }
                }
                return union > 0 && mismatch <= union * 0.02 ? Verdict.PASS : Verdict.FAIL;
            } finally {
                Files.deleteIfExists(frame);
            }
        } catch (IOException | IllegalStateException unavailable) {
            return Verdict.DEGRADED_BLOCKED;
        }
    }

    @Override
    public Reading read(Path video, long atMs, Region region) {
        if (!safe(region)) {
            return new Reading("", 0);
        }
        try {
            Path frame = Files.createTempFile("subtitle-", ".png");
            Path result = Path.of(frame + ".tsv");
            try {
                crop(video, atMs, region, frame);
                run(List.of(engine, frame.toString(), frame.toString(), "-l", language, "--psm", "6", "tsv"));
                return words(Files.readAllLines(result));
            } finally {
                Files.deleteIfExists(frame);
                Files.deleteIfExists(result);
            }
        } catch (IOException | NumberFormatException unavailable) {
            return new Reading("", -1);
        }
    }

    static Reading words(List<String> lines) {
        var text = new StringBuilder();
        double weighted = 0;
        long characters = 0;
        for (String line : lines) {
            String[] fields = line.split("\t", 12);
            if (fields.length == 12 && "5".equals(fields[0]) && !fields[11].isBlank()) {
                double score = Double.parseDouble(fields[10]) / 100;
                if (!Double.isFinite(score) || score < 0 || score > 1) {
                    return new Reading("", -1);
                }
                int count = fields[11].codePointCount(0, fields[11].length());
                weighted += count * score;
                characters += count;
                text.append(fields[11]);
            }
        }
        // 空白及整块零置信噪声没有可识别文字，区别于引擎执行失败的负值。
        return weighted == 0 ? new Reading("", 0) : new Reading(text.toString(), weighted / characters);
    }
}

package com.stonewu.fusion.service.production;

import com.stonewu.fusion.service.editor.MediaIndex;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.production.LocalModelCatalog.Audit;
import com.stonewu.fusion.service.production.LocalModelCatalog.Capability;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.FileSystemUtils;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** 单行简体中文字幕。只接受服务端指定的语言、模型和命令，识别文本不进入正式字幕。 */
@Component
final class CaptionEngine {
    private final Path binary;
    private final Path directory;

    CaptionEngine(@Value("${app.editor.caption-binary:}") String binary,
                  @Value("${app.editor.offline-directory:}") String directory) {
        this.binary = Path.of(binary);
        this.directory = Path.of(directory).toAbsolutePath();
    }

    private String recognize(Path root, Path image, Runnable active) throws IOException {
        var launch = new ProcessBuilder(binary.toString(), image.toString(), "stdout", "--tessdata-dir",
                directory.toString(), "-l", "chi_sim", "--psm", "7", "--oem", "1");
        launch.directory(root.toFile());
        launch.environment().clear();
        launch.environment().putAll(Map.of("HOME", root.toString(), "TMPDIR", root.toString(), "OMP_THREAD_LIMIT", "1"));
        Path out = root.resolve("line.txt");
        Path error = root.resolve("error.log");
        launch.redirectOutput(out.toFile()).redirectError(error.toFile());
        active.run();
        var process = launch.start();
        try {
            process.getOutputStream().close();
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (!process.waitFor(1, TimeUnit.SECONDS)) {
                active.run();
                if (System.nanoTime() > end || Files.size(error) > 1048576 || Files.size(out) > 4096) {
                    throw new IOException("字幕识别超时或输出过大");
                }
            }
            if (process.exitValue() != 0 || Files.size(out) > 4096) {
                throw new IOException("字幕识别失败，请核对语言包与识别工具");
            }
            return Files.readString(out).replaceAll("[\\p{Cc}\\p{Zl}\\p{Zp}]+", " ").strip();
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new IOException("字幕识别已停止", stopped);
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
                process.onExit().join();
            }
        }
    }

    private String runtime(Audit model) throws IOException {
        if (!binary.isAbsolute() || !Files.isExecutable(binary) || !Files.isRegularFile(binary)) {
            throw new IOException("请配置字幕识别程序");
        }
        var current = LocalModelCatalog.inspect(model.weight(), directory.toString(),
                Set.of(model.weight().sha256() + "=" + model.licenseSha256()));
        if (!current.equals(model)) {
            throw new IOException("字幕语言包或许可已变更");
        }
        return "Tesseract chi_sim " + MediaIndex.hash(binary);
    }

    String probe(Audit model) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        var runtime = runtime(model);
        Path root = Files.createTempDirectory("fusion-caption-check-");
        try {
            var image = root.resolve("sample.pgm");
            var pixels = new byte[256 * 48];
            write(image, pixels, 256, 0, 0, 256, 48);
            recognize(root, image, () -> {
            });
            return runtime;
        } finally {
            FileSystemUtils.deleteRecursively(root);
        }
    }

    private static void write(Path image, byte[] pixels, int stride, int x, int y, int width, int height) throws IOException {
        try (var stream = Files.newOutputStream(image)) {
            stream.write(("P5\n" + width + " " + height + "\n255\n").getBytes(StandardCharsets.US_ASCII));
            for (int line = 0; line < height; line++) {
                stream.write(pixels, (line + y) * stride + x, width);
            }
        }
    }

    record Cue(int start, int end, String text) {
    }

    record Scan(List<Cue> cues) {
    }

    Scan scan(Path root, DataInputStream frames, RegionTracking.Work work, Capability capability,
              Runnable active) throws IOException {
        if (!capability.runtime().equals(runtime(capability.assets().getFirst()))) {
            throw new IOException("字幕识别工具已变化，请重新登记");
        }
        var request = work.input();
        var pixels = new byte[work.width() * work.height()];
        var image = root.resolve("line.pgm");
        var path = new PixelRepair("MOSAIC", request.width(), request.height(), request.keys(), null);
        var result = new ArrayList<Cue>();
        int step = request.recognition().step();
        for (int frame = request.start(); frame < request.end(); frame++) {
            frames.readFully(pixels);
            if ((frame - request.start()) % step != 0) {
                continue;
            }
            var position = path.at(frame);
            write(image, pixels, work.width(), position.x(), position.y(), request.width(), request.height());
            String text = recognize(root, image, active);
            int start = frame;
            if (!result.isEmpty() && result.getLast().text().equals(text) && result.getLast().end() == frame) {
                start = result.removeLast().start();
            }
            if (!text.isBlank()) {
                result.add(new Cue(start, Math.min(request.end(), frame + step), text));
            }
        }
        return new Scan(result);
    }
}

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
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** 单行简体中文字幕。只接受服务端指定的语言、模型和命令，识别文本不进入正式字幕。 */
@Component
final class CaptionEngine {
    static final String ADAPTER = "cli-psm7-oem1-line-v2";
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
            new Line(256, 48, new byte[256 * 48]).write(image);
            recognize(root, image, () -> {
            });
            return runtime;
        } finally {
            FileSystemUtils.deleteRecursively(root);
        }
    }

    record Line(int width, int height, byte[] gray) {
        // 用行内明暗变化估计字高，避免按选框高度缩小留白较多的小字。单行大字按约 32 像素高做面积平均。
        private static final int TARGET_HEIGHT = 32;
        private static final int MARGIN = 10;

        static Optional<Line> prepare(byte[] frame, int stride, PixelRepair.Key position, int width, int height) {
            int origin = position.y() * stride + position.x();
            int rows = inkRows(frame, stride, origin, width, height);
            if (rows == 0) {
                return Optional.empty();
            }
            // 整个选区都有强对比时无法分离行高，保留原分辨率。
            int scale = rows == height ? 1 : Math.max(1, Math.round((float) rows / TARGET_HEIGHT));
            return resize(frame, stride, origin, width, height, scale).trimMargins();
        }

        private static int inkRows(byte[] frame, int stride, int origin, int width, int height) {
            int[] contrast = new int[height];
            int peak = 0;
            for (int y = 0; y < height; y++) {
                int min = 255;
                int max = 0;
                int offset = origin + y * stride;
                for (int x = 0; x < width; x++) {
                    int value = frame[offset + x] & 255;
                    min = Math.min(min, value);
                    max = Math.max(max, value);
                }
                contrast[y] = max - min;
                peak = Math.max(peak, contrast[y]);
            }
            if (peak == 0) {
                return 0;
            }
            int rows = 0;
            for (int value : contrast) {
                if (value * 2 >= peak) {
                    rows++;
                }
            }
            return rows;
        }

        private static Line resize(byte[] frame, int stride, int origin, int width, int height, int scale) {
            int columns = Math.ceilDiv(width, scale);
            int lines = Math.ceilDiv(height, scale);
            var gray = new byte[columns * lines];
            for (int y = 0; y < height; y += scale) {
                int offset = y / scale * columns;
                if (scale == 1) {
                    System.arraycopy(frame, origin + y * stride, gray, offset, width);
                    continue;
                }
                int bottom = Math.min(y + scale, height);
                for (int x = 0; x < width; x += scale) {
                    int right = Math.min(x + scale, width);
                    int sum = 0;
                    for (int row = y; row < bottom; row++) {
                        for (int col = x; col < right; col++) {
                            sum += frame[origin + row * stride + col] & 255;
                        }
                    }
                    int count = (right - x) * (bottom - y);
                    gray[offset + x / scale] = (byte) ((sum + count / 2) / count);
                }
            }
            return new Line(columns, lines, gray);
        }

        // 过宽的纯色边缘可能被识别为额外字符。只剔除与角点完全同色的外边，保留字间空白及浅色标点。
        private Optional<Line> trimMargins() {
            int left = width;
            int right = 0;
            int top = height;
            int bottom = 0;
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    if (gray[y * width + x] != gray[0]) {
                        left = Math.min(left, x);
                        right = Math.max(right, x + 1);
                        top = Math.min(top, y);
                        bottom = y + 1;
                    }
                }
            }
            if (right == 0) {
                return Optional.empty();
            }
            left = Math.max(0, left - MARGIN);
            top = Math.max(0, top - MARGIN);
            int w = Math.min(width, right + MARGIN) - left;
            int h = Math.min(height, bottom + MARGIN) - top;
            if (w == width && h == height) {
                return Optional.of(this);
            }
            var cropped = new byte[w * h];
            for (int y = 0; y < h; y++) {
                System.arraycopy(gray, (top + y) * width + left, cropped, y * w, w);
            }
            return Optional.of(new Line(w, h, cropped));
        }

        void write(Path image) throws IOException {
            try (var stream = Files.newOutputStream(image)) {
                stream.write(("P5\n" + width + " " + height + "\n255\n").getBytes(StandardCharsets.US_ASCII));
                stream.write(gray);
            }
        }
    }

    @FunctionalInterface
    interface Recognizer {
        String read(Line line) throws IOException;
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
        var image = root.resolve("line.pgm");
        return sample(frames, work, active, line -> {
            line.write(image);
            return recognize(root, image, active);
        });
    }

    static Scan sample(DataInputStream frames, RegionTracking.Work work, Runnable active,
                       Recognizer recognizer) throws IOException {
        var request = work.input();
        var pixels = new byte[work.width() * work.height()];
        var path = new PixelRepair("MOSAIC", request.width(), request.height(), request.keys(), null);
        var result = new ArrayList<Cue>();
        int step = request.recognition().step();
        for (int frame = request.start(); frame < request.end(); frame++) {
            frames.readFully(pixels);
            if ((frame - request.start()) % step != 0) {
                continue;
            }
            active.run();
            var line = Line.prepare(pixels, work.width(), path.at(frame), request.width(), request.height());
            if (line.isEmpty()) {
                continue;
            }
            String text = recognizer.read(line.get());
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

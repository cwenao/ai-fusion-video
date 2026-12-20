package com.stonewu.fusion.service.production;

import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.media.job.MediaProcessRunner;
import com.stonewu.fusion.service.production.LocalModelCatalog.Audit;
import com.stonewu.fusion.service.production.LocalModelCatalog.Capability;
import com.stonewu.fusion.service.production.LocalModelCatalog.Tool;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** 只运行应用自带脚本。工作目录、权重清单与进程参数均由服务端确定。 */
@Component
final class OfflineEngine {
    private final String python;
    private final Path weights;
    private final String ffmpeg;
    private final CanvasJson json;
    private final MediaProcessRunner media;
    private final String script;

    OfflineEngine(@Value("${app.editor.offline-python:}") String python,
                  @Value("${app.editor.offline-directory:}") String directory,
                  @Value("${video.compose.ffmpeg-path:ffmpeg}") String ffmpeg,
                  CanvasJson json, MediaProcessRunner media) throws IOException {
        this.python = python;
        this.weights = Path.of(directory).toAbsolutePath();
        this.ffmpeg = ffmpeg;
        this.json = json;
        this.media = media;
        script = new ClassPathResource("editor/offline_cpu.py").getContentAsString(StandardCharsets.UTF_8);
    }

    String script() {
        return script;
    }

    String probe(List<Audit> assets) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        Path work = Files.createTempDirectory("fusion-model-check-");
        try {
            execute(work, Map.of("probe", true, "assets", assets), 45, () -> {
            });
            return Files.readString(work.resolve("runtime"));
        } finally {
            FileSystemUtils.deleteRecursively(work);
        }
    }

    static final class NoDetection extends IOException {
    }

    private void execute(Path work, Object descriptor, int seconds, Runnable active) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        if (!Path.of(python).isAbsolute() || !Files.isExecutable(Path.of(python))) {
            throw new IOException("请配置离线推理环境");
        }
        Files.writeString(work.resolve("task.json"), json.write(descriptor));
        Files.writeString(work.resolve("offline_cpu.py"), script);
        var launch = new ProcessBuilder(python, "-I", "-B", "offline_cpu.py", weights.toString());
        launch.directory(work.toFile());
        launch.environment().clear();
        launch.environment().putAll(Map.of("HOME", work.toString(), "TMPDIR", work.toString(),
                "OPENBLAS_NUM_THREADS", "1", "OMP_NUM_THREADS", "1", "CUDA_VISIBLE_DEVICES", ""));
        launch.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        var log = work.resolve("error.log");
        launch.redirectError(log.toFile());
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        active.run();
        var process = launch.start();
        try {
            process.getOutputStream().close();
            while (!process.waitFor(1, TimeUnit.SECONDS)) {
                active.run();
                if (System.nanoTime() > end || Files.size(log) > 1024 * 1024) {
                    throw new IOException("离线处理超时或输出异常");
                }
            }
            active.run();
            if (process.exitValue() == 42) {
                throw new NoDetection();
            }
            if (process.exitValue() != 0) {
                try (var stream = Files.newInputStream(log)) {
                    throw new IOException("离线处理失败 " + new String(stream.readNBytes(1500), StandardCharsets.UTF_8));
                }
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new IOException("离线处理已停止", stopped);
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
                process.onExit().join();
            }
        }
    }

    Path render(Path work, Capability capability, String option, int width, int height, Runnable active) throws IOException {
        boolean stem = capability.tool() == Tool.STEM;
        var pcm = work.resolve("input.f32");
        if (stem) {
            media.run(List.of(ffmpeg, "-nostdin", "-v", "error", "-xerror", "-protocol_whitelist", "file",
                    "-i", work.resolve("source").toString(), "-map", "0:a:0", "-t", "181", "-ac", "2",
                    "-ar", "44100", "-f", "f32le", pcm.toString()), work, pcm, active);
            if (Files.size(pcm) > 44100L * 8 * 180) {
                throw new IOException("解码后的音轨超过三分钟");
            }
        }
        execute(work, Map.of("probe", false, "assets", capability.assets(), "runtime", capability.runtime(),
                "tool", capability.tool(), "option", option, "width", width, "height", height),
                stem ? 1200 : 120, active);
        if (!stem) {
            return work.resolve("output.png");
        }
        var separated = work.resolve("output.f32");
        if (Files.size(separated) != Files.size(pcm)) {
            throw new IOException("分离后音频采样数不一致");
        }
        var wav = work.resolve("output.wav");
        media.run(List.of(ffmpeg, "-nostdin", "-v", "error", "-xerror", "-f", "f32le", "-ac", "2",
                "-ar", "44100", "-i", separated.toString(), "-ar", "48000", "-c:a", "pcm_f32le", wav.toString()),
                work, wav, active);
        return wav;
    }
}

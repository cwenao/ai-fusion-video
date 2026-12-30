package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.service.media.MediaIoBoundary;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

// 独立进程只收到 16 kHz 单声道 WAV 路径，标准输出为 UTF-8 转写，不传预期台词。
@Component
public class LocalAsrTranscriptVerifier implements AsrTranscriptVerifier {
    @Value("${fusion.asr.executable:}")
    private String executable;
    @Value("${video.compose.ffmpeg-path}")
    private String ffmpeg;

    @Override
    public Optional<String> transcribe(Path media, long startMs, long durationMs) {
        MediaIoBoundary.requireOutsideTransaction();
        if (executable.isBlank()) {
            return Optional.empty();
        }
        try {
            var wav = Files.createTempFile("speech-", ".wav");
            try {
                run(new ProcessBuilder(ffmpeg, "-nostdin", "-y", "-ss", Double.toString(startMs / 1000.0),
                        "-i", media.toString(), "-t", Double.toString(durationMs / 1000.0), "-vn", "-ar", "16000",
                        "-ac", "1", wav.toString()).redirectOutput(ProcessBuilder.Redirect.DISCARD));
                var transcript = Files.createTempFile("speech-", ".txt");
                try {
                    run(new ProcessBuilder(executable, wav.toString()).redirectOutput(transcript.toFile()));
                    return Files.size(transcript) > 65536 ? Optional.empty()
                            : Optional.of(Files.readString(transcript).strip()).filter(text -> !text.isBlank());
                } finally {
                    Files.deleteIfExists(transcript);
                }
            } finally {
                Files.deleteIfExists(wav);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (IOException unavailable) {
            return Optional.empty();
        }
    }

    private void run(ProcessBuilder builder) throws IOException, InterruptedException {
        var process = builder.redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try {
            if (!process.waitFor(60, TimeUnit.SECONDS) || process.exitValue() != 0) {
                throw new IOException("音轨转写不可用");
            }
        } finally {
            process.destroyForcibly();
        }
    }
}

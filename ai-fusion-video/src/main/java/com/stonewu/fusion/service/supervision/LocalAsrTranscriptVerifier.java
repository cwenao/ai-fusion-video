package com.stonewu.fusion.service.supervision;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import com.stonewu.fusion.common.security.ssrf.OutboundHttp;
import com.stonewu.fusion.common.security.ssrf.OutboundPolicy;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

// 独立进程只收到 16 kHz 单声道 WAV 路径，标准输出为 UTF-8 转写，不传预期台词。
@Component
public class LocalAsrTranscriptVerifier implements AsrTranscriptVerifier {
    private static final int MAX_RESPONSE = 65536;
    private final String executable;
    private final String ffmpeg;
    private final String url;
    private final String bearer;
    private final String model;
    private final String language;
    private final OkHttpClient http;
    private final ObjectReader reader;

    public LocalAsrTranscriptVerifier(OutboundPolicy policy, ObjectMapper mapper,
            @Value("${video.compose.ffmpeg-path}") String ffmpeg,
            @Value("${fusion.asr.executable:}") String executable,
            @Value("${fusion.asr.url:}") String url,
            Environment environment,
            @Value("${fusion.asr.model:whisper-1}") String model,
            @Value("${fusion.asr.language:zh}") String language,
            @Value("${fusion.asr.timeout-ms:30000}") int timeoutMs) {
        this.ffmpeg = ffmpeg;
        this.executable = executable;
        this.url = url.strip();
        this.bearer = environment.getProperty("fusion.asr.api-key", "").strip();
        this.model = model.strip();
        this.language = language.strip();
        int timeout = Math.clamp(timeoutMs, 1, 120000);
        this.http = OutboundHttp.guard(new OkHttpClient.Builder(), policy)
                .retryOnConnectionFailure(false)
                .connectTimeout(timeout, TimeUnit.MILLISECONDS)
                .readTimeout(timeout, TimeUnit.MILLISECONDS)
                .writeTimeout(timeout, TimeUnit.MILLISECONDS)
                .callTimeout(timeout, TimeUnit.MILLISECONDS)
                .build();
        this.reader = mapper.readerFor(JsonNode.class).with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    private Optional<String> upload(Path wav) throws IOException {
        if (model.isBlank()) {
            return Optional.empty();
        }
        var form = new MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("file", "audio.wav", RequestBody.create(wav.toFile(), MediaType.get("audio/wav")))
                .addFormDataPart("model", model);
        if (!language.isEmpty()) {
            form.addFormDataPart("language", language);
        }
        var request = new Request.Builder().url(url).post(form.build());
        if (!bearer.isEmpty()) {
            request.header("Authorization", "Bearer " + bearer);
        }
        try (var response = http.newCall(request.build()).execute()) {
            if (!response.isSuccessful()) {
                return Optional.empty();
            }
            byte[] bytes = response.body().byteStream().readNBytes(MAX_RESPONSE + 1);
            if (bytes.length > MAX_RESPONSE) {
                return Optional.empty();
            }
            JsonNode body = reader.readValue(bytes);
            return Optional.ofNullable(body.path("text").textValue()).map(String::strip).filter(t -> !t.isBlank());
        }
    }

    @Override
    public Optional<String> transcribe(Path media, long startMs, long durationMs) {
        MediaIoBoundary.requireOutsideTransaction();
        if (url.isEmpty() && executable.isBlank()) {
            return Optional.empty();
        }
        try {
            var wav = Files.createTempFile("speech-", ".wav");
            try {
                run(new ProcessBuilder(ffmpeg, "-nostdin", "-y", "-ss", Double.toString(startMs / 1000.0),
                        "-i", media.toString(), "-t", Double.toString(durationMs / 1000.0), "-vn", "-ar", "16000",
                        "-ac", "1", "-c:a", "pcm_s16le", wav.toString()).redirectOutput(ProcessBuilder.Redirect.DISCARD));
                if (!url.isEmpty()) {
                    return upload(wav);
                }
                var transcript = Files.createTempFile("speech-", ".txt");
                try {
                    run(new ProcessBuilder(executable, wav.toString()).redirectOutput(transcript.toFile()));
                    return Files.size(transcript) > MAX_RESPONSE ? Optional.empty()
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
        } catch (IOException | IllegalArgumentException | SecurityException unavailable) {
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

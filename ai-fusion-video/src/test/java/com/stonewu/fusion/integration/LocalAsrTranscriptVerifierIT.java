package com.stonewu.fusion.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.common.security.ssrf.OutboundPolicy;
import com.stonewu.fusion.service.supervision.DeliveryQuality;
import com.stonewu.fusion.service.supervision.LocalAsrTranscriptVerifier;
import com.stonewu.fusion.service.supervision.SubtitleOcrVerifier.Reading;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;

import static com.stonewu.fusion.service.supervision.DeliveryQuality.*;
import static org.assertj.core.api.Assertions.assertThat;

class LocalAsrTranscriptVerifierIT {
    private final String ffmpeg = System.getProperty("test.ffmpeg.path", "ffmpeg");
    private final String ephemeral = UUID.randomUUID().toString();
    private final AtomicInteger received = new AtomicInteger();
    private final AtomicInteger redirected = new AtomicInteger();
    private volatile boolean validUpload;
    private volatile boolean noAuth;
    private volatile String answer = "{\"text\":\" 开门 \"}";
    private volatile int status = 200;
    private volatile int delay;
    private HttpServer server;
    private String endpoint;
    private OutboundPolicy allowed;
    private Path audio;
    private Path cli;
    @TempDir Path temp;

    @BeforeEach
    void start() throws Exception {
        audio = temp.resolve("stereo.wav");
        var encode = new ProcessBuilder(ffmpeg, "-nostdin", "-v", "error", "-f", "lavfi", "-i",
                "sine=frequency=440:sample_rate=48000:duration=2", "-ac", "2", audio.toString()).start();
        assertThat(encode.waitFor(15, TimeUnit.SECONDS)).isTrue();
        assertThat(encode.exitValue()).isZero();
        cli = temp.resolve("recognize");
        Files.writeString(cli, "#!/bin/sh\ntest -s \"$1\" || exit 1\nprintf '开门'\n");
        assertThat(cli.toFile().setExecutable(true, true)).isTrue();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String address = "127.0.0.1:" + server.getAddress().getPort();
        endpoint = "http://" + address + "/v1/audio/transcriptions";
        allowed = new OutboundPolicy(address);
        server.createContext("/v1/audio/transcriptions", this::respond);
        server.createContext("/private", exchange -> {
            try (exchange) {
                redirected.incrementAndGet();
                exchange.sendResponseHeaders(500, -1);
            }
        });
        server.start();
    }

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    private void respond(HttpExchange exchange) throws IOException {
        try (exchange) {
            received.incrementAndGet();
            var headers = exchange.getRequestHeaders();
            var body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.ISO_8859_1);
            noAuth = !headers.containsKey("Authorization") && !body.contains("name=\"language\"");
            validUpload = exchange.getRequestMethod().equals("POST")
                    && ("Bearer " + ephemeral).equals(headers.getFirst("Authorization"))
                    && headers.getFirst("Content-Type").startsWith("multipart/form-data; boundary=")
                    && body.contains("name=\"file\"; filename=\"audio.wav\"")
                    && body.contains("Content-Type: audio/wav")
                    && form(body, "model", "whisper-1") && form(body, "language", "zh") && wav(body);
            if (status == 302) {
                exchange.getResponseHeaders().set("Location", "/private");
            }
            if (delay > 0) {
                try {
                    Thread.sleep(delay);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
            byte[] bytes = answer.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
        }
    }

    private boolean form(String body, String key, String value) {
        int start = body.indexOf("name=\"" + key + "\"");
        return start >= 0 && body.startsWith("\r\n\r\n" + value + "\r\n", body.indexOf("\r\n\r\n", start));
    }

    private boolean wav(String body) {
        int start = body.indexOf("RIFF");
        if (start < 0) {
            return false;
        }
        byte[] bytes = body.substring(start).getBytes(StandardCharsets.ISO_8859_1);
        try (var wave = AudioSystem.getAudioInputStream(new ByteArrayInputStream(bytes))) {
            var format = wave.getFormat();
            return format.getEncoding().equals(AudioFormat.Encoding.PCM_SIGNED) && format.getSampleRate() == 16000
                    && format.getChannels() == 1 && format.getSampleSizeInBits() == 16 && wave.getFrameLength() == 8000;
        } catch (Exception invalidAudio) {
            return false;
        }
    }

    private DeliveryQuality check(OutboundPolicy policy, String url, int timeout) {
        var verifier = new LocalAsrTranscriptVerifier(policy, new ObjectMapper(), ffmpeg, cli.toString(),
                url, new MockEnvironment().withProperty("fusion.asr.api-key", ephemeral), "whisper-1", "zh", timeout);
        var speech = verifier.transcribe(audio, 500, 500);
        return dialogue("开门", speech, new Reading("开门", .95));
    }

    @Test
    void multipartAndRealCliAreIndependent() {
        assertThat(check(allowed, endpoint, 5000)).isEqualTo(PASS);
        assertThat(validUpload).isTrue();
        answer = "{\"text\":\"完全串台的错误台词\"}";
        assertThat(check(allowed, endpoint, 5000)).isEqualTo(HARD_RED_IDENTITY_OR_VOICE_MISMATCH);
        assertThat(check(allowed, "", 5000)).isEqualTo(PASS);
        assertThat(received.get()).isEqualTo(2);
        var anonymous = new LocalAsrTranscriptVerifier(allowed, new ObjectMapper(), ffmpeg, "", endpoint,
                new MockEnvironment(), "whisper-1", "", 5000);
        assertThat(anonymous.transcribe(audio, 500, 500)).contains("完全串台的错误台词");
        assertThat(noAuth).isTrue();
    }

    @Test
    void invalidResponsesAndTimeoutNeverUseConfiguredCli() {
        status = 500;
        assertThat(check(allowed, endpoint, 5000)).isEqualTo(QC_UNVERIFIED_DEGRADED);
        status = 200;
        for (String invalid : new String[]{"", "not-json", "{}", "{\"text\":3}", "{\"text\":\"  \"}",
                "{\"text\":\"开门\"}junk", "{\"text\":\"" + "x".repeat(65537) + "\"}"}) {
            answer = invalid;
            assertThat(check(allowed, endpoint, 5000)).isEqualTo(QC_UNVERIFIED_DEGRADED);
        }
        answer = "{\"text\":\"开门\"}";
        delay = 800;
        assertThat(check(allowed, endpoint, 150)).isEqualTo(QC_UNVERIFIED_DEGRADED);
        assertThat(received.get()).isEqualTo(9);
    }

    @Test
    void deniedDestinationsAndRedirectsDoNotReceiveAudio() {
        for (String invalid : new String[]{endpoint, "http://169.254.169.254/v1/audio/transcriptions",
                "http://10.0.0.1/v1/audio/transcriptions", "file:///tmp/asr"}) {
            assertThat(check(OutboundPolicy.PUBLIC_ONLY, invalid, 500)).isEqualTo(QC_UNVERIFIED_DEGRADED);
        }
        assertThat(received.get()).isZero();
        status = 302;
        assertThat(check(allowed, endpoint, 5000)).isEqualTo(QC_UNVERIFIED_DEGRADED);
        assertThat(received.get()).isOne();
        assertThat(redirected.get()).isZero();
        assertThat(OutboundPolicy.configured("172.20.0.1:8081", "", false)
                .resolve("http://172.20.0.1:8081/v1/audio/transcriptions").port()).isEqualTo(8081);
    }

    @Test
    void unavailableLocalTranscriberStaysUnverified() {
        for (String command : new String[]{"", temp.resolve("absent").toString(), "/bin/false"}) {
            var local = new LocalAsrTranscriptVerifier(allowed, new ObjectMapper(), ffmpeg, command, "",
                    new MockEnvironment(), "whisper-1", "", 5000);
            assertThat(local.transcribe(audio, 500, 500)).isEqualTo(Optional.empty());
        }
    }
}

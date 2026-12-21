package com.stonewu.fusion.service.editor;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.editor.EditorProtocol.Source;
import com.stonewu.fusion.service.media.MediaContentReader;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.media.job.MediaProcessRunner;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

@Component
@RequiredArgsConstructor
public class MediaIndex {
    private final MediaContentReader reader;
    private final MediaProcessRunner processes;
    private final ObjectMapper json;
    @Value("${video.compose.ffmpeg-path}")
    private String ffmpeg;
    @Value("${video.compose.ffprobe-path}")
    private String probe;

    public record Index(Source source, String timeBase, String averageFrameRate, List<String> pts,
                        List<Integer> cutFrames, List<Integer> audioSampleRates,
                        double videoStartMs, List<Integer> peaks20ms) {
    }

    public record Measurement(String sha256, String timeBase, String averageFrameRate, List<String> pts,
                              List<Integer> cuts, List<Integer> rates, double offset, List<Integer> waveform) {
        public Index bind(Source source) {
            if (!sha256.equals(source.sha256())) {
                throw EditorProtocol.conflict("实测文件与入库原片不一致，请重新核对");
            }
            return new Index(source, timeBase, averageFrameRate, pts, cuts, rates, offset, waveform);
        }
    }

    public byte[] analyze(Source source, CanvasActor actor, Runnable active) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        var input = Files.createTempFile("fusion-source-", ".video");
        try {
            reader.copy(source.mediaId(), actor, input, 512L * 1024 * 1024, active);
            String sha = hash(input);
            if (!sha.equals(source.sha256())) {
                throw new IOException("原片摘要与工程不一致");
            }
            return json.writeValueAsBytes(measure(input, sha, active).bind(source));
        } finally {
            Files.deleteIfExists(input);
        }
    }

    public Measurement measure(Path input, Runnable active) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        if (Files.size(input) > 512L * 1024 * 1024) {
            throw new IOException("试剪成片超过大小限制");
        }
        return measure(input, hash(input), active);
    }

    private Measurement measure(Path input, String sha, Runnable active) throws IOException {
        var work = Files.createTempDirectory("fusion-index-");
        var facts = work.resolve("video.json");
        var audio = work.resolve("audio.json");
        var pcm = work.resolve("track.pcm");
        var raw = work.resolve("frames.rgb");
        try {
            processes.capture(List.of(probe, "-v", "error", "-protocol_whitelist", "file", "-select_streams", "v:0",
                    "-show_entries", "packet=pts,duration:frame=best_effort_timestamp:stream=time_base,avg_frame_rate:format=start_time",
                    "-of", "json", input.toString()), work, facts, active);
            if (Files.size(facts) > 16 * 1024 * 1024) {
                throw new IOException("帧索引超过大小限制");
            }
            var data = json.readTree(facts.toFile());
            var stream = data.required("streams").required(0);
            String timeBase = stream.required("time_base").asText();
            if (!timeBase.matches("[1-9][0-9]*/[1-9][0-9]*")) {
                throw new IOException("原片时基无效");
            }
            String[] ratio = timeBase.split("/");
            double unit = (double) Integer.parseInt(ratio[0]) / Integer.parseInt(ratio[1]);
            List<Long> pts = new ArrayList<>();
            List<Long> packets = new ArrayList<>();
            JsonNode lastPacket = null;
            for (var row : data.required("packets_and_frames")) {
                boolean packet = row.path("type").asText().equals("packet");
                var stamp = row.required(packet ? "pts" : "best_effort_timestamp");
                if (!stamp.isIntegralNumber() || !stamp.canConvertToLong()) {
                    throw new IOException("原片缺少可靠时间戳");
                }
                if (packet) {
                    packets.add(stamp.longValue());
                    // 含 B 帧的原片可能按解码顺序出包，末帧时长属于展示时间戳最大的包。
                    if (lastPacket == null || stamp.longValue() > lastPacket.get("pts").longValue()) {
                        lastPacket = row;
                    }
                } else {
                    pts.add(stamp.longValue());
                }
            }
            packets.sort(Long::compare);
            if (!packets.equals(pts) || pts.isEmpty() || pts.size() > 18000) {
                throw new IOException("无法建立准确的帧映射");
            }
            var duration = lastPacket.path("duration");
            if (!duration.isMissingNode() && (!duration.isIntegralNumber() || !duration.canConvertToLong()
                    || duration.longValue() <= 0)) {
                throw new IOException("原片末帧展示时长无效");
            }
            double start = Double.parseDouble(data.required("format").required("start_time").asText());
            double offset = (pts.getFirst() * unit - start) * 1000;
            if (!Double.isFinite(offset) || offset < -0.001) {
                throw new IOException("原片起点与视频帧时间不一致");
            }
            processes.capture(List.of(probe, "-v", "error", "-protocol_whitelist", "file", "-select_streams", "a",
                    "-show_entries", "stream=sample_rate", "-of", "json", input.toString()), work, audio, active);
            var rates = json.readTree(audio.toFile()).required("streams").valueStream()
                    .map(row -> Integer.parseInt(row.required("sample_rate").asText())).toList();
            List<Integer> waveform = List.of();
            if (!rates.isEmpty()) {
                processes.run(List.of(ffmpeg, "-nostdin", "-v", "error", "-xerror", "-protocol_whitelist", "file",
                        "-copyts", "-start_at_zero", "-i", input.toString(), "-map", "0:a:0", "-vn", "-ac", "2",
                        "-af", "aresample=" + AudioWaveform.RATE + ":async=1:first_pts=0", "-t", "1801",
                        "-f", "s16le", pcm.toString()), work, pcm, active);
                try (var samples = Files.newInputStream(pcm)) {
                    waveform = AudioWaveform.peaks(samples);
                }
            }
            processes.run(List.of(ffmpeg, "-nostdin", "-v", "error", "-protocol_whitelist", "file", "-threads", "2",
                    "-i", input.toString(), "-map", "0:v:0", "-an", "-vf", "scale=96:54", "-vsync", "0",
                    "-pix_fmt", "rgb24", "-f", "rawvideo", "-frames:v", "18001", raw.toString()), work, raw, active);
            try (var frames = Files.newInputStream(raw)) {
                var detector = new CutDetector();
                var cuts = duration.isMissingNode() ? detector.detect(frames, pts, unit)
                        : detector.detect(frames, pts, unit, duration.longValue());
                active.run();
                return new Measurement(sha, timeBase, stream.required("avg_frame_rate").asText(),
                        pts.stream().map(Object::toString).toList(), cuts, rates, Math.max(0, offset), waveform);
            }
        } finally {
            for (var path : List.of(raw, pcm, audio, facts, work)) {
                Files.deleteIfExists(path);
            }
        }
    }

    public static String hash(Path input) throws IOException {
        try (var file = Files.newInputStream(input)) {
            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            byte[] chunk = new byte[65536];
            for (int length; (length = file.read(chunk)) != -1; ) {
                hash.update(chunk, 0, length);
            }
            return HexFormat.of().formatHex(hash.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}

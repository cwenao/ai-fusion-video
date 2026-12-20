package com.stonewu.fusion.service.editor;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.media.job.MediaProcessRunner;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.util.List;

import static com.stonewu.fusion.service.editor.EditorProtocol.invalid;

@Component
@RequiredArgsConstructor
public class PrevisMotion {
    private final MediaProcessRunner processes;
    private final ObjectMapper json;
    @Value("${video.compose.ffprobe-path}")
    private String probe;

    public record Facts(int durationMs, int frames) {
    }

    // 仅接收独立预演包输出的单视频轨。最多解码 361 帧，用多出的一帧判定超限。
    public Facts inspect(byte[] bytes, Runnable active) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        var directory = Files.createTempDirectory("fusion-motion-");
        try {
            var file = Files.write(directory.resolve("input.mp4"), bytes);
            var output = directory.resolve("info.json");
            processes.capture(List.of(probe, "-v", "error", "-protocol_whitelist", "file", "-f", "mov",
                    "-enable_drefs", "0", "-max_pixels", "921600", "-threads", "2",
                    "-read_intervals", "%+#361", "-count_frames", "-show_entries",
                    "stream=codec_name,codec_type,width,height,start_time,duration,nb_frames,nb_read_frames:format=duration",
                    "-of", "json", file.toString()), directory, output, active);
            var info = json.readTree(output.toFile());
            var streams = info.path("streams");
            var video = streams.path(0);
            int frames = video.path("nb_read_frames").asInt();
            int ms = millis(video.path("duration"));
            if (streams.size() != 1 || !"video".equals(video.path("codec_type").asText())
                    || !"h264".equals(video.path("codec_name").asText())
                    || video.path("width").asInt() != 1280 || video.path("height").asInt() != 720
                    || video.path("start_time").asDouble(-1) != 0 || ms < 250 || ms > 15000
                    || millis(info.path("format").path("duration")) != ms || frames != Math.ceilDiv(ms * 24, 1000)
                    || video.path("nb_frames").asInt() != frames) {
                throw invalid("请从已保存的预演镜头重新导出无声、无字幕的动作段");
            }
            return new Facts(ms, frames);
        } finally {
            FileSystemUtils.deleteRecursively(directory);
        }
    }

    private int millis(JsonNode value) {
        double ms = value.asDouble(-1) * 1000;
        if (!Double.isFinite(ms) || ms < 0 || ms > 15000.1 || Math.abs(Math.rint(ms) - ms) > 0.1) {
            throw invalid("动作段时长无效，请重新导出");
        }
        return (int) Math.round(ms);
    }
}

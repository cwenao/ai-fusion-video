package com.stonewu.fusion.service.production;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.service.editor.EditorProtocol.Scope;
import com.stonewu.fusion.service.editor.MediaIndex;
import com.stonewu.fusion.service.media.MediaContentReader;
import com.stonewu.fusion.service.media.job.MediaProcessRunner;
import com.stonewu.fusion.service.production.ProductionProtocol.Audio;
import com.stonewu.fusion.service.production.ProductionProtocol.Source;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;

import static com.stonewu.fusion.service.editor.EditorProtocol.conflict;
import static com.stonewu.fusion.service.editor.EditorProtocol.invalid;

@Component
@RequiredArgsConstructor
@Slf4j
class TimelineAudio {
    private final ProductionStore db;
    private final MediaContentReader reader;
    private final MediaProcessRunner processes;
    private final ObjectMapper json;
    @Value("${video.compose.ffmpeg-path}")
    private String ffmpeg;
    @Value("${video.compose.ffprobe-path}")
    private String ffprobe;

    // 同版素材只核对最远出点。预览、保存均在事务外读取，进入事务后由清单校验重新锁定版本和摘要。
    void validate(Scope s, List<Audio> tracks) {
        var ends = new LinkedHashMap<Source, Long>();
        for (var track : tracks) {
            ends.merge(track.media(), track.srcOutSample(), Math::max);
        }
        for (var entry : ends.entrySet()) {
            var source = entry.getKey();
            db.inspect(s, source, "AUDIO");
            try {
                checkSource(s, source, entry.getValue());
            } catch (IOException error) {
                log.warn("核对音轨出点失败，mediaId={}，end={}", source.mediaId(), entry.getValue(), error);
                throw invalid("无法读取音轨所选范围，请核对音频和源出点");
            }
        }
    }

    private void checkSource(Scope s, Source source, long end) throws IOException {
        var work = Files.createTempDirectory("fusion-track-");
        var input = work.resolve("source");
        var info = work.resolve("audio.json");
        var sample = work.resolve("last.pcm");
        try {
            reader.copy(source.mediaId(), s.actor(), input, 512L * 1024 * 1024);
            if (!MediaIndex.hash(input).equals(source.sha256())) {
                throw conflict("音轨文件已变化，请重新选择");
            }
            checkPresentation(input, info, end - 1);
            // 按交付时的方式重采样，只写出 [end-1, end)。缺少该采样时进程输出为空，校验失败。
            processes.run(List.of(ffmpeg, "-nostdin", "-v", "error", "-xerror", "-protocol_whitelist", "file",
                    "-i", input.toString(), "-map", "0:a:0", "-af",
                    "aresample=48000,atrim=start_sample=" + (end - 1) + ":end_sample=" + end,
                    "-ac", "1", "-f", "s16le", sample.toString()), work, sample, () -> {
                    });
        } finally {
            Files.deleteIfExists(sample);
            Files.deleteIfExists(info);
            Files.deleteIfExists(input);
            Files.deleteIfExists(work);
        }
    }

    private void checkPresentation(Path input, Path info, long lastSample) throws IOException {
        // AAC 末包可能含编码填充。流声明了有效展示区间时，不能把填充当成可选采样。
        processes.capture(List.of(ffprobe, "-v", "error", "-protocol_whitelist", "file", "-select_streams", "a:0",
                "-show_entries", "stream=time_base,duration_ts", "-of", "json", input.toString()),
                input.getParent(), info, () -> {
                });
        var stream = json.readTree(info.toFile()).path("streams").path(0);
        if (stream.has("duration_ts")) {
            var duration = stream.get("duration_ts");
            var unit = stream.path("time_base").asText();
            if (!duration.isIntegralNumber() || !unit.matches("[1-9][0-9]*/[1-9][0-9]*")) {
                throw invalid("音轨时长无效，请重新选择音频");
            }
            var ratio = unit.split("/");
            // 变采样率时以最后一个采样的起点比较，避免把不足一个采样周期的余数提前舍去。
            var end = duration.bigIntegerValue().multiply(new BigInteger(ratio[0])).multiply(BigInteger.valueOf(48000));
            if (BigInteger.valueOf(lastSample).multiply(new BigInteger(ratio[1])).compareTo(end) >= 0) {
                throw invalid("音轨源出点超出音频长度，请调整取样范围");
            }
        }
    }
}

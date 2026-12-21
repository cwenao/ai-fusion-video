package com.stonewu.fusion.service.storyboard.retake;

import com.stonewu.fusion.service.production.PixelRepair;

import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.media.job.MediaProcessRunner;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.stonewu.fusion.service.storyboard.retake.RetakeTimeline.*;

@Component
public class RetakeComposer {
    private final RetakeFrames frames;
    private final MediaProcessRunner runner;
    private final String ffmpeg;

    RetakeComposer(RetakeFrames frames, MediaProcessRunner runner,
                   @Value("${video.compose.ffmpeg-path:ffmpeg}") String ffmpeg) {
        this.frames = frames;
        this.runner = runner;
        this.ffmpeg = ffmpeg;
    }

    public record Output(Path master, Path preview, Path poster, int verifiedFrames, int audioPackets) {
    }

    // 先裁再滤，时间窗口不能采到选区以外的镜头。无损中间片与普通候选共用逐帧、音频包和色彩校验。
    public Path region(Path base, Range range, PixelRepair patch, Runnable active) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        var index = frames.inspect(base, active);
        return new PixelSequence(ffmpeg, runner).render(base, index, range, patch, active);
    }

    public Path deflicker(Path base, Range range, int window, Runnable active) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        var index = frames.inspect(base, active);
        Path output = base.resolveSibling("deflicker-" + range.start() + ".mp4");
        String filter = "trim=start_frame=" + range.start() + ":end_frame=" + range.end()
                + ",setpts=PTS-STARTPTS,deflicker=size=" + window + ":mode=am";
        var args = new ArrayList<>(List.of(ffmpeg, "-nostdin", "-v", "error", "-xerror", "-y", "-protocol_whitelist", "file",
                "-i", base.toString(), "-map", "0:v:0", "-vf", filter));
        losslessVideo(args, index);
        args.add(output.toString());
        runner.run(args, base.getParent(), output, active);
        return output;
    }

    // 拼接和去闪烁后仅有逐帧 PTS 时，封装器可能把最后一帧的起点当成片尾。按已核验的原片帧率写足末帧时长。
    private void losslessVideo(List<String> args, Index index) {
        var rate = index.format().rate();
        args.addAll(List.of("-c:v", "libx264", "-crf", "0", "-preset", "veryfast",
                "-fps_mode", "cfr", "-r:v", rate.numerator() + "/" + rate.denominator(),
                "-video_track_timescale", String.valueOf(index.timescale())));
    }

    public Output compose(Path base, Map<String, Path> sources, Range work, List<Integer> cuts,
                   List<Edit> edits, Runnable active) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        var index = frames.inspect(base, active);
        var sound = index.validateWork(work);
        var files = new ArrayList<>(List.of(base));
        var ids = new HashMap<String, Integer>();
        var lengths = new HashMap<String, Integer>();
        ids.put("base", 0);
        var inputs = new HashMap<Path, Integer>();
        inputs.put(base, 0);
        var counts = new ArrayList<>(List.of(index.frames()));
        for (var source : sources.entrySet()) {
            var file = source.getValue();
            if (!inputs.containsKey(file)) {
                var actual = frames.inspect(file, active);
                index.compatible(actual);
                inputs.put(file, files.size());
                files.add(file);
                counts.add(actual.frames());
            }
            int input = inputs.get(file);
            lengths.put(source.getKey(), counts.get(input));
            ids.put(source.getKey(), input);
        }
        var pieces = layout("base", work, cuts, edits, lengths);
        Path directory = base.getParent();
        Path master = directory.resolve("master.mp4");
        Path preview = directory.resolve("preview.mp4");
        runner.run(command(index, sound, files, ids, pieces, master), directory, master, active);
        var result = frames.inspect(master, active);
        index.compatible(result);
        if (result.frames() != work.length() || result.timescale() != index.timescale()) {
            throw new BusinessException("母版总帧数或时间戳与底片不符，请检查素材");
        }
        var hashes = new ArrayList<List<String>>();
        for (var file : files) {
            hashes.add(frames.hashes(file, active));
        }
        var actual = frames.hashes(master, active);
        int cursor = 0;
        for (var piece : pieces) {
            var expected = hashes.get(ids.get(piece.source())).subList(piece.start(), piece.end());
            if (!actual.subList(cursor, cursor + expected.size()).equals(expected)) {
                throw new BusinessException("母版与所选素材的解码画面不一致，请检查素材后重试");
            }
            cursor += expected.size();
        }
        int packets = checkSound(base, master, sound, result.audio(), active);
        runner.run(List.of(ffmpeg, "-v", "error", "-xerror", "-y", "-i", master.toString(),
                "-c:v", "libx264", "-preset", "veryfast", "-crf", "18", "-fps_mode", "passthrough",
                "-c:a", "copy", "-movflags", "+faststart", preview.toString()), directory, preview, active);
        return new Output(master, preview, frames.extract(master, List.of(0), active).get(0), cursor, packets);
    }

    private int checkSound(Path base, Path master, Audio expected, Audio actual,
                           Runnable active) throws IOException {
        if (expected == null && actual == null) {
            return 0;
        }
        if (expected != null && expected.equals(actual)) {
            var packets = frames.audio(base, expected.duration(), active);
            if (packets.equals(frames.audio(master, expected.duration(), active))) {
                return packets.size();
            }
        }
        throw new BusinessException("原声包、有效长度或时间戳不一致，无法无损应用");
    }

    private List<String> command(Index index, Audio sound, List<Path> files, Map<String, Integer> ids,
                                 List<Piece> pieces, Path master) {
        var args = new ArrayList<>(List.of(ffmpeg, "-v", "error", "-xerror", "-y"));
        for (var file : files) {
            args.addAll(List.of("-protocol_whitelist", "file", "-i", file.toString()));
        }
        var chain = new StringBuilder();
        var inputs = new StringBuilder();
        int i = 0;
        for (var piece : pieces) {
            String label = "[part" + i++ + "]";
            chain.append("[").append(ids.get(piece.source())).append(":v:0]trim=start_frame=")
                    .append(piece.start()).append(":end_frame=").append(piece.end())
                    .append(",setpts=PTS-STARTPTS").append(label).append(';');
            inputs.append(label);
        }
        var rate = index.format().rate();
        chain.append(inputs).append("concat=n=").append(pieces.size()).append(":v=1:a=0,settb=1/")
                .append(index.timescale()).append(",setpts=N*").append(rate.ticks(1, index.timescale())).append("[out]");
        args.addAll(List.of("-filter_complex", chain.toString(), "-map", "[out]"));
        losslessVideo(args, index);
        if (sound != null) {
            args.addAll(List.of("-map", "0:a:0", "-c:a", "copy"));
            if (sound.duration() < index.audio().duration()) {
                String seconds = BigDecimal.valueOf(sound.duration()).divide(BigDecimal.valueOf(sound.timescale()),
                        6, RoundingMode.HALF_UP).toPlainString();
                args.addAll(List.of("-t", seconds,
                        "-bsf:a", "setts=duration=min(DURATION\\," + sound.duration() + "-PTS)"));
            }
        }
        args.addAll(List.of("-movflags", "+faststart", master.toString()));
        return args;
    }
}

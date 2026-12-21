package com.stonewu.fusion.service.storyboard.retake;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.service.media.job.MediaProcessRunner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.stonewu.fusion.service.storyboard.retake.RetakeTimeline.*;
import static org.assertj.core.api.Assertions.*;

class RetakeComposerTests {
    private final Range work = new Range(0, 336);
    private final List<Integer> cuts = List.of(44, 121, 169, 264);
    private final MediaProcessRunner runner = new MediaProcessRunner();
    private final RetakeFrames frames = new RetakeFrames(new ObjectMapper(), runner, "ffprobe", "ffmpeg");
    private final RetakeComposer composer = new RetakeComposer(frames, runner, "ffmpeg");
    private final Runnable active = () -> {
    };

    @Test
    void splitsHardCutsAndRefusesOverlapsOverflowAndShortCandidates() {
        var span = new Range(43, 45);
        assertThat(split(work, cuts, span)).containsExactly(new Range(43, 44), new Range(44, 45));
        for (var edits : List.of(List.of(new Edit("a", span, 0)),
                List.of(new Edit("a", new Range(48, 51), 0), new Edit("a", new Range(50, 51), 0)),
                List.of(new Edit("a", new Range(335, 337), 0)),
                List.of(new Edit("a", new Range(60, 66), 1)),
                List.of(new Edit("a", new Range(60, 66), Integer.MAX_VALUE)))) {
            assertThatThrownBy(() -> layout("base", work, cuts, edits, Map.of("a", 6)))
                    .isInstanceOf(BusinessException.class);
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "RETAKE_FFMPEG_TEST", matches = "true")
    void matchesAll336FramesAnd439OriginalAacPacketsAfterExplicitTrim(@TempDir Path dir) throws IOException {
        Path original = dir.resolve("source.mp4");
        runner.run(List.of("ffmpeg", "-v", "error", "-f", "lavfi", "-i", "testsrc2=size=96x64:rate=24:duration=14.375",
                "-f", "lavfi", "-i", "sine=frequency=220:sample_rate=32000:duration=14.375", "-c:v", "libx264",
                "-c:a", "aac", original.toString()), dir, original, active);
        Path take = candidate(dir, "testsrc", 120);
        Path hand = candidate(dir, "rgbtestsrc", 72);
        var a = new Edit("a", new Range(48, 101), 24);
        var b = new Edit("b", new Range(264, 336), 0);
        var output = composer.compose(original, Map.of("a", take, "b", hand), work, cuts, List.of(b, a), active);
        assertThat(output.audioPackets()).isEqualTo(439);
        var source = frames.hashes(original, active);
        var result = frames.hashes(output.master(), active);
        assertThat(source).hasSize(345);
        assertThat(result).hasSize(336);
        assertThat(result.subList(0, 48)).isEqualTo(source.subList(0, 48));
        assertThat(result.subList(48, 101)).isEqualTo(frames.hashes(take, active).subList(24, 77));
        assertThat(result.subList(101, 264)).isEqualTo(source.subList(101, 264));
        assertThat(result.subList(264, 336)).isEqualTo(frames.hashes(hand, active));
        assertThat(frames.inspect(output.preview(), active).frames()).isEqualTo(336);

        // 分别撤销两个区间，最后清空。每次均从原件起剪，避免上一版画面残留。
        var first = composer.compose(original, Map.of("a", take), work, cuts, List.of(a), active);
        assertThat(frames.hashes(first.master(), active)).containsExactlyElementsOf(
                joined(result.subList(0, 101), source.subList(101, 336)));
        var last = composer.compose(original, Map.of("b", hand), work, cuts, List.of(b), active);
        assertThat(frames.hashes(last.master(), active)).containsExactlyElementsOf(
                joined(source.subList(0, 264), result.subList(264, 336)));
        var none = composer.compose(original, Map.of(), work, cuts, List.of(), active);
        assertThat(frames.hashes(none.master(), active)).isEqualTo(source.subList(0, 336));
    }

    // 不允许整帧缺声、声音越过片尾或音轨偏移。显式裁尾仍需精确切在采样点上。
    @Test
    void fullTakeRequiresOriginalAudioToEndWithinTheFinalFrame() {
        var format = new Format(96, 64, "yuv420p", "1:1", null, null, null, null, new Rate(24, 1));
        var full = new Range(0, 226);
        var scene = new Index(format, 226, 12288, new Audio("aac", 32000, 0, 301056));
        assertThatCode(() -> scene.validateWork(full)).doesNotThrowAnyException();
        assertThatThrownBy(() -> scene.validateWork(new Range(0, 224))).hasMessageContaining("采样点");
        for (var invalid : List.of(new Audio("aac", 32000, 0, 300000), new Audio("aac", 32000, 0, 301334),
                new Audio("aac", 32000, 1, 301056), new Audio("mp3", 32000, 0, 301056))) {
            var original = new Index(format, 226, 12288, invalid);
            assertThatThrownBy(() -> original.validateWork(full)).isInstanceOf(BusinessException.class);
        }
    }

    // 场次 198 的视频终点落在两个采样点之间，原声在末帧内结束。整场等长替换须保留完整音轨和两侧画面。
    @Test
    @EnabledIfEnvironmentVariable(named = "RETAKE_FFMPEG_TEST", matches = "true")
    void preservesShorterOriginalAacWhenReplacingAMiddleShotInTheFullTake(@TempDir Path dir) throws IOException {
        Path original = dir.resolve("scene.mp4");
        runner.run(List.of("ffmpeg", "-v", "error", "-f", "lavfi", "-i", "testsrc2=s=96x64:r=24:d=9.416",
                "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=32000:d=9.408",
                "-c:v", "libx264", "-c:a", "aac", original.toString()), dir, original, active);
        var take = candidate(dir, "testsrc", 124);
        var output = composer.compose(original, Map.of("shot", take), new Range(0, 226), List.of(47, 107, 152),
                List.of(new Edit("shot", new Range(47, 107), 29)), active);

        var before = frames.hashes(original, active);
        var after = frames.hashes(output.master(), active);
        assertThat(after).hasSize(226);
        assertThat(after.subList(0, 47)).isEqualTo(before.subList(0, 47));
        assertThat(after.subList(47, 107)).isEqualTo(frames.hashes(take, active).subList(29, 89));
        assertThat(after.subList(107, 226)).isEqualTo(before.subList(107, 226));
        // 部分封装器会写入 226 个包却只播放 225 帧。交给播放器的预览也必须能解码完整片尾。
        var preview = frames.inspect(output.preview(), active);
        assertThat(preview.frames()).isEqualTo(226);
        assertThat(preview.format().rate()).isEqualTo(new Rate(24, 1));
        assertThat(frames.inspect(output.master(), active).audio()).isEqualTo(new Audio("aac", 32000, 0, 301056));
        assertThat(frames.audio(output.master(), 301056, active)).hasSize(295)
                .isEqualTo(frames.audio(original, 301056, active));
    }

    // 三镜试点实测切点为 74、145。仅换末镜时，不能提前到稿面第 144 帧或重复相邻原声。
    @Test
    @EnabledIfEnvironmentVariable(named = "RETAKE_FFMPEG_TEST", matches = "true")
    void replacesOnlyLastMeasuredShotAndPreservesTenSecondsOfAudio(@TempDir Path dir) throws IOException {
        Path original = dir.resolve("three-shots.mp4");
        runner.run(List.of("ffmpeg", "-v", "error", "-f", "lavfi", "-i", "testsrc2=size=96x64:rate=24:duration=10",
                "-f", "lavfi", "-i", "sine=frequency=220:sample_rate=48000:duration=10",
                "-c:v", "libx264", "-c:a", "aac", original.toString()), dir, original, active);
        var replacement = candidate(dir, "rgbtestsrc", 95);
        var edit = new Edit("M06", new Range(145, 240), 0);
        var output = composer.compose(original, Map.of("M06", replacement), new Range(0, 240),
                List.of(74, 145), List.of(edit), active);
        var result = frames.hashes(output.master(), active);
        assertThat(result).hasSize(240);
        assertThat(result.subList(0, 145)).isEqualTo(frames.hashes(original, active).subList(0, 145));
        assertThat(result.subList(145, 240)).isEqualTo(frames.hashes(replacement, active));
        var index = frames.inspect(output.master(), active);
        assertThat(index.audio()).isEqualTo(new Audio("aac", 48000, 0, 480000));
        assertThat(frames.audio(output.master(), 480000, active)).isEqualTo(frames.audio(original, 480000, active));
    }

    // 亮暗交替的片段应收敛到相同亮度。相邻镜头的像素、全部原声包和总时长仍须原样保留。
    @Test
    @EnabledIfEnvironmentVariable(named = "RETAKE_FFMPEG_TEST", matches = "true")
    void deflickerStaysInsideSelectedFrames(@TempDir Path dir) throws IOException {
        Path original = dir.resolve("flash.mp4");
        runner.run(List.of("ffmpeg", "-v", "error", "-f", "lavfi", "-i",
                "color=s=96x64:r=24:d=2,geq=lum='if(between(N,12,35),if(mod(N,2),160,80),32)':cb=128:cr=128",
                "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000:d=2", "-c:v", "libx264",
                "-crf", "0", "-c:a", "aac", original.toString()), dir, original, active);
        var span = new Range(12, 36);
        var filtered = composer.deflicker(original, span, 4, active);
        var output = composer.compose(original, Map.of("fix", filtered), new Range(0, 48), List.of(12, 36),
                List.of(new Edit("fix", span, 0)), active);
        var before = frames.hashes(original, active);
        var after = frames.hashes(output.master(), active);
        assertThat(after).hasSize(48);
        assertThat(after.subList(0, 12)).isEqualTo(before.subList(0, 12));
        assertThat(after.subList(36, 48)).isEqualTo(before.subList(36, 48));
        assertThat(before.subList(12, 36).stream().distinct()).hasSize(2);
        assertThat(after.subList(12, 33).stream().distinct()).hasSize(1);
        assertThat(after.get(12)).isNotIn(before);
        assertThat(output.audioPackets()).isPositive();
        assertThat(frames.audio(output.master(), 96000, active)).isEqualTo(frames.audio(original, 96000, active));
    }

    private List<String> joined(List<String> left, List<String> right) {
        var result = new ArrayList<>(left);
        result.addAll(right);
        return result;
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "RETAKE_FFMPEG_TEST", matches = "true")
    void fractionalRateKeepsExactPtsWhenSilentWorkStartsAfterZero(@TempDir Path dir) throws IOException {
        Path original = candidate(dir, "testsrc2", 72, "24000/1001");
        Path take = candidate(dir, "testsrc", 10, "24000/1001");
        var output = composer.compose(original, Map.of("a", take), new Range(17, 55), List.of(),
                List.of(new Edit("a", new Range(19, 25), 4)), active);
        var index = frames.inspect(output.master(), active);
        assertThat(index.format().rate()).isEqualTo(new Rate(24000, 1001));
        var source = frames.hashes(original, active);
        var result = frames.hashes(output.master(), active);
        assertThat(result).hasSize(38);
        assertThat(result.subList(0, 2)).isEqualTo(source.subList(17, 19));
        assertThat(result.subList(2, 8)).isEqualTo(frames.hashes(take, active).subList(4, 10));
        assertThat(result.subList(8, 38)).isEqualTo(source.subList(25, 55));
        var wrongRate = frames.inspect(candidate(dir, "rgbtestsrc", 10), active);
        assertThatThrownBy(() -> index.compatible(wrongRate)).isInstanceOf(BusinessException.class);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "RETAKE_FFMPEG_TEST", matches = "true")
    void preservesSilentSixFrameBoundariesAndBothSingleFrameEdges(@TempDir Path dir) throws IOException {
        Path base = candidate(dir, "testsrc2", 336);
        Path take = candidate(dir, "testsrc", 120);
        var edits = List.of(new Edit("a", new Range(0, 1), 0), new Edit("a", new Range(60, 66), 24),
                new Edit("a", new Range(335, 336), 119));
        var output = composer.compose(base, Map.of("a", take), work, cuts, edits, active);
        assertThat(frames.inspect(output.master(), active).audio()).isNull();
        var source = frames.hashes(base, active);
        var chosen = frames.hashes(take, active);
        var result = frames.hashes(output.master(), active);
        assertThat(result.getFirst()).isEqualTo(chosen.getFirst());
        assertThat(result.subList(1, 60)).isEqualTo(source.subList(1, 60));
        assertThat(result.subList(60, 66)).isEqualTo(chosen.subList(24, 30));
        assertThat(result.subList(66, 335)).isEqualTo(source.subList(66, 335));
        assertThat(result.getLast()).isEqualTo(chosen.getLast());
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "RETAKE_FFMPEG_TEST", matches = "true")
    void refusesAGapInDecodedTimestampsAndPartialAudioSampleBoundaries(@TempDir Path dir) throws IOException {
        Path variable = dir.resolve("gap.mp4");
        runner.run(List.of("ffmpeg", "-v", "error", "-f", "lavfi", "-i", "testsrc2=size=96x64:rate=24",
                "-vf", "setpts=PTS+gte(N\\,3)", "-fps_mode", "passthrough", "-frames:v", "10",
                "-c:v", "libx264", variable.toString()), dir, variable, active);
        assertThatThrownBy(() -> frames.inspect(variable, active)).hasMessageContaining("固定帧率");
        var source = frames.inspect(candidate(dir, "testsrc2", 24), active);
        var audio = new Index(source.format(), 24, source.timescale(), new Audio("aac", 32000, 0, 32000));
        assertThatThrownBy(() -> audio.validateWork(new Range(0, 23))).hasMessageContaining("采样点");
        assertThatThrownBy(() -> audio.validateWork(new Range(3, 24))).hasMessageContaining("音频起始包");
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "RETAKE_FFMPEG_TEST", matches = "true")
    void repeatedAndUnsortedGuidesKeepTheExactDecodedFrameForEachTarget(@TempDir Path dir) throws IOException {
        Path base = candidate(dir, "testsrc2", 336);
        var images = frames.extract(base, List.of(263, 47, 101, 47, 0), active);
        assertThat(images.keySet()).containsExactly(0, 47, 101, 263);
        for (var entry : images.entrySet()) {
            Path single = dir.resolve("single.png");
            runner.run(List.of("ffmpeg", "-v", "error", "-y", "-i", base.toString(),
                    "-vf", "select=eq(n\\," + entry.getKey() + ")", "-frames:v", "1",
                    "-update", "1", single.toString()), dir, single, active);
            assertThat(Files.mismatch(entry.getValue(), single)).isEqualTo(-1);
        }
        assertThatThrownBy(() -> frames.extract(base, List.of(0, 336), active)).hasMessageContaining("全部衔接画面");
    }

    private Path candidate(Path dir, String name, int count) throws IOException {
        return candidate(dir, name, count, "24");
    }

    private Path candidate(Path dir, String name, int count, String rate) throws IOException {
        Path target = dir.resolve(name + ".mp4");
        runner.run(List.of("ffmpeg", "-v", "error", "-f", "lavfi", "-i", name + "=size=96x64:rate=" + rate,
                "-vf", "setsar=1", "-pix_fmt", "yuv420p", "-frames:v", String.valueOf(count),
                "-c:v", "libx264", target.toString()), dir, target, active);
        return target;
    }
}

package com.stonewu.fusion.service.storyboard.retake;

import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.media.job.MediaProcessRunner;
import com.stonewu.fusion.service.production.PixelRepair;
import com.stonewu.fusion.service.storyboard.retake.RetakeTimeline.Format;
import com.stonewu.fusion.service.storyboard.retake.RetakeTimeline.Index;
import com.stonewu.fusion.service.storyboard.retake.RetakeTimeline.Range;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

record PixelSequence(String ffmpeg, MediaProcessRunner runner) {
    private void decode(Path source, Range range, Path raw, Runnable active) throws IOException {
        String filter = "trim=start_frame=" + range.start() + ":end_frame=" + range.end();
        runner.run(List.of(ffmpeg, "-nostdin", "-v", "error", "-xerror", "-y", "-protocol_whitelist", "file",
                "-i", source.toString(), "-map", "0:v:0", "-vf", filter, "-fps_mode", "passthrough",
                "-f", "rawvideo", "-pix_fmt", "yuv420p", raw.toString()), raw.getParent(), raw, active);
    }

    private void color(List<String> command, String option, String value) {
        if (value != null) {
            command.addAll(List.of(option, value));
        }
    }

    private void encode(Format format, Path raw, Path output, Runnable active) throws IOException {
        String size = format.width() + "x" + format.height();
        String rate = format.rate().numerator() + "/" + format.rate().denominator();
        var command = new ArrayList<>(List.of(ffmpeg, "-nostdin", "-v", "error", "-xerror", "-protocol_whitelist", "file",
                "-f", "rawvideo", "-pixel_format", "yuv420p", "-video_size", size, "-framerate", rate, "-i", raw.toString(),
                "-c:v", "libx264", "-crf", "0", "-preset", "veryfast", "-fps_mode", "passthrough"));
        if (format.aspect() != null) {
            command.addAll(List.of("-vf", "setsar=1/1"));
        }
        color(command, "-colorspace", format.space());
        color(command, "-color_primaries", format.primaries());
        color(command, "-color_trc", format.transfer());
        color(command, "-color_range", format.range());
        command.add(output.toString());
        runner.run(command, raw.getParent(), output, active);
    }

    Path render(Path base, Index index, Range range, PixelRepair patch, Runnable active) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        var format = index.format();
        if (format.aspect() != null && !"1:1".equals(format.aspect())) {
            throw new BusinessException("局部修补需要方形像素原片，请核对画面比例");
        }
        int w = format.width();
        int h = format.height();
        int size = Math.toIntExact((long) w * h * 3 / 2);
        Path raw = base.resolveSibling("region.yuv");
        Path check = base.resolveSibling("check.yuv");
        Path output = base.resolveSibling("region-" + range.start() + ".mp4");
        if (Files.getFileStore(base).getUsableSpace() < (long) size * range.length() * 3 + 256L * 1024 * 1024) {
            throw new IOException("修补画面的临时空间不足");
        }
        try {
            byte[] clean = null;
            if (patch.reference() != null) {
                decode(base, new Range(patch.reference(), patch.reference() + 1), check, active);
                if (Files.size(check) != size) {
                    throw new IOException("参考帧尺寸不一致");
                }
                clean = Files.readAllBytes(check);
            }
            decode(base, range, raw, active);
            if (Files.size(raw) != (long) size * range.length()) {
                throw new IOException("修补帧数不一致");
            }
            try (var file = new RandomAccessFile(raw.toFile(), "rw")) {
                var pixels = new byte[size];
                for (int i = range.start(); i < range.end(); i++) {
                    active.run();
                    long offset = file.getFilePointer();
                    file.readFully(pixels);
                    patch.apply(pixels, w, h, i, clean);
                    file.seek(offset);
                    file.write(pixels);
                }
            }
            encode(format, raw, output, active);
            decode(output, new Range(0, range.length()), check, active);
            if (Files.mismatch(raw, check) != -1) {
                throw new IOException("修补结果与指定像素不一致");
            }
            return output;
        } finally {
            Files.deleteIfExists(raw);
            Files.deleteIfExists(check);
        }
    }
}

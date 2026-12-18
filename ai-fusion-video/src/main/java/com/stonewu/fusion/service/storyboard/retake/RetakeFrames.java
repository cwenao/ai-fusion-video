package com.stonewu.fusion.service.storyboard.retake;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.media.job.MediaProcessRunner;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static com.stonewu.fusion.service.storyboard.retake.RetakeTimeline.*;

@Component
class RetakeFrames {
    private final ObjectMapper mapper;
    private final MediaProcessRunner runner;
    private final String ffprobe;
    private final String ffmpeg;

    RetakeFrames(ObjectMapper mapper, MediaProcessRunner runner,
                 @Value("${video.compose.ffprobe-path:ffprobe}") String ffprobe,
                 @Value("${video.compose.ffmpeg-path:ffmpeg}") String ffmpeg) {
        this.mapper = mapper;
        this.runner = runner;
        this.ffprobe = ffprobe;
        this.ffmpeg = ffmpeg;
    }

    Index inspect(Path file, Runnable active) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        JsonNode streams = probe(file, active, "-show_streams").path("streams");
        JsonNode video = null;
        Audio audio = null;
        for (JsonNode stream : streams) {
            String type = stream.path("codec_type").asText();
            if (type.equals("video")) {
                if (video != null || stream.has("side_data_list") || stream.path("disposition").path("attached_pic").asInt() != 0) {
                    throw new BusinessException("请使用无旋转和附加画面的单视频流素材");
                }
                video = stream;
            } else if (type.equals("audio")) {
                if (audio != null || !stream.has("duration_ts") || !stream.has("start_pts")) {
                    throw new BusinessException("请使用时间信息完整的单音轨素材");
                }
                audio = new Audio(stream.path("codec_name").asText(), timescale(stream),
                        stream.get("start_pts").longValue(), stream.get("duration_ts").longValue());
            }
        }
        if (video == null || !"yuv420p".equals(video.path("pix_fmt").asText())) {
            throw new BusinessException("当前无损修订支持 8 位 YUV 4:2:0 画面，请检查视频格式");
        }
        int scale = timescale(video);
        String fps = video.path("avg_frame_rate").asText();
        if (!fps.matches("[1-9][0-9]{0,8}/[1-9][0-9]{0,8}")) {
            throw new BusinessException("无法确定素材的实际帧率");
        }
        String[] pair = fps.split("/");
        Rate rate = new Rate(Integer.parseInt(pair[0]), Integer.parseInt(pair[1]));
        var frames = probe(file, active, "-select_streams", "v:0", "-show_entries", "frame=pts").path("frames");
        int index = 0;
        for (var frame : frames) {
            if (!frame.path("pts").isIntegralNumber()) {
                throw new BusinessException("缺少逐帧展示时间戳，请检查原件和媒体探测工具版本");
            }
            if (frame.path("pts").longValue() * rate.numerator() != (long) index * scale * rate.denominator()) {
                throw new BusinessException("只支持从零开始且展示时间戳连续的固定帧率素材");
            }
            index++;
        }
        if (index == 0 || video.path("duration_ts").asLong() * rate.numerator() != (long) index * scale * rate.denominator()) {
            throw new BusinessException("实际帧数与视频时长不符，请检查原件");
        }
        var format = new Format(video.path("width").asInt(), video.path("height").asInt(),
                video.path("pix_fmt").asText(), video.path("sample_aspect_ratio").textValue(),
                video.path("color_range").textValue(), video.path("color_space").textValue(),
                video.path("color_primaries").textValue(), video.path("color_transfer").textValue(), rate);
        return new Index(format, index, scale, audio);
    }

    private int timescale(JsonNode stream) {
        String timeBase = stream.path("time_base").asText();
        if (!timeBase.matches("1/[1-9][0-9]{0,8}")) {
            throw new BusinessException("素材时间基准不支持无损对齐");
        }
        return Integer.parseInt(timeBase.substring(2));
    }

    private JsonNode probe(Path file, Runnable active, String... options) throws IOException {
        var out = Files.createTempFile(file.getParent(), "index-", ".json");
        var args = new ArrayList<>(List.of(ffprobe, "-v", "error", "-protocol_whitelist", "file",
                "-of", "json"));
        args.addAll(List.of(options));
        args.add(file.toString());
        runner.capture(args, file.getParent(), out, active);
        if (Files.size(out) > 32 * 1024 * 1024) {
            throw new BusinessException("帧索引过大，请使用较短的分镜素材");
        }
        return mapper.readTree(out.toFile());
    }

    record Packet(long pts, long duration, String hash) {
    }

    // 保留负时间戳的 AAC 预滚包。裁尾只缩短末包的有效播放区间，包体不得重编码。
    List<Packet> audio(Path file, long until, Runnable active) throws IOException {
        var packets = probe(file, active, "-select_streams", "a:0", "-show_packets",
                "-show_entries", "packet=pts,duration,data_hash", "-show_data_hash", "sha256").path("packets");
        var result = new ArrayList<Packet>();
        long next = 0;
        for (var packet : packets) {
            long pts = packet.path("pts").asLong();
            long duration = packet.path("duration").asLong();
            if (pts >= until) {
                break;
            }
            if (!packet.has("pts") || !packet.has("data_hash") || duration <= 0
                    || (result.isEmpty() ? pts > 0 : pts != next)) {
                throw new BusinessException("音频包时间戳不连续，无法保留原声");
            }
            result.add(new Packet(pts, Math.min(duration, until - pts), packet.get("data_hash").asText()));
            next = pts + duration;
        }
        if (next < until) {
            throw new BusinessException("原声未覆盖工作区间");
        }
        return result;
    }

    List<String> hashes(Path file, Runnable active) throws IOException {
        var out = Files.createTempFile(file.getParent(), "hash-", ".txt");
        runner.run(List.of(ffmpeg, "-v", "error", "-xerror", "-y", "-protocol_whitelist", "file",
                "-i", file.toString(), "-map", "0:v:0", "-fps_mode", "passthrough",
                "-f", "framehash", "-hash", "sha256", out.toString()), file.getParent(), out, active);
        try (var lines = Files.lines(out)) {
            return lines.filter(line -> !line.startsWith("#"))
                    .map(line -> line.substring(line.lastIndexOf(',') + 1).strip()).toList();
        }
    }

    // 单次顺序解码，按帧号取回 PNG。候选各自的图序在提交时按帧号组装。
    Map<Integer, Path> extract(Path source, List<Integer> indices, Runnable active) throws IOException {
        var ordered = indices.stream().distinct().sorted().toList();
        var directory = Files.createTempDirectory(source.getParent(), "frames-");
        var expression = ordered.stream().map(index -> "eq(n\\," + index + ")").collect(Collectors.joining("+"));
        runner.run(List.of(ffmpeg, "-v", "error", "-xerror", "-y", "-protocol_whitelist", "file",
                "-i", source.toAbsolutePath().toString(), "-map", "0:v:0", "-vf", "select=" + expression,
                "-frames:v", String.valueOf(ordered.size()), "-fps_mode", "passthrough", "-start_number", "0",
                directory.resolve("%d.png").toString()),
                directory, directory.resolve("0.png"), active);
        var result = new LinkedHashMap<Integer, Path>();
        for (int i = 0; i < ordered.size(); i++) {
            Path output = directory.resolve(i + ".png");
            if (!Files.isRegularFile(output) || Files.size(output) == 0) {
                throw new BusinessException("未能读取全部衔接画面，请核对底片帧数");
            }
            result.put(ordered.get(i), output);
        }
        return result;
    }
}

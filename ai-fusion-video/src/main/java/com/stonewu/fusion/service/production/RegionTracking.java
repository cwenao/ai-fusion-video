package com.stonewu.fusion.service.production;

import com.stonewu.fusion.service.production.LocalModelCatalog.Capability;
import com.stonewu.fusion.service.production.LocalModelCatalog.Tool;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.stonewu.fusion.entity.production.ProductionEntry;
import com.stonewu.fusion.service.editor.MediaIndex;
import com.stonewu.fusion.service.media.MediaContentReader;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.media.job.MediaProcessRunner;
import com.stonewu.fusion.service.production.PixelRepair.Key;
import com.stonewu.fusion.service.production.ProductionProtocol.Source;
import com.stonewu.fusion.service.production.ProductionProtocol.Version;
import com.stonewu.fusion.service.production.TakeRepairs.FrameNumber;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.FileSystemUtils;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

import static com.stonewu.fusion.service.editor.EditorProtocol.conflict;
import static com.stonewu.fusion.service.editor.EditorProtocol.invalid;

/** 原片灰度模板平移估计。手动定点重置模板，低纹理、歧义和突变须交回人工定位。 */
@Component
@RequiredArgsConstructor
public class RegionTracking {
    static final String KIND = "TRACK";
    private final ProductionStore db;
    private final MediaContentReader reader;
    private final LocalModelCatalog catalog;
    private final CaptionEngine engine;
    private final MediaProcessRunner processes;
    @Value("${video.compose.ffmpeg-path}")
    private String ffmpeg;

    public record Recognition(@NotNull @Pattern(regexp = "[0-9a-f]{64}") String capabilityDigest,
                              @JsonDeserialize(using = FrameNumber.class) @NotNull @Min(1) @Max(24) Integer step) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Request(@NotNull @Valid Version cutMap, @NotBlank String regionId,
                          @JsonDeserialize(using = FrameNumber.class) @NotNull @PositiveOrZero Integer start,
                          @JsonDeserialize(using = FrameNumber.class) @NotNull @Positive Integer end,
                          @JsonDeserialize(using = FrameNumber.class) @NotNull @Min(12) @Max(4096) Integer width,
                          @JsonDeserialize(using = FrameNumber.class) @NotNull @Min(12) @Max(512) Integer height,
                          @NotEmpty @Size(max = 32) List<@Valid @NotNull Key> keys, @Valid Recognition recognition) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Work(Request input, Source source, int width, int height, Capability capability) {
    }

    record Suggestion(String status, int frame, List<Key> keys) {
    }

    Object render(ProductionEntry row, Runnable active) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        active.run();
        var work = db.read(row, Work.class);
        if (!row.getDigest().equals(db.json.hash(work))) {
            throw conflict("选区分析参数不一致，请重新提交");
        }
        var request = work.input();
        var root = Files.createTempDirectory("fusion-tracking-");
        try {
            var raw = root.resolve("gray.raw");
            var source = root.resolve("take");
            reader.copy(work.source().mediaId(), ProductionQueue.scope(row).actor(), source, 512L * 1024 * 1024, active);
            if (!MediaIndex.hash(source).equals(work.source().sha256())) {
                throw conflict("原片摘要不一致，请核对版本");
            }
            var filter = "trim=start_frame=" + request.start() + ":end_frame=" + request.end();
            processes.run(List.of(ffmpeg, "-nostdin", "-v", "error", "-xerror", "-protocol_whitelist", "file",
                    "-i", source.toString(), "-map", "0:v:0", "-vf", filter, "-fps_mode", "passthrough",
                    "-f", "rawvideo", "-pix_fmt", "gray", raw.toString()), root, raw, active);
            if (Files.size(raw) != (long) work.width() * work.height() * (request.end() - request.start())) {
                throw invalid("视频帧数或尺寸与原片记录不符");
            }
            try (var stream = new DataInputStream(Files.newInputStream(raw))) {
                if (request.recognition() != null) {
                    var capability = catalog.require(Tool.CAPTION, request.recognition().capabilityDigest());
                    if (!capability.equals(work.capability())) {
                        throw conflict("字幕识别工具已变更，请重新提交");
                    }
                    return engine.scan(root, stream, work, capability, active);
                }
                return estimate(request, work.width(), work.height(), stream, active);
            }
        } finally {
            FileSystemUtils.deleteRecursively(root);
        }
    }

    static Suggestion estimate(Request request, int w, int h, DataInputStream frames, Runnable active) throws IOException {
        byte[] pixels = new byte[w * h];
        var all = new ArrayList<Key>();
        int[] offsets = samples(w, request.width(), request.height());
        var anchor = new int[offsets.length];
        var recent = new int[offsets.length];
        Key current = null;
        int manual = 0;
        for (int frame = request.start(); frame < request.end(); frame++) {
            if ((frame - request.start()) % 8 == 0) {
                active.run();
            }
            frames.readFully(pixels);
            boolean fixed = manual < request.keys().size() && request.keys().get(manual).frame() == frame;
            if (fixed) {
                current = request.keys().get(manual++);
            } else {
                current = locate(frame, current, pixels, w, h, request, offsets, recent, anchor);
                if (current == null) {
                    return new Suggestion("UNCERTAIN", frame, List.of());
                }
            }
            int base = current.y() * w + current.x();
            for (int i = 0; i < offsets.length; i++) {
                recent[i] = pixels[base + offsets[i]] & 255;
            }
            if (fixed) {
                System.arraycopy(recent, 0, anchor, 0, offsets.length);
            }
            all.add(current);
        }
        return compress(request, all);
    }

    private static int[] samples(int stride, int width, int height) {
        int cols = Math.min(width, 16);
        int rows = Math.min(height, 16);
        int[] offsets = new int[cols * rows];
        for (int y = 0; y < rows; y++) {
            for (int x = 0; x < cols; x++) {
                offsets[y * cols + x] = (2 * y + 1) * height / (2 * rows) * stride + (2 * x + 1) * width / (2 * cols);
            }
        }
        return offsets;
    }

    private static Key locate(int frame, Key previous, byte[] pixels, int w, int h, Request request,
                              int[] offsets, int[] recent, int[] anchor) {
        int min = 255;
        int max = 0;
        for (int value : recent) {
            min = Math.min(min, value);
            max = Math.max(max, value);
        }
        if (max - min < 24) {
            return null;
        }
        int[] scores = new int[17 * 17];
        int best = Integer.MAX_VALUE;
        int winner = -1;
        for (int index = 0; index < scores.length; index++) {
            int x = previous.x() + 2 * (index % 17 - 8);
            int y = previous.y() + 2 * (index / 17 - 8);
            if (x < 0 || x + request.width() > w || y < 0 || y + request.height() > h) {
                scores[index] = Integer.MAX_VALUE;
                continue;
            }
            int score = 0;
            for (int i = 0; i < offsets.length; i++) {
                int value = pixels[y * w + x + offsets[i]] & 255;
                score += 3 * Math.abs(value - recent[i]) + Math.abs(value - anchor[i]);
            }
            scores[index] = score;
            if (score < best) {
                best = score;
                winner = index;
            }
        }
        if (best > 4 * offsets.length * 22) {
            return null;
        }
        for (int i = 0; i < scores.length; i++) {
            if (Math.abs(i % 17 - winner % 17) <= 1 && Math.abs(i / 17 - winner / 17) <= 1) {
                continue;
            }
            if (scores[i] - best <= 4 * offsets.length * 2) {
                return null;
            }
        }
        return new Key(frame, previous.x() + 2 * (winner % 17 - 8), previous.y() + 2 * (winner / 17 - 8));
    }

    // 保留所有人工锚点，用正式修补的偶数像素插值规则选择误差最大的帧，不能截断超限轨迹。
    private static Suggestion compress(Request request, List<Key> all) {
        var selected = new TreeMap<Integer, Key>();
        request.keys().forEach(key -> selected.put(key.frame(), key));
        while (true) {
            var keys = List.copyOf(selected.values());
            var path = new PixelRepair("MOSAIC", request.width(), request.height(), keys, null);
            int max = 2;
            Key next = null;
            for (var point : all) {
                var predicted = path.at(point.frame());
                int error = Math.max(Math.abs(predicted.x() - point.x()), Math.abs(predicted.y() - point.y()));
                if (error > max) {
                    next = point;
                    max = error;
                }
            }
            if (next == null) {
                return new Suggestion("READY", all.getLast().frame(), keys);
            }
            if (keys.size() == 32) {
                return new Suggestion("TOO_COMPLEX", next.frame(), List.of());
            }
            selected.put(next.frame(), next);
        }
    }
}

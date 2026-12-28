package com.stonewu.fusion.service.production;

import com.stonewu.fusion.service.supervision.ComplianceLexicon;
import com.stonewu.fusion.service.editor.EditorProtocol.Scope;
import com.stonewu.fusion.service.editor.MediaIndex;
import com.stonewu.fusion.service.media.MediaContentReader;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.production.ProductionProtocol.Source;
import com.stonewu.fusion.service.production.ProductionProtocol.SyncPoint;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Pattern;

import static com.stonewu.fusion.service.editor.EditorProtocol.*;

@Component
@RequiredArgsConstructor
public class SubtitleTrack {
    private final ComplianceLexicon lexicon;

    private final ProductionStore db;
    private final MediaContentReader content;

    public record Preview(@Valid @NotNull Source source, @Size(min = 1, max = 2) List<@Valid @NotNull SyncPoint> sync) {
    }

    record Cue(int startMs, int endMs, String text) {
    }

    record Summary(int count, int lastMs, String digest) {
    }

    private static final int LIMIT = 8 * 1024 * 1024;
    private static final String TIME = "((?:[0-9]{1,2}:)?[0-5][0-9]:[0-5][0-9][.,][0-9]{3})";
    private static final Pattern TIMING = Pattern.compile(TIME + "[ \\t]+-->[ \\t]+" + TIME);

    // Toonflow videoSubtitleTiming.ts 的字幕分块与锚点校时。以整数毫秒计算，不裁掉超出时间线的句子。
    private static int milliseconds(String value) {
        var parts = value.split("[:,.]");
        int ms = 0;
        for (int i = 0; i < parts.length - 1; i++) {
            ms = 60 * ms + Integer.parseInt(parts[i]);
        }
        return ms * 1000 + Integer.parseInt(parts[parts.length - 1]);
    }

    private static int align(int ms, List<SyncPoint> sync) {
        if (sync == null) {
            return ms;
        }
        var first = sync.getFirst();
        long distance = ms - first.sourceMs();
        if (sync.size() == 2) {
            int from = sync.getLast().sourceMs() - first.sourceMs();
            int to = sync.getLast().targetMs() - first.targetMs();
            if (from <= 0 || to <= 0) {
                throw invalid("字幕和画面的第二个锚点须晚于第一个");
            }
            distance = Math.floorDiv(distance * to + from / 2, from);
        }
        long result = first.targetMs() + distance;
        if (result < 0 || result >= 360000000) {
            throw invalid("校时后字幕超出有效范围，请调整锚点");
        }
        return (int) result;
    }

    // 以时码划分原始正文，避免紧凑匹配把时码末尾的毫秒误认为下一句的剂量或倍数。
    private static final Pattern CUE_HEADER = Pattern.compile("(?m)^(?:[0-9]+\\R)?" + TIMING.pattern() + "\\R");

    public List<Cue> checked(long project, String input, List<SyncPoint> sync) {
        lexicon.require(project, "SUBTITLE", "PROJECT", project, CUE_HEADER.split(input));
        var cues = parse(input, sync);
        lexicon.require(project, "SUBTITLE", "PROJECT", project, cues.stream().map(Cue::text).toList());
        return cues;
    }

    static List<Cue> parse(String input, List<SyncPoint> sync) {
        var text = input.replaceFirst("^\uFEFF", "").replace("\r\n", "\n").replace('\r', '\n').strip();
        var blocks = text.split("\n[ \\t]*\n");
        boolean vtt = blocks[0].equals("WEBVTT");
        var cues = new ArrayList<Cue>();
        for (int i = vtt ? 1 : 0; i < blocks.length; i++) {
            String block = blocks[i].strip();
            if (block.isEmpty()) {
                continue;
            }
            if (cues.size() == 10000) {
                throw invalid("一条字幕轨最多 10000 句");
            }
            var lines = block.split("\n", 3);
            int index = lines[0].contains("-->") ? 0 : 1;
            if (lines.length < index + 2 || index == 1 && !vtt && !lines[0].matches("[0-9]+")) {
                throw invalid("请核对第 " + (cues.size() + 1) + " 句的编号和内容");
            }
            var match = TIMING.matcher(lines[index].strip());
            String value = block.substring(block.indexOf('\n', index == 0 ? 0 : lines[0].length() + 1) + 1);
            if (!match.matches() || value.isBlank() || value.length() > 4000 || value.contains("-->")
                    || value.contains("<") || value.contains("{\\") || value.contains("\\N")) {
                throw invalid("第 " + (cues.size() + 1) + " 句格式不支持，请使用纯文本 SRT 或 WebVTT");
            }
            int start = align(milliseconds(match.group(1)), sync);
            int end = align(milliseconds(match.group(2)), sync);
            if (end <= start || !cues.isEmpty() && start < cues.getLast().endMs()) {
                throw invalid("第 " + (cues.size() + 1) + " 句时码倒序或重叠，请重新校时");
            }
            cues.add(new Cue(start, end, value));
        }
        if (cues.isEmpty()) {
            throw invalid("未找到有效字幕，请选择 UTF-8 编码的纯文本字幕");
        }
        return cues;
    }

    private static String timestamp(int ms) {
        return String.format(Locale.ROOT, "%02d:%02d:%02d,%03d", ms / 3600000, ms / 60000 % 60, ms / 1000 % 60, ms % 1000);
    }

    static String srt(List<Cue> cues) {
        var result = new StringBuilder();
        for (int i = 0; i < cues.size(); i++) {
            var cue = cues.get(i);
            result.append(i + 1).append('\n').append(timestamp(cue.startMs())).append(" --> ")
                    .append(timestamp(cue.endMs())).append('\n').append(cue.text()).append("\n\n");
        }
        return result.toString();
    }

    private List<Cue> read(Scope s, Source source, List<SyncPoint> sync) {
        MediaIoBoundary.requireOutsideTransaction();
        db.access.project(s, true);
        var file = db.media.get(source.mediaId(), s.actor());
        if (!Objects.equals(file.projectId(), s.project())) {
            throw denied();
        }
        if (!file.content().mimeType().equals("text/plain") || !Source.from(file).equals(source)
                || file.content().byteSize() > LIMIT) {
            throw invalid("请选择当前版本、8 MiB 以内的纯文本字幕");
        }
        try {
            Path path = Files.createTempFile("fusion-subtitle-", ".txt");
            try {
                content.copy(file.id(), s.actor(), path, LIMIT);
                if (!MediaIndex.hash(path).equals(source.sha256())) {
                    throw conflict("字幕文件已变化，请重新选择");
                }
                var cues = checked(s.project(), Files.readString(path), sync);
                db.access.project(s, true);
                return cues;
            } finally {
                Files.deleteIfExists(path);
            }
        } catch (IOException error) {
            throw invalid("字幕读取失败，请检查编码和素材状态");
        }
    }

    public Object preview(Scope s, Preview input) {
        db.access.installed(db.access.project(s, true), "fusion.sequence", "analysis.request");
        return Map.of("items", read(s, input.source(), input.sync()));
    }

    List<Cue> cues(Scope s, ProductionProtocol.Timeline input) {
        if (input.subtitles().isEmpty() && input.subtitleSync() == null) {
            return List.of();
        }
        if (input.subtitles().size() != 1) {
            throw invalid("请选择一份字幕再校时");
        }
        return read(s, input.subtitles().getFirst(), input.subtitleSync());
    }

    Summary freeze(Scope s, ProductionProtocol.Timeline input) {
        return summarize(cues(s, input));
    }

    Summary summarize(List<Cue> cues) {
        if (cues.isEmpty()) {
            return null;
        }
        return new Summary(cues.size(), cues.getLast().endMs(), db.json.hash(cues));
    }
}

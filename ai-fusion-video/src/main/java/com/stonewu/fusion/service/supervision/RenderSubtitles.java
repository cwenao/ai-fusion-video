package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService.SubtitleCue;
import com.stonewu.fusion.service.supervision.phase3a.Phase3aMediaSignalHelper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.stream.Stream;

/** 每镜只解析一次。片段、字幕流和缓存共用毫秒时间窗，用户文本不进入滤镜表达式。 */
@Component
@RequiredArgsConstructor
public class RenderSubtitles {
    private final Phase3aMediaSignalHelper painter;

    public record Line(long start, long end, String text, String speaker) {
    }

    public record Segment(long offset, List<Line> lines) {
    }

    public static Segment resolve(Long shot, double startSec, double duration, String explicit,
                                  List<SubtitleCue> cues, String speaker, String... dialogue) {
        long offset = Math.round(startSec * 1000);
        long end = Math.round((startSec + duration) * 1000);
        var lines = new ArrayList<Line>();
        String caption = clean(explicit);
        for (var cue : cues) {
            if (cue.shotId() != null && !Objects.equals(shot, cue.shotId())) {
                continue;
            }
            long from = Math.max(offset, Math.round(cue.startSec() * 1000));
            long to = Math.min(end, Math.round(cue.endSec() * 1000));
            String text = clean(cue.text());
            if (from < to && text != null) {
                lines.add(new Line(from - offset, to - offset, caption == null ? text : caption,
                        cue.speaker() == null ? speaker : cue.speaker()));
            }
        }
        if (lines.isEmpty()) {
            String text = caption != null ? caption : Stream.of(dialogue).map(RenderSubtitles::clean)
                    .filter(Objects::nonNull).findFirst().orElse(null);
            if (text != null) {
                lines.add(new Line(0, end - offset, text, speaker));
            }
        }
        lines.sort(Comparator.comparingLong(Line::start));
        long previous = 0;
        for (var line : lines) {
            if (line.start() < previous) {
                throw SupervisionException.invalid("同一镜头的字幕时间重叠，请调整字幕起止时间");
            }
            previous = line.end();
        }
        return new Segment(offset, List.copyOf(lines));
    }

    private static String clean(String text) {
        return text == null || text.isBlank() ? null : text.strip().replaceAll("\\R+", " ");
    }

    public void picture(List<String> args, String geometry, String camera, int width, int height, int fps,
                        Segment segment, String theme, int index, List<Path> cleanup) throws IOException {
        String base = geometry + ",setsar=1,fps=" + fps;
        if ("ZOOM_IN".equalsIgnoreCase(camera) || "ZOOM_OUT".equalsIgnoreCase(camera)) {
            String zoom = "ZOOM_IN".equalsIgnoreCase(camera) ? "min(1+0.0012*on,1.12)" : "max(1.12-0.0012*on,1)";
            base += ",zoompan=z='" + zoom + "':d=1:x='iw/2-iw/zoom/2':y='ih/2-ih/zoom/2':s="
                    + width + "x" + height + ":fps=" + fps;
        }
        base += ",format=yuv420p";
        if (segment.lines().isEmpty()) {
            args.addAll(List.of("-vf", base));
            return;
        }
        StringBuilder graph = new StringBuilder("[0:v]").append(base);
        int input = 0;
        for (var line : segment.lines()) {
            Path png = Files.createTempFile("afv-caption-", ".png");
            cleanup.add(png);
            painter.renderSubtitleOverlayPng(width, height, line.speaker(), line.text(), theme, index, png);
            args.addAll(List.of("-i", png.toString()));
            input++;
            graph.append("[base").append(input).append("];[base").append(input).append("][")
                    .append(input).append(":v]overlay=0:0:eof_action=repeat:enable='gte(t,")
                    .append(line.start()).append("/1000)*lt(t,").append(line.end()).append("/1000)'");
        }
        args.addAll(List.of("-filter_complex", graph.append("[out]").toString(), "-map", "[out]"));
    }

    public static void softTrack(List<String> args, List<Segment> segments, List<Path> cleanup)
            throws IOException {
        StringBuilder srt = new StringBuilder();
        int number = 0;
        for (var segment : segments) {
            for (var line : segment.lines()) {
                srt.append(++number).append('\n').append(time(segment.offset() + line.start())).append(" --> ")
                        .append(time(segment.offset() + line.end())).append('\n').append(line.text()).append("\n\n");
            }
        }
        if (number > 0) {
            Path track = Files.createTempFile("afv-caption-", ".srt");
            cleanup.add(track);
            Files.writeString(track, srt);
            args.addAll(List.of("-f", "srt", "-i", track.toString()));
        }
    }

    public static void mapTrack(List<String> args, int input, List<Segment> segments) {
        if (segments.stream().anyMatch(segment -> !segment.lines().isEmpty())) {
            args.addAll(List.of("-map", input + ":s:0", "-c:s", "mov_text", "-disposition:s:0", "0"));
        }
    }

    private static String time(long ms) {
        return String.format(Locale.ROOT, "%02d:%02d:%02d,%03d", ms / 3600000, ms / 60000 % 60, ms / 1000 % 60, ms % 1000);
    }
}

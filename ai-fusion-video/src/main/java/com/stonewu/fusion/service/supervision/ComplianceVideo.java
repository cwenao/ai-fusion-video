package com.stonewu.fusion.service.supervision;

import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.entity.supervision.DeliverySnapshot;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.editor.MediaIndex;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.media.job.MediaProcessRunner;
import com.stonewu.fusion.service.supervision.DeliverySnapshotService.Ticket;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.*;

import static com.stonewu.fusion.service.supervision.ComplianceLexicon.blocked;

@Service
@RequiredArgsConstructor
public class ComplianceVideo {
    private final DeliverySnapshotService snapshots;
    private final ComplianceLexicon lexicon;
    private final SubtitleOcrVerifier ocr;
    private final MediaProcessRunner runner;
    private final CanvasJson json;
    @Value("${video.compose.ffmpeg-path}")
    private String ffmpeg;
    @Value("${video.compose.ffprobe-path}")
    private String ffprobe;

    public record Segment(String mediaId, double seconds) {
    }

    private record Window(double start, double end, boolean generated) {
    }

    private DeliverySnapshot read(long project, long episode, Ticket ticket) {
        MediaIoBoundary.requireOutsideTransaction();
        var row = snapshots.inspect(project, episode, ticket.deliverySnapshotId());
        if (!row.getSnapshotDigest().equals(ticket.snapshotDigest())) {
            throw new DeliverySnapshotService.Stale();
        }
        return row;
    }

    private List<Window> windows(JsonNode targets, List<Segment> clips, boolean timeline) {
        var result = new ArrayList<Window>();
        double at = 0;
        for (var clip : clips) {
            String type = null;
            for (var target : targets) {
                if (clip.mediaId() != null && clip.mediaId().equals(target.path("mediaId").textValue())) {
                    String current = target.required("provenanceType").asText();
                    if (type != null && !type.equals(current)) {
                        throw blocked("PROVENANCE_CONFLICT");
                    }
                    type = current;
                }
            }
            if (type == null || !Double.isFinite(clip.seconds()) || clip.seconds() <= 0
                    || !timeline && !clip.mediaId().equals(targets.path(result.size()).path("mediaId").textValue())) {
                throw blocked("PROVENANCE_REQUIRED");
            }
            result.add(new Window(at, at + clip.seconds(), !"LIVE_ACTION".equals(type)));
            at += clip.seconds();
        }
        if (result.isEmpty() || !timeline && result.size() != targets.size()) {
            throw blocked("PROVENANCE_REQUIRED");
        }
        return result;
    }

    private JsonNode metadata(DeliverySnapshot row) {
        String producer = json.read(row.getPublishPageContextJson(), JsonNode.class).required("contentProducer").asText();
        String id = row.getId() + "-" + row.getSnapshotDigest();
        var data = Map.of("Label", "1", "ContentProducer", producer, "ProduceID", id,
                "ReservedCode1", row.getSnapshotDigest(), "ContentPropagator", producer,
                "PropagateID", id, "ReservedCode2", "");
        return json.object(Map.of("AIGC", data));
    }

    // 用几何图形绘制 AI 字样，避免依赖服务器字体。
    private void badge(Path path) throws IOException {
        var image = new BufferedImage(76, 40, BufferedImage.TYPE_INT_ARGB);
        var g = image.createGraphics();
        try {
            g.setColor(new Color(0, 0, 0, 220));
            g.fillRoundRect(0, 0, 76, 40, 10, 10);
            g.setColor(Color.YELLOW);
            g.fillPolygon(new int[]{9, 20, 28, 39, 32, 24, 16}, new int[]{33, 7, 7, 33, 33, 14, 33}, 7);
            g.fillRect(16, 23, 16, 5);
            g.fillRect(46, 7, 21, 5);
            g.fillRect(53, 11, 7, 18);
            g.fillRect(46, 28, 21, 5);
        } finally {
            g.dispose();
        }
        ImageIO.write(image, "png", path.toFile());
    }

    public void finish(long project, long episode, Ticket ticket, List<Segment> clips, Path file, Runnable active)
            throws IOException {
        var row = read(project, episode, ticket);
        if (row.getComplianceRulePackSha() == null) {
            return;
        }
        var body = json.read(row.getShotTargetsJson(), JsonNode.class);
        var spans = windows(body.required("targets"), clips, row.getManifestDigest() != null);
        var generated = spans.stream().filter(Window::generated).toList();
        JsonNode expected = generated.isEmpty() ? null : metadata(row);
        if (expected != null) {
            var work = file.getParent();
            var out = Files.createTempFile(work, "aigc-", ".mp4");
            var png = Files.createTempFile(work, "badge-", ".png");
            try {
                var cmd = new ArrayList<>(List.of(ffmpeg, "-nostdin", "-y", "-v", "error", "-i", file.toString()));
                if (body.at("/policy/badgeEnabled").booleanValue()) {
                    badge(png);
                    String enable = String.join("+", generated.stream().map(w -> String.format(Locale.ROOT,
                            "gte(t,%.9f)*lt(t,%.9f)", w.start(), w.end())).toList());
                    cmd.addAll(List.of("-i", png.toString(), "-filter_complex",
                            "[0:v][1:v]overlay=8:8:enable='" + enable + "'[marked]", "-map", "[marked]",
                            "-c:v", "libx264", "-profile:v", "high", "-preset", "fast", "-crf", "18",
                            "-pix_fmt", "yuv420p", "-threads", "2"));
                } else {
                    cmd.addAll(List.of("-map", "0:v", "-c:v", "copy"));
                }
                cmd.addAll(List.of("-map", "0:a?", "-map", "0:s?", "-c:a", "copy", "-c:s", "copy",
                        "-movie_timescale", "48000", "-movflags", "+faststart+use_metadata_tags",
                        "-metadata", "AIGC=" + json.write(expected), out.toString()));
                runner.run(cmd, work, out, active);
                Files.move(out, file, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(out);
                Files.deleteIfExists(png);
            }
            probe(ticket, file, expected, active);
        }
        var lines = new ArrayList<String>();
        for (var span : spans) {
            var reading = ocr.read(file, Math.round((span.start() + span.end()) * 500),
                    new BoundedSelfHealService.Region(0.05, 0.65, 0.9, 0.3));
            if (reading.confidence() < 0) {
                throw blocked("SUBTITLE_OCR_UNAVAILABLE");
            }
            lines.add(reading.text());
        }
        lexicon.require(project, "FINAL_OCR", "SNAPSHOT", row.getId(), lines);
        snapshots.recordOutput(ticket, MediaIndex.hash(file), expected);
    }

    public void mixed(long project, long episode, Ticket ticket, Path file, Runnable active) throws IOException {
        var row = read(project, episode, ticket);
        if (row.getComplianceRulePackSha() != null) {
            var expected = verifyTags(ticket, file, active, row);
            snapshots.recordOutput(ticket, MediaIndex.hash(file), expected);
        }
    }

    public void verifyDerivative(long project, long episode, Ticket ticket, Path file) throws IOException {
        var row = read(project, episode, ticket);
        if (row.getComplianceRulePackSha() != null) {
            verifyTags(ticket, file, () -> {
            }, row);
        }
    }

    public void verify(long project, long episode, Ticket ticket, Path file, Runnable active) throws IOException {
        var row = read(project, episode, ticket);
        if (row.getComplianceRulePackSha() == null) {
            return;
        }
        verifyTags(ticket, file, active, row);
        snapshots.checkOutput(ticket, MediaIndex.hash(file));
    }

    private JsonNode verifyTags(Ticket ticket, Path file, Runnable active, DeliverySnapshot row) throws IOException {
        JsonNode expected = null;
        for (var target : json.read(row.getShotTargetsJson(), JsonNode.class).required("targets")) {
            if (!"LIVE_ACTION".equals(target.path("provenanceType").asText())) {
                expected = metadata(row);
                probe(ticket, file, expected, active);
                break;
            }
        }
        return expected;
    }

    private void probe(Ticket ticket, Path file, JsonNode expected, Runnable active) throws IOException {
        var result = Files.createTempFile(file.getParent(), "probe-", ".json");
        try {
            runner.capture(List.of(ffprobe, "-v", "error", "-show_entries", "format_tags=AIGC",
                    "-of", "json", file.toString()), file.getParent(), result, active);
            String tag = json.read(Files.readString(result), JsonNode.class).at("/format/tags/AIGC").textValue();
            if (tag == null || !expected.equals(json.read(tag, JsonNode.class))) {
                throw blocked("GB45438_METADATA_MISSING");
            }
        } catch (IOException | IllegalStateException | SupervisionException failure) {
            snapshots.quarantine(ticket, "GB45438_METADATA_MISSING:" + MediaIndex.hash(file));
            throw blocked("GB45438_METADATA_MISSING");
        } finally {
            Files.deleteIfExists(result);
        }
    }
}

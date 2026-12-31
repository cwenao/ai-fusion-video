package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.entity.storyboard.StoryboardItem;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import com.stonewu.fusion.service.supervision.phase3a.RenderSegmentCache;
import com.stonewu.fusion.service.supervision.phase4a.Phase4aOwnershipHelper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 生成局部审片片段。独立于正式签署和发布，不替换已签母版。 */
@Service
@RequiredArgsConstructor
public class CanvasHotSplice {
    private final RenderSegmentCache cache;
    private final Phase4aOwnershipHelper ownership;
    private final Phase2aManagedMediaHelper media;

    public record Clip(String mediaId, int frames, int cacheHits) {
    }

    private int frames(StoryboardItem shot) {
        return ShotFrames.of(shot.getDuration().doubleValue(), 24).frames();
    }

    public Clip render(long project, long episode, long target, String mediaId, CanvasActor actor) {
        MediaIoBoundary.requireOutsideTransaction();
        var shots = ownership.findShotsByEpisode(project, episode);
        int offset = 0;
        int center = -1;
        for (var shot : shots) {
            if (shot.getId() == target && MediaReference.of(mediaId).equals(Phase2aManagedMediaHelper.shotVideoReference(shot))) {
                center = offset + frames(shot) / 2;
            }
            offset += frames(shot);
        }
        if (center < 0) {
            throw ApprovalDependencyDigestService.stale();
        }
        int length = Math.min(offset, 15 * 24);
        int start = Math.clamp(center - length / 2, 0, offset - length);
        List<Path> files = new ArrayList<>();
        try {
            int cursor = 0;
            int hits = 0;
            var entries = new ArrayList<String>();
            for (var shot : shots) {
                int from = Math.max(0, start - cursor);
                int to = Math.min(frames(shot), start + length - cursor);
                cursor += frames(shot);
                if (to <= from) {
                    continue;
                }
                String id = media.normalizeAndVerifyProjectMedia(project, Phase2aManagedMediaHelper.shotVideoReference(shot));
                var key = cache.key(project, shot.getId(), id, null, List.of(), List.of("redline-v1", from, to));
                var part = temp(files, ".mp4");
                if (cache.restore(key, actor, part)) {
                    hits++;
                } else {
                    var input = media.copyManagedMediaToTemp(project, id, actor, "redline-", ".mp4");
                    files.add(input);
                    var probe = media.probeFile(input);
                    if (probe.durationSec() * 24 + .5 < to) {
                        throw HonestDeliveryHardGate.missing();
                    }
                    var args = new ArrayList<>(List.of("-ss", seconds(from), "-i", input.toString()));
                    if (!probe.hasAudio()) {
                        args.addAll(List.of("-f", "lavfi", "-i", "anullsrc=r=48000:cl=stereo"));
                    }
                    args.addAll(List.of("-t", seconds(to - from), "-vf",
                            "fps=24,scale=960:540:force_original_aspect_ratio=decrease,pad=960:540:(ow-iw)/2:(oh-ih)/2,setsar=1",
                            "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "-ar", "48000",
                            "-ac", "2", "-c:a", "alac", part.toString()));
                    media.runFfmpeg(args, 60);
                    cache.save(key, actor, part);
                }
                entries.add("file '" + part.getFileName() + "'");
            }
            var concat = temp(files, ".txt");
            Files.write(concat, entries);
            var output = temp(files, ".mp4");
            media.runFfmpeg(List.of("-f", "concat", "-safe", "1", "-i", concat.toString(), "-c:v", "copy",
                    "-c:a", "aac", "-t", seconds(length), output.toString()), 60);
            media.probeMaster(output, length);
            if (!shots.equals(ownership.findShotsByEpisode(project, episode))) {
                throw ApprovalDependencyDigestService.stale();
            }
            var result = media.ingestGuide(project, output, "redline-review.mp4", "video/mp4", "redline-review",
                    actor, ArtifactPurpose.PRE_PRODUCTION_GUIDE, MediaKind.VIDEO);
            return new Clip(result.id(), length, hits);
        } catch (IOException failed) {
            throw SupervisionException.invalid("局部拼接失败，请检查原片时长");
        } finally {
            files.forEach(media::deleteQuietly);
        }
    }

    private static String seconds(int frames) {
        return String.format(Locale.ROOT, "%.8f", frames / 24.0);
    }

    private Path temp(List<Path> files, String suffix) throws IOException {
        Path file = Files.createTempFile("redline-", suffix);
        files.add(file);
        return file;
    }
}

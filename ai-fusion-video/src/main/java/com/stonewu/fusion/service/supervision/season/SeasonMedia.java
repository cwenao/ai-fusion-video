package com.stonewu.fusion.service.supervision.season;

import com.stonewu.fusion.repository.media.MediaResourceRepository;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.MediaProbe;
import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.ArrayList;

@Component
@RequiredArgsConstructor
public class SeasonMedia {
    private final Phase2aManagedMediaHelper media;
    private final MediaResourceRepository resources;

    String verify(long project, CanvasActor actor, String id, MediaKind kind, boolean audio) throws IOException {
        var input = media.copyManagedMediaToTemp(project, id, actor, "season-check-", ".bin");
        try (var stream = Files.newInputStream(input)) {
            var facts = resources.get(id, false).resource().content();
            var hash = MediaProbe.digest(stream);
            if (!hash.equals(facts.contentHash()) || kind != facts.kind()) {
                throw new IOException("媒体摘要或类型不一致");
            }
            if (kind == MediaKind.IMAGE) {
                if (ImageIO.read(input.toFile()) == null) {
                    throw new IOException("定调帧无法解码");
                }
            } else {
                var info = media.probeFile(input);
                if (info.durationSec() <= 0 || kind == MediaKind.VIDEO && !info.hasVideo()
                        || audio && !info.hasAudio()) {
                    throw new IOException("媒体轨道不完整");
                }
                media.runFfmpeg(List.of("-xerror", "-i", input.toString(), "-t", "0.25", "-f", "null", "-"), 20);
            }
            return hash;
        } finally {
            Files.deleteIfExists(input);
        }
    }

    public String preview(long project, CanvasActor actor, String first, String last, String voice, double seconds)
            throws IOException {
        var paths = new ArrayList<Path>();
        try {
            for (String id : List.of(first, last)) {
                paths.add(media.copyManagedMediaToTemp(project, id, actor, "season-frame-", ".png"));
            }
            var args = new ArrayList<String>();
            for (var path : paths) {
                args.addAll(List.of("-loop", "1", "-framerate", "24", "-i", path.toString()));
            }
            if (voice != null) {
                var sound = media.copyManagedMediaToTemp(project, voice, actor, "season-voice-", ".wav");
                paths.add(sound);
                args.addAll(List.of("-i", sound.toString()));
                seconds = Math.max(seconds, media.probeFile(sound).durationSec());
            } else {
                args.addAll(List.of("-f", "lavfi", "-i", "anullsrc=r=48000:cl=stereo"));
            }
            var output = Files.createTempFile("season-previs-", ".mp4");
            paths.add(output);
            String size = "scale=640:360:force_original_aspect_ratio=decrease,pad=640:360:(ow-iw)/2:(oh-ih)/2,setsar=1";
            args.addAll(List.of("-filter_complex", "[0:v]" + size + "[a];[1:v]" + size
                    + "[b];[a][b]xfade=transition=fade:duration=" + seconds + ":offset=0[v]",
                    "-map", "[v]", "-map", "2:a", "-af", "apad", "-t", Double.toString(seconds),
                    "-c:v", "libx264", "-threads", "2", "-pix_fmt", "yuv420p", "-c:a", "aac", output.toString()));
            media.runFfmpeg(args, 90);
            return media.ingestArtifact(project, output, "有声预演.mp4", "video/mp4", "season-previs", actor).id();
        } finally {
            paths.forEach(media::deleteQuietly);
        }
    }
}

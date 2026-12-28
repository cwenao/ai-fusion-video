package com.stonewu.fusion.service.production;

import com.stonewu.fusion.service.supervision.ComplianceVideo;
import com.stonewu.fusion.service.supervision.DeliverySnapshotService;
import com.stonewu.fusion.service.supervision.ArtifactPurpose;
import org.springframework.beans.factory.annotation.Autowired;
import com.stonewu.fusion.service.supervision.ArtifactProvenance;
import com.stonewu.fusion.service.editor.EditorProtocol.Scope;

import com.stonewu.fusion.service.production.ProductionTimelines.Span;
import com.stonewu.fusion.service.production.ProductionProtocol.Audio;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.entity.production.ProductionEntry;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.editor.MediaIndex;
import com.stonewu.fusion.service.media.MediaContentReader;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.media.MediaIntakeService;
import com.stonewu.fusion.service.media.job.MediaProcessRunner;
import com.stonewu.fusion.service.production.ProductionProtocol.Source;
import com.stonewu.fusion.service.production.ProductionTimelines.Delivery;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static com.stonewu.fusion.service.production.ProductionQueue.scope;

@Component
@RequiredArgsConstructor
public class DeliveryRenderer {
    @Autowired
    private ComplianceVideo complianceVideo;

    @Autowired
    private DeliverySnapshotService snapshots;

    @Autowired
    private ArtifactProvenance provenance;

    private final SubtitleTrack subtitles;
    private final MediaContentReader reader;
    private final MediaProcessRunner processes;
    private final MediaIntakeService intake;
    private final ProductionQueue queue;
    private final CanvasJson json;
    @Value("${video.compose.ffmpeg-path}")
    private String ffmpeg;
    @Value("${video.compose.ffprobe-path}")
    private String ffprobe;

    public void render(ProductionEntry job, Delivery delivery, Runnable active) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        var s = scope(job);
        snapshots.require(s.project(), Long.parseLong(job.getSubjectId()), delivery.ticket(), delivery.request().manifestDigest());
        var work = Files.createTempDirectory("fusion-delivery-");
        try {
            var format = delivery.request().format();
            if (format.equals("WAV_MIX") || format.equals("WAV_ORIGINAL")) {
                sound(job, delivery, work, active);
                return;
            }
            var edl = format.equals("EDL");
            if (delivery.listing() != null) {
                var path = work.resolve("picture.edl");
                Files.writeString(path, PictureEdl.render(delivery));
                active.run();
                intake.result(path, "画面剪辑表-v" + delivery.request().timeline().version() + ".edl",
                        "text/plain", job.getId(), s.project(), ResourceCommandContext.user(s.actor(), null),
                    ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT, register -> queue.publish(job, register, "TEXT", output -> output));
                return;
            }
            String name = edl ? "剪辑清单.json" : delivery.request().format().equals("MASTER") ? "母版.mp4" : "审阅版.mp4";
            var output = work.resolve(name);
            if (edl) {
                Files.writeString(output, json.write(delivery));
            } else {
                var command = new ArrayList<>(List.of(ffmpeg, "-nostdin", "-v", "error", "-xerror", "-copyts",
                        "-start_at_zero", "-filter_complex_threads", "2"));
                var manifest = delivery.manifest();
                var list = new ArrayList<Source>();
                for (var span : manifest.spans()) {
                    list.add(span.source());
                    if (span.still() != null && span.still().overlay() != null) {
                        list.add(span.still().overlay());
                    }
                }
                manifest.input().audioTracks().forEach(audio -> list.add(audio.media()));
                list.addAll(manifest.input().subtitles());
                var sources = copySources(s, list, work, active);
                int index = 0;
                for (var span : manifest.spans()) {
                    var path = sources.get(span.source());
                    if (span.still() != null) {
                        active.run();
                        path = StillRenderer.compose(work, index, span.still(), sources);
                        command.addAll(List.of("-f", "image2", "-framerate", "24", "-loop", "1"));
                    }
                    input(command, path);
                    index++;
                }
                for (var track : manifest.input().audioTracks()) {
                    input(command, sources.get(track.media()));
                }
                for (var subtitle : manifest.input().subtitles()) {
                    command.addAll(List.of("-f", "srt"));
                    var file = sources.get(subtitle);
                    // 旧清单直接引用 SRT。带校时摘要的清单须按同版源字幕重建并核对每一句。
                    var cues = subtitles.checked(s.project(), Files.readString(file), manifest.input().subtitleSync());
                    if (manifest.captions() != null) {
                        if (!json.hash(cues).equals(manifest.captions().digest())) {
                            throw new IOException("字幕校时与签署清单不一致");
                        }
                        file = Files.writeString(work.resolve("timed.srt"), SubtitleTrack.srt(cues));
                    }
                    input(command, file);
                }
                filters(command, delivery, work);
                command.add(output.toString());
                processes.run(command, work, output, active);
                complianceVideo.finish(s.project(), Long.parseLong(job.getSubjectId()), delivery.ticket(),
                        manifest.spans().stream().map(span -> new ComplianceVideo.Segment(span.source().mediaId(),
                                (double) span.frames() * span.fpsDen() / span.fpsNum())).toList(), output, active);
                verify(work, output, delivery, active);
            }
            active.run();
            intake.result(output, name, edl ? "application/json" : "video/mp4", job.getId(), s.project(),
                    ResourceCommandContext.user(s.actor(), null),
                    ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT, register -> queue.publish(job, register, edl ? "TEXT" : "VIDEO", file -> file));
        } finally {
            try (var files = Files.list(work)) {
                for (var path : files.toList()) {
                    Files.deleteIfExists(path);
                }
            }
            Files.deleteIfExists(work);
        }
    }

    private Map<Source, Path> copySources(Scope s, List<Source> inputs, Path work, Runnable active) throws IOException {
        var paths = new HashMap<Source, Path>();
        long bytes = 0;
        for (var source : inputs) {
            var path = paths.get(source);
            if (path == null) {
                path = work.resolve("input-" + paths.size());
                provenance.requireFinal(source.mediaId());
                reader.copy(source.mediaId(), s.actor(), path, 512L * 1024 * 1024, active);
                bytes += Files.size(path);
                if (bytes > MediaIntakeService.MAX_RESULT_BYTES || !MediaIndex.hash(path).equals(source.sha256())) {
                    throw new IOException("交付输入超过限制或摘要不符");
                }
                paths.put(source, path);
            }
        }
        return paths;
    }

    private void input(List<String> command, Path path) {
        command.addAll(List.of("-threads", "2", "-protocol_whitelist", "file", "-i", path.toString()));
    }

    private void original(StringBuilder graph, Span span, int input, int i) {
        if (span.keepAudio()) {
            graph.append("[").append(input).append(":a:0]aresample=48000:async=1:first_pts=0,apad,atrim=start_sample=")
                    .append(span.audioIn()).append(":end_sample=").append(span.audioOut());
        } else {
            graph.append("anullsrc=r=48000:cl=stereo,atrim=end_sample=").append(span.samples());
        }
        graph.append(",asetpts=PTS-STARTPTS,aformat=channel_layouts=stereo[a").append(i).append("];");
    }

    private void mix(StringBuilder graph, List<Audio> tracks, int i, long length) {
        var mix = new StringBuilder("[original]");
        for (var track : tracks) {
            graph.append("[").append(i).append(":a:0]aresample=48000,atrim=start_sample=").append(track.srcInSample())
                    .append(":end_sample=").append(track.srcOutSample()).append(",asetpts=PTS-STARTPTS");
            var envelope = track.envelope();
            if (envelope != null) {
                DeliveryEffects.volume(graph, envelope);
                if (envelope.fadeInSamples() > 0) {
                    graph.append(",afade=t=in:ss=0:ns=").append(envelope.fadeInSamples());
                }
                if (envelope.fadeOutSamples() > 0) {
                    graph.append(",afade=t=out:ss=").append(track.srcOutSample() - track.srcInSample() - envelope.fadeOutSamples())
                            .append(":ns=").append(envelope.fadeOutSamples());
                }
            }
            graph.append(",adelay=").append(track.timelineStartSample()).append("S:all=1[m").append(i).append("];");
            mix.append("[m").append(i).append("]");
            i++;
        }
        graph.append(mix).append("amix=inputs=").append(1 + tracks.size())
                .append(":duration=first:normalize=0,atrim=end_sample=").append(length).append("[audio]");
    }

    // 只读取有声视频和指定音轨。静帧、独立配音及变速片段保留其实际占用的采样长度。
    private void sound(ProductionEntry job, Delivery delivery, Path work, Runnable active) throws IOException {
        var s = scope(job);
        boolean combined = delivery.request().format().equals("WAV_MIX");
        var manifest = delivery.manifest();
        List<Audio> tracks = combined ? manifest.input().audioTracks() : List.of();
        var command = new ArrayList<>(List.of(ffmpeg, "-nostdin", "-v", "error", "-xerror", "-copyts",
                "-start_at_zero", "-filter_complex_threads", "2"));
        var inputs = new ArrayList<Source>();
        var graph = new StringBuilder();
        var parts = new StringBuilder();
        int i = 0;
        long length = 0;
        for (var span : manifest.spans()) {
            original(graph, span, inputs.size(), i);
            if (span.keepAudio()) {
                inputs.add(span.source());
            }
            length += span.samples();
            parts.append("[a").append(i++).append("]");
        }
        graph.append(parts).append("concat=n=").append(i).append(":v=0:a=1[original];");
        mix(graph, tracks, inputs.size(), length);
        tracks.forEach(track -> inputs.add(track.media()));
        var paths = copySources(s, inputs, work, active);
        inputs.forEach(source -> input(command, paths.get(source)));
        var script = Files.writeString(work.resolve("sound.ffgraph"), graph);
        var file = work.resolve("sound.wav");
        command.addAll(List.of("-filter_complex_script", script.toString(), "-map", "[audio]",
                "-ac", "2", "-ar", "48000", "-c:a", "pcm_s16le", file.toString()));
        processes.run(command, work, file, active);
        var info = work.resolve("sound.json");
        processes.capture(List.of(ffprobe, "-v", "error", "-show_entries",
                "stream=codec_name,sample_rate,channels,time_base,duration_ts", "-of", "json", file.toString()),
                work, info, active);
        var streams = json.read(Files.readString(info), ObjectNode.class).required("streams");
        var audio = streams.path(0);
        if (streams.size() != 1 || !"pcm_s16le".equals(audio.path("codec_name").textValue())
                || audio.path("sample_rate").asInt() != 48000 || audio.path("channels").asInt() != 2
                || !"1/48000".equals(audio.path("time_base").textValue()) || audio.path("duration_ts").asLong(-1) != length) {
            throw new IOException("声音交付的格式或采样长度不符");
        }
        var name = (combined ? "混音" : "原声") + "-v" + delivery.request().timeline().version() + ".wav";
        active.run();
        intake.result(file, name, "audio/wav", job.getId(), s.project(), ResourceCommandContext.user(s.actor(), null),
                    ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT, register -> queue.publish(job, register, "AUDIO", output -> output));
    }

    private void filters(List<String> command, Delivery delivery, Path work) throws IOException {
        var manifest = delivery.manifest();
        var profile = delivery.request().format();
        var canvas = profile.equals("MASTER") ? "1280:720" : "640:360";
        StringBuilder graph = new StringBuilder();
        StringBuilder inputs = new StringBuilder();
        int i = 0;
        long length = 0;
        for (var span : manifest.spans()) {
            long samples = span.samples();
            length += samples;
            graph.append("[").append(i).append(":v:0]trim=start_frame=").append(span.start()).append(":end_frame=")
                    .append(span.end()).append(",setpts=PTS-STARTPTS");
            // 从选段第一帧开始采样。半速为每帧重复一次，尾部补一帧供 fps 获取最终时间戳。
            if (span.speed() != null) {
                graph.append(",settb=").append(span.fpsDen()).append("/").append(span.fpsNum());
                if (span.speed().equals("HALF")) {
                    graph.append(",tpad=stop_mode=clone:stop=1,setpts=2*N,fps=")
                            .append(span.fpsNum()).append("/").append(span.fpsDen())
                            .append(",trim=end_frame=").append(span.frames());
                } else {
                    graph.append(",select='not(mod(n,2))',setpts=N");
                }
            }
            if (span.still() != null && span.still().move() != null) {
                DeliveryEffects.camera(graph, span.still());
            }
            graph.append(",scale=").append(canvas)
                    .append(":force_original_aspect_ratio=decrease:force_divisible_by=2,pad=").append(canvas)
                    .append(":(ow-iw)/2:(oh-ih)/2,setsar=1,format=yuv420p[v").append(i).append("];");
            original(graph, span, i, i);
            inputs.append("[v").append(i).append("][a").append(i).append("]");
            i++;
        }
        graph.append(inputs).append("concat=n=").append(i).append(":v=1:a=1[sequence][original];");
        DeliveryEffects.transitions(graph, manifest.fades());
        mix(graph, manifest.input().audioTracks(), i, length);
        var first = manifest.spans().getFirst();
        var script = Files.writeString(work.resolve("delivery.ffgraph"), graph);
        // MP4 默认以毫秒记编辑列表，会把不足一毫秒的 AAC 尾部取整。与混音采样时钟保持一致。
        command.addAll(List.of("-filter_complex_script", script.toString(), "-map", "[video]", "-map", "[audio]",
                "-r", first.fpsNum() + "/" + first.fpsDen(), "-c:v", "libx264", "-threads", "2", "-preset", "fast",
                "-crf", profile.equals("MASTER") ? "17" : "24", "-c:a", "aac", "-ar", "48000",
                "-movie_timescale", "48000", "-movflags", "+faststart"));
        if (!manifest.input().subtitles().isEmpty()) {
            command.addAll(List.of("-map", (i + manifest.input().audioTracks().size()) + ":s:0", "-c:s", "mov_text"));
        }
    }

    private void verify(Path work, Path output, Delivery data, Runnable active) throws IOException {
        var meta = work.resolve("streams.json");
        processes.capture(List.of(ffprobe, "-v", "error", "-count_frames", "-show_entries",
                "stream=codec_type,nb_read_frames,sample_rate,duration,time_base,duration_ts", "-of", "json", output.toString()),
                work, meta, active);
        var streams = json.read(Files.readString(meta), ObjectNode.class).required("streams");
        var spans = data.manifest().spans();
        int frames = spans.stream().mapToInt(span -> span.frames()).sum();
        long samples = spans.stream().mapToLong(Span::samples).sum();
        double seconds = frames * (double) spans.getFirst().fpsDen() / spans.getFirst().fpsNum();
        if (streams.size() != 2 + data.manifest().input().subtitles().size()
                || streams.path(0).path("nb_read_frames").asInt() != frames
                || Math.abs(streams.path(0).path("duration").asDouble(-1) - seconds) > 0.002
                || streams.path(1).path("sample_rate").asInt() != 48000
                || !"1/48000".equals(streams.path(1).path("time_base").textValue())
                || streams.path(1).path("duration_ts").asLong(-1) != samples
                || Math.abs(streams.path(1).path("duration").asDouble(-1) - seconds) > 0.025
                || streams.size() == 3 && !streams.path(2).path("codec_type").asText().equals("subtitle")) {
            throw new IOException("交付时长或轨道校验不通过");
        }
    }
}

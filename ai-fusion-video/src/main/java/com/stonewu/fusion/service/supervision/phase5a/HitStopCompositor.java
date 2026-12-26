package com.stonewu.fusion.service.supervision.phase5a;

import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.supervision.ArtifactPurpose;
import com.fasterxml.jackson.core.type.TypeReference;
import com.stonewu.fusion.dto.supervision.phase5a.Phase5aContracts.TimeRemap;
import com.stonewu.fusion.entity.supervision.phase4a.MangaFxLayerSpecEntity;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import com.stonewu.fusion.service.supervision.phase4a.Phase4aMediaCompositorHelper.ImpactFlashFrame;
import com.stonewu.fusion.service.supervision.phase4a.Phase4aMediaCompositorHelper.ShakeSegment;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.stereotype.Component;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.stonewu.fusion.service.supervision.phase5a.Phase5aOwnershipHelper.check;

@Slf4j
@Component
@RequiredArgsConstructor
class HitStopCompositor {
    // 50 fps 输出允许以 20 ms 为单位冻结，动作抽帧按 24 fps 原画节奏进行。
    private static final int FPS = 50;
    private final Phase2aManagedMediaHelper media;
    private final CanvasJson json;

    record Clip(String mediaId, String phase, MangaFxLayerSpecEntity fx) {
    }

    String render(Long project, CanvasActor actor, List<Clip> clips, TimeRemap spec) {
        MediaIoBoundary.requireOutsideTransaction();
        List<Path> temporary = new ArrayList<>();
        try {
            Path output = Files.createTempFile("afv-hitstop-", ".mp4");
            temporary.add(output);
            var args = new ArrayList<String>();
            var graph = new StringBuilder();
            var concat = new StringBuilder();
            int width = 0;
            int height = 0;
            int total = 0;
            for (int i = 0; i < clips.size(); i++) {
                Clip clip = clips.get(i);
                Path file = media.copyManagedMediaToTemp(project, clip.mediaId(), actor, "afv-shot-", ".mp4");
                temporary.add(file);
                var info = media.probeFile(file);
                check(info.hasVideo() && info.durationSec() > 0 && info.durationSec() <= 600, "镜头视频不可读或超过十分钟");
                check(info.width() >= 2 && info.height() >= 2, "镜头视频宽高均须至少为 2 像素");
                if (i == 0) {
                    width = info.width() / 2 * 2;
                    height = info.height() / 2 * 2;
                }
                args.addAll(List.of("-i", file.toString()));
                double speed = switch (clip.phase()) {
                    case "WIND_UP" -> spec.slowMoFactor();
                    case "DASH" -> spec.fastStepFactor();
                    default -> 1;
                };
                int frames = (int) Math.round(info.durationSec() * FPS / speed);
                check(frames > 0, "镜头时长不足一帧");
                int freeze = 0;
                int hit = 0;
                if ("CLASH".equals(clip.phase())) {
                    freeze = (int) Math.round(spec.hitStopFreezeMs() * FPS / 1000.0);
                    hit = impactFrame(clip.fx(), file, info.hasAudio(), frames);
                }
                graph.append("[").append(i).append(":v:0]scale=").append(width).append(":").append(height)
                        .append(":force_original_aspect_ratio=decrease,pad=").append(width).append(":")
                        .append(height).append(":(ow-iw)/2:(oh-ih)/2,setsar=1,format=yuv420p,settb=AVTB,")
                        .append("setpts=(PTS-STARTPTS)/").append(speed);
                if ("DASH".equals(clip.phase())) {
                    graph.append(",fps=").append("TWOS".equals(spec.animeStepCadence()) ? 12 : 8);
                }
                graph.append(",fps=").append(FPS).append(",tpad=stop_mode=clone:stop_duration=1,trim=end_frame=").append(frames);
                if (freeze > 0) {
                    graph.append(",loop=loop=").append(freeze).append(":size=1:start=").append(hit);
                }
                graph.append(",setpts=N/(").append(FPS).append("*TB)[v").append(i).append("];");
                if (info.hasAudio()) {
                    graph.append("[").append(i).append(":a:0]aresample=48000,aformat=channel_layouts=stereo,")
                            .append("asetpts=PTS-STARTPTS,atempo=").append(Math.sqrt(speed))
                            .append(",atempo=").append(Math.sqrt(speed)).append(",apad");
                } else {
                    graph.append("anullsrc=r=48000:cl=stereo");
                }
                graph.append(",atrim=end_sample=").append(frames * 960);
                if (freeze > 0 && hit + 1 < frames) {
                    int split = (hit + 1) * 960;
                    graph.append(",asplit[before][after];[before]atrim=end_sample=").append(split)
                            .append(",apad=pad_len=").append(freeze * 960)
                            .append("[strike];[after]atrim=start_sample=").append(split)
                            .append(",asetpts=PTS-STARTPTS[tail];[strike][tail]concat=n=2:v=0:a=1");
                } else if (freeze > 0) {
                    graph.append(",apad=pad_len=").append(freeze * 960);
                }
                graph.append(",asetpts=N/SR/TB[a").append(i).append("];");
                concat.append("[v").append(i).append("][a").append(i).append("]");
                total += frames + freeze;
            }
            graph.append(concat).append("concat=n=").append(clips.size()).append(":v=1:a=1[v][a]");
            args.addAll(List.of("-filter_complex", graph.toString(), "-map", "[v]", "-map", "[a]",
                    "-r", String.valueOf(FPS), "-c:v", "libx264", "-preset", "veryfast", "-crf", "18",
                    "-c:a", "aac", "-movflags", "+faststart", output.toString()));
            media.runFfmpeg(args, 300);
            var result = media.probeFile(output);
            if (!result.hasVideo() || !result.hasAudio() || Math.abs(result.durationSec() - total / (double) FPS) > 0.06) {
                throw new IOException("合成轨道或时长异常，预期帧数 " + total + "，实际 " + result);
            }
            return media.ingestGuide(project, output, "hit-stop.mp4", "video/mp4", "hitstop", actor,
                        ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT, MediaKind.VIDEO).id();
        } catch (IOException e) {
            log.warn("项目 {} 动作序列合成失败", project, e);
            throw new SupervisionException(422, "RENDER_FAILED", "动作合成失败，请检查镜头视频与音轨", Map.of());
        } finally {
            temporary.forEach(media::deleteQuietly);
        }
    }

    private int impactFrame(MangaFxLayerSpecEntity fx, Path file, boolean audio, int frames) throws IOException {
        if (fx != null && fx.getImpactFlashFramesJson() != null) {
            var flashes = json.read(fx.getImpactFlashFramesJson(), new TypeReference<List<ImpactFlashFrame>>() {});
            for (var flash : flashes) {
                int frame = (int) Math.round(flash.startFrame() * FPS / 24.0);
                if (frame >= 0 && frame < frames) {
                    return frame;
                }
            }
        }
        if (fx != null && fx.getCameraShakeCurveJson() != null) {
            var shakes = json.read(fx.getCameraShakeCurveJson(), new TypeReference<List<ShakeSegment>>() {});
            for (var shake : shakes) {
                int frame = (int) Math.round(shake.startSec() * FPS);
                if (frame >= 0 && frame < frames) {
                    return frame;
                }
            }
        }
        if (!audio) {
            return frames / 2;
        }
        Path pcm = Files.createTempFile("afv-impact-", ".pcm");
        try {
            media.runFfmpeg(List.of("-i", file.toString(), "-vn", "-ac", "1", "-ar", "16000",
                    "-f", "s16le", pcm.toString()), 60);
            int peak = 0;
            int chosen = frames / 2;
            try (var in = new BufferedInputStream(Files.newInputStream(pcm))) {
                for (int sample = 0; sample < frames * 320; sample++) {
                    int low = in.read();
                    int high = in.read();
                    if (high < 0) {
                        break;
                    }
                    int amplitude = Math.abs((short) ((high << 8) | low));
                    if (amplitude > peak) {
                        peak = amplitude;
                        chosen = sample / 320;
                    }
                }
            }
            return chosen;
        } finally {
            media.deleteQuietly(pcm);
        }
    }
}

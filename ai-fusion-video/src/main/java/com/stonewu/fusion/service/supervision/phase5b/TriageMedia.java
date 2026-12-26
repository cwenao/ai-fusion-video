package com.stonewu.fusion.service.supervision.phase5b;

import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.supervision.ArtifactPurpose;
import org.springframework.beans.factory.annotation.Autowired;
import com.stonewu.fusion.service.supervision.ArtifactProvenance;
import com.stonewu.fusion.entity.supervision.phase5b.RedShotZeroCostPreviewEntity;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import com.stonewu.fusion.service.supervision.phase5b.TriageEvidence.Finding;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static com.stonewu.fusion.dto.supervision.phase5b.Phase5b.*;

@Slf4j
@Component
@RequiredArgsConstructor
class TriageMedia {
    @Autowired
    private ArtifactProvenance provenance;

    private final Phase2aManagedMediaHelper media;

    record Render(List<Shot> shots, String strip, String reel, Integer duration,
                  List<RedShotZeroCostPreviewEntity> previews) {
    }

    record Clip(int index, long start, long length) {
    }

    static List<Clip> reelPlan(List<Shot> shots) {
        long remaining = 90000;
        for (Shot shot : shots) {
            if (shot.hero() && "AMBER".equals(shot.color())) {
                remaining -= shot.durationMs();
            }
        }
        if (remaining < 0) {
            throw conflict("本集 S 级主戏总长超过 90 秒，请先调整分级或时长");
        }
        List<Clip> result = new ArrayList<>();
        for (int i = 0; i < shots.size(); i++) {
            Shot shot = shots.get(i);
            if (!"AMBER".equals(shot.color())) {
                continue;
            }
            if (shot.hero()) {
                result.add(new Clip(i, 0, shot.durationMs()));
                continue;
            }
            long head = Math.min(1000, shot.durationMs());
            long tail = i == 0 ? 0 : Math.min(1000, shots.get(i - 1).durationMs());
            if (head + tail > remaining) {
                continue;
            }
            if (tail > 0) {
                result.add(new Clip(i - 1, shots.get(i - 1).durationMs() - tail, tail));
            }
            result.add(new Clip(i, 0, head));
            remaining -= head + tail;
        }
        return result;
    }

    Render render(long project, long episode, List<Finding> findings, CanvasActor actor) {
        MediaIoBoundary.requireOutsideTransaction();
        List<Path> paths = new ArrayList<>();
        try {
            List<Shot> shots = new ArrayList<>();
            List<Boolean> audio = new ArrayList<>();
            for (Finding finding : findings) {
                provenance.requireFinal(finding.mediaId());
                Path path = media.copyManagedMediaToTemp(project, finding.mediaId(), actor, "triage-", ".mp4");
                paths.add(path);
                var probe = media.probeFile(path);
                if (!probe.hasVideo() || !Double.isFinite(probe.durationSec()) || probe.durationSec() <= 0) {
                    throw bad("镜头 " + finding.shotId() + " 缺少有效视频流");
                }
                shots.add(finding.measured(Math.round(probe.durationSec() * 1000)));
                audio.add(probe.hasAudio());
            }
            List<Clip> clips = reelPlan(shots);
            String strip = strip(project, shots, paths, actor);
            String reel = null;
            Integer duration = null;
            if (!clips.isEmpty()) {
                Path output = temp(paths, ".mp4");
                concatenate(clips, paths, audio, output);
                duration = verify(output, 90000);
                reel = media.ingestGuide(project, output, "highlights.mp4", "video/mp4", "amber", actor,
                        ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT, MediaKind.VIDEO).id();
            }
            List<RedShotZeroCostPreviewEntity> previews = new ArrayList<>();
            for (int i = 0; i < shots.size(); i++) {
                if ("RED".equals(shots.get(i).color())) {
                    previews.add(preview(project, episode, findings.get(i), shots.get(i), paths.get(i),
                            temp(paths, ".mp4"), actor));
                }
            }
            return new Render(shots, strip, reel, duration, previews);
        } catch (IOException ex) {
            log.warn("分层审片合成失败 project={} episode={}", project, episode, ex);
            throw new SupervisionException(422, "MEDIA_RENDER_FAILED", "审片合成失败，请检查镜头视频后重试", Map.of());
        } finally {
            paths.forEach(media::deleteQuietly);
        }
    }

    private String strip(long project, List<Shot> shots, List<Path> paths, CanvasActor actor) throws IOException {
        int rows = (int) shots.stream().filter(s -> "GREEN".equals(s.color())).count();
        if (rows == 0) {
            return null;
        }
        var board = new BufferedImage(960, 212 * rows, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = board.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 16));
            g.setColor(Color.WHITE);
            Path frame = temp(paths, ".png");
            int row = 0;
            for (int i = 0; i < shots.size(); i++) {
                Shot shot = shots.get(i);
                if (!"GREEN".equals(shot.color())) {
                    continue;
                }
                for (int j = 0; j < 3; j++) {
                    List<String> args = new ArrayList<>();
                    if (j == 1) {
                        args.addAll(List.of("-ss", seconds(shot.durationMs() / 2)));
                    } else if (j == 2 && shot.durationMs() > 1000) {
                        args.addAll(List.of("-sseof", "-1"));
                    }
                    String filter = "scale=318:180:force_original_aspect_ratio=decrease,pad=320:180:(ow-iw)/2:(oh-ih)/2";
                    args.addAll(List.of("-i", paths.get(i).toString(), "-vf", filter + (j == 2 ? ",reverse" : ""),
                            "-frames:v", "1", frame.toString()));
                    Files.deleteIfExists(frame);
                    media.runFfmpeg(args, 45);
                    BufferedImage image = ImageIO.read(frame.toFile());
                    if (image == null) {
                        throw new IOException("无法解码胶片墙帧");
                    }
                    g.drawImage(image, j * 320, row * 212, null);
                    g.drawString("#" + shot.shotId() + "   " + List.of("HEAD", "MID", "TAIL").get(j),
                            j * 320 + 10, row * 212 + 202);
                }
                row++;
            }
        } finally {
            g.dispose();
        }
        Path png = temp(paths, ".png");
        ImageIO.write(board, "png", png.toFile());
        return media.ingestGuide(project, png, "hero-strip.png", "image/png", "green", actor,
                        ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT, MediaKind.IMAGE).id();
    }

    private void concatenate(List<Clip> clips, List<Path> paths, List<Boolean> audio, Path out) throws IOException {
        var args = new ArrayList<String>();
        var filters = new StringBuilder();
        var inputs = new StringBuilder();
        long total = 0;
        for (int i = 0; i < clips.size(); i++) {
            Clip clip = clips.get(i);
            total += clip.length();
            String length = seconds(clip.length());
            args.addAll(List.of("-ss", seconds(clip.start()), "-t", length, "-i", paths.get(clip.index()).toString()));
            filters.append("[").append(i).append(":v]scale=640:360:force_original_aspect_ratio=decrease,")
                    .append("pad=640:360:(ow-iw)/2:(oh-ih)/2,setsar=1,fps=25,setpts=PTS-STARTPTS[v").append(i).append("];");
            if (audio.get(clip.index())) {
                filters.append("[").append(i).append(":a]aresample=48000,aformat=channel_layouts=stereo,apad,");
            } else {
                filters.append("anullsrc=r=48000:cl=stereo,");
            }
            filters.append("atrim=duration=").append(length).append(",asetpts=PTS-STARTPTS[a").append(i).append("];");
            inputs.append("[v").append(i).append("][a").append(i).append("]");
        }
        filters.append(inputs).append("concat=n=").append(clips.size()).append(":v=1:a=1[v][a]");
        args.addAll(List.of("-filter_complex", filters.toString(), "-map", "[v]", "-map", "[a]", "-t", seconds(total),
                "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", "-movflags", "+faststart", out.toString()));
        media.runFfmpeg(args, 300);
    }

    private RedShotZeroCostPreviewEntity preview(long project, long episode, Finding finding, Shot shot,
                                                 Path input, Path out, CanvasActor actor) throws IOException {
        long duration = shot.durationMs();
        long start = finding.start() == null ? 0 : finding.start();
        long end = finding.end() == null ? duration : Math.min(duration, finding.end());
        if (start < 0 || start >= end) {
            throw conflict("预检时间与视频不符，请重新预检");
        }
        var args = new ArrayList<>(List.of("-i", input.toString()));
        String strategy;
        if (start >= 200 && duration - end <= 200) {
            strategy = "L1_TAIL_TRIM";
            args.addAll(List.of("-t", seconds(start)));
        } else {
            String when = ":enable='between(t," + seconds(start) + "," + seconds(end) + ")'";
            if (end - start <= 400) {
                strategy = "MANGA_IMPACT_FLASH_MASK";
                args.addAll(List.of("-vf", "drawbox=color=white:t=fill" + when));
            } else {
                strategy = "MANGA_PANEL_SPLIT_MASK";
                args.addAll(List.of("-vf", "drawbox=x=iw*0.25:w=iw*0.5:color=black:t=fill" + when
                        + ",drawbox=x=iw*0.25:w=iw*0.5:color=white:t=4" + when));
            }
        }
        args.addAll(List.of("-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", "-movflags", "+faststart", out.toString()));
        media.runFfmpeg(args, 180);
        verify(out, Integer.MAX_VALUE);
        String preview = media.ingestGuide(project, out, "repair.mp4", "video/mp4", "red", actor,
                        ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT, MediaKind.VIDEO).id();
        return RedShotZeroCostPreviewEntity.builder().projectId(project).episodeId(episode).shotId(shot.shotId())
                .defectWindowStartMs(start).defectWindowEndMs(end).defectCategory(finding.category())
                .zeroCostStrategy(strategy).previewMediaId(preview).paidCreditCost(BigDecimal.ZERO.setScale(4))
                .humanDecision("PENDING").build();
    }

    private int verify(Path file, int max) throws IOException {
        var probe = media.probeFile(file);
        long ms = Math.round(probe.durationSec() * 1000);
        if (!probe.hasVideo() || ms <= 0 || ms > max) {
            throw new IOException("审片片段时长或视频流异常");
        }
        return Math.toIntExact(ms);
    }

    private static String seconds(long ms) {
        return BigDecimal.valueOf(ms, 3).toPlainString();
    }

    private static Path temp(List<Path> paths, String ext) throws IOException {
        Path path = Files.createTempFile("triage-", ext);
        paths.add(path);
        return path;
    }
}

package com.stonewu.fusion.integration;

import com.stonewu.fusion.service.media.model.MediaKind;
import com.stonewu.fusion.service.supervision.ArtifactPurpose;
import com.stonewu.fusion.service.supervision.LocalRenderJobs;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService.*;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;
import com.stonewu.fusion.service.supervision.phase3a.PerformanceSoundscapeMasteringService.MasterRenderRequest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import javax.imageio.ImageIO;
import java.awt.Rectangle;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mockingDetails;

class Wave8SubtitleIT extends SupervisionWave72Support {
    @Autowired AnimaticAndTimelineService cuts;
    @Autowired LocalRenderJobs jobs;
    @MockitoSpyBean Phase2aManagedMediaHelper encoder;

    private static final String LINE = "山门已经开了，等到最后一盏灯亮起来，我们一起走过长桥，"
            + "去看远山的第一场雪，记住千万别忘了把这封信交给小雨。";

    // 首次提交没有逐镜字幕或字幕轨。上半屏保留实拍运动检测所需的变化，下半屏仅字幕有亮像素。
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void firstDialogueRenderStaysInFrameAcrossAllThreePipelines(boolean onlyBoundVoice) throws Exception {
        var file = tempDir.resolve("moving.mp4");
        mediaHelper.runFfmpeg(List.of("-f", "lavfi", "-i", "testsrc2=size=480x720:rate=24:duration=4",
                "-f", "lavfi", "-i", "sine=frequency=440:duration=4", "-vf", "drawbox=y=290:h=430:c=black:t=fill",
                "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", file.toString()), 60);
        var source = mediaHelper.ingestGuide(f.project(), file, "clip.mp4", "video/mp4", "formal", actor,
                ArtifactPurpose.FORMAL_PRINCIPAL_SHOOT, MediaKind.VIDEO).id();
        var shot = shot(f, 1, source);
        shot.setDuration(BigDecimal.valueOf(4));
        if (onlyBoundVoice) {
            cuts.bindDialogueAudio(f.project(), new DialogueAudioBindRequest(f.episode(), f.scene(), shot.getId(),
                    null, "guide", LINE, source, false, null, 0, false, null), actor);
        } else {
            shot.setDialogue(LINE);
        }
        shot.setCameraMovement("ZOOM_IN");
        storyboardItemMapper.updateById(shot);
        var clip = new VideoClip(shot.getId(), "1", f.scene(), source, "VIDEO", 0, 4, 1, "ZOOM_IN", "CUT", "  ");
        var voice = new DialogueClip(shot.getId(), source, 0, 0, 4, 1);
        var cut = cuts.upsertTimelineManifest(f.project(), new TimelineManifestUpsertRequest(f.episode(),
                null, "预演", 24, 480, 720, List.of(clip), List.of(voice), List.of(), List.of(), null), actor.userId());
        var preview = cuts.renderAnimatic(f.project(),
                new AnimaticRenderRequest(cut.id(), f.episode(), null, null, 480, 720, 24, false), actor);
        check("ANIMATIC_2D", preview.renderJobId(), 480, 720, LINE);
        var rough = cuts.renderRoughCut(f.project(), new RoughCutRenderRequest(cut.id(), f.episode(), null), actor);
        check("ROUGH_CUT", rough.renderJobId(), 480, 720, LINE);
        var ticket = delivery.freeze(f.project(), f.episode(), run, null);
        delivery.sign(f.project(), f.episode(), ticket, null, actor.userId());
        for (boolean portrait : List.of(true, false)) {
            int w = portrait ? 1080 : 1920;
            int h = portrait ? 1920 : 1080;
            var request = new MasterRenderRequest(f.episode(), null, w, h, 24, false, null, null);
            var job = mastering.renderMasteredEpisode(f.project(), request, actor, true);
            check("MASTER", job.renderJobId(), w, h, LINE);
        }
        var graphs = new ArrayList<String>();
        for (var invocation : mockingDetails(encoder).getInvocations()) {
            if ("runFfmpeg".equals(invocation.getMethod().getName())) {
                List<String> args = invocation.getArgument(0);
                args.stream().filter(arg -> arg.contains("zoompan=")).forEach(graphs::add);
            }
        }
        assertThat(graphs).hasSize(4).allSatisfy(graph -> {
            assertThat(graph).containsSubsequence("scale=", "setsar=", "fps=", "zoompan=", "overlay=");
            assertThat(graph.substring(graph.indexOf("overlay="))).doesNotContain("scale=", "crop=", "pad=", "fps=", "zoompan=");
        });

        // 现场首版只有提示轨，时间窗外不能补整镜对白，缓存不能返回上一版。
        String cueText = "字幕轨优先于分镜对白";
        String override = "逐镜字幕优先于提示轨";
        if (onlyBoundVoice) {
            clip = new VideoClip(shot.getId(), "1", f.scene(), source, "VIDEO", 0, 4, 1, "ZOOM_IN", "CUT", override);
        }
        var current = cuts.getTimelineManifest(f.project(), cut.id());
        var cue = new SubtitleCue(shot.getId(), 0.8, 3.2, cueText, null);
        cuts.upsertTimelineManifest(f.project(), new TimelineManifestUpsertRequest(f.episode(), null,
                "修订", 24, 480, 720, List.of(clip), List.of(voice), List.of(), List.of(cue), current.version()), actor.userId());
        var updated = cuts.renderAnimatic(f.project(),
                new AnimaticRenderRequest(cut.id(), f.episode(), null, null, 480, 720, 24, false), actor);
        check("ANIMATIC_2D", updated.renderJobId(), 480, 720, onlyBoundVoice ? override : cueText);
    }

    private void check(String kind, long id, int width, int height, String text) throws Exception {
        var job = RenderAwait.terminal(jobs, f.project(), kind, id);
        assertThat(job.status()).as(job.toString()).isEqualTo("COMPLETED");
        var video = mediaHelper.copyManagedMediaToTemp(f.project(), job.outputMediaId(), actor, "check-", ".mp4");
        try {
            var srt = tempDir.resolve("check.srt");
            mediaHelper.runFfmpeg(List.of("-i", video.toString(), "-map", "0:s:0", srt.toString()), 30);
            assertThat(Files.readString(srt).strip()).endsWith(text);
            Rectangle first = null;
            for (String time : List.of("0.5", "2.0", "3.5")) {
                var file = tempDir.resolve("check.png");
                mediaHelper.runFfmpeg(List.of("-ss", time, "-i", video.toString(), "-frames:v", "1", file.toString()), 30);
                var image = ImageIO.read(file.toFile());
                assertThat(image.getWidth()).isEqualTo(width);
                assertThat(image.getHeight()).isEqualTo(height);
                var box = new Rectangle(-1, -1);
                int pixels = 0;
                for (int y = height / 2; y < height; y++) {
                    for (int x = 0; x < width; x++) {
                        int rgb = image.getRGB(x, y);
                        if ((rgb & 255) > 190 && ((rgb >> 8) & 255) > 190 && ((rgb >> 16) & 255) > 190) {
                            box.add(x, y);
                            pixels++;
                        }
                    }
                }
                System.out.printf("%s %dx%d %ss %s pixels=%d%n", kind, width, height, time, box, pixels);
                if (!LINE.equals(text) && !"2.0".equals(time)) {
                    assertThat(pixels).isZero();
                    continue;
                }
                assertThat(pixels).isGreaterThan(text.length() * 20);
                assertThat(box.x).isGreaterThan(width / 16);
                assertThat(box.getMaxX()).isLessThan(width * 15.0 / 16);
                assertThat(box.y).isGreaterThan(height / 2);
                assertThat(box.getMaxY()).isLessThan(height * 11.0 / 12);
                if (LINE.equals(text)) {
                    assertThat(box.height).isGreaterThan(Math.min(width, height) / 16);
                }
                if (first == null) {
                    first = box;
                }
                assertThat(box).isEqualTo(first);
            }
        } finally {
            Files.delete(video);
        }
    }
}

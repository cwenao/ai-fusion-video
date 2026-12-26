package com.stonewu.fusion.service.supervision;

import org.springframework.test.util.ReflectionTestUtils;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonewu.fusion.entity.supervision.DecisionInboxEntity;
import com.stonewu.fusion.entity.supervision.MediaPrecheckEntity;
import com.stonewu.fusion.entity.supervision.TargetReviewEventEntity;
import com.stonewu.fusion.mapper.supervision.DecisionInboxMapper;
import com.stonewu.fusion.mapper.supervision.MediaPrecheckMapper;
import com.stonewu.fusion.mapper.supervision.TargetReviewEventMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.media.MediaContentReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 验证能力二多模态/技术预检：使用真实 FFmpeg/FFprobe 样本校验正常视频通过进入待审队列，
 * 黑屏/静音/时长偏移/字幕错位废片被精准拦截为 PRECHECK_FAILED，并在连续返修超限后自动升级至决策台，
 * 同时校验仅允许解析托管 media:// 引用并拒绝宿主机非托管路径。
 */
class MediaPrecheckServiceTests {
    private final ObjectMapper mapper = new ObjectMapper();
    private final CanvasJson json = new CanvasJson(mapper);
    private final MediaPrecheckMapper precheckMapper = mock(MediaPrecheckMapper.class);
    private final TargetGovernanceService governanceService = mock(TargetGovernanceService.class);
    private final TargetReviewEventMapper reviewEventMapper = mock(TargetReviewEventMapper.class);
    private final DecisionInboxMapper decisionMapper = mock(DecisionInboxMapper.class);
    private final MediaContentReader mediaContentReader = mock(MediaContentReader.class);

    private final MediaPrecheckService service = new MediaPrecheckService(
            precheckMapper,
            governanceService,
            reviewEventMapper,
            decisionMapper,
            mediaContentReader,
            null,
            mapper,
            json,
            "ffmpeg",
            "ffprobe");

    @Test
    void healthyVideoWithAudioPassesPrecheckAndMovesToInReview(@TempDir Path dir) throws Exception {
        Path sample = dir.resolve("healthy.mp4");
        runFfmpeg(
                "-f", "lavfi", "-i", "testsrc2=size=320x180:rate=24:duration=2",
                "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000:duration=2",
                "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest",
                sample.toString());

        when(governanceService.recordPrecheckOutcome(anyLong(), anyString(), anyLong(), anyBoolean(), anyList(), anyString()))
                .thenReturn(new TargetGovernanceService.GovernanceSnapshot(
                        1L, 7L, "shot", 101L, "IN_REVIEW", 1, null, null, null, null, null, null,
                        1, 0, List.of(), "ok", null, LocalDateTime.now()));

        var report = service.runLocalFilePrecheck(new MediaPrecheckService.PrecheckRequest(
                7L, "shot", 101L, null, "media://3d1a27c5-440e-4b20-b024-99bfaf259ba2",
                2.0, "雨夜来信", "雨夜来信", true, 8L), sample);

        assertThat(report.passed()).isTrue();
        assertThat(report.status()).isEqualTo("PRECHECK_PASSED");
        assertThat(report.hasVideo()).isTrue();
        assertThat(report.hasAudio()).isTrue();
        assertThat(report.width()).isEqualTo(320);
        assertThat(report.height()).isEqualTo(180);
        assertThat(report.defectCodes()).isEmpty();
        assertThat(report.keyframeTimestampsSec()).hasSize(3);
        assertThat(report.governanceState()).isEqualTo("IN_REVIEW");
        verify(precheckMapper).insert(any(MediaPrecheckEntity.class));
        verify(reviewEventMapper).insert(any(TargetReviewEventEntity.class));
    }

    @Test
    void blackSilentMismatchedVideoFailsPrecheckAndEscalatesAfterFiveReworks(@TempDir Path dir) throws Exception {
        Path badVideo = dir.resolve("black_silent.mp4");
        runFfmpeg(
                "-f", "lavfi", "-i", "color=c=black:s=320x180:r=24:d=2",
                "-f", "lavfi", "-i", "anullsrc=r=48000:cl=stereo",
                "-t", "2", "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest",
                badVideo.toString());

        var dependencies = mock(ApprovalDependencyDigestService.class);
        ReflectionTestUtils.setField(service, "dependencies", dependencies);
        AtomicInteger reworks = new AtomicInteger(5);
        when(governanceService.recordPrecheckOutcome(anyLong(), anyString(), anyLong(), anyBoolean(), anyList(), anyString()))
                .thenAnswer(inv -> new TargetGovernanceService.GovernanceSnapshot(
                        2L, 7L, "shot", 102L, "PRECHECK_FAILED", 6, null, null, null, null, null, null,
                        6, reworks.incrementAndGet(), List.of("BLACK_SCREEN_DETECTED"), "failed", null, LocalDateTime.now()));

        var report = service.runLocalFilePrecheck(new MediaPrecheckService.PrecheckRequest(
                7L, "shot", 102L, null, "media://3d1a27c5-440e-4b20-b024-99bfaf259ba2",
                8.0, "主角推开旧书店木门", "完全无关的字幕", true, 8L), badVideo);

        assertThat(report.passed()).isFalse();
        assertThat(report.status()).isEqualTo("PRECHECK_FAILED");
        assertThat(report.defectCodes()).contains(
                "BLACK_SCREEN_DETECTED",
                "SILENCE_ANOMALY",
                "DURATION_MISMATCH",
                "SUBTITLE_ALIGNMENT_ERROR");
        assertThat(report.blackSegments()).isNotEmpty();
        assertThat(report.silenceSegments()).isNotEmpty();

        ArgumentCaptor<DecisionInboxEntity> captor = ArgumentCaptor.forClass(DecisionInboxEntity.class);
        verify(dependencies).bind(any(DecisionInboxEntity.class), anyList());
        verify(decisionMapper).insert(captor.capture());
        assertThat(captor.getValue().getDecisionType()).isEqualTo("EXCEPTION_ESCALATION");
        assertThat(captor.getValue().getCategory()).isEqualTo("REWORK_LIMIT");
    }

    @Test
    void extractsManagedMediaReferenceAndRejectsNonManagedHostPaths() {
        String uuid = "3d1a27c5-440e-4b20-b024-99bfaf259ba2";
        var fromUrl = new MediaPrecheckService.PrecheckRequest(
                7L, "shot", 101L, null, "media://" + uuid, null, null, null, false, 8L);
        assertThat(service.resolveManagedMediaId(fromUrl, "shot")).isEqualTo(uuid);

        var hostPathReq = new MediaPrecheckService.PrecheckRequest(
                7L, "shot", 101L, null, "/etc/passwd", null, null, null, false, 8L);
        assertThatThrownBy(() -> service.resolveManagedMediaId(hostPathReq, "shot"))
                .isInstanceOf(SupervisionException.class)
                .extracting(ex -> ((SupervisionException) ex).getErrorCode())
                .isEqualTo("INVALID_ARGUMENT");
    }

    private void runFfmpeg(String... args) throws Exception {
        String[] cmd = new String[args.length + 4];
        cmd[0] = "ffmpeg";
        cmd[1] = "-v";
        cmd[2] = "error";
        cmd[3] = "-y";
        System.arraycopy(args, 0, cmd, 4, args.length);
        Process process = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes());
        int exit = process.waitFor();
        assertThat(exit).withFailMessage("ffmpeg 生成样本失败: " + output).isZero();
    }
}

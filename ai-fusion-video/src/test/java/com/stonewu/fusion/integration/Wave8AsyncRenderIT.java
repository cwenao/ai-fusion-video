package com.stonewu.fusion.integration;

import java.util.Optional;
import org.mockito.Mockito;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import com.stonewu.fusion.service.supervision.SubtitleOcrVerifier;
import com.stonewu.fusion.service.supervision.AsrTranscriptVerifier;
import com.stonewu.fusion.mapper.supervision.phase3a.MasteredEpisodeJobMapper;
import com.stonewu.fusion.entity.supervision.phase3a.MasteredEpisodeJobEntity;
import java.time.LocalDateTime;
import java.util.UUID;
import com.stonewu.fusion.service.supervision.LocalRenderJobs;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService.*;
import com.stonewu.fusion.service.supervision.phase3a.PerformanceSoundscapeMasteringService.MasterRenderRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

class Wave8AsyncRenderIT extends SupervisionWave72Support {
    // 合成正弦音无语义，显式提供识别服务的测试响应，成片、缓存和交付仍走真实链路。
    @MockitoBean AsrTranscriptVerifier speech;
    @MockitoBean SubtitleOcrVerifier captions;

    @Autowired AnimaticAndTimelineService cuts;
    @Autowired LocalRenderJobs jobs;
    @Autowired MasteredEpisodeJobMapper masterJobs;

    private <T> T timed(String kind, Supplier<T> action) {
        long started = System.nanoTime();
        T result = action.get();
        long elapsed = System.nanoTime() - started;
        System.out.println("提交 " + kind + " " + elapsed + " ns");
        assertThat(elapsed).as(kind).isLessThan(200_000_000L);
        return result;
    }

    @Test
    void timelineReturnsBeforeEncodingAndExposesBothReadSurfaces() throws Exception {
        var source = video(3);
        var shot = shot(f, 1, source);
        var clip = new VideoClip(shot.getId(), "1", f.scene(), source, "VIDEO", 0, 2, 1, "STATIC", "CUT", null);
        var cut = cuts.upsertTimelineManifest(f.project(), new TimelineManifestUpsertRequest(f.episode(),
                null, "预演", 24, 320, 180, List.of(clip), List.of(), List.of(), List.of(), null), actor.userId());
        var preview = timed("ANIMATIC_2D", () -> cuts.renderAnimatic(f.project(),
                new AnimaticRenderRequest(cut.id(), f.episode(), null, null, 320, 180, 24, false), actor));
        assertThat(preview.status()).isEqualTo("QUEUED");
        var result = RenderAwait.terminal(jobs, f.project(), "ANIMATIC_2D", preview.renderJobId());
        assertThat(result.outputMediaId()).isNotBlank();
        var rough = timed("ROUGH_CUT", () -> cuts.renderRoughCut(f.project(),
                new RoughCutRenderRequest(cut.id(), f.episode(), null), actor));
        assertThat(rough.status()).isEqualTo("QUEUED");
        var finalCut = RenderAwait.terminal(jobs, f.project(), "ROUGH_CUT", rough.renderJobId());
        assertThat(finalCut.outputMediaId()).isNotBlank();
        var mcp = call("event_outbox_pull", Map.of("renderJobId", rough.renderJobId().toString(), "renderKind", "ROUGH_CUT"));
        assertThat(mcp.at("/data/outputMediaId").asText()).as(mcp.toString()).isEqualTo(finalCut.outputMediaId());
        var path = "/api/projects/" + f.project() + "/supervision/phase3a/renders/ROUGH_CUT/" + rough.renderJobId();
        assertThat(mapper.readTree(rawRequest(jwt(owner), "GET", path, null).body()).at("/data/status").asText()).isEqualTo("COMPLETED");
        assertThat(countEvents(f.project(), "RENDER_TERMINAL")).isEqualTo(2);
    }

    @Test
    void shortSecondClipFailsThenResumesOnlyMissingFramesAndMeasuresOutput() throws Exception {
        Mockito.when(speech.transcribe(Mockito.any(), Mockito.anyLong(), Mockito.anyLong()))
                .thenReturn(Optional.of("远山初醒"), Optional.of("远山初醒"));
        Mockito.when(captions.read(Mockito.any(), Mockito.anyLong(), Mockito.any()))
                .thenReturn(new SubtitleOcrVerifier.Reading("远山初醒", .99), new SubtitleOcrVerifier.Reading("远山初醒", .99));
        var first = shot(f, 1, video(4));
        first.setDialogue("远山初醒");
        first.setDuration(new BigDecimal("3.5"));
        storyboardItemMapper.updateById(first);
        var second = shot(f, 2, video(1));
        var req = new MasterRenderRequest(f.episode(), null, null, null, null, false, null, null);
        var ticket = delivery.freeze(f.project(), f.episode(), run, null);
        delivery.sign(f.project(), f.episode(), ticket, null, actor.userId());
        var submitted = timed("MASTER", () -> mastering.renderMasteredEpisode(f.project(), req, actor, true));
        assertThat(submitted.status()).isEqualTo("QUEUED");
        assertThat(submitted.masteredVideoMediaId()).isNull();
        var failed = RenderAwait.terminal(jobs, f.project(), "MASTER", submitted.renderJobId());
        assertThat(failed.status()).isEqualTo("FAILED");
        second.setDuration(BigDecimal.ONE);
        storyboardItemMapper.updateById(second);
        var next = delivery.freeze(f.project(), f.episode(), run, null);
        delivery.sign(f.project(), f.episode(), next, null, actor.userId());
        var retry = mastering.renderMasteredEpisode(f.project(), req, actor, true);
        var job = RenderAwait.complete(mastering, f.project(), f.episode(), retry.id());
        assertThat(job.qcDetail()).containsEntry("frames", 108).containsEntry("cacheHits", 1)
                .containsEntry("width", 1920).containsEntry("height", 1080).containsEntry("sampleRate", 48000)
                .containsEntry("fps", 24).containsEntry("channels", 2);
        assertThat(job.measuredLufs()).isBetween(-17.0, -15.0);
        assertThat(job.measuredTruePeakDb()).isLessThanOrEqualTo(-1);
        assertThat(job.qcPassed()).isTrue();
        assertThat(frozen.selectById(next.deliverySnapshotId()).getStatus()).isEqualTo("FROZEN");
        // 等价于旧实例已完成全部片段、尚未拼装就退出，复用同一份持久请求并重领过期租约。
        var interrupted = MasteredEpisodeJobEntity.builder().projectId(f.project()).episodeId(f.episode())
                .requestJson(masterJobs.selectById(job.id()).getRequestJson()).actorId(actor.userId())
                .status("RUNNING").leaseUntil(LocalDateTime.now().minusMinutes(1))
                .renderAttemptId(UUID.randomUUID().toString()).createdAt(LocalDateTime.now()).build();
        masterJobs.insert(interrupted);
        jobs.recover();
        var resumed = RenderAwait.complete(mastering, f.project(), f.episode(), interrupted.getId());
        assertThat(resumed.qcDetail()).containsEntry("cacheHits", 2);
        assertThat(resumed.qcPassed()).isTrue();
        assertThat(delivery.publish(f.project(), f.episode(), next, null, job.masteredVideoMediaId())).isTrue();
        assertThat(delivery.release(f.project(), f.episode(), job.masteredVideoMediaId(), next).ticket()).isEqualTo(next);
    }
}

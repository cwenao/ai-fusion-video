package com.stonewu.fusion.integration;

import com.stonewu.fusion.service.supervision.phase4a.VocalProsodyAndAcousticService;
import com.stonewu.fusion.service.supervision.phase4a.VocalProsodyAndAcousticService.TableReadRenderRequest;
import com.stonewu.fusion.entity.supervision.phase4a.VocalActingScoreEntity;
import com.stonewu.fusion.entity.supervision.phase2a.TimelineRenderJobEntity;
import com.stonewu.fusion.mapper.supervision.phase2a.TimelineRenderJobMapper;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.storyboard.*;
import com.stonewu.fusion.entity.supervision.*;
import com.stonewu.fusion.mapper.supervision.*;
import com.stonewu.fusion.service.supervision.*;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService.*;
import com.stonewu.fusion.service.supervision.phase2b.ProductionRunRuntimeService;
import com.stonewu.fusion.service.supervision.phase2b.ProductionRunRuntimeService.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.*;

class Wave8TableReadIT extends SupervisionWave72Support {
    @Autowired VocalProsodyAndAcousticService vocal;
    @Autowired LocalRenderJobs jobs;
    @Autowired TimelineRenderJobMapper records;
    @MockitoSpyBean(name = "localRenderExecutor") ThreadPoolTaskExecutor executor;

    @Test
    void acceptedBeforeEncodingAndRecoveredOnlyWithCurrentPermit() throws Exception {
        var shot = emptyShot(f);
        var audio = tempDir.resolve("read-" + UUID.randomUUID() + ".wav");
        mediaHelper.runFfmpeg(List.of("-f", "lavfi", "-i", "sine=frequency=440:duration=2", audio.toString()), 60);
        String sample = intake(audio, "voice.wav", "audio/wav", "line", f.project(), actor);
        scores.insert(VocalActingScoreEntity.builder().projectId(f.project()).shotId(shot.getId()).episodeId(f.episode())
                .prosodyGatePassed(1).sourceAudioMediaId(sample).dialogueText("山门").emotionTag("SAD").build());
        var request = new TableReadRenderRequest(f.episode(), false, null, null, null, null);
        doThrow(new RejectedExecutionException()).doCallRealMethod().when(executor).execute(any(Runnable.class));
        var queued = SupervisionTestActor.as(owner.getId(), () -> {
            long start = System.nanoTime();
            var response = vocal.renderTableRead(f.project(), request, actor, true);
            long elapsed = System.nanoTime() - start;
            System.out.println("听审提交耗时 " + elapsed + " ns");
            assertThat(elapsed).isLessThan(200_000_000L);
            return response;
        });
        assertThat(queued.status()).isEqualTo("QUEUED");
        long id = queued.renderJobId();
        var row = records.selectById(id);
        assertThat(row.getRequestJson()).contains("permit").doesNotContain("overrideToken", "leaseToken");
        records.update(null, Wrappers.<TimelineRenderJobEntity>update().eq("id", id)
                .set("status", "RUNNING").set("lease_until", LocalDateTime.now().minusMinutes(1)));
        jobs.recover();
        RenderAwait.table(jobs, f.project(), id);
        var polled = call("event_outbox_pull", Map.of("renderJobId", String.valueOf(id), "renderKind", "TABLE_READ"));
        assertThat(polled.at("/data/outputMediaId").asText()).as(polled.toString())
                .isEqualTo(vocal.getTableRead(f.project(), f.episode()).renderedAudioMediaId());
        var replay = SupervisionTestActor.as(owner.getId(), () -> vocal.renderTableRead(f.project(), request, actor, true));
        assertThat(replay.renderJobId()).isEqualTo(id);
        assertThat(countEvents(f.project(), "RENDER_TERMINAL")).isOne();
        doThrow(new RejectedExecutionException()).doCallRealMethod().when(executor).execute(any(Runnable.class));
        var second = SupervisionTestActor.as(owner.getId(), () -> vocal.renderTableRead(f.project(),
                new TableReadRenderRequest(f.episode(), true, 320, 180, null, null), actor, true));
        lock(f, TargetKinds.STORYBOARD_EPISODE, f.episode(), owner);
        jobs.recover();
        var stale = RenderAwait.terminal(jobs, f.project(), "TABLE_READ", second.renderJobId());
        assertThat(stale.status()).isEqualTo("FAILED");
        assertThat(stale.errorCode()).isEqualTo("APPROVAL_EVIDENCE_STALE");
        assertThat(countEvents(f.project(), "RENDER_TERMINAL")).isEqualTo(2);
    }
}

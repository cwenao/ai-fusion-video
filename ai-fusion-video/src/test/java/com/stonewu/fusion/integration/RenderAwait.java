package com.stonewu.fusion.integration;

import com.stonewu.fusion.service.supervision.DeliverySnapshotService;
import com.stonewu.fusion.service.supervision.LocalRenderJobs;
import com.stonewu.fusion.service.supervision.phase3a.PerformanceSoundscapeMasteringService;
import com.stonewu.fusion.service.supervision.phase3a.PerformanceSoundscapeMasteringService.MasteredEpisodeJobView;

import java.time.Duration;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

final class RenderAwait {
    private RenderAwait() {
    }

    static LocalRenderJobs.Status terminal(LocalRenderJobs jobs, long project, String kind, long id) {
        return await().atMost(Duration.ofSeconds(240)).until(() -> jobs.read(project, kind, id),
                row -> Set.of("FAILED", "COMPLETED").contains(row.status()));
    }

    static void table(LocalRenderJobs jobs, long project, long id) {
        var result = terminal(jobs, project, "TABLE_READ", id);
        assertThat(result.status()).as("听审作业 %s 失败 %s", id, result.errorCode()).isEqualTo("COMPLETED");
    }

    static MasteredEpisodeJobView complete(PerformanceSoundscapeMasteringService service, long project, long episode, long id) {
        var job = await().atMost(Duration.ofSeconds(240)).until(() -> service.listMasterJobs(project, episode)
                .stream().filter(row -> row.id() == id).findFirst().orElseThrow(),
                row -> Set.of("FAILED", "COMPLETED").contains(row.status()));
        assertThat(job.status()).as("母版作业 %s 失败 %s", id, job.errorCode()).isEqualTo("COMPLETED");
        return job;
    }

    static MasteredEpisodeJobView publish(PerformanceSoundscapeMasteringService service, DeliverySnapshotService delivery,
                                         MasteredEpisodeJobView queued) {
        var job = complete(service, queued.projectId(), queued.episodeId(), queued.renderJobId());
        assertThat(job.qcPassed()).as(job.qcDetail().toString()).isTrue();
        var ticket = delivery.require(job.projectId(), job.episodeId(), null, null);
        assertThat(delivery.publish(job.projectId(), job.episodeId(), ticket, null, job.masteredVideoMediaId())).isTrue();
        return job;
    }
}

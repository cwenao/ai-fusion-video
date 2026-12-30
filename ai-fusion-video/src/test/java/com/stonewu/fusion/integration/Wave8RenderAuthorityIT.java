package com.stonewu.fusion.integration;

import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService.AnimaticRenderRequest;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService.RoughCutRenderRequest;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.supervision.phase3a.MasteredEpisodeJobEntity;
import com.stonewu.fusion.mapper.supervision.OverrideAuthorizationMapper;
import com.stonewu.fusion.mapper.supervision.phase3a.MasteredEpisodeJobMapper;
import com.stonewu.fusion.service.supervision.LocalRenderJobs;
import com.stonewu.fusion.service.supervision.TargetLeaseService;
import com.stonewu.fusion.service.supervision.TargetLeaseService.LeaseTarget;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService.TimelineManifestUpsertRequest;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService.VideoClip;
import com.stonewu.fusion.service.supervision.phase3a.PerformanceSoundscapeMasteringService.MasterRenderRequest;
import com.stonewu.fusion.service.supervision.phase3a.PerformanceSoundscapeMasteringService.MixPlanUpsertRequest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;

import static com.stonewu.fusion.service.supervision.TargetKinds.STORYBOARD_EPISODE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

class Wave8RenderAuthorityIT extends CommercialSignOffSupport {
    @Autowired TargetLeaseService leases;
    @Autowired LocalRenderJobs jobs;
    @Autowired MasteredEpisodeJobMapper records;
    @Autowired OverrideAuthorizationMapper grants;
    @Autowired AnimaticAndTimelineService cuts;
    @MockitoSpyBean(name = "localRenderExecutor") ThreadPoolTaskExecutor executor;

    @ParameterizedTest
    @ValueSource(strings = {"ANIMATIC_2D", "ROUGH_CUT"})
    void timelineJobsRecoverWithoutRequestThread(String kind) throws Exception {
        var id = video(3);
        var shot = shot(f, 1, id);
        var clip = new VideoClip(shot.getId(), "1", f.scene(), id, "VIDEO", 0, 3, 1, "STATIC", "CUT", null);
        var cut = cuts.upsertTimelineManifest(f.project(), new TimelineManifestUpsertRequest(f.episode(),
                null, "试剪", 24, 320, 180, List.of(clip), List.of(), List.of(), List.of(), null), actor.userId());
        doThrow(new RejectedExecutionException()).doCallRealMethod().when(executor).execute(any(Runnable.class));
        long job = kind.equals("ANIMATIC_2D")
                ? cuts.renderAnimatic(f.project(), new AnimaticRenderRequest(cut.id(), f.episode(), null,
                        null, null, null, null, false), actor).renderJobId()
                : cuts.renderRoughCut(f.project(), new RoughCutRenderRequest(cut.id(), f.episode(), null), actor).renderJobId();
        jobs.recover();
        var result = RenderAwait.terminal(jobs, f.project(), kind, job);
        assertThat(result.status()).as(result.toString()).isEqualTo("COMPLETED");
        var current = cuts.getTimelineManifest(f.project(), cut.id());
        assertThat(result.outputMediaId()).isNotBlank().isEqualTo(kind.equals("ANIMATIC_2D")
                ? current.animaticMediaId() : current.roughCutMediaId());
    }

    @ParameterizedTest
    @ValueSource(strings = {"direct", "recover", "replaced", "manager", "relocked"})
    void lockedMasterSyncRechecksOriginalGrantAndLease(String mode) throws Exception {
        login(owner);
        String video = video(3);
        var shot = shot(f, 1, video);
        var clip = new VideoClip(shot.getId(), "1", f.scene(), video, "VIDEO", 0, 3, 1, "STATIC", "CUT", null);
        var cut = cuts.upsertTimelineManifest(f.project(), new TimelineManifestUpsertRequest(f.episode(),
                null, "成片", 24, 320, 180, List.of(clip), List.of(), List.of(), List.of(), null), actor.userId());
        var mix = mastering.upsertEpisodeMixPlan(f.project(), new MixPlanUpsertRequest(f.episode(), cut.id(),
                List.of(), List.of(), true, null, null, null, null), actor.userId());
        lock(f, STORYBOARD_EPISODE, f.episode(), owner);
        director();
        var targets = List.of(new LeaseTarget(STORYBOARD_EPISODE, f.episode()));
        String holder = "director-" + UUID.randomUUID();
        var lease = leases.acquire(f.project(), targets, holder, null, 300, "母版").getFirst();
        var grant = governanceService.issueOverrideAuthorization(f.project(), null, STORYBOARD_EPISODE, f.episode(),
                "SINGLE_USE", actor.userId(), "同步母版", 10);
        var body = new MasterRenderRequest(f.episode(), mix.id(), null, null, null, true, holder,
                mode.equals("manager") ? null : grant.getAuthToken());
        if (!mode.equals("direct")) {
            // 模拟写入队列后进程退出，恢复调度只能依赖数据库记录。
            doThrow(new RejectedExecutionException()).doCallRealMethod().when(executor).execute(any(Runnable.class));
        }
        var url = "http://localhost:" + port + "/api/projects/" + f.project() + "/supervision/phase3a/mastering/render";
        var submission = HttpRequest.newBuilder(URI.create(url)).header("Authorization", "Bearer " + jwt(owner))
                .header("Content-Type", "application/json").header("X-Fusion-Lease-Token", lease.leaseToken())
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body))).build();
        var response = HttpClient.newHttpClient().send(submission, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        long id = mapper.readTree(response.body()).at("/data/renderJobId").asLong();
        var raw = records.selectById(id).getRequestJson();
        assertThat(raw).doesNotContain(grant.getAuthToken(), lease.leaseToken());
        assertThat(mapper.readTree(raw).at("/permit/humanAction").asBoolean()).isTrue();
        if (!mode.equals("direct")) {
            assertThat(records.update(null, Wrappers.<MasteredEpisodeJobEntity>update().eq("id", id)
                    .eq("status", "QUEUED").set("status", "RUNNING").set("render_attempt_id", UUID.randomUUID().toString())
                    .set("lease_until", LocalDateTime.now().minusMinutes(1)))).isOne();
            if (mode.equals("replaced")) {
                leases.forceRelease(f.project(), lease.lease().leaseId());
                leases.acquire(f.project(), targets, holder, null, 300, "新租约");
            }
            if (mode.equals("relocked")) {
                lock(f, STORYBOARD_EPISODE, f.episode(), owner);
            }
            logout();
            jobs.recover();
        }
        var result = RenderAwait.terminal(jobs, f.project(), "MASTER", id);
        var current = cuts.getTimelineManifest(f.project(), cut.id());
        boolean stale = mode.equals("replaced") || mode.equals("relocked");
        if (stale) {
            assertThat(result.status()).isEqualTo("FAILED");
            assertThat(result.errorCode()).isEqualTo(mode.equals("replaced") ? "LEASE_CONFLICT" : "APPROVAL_EVIDENCE_STALE");
            assertThat(current.roughCutMediaId()).isNull();
        } else {
            assertThat(result.status()).as(result.toString()).isEqualTo("COMPLETED");
            assertThat(current.roughCutMediaId()).isNotBlank().isEqualTo(result.outputMediaId());
            assertThat(current.roughCutStale()).isFalse();
        }
        assertThat(grants.selectById(grant.getId()).getRemainingUses())
                .isEqualTo(stale || mode.equals("manager") ? 1 : 0);
    }
}

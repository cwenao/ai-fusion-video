package com.stonewu.fusion.integration;

import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.service.supervision.DecisionInboxService;
import com.stonewu.fusion.service.supervision.DecisionInboxService.DecisionView;
import com.stonewu.fusion.service.supervision.DecisionInboxService.SubmitDecisionRequest;
import com.stonewu.fusion.service.supervision.DirectorDeskService;
import com.stonewu.fusion.service.supervision.LocalRenderJobs;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.TargetKinds;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class Wave8MilestoneIT extends SupervisionWave72Support {
    @Autowired DecisionInboxService inbox;
    @Autowired DirectorDeskService desk;
    @Autowired AnimaticAndTimelineService cuts;
    @Autowired LocalRenderJobs jobs;

    // 连续重渲、错误版本回滚、站内旧证据拒签及跨剧集和跨类型隔离。
    @Test
    void onlyLatestRenderedReviewCanBeSigned() throws Exception {
        String auth = admin();
        String media = video(2);
        var shot = shot(f, 1, media);
        var clip = new VideoClip(shot.getId(), "1", f.scene(), media, "VIDEO", 0, 1, 1, "STATIC", "CUT", null);
        var cut = cuts.upsertTimelineManifest(f.project(), new TimelineManifestUpsertRequest(f.episode(), null,
                "预演", 24, 320, 180, List.of(clip), List.of(), List.of(), List.of(), null), actor.userId());
        var second = StoryboardEpisode.builder().storyboardId(f.board()).episodeNumber(2).title("第二集").version(0).build();
        storyboardEpisodeMapper.insert(second);
        var other = submit(second.getId(), "ANIMATIC_PRE_VIZ");
        var edit = submit(f.episode(), "EPISODE_CUT");
        var versions = new ArrayList<DecisionView>();
        for (int version = 1; version <= 3; version++) {
            var result = cuts.renderAnimatic(f.project(),
                    new AnimaticRenderRequest(cut.id(), f.episode(), null, null, 320, 180, 24, false), actor);
            assertThat(RenderAwait.terminal(jobs, f.project(), "ANIMATIC_2D", result.renderJobId()).status()).isEqualTo("COMPLETED");
            versions.add(inbox.requestReview(f.project(), run, false, cut.id(), version, actor.userId()));
        }
        var latest = versions.getLast();
        assertThatThrownBy(() -> inbox.requestReview(f.project(), run, false, cut.id(), 1, actor.userId()))
                .isInstanceOf(SupervisionException.class);
        assertThat(inbox.list(f.project(), "PENDING", "MILESTONE_LOCK")).extracting(DecisionView::id)
                .containsExactlyInAnyOrder(latest.id(), other.id(), edit.id());
        assertThat(desk.decisions(f.project(), 0L)).flatExtracting(DirectorDeskService.Card::items)
                .extracting(DirectorDeskService.Link::decisionId).contains(latest.id())
                .doesNotContain(versions.getFirst().id(), versions.get(1).id());
        for (int i = 0; i < versions.size(); i++) {
            var review = versions.get(i);
            var proof = review.evidence();
            var path = "/api/supervision/projects/" + f.project() + "/decisions/" + review.id() + "/decide";
            var response = rawPost(auth, path, Map.of("action", "APPROVE_AND_LOCK", "expectedVersion", 0,
                    "targetVersion", proof.get("targetVersion"), "dependencyDigest", proof.get("dependencyDigest")));
            if (i < 2) {
                var old = inbox.get(f.project(), review.id());
                assertThat(old.status()).isEqualTo("CANCELLED");
                assertThat(old.decisionNote()).contains("#" + versions.get(i + 1).id());
                assertThat(response.statusCode()).isEqualTo(409);
                assertThat(response.body()).contains("APPROVAL_EVIDENCE_STALE");
            } else {
                assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
                assertThat(inbox.get(f.project(), review.id()).status()).isEqualTo("APPROVED_LOCKED");
            }
        }
    }

    private DecisionView submit(long episode, String category) {
        return inbox.submit(f.project(), new SubmitDecisionRequest("MILESTONE_LOCK", category, "送审", null,
                TargetKinds.STORYBOARD_EPISODE, episode, List.of(episode), Map.of(), "USER", null, false), actor.userId());
    }

    // 两个并行提交不能各自读到空列表并留下双待办。冻结凭据不变时复用，源变化后换单。
    @Test
    void concurrentCutRequestsSerializeAndFreezeRefreshReplacesOnlyChangedProof() throws Exception {
        var shot = shot(f, 1, video(3));
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var submissions = List.of(1, 2).stream().map(i -> pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                return submit(f.episode(), "EPISODE_CUT").id();
            })).toList();
            var a = submissions.getFirst().get(30, TimeUnit.SECONDS);
            var b = submissions.getLast().get(30, TimeUnit.SECONDS);
            assertThat(inbox.list(f.project(), "PENDING", "MILESTONE_LOCK")).extracting(DecisionView::id)
                    .containsExactly(Math.max(a, b));
            assertThat(inbox.get(f.project(), Math.min(a, b)).status()).isEqualTo("CANCELLED");
        }
        var first = inbox.requestFreeze(f.project(), f.episode(), run, actor.userId());
        assertThat(inbox.requestFreeze(f.project(), f.episode(), run, actor.userId()).id()).isEqualTo(first.id());
        shot.setDialogue("第二版对白");
        storyboardItemMapper.updateById(shot);
        var replacement = inbox.requestFreeze(f.project(), f.episode(), run, actor.userId());
        assertThat(inbox.get(f.project(), first.id()).decisionNote()).contains("#" + replacement.id());
        assertThat(inbox.list(f.project(), "PENDING", "MILESTONE_LOCK")).extracting(DecisionView::category)
                .containsExactlyInAnyOrder("EPISODE_CUT", "FREEZE_DELIVERY");
    }
}

package com.stonewu.fusion.integration;

import com.stonewu.fusion.mapper.execution.ExecutionCoordinationMapper;
import com.stonewu.fusion.mapper.supervision.phase3b.SeasonBatchRunMapper;
import com.stonewu.fusion.service.supervision.runtime.ExecutionPrincipal;
import org.springframework.context.annotation.Import;
import com.stonewu.fusion.service.supervision.phase3b.SeasonBatchDagAndCircuitBreakerService;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService;
import com.stonewu.fusion.service.supervision.phase2a.AnimaticAndTimelineService.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.storyboard.*;
import com.stonewu.fusion.entity.supervision.*;
import com.stonewu.fusion.mapper.supervision.*;
import com.stonewu.fusion.service.supervision.*;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService.*;
import com.stonewu.fusion.service.supervision.kernel.EpisodeBudgets;
import com.stonewu.fusion.service.supervision.phase2b.ProductionRunRuntimeService;
import com.stonewu.fusion.service.supervision.phase2b.ProductionRunRuntimeService.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.*;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.*;

@Import(Wave71aConcurrencyTest.Configuration.class)
class Wave8ConcurrencyIT extends SupervisionWave72Support {
    @Autowired EpisodeBudgets wallets;
    @Autowired ChargeLedgerService charges;
    @Autowired ProductionRunRuntimeService runtime;
    @Autowired BudgetObservabilityService budget;
    @Autowired AnimaticAndTimelineService cuts;
    @Autowired LocalRenderJobs jobs;
    @Autowired DecisionInboxService inbox;
    @Autowired EpisodeBudgetBucketMapper buckets;

    // 十个独立事务必须在各自持有集钱包时同时抵达屏障。全局排他锁或项目行锁都会令屏障超时。
    @Test
    void tenEpisodesReserveSettleReviewAndEscalateTogether() throws Exception {
        long project = f.project();
        var source = video(2);
        var limits = new TreeMap<Integer, Integer>();
        var runs = new ArrayList<Long>();
        var manifests = new ArrayList<Long>();
        var episodes = new ArrayList<Long>();
        for (int n = 1; n <= 10; n++) {
            var ep = n == 1 ? f : episode(n);
            limits.put(n, 100);
            episodes.add(ep.episode());
            runs.add(runtime.createOrGetRun(project, new CreateOrGetRunRequest("run-" + n, "E" + n, "d", "r"),
                    owner.getId()).id());
            var shot = shot(ep, 1, source);
            var clip = new VideoClip(shot.getId(), "1", ep.scene(), source, "VIDEO", 0, 1, 1, "STATIC", "CUT", null);
            manifests.add(cuts.upsertTimelineManifest(project, new TimelineManifestUpsertRequest(ep.episode(),
                    null, "预演", 24, 320, 180, List.of(clip), List.of(), List.of(), List.of(), null), owner.getId()).id());
        }
        var dag = labelContext.getBean(SeasonBatchDagAndCircuitBreakerService.class);
        var batch = dag.createAndStartBatch(project, new SeasonBatchDagAndCircuitBreakerService.CreateBatchRequest(
                "parallel", "十集并发", List.copyOf(limits.keySet()), 10, 1000, "BALANCED_SHOWRUNNER", Map.of(), 80));
        assertThat(dag.redistribute(project, batch.id(), limits)).isEqualTo(limits);
        var gate = new CyclicBarrier(10);
        var template = new TransactionTemplate(labelContext.getBean(PlatformTransactionManager.class));
        template.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        try (var pool = Executors.newFixedThreadPool(10)) {
            var results = new ArrayList<Future<String>>();
            for (int i = 0; i < 10; i++) {
                int index = i;
                results.add(pool.submit(() -> {
                    long id = runs.get(index);
                    var key = UUID.randomUUID().toString();
                    var order = new Intent(project, id, 1L, key, "shot:" + index, "VIDEO", 80, owner.getId());
                    template.executeWithoutResult(tx -> {
                        assertThat(charges.reserve(order, null).getBucketId()).isNotNull();
                        try {
                            gate.await(15, TimeUnit.SECONDS);
                        } catch (Exception failure) {
                            throw new AssertionError(failure);
                        }
                    });
                    charges.begin(key);
                    var bill = new Bill("bill-" + key, 35 + index, "CHARGED");
                    charges.settle(project, key, bill);
                    charges.settle(project, key, bill);
                    var cut = cuts.renderAnimatic(project, new AnimaticRenderRequest(manifests.get(index),
                            episodes.get(index), null, null, 320, 180, 24, true), actor);
                    ProductionRunView view = null;
                    for (int round = 0; round < 5; round++) {
                        view = runtime.advanceStage(project, id,
                                new AdvanceStageRequest("STORY_SYNOPSIS", "REQUEST_REVISION", "r", "修订", 1L),
                                owner.getId(), false);
                    }
                    var done = RenderAwait.terminal(jobs, project, "ANIMATIC_2D", cut.renderJobId());
                    assertThat(done.status()).as(done.errorCode()).isEqualTo("COMPLETED");
                    inbox.requestReview(project, id, false, manifests.get(index), 1, owner.getId());
                    return view.status();
                }));
            }
            for (var future : results) {
                assertThat(future.get(100, TimeUnit.SECONDS)).isEqualTo("PAUSED_ESCALATED");
            }
        }
        assertThat(wallets.allocated(project)).isEqualTo(1000);
        assertThat(budget.snapshot(project).consumedUnits()).isEqualTo(395);
        assertThat(buckets.selectList(Wrappers.<EpisodeBudgetBucket>query().eq("project_id", project)))
                .extracting(EpisodeBudgetBucket::getConsumedUnits).containsExactlyInAnyOrder(35,36,37,38,39,40,41,42,43,44);
        assertThat(inbox.list(project, "PENDING", "EXCEPTION_ESCALATION")).hasSize(10);
    }

    private Fixture episode(int n) {
        var ep = StoryboardEpisode.builder().storyboardId(f.board()).episodeNumber(n).title("分集" + n).version(0).build();
        storyboardEpisodeMapper.insert(ep);
        var scene = StoryboardScene.builder().storyboardId(f.board()).episodeId(ep.getId())
                .sceneNumber("S" + n).sceneHeading("山门").version(0).build();
        storyboardSceneMapper.insert(scene);
        return new Fixture(f.project(), ep.getId(), scene.getId(), f.board());
    }

    @Autowired Wave71aConcurrencyTest.DatabaseBarrier barrier;
    @Autowired FleetService fleet;
    @Autowired GlobalBudgetPolicyMapper global;

    // 调拨尚未取得共享派单锁时，即便全局配置等待独占锁，已持共享锁的领活事务也能完成。
    @Test
    void queuedFleetConfigurationCannotDeadlockClaimAndRedistribution() throws Exception {
        admin();
        var dag = labelContext.getBean(SeasonBatchDagAndCircuitBreakerService.class);
        var batch = dag.createAndStartBatch(f.project(), new SeasonBatchDagAndCircuitBreakerService.CreateBatchRequest(
                "lock-order", "并发划拨", List.of(1, 2), 2, 100, "BALANCED_SHOWRUNNER", Map.of(), 20));
        var limits = Map.of(1, 40, 2, 60);
        var beforeDispatch = new CountDownLatch(1);
        var beforeBatch = new CountDownLatch(1);
        var configuring = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var redistribute = barrier.start(ExecutionCoordinationMapper.class, "lockGenerationDispatch", () -> {
            beforeDispatch.countDown();
            waitFor(resume);
        }, () -> dag.redistribute(f.project(), batch.id(), limits));
        waitFor(beforeDispatch, redistribute);
        var claim = barrier.start(SeasonBatchRunMapper.class, "selectByIdForUpdate", () -> {
            beforeBatch.countDown();
            waitFor(configuring);
        }, () -> dag.claimNextReadyNode(f.project(), batch.id(), "worker",
                new ExecutionPrincipal(owner.getId(), null, null), run, 1L));
        waitFor(beforeBatch, claim);
        var configure = barrier.start(GlobalBudgetPolicyMapper.class, "beginConfiguration", configuring::countDown,
                () -> SupervisionTestActor.as(owner.getId(), () -> {
                    fleet.configure(new FleetService.Limit(50000));
                    return true;
                }));
        try {
            try {
                assertThat(claim.get(10, TimeUnit.SECONDS).claimed()).isTrue();
                assertThat(configure.get(10, TimeUnit.SECONDS)).isTrue();
            } finally {
                resume.countDown();
            }
            assertThat(redistribute.get(10, TimeUnit.SECONDS)).isEqualTo(limits);
            assertThat(global.selectById(1L).getCommittedUnits()).isEqualTo(global.committed());
        } finally {
            global.deleteById(1L);
        }
    }

    private static void waitFor(CountDownLatch signal, Future<?> operation) throws Exception {
        if (!signal.await(5, TimeUnit.SECONDS)) {
            operation.get(2, TimeUnit.SECONDS);
            fail("并发任务未经过预期的数据库锁");
        }
    }

    private static void waitFor(CountDownLatch signal) {
        try {
            assertThat(signal.await(25, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(interrupted);
        }
    }
}

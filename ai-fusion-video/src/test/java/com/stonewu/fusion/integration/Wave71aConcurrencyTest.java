package com.stonewu.fusion.integration;

import org.apache.ibatis.cache.CacheKey;
import org.apache.ibatis.mapping.BoundSql;
import com.stonewu.fusion.mapper.supervision.GlobalBudgetPolicyMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.entity.ai.AgentRun;
import com.stonewu.fusion.entity.storyboard.StoryboardEpisode;
import com.stonewu.fusion.entity.supervision.DispatchPlan;
import com.stonewu.fusion.mapper.ai.AgentRunMapper;
import com.stonewu.fusion.mapper.execution.ExecutionCoordinationMapper;
import com.stonewu.fusion.mapper.supervision.BusinessIntentMapper;
import com.stonewu.fusion.mapper.supervision.DispatchPlanMapper;
import com.stonewu.fusion.mapper.supervision.phase2b.ProductionRunMapper;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.generation.ProjectMediaCompletion;
import com.stonewu.fusion.service.supervision.BoundedSelfHealService;
import com.stonewu.fusion.service.supervision.BusinessIntentLedger;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.kernel.DispatchQueue;
import com.stonewu.fusion.service.supervision.phase2b.Phase2bEventTypes;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.session.ResultHandler;
import org.apache.ibatis.session.RowBounds;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;

class Wave71aConcurrencyTest extends Wave71aSupport {
    @Autowired TransactionTemplate transactions;
    @Autowired ProductionRunMapper productionRuns;
    @Autowired AgentRunMapper agents;
    @Autowired GlobalBudgetPolicyMapper policy;
    @Autowired DispatchQueue queue;
    @Autowired DispatchPlanMapper plans;
    @Autowired ProjectMediaCompletion completion;
    @Autowired BoundedSelfHealService repairs;
    @Autowired BusinessIntentLedger intents;
    @Autowired DatabaseBarrier barrier;

    @TestConfiguration
    static class Configuration {
        @Bean
        DatabaseBarrier databaseBarrier() {
            return new DatabaseBarrier();
        }
    }

    // 只同步当前请求线程第一次进入指定数据库操作的时刻，不替换查询结果或数据库锁。
    @Intercepts({
            @Signature(type = Executor.class, method = "query",
                    args = {MappedStatement.class, Object.class, RowBounds.class, ResultHandler.class}),
            // MyBatis-Plus 预生成缓存键后直接调用六参入口，两个入口只触发同一线程的首个钩子。
            @Signature(type = Executor.class, method = "query", args = {MappedStatement.class, Object.class,
                    RowBounds.class, ResultHandler.class, CacheKey.class, BoundSql.class}),
            @Signature(type = Executor.class, method = "update", args = {MappedStatement.class, Object.class})
    })
    static class DatabaseBarrier implements Interceptor {
        private record Hook(String statement, Runnable before) {
        }

        private final ThreadLocal<Hook> trigger = new ThreadLocal<>();

        <R> FutureTask<R> start(Class<?> type, String operation, Runnable before, Supplier<R> task) {
            var future = new FutureTask<R>(() -> {
                trigger.set(new Hook(type.getName() + "." + operation, before));
                try {
                    return task.get();
                } finally {
                    trigger.remove();
                }
            });
            Thread.startVirtualThread(future);
            return future;
        }

        @Override
        public Object intercept(Invocation invocation) throws Throwable {
            var hook = trigger.get();
            if (hook != null && hook.statement().equals(((MappedStatement) invocation.getArgs()[0]).getId())) {
                trigger.remove();
                hook.before().run();
            }
            return invocation.proceed();
        }
    }

    private static void reached(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(interrupted);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"claim", "retry", "finish"})
    void waitingForDispatchLeavesExpiredPlanAvailableToTheLockOwner(String contender) throws Exception {
        var waiting = new CountDownLatch(1);
        var plan = new DispatchPlan();
        plan.setKind("PROVIDER_RETRY");
        plan.setJobId(UUID.randomUUID().toString());
        plan.setProjectId(f.project());
        plan.setActorId(owner.getId());
        plan.setPayloadJson("{}");
        plan.setStatus("CLAIMED");
        plan.setClaimToken(UUID.randomUUID().toString());
        plan.setAttemptCount("retry".equals(contender) ? 1 : 3);
        plan.setMaxAttempts(3);
        plan.setNextRetryAt(LocalDateTime.now().minusMinutes(1));

        var competing = transactions.execute(tx -> {
            policy.beginConfiguration();
            // 独立提交已过期的计划。定时消费者被策略配置事务挡住，当前事务尚未持有计划行。
            CompletableFuture.runAsync(() -> plans.insert(plan)).orTimeout(10, TimeUnit.SECONDS).join();
            var future = barrier.start(ExecutionCoordinationMapper.class, "lockGenerationDispatch", waiting::countDown,
                    () -> {
                        switch (contender) {
                            case "claim" -> assertThat(queue.claim(plan.getKind())).isNull();
                            case "retry" -> queue.retry(plan);
                            case "finish" -> queue.finish(plan, "late");
                            default -> throw new AssertionError(contender);
                        }
                        return null;
                    });
            reached(waiting);
            var locked = plans.selectOne(Wrappers.<DispatchPlan>lambdaQuery()
                    .eq(DispatchPlan::getId, plan.getId()).last("FOR UPDATE NOWAIT"));
            assertThat(locked.getStatus()).isEqualTo("CLAIMED");
            if ("finish".equals(contender)) {
                // 过期回收先到，最后一次尝试耗尽，迟到的成功回执不能改写失败终态。
                assertThat(queue.claim(plan.getKind())).isNull();
            } else {
                queue.finish(locked, "accepted");
            }
            return future;
        });
        competing.get(10, TimeUnit.SECONDS);
        var settled = queue.find(plan.getJobId());
        assertThat(settled.getStatus()).isEqualTo("finish".equals(contender) ? "FAILED" : "ACCEPTED");
        assertThat(countEvents(f.project(), Phase2bEventTypes.DISPATCH_PLAN_SETTLED)).isOne();
    }

    @Test
    void waitingForDispatchCannotHoldTheAgentRunNeededByTheDispatcher() {
        String id = UUID.randomUUID().toString();
        var now = agents.selectDatabaseNow();
        var agent = AgentRun.builder().runId(id).conversationId(id).projectId(f.project()).userId(owner.getId())
                .agentType("asset_image_executor").agentDefinitionSnapshotJson("{}").kernelFingerprint("closed")
                .agentStateSessionId(id).status("CANCELLED").startedAt(now).deadlineAt(now.plusMinutes(1)).build();
        agents.insert(agent);
        var waiting = new CountDownLatch(1);
        var poll = transactions.execute(tx -> {
            policy.beginConfiguration();
            var future = barrier.start(ExecutionCoordinationMapper.class, "lockGenerationDispatch", waiting::countDown,
                    () -> completion.poll(agent, "closed", mapper.createObjectNode()));
            reached(waiting);
            assertThat(agents.selectOne(Wrappers.<AgentRun>lambdaQuery().eq(AgentRun::getRunId, id)
                    .last("FOR UPDATE NOWAIT")).getRunId()).isEqualTo(id);
            return future;
        });
        assertThatThrownBy(() -> poll.get(10, TimeUnit.SECONDS)).hasRootCauseMessage("项目生成等待已结束或执行身份已变化");
    }

    @Test
    void waitingForRunEpochDoesNotBlockEpisodeWrites() throws Exception {
        var shot = emptyShot(f);
        var repair = new BoundedSelfHealService.Request("order", run, 1, shot.getId(), 0, "LIPSYNC_DRIFT",
                0, 200, new BoundedSelfHealService.Region(0, 0, 1, 1), 0, List.of("S_HERO"));
        var waiting = new CountDownLatch(1);
        var task = transactions.execute(tx -> {
            productionRuns.selectByIdForUpdate(run);
            var future = barrier.start(ProductionRunMapper.class, "selectByIdForUpdate", waiting::countDown,
                    () -> SupervisionTestActor.as(owner.getId(), () ->
                            repairs.repair(f.project(), repair, new CanvasActor(owner.getId(), null))));
            reached(waiting);
            assertThat(storyboardEpisodeMapper.selectOne(Wrappers.<StoryboardEpisode>lambdaQuery()
                    .eq(StoryboardEpisode::getId, f.episode()).last("FOR UPDATE NOWAIT")).getId()).isEqualTo(f.episode());
            return future;
        });
        assertThat(task.get(10, TimeUnit.SECONDS).getStatus()).isEqualTo("TIER_BLOCKED");
    }

    @Test
    void failedFirstInsertLeavesConcurrentReplayRetryableWithoutDispatch() throws Exception {
        var inserting = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var body = mapper.createObjectNode().put("businessIntentKey", "transient");
        Supplier<ObjectNode> request = () -> intents.execute(f.project(), "actor", "fusion_dialogue_tts_submit",
                "request", body, () -> {
                    throw new AssertionError("未成功占位不得派发");
                });
        var first = barrier.start(BusinessIntentMapper.class, "insert", () -> {
            inserting.countDown();
            reached(release);
            throw new IllegalStateException("首插中断");
        }, request);
        reached(inserting);
        var replay = new FutureTask<>(request::get);
        var waiter = Thread.startVirtualThread(replay);
        try {
            await().atMost(Duration.ofSeconds(5)).until(() -> waiter.getState() == Thread.State.TIMED_WAITING);
        } finally {
            release.countDown();
        }
        assertThatThrownBy(() -> first.get(10, TimeUnit.SECONDS)).hasRootCauseMessage("首插中断");
        assertThatThrownBy(() -> replay.get(10, TimeUnit.SECONDS)).cause().isInstanceOfSatisfying(
                SupervisionException.class, failure -> {
                    assertThat(failure.getCode()).isEqualTo(409);
                    assertThat(failure.getErrorCode()).isEqualTo("REQUEST_IN_PROGRESS");
                });
    }
}

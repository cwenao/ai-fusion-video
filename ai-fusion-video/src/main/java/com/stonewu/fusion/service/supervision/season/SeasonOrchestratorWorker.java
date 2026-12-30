package com.stonewu.fusion.service.supervision.season;

import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.mcp.McpProjectCredentials;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.project-mcp.enabled", havingValue = "true")
public class SeasonOrchestratorWorker {
    private final SeasonQueue queue;
    private final SeasonChunks chunks;
    private final McpProjectCredentials credentials;
    private final CanvasJson json;
    private final Semaphore slots = new Semaphore(10);
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final ScheduledExecutorService heartbeats = Executors.newScheduledThreadPool(2);

    @Scheduled(fixedDelayString = "${app.season.interval-ms:500}", initialDelayString = "${app.season.initial-ms:1000}")
    public void tick() {
        while (slots.tryAcquire()) {
            boolean started = false;
            try {
                var claim = queue.claim();
                if (claim == null) {
                    return;
                }
                executor.execute(() -> process(claim));
                started = true;
            } finally {
                if (!started) {
                    slots.release();
                }
            }
        }
    }

    private void authorize(SeasonQueue.Claim claim) {
        var principal = json.read(claim.batch().getIntentJson(), SeasonIntent.Context.class).principal();
        credentials.recheckPrincipal(principal.credentialId(), claim.batch().getProjectId(),
                new CanvasActor(principal.userId(), principal.teamId()), true);
    }

    private void process(SeasonQueue.Claim claim) {
        var active = new AtomicBoolean(true);
        var pulse = heartbeats.scheduleWithFixedDelay(() -> {
            try {
                authorize(claim);
                active.set(queue.renew(claim));
            } catch (RuntimeException e) {
                active.set(false);
                log.warn("节点 {} 续租中断，类型 {}", claim.node().getId(), e.getClass().getSimpleName());
            }
        }, 8, 8, TimeUnit.SECONDS);
        try {
            authorize(claim);
            var result = chunks.execute(claim, active::get);
            authorize(claim);
            if (active.get()) {
                queue.commit(claim, result);
            }
        } catch (RuntimeException e) {
            log.warn("节点 {} 未提交，类型 {}", claim.node().getId(), e.getClass().getSimpleName());
        } finally {
            pulse.cancel(false);
            slots.release();
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
        heartbeats.shutdownNow();
    }
}

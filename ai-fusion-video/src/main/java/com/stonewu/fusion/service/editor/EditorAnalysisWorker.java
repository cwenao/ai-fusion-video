package com.stonewu.fusion.service.editor;

import com.stonewu.fusion.entity.editor.EditorJob;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

@Component
@ConditionalOnProperty(name = "app.editor.pilot-projects")
@RequiredArgsConstructor
@Slf4j
public class EditorAnalysisWorker {
    private final EditorJobs jobs;
    private final ArtifactFiles files;
    private final MediaIndex index;
    private final AtomicBoolean busy = new AtomicBoolean();
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    @Scheduled(fixedDelay = 1500)
    public void dispatch() {
        if (executor.isShutdown() || !busy.compareAndSet(false, true)) {
            return;
        }
        executor.execute(() -> {
            try {
                var job = jobs.claim();
                if (job != null) {
                    run(job);
                }
            } catch (CancellationException cancelled) {
                log.debug("拉片任务取消或已由其他实例接管");
            } catch (RuntimeException error) {
                log.warn("拉片任务领取或结算失败", error);
            } finally {
                busy.set(false);
            }
        });
    }

    private void run(EditorJob job) {
        try {
            var actor = new CanvasActor(job.getActorId(), job.getTeamId());
            var result = index.analyze(jobs.renew(job), actor, () -> jobs.renew(job));
            files.publish(job.getProjectId(), result, digest -> {
                jobs.complete(job, digest, result.length);
                return null;
            });
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (IOException | RuntimeException error) {
            if (!Thread.currentThread().isInterrupted()) {
                log.warn("无法分析原片 [jobId={}, type={}]", job.getId(), error.getClass().getSimpleName());
                jobs.complete(job, null, 0);
            }
        }
    }

    @PreDestroy
    public void close() {
        executor.shutdownNow();
    }
}

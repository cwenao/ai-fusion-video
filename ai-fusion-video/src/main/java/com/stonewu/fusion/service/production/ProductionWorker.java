package com.stonewu.fusion.service.production;

import com.stonewu.fusion.entity.production.ProductionEntry;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.editor.MediaIndex;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.stonewu.fusion.service.production.ProductionQueue.scope;

@Component
@ConditionalOnProperty(name = "app.editor.pilot-projects")
@RequiredArgsConstructor
@Slf4j
public class ProductionWorker {
    private final ProductionQueue queue;
    private final ProductionTimelines timelines;
    private final PrevisMaterials materials;
    private final Artwork artwork;
    private final OfflineJobs offline;
    private final TakeRepairs repairs;
    private final RegionTracking tracking;
    private final H3References references;
    private final DeliveryRenderer renderer;
    private final MediaIndex index;
    private final CanvasJson json;
    private final AtomicBoolean busy = new AtomicBoolean();
    private final ExecutorService tasks = Executors.newVirtualThreadPerTaskExecutor();

    @Scheduled(fixedDelayString = "${app.production.poll-ms:1500}")
    public void dispatch() {
        if (tasks.isShutdown() || !busy.compareAndSet(false, true)) {
            return;
        }
        tasks.execute(() -> {
            try {
                var row = queue.claim();
                if (row != null) {
                    process(row);
                }
            } catch (CancellationException cancelled) {
                log.debug("制作作业已被取消或接管");
            } catch (RuntimeException error) {
                log.warn("制作作业领取或结算失败", error);
            } finally {
                busy.set(false);
            }
        });
    }

    public void process(ProductionEntry row) {
        Runnable active = () -> queue.renew(row);
        try {
            if (row.getKindCode().equals(H3References.KIND)) {
                references.render(row, active);
                return;
            }
            if (row.getKindCode().equals(RegionTracking.KIND)) {
                queue.tracked(row, tracking.render(row, active));
                return;
            }
            if (row.getKindCode().equals(OfflineJobs.KIND)) {
                offline.render(row, active);
                return;
            }
            if (Artwork.KINDS.contains(row.getKindCode())) {
                artwork.render(row, active);
                return;
            }
            if (row.getKindCode().equals(PrevisMaterials.KIND)) {
                materials.render(row, active);
                return;
            }
            if (row.getKindCode().equals("EXPORT")) {
                renderer.render(row, timelines.check(scope(row), row), active);
                return;
            }
            var repair = json.read(row.getBodyJson(), ProductionPlans.Take.class).repair();
            if (repair != null) {
                repairs.render(row, repair, active);
                return;
            }
            var source = queue.source(row);
            if (source == null) {
                return;
            }
            var bytes = index.analyze(source.editor(), scope(row).actor(), active);
            var measured = ProductionInbox.Measured.from(source,
                    json.read(new String(bytes, StandardCharsets.UTF_8), MediaIndex.Index.class));
            queue.finish(row, measured, source, "VIDEO");
        } catch (OfflineEngine.NoDetection missing) {
            queue.noDetection(row);
        } catch (ArtTexture.NoSoftEdge missing) {
            queue.noSoftEdge(row);
        } catch (CancellationException stopped) {
            throw stopped;
        } catch (RuntimeException | IOException error) {
            if (!Thread.currentThread().isInterrupted()) {
                log.warn("制作处理失败 [id={}]", row.getId(), error);
                queue.fail(row);
            }
        }
    }

    @PreDestroy
    public void stop() {
        tasks.shutdownNow();
    }
}

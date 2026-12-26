package com.stonewu.fusion.service.storyboard.retake;

import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.mapper.media.MediaJobMapper;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.media.job.MediaJob;
import com.stonewu.fusion.service.media.job.MediaJobOutputs;
import com.stonewu.fusion.service.media.job.MediaJobRepository;
import com.stonewu.fusion.service.media.model.MediaException;
import com.stonewu.fusion.service.media.model.MediaKind;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static com.stonewu.fusion.service.storyboard.retake.RetakeDraft.*;

@Component
@RequiredArgsConstructor
@Slf4j
public class RetakeProcessor {
    public static final String KIND = "SHOT_RETAKE";
    private final CanvasJson json;
    private final MediaJobRepository jobs;
    private final MediaJobMapper rows;
    private final RetakeMedia media;
    private final RetakeStore store;
    private final RetakeComposer composer;
    private final MediaJobOutputs outputs;
    private final PlatformTransactionManager transactions;

    // 试剪任务只能发布核验结果。分镜采用由单独的用户命令执行。
    public void run(MediaJob job, Path directory) {
        MediaIoBoundary.requireOutsideTransaction();
        var claim = job.claim();
        long start = System.nanoTime();
        try {
            if (job.cancelRequested()) {
                end(claim, "CANCELLED", "已取消试剪");
                return;
            }
            var scope = new Scope(job.projectId(), job.input().path("sceneId").longValue(), job.targetId(),
                    job.context().actor());
            store.requirePreviewTarget(scope, false);
            var input = json.read(job.input().get("cutList").toString(), CutList.class);
            media.requireEditableCandidates(scope, List.of(input.base()));
            media.requireEditableCandidates(scope, input.sources().values());
            Runnable active = () -> jobs.check(claim);
            Path base = copy(directory, "base", input.base(), scope, active);
            var unique = new HashMap<Source, Path>();
            unique.put(input.base(), base);
            var files = new HashMap<String, Path>();
            for (var entry : input.sources().entrySet()) {
                Source source = entry.getValue();
                if (!unique.containsKey(source)) {
                    unique.put(source, copy(directory, "take-" + unique.size(), source, scope, active));
                }
                files.put(entry.getKey(), unique.get(source));
            }
            var result = composer.compose(base, files, input.work(), input.cuts(), input.edits(), active);
            var verified = new Verified(store(scope, claim, "master", result.master(), MediaKind.VIDEO),
                    store(scope, claim, "preview", result.preview(), MediaKind.VIDEO),
                    store(scope, claim, "poster", result.poster(), MediaKind.IMAGE),
                    result.verifiedFrames(), result.audioPackets(), elapsed(job, start));
            media.requireMaster(verified.master());
            new TransactionTemplate(transactions).executeWithoutResult(status -> {
                store.requirePreviewTarget(scope, true);
                media.requireEditableCandidates(scope, unique.keySet());
                jobs.check(claim);
                unique.keySet().forEach(source -> media.check(scope, source, MediaKind.VIDEO, true));
                rows.checkpoint(json.write(verified), "核验通过", job.id());
                end(claim, "SUCCEEDED", null);
            });
        } catch (IOException | RuntimeException failure) {
            if (Thread.currentThread().isInterrupted()) {
                return;
            }
            new TransactionTemplate(transactions).executeWithoutResult(status -> {
                var current = jobs.observe(claim);
                var timing = json.object(Map.of("composeMillis", elapsed(job, start)));
                rows.checkpoint(json.write(timing), "试剪中", job.id());
                if (current.cancelRequested()) {
                    end(claim, "CANCELLED", "已取消试剪");
                } else if (!current.deadline().isAfter(jobs.now())) {
                    end(claim, "FAILED", "试剪已超时，请重新合成");
                } else if (failure instanceof MediaException error && "MEDIA_INGEST_IN_PROGRESS".equals(error.getErrorCode())) {
                    jobs.waitForProvider(claim, 10);
                } else {
                    log.warn("分镜试剪失败 {}", job.id(), failure);
                    end(claim, "FAILED", failure instanceof BusinessException ? failure.getMessage()
                            : "试剪未完成，请检查素材后重试");
                }
            });
        }
    }

    private long elapsed(MediaJob job, long start) {
        return job.checkpoint().path("composeMillis").longValue()
                + TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }

    private Path copy(Path directory, String name, Source source, Scope scope, Runnable active) throws IOException {
        media.check(scope, source, MediaKind.VIDEO, false);
        return media.copy(directory, name, source, scope.actor(), active);
    }

    private Source store(Scope scope, MediaJob.Claim claim, String slot, Path file, MediaKind kind) throws IOException {
        var existing = outputs.existing(claim, slot, kind);
        String ref = existing.isPresent() ? existing.get() : outputs.store(claim, slot, file,
                kind == MediaKind.VIDEO ? "video/mp4" : "image/png", kind);
        return media.require(scope, MediaReference.id(ref), kind, false);
    }

    private void end(MediaJob.Claim claim, String status, String message) {
        int changed = rows.terminal(status, "SUCCEEDED".equals(status) ? "核验通过" : "试剪已结束", message,
                claim.id(), claim.owner(), claim.epoch());
        if (changed != 1) {
            throw new BusinessException(409, "试剪已超时或由其他实例接管");
        }
    }
}

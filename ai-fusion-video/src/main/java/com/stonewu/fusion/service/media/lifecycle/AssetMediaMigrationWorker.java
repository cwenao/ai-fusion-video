package com.stonewu.fusion.service.media.lifecycle;

import com.stonewu.fusion.mapper.media.AssetMediaMapper;
import com.stonewu.fusion.service.media.AssetMediaMigration;
import com.stonewu.fusion.service.media.LegacyAssetMediaMigration;
import com.stonewu.fusion.service.media.ManagedStorageConfiguration;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** 按主键向前扫描，单个损坏的历史文件不阻塞其他资产。每轮结束后从头发现新增绑定和待重试项。 */
@Component
@RequiredArgsConstructor
@Slf4j
public class AssetMediaMigrationWorker {
    private static final int BATCH = 10;
    private final ManagedStorageConfiguration storage;
    private final AssetMediaMapper assets;
    private final AssetMediaMigration migration;
    private final LegacyAssetMediaMigration legacy;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final AtomicBoolean busy = new AtomicBoolean();
    private String afterMedia = "";
    private long afterAsset;

    @Scheduled(fixedDelayString = "${app.media.asset-migration.interval-ms:30000}", initialDelay = 10000)
    public void dispatch() {
        if (busy.compareAndSet(false, true)) {
            executor.execute(() -> {
                try {
                    runBatch();
                } catch (RuntimeException failure) {
                    log.warn("资产存储迁移扫描失败，将重试", failure);
                } finally {
                    busy.set(false);
                }
            });
        }
    }

    public void runBatch() {
        MediaIoBoundary.requireOutsideTransaction();
        if (!storage.assetStorageConfigured()) {
            return;
        }
        assets.abandonExpired();
        var media = assets.localMedia(afterMedia, BATCH);
        for (var id : media) {
            if (Thread.currentThread().isInterrupted()) {
                return;
            }
            try {
                migration.migrate(id);
            } catch (IOException | RuntimeException failure) {
                log.warn("资产媒体迁移待重试 [mediaId={}, failureType={}]", id, failure.getClass().getSimpleName());
            }
        }
        afterMedia = media.size() == BATCH ? media.getLast() : "";
        var records = assets.legacyAssets(afterAsset, BATCH);
        for (var record : records) {
            if (Thread.currentThread().isInterrupted()) {
                return;
            }
            try {
                legacy.migrate(record);
            } catch (IOException | RuntimeException failure) {
                log.warn("历史资产迁移待重试 [assetId={}, failureType={}]", record.id(), failure.getClass().getSimpleName());
            }
        }
        afterAsset = records.size() == BATCH ? records.getLast().id() : 0;
    }

    @PreDestroy
    public void close() {
        executor.shutdownNow();
    }
}

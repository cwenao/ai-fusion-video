package com.stonewu.fusion.service.media;

import com.stonewu.fusion.mapper.media.MediaBlobMapper;
import com.stonewu.fusion.repository.media.MediaResourceRepository;
import com.stonewu.fusion.service.media.lifecycle.MediaBlobLocks;
import com.stonewu.fusion.service.media.model.MediaException;
import com.stonewu.fusion.service.storage.StorageTypes;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class AssetMediaMigration {
    private final MediaResourceRepository resources;
    private final MediaBlobLocks locks;
    private final MediaBlobStore store;
    private final MediaBlobMapper blobs;
    private final MediaCryptor cryptor;
    private final AssetMediaRelocation relocation;

    private record Transfer(AssetMediaRelocation.Claim claim, long bytes) {
    }

    /** 后台任务和页面首次访问共用同一把源文件锁。锁续租成功后仍须复核接收代数。 */
    public void migrate(String id) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        var row = resources.get(id, false);
        String sourceId = row.blobId();
        if (StorageTypes.S3.equals(resources.blob(sourceId).backend())) {
            return;
        }
        String targetId = UUID.randomUUID().toString();
        try {
            var transfer = locks.exclusive(sourceId, MediaBlobLocks.Domain.MEDIA, state -> {
                if (!"READY".equals(state)) {
                    throw MediaException.unavailable("资产文件状态已变化，请刷新重试");
                }
                var claim = relocation.reserve(id, sourceId, targetId, cryptor.newKeyset());
                return new Transfer(claim, store.relocate(claim.source(), claim.target(), claim.facts()));
            });
            relocation.commit(transfer.claim(), transfer.bytes());
        } catch (IOException | RuntimeException failure) {
            try {
                blobs.orphanStaging(targetId);
            } catch (RuntimeException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }
}

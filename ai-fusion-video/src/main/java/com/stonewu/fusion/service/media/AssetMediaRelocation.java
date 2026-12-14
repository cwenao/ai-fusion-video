package com.stonewu.fusion.service.media;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.media.MediaBlobEntity;
import com.stonewu.fusion.entity.media.MediaResourceEntity;
import com.stonewu.fusion.mapper.media.AssetMediaMapper;
import com.stonewu.fusion.mapper.media.MediaBlobMapper;
import com.stonewu.fusion.mapper.media.MediaResourceMapper;
import com.stonewu.fusion.repository.media.MediaResourceRepository;
import com.stonewu.fusion.service.media.model.MediaBlob;
import com.stonewu.fusion.service.media.model.MediaException;
import com.stonewu.fusion.service.media.model.MediaFacts;
import com.stonewu.fusion.service.storage.StorageTypes;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 预留和切换分开提交。旧文件在整个传输期间保持 READY，媒体身份和业务版本不变。 */
@Component
@RequiredArgsConstructor
public class AssetMediaRelocation {
    private final MediaResourceRepository resources;
    private final MediaResourceMapper media;
    private final MediaBlobMapper blobs;
    private final AssetMediaMapper assets;
    private final ManagedStorageConfiguration storage;

    record Claim(String mediaId, int version, long epoch, MediaFacts facts, MediaBlob source, MediaBlob target) {
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Claim reserve(String id, String sourceId, String targetId, byte[] keyset) {
        var row = resources.get(id, true);
        if (!"READY".equals(row.resource().state()) || !sourceId.equals(row.blobId())
                || !assets.belongsToAsset(id)) {
            throw changed();
        }
        var source = resources.blob(sourceId);
        if (!StorageTypes.LOCAL.equals(source.backend())) {
            throw changed();
        }
        var config = storage.lockAssetStorage();
        long epoch = row.epoch() + 1;
        media.update(Wrappers.<MediaResourceEntity>lambdaUpdate().eq(MediaResourceEntity::getId, id)
                .set(MediaResourceEntity::getIngestEpoch, epoch));
        blobs.insert(MediaBlobEntity.builder().id(targetId).resourceId(id).ingestEpoch(epoch)
                .backend(StorageTypes.S3).storageConfigId(config.getId()).objectKey(targetId + ".afvblob")
                .keysetBytes(keyset).state("STAGING").build());
        return new Claim(id, row.resource().version(), epoch, row.resource().content(), source, resources.blob(targetId));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    @CacheEvict(value = "mediaResource", allEntries = true)
    public void commit(Claim claim, long storedBytes) {
        var row = resources.get(claim.mediaId(), true);
        String sourceId = claim.source().id();
        if (!"READY".equals(row.resource().state()) || row.resource().version() != claim.version()
                || !sourceId.equals(row.blobId()) || row.epoch() != claim.epoch()
                || !assets.belongsToAsset(claim.mediaId()) || blobs.lockReady(sourceId) == null
                || storage.lockAssetStorage().getId() != claim.target().storageConfigId()) {
            throw changed();
        }
        int written = blobs.update(Wrappers.<MediaBlobEntity>lambdaUpdate()
                .eq(MediaBlobEntity::getId, claim.target().id()).eq(MediaBlobEntity::getState, "STAGING")
                .set(MediaBlobEntity::getState, "READY").set(MediaBlobEntity::getStoredBytes, storedBytes));
        if (written != 1) {
            throw changed();
        }
        media.update(Wrappers.<MediaResourceEntity>lambdaUpdate().eq(MediaResourceEntity::getId, claim.mediaId())
                .set(MediaResourceEntity::getBlobId, claim.target().id()));
        if (!media.exists(Wrappers.<MediaResourceEntity>lambdaQuery().eq(MediaResourceEntity::getBlobId, sourceId)
                .in(MediaResourceEntity::getState, "READY", "STAGING"))) {
            blobs.orphan(sourceId);
        }
    }

    private MediaException changed() {
        return new MediaException(409, "ASSET_MEDIA_CHANGED", "资产媒体或存储配置已变化，请刷新重试");
    }
}

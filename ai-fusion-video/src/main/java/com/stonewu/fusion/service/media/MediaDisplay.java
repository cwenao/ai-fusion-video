package com.stonewu.fusion.service.media;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.stonewu.fusion.mapper.media.AssetMediaMapper;
import com.stonewu.fusion.repository.media.MediaResourceRepository;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.media.model.MediaException;
import com.stonewu.fusion.service.storage.StorageTypes;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Instant;

@Component
@RequiredArgsConstructor
public class MediaDisplay {
    private final MediaResourceRepository resources;
    private final MediaAccessPolicy access;
    private final AssetMediaMapper assets;
    private final AssetMediaMigration migration;
    private final ObjectStorageMediaPlayback playback;
    private final MediaAccessTickets tickets;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Display(ObjectStorageMediaPlayback.Grant object, String localUrl,
                          @JsonFormat(shape = JsonFormat.Shape.STRING) Instant expiresAt) {
        @Override
        public String toString() {
            return "MediaDisplay.Display";
        }
    }

    /** 已登录页面一次取得读取授权，不签发可用于转发对象内容的应用票据。 */
    public Display issue(String id, CanvasActor actor, boolean asset) {
        MediaIoBoundary.requireOutsideTransaction();
        var row = resources.get(id, false);
        access.ready(row.resource(), actor);
        if (!ObjectStorageMediaPlayback.isPlayable(row.resource())) {
            throw MediaException.invalid("此文件不支持媒体预览");
        }
        if (StorageTypes.LOCAL.equals(resources.blob(row.blobId()).backend())) {
            if (!assets.belongsToAsset(id)) {
                if (asset) {
                    throw MediaException.storageConfiguration("请先保存资产，再预览此素材");
                }
                var local = tickets.browser(id, actor, false);
                return new Display(null, local.url(), local.expiresAt());
            }
            try {
                migration.migrate(id);
            } catch (IOException failure) {
                throw MediaException.unavailable("资产文件暂时不可用，请稍后重试");
            }
            row = resources.get(id, false);
            access.ready(row.resource(), actor);
        }
        var grant = playback.issue(new MediaAccessTickets.Authorized(row.resource(), row.blobId(), actor,
                false, Instant.now().plus(MediaAccessTickets.BROWSER_LIFETIME)));
        var latest = resources.get(id, false);
        access.ready(latest.resource(), actor);
        if (latest.resource().version() != row.resource().version() || !latest.blobId().equals(row.blobId())) {
            throw new MediaException(409, "MEDIA_DISPLAY_CHANGED", "媒体已变化，请刷新后重试");
        }
        return new Display(grant, null, grant.expiresAt());
    }
}

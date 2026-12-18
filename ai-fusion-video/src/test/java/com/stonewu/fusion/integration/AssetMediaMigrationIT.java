package com.stonewu.fusion.integration;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.entity.storage.StorageConfig;
import com.stonewu.fusion.mapper.media.MediaBlobMapper;
import com.stonewu.fusion.service.generation.job.GenerationOutbox;
import com.stonewu.fusion.service.media.AssetMediaMigration;
import com.stonewu.fusion.service.media.ManagedStorageConfiguration;
import com.stonewu.fusion.service.media.MediaCopyService;
import com.stonewu.fusion.service.media.MediaCryptor;
import com.stonewu.fusion.service.media.MediaReference;
import com.stonewu.fusion.service.media.lifecycle.AssetMediaMigrationWorker;
import com.stonewu.fusion.service.media.model.MediaException;
import com.stonewu.fusion.service.media.preview.MediaPreviewData;
import com.stonewu.fusion.service.media.preview.MediaPreviewQueries;
import com.stonewu.fusion.service.media.preview.MediaPreviewService;
import com.stonewu.fusion.service.media.preview.MediaPreviewWorker;
import com.stonewu.fusion.service.resource.AssetResourceQueryService;
import com.stonewu.fusion.service.resource.ResourceCommandService;
import com.stonewu.fusion.service.resource.model.ResourceCreateCommand;
import com.stonewu.fusion.service.resource.model.ResourcePatchCommand;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.channels.Channels;
import java.nio.file.Files;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.stonewu.fusion.service.canvas.model.CanvasValueType.ASSET;
import static com.stonewu.fusion.service.canvas.model.CanvasValueType.ASSET_ITEM;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Testcontainers(disabledWithoutDocker = false)
class AssetMediaMigrationIT extends MediaResourceTestContext {
    // 已有预览与资产副本一起转存，未绑定资产的原件仍需独立可读，不能误标为孤儿。
    @Test
    void movingACopyAlsoMovesItsExistingPreviewWithoutOrphaningTheOriginal() throws Exception {
        context.registerBean(MediaCopyService.class);
        var original = upload(id(), png, "素材库原件.png", null, USER);
        var shared = repository.get(original.id(), false).blobId();
        var copy = context.getBean(TransactionTemplate.class).execute(status -> context.getBean(MediaCopyService.class)
                .copy(original.id(), original.version(), null, id(), OWNER));
        assertThat(repository.get(copy.id(), false).blobId()).isEqualTo(shared);
        context.getBean(MediaPreviewService.class).ensure(copy.id(), new MediaPreviewData.Request(null), OWNER);
        context.getBean(GenerationOutbox.class).dispatch();
        context.getBean(MediaPreviewWorker.class).runOne();
        var preview = context.getBean(MediaPreviewQueries.class).get(copy.id(), OWNER).previewId();
        assertThat(repository.blob(repository.get(preview, false).blobId()).backend()).isEqualTo("local");

        create(fields(MediaReference.of(copy.id())));
        context.getBean(AssetMediaMigrationWorker.class).runBatch();
        assertObject(copy.id());
        assertThat(repository.blob(repository.get(preview, false).blobId()).backend()).isEqualTo("s3");
        assertThat(repository.get(original.id(), false).blobId()).isEqualTo(shared);
        assertThat(context.getBean(MediaBlobMapper.class).selectById(shared).getState()).isEqualTo("READY");
        try (var input = Channels.newInputStream(blobs.open(repository.blob(shared)))) {
            assertThat(input.readAllBytes()).isEqualTo(png);
        }
    }

    // 不需要页面访问即可迁移。损坏的本地密文不可切换为残缺对象，也不应阻塞同批其他文件。
    @Test
    void batchKeepsDamagedOriginalAndMigratesOtherBindingsWithoutPageAccess() throws Exception {
        var first = upload(id(), png, "原件.png", null, USER);
        var second = upload(id(), png, "副图.png", null, USER);
        create(fields(MediaReference.of(first.id())));
        create(fields(MediaReference.of(second.id())));
        var bad = first.id().compareTo(second.id()) < 0 ? first : second;
        var good = bad == first ? second : first;
        var source = repository.blob(repository.get(bad.id(), false).blobId());
        var path = directory.resolve(".afv-managed").resolve(source.objectKey());
        byte[] original = Files.readAllBytes(path);
        try {
            Files.write(path, new byte[]{1, 2});
            context.getBean(AssetMediaMigrationWorker.class).runBatch();
            assertThat(repository.get(bad.id(), false).blobId()).isEqualTo(source.id());
            assertThat(context.getBean(MediaBlobMapper.class).selectById(source.id()).getState()).isEqualTo("READY");
            assertObject(good.id());
        } finally {
            Files.write(path, original);
        }
        context.getBean(AssetMediaMigration.class).migrate(bad.id());
        assertObject(bad.id());
    }

    // 仅扩展字段含本地地址时也要被扫描，且不能改写其他字段。
    @Test
    void batchFindsLegacyMediaWhenOnlyAnItemPropertyIsLocal() throws Exception {
        String path = id() + ".png";
        Files.write(directory.resolve(path), png);
        String cover = "https://cdn.example.org/cover.png";
        var fields = fields(cover);
        fields.putObject("initialItem").put("imageUrl", cover)
                .putObject("properties").put("thumbnailUrl", "/media/" + path);
        long asset = create(fields);
        context.getBean(AssetMediaMigrationWorker.class).runBatch();
        var item = tree(asset).at("/items/0");
        assertThat(item.path("imageUrl").asText()).isEqualTo(cover);
        assertObject(MediaReference.id(item.at("/properties/thumbnailUrl").asText()));
    }

    // 迁移应覆盖子资产、预览和扩展字段，且不把用户单独设置的主封面改回首张子图。
    @Test
    void batchConvertsLegacyFieldsAndRetainsManualCoverAcrossRetries() throws Exception {
        String path = id() + ".png";
        Files.write(directory.resolve(path), png);
        String local = "/media/" + path;
        var fields = fields(local);
        fields.putObject("initialItem").put("imageUrl", local).put("thumbnailUrl", local)
                .putObject("properties").put("sourceGenerationMode", "image").put("sourceMediaUrl", local)
                .put("appearance", "保留造型");
        long asset = create(fields);
        String selected = "https://cdn.example.org/cover.png";
        commands().patch(new ResourcePatchCommand(id(), ASSET, asset, 0,
                mapper.createObjectNode().put("coverUrl", selected)), USER);

        var worker = context.getBean(AssetMediaMigrationWorker.class);
        worker.runBatch();
        var tree = tree(asset);
        assertThat(tree.path("coverUrl").textValue()).isEqualTo(selected);
        var item = tree.at("/items/0");
        String image = item.path("imageUrl").textValue();
        assertThat(image).startsWith("media://");
        assertThat(item.path("thumbnailUrl").textValue()).isEqualTo(image);
        assertThat(item.at("/properties/sourceMediaUrl").textValue()).isEqualTo(image);
        assertThat(item.at("/properties/appearance").textValue()).isEqualTo("保留造型");
        assertObject(MediaReference.id(image));
        assertThat(Files.readAllBytes(directory.resolve(path))).isEqualTo(png);
        worker.runBatch();
        assertThat(tree(asset)).isEqualTo(tree);
    }

    // 即使其他文件默认使用磁盘，资产上传仍使用唯一对象存储。无可用对象存储时不得静默落盘。
    @Test
    void assetUploadNeedsAnUnambiguousStoreWithoutChangingOtherUploads() throws Exception {
        var file = new MockMultipartFile("file", "封面.png", "image/png", png);
        var result = http.perform(multipart("/api/media-resources/upload").file(file)
                        .param("requestId", id()).param("projectId", "71").param("assetImage", "true"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.projectId").value(71))
                .andReturn().getResponse().getContentAsString();
        assertObject(mapper.readTree(result).at("/data/id").asText());
        var other = upload(id(), png, "素材.png", null, USER);
        assertThat(repository.blob(repository.get(other.id(), false).blobId()).backend()).isEqualTo("local");
        create(fields(MediaReference.of(other.id())));
        storageMapper.update(Wrappers.<StorageConfig>lambdaUpdate().eq(StorageConfig::getId, 72L)
                .set(StorageConfig::getStatus, 0));
        assertThatThrownBy(() -> intake.uploadAssetImage(new ByteArrayInputStream(png), "封面.png",
                "image/png", id(), null, USER)).isInstanceOf(MediaException.class).hasMessageContaining("对象存储");
        var worker = context.getBean(AssetMediaMigrationWorker.class);
        worker.runBatch();
        assertThat(repository.blob(repository.get(other.id(), false).blobId()).backend()).isEqualTo("local");
        storageMapper.update(Wrappers.<StorageConfig>lambdaUpdate().eq(StorageConfig::getId, 72L)
                .set(StorageConfig::getStatus, 1));
        worker.runBatch();
        assertObject(other.id());
    }

    // 多个桶都可用时，必须等到指定默认桶再写入，不能取主键最小的桶。
    @Test
    void multipleStoresNeedAnExplicitDefaultForAdmissionAndMigration() {
        var storage = context.getBean(ManagedStorageConfiguration.class);
        context.getBean(TransactionTemplate.class).executeWithoutResult(status -> {
            status.setRollbackOnly();
            var another = storageMapper.selectById(72L);
            another.setId(null);
            another.setName("第二个存储");
            another.setBucketName("second-bucket");
            storageMapper.insert(another);
            assertThat(storage.assetStorageConfigured()).isFalse();
            assertThatThrownBy(storage::requireAssetStorage).isInstanceOf(MediaException.class);
            storageMapper.update(Wrappers.<StorageConfig>lambdaUpdate().eq(StorageConfig::getId, 71L)
                    .set(StorageConfig::getIsDefault, false));
            storageMapper.update(Wrappers.<StorageConfig>lambdaUpdate().eq(StorageConfig::getId, another.getId())
                    .set(StorageConfig::getIsDefault, true));
            assertThat(storage.lockAssetStorage().getBucketName()).isEqualTo("second-bucket");
        });
    }

    // 未授权请求不能触发存储变动。首次授权展示直接返回签名，重复请求沿用同一密文对象。
    @Test
    void displayMigratesOnlyAuthorizedAssetsAndNeverReturnsAProxyLink() throws Exception {
        var image = upload(id(), png, "封面.png", null, USER);
        long asset = create(fields(MediaReference.of(image.id())));
        var original = repository.get(image.id(), false);
        String endpoint = "/api/media-resources/" + image.id() + "/display";
        when(actors.current()).thenReturn(OTHER);
        http.perform(post(endpoint).param("asset", "true")).andExpect(status().isForbidden());
        assertThat(repository.get(image.id(), false).blobId()).isEqualTo(original.blobId());

        storageMapper.update(Wrappers.<StorageConfig>lambdaUpdate().eq(StorageConfig::getId, 72L)
                .set(StorageConfig::getOptions, "{\"browserEndpoint\":\"https://objects.example.org\"}"));
        when(actors.current()).thenReturn(OWNER);
        var response = http.perform(post(endpoint).param("asset", "true")).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.object.expiresAt").isString())
                .andExpect(jsonPath("$.data.expiresAt").isString())
                .andExpect(jsonPath("$.data.localUrl").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        assertThat(response).doesNotContain("/api/media-content/", "keyset", "playbackUrl");
        assertThat(mapper.readTree(response).at("/data/object/url").textValue())
                .startsWith("https://objects.example.org/").contains("X-Amz-Signature=");
        var migrated = repository.get(image.id(), false);
        assertThat(migrated.resource().version()).isEqualTo(original.resource().version());
        assertThat(tree(asset).path("coverUrl").asText()).isEqualTo(MediaReference.of(image.id()));
        assertObject(image.id());
        assertThat(context.getBean(MediaBlobMapper.class).selectById(original.blobId()).getState()).isEqualTo("ORPHAN");
        http.perform(post(endpoint)).andExpect(status().isOk());
        assertThat(repository.get(image.id(), false).blobId()).isEqualTo(migrated.blobId());
    }

    // 慢传输不持有数据库事务或行锁。写入期间撤销唯一绑定后，迟到的结果不能替换原件。
    @Test
    void staleWriterCannotPublishAfterUnbindingAndDoesNotBlockCommands() throws Exception {
        var image = upload(id(), png, "封面.png", null, USER);
        long asset = create(fields(MediaReference.of(image.id())));
        var old = repository.get(image.id(), false);
        var migration = context.getBean(AssetMediaMigration.class);
        var tx = context.getBean(TransactionTemplate.class);
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            try {
                migration.migrate(image.id());
            } catch (IOException error) {
                throw new AssertionError(error);
            }
        })).isInstanceOf(IllegalTransactionStateException.class);

        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        doAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isSynchronizationActive()).isFalse();
            started.countDown();
            assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
            return call.callRealMethod();
        }).when(context.getBean(MediaCryptor.class)).decrypt(any(), any(), anyString());
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var transfer = pool.submit(() -> {
                migration.migrate(image.id());
                return null;
            });
            try {
                assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(() -> migration.migrate(image.id())).isInstanceOf(IOException.class);
                pool.submit(() -> commands().patch(new ResourcePatchCommand(id(), ASSET, asset, 0,
                        mapper.createObjectNode().put("coverUrl", "https://cdn.example.org/new.png")), USER))
                        .get(5, TimeUnit.SECONDS);
                var item = tree(asset).at("/items/0");
                commands().patch(new ResourcePatchCommand(id(), ASSET_ITEM,
                        item.path("id").longValue(), 0, mapper.createObjectNode().putNull("imageUrl"), 1), USER);
            } finally {
                release.countDown();
            }
            assertThatThrownBy(() -> transfer.get(10, TimeUnit.SECONDS)).hasCauseInstanceOf(MediaException.class);
        }
        assertThat(repository.get(image.id(), false).blobId()).isEqualTo(old.blobId());
        assertThat(repository.blob(old.blobId()).backend()).isEqualTo("local");
    }

    private void assertObject(String id) throws IOException {
        var blob = repository.blob(repository.get(id, false).blobId());
        assertThat(blob.backend()).isEqualTo("s3");
        try (var input = Channels.newInputStream(blobs.open(blob))) {
            assertThat(input.readAllBytes()).isEqualTo(png);
        }
    }

    private ObjectNode fields(String cover) {
        return mapper.createObjectNode().put("type", "character").put("name", id()).put("coverUrl", cover);
    }

    private long create(ObjectNode fields) {
        return commands().execute(new ResourceCreateCommand(id(), ASSET, null, fields), USER)
                .result().path("id").longValue();
    }

    private ObjectNode tree(long id) {
        return context.getBean(AssetResourceQueryService.class).tree(id, OWNER);
    }

    private ResourceCommandService commands() {
        return context.getBean(ResourceCommandService.class);
    }
}

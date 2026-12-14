package com.stonewu.fusion.service.media;

import com.stonewu.fusion.entity.storage.StorageConfig;
import com.stonewu.fusion.mapper.storage.StorageConfigMapper;
import com.stonewu.fusion.service.media.lifecycle.MediaBlobLocks;
import com.stonewu.fusion.service.media.lifecycle.MediaBlobLocks.Domain;
import com.stonewu.fusion.service.media.model.MediaBlob;
import com.stonewu.fusion.service.media.model.MediaException;
import com.stonewu.fusion.service.media.model.MediaFacts;
import com.stonewu.fusion.service.storage.ObjectStorageClients;
import com.stonewu.fusion.service.storage.ObjectStorageConfigResolver;
import com.stonewu.fusion.service.storage.StorageTypes;
import com.stonewu.fusion.service.storage.BuiltInLocalStorage;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.channels.Channels;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Objects;
import java.util.function.BooleanSupplier;

@Component
@RequiredArgsConstructor
public class MediaBlobStore {
    private final StorageConfigMapper configurations;
    private final ObjectStorageConfigResolver objectConfig;
    private final ObjectStorageClients objectClients;
    private final MediaCryptor cryptor;
    private final MediaBlobLocks locks;
    private final BuiltInLocalStorage builtIn;

    public long write(MediaBlob blob, Path plaintext) throws IOException {
        return write(blob, plaintext, Domain.MEDIA);
    }

    public long writeDelivery(MediaBlob blob, Path plaintext) throws IOException {
        return write(blob, plaintext, Domain.DELIVERY);
    }

    private long write(MediaBlob blob, Path plaintext, Domain domain) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        StorageConfig config = configuration(blob);
        return locks.exclusive(blob.id(), domain, state -> {
            if (!"STAGING".equals(state)) {
                throw new IOException("媒体写入代数已结束，不能重新写入旧对象");
            }
            return writeLocked(blob, plaintext, config);
        });
    }

    private long writeLocked(MediaBlob blob, Path plaintext, StorageConfig config) throws IOException {
        if ("local".equals(blob.backend())) {
            Path target = localPath(config, blob.objectKey(), true);
            try (var stream = Files.newOutputStream(target, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                cryptor.encrypt(plaintext, stream, blob.keyset(), blob.resourceId());
            }
            return Files.size(target);
        }
        return upload(blob, config, stream -> cryptor.encrypt(plaintext, stream, blob.keyset(), blob.resourceId()));
    }

    /** 以新资源自己的身份加密，避免共享原件的副本依赖来源资源的密钥上下文。 */
    long relocate(MediaBlob source, MediaBlob target, MediaFacts facts) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        StorageConfig config = configuration(target);
        return locks.exclusive(target.id(), Domain.MEDIA, state -> {
            if (!"STAGING".equals(state)) {
                throw new IOException("资产迁移已失效");
            }
            long bytes = upload(target, config, stream -> {
                try (var plaintext = open(source)) {
                    cryptor.encrypt(Channels.newInputStream(plaintext), stream, target.keyset(), target.resourceId());
                }
            });
            verify(target, bytes, facts);
            return bytes;
        });
    }

    void verify(MediaBlob target, long bytes, MediaFacts facts) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        var uploaded = new MediaBlob(target.id(), target.resourceId(), target.storageConfigId(), target.backend(),
                target.objectKey(), target.keyset(), bytes);
        try (var content = open(uploaded)) {
            if (content.size() != facts.byteSize()
                    || !MediaProbe.digest(Channels.newInputStream(content)).equals(facts.contentHash())) {
                throw new IOException("资产对象存储内容校验失败");
            }
        }
    }

    @FunctionalInterface
    private interface Encryption {
        void write(OutputStream stream) throws IOException;
    }

    private long upload(MediaBlob blob, StorageConfig config, Encryption encryption) throws IOException {
        Path encrypted = Files.createTempFile("afv-ciphertext-", ".blob");
        try {
            try (var stream = Files.newOutputStream(encrypted)) {
                encryption.write(stream);
            }
            var resolved = objectConfig.resolve(config);
            long bytes = Files.size(encrypted);
            try {
                objectClients.forManagedMedia(resolved).putFile(
                        objectKey(config, blob.objectKey()), "application/octet-stream", encrypted);
            } catch (RuntimeException failure) {
                throw new IOException("媒体对象存储写入失败", failure);
            }
            return bytes;
        } finally {
            Files.deleteIfExists(encrypted);
        }
    }

    /**
     * 只由孤儿回收任务调用；对象锁内用短事务复核保留关系及租约，再在事务外删除。
     */
    public boolean purge(MediaBlob blob, BooleanSupplier allowed) throws IOException {
        return purge(blob, Domain.MEDIA, allowed);
    }

    public boolean purgeDelivery(MediaBlob blob, BooleanSupplier allowed) throws IOException {
        return purge(blob, Domain.DELIVERY, allowed);
    }

    private boolean purge(MediaBlob blob, Domain domain, BooleanSupplier allowed) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        StorageConfig config = configuration(blob);
        return locks.purge(blob.id(), domain, allowed, state -> {
            if ("local".equals(blob.backend())) {
                validateKey(blob.objectKey());
                if (config.getBasePath() == null || config.getBasePath().isBlank()) {
                    throw new IOException("本地存储根目录不可用");
                }
                Path base = Path.of(config.getBasePath()).toAbsolutePath().normalize();
                base.toRealPath();
                if (!Files.notExists(base.resolve(".afv-managed"), LinkOption.NOFOLLOW_LINKS)) {
                    Files.deleteIfExists(localPath(config, blob.objectKey(), false));
                }
            } else {
                var resolved = objectConfig.resolve(config);
                try {
                    objectClients.forManagedMedia(resolved).delete(objectKey(config, blob.objectKey()));
                } catch (RuntimeException failure) {
                    throw new IOException("媒体对象存储清理失败", failure);
                }
            }
            return true;
        });
    }

    public SeekableByteChannel open(MediaBlob blob) throws IOException {
        if (blob.storedBytes() == null) {
            throw new IOException("媒体对象尚未写入完成");
        }
        StorageConfig config = configuration(blob);
        SeekableByteChannel ciphertext;
        if ("local".equals(blob.backend())) {
            Path path = localPath(config, blob.objectKey(), false);
            ciphertext = Files.newByteChannel(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
            if (ciphertext.size() != blob.storedBytes()) {
                ciphertext.close();
                throw new IOException("媒体对象长度不符");
            }
        } else {
            var resolved = objectConfig.resolve(config);
            ciphertext = new ObjectStorageReadChannel(objectClients.forManagedMedia(resolved),
                    objectKey(config, blob.objectKey()), blob.storedBytes());
        }
        try {
            return cryptor.decrypt(ciphertext, blob.keyset(), blob.resourceId());
        } catch (IOException | RuntimeException failure) {
            ciphertext.close();
            throw failure;
        }
    }

    StorageConfig configuration(MediaBlob blob) {
        // 密钥与配置不能从可回填旧值的内容缓存中取得。
        StorageConfig config = blob.storageConfigId() == BuiltInLocalStorage.CONFIG_ID
                ? builtIn.configuration() : configurations.selectById(blob.storageConfigId());
        if (config == null || !Objects.equals(config.getStatus(), 1)
                || !blob.backend().equals(StorageTypes.normalizeType(config.getType()))) {
            throw MediaException.storageConfiguration("媒体使用的存储配置不可用，请检查存储设置");
        }
        return config;
    }

    private Path localPath(StorageConfig config, String key, boolean create) throws IOException {
        validateKey(key);
        if (config.getBasePath() == null || config.getBasePath().isBlank()) {
            throw MediaException.storageConfiguration("请填写本地媒体存储的根目录");
        }
        Path base = Path.of(config.getBasePath()).toAbsolutePath().normalize();
        if (create) {
            Files.createDirectories(base);
        }
        Path realBase = base.toRealPath();
        Path folder = base.resolve(".afv-managed");
        if (create) {
            Files.createDirectories(folder);
        }
        if (Files.isSymbolicLink(folder) || !folder.toRealPath().startsWith(realBase)) {
            throw new IOException("媒体存储目录不允许链接到根目录之外");
        }
        Path target = folder.resolve(key);
        if (Files.isSymbolicLink(target)) {
            throw new IOException("媒体对象不允许使用符号链接");
        }
        return target;
    }

    String objectKey(StorageConfig config, String key) {
        validateKey(key);
        String base = config.getBasePath();
        if (base == null || base.isBlank()) {
            return ".afv-managed/" + key;
        }
        String prefix = base.replaceAll("^/+|/+$", "");
        if (prefix.contains("..") || prefix.contains("\\") || prefix.contains("\n") || prefix.contains("\r")) {
            throw MediaException.unavailable("媒体对象前缀无效");
        }
        return prefix + "/.afv-managed/" + key;
    }

    private void validateKey(String key) {
        if (!key.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.afvblob")) {
            throw new IllegalStateException("托管媒体定位数据无效");
        }
    }
}

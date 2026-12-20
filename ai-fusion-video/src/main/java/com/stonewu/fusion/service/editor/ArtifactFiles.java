package com.stonewu.fusion.service.editor;

import com.stonewu.fusion.mapper.editor.EditorArtifactMapper;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.storage.LegacyMediaRoot;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.stream.Stream;

import static com.stonewu.fusion.service.editor.EditorProtocol.*;

@Component
public class ArtifactFiles {
    private static final ReentrantLock[] LOCKS = Stream.generate(ReentrantLock::new).limit(256).toArray(ReentrantLock[]::new);
    private final EditorArtifactMapper artifacts;
    private final Path root;
    private final long reserve;

    public ArtifactFiles(EditorArtifactMapper artifacts, @Value("${app.editor.storage:./data/editor-private}") Path root,
                         @Value("${app.editor.reserve-bytes:268435456}") long reserve, LegacyMediaRoot publicMedia)
            throws IOException {
        // /media/** 在启动时映射到实际的默认本地存储。工程目录即便尚未创建，也要核对已有祖先的符号链接。
        var directory = root.toAbsolutePath().normalize();
        var published = publicMedia.path();
        var target = root.toFile().getCanonicalFile().toPath();
        var mapped = published.toFile().getCanonicalFile().toPath();
        if (directory.startsWith(published) || published.startsWith(directory)
                || target.startsWith(mapped) || mapped.startsWith(target)) {
            throw new IllegalArgumentException("编辑器私有目录与公开媒体目录重叠，请分别配置独立目录");
        }
        this.artifacts = artifacts;
        this.root = target;
        if (reserve < 0) {
            throw new IllegalArgumentException("工程磁盘保留空间不能为负数");
        }
        this.reserve = reserve;
    }

    private Path directory(long project, String sha) {
        return root.resolve(Long.toString(project)).resolve(sha.substring(0, 2));
    }

    byte[] read(long project, String sha) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        byte[] bytes = Files.readAllBytes(directory(project, sha).resolve(sha));
        if (!ArtifactStore.digest(bytes).equals(sha)) {
            throw conflict("工程文件已损坏，请联系管理员");
        }
        return bytes;
    }

    // 锁仅覆盖同一摘要前缀的原子发布和元数据登记，文件写入和移动均在数据库事务外。
    private <T> T locked(Path dir, Operation<T> operation) throws IOException {
        var local = LOCKS[Integer.parseInt(dir.getFileName().toString(), 16)];
        local.lock();
        try (var channel = FileChannel.open(dir.resolve(".publish"), StandardOpenOption.WRITE,
                StandardOpenOption.CREATE, LinkOption.NOFOLLOW_LINKS);
             var lock = channel.lock()) {
            return operation.run();
        } finally {
            local.unlock();
        }
    }

    @FunctionalInterface
    private interface Operation<T> {
        T run() throws IOException;
    }

    public <T> T publish(long project, byte[] bytes, Function<String, T> commit) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        var sha = ArtifactStore.digest(bytes);
        var dir = directory(project, sha);
        Files.createDirectories(dir);
        if (Files.getFileStore(dir).getUsableSpace() - bytes.length < reserve) {
            throw conflict("工程磁盘可用空间不足，请联系管理员");
        }
        var temp = Files.createTempFile(dir, "upload-", ".tmp");
        try {
            Files.write(temp, bytes);
            return locked(dir, () -> {
                Files.move(temp, dir.resolve(sha), StandardCopyOption.ATOMIC_MOVE);
                return commit.apply(sha);
            });
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    public int collect(long project, Instant cutoff) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        var base = root.resolve(Long.toString(project));
        if (Files.notExists(base, LinkOption.NOFOLLOW_LINKS)) {
            return 0;
        }
        if (!Files.isDirectory(base, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("工程目录不可用");
        }
        int total = 0;
        try (var folders = Files.newDirectoryStream(base, "[0-9a-f][0-9a-f]")) {
            for (var dir : folders) {
                if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
                    continue;
                }
                var batch = new ArrayList<String>();
                try (var paths = Files.newDirectoryStream(dir)) {
                    for (var path : paths) {
                        String name = path.getFileName().toString();
                        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || !old(path, cutoff)) {
                            continue;
                        }
                        if (name.matches("upload-[0-9]+\\.tmp")) {
                            if (Files.deleteIfExists(path)) {
                                total++;
                            }
                        } else if (name.matches(SHA) && name.startsWith(dir.getFileName().toString())) {
                            batch.add(name);
                            if (batch.size() == 128) {
                                total += purge(project, dir, batch, cutoff);
                                batch.clear();
                            }
                        }
                    }
                }
                if (!batch.isEmpty()) {
                    total += purge(project, dir, batch, cutoff);
                }
            }
        }
        return total;
    }

    private boolean old(Path path, Instant cutoff) throws IOException {
        try {
            return Files.getLastModifiedTime(path, LinkOption.NOFOLLOW_LINKS).toInstant().isBefore(cutoff);
        } catch (NoSuchFileException removedByPeer) {
            return false;
        }
    }

    private int purge(long project, Path dir, List<String> batch, Instant cutoff) throws IOException {
        return locked(dir, () -> {
            var keep = artifacts.retained(project, batch);
            int count = 0;
            for (String sha : batch) {
                var path = dir.resolve(sha);
                if (!keep.contains(sha) && old(path, cutoff) && Files.deleteIfExists(path)) {
                    count++;
                }
            }
            return count;
        });
    }
}

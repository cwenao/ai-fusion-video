package com.stonewu.fusion.service.mcp;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.entity.supervision.kernel.McpMediaChunk;
import com.stonewu.fusion.entity.supervision.kernel.McpMediaTransfer;
import com.stonewu.fusion.mapper.supervision.kernel.McpMediaChunkMapper;
import com.stonewu.fusion.mapper.supervision.kernel.McpMediaTransferMapper;
import com.stonewu.fusion.repository.media.MediaResourceRepository;
import com.stonewu.fusion.service.mcp.McpProjectCredentials.ProjectGrant;
import com.stonewu.fusion.service.media.MediaBlobStore;
import com.stonewu.fusion.service.media.MediaIoBoundary;

import lombok.RequiredArgsConstructor;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.project-mcp.enabled", havingValue = "true")
class McpMediaTransferService {
    static final int BLOCK = 192 * 1024;
    static final int LIMIT = 95 * 1024 * 1024;
    static final String TEMPLATE = "fusion://projects/{projectId}/media/{mediaResourceId}/chunks/{chunkIndex}";
    private final McpMediaTransferMapper sessions;
    private final McpMediaChunkMapper chunks;
    private final McpProjectMedia media;
    private final McpProjectCredentials credentials;
    private final MediaResourceRepository resources;
    private final MediaBlobStore blobs;

    @Scheduled(fixedDelay = 60000)
    public void clean() {
        sessions.delete(Wrappers.<McpMediaTransfer>lambdaQuery()
                .le(McpMediaTransfer::getExpiresAt, LocalDateTime.now()).last("LIMIT 32"));
    }

    private void verify(ProjectGrant grant, boolean write) {
        credentials.recheckPrincipal(grant.credentialId(), grant.projectId(), grant.actor(), write);
    }

    private McpMediaTransfer session(ProjectGrant grant, String id) {
        var row = sessions.selectOne(Wrappers.<McpMediaTransfer>lambdaQuery()
                .eq(McpMediaTransfer::getProjectId, grant.projectId())
                .eq(McpMediaTransfer::getPrincipalKey, grant.principal().key())
                .eq(McpMediaTransfer::getTransferId, id).gt(McpMediaTransfer::getExpiresAt, LocalDateTime.now()));
        if (row == null) {
            throw McpProjectFailure.denied();
        }
        return row;
    }

    private static String required(ObjectNode args, String key) {
        if (!args.hasNonNull(key) || args.get(key).asText().isBlank()) {
            throw McpProjectFailure.invalid(key, "请补充传输参数");
        }
        return args.get(key).asText();
    }

    ObjectNode upload(ProjectGrant grant, ObjectNode args) {
        MediaIoBoundary.requireOutsideTransaction();
        verify(grant, true);
        if ("UPLOAD_INIT".equals(args.path("action").asText())) {
            return init(grant, args);
        }
        var row = session(grant, required(args, "transferId"));
        if ("UPLOAD_CHUNK".equals(args.path("action").asText())) {
            int index = args.path("chunkIndex").asInt(-1);
            int size = length(row.getTotalBytes(), index);
            byte[] bytes;
            try {
                bytes = Base64.getDecoder().decode(required(args, "data"));
            } catch (IllegalArgumentException invalid) {
                throw McpProjectFailure.invalid("data", "请使用 Base64 分块");
            }
            if (size != bytes.length || row.getMediaResourceId() != null) {
                throw McpProjectFailure.invalid("chunkIndex", "请核对分块长度和上传状态");
            }
            var chunk = new McpMediaChunk();
            chunk.setTransferId(row.getTransferId());
            chunk.setChunkIndex(index);
            chunk.setPayload(bytes);
            try {
                chunks.insert(chunk);
            } catch (DuplicateKeyException duplicate) {
                if (!Arrays.equals(bytes, block(row, index))) {
                    throw McpProjectFailure.invalid("data", "分块内容已变化，请重新初始化");
                }
            }
            return args.objectNode().put("transferId", row.getTransferId()).put("chunkIndex", index);
        }
        if (row.getMediaResourceId() != null) {
            return media.get(grant, row.getMediaResourceId());
        }
        try {
            return complete(grant, row);
        } catch (IOException error) {
            throw unavailable();
        }
    }

    private ObjectNode init(ProjectGrant grant, ObjectNode args) {
        var row = new McpMediaTransfer();
        row.setProjectId(grant.projectId());
        row.setPrincipalKey(grant.principal().key());
        row.setTransferId(UUID.randomUUID().toString());
        row.setRequestId(required(args, "requestId"));
        row.setFileName(required(args, "fileName"));
        row.setMimeType(required(args, "mimeType"));
        row.setTotalBytes(Long.valueOf(required(args, "totalBytes")));
        row.setSha256(required(args, "sha256"));
        row.setExpiresAt(LocalDateTime.now().plusHours(1));
        try {
            sessions.insert(row);
        } catch (DuplicateKeyException duplicate) {
            var previous = sessions.selectOne(Wrappers.<McpMediaTransfer>lambdaQuery()
                    .eq(McpMediaTransfer::getProjectId, grant.projectId())
                    .eq(McpMediaTransfer::getPrincipalKey, row.getPrincipalKey())
                    .eq(McpMediaTransfer::getRequestId, row.getRequestId()));
            if (previous == null || !previous.getExpiresAt().isAfter(LocalDateTime.now())
                    || !previous.getSha256().equals(row.getSha256()) || !previous.getTotalBytes().equals(row.getTotalBytes())
                    || !previous.getMimeType().equals(row.getMimeType()) || !previous.getFileName().equals(row.getFileName())) {
                throw McpProjectFailure.invalid("requestId", "请使用新的上传请求编号");
            }
            row = previous;
        }
        return args.objectNode().put("transferId", row.getTransferId()).put("chunkSize", BLOCK)
                .put("chunkCount", Math.ceilDiv(row.getTotalBytes(), BLOCK)).put("expiresAt", row.getExpiresAt().toString());
    }

    private byte[] block(McpMediaTransfer row, int index) {
        var chunk = chunks.selectOne(Wrappers.<McpMediaChunk>lambdaQuery()
                .eq(McpMediaChunk::getTransferId, row.getTransferId()).eq(McpMediaChunk::getChunkIndex, index));
        if (chunk == null) {
            throw McpProjectFailure.invalid("chunkIndex", "请先上传第 " + index + " 块");
        }
        return chunk.getPayload();
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    private ObjectNode complete(ProjectGrant grant, McpMediaTransfer row) throws IOException {
        var file = Files.createTempFile("fusion-upload-", ".part");
        try {
            var sha = digest();
            try (var stream = new DigestOutputStream(Files.newOutputStream(file), sha)) {
                for (int index = 0; index < Math.ceilDiv(row.getTotalBytes(), BLOCK); index++) {
                    stream.write(block(row, index));
                }
            }
            if (Files.size(file) != row.getTotalBytes() || !row.getSha256().equals(HexFormat.of().formatHex(sha.digest()))) {
                throw McpProjectFailure.invalid("sha256", "原件长度或摘要不符，请重新上传");
            }
            verify(grant, true);
            session(grant, row.getTransferId());
            ObjectNode result;
            try (var stream = Files.newInputStream(file)) {
                result = media.register(grant, stream, row.getFileName(), row.getMimeType(), row.getTransferId());
            }
            verify(grant, true);
            String id = result.required("mediaResourceId").asText();
            if (!row.getSha256().equals(result.path("sha256").asText())) {
                throw unavailable();
            }
            int written = sessions.update(Wrappers.<McpMediaTransfer>lambdaUpdate()
                    .eq(McpMediaTransfer::getId, row.getId()).eq(McpMediaTransfer::getSha256, row.getSha256())
                    .gt(McpMediaTransfer::getExpiresAt, LocalDateTime.now()).isNull(McpMediaTransfer::getMediaResourceId)
                    .set(McpMediaTransfer::getMediaResourceId, id));
            if (written != 1 && !id.equals(session(grant, row.getTransferId()).getMediaResourceId())) {
                throw McpProjectFailure.denied();
            }
            return result;
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private static int length(long size, int index) {
        if (index < 0 || index >= Math.ceilDiv(size, BLOCK) || size > LIMIT) {
            throw McpProjectFailure.invalid("chunkIndex", "请核对文件大小与分块编号");
        }
        return (int) Math.min(BLOCK, size - (long) index * BLOCK);
    }

    ObjectNode download(ProjectGrant grant, String id, int index) {
        MediaIoBoundary.requireOutsideTransaction();
        var row = media.scoped(grant, id, true);
        var resource = row.resource();
        long size = resource.content().byteSize();
        var buffer = ByteBuffer.allocate(length(size, index));
        try (var source = blobs.open(resources.blob(row.blobId()))) {
            if (source.size() != size) {
                throw unavailable();
            }
            source.position((long) index * BLOCK);
            while (buffer.hasRemaining()) {
                if (source.read(buffer) < 0) {
                    throw unavailable();
                }
            }
        } catch (IOException failure) {
            throw unavailable();
        }
        verify(grant, false);
        var info = media.get(grant, id);
        if (resource.version() != info.path("version").asInt() || !"READY".equals(info.path("state").asText())) {
            throw McpProjectFailure.denied();
        }
        return info.objectNode().put("mediaResourceId", id).put("chunkIndex", index)
                .put("sha256", resource.content().contentHash()).put("data", Base64.getEncoder().encodeToString(buffer.array()));
    }

    private static McpProjectFailure unavailable() {
        return new McpProjectFailure(503, "MEDIA_IO_FAILED", "原件传输中断，请重试", Map.of());
    }
}

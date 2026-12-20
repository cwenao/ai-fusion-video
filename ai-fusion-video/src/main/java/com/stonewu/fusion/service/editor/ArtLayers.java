package com.stonewu.fusion.service.editor;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.entity.editor.EditorArtifact;
import com.stonewu.fusion.mapper.editor.EditorArtifactMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

import static com.stonewu.fusion.service.editor.EditorProtocol.*;

@Component
@RequiredArgsConstructor
final class ArtLayers {
    private final EditorArtifactMapper artifacts;
    private final ArtifactStore store;

    // 浏览器可能播放 APNG 或按 eXIf 旋转，后台按静态像素解码。拒绝含这些块的源图以保持一致。
    static void staticImage(byte[] bytes) {
        var buffer = ByteBuffer.wrap(bytes);
        for (long offset = 8; offset + 12 <= bytes.length; offset += 12 + Integer.toUnsignedLong(buffer.getInt((int) offset))) {
            int type = buffer.getInt((int) offset + 4);
            if (type == 0x6163544c || type == 0x65584966) {
                throw invalid("请使用不含动画和方向信息的静态 PNG 图层");
            }
        }
    }

    // 正文只存摘要。同一张图可以多次排版，但只有基线原件或本人在本工程封存的文件可以进入新快照。
    List<LayerFile> prepare(Scope s, Snapshot base, ObjectNode body) throws IOException {
        var hashes = body.required("layers").valueStream().filter(row -> row.has("sha256"))
                .map(row -> row.get("sha256").textValue()).distinct().toList();
        if (hashes.size() > 8) {
            throw invalid("每版最多使用 8 份不同的图层图片");
        }
        var files = new ArrayList<LayerFile>();
        long pixels = 0;
        int bytes = 0;
        for (var hash : hashes) {
            var previous = base.layerFiles().stream().filter(file -> file.sha256().equals(hash)).findFirst();
            var file = previous.isPresent() ? previous.get() : uploaded(s, base.documentId(), hash);
            bytes += file.bytes();
            pixels += (long) file.width() * file.height();
            if (bytes > 8 * PART || pixels > 33554432) {
                throw invalid("图层原件合计超过 32 MiB 或 3355 万像素，请缩小图片");
            }
            files.add(file);
        }
        return files;
    }

    private LayerFile uploaded(Scope s, String doc, String hash) throws IOException {
        var row = artifacts.selectOne(Wrappers.<EditorArtifact>lambdaQuery()
                .eq(EditorArtifact::getProjectId, s.project()).eq(EditorArtifact::getDocId, doc)
                .eq(EditorArtifact::getAuthorId, s.user()).eq(EditorArtifact::getReady, true)
                .eq(EditorArtifact::getPurpose, "art-layer").eq(EditorArtifact::getDigest, hash)
                .orderByAsc(EditorArtifact::getCreatedAt, EditorArtifact::getId).last("LIMIT 1"));
        if (row == null) {
            throw conflict("缺少已封存的图层原件，请重新上传");
        }
        // 封存已检验 PNG 头和解码结果。这里只读取经过摘要复核的原始尺寸。
        var header = ByteBuffer.wrap(store.read(s.project(), hash));
        return new LayerFile(row.getId(), hash, row.getByteCount(), header.getInt(16), header.getInt(20));
    }

    // 在项目锁内与过期回收互斥。分支继承的原件已由上传工程的历史修订永久引用。
    void bind(Scope s, Snapshot base, List<LayerFile> files) {
        for (var file : files) {
            if (!base.layerFiles().contains(file)) {
                store.sealed(s, file.objectId(), "art-layer", file.sha256());
            }
        }
    }
}

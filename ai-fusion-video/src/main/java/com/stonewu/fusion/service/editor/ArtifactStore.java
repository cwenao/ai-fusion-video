package com.stonewu.fusion.service.editor;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.stonewu.fusion.entity.editor.*;
import com.stonewu.fusion.mapper.editor.*;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.regex.Pattern;

import static com.stonewu.fusion.service.editor.EditorProtocol.*;

@Component
@RequiredArgsConstructor
public class ArtifactStore {
    private final EditorAccess access;
    private final EditorCommands commands;
    private final EditorArtifactMapper artifacts;
    private final EditorPartMapper parts;
    private final EditorRevisionMapper revisions;
    private final EditorDocumentMapper documents;
    private final EditorJobMapper jobs;
    private final EditorPayloads payloads;
    private final PrevisMotion motion;
    private final CanvasJson json;
    private final ArtifactFiles files;
    private final ArtifactCapacity capacity;

    public ArtifactCapacity.Usage usage(Scope s) {
        access.project(s, false);
        return capacity.usage(s.project());
    }

    public record Slice(byte[] content, int start, int end, int total, String digest) {
    }

    public static String digest(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    public byte[] read(long project, String sha) throws IOException {
        return files.read(project, sha);
    }

    private Map<String, Object> view(EditorArtifact row) {
        return Map.of("objectId", row.getId(), "sha256", row.getDigest(), "bytes", row.getByteCount(),
                "state", row.getReady() ? "READY" : "STAGING");
    }

    public Object start(Scope s, Stage input) {
        var doc = access.session(s, true).getDocId();
        boolean attachment = input.purpose().equals("attachment");
        if (input.purpose().equals("truman")) {
            var owner = access.document(s, doc, true);
            if (!owner.getPrivateDraft() || !owner.getEditorId().equals("fusion.previs")
                    || !Set.of("application/json", "model/gltf-binary", TrumanWorkspace.LIBRARY_MIME).contains(input.mime())
                    || input.totalBytes() > PART * 2) {
                throw invalid("请在个人预演中上传不超过 8 MiB 的场景、模型或动作库");
            }
        } else if (input.purpose().equals("art-layer")) {
            if (!access.document(s, doc, true).getEditorId().equals("fusion.art")
                    || !input.mime().equals("image/png") || input.totalBytes() > 2 * PART) {
                throw invalid("请在美术工程中上传不超过 8 MiB 的 PNG 图层");
            }
        } else if (input.purpose().equals("art-patch")) {
            var owner = access.document(s, doc, true);
            if (owner.getPrivateDraft() || !owner.getEditorId().equals("fusion.art")
                    || !input.mime().equals("image/png") || input.totalBytes() > 8 * PART) {
                throw invalid("请在共享美术工程中选择 32 MiB 以内的 PNG 候选图");
            }
        } else if (attachment) {
            boolean png = input.mime().equals("image/png") && input.totalBytes() <= PART;
            boolean video = input.mime().equals("video/mp4") && input.totalBytes() <= 2 * PART;
            if (!access.document(s, doc, true).getEditorId().equals("fusion.previs") || !png && !video) {
                throw invalid("请上传 4 MiB 以内的 PNG 或 8 MiB 以内的预演动作段");
            }
        } else if (!input.mime().equals("application/json") || input.totalBytes() > 2 * PART) {
            throw invalid("请上传 8 MiB 以内的工程文件");
        }
        if (input.partCount() > input.totalBytes() || input.totalBytes() > (long) PART * input.partCount()) {
            throw invalid("请核对分片数量和文件大小");
        }
        var result = commands.write(s, "stage/" + doc, input, () -> {
            var owner = access.action(s, doc, "artifact.stage");
            if (input.purpose().equals("change") && !access.grants(s, owner, true).contains("proposal.create")) {
                throw denied();
            }
        }, () -> {
            capacity.reserve(s.project(), input.totalBytes(), true);
            var row = EditorArtifact.builder().id(id()).projectId(s.project()).docId(doc).authorId(s.user())
                    .purpose(input.purpose()).mime(input.mime()).byteCount(input.totalBytes())
                    .partCount(input.partCount()).digest(input.sha256()).ready(false).createdAt(now()).build();
            artifacts.insert(row);
            return view(row);
        });
        if (!artifacts.exists(Wrappers.<EditorArtifact>lambdaQuery()
                .eq(EditorArtifact::getId, result.required("objectId").asText()).eq(EditorArtifact::getProjectId, s.project()))) {
            throw conflict("暂存上传已过期，请重新上传");
        }
        return result;
    }

    private EditorArtifact owned(Scope s, String object) {
        var session = access.session(s, true);
        var row = artifacts.selectById(object);
        if (row == null || row.getProjectId() != s.project() || row.getAuthorId() != s.user()
                || !row.getDocId().equals(session.getDocId())) {
            throw denied();
        }
        return row;
    }

    public EditorArtifact sealed(Scope s, String object, String purpose, String sha) {
        var row = owned(s, object);
        if (!row.getReady() || !row.getDigest().equals(sha) || !row.getPurpose().equals(purpose)) {
            throw conflict("文件未封存或摘要、用途不一致");
        }
        return row;
    }

    public Object upload(Scope s, String object, int index, String sha, byte[] bytes) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        var row = owned(s, object);
        if (index < 0 || index >= row.getPartCount() || bytes.length == 0 || bytes.length > PART
                || !digest(bytes).equals(sha)) {
            throw invalid("分片位置、长度或摘要不正确");
        }
        if (bytes.length > row.getByteCount()) {
            throw invalid("分片超出文件长度");
        }
        return files.publish(s.project(), bytes, digest -> register(s, object, index, digest, bytes.length));
    }

    private Object register(Scope s, String object, int index, String sha, int length) {
        return commands.write(s, "part/" + object + "/" + index, sha, () -> owned(s, object), () -> {
            var existing = parts.selectOne(Wrappers.<EditorPart>lambdaQuery().eq(EditorPart::getObjectId, object)
                    .eq(EditorPart::getPartNo, index));
            if (existing != null && !existing.getDigest().equals(sha)) {
                throw conflict("此位置已有不同内容，请重新上传文件");
            }
            if (existing == null) {
                var current = owned(s, object);
                int used = chunks(object).stream().mapToInt(EditorPart::getByteCount).sum();
                if (current.getReady() || used + length > current.getByteCount()) {
                    throw conflict("上传已封存或分片超出文件长度");
                }
                parts.insert(EditorPart.builder().projectId(s.project()).objectId(object).partNo(index)
                        .digest(sha).byteCount(length).build());
            }
            return Map.of("id", object, "revision", index, "state", "UPLOADED");
        });
    }

    private List<EditorPart> chunks(String object) {
        return parts.selectList(Wrappers.<EditorPart>lambdaQuery().eq(EditorPart::getObjectId, object)
                .orderByAsc(EditorPart::getPartNo));
    }

    public Object seal(Scope s, String object, Seal input) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        var row = owned(s, object);
        var ordered = chunks(object);
        if (!input.sha256().equals(row.getDigest()) || !input.partCount().equals(row.getPartCount())
                || ordered.size() != input.partCount()) {
            throw conflict("分片不完整或摘要不匹配");
        }
        if (row.getReady()) {
            return finish(s, row, input);
        }
        // 分片只能追加。全部到齐后内容不可再换，组装和格式检查期间不占数据库连接。
        var buffer = new ByteArrayOutputStream(row.getByteCount());
        for (var part : ordered) {
            buffer.writeBytes(read(s.project(), part.getDigest()));
        }
        byte[] bytes = buffer.toByteArray();
        if (bytes.length != row.getByteCount() || !digest(bytes).equals(input.sha256())) {
            throw conflict("合并后的文件长度或摘要不匹配");
        }
        if (row.getPurpose().equals("truman")) {
            if (row.getMime().equals("model/gltf-binary")) {
                TrumanGlb.inspect(bytes);
            } else if (row.getMime().equals(TrumanWorkspace.LIBRARY_MIME)) {
                if (!TrumanWorkspace.LIBRARY_SHA.equals(row.getDigest())) {
                    throw invalid("动作库版本不符，请使用已登记的 Toonflow 动作库");
                }
            } else {
                TrumanScene.inspect(bytes);
            }
        } else if (row.getMime().equals("video/mp4")) {
            var facts = motion.inspect(bytes, () -> access.bound(s, row.getDocId(), true));
            row.setDurationMs(facts.durationMs());
            row.setFrameCount(facts.frames());
        } else if (Set.of("attachment", "art-patch", "art-layer").contains(row.getPurpose())) {
            payloads.png(bytes);
            if (row.getPurpose().equals("art-layer")) {
                ArtLayers.staticImage(bytes);
            }
        } else {
            validateContent(row, bytes);
        }
        return files.publish(s.project(), bytes, digest -> finish(s, row, input));
    }

    private Object finish(Scope s, EditorArtifact row, Seal input) {
        return commands.write(s, "seal/" + row.getId(), input, () -> owned(s, row.getId()), () -> {
            if (!row.getReady()) {
                row.setReady(true);
                artifacts.updateById(row);
            }
            return view(row);
        });
    }

    // 锁时工程的镜头集合和时码在整条修订链中不变。提案只能引用当前文档已保存的内容。
    private void validateContent(EditorArtifact row, byte[] bytes) throws IOException {
        var content = payloads.parse(bytes);
        boolean change = row.getPurpose().equals("change");
        var query = Wrappers.<EditorRevision>lambdaQuery().eq(EditorRevision::getDocId, row.getDocId())
                .eq(EditorRevision::getProjectId, row.getProjectId());
        if (change) {
            String payload = content.path(content.path("kind").asText().equals("writing.change")
                    ? "writingObjectId" : "previsObjectId").textValue();
            if (payload == null) {
                throw invalid("请选择送审工程");
            }
            query.eq(EditorRevision::getPayloadId, payload);
        } else {
            query.eq(EditorRevision::getRev, 0);
        }
        var revision = revisions.selectOne(query);
        if (revision == null) {
            throw invalid("未找到对应的工程版本");
        }
        var base = json.read(revision.getSnapshotJson(), Snapshot.class);
        var draft = payloads.parse(read(row.getProjectId(), base.contentDigest()));
        var doc = documents.selectById(row.getDocId());
        if (!change) {
            payloads.validate(content, draft, base, doc.getTimingMode());
            return;
        }
        if (doc.getPrivateDraft()) {
            throw invalid("请先将本版分享给项目成员");
        }
        if (base.subject().kind().equals("scriptScene")) {
            if (!content.equals(json.object(Map.of("kind", "writing.change", "schema", 1, "scene", base.subject(),
                    "writingObjectId", base.payloadId(), "contentDigest", base.contentDigest())))) {
                throw invalid("请核对剧本修订和送审版本");
            }
            return;
        }
        if ("free".equals(draft.at("/coverage/mode").textValue())) {
            throw invalid("自由排镜仅供对照，请先按正式分镜重新锁时排演");
        }
        if (!base.subject().kind().equals("storyboardScene") || !content.equals(json.object(Map.of(
                "kind", "previs.change", "schema", 1, "scene", base.subject(), "timing", doc.getTimingMode(),
                "previsObjectId", base.payloadId(), "shots", draft.get("shots"))))) {
            throw invalid("提案内容与送审工程不符");
        }
    }

    public Slice range(Scope s, String object, String range) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        var session = access.session(s, false);
        var row = artifacts.selectById(object);
        if (row == null || row.getProjectId() != s.project() || !row.getReady()
                || !(row.getPurpose().equals("art-layer") && artifacts.layerBound(s.project(), session.getDocId(), object)
                || jobs.exists(Wrappers.<EditorJob>lambdaQuery()
                .eq(EditorJob::getDocId, session.getDocId()).eq(EditorJob::getResultId, object))
                || revisions.exists(Wrappers.<EditorRevision>lambdaQuery()
                .eq(EditorRevision::getDocId, session.getDocId()).eq(EditorRevision::getPayloadId, object)))) {
            throw denied();
        }
        var match = Pattern.compile("bytes=([0-9]{1,9})-([0-9]{1,9})").matcher(range);
        if (!match.matches()) {
            throw invalid("请选择单个文件区间");
        }
        int start = Integer.parseInt(match.group(1));
        int end = Math.min(Integer.parseInt(match.group(2)), row.getByteCount() - 1);
        if (end < start || end - start >= PART) {
            throw invalid("文件区间超出范围");
        }
        byte[] data = read(s.project(), row.getDigest());
        return new Slice(Arrays.copyOfRange(data, start, end + 1), start, end, data.length, row.getDigest());
    }
}

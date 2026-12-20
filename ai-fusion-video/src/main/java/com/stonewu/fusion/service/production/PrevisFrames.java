package com.stonewu.fusion.service.production;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.service.editor.ArtifactStore;
import com.stonewu.fusion.service.editor.EditorDocuments;
import com.stonewu.fusion.service.editor.EditorPayloads;
import com.stonewu.fusion.service.editor.EditorProtocol.Scope;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.Map;

import static com.stonewu.fusion.service.editor.EditorProtocol.*;

@Component
@RequiredArgsConstructor
public class PrevisFrames {
    private static final int PURPOSE_COUNT = 7;
    private final ProductionStore db;
    private final EditorDocuments documents;
    private final ArtifactStore artifacts;
    private final EditorPayloads payloads;
    private final PrevisShares shares;

    public record Request(@NotNull @PositiveOrZero Integer revision, @NotNull @Pattern(regexp = SHA) String digest,
                          @NotBlank String shotId,
                          @NotNull @Pattern(regexp = "KEYFRAME|FOUR_VIEWS|MOTION|REVIEW|SCENE_STILL|SCENE_MOTION|SCENE_REVIEW") String purpose,
                          @NotBlank String objectId, @NotNull @Pattern(regexp = SHA) String sha256) {
    }

    static boolean review(Request input) {
        return input.purpose().equals("REVIEW") || input.purpose().equals("SCENE_REVIEW");
    }

    private static boolean video(Request input) {
        return review(input) || input.purpose().equals("MOTION") || input.purpose().equals("SCENE_MOTION");
    }

    private String subject(String docId, int revision, String shotId) {
        return docId + "/" + revision + "/" + shotId;
    }

    // 导出只建立工程附件。项目素材入库须由负责人另行批准。
    public Object bind(Scope s, String docId, Request input) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        boolean isVideo = video(input);
        boolean imported = input.purpose().startsWith("SCENE_");
        if (isVideo || imported) {
            db.access.bound(s, docId, true);
            var snapshot = documents.snapshot(s, docId, input.revision());
            var draft = payloads.parse(artifacts.read(s.project(), snapshot.contentDigest()));
            var shot = draft.path("shots").valueStream().filter(row -> row.at("/shot/id").asText().equals(input.shotId()))
                    .findFirst().orElseThrow(() -> invalid("请选择当前预演中的镜头"));
            if (imported) {
                if (draft.at("/truman/links").valueStream().noneMatch(link -> input.shotId().equals(link.path("shotId").textValue()))) {
                    throw conflict("请先将场景镜头段绑定到当前分镜并保存");
                }
            } else if (!draft.path("positions").path(input.shotId()).path("staging").has("motion")) {
                throw conflict("请先为当前分镜设置预演动作");
            }
            if (review(input) && shot.path("action").textValue().isBlank()) {
                throw conflict("请先填写镜头动作并保存");
            }
            if (isVideo) {
                var file = artifacts.sealed(s, input.objectId(), "attachment", input.sha256());
                if (!"video/mp4".equals(file.getMime())
                        || file.getDurationMs() != shot.required("endMs").intValue() - shot.required("startMs").intValue()) {
                    throw conflict("视频格式或时长与预演不符，请重新导出");
                }
            }
        }
        return db.commands.write(s, "previs.frame/" + docId, input, () -> db.access.action(s, docId, "analysis.request"), () -> {
            var doc = db.access.document(s, docId, true);
            if (!doc.getEditorId().equals("fusion.previs") || !doc.getHeadRev().equals(input.revision())) {
                throw conflict("请核对预演工程的最新版本");
            }
            var snap = documents.snapshot(s, docId, input.revision());
            if (!snap.contentDigest().equals(input.digest()) || snap.baseRefs().stream()
                    .noneMatch(r -> r.kind().equals("shot") && r.id().equals(input.shotId()))) {
                throw conflict("请核对预演镜头及版本");
            }
            var file = artifacts.sealed(s, input.objectId(), "attachment", input.sha256());
            if (!isVideo && !file.getMime().equals("image/png")) {
                throw invalid("预演视图需上传 PNG 图片");
            }
            String key = subject(docId, input.revision(), input.shotId());
            var existing = db.list(s, "FRAME", key, 0, PURPOSE_COUNT);
            for (var entry : existing) {
                var before = db.read(entry, Request.class);
                if (before.purpose().equals(input.purpose())) {
                    throw conflict("此版本已有对应视图，请重新读取附件");
                }
                if (isVideo && before.sha256().equals(input.sha256()) && review(before) != review(input)) {
                    throw conflict("审阅片与动作段需分别导出");
                }
            }
            var row = db.insert(db.draft(s, "FRAME", key, "READY", input));
            return ProductionStore.receipt(row);
        });
    }

    public Object history(Scope s, String docId, int revision, long shotId) {
        db.access.bound(s, docId, false);
        String key = subject(docId, revision, Long.toString(shotId));
        return Map.of("items", db.list(s, "FRAME", key, 0, PURPOSE_COUNT).stream()
                .map(row -> {
                    var item = db.json.object(Map.of("id", row.getId(), "frame", db.read(row, Request.class)));
                    var job = db.latest(s, PrevisMaterials.KIND, row.getId());
                    if (job != null) {
                        var data = db.json.object(ProductionStore.receipt(job));
                        var publication = db.read(job, PrevisMaterials.Publication.class);
                        data.put("revisionId", publication.link().revisionId());
                        if ("READY".equals(job.getStateCode())) {
                            data.set("output", db.json.read(job.getResultJson(), ObjectNode.class));
                        }
                        item.set("material", data);
                    }
                    return item;
                }).toList());
    }

    // 一次列出同一修订可打包的文件。下载仍通过每个附件的独立授权和摘要核验。
    public Object manifest(Scope s, String docId, int revision) {
        var doc = db.access.bound(s, docId, false);
        if (!doc.getEditorId().equals("fusion.previs")) {
            throw denied();
        }
        var snapshot = documents.snapshot(s, docId, revision);
        return Map.of("documentId", docId, "revision", revision, "digest", snapshot.contentDigest(),
                "items", shares.available(s, docId, revision).entrySet().stream().map(entry -> {
                    var frame = entry.getValue();
                    if (!snapshot.contentDigest().equals(frame.digest())) {
                        throw conflict("预演附件与当前版本不符，请重新核对");
                    }
                    return Map.of("id", entry.getKey(), "shotId", frame.shotId(),
                            "purpose", frame.purpose(), "sha256", frame.sha256());
                }).toList());
    }

    public record Attachment(byte[] bytes, String mime) {
    }

    public Attachment read(Scope s, String docId, String frameId) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        db.access.bound(s, docId, false);
        var row = db.get(s, "FRAME", frameId);
        var input = db.read(row, Request.class);
        if (!subject(docId, input.revision(), input.shotId()).equals(row.getSubjectId())) {
            throw denied();
        }
        var bytes = artifacts.read(s.project(), input.sha256());
        db.access.bound(s, docId, false);
        return new Attachment(bytes, video(input) ? "video/mp4" : "image/png");
    }
}

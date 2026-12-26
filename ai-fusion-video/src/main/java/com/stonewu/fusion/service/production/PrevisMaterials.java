package com.stonewu.fusion.service.production;

import com.stonewu.fusion.service.supervision.ArtifactPurpose;
import com.stonewu.fusion.entity.production.ProductionEntry;
import com.stonewu.fusion.service.editor.ArtifactStore;
import com.stonewu.fusion.service.editor.EditorDocuments;
import com.stonewu.fusion.service.editor.EditorProtocol.Scope;
import com.stonewu.fusion.service.media.MediaIntakeService;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.production.ProductionProtocol.Version;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.util.List;

import static com.stonewu.fusion.service.editor.EditorProtocol.*;

@Component
@RequiredArgsConstructor
public class PrevisMaterials {
    static final String KIND = "PREVIS_MEDIA";
    private final ProductionStore db;
    private final EditorDocuments documents;
    private final ProductionScenes scenes;
    private final ArtifactStore artifacts;
    private final MediaIntakeService intake;
    private final ProductionQueue queue;

    public record Approval(@NotNull @PositiveOrZero Integer revision, @NotNull @Pattern(regexp = SHA) String digest,
                           @NotNull @Pattern(regexp = SHA) String sha256, @NotBlank String shotId,
                           @NotNull @Pattern(regexp = "KEYFRAME|FOUR_VIEWS|SCENE_STILL|MOTION|SCENE_MOTION") String purpose,
                           @NotBlank @Size(max = 500) String reason) {
    }

    record Publication(PrevisReferences.Link link, Approval approval) {
    }

    private Publication publication(Scope s, String document, String frameId, Approval input) {
        var row = db.get(s, "FRAME", frameId);
        var stored = db.read(row, PrevisFrames.Request.class);
        if (!row.getSubjectId().equals(document + "/" + input.revision() + "/" + input.shotId())
                || !stored.revision().equals(input.revision()) || !stored.digest().equals(input.digest())
                || !stored.shotId().equals(input.shotId()) || !stored.purpose().equals(input.purpose())
                || !stored.sha256().equals(input.sha256()) || PrevisFrames.review(stored)) {
            throw conflict("请核对当前镜头的无字幕附件、用途和版本");
        }
        var summary = db.json.object(documents.summary(s, document, input.revision()));
        var revision = summary.path("previsRevisionId").textValue();
        if (revision == null || !summary.path("contentDigest").asText().equals(input.digest())) {
            throw conflict("仅可批准共享锁时预演的最新修订");
        }
        var ref = summary.required("subject");
        var scene = scenes.snapshot(s, new Version(ref.required("id").asText(), ref.required("version").asInt()));
        return new Publication(db.previs.freeze(s, scene, revision), input);
    }

    public Object approve(Scope s, String document, String frameId, Approval input) {
        return db.commands.write(s, "previs.material", List.of(document, frameId, input), () -> {
            db.access.manager(s);
            db.access.bound(s, document, true);
        }, () -> {
            var publication = publication(s, document, frameId, input);
            var old = db.latest(s, KIND, frameId);
            if (old != null && !old.getStateCode().equals("FAILED")) {
                throw conflict("此附件已提交，请查看入库状态");
            }
            var job = db.draft(s, KIND, frameId, "QUEUED", publication);
            job.setLeaseUntil(now());
            return ProductionStore.receipt(db.insert(job));
        });
    }

    public void render(ProductionEntry job, Runnable active) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        active.run();
        var s = ProductionQueue.scope(job);
        var frozen = db.read(job, Publication.class);
        var request = frozen.approval();
        if (!frozen.equals(publication(s, frozen.link().documentId(), job.getSubjectId(), request))) {
            throw conflict("预演已更新，请重新核对附件");
        }
        var bytes = artifacts.read(s.project(), request.sha256());
        if (!ArtifactStore.digest(bytes).equals(request.sha256())) {
            throw conflict("预演附件内容已变更，请核对原件");
        }
        boolean motion = request.purpose().endsWith("MOTION");
        String ext = motion ? ".mp4" : ".png";
        String name = switch (request.purpose()) {
            case "MOTION", "SCENE_MOTION" -> "动作参考";
            case "SCENE_STILL" -> "场景首帧";
            case "FOUR_VIEWS" -> "四视图";
            case "KEYFRAME" -> "关键帧";
            default -> throw invalid("附件用途不支持");
        };
        var path = Files.createTempFile("fusion-reference-", ext);
        try {
            Files.write(path, bytes);
            active.run();
            String label = name + "-镜" + request.shotId() + "-修订" + frozen.link().revisionId() + ext;
            intake.result(path, label, motion ? "video/mp4" : "image/png", job.getId(),
                    s.project(), ResourceCommandContext.user(s.actor(), null),
                    ArtifactPurpose.PRE_PRODUCTION_GUIDE, register -> queue.publish(job, register, motion ? "VIDEO" : "IMAGE", output -> {
                        // 转存期间可能已有新修订。持有项目锁后只核对已冻结的业务记录，不再读取文件。
                        if (!request.sha256().equals(output.sha256())) {
                            throw conflict("入库内容与批准版本不一致");
                        }
                        if (!frozen.equals(publication(s, frozen.link().documentId(), job.getSubjectId(), request))) {
                            throw conflict("预演已更新，请重新核对附件");
                        }
                        return output;
                    }));
        } finally {
            Files.deleteIfExists(path);
        }
    }
}

package com.stonewu.fusion.service.production;

import com.stonewu.fusion.service.supervision.ArtifactPurpose;
import com.stonewu.fusion.service.production.ProductionProtocol.Crop;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonewu.fusion.service.production.LocalModelCatalog.Tool;
import org.springframework.util.FileSystemUtils;
import com.stonewu.fusion.entity.production.ProductionEntry;
import com.stonewu.fusion.service.editor.*;
import com.stonewu.fusion.service.editor.EditorProtocol.Scope;
import com.stonewu.fusion.service.editor.EditorProtocol.Snapshot;
import com.stonewu.fusion.service.media.*;
import com.stonewu.fusion.service.production.ArtRetouch.Difference;
import com.stonewu.fusion.service.production.ProductionProtocol.Source;
import com.stonewu.fusion.service.production.ProductionProtocol.Version;
import com.stonewu.fusion.service.resource.ResourceCommandService;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.service.resource.model.ResourceCreateCommand;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static com.stonewu.fusion.service.canvas.model.CanvasValueType.ASSET_ITEM;
import static com.stonewu.fusion.service.editor.EditorProtocol.*;
import static com.stonewu.fusion.service.production.ProductionStore.receipt;

/** 画布以原片像素为坐标系，输出始终登记新媒体。采用时创建新的子资产。 */
@Component
@RequiredArgsConstructor
public class Artwork {
    private final ProductionStore db;
    private final OfflineJobs offline;
    private final OfflineEngine engine;
    private final LocalModelCatalog catalog;
    private final ProductionQueue queue;
    private final EditorDocuments documents;
    private final EditorPayloads payloads;
    private final ArtifactStore artifacts;
    private final MediaContentReader reader;
    private final MediaIntakeService intake;
    private final ResourceCommandService commands;

    public record Export(@NotNull @PositiveOrZero Integer revision, @NotNull @Pattern(regexp = SHA) String digest) {
    }

    public record Texture(@Valid @NotNull Export source, @NotNull ObjectNode settings) {
    }

    record TextureInput(Snapshot snapshot, ObjectNode settings) {
    }

    static final Set<String> KINDS = Set.of("ART", "ART_PATCH", "ART_TEXTURE", OfflineJobs.INPAINT);
    private static final Set<String> RETOUCH = Set.of("ART_PATCH", OfflineJobs.INPAINT);

    public record Inpaint(@Valid @NotNull Export source, @NotNull @Pattern(regexp = SHA) String maskSha256,
                          @NotNull @Pattern(regexp = SHA) String capabilityDigest,
                          @NotNull @Pattern(regexp = "REMOVE") String intent) {
    }

    record NativeInput(Snapshot snapshot, Inpaint consent, LocalModelCatalog.Capability capability) {
    }

    public record Patch(@NotNull @PositiveOrZero Integer revision, @NotNull @Pattern(regexp = SHA) String digest,
                        @NotBlank String objectId, @NotNull @Pattern(regexp = SHA) String sha256,
                        @NotNull @Pattern(regexp = "reference") String mode) {
    }

    record Input(Snapshot snapshot, String objectId, String sha256) {
    }

    record Result(Source output, Difference difference,
                  @JsonInclude(JsonInclude.Include.NON_NULL) Source candidate) {
    }

    public record Publish(@NotNull @Positive Integer revision, @NotNull @Pattern(regexp = SHA) String outputHash,
                          @NotBlank @Size(max = 128) String name, @Pattern(regexp = SHA) String reviewedCandidate) {
    }

    public static void validate(ObjectNode draft, ObjectNode original) {
        ArtCanvas.validate(draft, original);
    }

    private Snapshot current(Scope s, String id, int revision, String digest) {
        var doc = db.access.bound(s, id, true);
        if (doc.getPrivateDraft() || !doc.getEditorId().equals("fusion.art") || !doc.getHeadRev().equals(revision)) {
            throw conflict("请保存并核对最新共享图片工程");
        }
        var source = documents.snapshot(s, id, revision);
        if (!source.contentDigest().equals(digest)) {
            throw conflict("请核对图片工程摘要");
        }
        source.baseRefs().forEach(ref -> db.access.subject(s, ref));
        payloads.checkSource(s, source.media().getFirst());
        return source;
    }

    private Object enqueue(Scope s, String kind, String id, Object input) {
        var job = db.draft(s, kind, id, "QUEUED", input);
        job.setLeaseUntil(now());
        return receipt(db.insert(job));
    }

    public Object submit(Scope s, String id, Export input) {
        return db.commands.write(s, "art.export", List.of(id, input), () -> db.access.action(s, id, "analysis.request"),
                () -> enqueue(s, "ART", id, current(s, id, input.revision(), input.digest())));
    }

    public Object texture(Scope s, String id, Texture input) {
        ArtTexture.validate(input.settings());
        return db.commands.write(s, "art.texture", List.of(id, input), () -> db.access.action(s, id, "analysis.request"), () -> {
            var source = current(s, id, input.source().revision(), input.source().digest());
            return enqueue(s, "ART_TEXTURE", id, new TextureInput(source, input.settings()));
        });
    }

    public Object patch(Scope s, String id, Patch input) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        db.access.bound(s, id, true);
        var snapshot = documents.snapshot(s, id, input.revision());
        if (!snapshot.subject().kind().equals("assetItem") || !snapshot.contentDigest().equals(input.digest())) {
            throw conflict("请核对图片工程版本");
        }
        artifacts.sealed(s, input.objectId(), "art-patch", input.sha256());
        var draft = payloads.parse(artifacts.read(s.project(), snapshot.contentDigest()));
        ArtRetouch.validate(draft, artifacts.read(s.project(), input.sha256()));
        return db.commands.write(s, "art.patch", List.of(id, input), () -> db.access.action(s, id, "analysis.request"), () -> {
            var source = current(s, id, input.revision(), input.digest());
            artifacts.sealed(s, input.objectId(), "art-patch", input.sha256());
            return enqueue(s, "ART_PATCH", id, new Input(source, input.objectId(), input.sha256()));
        });
    }

    public Object inpaint(Scope s, String id, Inpaint consent) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        db.access.action(s, id, "analysis.request");
        var previous = db.commands.replay(s, "art.inpaint", List.of(id, consent));
        if (previous.isPresent()) {
            return previous.get();
        }
        var source = consent.source();
        var snapshot = documents.snapshot(s, id, source.revision());
        if (!snapshot.subject().kind().equals("assetItem") || !snapshot.contentDigest().equals(source.digest())) {
            throw conflict("请核对图片工程版本");
        }
        var draft = payloads.parse(artifacts.read(s.project(), snapshot.contentDigest()));
        if (!ArtifactStore.digest(ArtRetouch.nativeMask(draft)).equals(consent.maskSha256())) {
            throw conflict("修补选区已变化，请重新核对");
        }
        return db.commands.write(s, "art.inpaint", List.of(id, consent),
                () -> db.access.action(s, id, "analysis.request"), () -> {
                    var approved = current(s, id, source.revision(), source.digest());
                    var capability = catalog.require(Tool.INPAINT, consent.capabilityDigest());
                    var file = db.verify(s, original(approved), "IMAGE");
                    OfflineJobs.checkMedia(Tool.INPAINT, file.content());
                    var frozen = new NativeInput(approved, consent, capability);
                    offline.capacity(s, OfflineJobs.INPAINT, frozen);
                    return enqueue(s, OfflineJobs.INPAINT, id, frozen);
                });
    }

    private Source original(Snapshot snapshot) {
        var raw = snapshot.media().getFirst();
        return new Source(raw.mediaId(), raw.version(), raw.sha256());
    }

    public byte[] mask(Scope s, String id, int revision) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        var source = documents.read(s, id, revision);
        if (!source.subject().kind().equals("assetItem")) {
            throw denied();
        }
        var bytes = ArtRetouch.mask(payloads.parse(artifacts.read(s.project(), source.contentDigest())));
        db.access.bound(s, id, false);
        return bytes;
    }

    public byte[] candidate(Scope s, String id) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        var job = db.get(s, "ART_PATCH", id);
        db.access.bound(s, job.getSubjectId(), false);
        var bytes = artifacts.read(s.project(), db.read(job, Input.class).sha256());
        db.access.bound(s, job.getSubjectId(), false);
        return bytes;
    }

    private Snapshot snapshot(ProductionEntry job) {
        return switch (job.getKindCode()) {
            case "ART" -> db.read(job, Snapshot.class);
            case "ART_PATCH" -> db.read(job, Input.class).snapshot();
            case OfflineJobs.INPAINT -> db.read(job, NativeInput.class).snapshot();
            case "ART_TEXTURE" -> db.read(job, TextureInput.class).snapshot();
            default -> throw invalid("未知的美术导出类型");
        };
    }

    private Result result(ProductionEntry job) {
        return RETOUCH.contains(job.getKindCode()) ? db.json.read(job.getResultJson(), Result.class)
                : new Result(db.json.read(job.getResultJson(), Source.class), null, null);
    }

    public Object history(Scope s, String docId, int offset) {
        db.access.bound(s, docId, false);
        if (offset < 0) {
            throw invalid("请核对导出记录起点");
        }
        var rows = db.entries.artHistory(s.project(), docId, offset);
        return Map.of("hasMore", rows.size() > 30, "items", rows.stream().limit(30).map(row -> {
            var source = snapshot(row);
            var item = db.json.object(receipt(row)).put("sourceRevision", source.revision())
                    .put("sourceDigest", source.contentDigest());
            if (row.getKindCode().equals("ART_PATCH")) {
                item.put("candidateHash", db.read(row, Input.class).sha256());
            } else if (row.getKindCode().equals(OfflineJobs.INPAINT)) {
                var model = db.read(row, NativeInput.class);
                item.set("nativeMask", db.json.object(model.consent()));
                item.put("model", model.capability().assets().getFirst().weight().version());
                item.put("mine", row.getActorId() == s.user() && Objects.equals(row.getTeamId(), s.actor().teamId()));
            } else if (row.getKindCode().equals("ART_TEXTURE")) {
                item.set("texture", db.read(row, TextureInput.class).settings());
            }
            if (row.getResultJson() != null) {
                var rendered = result(row);
                if (rendered.output() != null) {
                    item.set("output", db.json.object(rendered.output()));
                }
                if (rendered.candidate() != null) {
                    item.put("candidateHash", rendered.candidate().sha256());
                    item.put("candidateMediaId", rendered.candidate().mediaId());
                }
                if (rendered.difference() != null) {
                    item.set("difference", db.json.object(rendered.difference()));
                }
            }
            return item;
        }).toList());
    }

    private ProductionEntry authorized(Scope s, String id) {
        db.access.manager(s);
        var job = db.require(s, id, KINDS);
        db.access.bound(s, job.getSubjectId(), true);
        return job;
    }

    record Origin(String itemId, Source output, Source original, String documentId, int revision,
                  String contentDigest, Ref sourceItem, Crop crop) {
    }

    public Object publish(Scope s, String id, Publish input) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        var observed = authorized(s, id);
        var args = List.of(id, input);
        var previous = db.commands.replay(s, "art.publish", args);
        if (previous.isPresent()) {
            return previous.get();
        }
        var frozen = snapshot(observed);
        var draft = payloads.parse(artifacts.read(s.project(), frozen.contentDigest()));
        var area = draft.required("crop");
        var crop = new Crop(area.required("x").intValue(), area.required("y").intValue(),
                area.required("w").intValue(), area.required("h").intValue());
        return db.commands.write(s, "art.publish", args, () -> authorized(s, id), () -> {
            var job = db.checkVersion(authorized(s, id), new Version(id, input.revision()));
            var source = snapshot(job);
            var document = db.access.bound(s, source.documentId(), true);
            if (!document.getHeadRev().equals(source.revision()) || !observed.getDigest().equals(job.getDigest())) {
                throw conflict("图片工程已更新，请重新导出");
            }
            if (!job.getStateCode().equals("READY")) {
                throw conflict("请选择已导出的图片");
            }
            source.baseRefs().forEach(ref -> db.access.subject(s, ref));
            var rendered = result(job);
            if (RETOUCH.contains(job.getKindCode())) {
                String expected = job.getKindCode().equals(OfflineJobs.INPAINT)
                        ? rendered.candidate().sha256() : db.read(job, Input.class).sha256();
                if (!expected.equals(input.reviewedCandidate())) {
                    throw conflict("请先核对本次重绘的选区外差异");
                }
                if (rendered.difference().cropChanged() == 0) {
                    throw conflict("裁区内没有重绘变化，请核对选区和候选图");
                }
            }
            var output = rendered.output();
            if (!output.sha256().equals(input.outputHash())) {
                throw conflict("请核对导出图片");
            }
            db.verify(s, output, "IMAGE");
            var asset = source.baseRefs().getLast();
            var fields = db.json.object(Map.of("assetId", asset.number(), "parentVersion", asset.version(),
                    "name", input.name(), "imageUrl", MediaReference.of(output.mediaId())));
            var result = commands.execute(new ResourceCreateCommand("art:" + id, ASSET_ITEM, s.project(), fields),
                    ResourceCommandContext.user(s.actor(), null));
            // 同一笔发布同时确定新造型和原图坐标，之后不从可变的工程头推断裁区。
            var origin = new Origin(result.result().required("id").asText(), output, original(source),
                    source.documentId(), source.revision(), source.contentDigest(), source.subject(), crop);
            db.insert(db.draft(s, "ART_ORIGIN", id, "PUBLISHED", origin));
            db.move(job, "PUBLISHED");
            return result.result();
        });
    }

    void render(ProductionEntry job, Runnable active) throws IOException {
        MediaIoBoundary.requireOutsideTransaction();
        var s = ProductionQueue.scope(job);
        var snapshot = snapshot(job);
        db.access.document(s, snapshot.documentId(), true);
        var input = snapshot.media().getFirst();
        var draft = payloads.parse(artifacts.read(s.project(), snapshot.contentDigest()));
        var work = Files.createTempDirectory("fusion-art-");
        var source = work.resolve("source");
        var result = work.resolve("image.png");
        try {
            active.run();
            reader.copy(input.mediaId(), s.actor(), source, 100L * 1024 * 1024, active);
            if (!MediaIndex.hash(source).equals(input.sha256())) {
                throw new IOException("原图摘要不一致");
            }
            var original = ImageIO.read(source.toFile());
            if (original == null || original.getWidth() != draft.required("width").intValue()
                    || original.getHeight() != draft.required("height").intValue()) {
                throw new IOException("原图尺寸不一致");
            }
            var crop = draft.required("crop");
            var image = new BufferedImage(crop.required("w").intValue(), crop.required("h").intValue(),
                    BufferedImage.TYPE_INT_ARGB);
            Difference difference = null;
            Source rawCandidate = null;
            if (job.getKindCode().equals(OfflineJobs.INPAINT)) {
                var plan = db.read(job, NativeInput.class);
                var model = catalog.require(Tool.INPAINT, plan.consent().capabilityDigest());
                byte[] mask = ArtRetouch.nativeMask(draft);
                if (!model.equals(plan.capability()) || !db.json.hash(plan).equals(job.getDigest())
                        || !ArtifactStore.digest(mask).equals(plan.consent().maskSha256())) {
                    throw conflict("蒙版或模型版本已变化，请重新核对");
                }
                if (job.getResultJson() == null) {
                    Files.write(work.resolve("mask.png"), mask);
                    engine.render(work, model, plan.consent().intent(), original.getWidth(), original.getHeight(), active);
                } else {
                    // 已入库的候选必须复用原件，接管作业时不得重新推理产生另一个审阅对象。
                    rawCandidate = result(job).candidate();
                    var patch = work.resolve("output.png");
                    reader.copy(rawCandidate.mediaId(), s.actor(), patch, 100L * 1024 * 1024, active);
                    if (!MediaIndex.hash(patch).equals(rawCandidate.sha256())) {
                        throw conflict("修补候选已变化，请重新核对");
                    }
                }
            }
            Graphics2D g = image.createGraphics();
            try {
                g.translate(-crop.required("x").intValue(), -crop.required("y").intValue());
                // 底图直接复制，避免半透明像素经过 SrcOver 预乘、反预乘后颜色被改变。
                g.setComposite(AlphaComposite.Src);
                g.drawImage(original, 0, 0, null);
                if (RETOUCH.contains(job.getKindCode())) {
                    var candidate = job.getKindCode().equals(OfflineJobs.INPAINT) ? Files.readAllBytes(work.resolve("output.png"))
                            : artifacts.read(s.project(), db.read(job, Input.class).sha256());
                    difference = ArtRetouch.apply(draft, original, image, candidate);
                    active.run();
                }
                // 先保留原图及补绘像素。背景从上向下垫入透明处，前景从下向上叠加。
                var visible = draft.required("layers").valueStream()
                        .filter(layer -> layer.required("visible").booleanValue()).toList();
                for (boolean behind : List.of(true, false)) {
                    for (var layer : behind ? visible.reversed() : visible) {
                        if (layer.required("kind").asText().equals("background") != behind) {
                            continue;
                        }
                        active.run();
                        BufferedImage raster = null;
                        if (layer.has("sha256")) {
                            String sha = layer.get("sha256").asText();
                            var file = snapshot.layerFiles().stream().filter(item -> item.sha256().equals(sha))
                                    .findFirst().orElseThrow(() -> invalid("修订缺少图层原件"));
                            raster = ImageIO.read(new ByteArrayInputStream(artifacts.read(s.project(), sha)));
                            if (raster == null || raster.getWidth() != file.width() || raster.getHeight() != file.height()) {
                                throw invalid("图层原件尺寸不符");
                            }
                        }
                        ArtCanvas.draw(g, layer, raster);
                    }
                }
            } finally {
                g.dispose();
            }
            if (job.getKindCode().equals("ART_TEXTURE")) {
                ArtTexture.apply(image, db.read(job, TextureInput.class).settings(), active);
            }
            ImageIO.write(image, "png", result.toFile());
            active.run();
            if (job.getKindCode().equals(OfflineJobs.INPAINT) && rawCandidate == null) {
                queue.admitOffline(job, original(snapshot), "IMAGE");
                rawCandidate = Source.from(intake.result(work.resolve("output.png"), "修补候选.png", "image/png",
                        "inpaint-" + job.getId(), s.project(), ResourceCommandContext.user(s.actor(), null),
                    ArtifactPurpose.PRE_PRODUCTION_GUIDE, register -> queue.retainCandidate(job, register)));
            }
            var reviewed = difference;
            var candidate = rawCandidate;
            intake.result(result, "美术衍生图.png", "image/png", job.getId(), s.project(),
                    ResourceCommandContext.user(s.actor(), null),
                    ArtifactPurpose.PRE_PRODUCTION_GUIDE, register -> queue.publish(job, register, "IMAGE",
                            output -> reviewed == null ? output : new Result(output, reviewed, candidate)));
        } finally {
            FileSystemUtils.deleteRecursively(work);
        }
    }

}

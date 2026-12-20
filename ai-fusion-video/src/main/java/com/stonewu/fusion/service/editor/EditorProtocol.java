package com.stonewu.fusion.service.editor;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.stonewu.fusion.common.BusinessException;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class EditorProtocol {
    private EditorProtocol() {
    }

    public static final String SHA = "[a-f0-9]{64}";
    public static final String KEY = "[a-zA-Z0-9_.:-]{1,100}";
    public static final int PART = 4 * 1024 * 1024;

    public record Scope(long project, CanvasActor actor, String key, String session, Integer epoch) {
        public long user() {
            return actor.userId();
        }
    }

    public record Ref(@NotNull @Pattern(regexp = "storyboardScene|shot|assetItem|asset|scriptScene") String kind,
                      @NotNull @Pattern(regexp = "[1-9][0-9]{0,18}") String id,
                      @NotNull @PositiveOrZero Integer version) {
        public long number() {
            try {
                return Long.parseLong(id);
            } catch (NumberFormatException error) {
                throw invalid("对象编号超出范围");
            }
        }
    }

    public record Analysis(@NotNull @PositiveOrZero Integer revision, @NotNull @Pattern(regexp = "detect.cuts") String kind,
                           @Valid @NotNull Source source) {
    }

    public record Cancel(@NotNull @Positive Integer expectedRevision, @NotBlank @Size(max = 2000) String reason) {
    }

    public record Source(@NotBlank String mediaId, @NotNull @PositiveOrZero Integer version,
                         @NotNull @Pattern(regexp = SHA) String sha256) {
    }

    public record LayerFile(String objectId, String sha256, int bytes, int width, int height) {
    }

    public record Snapshot(String projectId, String documentId, int revision, int schemaVersion, Ref subject,
                           List<Ref> baseRefs, List<Source> media, String contentDigest, String payloadId,
                           @JsonInclude(JsonInclude.Include.NON_EMPTY) List<LayerFile> layerFiles) {
        public Snapshot {
            // 0.1 和 0.2 的图片修订没有独立图层文件。省略空清单以保留原快照和生产记录摘要。
            layerFiles = layerFiles == null ? List.of() : List.copyOf(layerFiles);
        }
    }

    public record Install(@NotNull @PositiveOrZero Integer expectedEpoch,
                          @NotNull @Pattern(regexp = "STUDIO|SHADOW_READ|FROZEN") String mode,
                          @NotEmpty Map<String, @NotNull @Pattern(regexp = SHA) String> releases) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Focus(@Pattern(regexp = "[1-9][0-9]{0,18}") String shotId, @PositiveOrZero Integer frame,
                        @Pattern(regexp = "[a-zA-Z0-9_-]{1,100}") String cameraId, @PositiveOrZero Integer timeMs) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Branch(@NotBlank String documentId, @NotNull @PositiveOrZero Integer revision,
                         @Pattern(regexp = SHA) String shareDigest,
                         @Size(min = 1, max = 48) List<@NotBlank @Size(max = 36) String> frameIds,
                         @Pattern(regexp = SHA) String trumanDigest,
                         @JsonInclude(JsonInclude.Include.NON_NULL)
                         @Size(min = 1, max = 8) List<@NotNull @Pattern(regexp = SHA) String> layerDigests) {
    }

    public record Open(@NotBlank String editorId, @NotBlank String editorVersion, @NotNull @Valid Ref subject,
                       @NotBlank String entry, @NotNull @Pattern(regexp = "read|edit") String mode,
                       @NotNull @Pattern(regexp = "locked|free") String timing, String documentId,
                       @Valid Branch branchFrom, @Valid Focus focus) {
    }

    public record SessionOp(@NotNull @Positive Integer epoch, @NotNull @Pattern(regexp = "RENEW|CLOSE") String action) {
    }

    public record Stage(@NotNull @Pattern(regexp = "document|change|attachment|truman|art-patch|art-layer") String purpose,
                        @NotBlank String mime, @NotNull @Positive @Max(67108864) Integer totalBytes,
                        @NotNull @Positive @Max(256) Integer partCount, @NotNull @Pattern(regexp = SHA) String sha256) {
    }

    public record Seal(@NotNull @Pattern(regexp = SHA) String sha256, @NotNull @Positive Integer partCount) {
    }

    public record ArtParentUpdate(@NotNull @PositiveOrZero Integer revision,
                                  @NotNull @Pattern(regexp = SHA) String digest, @NotNull @Valid Ref parent) {
    }

    public record Commit(@NotNull @PositiveOrZero Integer expectedRevision, @NotBlank String operationId,
                         @NotEmpty @Size(max = 500) List<@Valid @NotNull Ref> baseObjectVersions,
                         @NotBlank String draftObjectId, @NotNull @Pattern(regexp = SHA) String contentDigest) {
    }

    public record Proposal(@NotBlank String documentId, @NotNull @PositiveOrZero Integer revision,
                           @NotNull @Pattern(regexp = "previs[.]change|writing[.]change") String kind,
                           @NotEmpty @Size(max = 500) List<@Valid @NotNull Ref> expectedTargets,
                           @NotBlank String changeObjectId, @NotNull @Pattern(regexp = SHA) String changeDigest) {
    }

    public record Decision(@NotNull @Positive Integer stateVersion, @NotNull @Pattern(regexp = SHA) String expectedDigest,
                           @NotNull @Pattern(regexp = "APPROVE|RETURN|WITHDRAW") String decision,
                           @NotBlank @Size(max = 2000) String reason) {
    }

    public record Apply(@NotNull @Positive Integer stateVersion, @NotNull @Pattern(regexp = SHA) String expectedDigest,
                        @NotEmpty @Size(max = 500) List<@Valid @NotNull Ref> expectedTargets) {
    }

    public record Release(@NotNull @Positive Integer stateVersion, @NotBlank @Size(max = 2000) String reason) {
    }

    public static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }

    public static String id() {
        return UUID.randomUUID().toString();
    }

    public static BusinessException invalid(String message) {
        return new BusinessException(400, message);
    }

    public static BusinessException conflict(String message) {
        return new BusinessException(409, message);
    }

    public static BusinessException denied() {
        return new BusinessException(403, "无权访问此工程或会话已失效，请重新打开");
    }
}

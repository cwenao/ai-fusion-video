package com.stonewu.fusion.service.production;

import com.stonewu.fusion.service.generation.job.GenerationJobCommands.Recovery;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.stonewu.fusion.service.editor.EditorProtocol;
import com.stonewu.fusion.service.media.model.MediaResource;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.util.List;

import static com.stonewu.fusion.service.editor.EditorProtocol.SHA;
import static com.stonewu.fusion.service.editor.EditorProtocol.invalid;

public final class ProductionProtocol {
    private ProductionProtocol() {
    }

    public static final String ID = "[a-zA-Z0-9_-]{1,100}";

    public record Version(@NotNull @Pattern(regexp = ID) String id, @NotNull @PositiveOrZero Integer version) {
        public long number() {
            return positiveId(id);
        }
    }

    public static long positiveId(String value) {
        try {
            long id = Long.parseLong(value);
            if (id < 1 || !Long.toString(id).equals(value)) {
                throw invalid("对象编号无效");
            }
            return id;
        } catch (NumberFormatException error) {
            throw invalid("对象编号无效");
        }
    }

    public record RecoverTake(@Valid @NotNull Version take, @Positive long jobRevision, @NotNull Recovery action) {
    }

    public record Source(@NotNull @Pattern(regexp = ID) String mediaId, @NotNull @PositiveOrZero Integer mediaVersion,
                         @NotNull @Pattern(regexp = SHA) String sha256) {
        public static Source from(MediaResource file) {
            return new Source(file.id(), file.version(), file.content().contentHash());
        }

        public EditorProtocol.Source editor() {
            return new EditorProtocol.Source(mediaId, mediaVersion, sha256);
        }
    }

    public record Shot(@Valid @NotNull Version shot, @NotNull @PositiveOrZero Integer startMs,
                       @Positive @NotNull Integer endMs) {
    }

    public record Workflow(@NotBlank String modelId, @NotBlank String workflowId, @NotBlank String workflowVersionId,
                           @NotNull @Pattern(regexp = SHA) String capabilityDigest) {
    }

    public record Crop(@NotNull @PositiveOrZero Integer x, @NotNull @PositiveOrZero Integer y,
                       @NotNull @Positive Integer width, @NotNull @Positive Integer height) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Input(@NotNull @Positive Integer order, @NotNull @Pattern(regexp = "IMAGE|VIDEO|AUDIO") String kind,
                        @NotNull @Positive Integer slot, @NotNull @Valid Source media, @Valid Version assetItem,
                        @Valid Crop crop, @PositiveOrZero Integer sourceStartFrame, @Positive Integer sourceEndFrame,
                        @NotBlank @Size(max = 500) String usage) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Segment(@NotNull @Pattern(regexp = ID) String takeId, @NotNull @Valid Version cutMap,
                          @NotNull @Pattern(regexp = ID) String regionId, @NotNull @PositiveOrZero Integer start,
                          @NotNull @Positive Integer end, @Valid Version retryOf) {
        boolean matches(String take, Version map, String region, int from, int until) {
            return takeId.equals(take) && cutMap.equals(map) && regionId.equals(region) && start == from && end == until;
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PlanRequest(@Valid @NotNull Version scene, @NotBlank String scriptRevisionId,
                              @NotEmpty @Size(max = 500) List<@Valid @NotNull Shot> shots,
                              @NotEmpty @Size(max = 10) List<@Valid @NotNull Input> inputs,
                              @Valid @NotNull Workflow workflow, @NotBlank @Size(max = 50000) String prompt,
                              @NotNull @Min(5) @Max(15) Integer durationSeconds,
                              @NotBlank String aspectRatio, @NotBlank String resolution,
                              @NotNull @Pattern(regexp = "[0-9]{1,19}") String seed,
                              @NotNull @Pattern(regexp = "NATIVE|MUTE_IN_EDIT|SEPARATE") String soundIntent,
                              @Pattern(regexp = ID) String reviewModelId, @Pattern(regexp = "[1-9][0-9]{0,18}") String previsRevisionId,
                              @Valid Segment segment, @Pattern(regexp = "[1-9][0-9]{0,18}") String productionRunId,
                              @Positive Long runEpoch) {
        public PlanRequest {
            if ((productionRunId == null) != (runEpoch == null)) {
                throw invalid("制作批次与代次须同时指定");
            }
            if (productionRunId != null) {
                positiveId(productionRunId);
            }
        }

        public PlanRequest(Version scene, String scriptRevisionId, List<Shot> shots, List<Input> inputs,
                           Workflow workflow, String prompt, Integer durationSeconds, String aspectRatio,
                           String resolution, String seed, String soundIntent, String reviewModelId,
                           String previsRevisionId, Segment segment) {
            this(scene, scriptRevisionId, shots, inputs, workflow, prompt, durationSeconds, aspectRatio, resolution,
                    seed, soundIntent, reviewModelId, previsRevisionId, segment, null, null);
        }

        PlanRequest retry(Version failed) {
            var target = new Segment(segment.takeId(), segment.cutMap(), segment.regionId(), segment.start(),
                    segment.end(), failed);
            return new PlanRequest(scene, scriptRevisionId, shots, inputs, workflow, prompt, durationSeconds, aspectRatio,
                    resolution, seed, soundIntent, reviewModelId, previsRevisionId, target, productionRunId, runEpoch);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Preview(@Valid @NotNull Version plan, @NotNull @Pattern(regexp = SHA) String snapshotDigest,
                          @NotBlank String previewReceipt, @NotNull @Min(1) @Max(1) Integer maxTakes,
                          @NotNull Boolean acknowledgeWarnings,
                          @Pattern(regexp = ID) String delegateCredentialId) {
    }

    public record Submit(@Valid @NotNull Version plan, @NotNull @Pattern(regexp = SHA) String snapshotDigest,
                         @NotNull @Pattern(regexp = ID) String grantId) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ImportTake(@Valid @NotNull Version scene, @NotNull @Valid Source source,
                             @Pattern(regexp = "[1-9][0-9]{0,18}") String previsRevisionId) {
    }

    public record Region(@NotNull @Positive Integer order, @NotNull @PositiveOrZero Integer inFrame,
                         @NotNull @Positive Integer outFrame,
                         @NotEmpty @Size(max = 500) List<@NotNull @Pattern(regexp = ID) String> shotIds,
                         @Size(max = 2000) String reason) {
    }

    public record Exclusion(@NotNull @PositiveOrZero Integer inFrame, @NotNull @Positive Integer outFrame,
                            @NotBlank @Size(max = 2000) String reason) {
    }

    public record Cuts(@NotNull @PositiveOrZero Integer takeRevision, @Valid @NotNull Source source,
                       @NotNull @Positive Integer sourceFrames, @NotNull @Positive Integer fpsNum,
                       @NotNull @Positive Integer fpsDen,
                       @NotEmpty @Size(max = 500) List<@Valid @NotNull Region> regions,
                       @NotNull @Size(max = 500) List<@Valid @NotNull Exclusion> excluded) {
    }

    public record Part(@NotNull @Valid Version cutMap, @NotNull @Pattern(regexp = ID) String regionId,
                       @NotNull @Positive Integer partOrder) {
    }

    public record Change(@NotNull @Valid Version shot, @NotNull @PositiveOrZero Integer baseSelectionVersion,
                         @NotEmpty @Size(max = 500) List<@Valid @NotNull Part> parts,
                         @NotNull @Pattern(regexp = "KEEP_CONTIGUOUS|USE_RETAKE|SEPARATE_TRACK") String audioPolicy) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Still(@NotNull @Valid Source background, @Valid Source overlay,
                        @NotNull @Min(1) @Max(100) Integer opacity,
                        @NotNull @Min(1) @Max(1440) Integer frames, @Valid CameraMove move) {
    }

    public record CameraMove(@NotNull @Pattern(regexp = "IN|OUT|LEFT|RIGHT") String direction,
                             @NotNull @Min(101) @Max(200) Integer zoomPercent) {
    }

    public record StillSelection(@NotNull @Valid Version shot, @NotNull @PositiveOrZero Integer baseSelectionVersion,
                                 @NotNull @Valid Still still) {
    }

    // 视频与静帧共用镜头版本链、审核和锁。用户只能通过各自的命令创建对应类型。
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Choice(Version shot, int baseSelectionVersion, List<Part> parts, String audioPolicy, Still still) {
    }

    public record Selection(@NotEmpty @Size(max = 500) List<@Valid @NotNull Change> changes) {
    }

    public record FrameAnchor(@NotNull @Positive Integer partOrder, @NotNull @PositiveOrZero Integer frame) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Review(@NotNull @Valid Version subject,
                         @NotNull @Pattern(regexp = "SUBMIT|APPROVE|RETURN|LOCK|UNLOCK|REOPEN") String action,
                         @NotBlank @Size(max = 2000) String reason, @Valid FrameAnchor anchor,
                         @NotNull @PositiveOrZero Integer stageVersion) {
    }

    public record Assignment(@NotBlank @Pattern(regexp = ID) String assigneeId,
                             @NotBlank @Pattern(regexp = ID) String reviewerId) {
    }

    public record StageAction(@Valid @NotNull Version selection, @NotNull @PositiveOrZero Integer stageVersion,
                              @NotNull @Pattern(regexp = "RELEASE|ASSIGN") String action, @Valid Assignment assignment,
                              @NotBlank @Size(max = 2000) String reason) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Clip(@NotNull @Positive Integer order, @NotNull @Valid Version selection,
                       @NotNull @Positive Integer partOrder, @NotNull @Pattern(regexp = ID) String regionId,
                       @Pattern(regexp = "HALF|DOUBLE") String speed) {
        public Clip(Integer order, Version selection, Integer partOrder, String regionId) {
            this(order, selection, partOrder, regionId, null);
        }
    }

    public record GainPoint(@NotNull @Positive Long offset, @NotNull @Min(0) @Max(200) Integer volumePercent) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Envelope(@NotNull @Min(0) @Max(200) Integer volumePercent,
                           @NotNull @PositiveOrZero Long fadeInSamples, @NotNull @PositiveOrZero Long fadeOutSamples,
                           @Size(min = 1, max = 16) List<@NotNull @Valid GainPoint> points) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Audio(@NotNull @Valid Source media, @NotNull @PositiveOrZero Long srcInSample,
                        @NotNull @Positive Long srcOutSample, @NotNull @PositiveOrZero Long timelineStartSample,
                        @NotNull @Positive Integer rate, @Valid Envelope envelope) {
    }

    public record Dip(@NotNull @Pattern(regexp = ID) String fromRegion,
                      @NotNull @Pattern(regexp = ID) String toRegion,
                      @NotNull @Min(1) @Max(120) Integer frames) {
    }

    public record SyncPoint(@JsonDeserialize(using = TakeRepairs.FrameNumber.class)
                            @NotNull @Min(0) @Max(359999999) Integer sourceMs,
                            @JsonDeserialize(using = TakeRepairs.FrameNumber.class)
                            @NotNull @Min(0) @Max(359999999) Integer targetMs) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Timeline(@NotNull @Valid Version storyboardEpisode, @NotNull @PositiveOrZero Integer expectedRevision,
                           @NotEmpty @Size(max = 500) List<@NotNull @Valid Clip> videoSequence,
                           @NotNull @Size(max = 64) List<@NotNull @Valid Audio> audioTracks,
                           @NotNull @Size(max = 500) List<@NotNull @Valid Source> subtitles,
                           @NotBlank @Size(max = 80) String profile,
                           @Size(min = 1, max = 64) List<@NotNull @Valid Dip> dips,
                           @Size(min = 1, max = 2) List<@NotNull @Valid SyncPoint> subtitleSync,
                           @JsonDeserialize(using = TakeRepairs.FrameNumber.class) @NotNull @Positive Integer editorEpoch) {
    }

    public record Signoff(@NotNull @Valid Version timeline, @NotNull @Pattern(regexp = SHA) String manifestDigest,
                          @NotNull @Pattern(regexp = "APPROVE|RETURN") String decision,
                          @NotBlank @Size(max = 2000) String reason) {
    }

    public record Export(@NotNull @Valid Version timeline, @NotNull @Pattern(regexp = SHA) String manifestDigest,
                         @NotNull @Pattern(regexp = "MASTER|VIEW|EDL|CMX_SOURCE|CMX_MASTER|WAV_MIX|WAV_ORIGINAL") String format) {
    }

    public record Accept(@NotNull @Positive Integer revision, @NotNull @Pattern(regexp = SHA) String outputHash,
                         @NotNull @Pattern(regexp = SHA) String manifestDigest,
                         @NotNull @Pattern(regexp = "ACCEPT|RETURN") String decision,
                         @NotBlank @Size(max = 2000) String reason) {
    }
}

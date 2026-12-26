package com.stonewu.fusion.controller.generation.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 提交生视频任务请求 VO
 */
@Schema(description = "提交生视频任务请求")
@Data
@EqualsAndHashCode(callSuper = true)
public class VideoTaskSubmitReqVO extends GenerationScopeReqVO {

    @NotBlank(message = "生成请求标识不能为空")
    private String requestId;

    private Long workflowVersionId;

    private Long projectId;
    private Long shotId;
    private Integer targetVersion;
    private Long planVersion;
    private String dependencyDigest;

    private String prompt;

    private Long promptTemplateId;

    private String generateMode;

    private String firstFrameImageUrl;

    private String lastFrameImageUrl;

    private String referenceImageUrls;

    private String referenceVideoUrls;

    private String referenceAudioUrls;

    private String ratio;

    private String resolution;

    private Integer duration;

    private Boolean watermark;

    private Boolean generateAudio;

    private Long seed;

    private Boolean cameraFixed;

    private Integer count;

    private Long modelId;

    private Long reviewModelId;

    private String category;
}

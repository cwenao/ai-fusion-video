package com.stonewu.fusion.service.supervision.phase5a;

import com.stonewu.fusion.dto.supervision.phase5a.Phase5aContracts.Health;
import com.stonewu.fusion.entity.generation.ImageTask;
import com.stonewu.fusion.entity.generation.VideoTask;
import com.stonewu.fusion.service.ai.AiModelService;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.generation.GenerationKind;
import com.stonewu.fusion.service.generation.audio.AudioTaskData;
import com.stonewu.fusion.service.generation.audio.AudioTaskService;
import com.stonewu.fusion.service.generation.job.GenerationModelSnapshot;
import com.stonewu.fusion.service.generation.job.GenerationSubmissionService;
import com.stonewu.fusion.service.media.MediaIoBoundary;
import com.stonewu.fusion.service.resource.model.ResourceCommandContext;
import com.stonewu.fusion.service.supervision.SupervisionException;
import com.stonewu.fusion.service.supervision.phase2a.Phase2aManagedMediaHelper;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

import static com.stonewu.fusion.service.supervision.phase5a.Phase5aOwnershipHelper.*;

@Component
@RequiredArgsConstructor
class ProviderRetryDispatcher {
    private final AiModelService models;
    private final GenerationModelSnapshot snapshots;
    private final GenerationSubmissionService submissions;
    private final AudioTaskService audio;
    private final Phase5aOwnershipHelper guard;
    private final Phase2aManagedMediaHelper media;
    private final ProviderHealthWindow gateway;

    String dispatch(Health health, Long modelId, CanvasActor actor) {
        MediaIoBoundary.requireOutsideTransaction();
        try {
            Thread.sleep(health.retryAfterMs());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw conflict("RETRY_INTERRUPTED", "重试已中断，请查看通道记录");
        }
        var row = health.audit();
        Long project = row.getProjectId();
        String original = gateway.prompt(project, row.getTargetKind(), row.getTargetId(), row.getModality());
        if (!row.getOriginalPromptSha256().equals(ProviderHealthWindow.sha256(original))) {
            throw conflict("PROMPT_CHANGED", "原稿已变化，请重新提交");
        }
        boolean tts = "TTS".equals(row.getModality());
        var model = tts ? models.getById(modelId) : snapshots.freeze(modelId, GenerationKind.valueOf(row.getModality()));
        if (model == null || !row.getEffectiveModelCode().equals(model.getCode())
                || !row.getEffectiveProviderCode().equals("api:" + model.getApiConfigId())) {
            throw new SupervisionException(403, "UNAUTHORIZED_MODEL_FAILOVER", "重试模型与授权通道不一致", Map.of());
        }
        String prompt = row.getSanitizedPromptCopy() == null ? original : row.getSanitizedPromptCopy();
        String request = "phase5a-retry-" + row.getId();
        if (tts) {
            return audio.create(new AudioTaskData.Create(modelId, request, new AudioTaskData.Input(prompt, List.of(), null)),
                    actor).id();
        }
        var context = ResourceCommandContext.user(actor, null);
        String apiHash = snapshots.fingerprint(snapshots.requireApi(model.getApiConfigId()));
        if ("IMAGE".equals(row.getModality())) {
            var image = ImageTask.builder().modelId(modelId).projectId(project).prompt(prompt).count(1).build();
            return submissions.imageFrozen(image, request, context, null, model, apiHash).publicTaskId();
        }
        var shot = guard.shot(project, row.getTargetId());
        check(shot.getDuration() != null && shot.getDuration().stripTrailingZeros().scale() <= 0, "重试需要整秒镜头时长");
        for (String frame : new String[]{shot.getFirstFrameImageUrl(), shot.getLastFrameImageUrl()}) {
            if (frame != null && !frame.isBlank()) {
                media.normalizeAndVerifyProjectMedia(project, frame);
            }
        }
        var video = VideoTask.builder().modelId(modelId).projectId(project).prompt(prompt).count(1)
                .firstFrameImageUrl(shot.getFirstFrameImageUrl()).lastFrameImageUrl(shot.getLastFrameImageUrl())
                .duration(shot.getDuration().intValueExact()).build();
        return submissions.videoFrozen(video, request, context, null, model, apiHash).publicTaskId();
    }
}

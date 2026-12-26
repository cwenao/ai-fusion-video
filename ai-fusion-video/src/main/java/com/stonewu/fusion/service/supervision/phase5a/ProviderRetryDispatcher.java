package com.stonewu.fusion.service.supervision.phase5a;

import com.stonewu.fusion.service.supervision.DispatchGuard;
import org.springframework.beans.factory.annotation.Autowired;
import com.stonewu.fusion.service.generation.job.PaidDispatchService;
import com.stonewu.fusion.dto.supervision.phase5a.Phase5aContracts.Gateway;
import com.stonewu.fusion.dto.supervision.phase5a.Phase5aContracts.Health;
import com.stonewu.fusion.entity.generation.ImageTask;
import com.stonewu.fusion.entity.generation.VideoTask;
import com.stonewu.fusion.entity.storyboard.StoryboardItem;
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

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static com.stonewu.fusion.service.supervision.phase5a.Phase5aOwnershipHelper.*;

@Component
@RequiredArgsConstructor
class ProviderRetryDispatcher {
    @Autowired
    private DispatchGuard dispatchGuard;

    @Autowired
    private PaidDispatchService paid;

    private final GenerationModelSnapshot snapshots;
    private final GenerationSubmissionService submissions;
    private final AudioTaskService audio;
    private final Phase5aOwnershipHelper guard;
    private final Phase2aManagedMediaHelper media;
    private final ProviderHealthWindow gateway;

    String dispatch(Health health, Gateway retry, CanvasActor actor) {
        MediaIoBoundary.requireOutsideTransaction();
        dispatchGuard.requireOpen();
        var row = health.audit();
        Long modelId = retry.retryModelId();
        Long project = row.getProjectId();
        String original = gateway.requireOriginal(row);
        var shot = "VIDEO".equals(row.getModality()) ? requireVideo(project, row.getTargetId()) : null;
        if (shot != null && !paid.route(project, shot.getId()).model().getId().equals(modelId)) {
            throw conflict("ROUTING_PLAN_STALE", "请按当前镜头路由确认重试模型");
        }
        boolean tts = "TTS".equals(row.getModality());
        var model = tts ? audio.requireAudioModel(modelId) : snapshots.freeze(modelId, GenerationKind.valueOf(row.getModality()));
        if (!row.getEffectiveModelCode().equals(model.getCode())
                || !row.getEffectiveProviderCode().equals("api:" + model.getApiConfigId())) {
            throw new SupervisionException(403, "UNAUTHORIZED_MODEL_FAILOVER", "重试模型与授权通道不一致", Map.of());
        }
        String apiHash = snapshots.fingerprint(snapshots.requireApi(model.getApiConfigId()));
        String prompt = row.getSanitizedPromptCopy() == null ? original : row.getSanitizedPromptCopy();
        String request = "phase5a-retry-" + row.getId();
        try {
            Thread.sleep(health.retryAfterMs());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw conflict("RETRY_INTERRUPTED", "重试已中断，请查看通道记录");
        }
        gateway.approveRetry(row, retry, shot);
        if (tts) {
            return audio.create(new AudioTaskData.Create(modelId, request, new AudioTaskData.Input(prompt, List.of(), null)),
                    actor).id();
        }
        var context = ResourceCommandContext.user(actor, null);
        if ("IMAGE".equals(row.getModality())) {
            var image = ImageTask.builder().modelId(modelId).projectId(project).prompt(prompt).count(1).build();
            return submissions.imageFrozen(image, request, context, null, model, apiHash).publicTaskId();
        }
        var video = VideoTask.builder().shotId(shot.getId()).targetVersion(shot.getVersion()).modelId(modelId).projectId(project).prompt(prompt).count(1)
                .firstFrameImageUrl(shot.getFirstFrameImageUrl()).lastFrameImageUrl(shot.getLastFrameImageUrl())
                .duration(shot.getDuration().intValueExact()).build();
        return submissions.videoFrozen(video, request, context, null, model, apiHash).publicTaskId();
    }

    private StoryboardItem requireVideo(Long project, Long target) {
        var shot = guard.shot(project, target);
        var duration = shot.getDuration();
        check(duration != null && duration.signum() > 0 && duration.stripTrailingZeros().scale() <= 0
                && duration.compareTo(BigDecimal.valueOf(Integer.MAX_VALUE)) <= 0, "重试需要有效的整秒镜头时长");
        for (String frame : new String[]{shot.getFirstFrameImageUrl(), shot.getLastFrameImageUrl()}) {
            if (frame != null && !frame.isBlank()) {
                media.normalizeAndVerifyProjectMedia(project, frame);
            }
        }
        return shot;
    }
}

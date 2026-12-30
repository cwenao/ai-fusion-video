package com.stonewu.fusion.service.supervision.phase5a;

import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.service.supervision.ShotFrames;
import com.stonewu.fusion.service.supervision.runtime.ExecutionPrincipal;
import com.stonewu.fusion.service.supervision.runtime.PrincipalScope;
import com.stonewu.fusion.service.supervision.SupervisionRequestContext;
import com.stonewu.fusion.service.supervision.SupervisionPrincipalResolver;
import com.stonewu.fusion.common.security.crypto.CredentialCipher;
import com.stonewu.fusion.service.supervision.kernel.DispatchQueue;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.mapper.supervision.phase5a.ProviderGatewayHealthAuditMapper;
import org.springframework.scheduling.annotation.Scheduled;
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
    private final DispatchQueue queue;
    private final ProviderGatewayHealthAuditMapper audits;
    private final CanvasJson json;

    private final CredentialCipher cipher;
    private final SupervisionPrincipalResolver principals;

    private record Retry(long auditId, Gateway gateway, String apiHash, ExecutionPrincipal principal,
                         String sealedScope) {
    }

    @Scheduled(fixedDelay = 250)
    public void runDue() {
        var plan = queue.claim("PROVIDER_RETRY");
        if (plan == null) {
            return;
        }
        try {
            var payload = json.read(plan.getPayloadJson(), Retry.class);
            var audit = audits.selectById(payload.auditId());
            var actor = new CanvasActor(plan.getActorId(), plan.getTeamId());
            var scope = json.read(cipher.read(payload.sealedScope()), SupervisionRequestContext.Scope.class);
            String task = PrincipalScope.runWith(payload.principal(), scope.holderId(), () ->
                    SupervisionRequestContext.runWith(scope, () -> {
                        principals.require(plan.getProjectId(), true);
                        return execute(new Health(audit, 0, 0, 0, null), payload.gateway(), actor, payload.apiHash());
                    }));
            queue.finish(plan, task);
        } catch (RuntimeException failure) {
            queue.retry(plan);
            throw failure;
        }
    }


    String dispatch(Health health, Gateway retry, CanvasActor actor) {
        return execute(health, retry, actor, null);
    }

    private String execute(Health health, Gateway retry, CanvasActor actor, String expectedApi) {
        MediaIoBoundary.requireOutsideTransaction();
        dispatchGuard.requireOpen();
        var row = health.audit();
        Long modelId = retry.retryModelId();
        Long project = row.getProjectId();
        String original = gateway.requireOriginal(row);
        var shot = "VIDEO".equals(row.getModality()) ? requireVideo(project, row.getTargetId()) : null;
        var route = shot == null ? null : paid.route(project, shot.getId());
        if (route != null && !route.model().getId().equals(modelId)) {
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
        var dialogue = tts ? guard.shot(project, row.getTargetId()) : null;
        var prepared = tts ? audio.prepareRetry(project, dialogue.getId(), dialogue.getVersion(), modelId,
                request, prompt, row.getPrimaryProviderCode(), row.getPrimaryModelCode(), actor) : null;
        if (prepared != null) {
            if (prepared.getCreateTime() != null) {
                return prepared.getId();
            }
            apiHash = json.hash(List.of(apiHash, prepared.getRetryOf(), prepared.getInputJson(),
                    prepared.getModelSnapshotJson(), prepared.getInputHash()));
        }
        if (expectedApi == null) {
            var binding = PrincipalScope.current();
            var principal = binding == null ? new ExecutionPrincipal(actor.userId(), actor.teamId(), null)
                    : binding.principal();
            var scope = SupervisionRequestContext.current();
            var proof = new SupervisionRequestContext.Scope(scope.holderId(), scope.dispatchId(), scope.overrideToken(),
                    false, scope.leaseTokens(), false);
            return queue.enqueueRetry(request, project, actor,
                    new Retry(row.getId(), retry, apiHash, principal, json.write(proof)),
                    new Retry(row.getId(), retry, apiHash, principal, cipher.write(json.write(proof))),
                    health.retryAfterMs());
        }
        if (!expectedApi.equals(apiHash)) {
            throw conflict("ROUTING_PLAN_STALE", "重试通道已变化，请重新确认");
        }
        gateway.approveRetry(row, retry, shot);
        if (tts) {
            return audio.retryDialogue(prepared);
        }
        var context = ResourceCommandContext.user(actor, null);
        if ("IMAGE".equals(row.getModality())) {
            var image = ImageTask.builder().modelId(modelId).projectId(project).prompt(prompt).count(1).build();
            return submissions.imageFrozen(image, request, context, null, model, apiHash).publicTaskId();
        }
        var video = VideoTask.builder().shotId(shot.getId()).targetVersion(shot.getVersion()).modelId(modelId).projectId(project).prompt(prompt).count(1)
                .firstFrameImageUrl(shot.getFirstFrameImageUrl()).lastFrameImageUrl(shot.getLastFrameImageUrl())
                .duration(ShotFrames.purchased(json.read(route.plan().getFrozenQuoteJson(), JsonNode.class),
                        model.getCode())).build();
        return submissions.videoFrozen(video, request, context, null, model, apiHash).publicTaskId();
    }

    private StoryboardItem requireVideo(Long project, Long target) {
        var shot = guard.shot(project, target);
        var duration = shot.getDuration();
        check(duration != null && duration.signum() > 0, "重试需要有效的镜头时长");
        for (String frame : new String[]{shot.getFirstFrameImageUrl(), shot.getLastFrameImageUrl()}) {
            if (frame != null && !frame.isBlank()) {
                media.normalizeAndVerifyProjectMedia(project, frame);
            }
        }
        return shot;
    }
}
